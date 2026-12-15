package com.example.ragbilibili.probe;

import com.example.ragbilibili.config.SubtitleProbeProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class PlaywrightSubtitleProbeServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void timeoutTerminatesProbeAndDescendantProcesses() throws Exception {
        Path pidFile = tempDir.resolve("pids.txt");
        PlaywrightSubtitleProbeService service = createService();
        AtomicReference<SubtitleProbeResult> result = new AtomicReference<>();
        Thread caller = new Thread(() -> result.set(service.probe(pidFile.toString(), null)));
        List<ProcessHandle> processes = List.of();
        try {
            caller.start();
            awaitPidFile(pidFile);
            processes = readProcesses(pidFile);
            assertThat(processes).allMatch(ProcessHandle::isAlive);
            caller.join(TimeUnit.SECONDS.toMillis(7));

            assertThat(caller.isAlive()).isFalse();
            assertThat(result.get().getStatus()).isEqualTo(SubtitleProbeStatus.UNKNOWN);
            assertThat(result.get().getReason()).isEqualTo("probe process timeout");
            assertTerminated(processes);
        } finally {
            caller.interrupt();
            processes.forEach(ProcessHandle::destroyForcibly);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "result-pids.txt, NO_SUBTITLE_BUTTON, fixture ready",
            "invalid-pids.txt, UNKNOWN, probe process timeout"
    })
    void timeoutPreservesCompleteResultAndRejectsIncompleteOutput(
            String fileName, SubtitleProbeStatus status, String reason) throws Exception {
        Path pidFile = tempDir.resolve(fileName);
        PlaywrightSubtitleProbeService service = createService();
        AtomicReference<SubtitleProbeResult> result = new AtomicReference<>();
        Thread caller = new Thread(() -> result.set(service.probe(pidFile.toString(), null)));
        List<ProcessHandle> processes = List.of();
        try {
            caller.start();
            awaitPidFile(pidFile);
            processes = readProcesses(pidFile);
            caller.join(TimeUnit.SECONDS.toMillis(7));

            assertThat(caller.isAlive()).isFalse();
            assertThat(result.get().getStatus()).isEqualTo(status);
            assertThat(result.get().getReason()).isEqualTo(reason);
            assertTerminated(processes);
        } finally {
            caller.interrupt();
            processes.forEach(ProcessHandle::destroyForcibly);
        }
    }

    @Test
    void interruptionTerminatesProcessTreeAndPreservesInterruptFlag() throws Exception {
        Path pidFile = tempDir.resolve("pids.txt");
        PlaywrightSubtitleProbeService service = createService();
        AtomicReference<SubtitleProbeResult> result = new AtomicReference<>();
        AtomicBoolean interrupted = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            result.set(service.probe(pidFile.toString(), null));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        List<ProcessHandle> processes = List.of();
        try {
            caller.start();
            awaitPidFile(pidFile);
            processes = readProcesses(pidFile);
            assertThat(processes).allMatch(ProcessHandle::isAlive);

            caller.interrupt();
            caller.join(TimeUnit.SECONDS.toMillis(3));

            assertThat(caller.isAlive()).isFalse();
            assertThat(result.get().getReason()).isEqualTo("probe interrupted");
            assertThat(interrupted).isTrue();
            assertTerminated(processes);
        } finally {
            caller.interrupt();
            processes.forEach(ProcessHandle::destroyForcibly);
        }
    }

    private PlaywrightSubtitleProbeService createService() throws Exception {
        Path script = tempDir.resolve("ProbeFixture.java");
        Files.writeString(script, """
                import java.nio.file.Files;
                import java.nio.file.Path;
                public class ProbeFixture {
                    public static void main(String[] args) throws Exception {
                        if (args[0].equals("child")) {
                            Thread.sleep(60000);
                            return;
                        }
                        Path pidFile = Path.of(args[1]);
                        String java = ProcessHandle.current().info().command().orElseThrow();
                        Process child = new ProcessBuilder(java,
                                pidFile.resolveSibling("ProbeFixture.java").toString(), "child").start();
                        Path readyFile = pidFile.resolveSibling("pids-ready.tmp");
                        Files.writeString(readyFile, ProcessHandle.current().pid() + "," + child.pid());
                        Files.move(readyFile, pidFile);
                        if (pidFile.getFileName().toString().equals("result-pids.txt")) {
                            System.out.println("{\\"status\\":\\"NO_SUBTITLE_BUTTON\\",\\"reason\\":\\"fixture ready\\"}");
                        } else if (pidFile.getFileName().toString().equals("invalid-pids.txt")) {
                            System.out.println("{\\"status\\":");
                        }
                        Thread.sleep(60000);
                    }
                }
                """);
        SubtitleProbeProperties properties = new SubtitleProbeProperties();
        properties.setNodeCommand(ProcessHandle.current().info().command().orElseThrow());
        properties.setScriptPath(script.toString());
        properties.setTimeoutMillis(1000);
        return new PlaywrightSubtitleProbeService(properties);
    }

    private void awaitPidFile(Path pidFile) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!Files.exists(pidFile) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(pidFile).exists();
    }

    private List<ProcessHandle> readProcesses(Path pidFile) throws Exception {
        String[] pids = Files.readString(pidFile).split(",");
        assertThat(pids).hasSize(2);
        return java.util.Arrays.stream(pids)
                .map(Long::parseLong)
                .map(pid -> ProcessHandle.of(pid).orElseThrow())
                .toList();
    }

    private void assertTerminated(List<ProcessHandle> processes) throws Exception {
        for (ProcessHandle process : processes) {
            process.onExit().get(3, TimeUnit.SECONDS);
            assertThat(process.isAlive()).isFalse();
        }
    }
}
