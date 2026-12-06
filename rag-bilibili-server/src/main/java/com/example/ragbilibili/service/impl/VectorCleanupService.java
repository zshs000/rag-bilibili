package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.VectorCleanupTask;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import com.example.ragbilibili.service.RagDependencyProvider;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 只消费已提交的待清理任务；远端删除确认后才推进持久状态。
 */
@Service
public class VectorCleanupService {
    public static final int BATCH_SIZE = 100;
    public static final long UNCERTAIN_CONFIRMATION_DELAY_SECONDS = 60;
    private static final Logger log = LoggerFactory.getLogger(VectorCleanupService.class);

    private final VectorCleanupMapper mapper;
    private final RagDependencyProvider ragDependencyProvider;
    private final Clock clock;
    private final AtomicBoolean cleaning = new AtomicBoolean();

    @Autowired
    public VectorCleanupService(VectorCleanupMapper mapper, RagDependencyProvider ragDependencyProvider) {
        this(mapper, ragDependencyProvider, Clock.systemDefaultZone());
    }

    VectorCleanupService(VectorCleanupMapper mapper, RagDependencyProvider ragDependencyProvider, Clock clock) {
        this.mapper = mapper;
        this.ragDependencyProvider = ragDependencyProvider;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 10000)
    public void cleanupPending() {
        if (!cleaning.compareAndSet(false, true)) {
            return;
        }
        try {
            deleteTasks(mapper.selectDue(LocalDateTime.now(clock), BATCH_SIZE));
        } catch (RuntimeException e) {
            log.warn("向量补偿任务暂未完成: exceptionType={}", e.getClass().getSimpleName());
        } finally {
            cleaning.set(false);
        }
    }

    public void cleanupNow(List<String> vectorIds) {
        if (vectorIds.isEmpty() || !cleaning.compareAndSet(false, true)) {
            return;
        }
        try {
            for (int start = 0; start < vectorIds.size(); start += BATCH_SIZE) {
                List<String> batch = vectorIds.subList(start, Math.min(start + BATCH_SIZE, vectorIds.size()));
                deleteTasks(mapper.selectDueByVectorIds(batch, LocalDateTime.now(clock)));
            }
        } catch (RuntimeException e) {
            log.warn("视频向量等待后台清理: exceptionType={}", e.getClass().getSimpleName());
        } finally {
            cleaning.set(false);
        }
    }

    private void deleteTasks(List<VectorCleanupTask> tasks) {
        if (tasks.isEmpty()) {
            return;
        }
        DashVectorStore store = ragDependencyProvider.vectorStoreIfAvailable();
        if (store == null) {
            return;
        }
        List<Long> taskIds = tasks.stream().map(VectorCleanupTask::getId).toList();
        try {
            store.delete(tasks.stream().map(VectorCleanupTask::getVectorId).toList());
            LocalDateTime now = LocalDateTime.now(clock);
            List<Long> completed = tasks.stream()
                    .filter(task -> !Boolean.TRUE.equals(task.getUncertainWrite())
                            || task.getConfirmedDeleteTime() != null)
                    .map(VectorCleanupTask::getId).toList();
            List<Long> firstConfirmation = tasks.stream()
                    .filter(task -> Boolean.TRUE.equals(task.getUncertainWrite())
                            && task.getConfirmedDeleteTime() == null)
                    .map(VectorCleanupTask::getId).toList();
            if (!completed.isEmpty()) {
                mapper.deletePendingByIds(completed);
            }
            if (!firstConfirmation.isEmpty()) {
                mapper.confirmFirstDeletion(firstConfirmation, now,
                        now.plusSeconds(UNCERTAIN_CONFIRMATION_DELAY_SECONDS));
            }
            log.info("向量清理已确认: removedTasks={}, awaitingSecondConfirmation={}",
                    completed.size(), firstConfirmation.size());
        } catch (RuntimeException e) {
            int previousRetries = tasks.stream().mapToInt(VectorCleanupTask::getRetryCount).max().orElse(0);
            long delay = Math.min(3600L, 10L << Math.min(previousRetries, 10));
            try {
                mapper.recordFailure(taskIds, e.getClass().getSimpleName(), LocalDateTime.now(clock).plusSeconds(delay));
            } catch (RuntimeException persistenceFailure) {
                log.error("向量清理重试时间写入失败，任务保留: taskCount={}, exceptionType={}",
                        taskIds.size(), persistenceFailure.getClass().getSimpleName());
            }
            log.warn("向量清理失败，等待重试: taskCount={}, retryDelaySeconds={}, exceptionType={}",
                    taskIds.size(), delay, e.getClass().getSimpleName());
        }
    }
}
