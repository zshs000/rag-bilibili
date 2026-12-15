package com.example.ragbilibili.config;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskExecutorConfigTest {

    private final TaskExecutorConfig config = new TaskExecutorConfig();

    @Test
    void shouldCreateThreadPoolTaskExecutorWithExpectedSettings() {
        ThreadPoolTaskExecutor executor = assertInstanceOf(ThreadPoolTaskExecutor.class, config.taskExecutor());

        try {
            assertEquals(10, executor.getCorePoolSize());
            assertEquals(20, executor.getMaxPoolSize());
            assertEquals(100, executor.getQueueCapacity());
            assertEquals("chat-async-", executor.getThreadNamePrefix());
            assertEquals(true, ReflectionTestUtils.getField(executor, "waitForTasksToCompleteOnShutdown"));
            assertInstanceOf(ThreadPoolExecutor.AbortPolicy.class,
                    executor.getThreadPoolExecutor().getRejectedExecutionHandler());
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void rejectsWhenThreadsAndQueueAreFullWithoutRunningTaskInCaller() throws InterruptedException {
        ThreadPoolTaskExecutor executor = assertInstanceOf(ThreadPoolTaskExecutor.class, config.taskExecutor());
        CountDownLatch started = new CountDownLatch(executor.getMaxPoolSize());
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> rejectedTaskThread = new AtomicReference<>();
        Runnable blockingTask = () -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        try {
            for (int i = 0; i < executor.getMaxPoolSize() + executor.getQueueCapacity(); i++) {
                executor.execute(blockingTask);
            }
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertEquals(executor.getMaxPoolSize(), executor.getPoolSize());
            assertEquals(executor.getQueueCapacity(), executor.getThreadPoolExecutor().getQueue().size());

            assertThrows(TaskRejectedException.class,
                    () -> executor.execute(() -> rejectedTaskThread.set(Thread.currentThread())));
            assertNull(rejectedTaskThread.get());
        } finally {
            release.countDown();
            executor.shutdown();
            assertTrue(executor.getThreadPoolExecutor().awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}
