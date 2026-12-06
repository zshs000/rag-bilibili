package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChatQuotaManagerTest {
    @Test
    void globalLimitCountsActiveLeasesAcrossUsersAndSessions() {
        ChatQuotaManager manager = manager(2, 2, 1);
        ChatQuotaManager.Lease first = manager.acquire(1L, 101L);
        ChatQuotaManager.Lease second = manager.acquire(2L, 201L);

        assertBusy(() -> manager.acquire(3L, 301L));
        first.close();
        ChatQuotaManager.Lease replacement = manager.acquire(3L, 301L);
        assertBusy(() -> manager.acquire(4L, 401L));

        second.close();
        replacement.close();
    }

    @Test
    void userLimitAppliesAcrossSessionsWithoutBlockingOtherUsers() {
        ChatQuotaManager manager = manager(10, 2, 1);
        ChatQuotaManager.Lease first = manager.acquire(1L, 101L);
        ChatQuotaManager.Lease second = manager.acquire(1L, 102L);

        assertBusy(() -> manager.acquire(1L, 103L));
        try (ChatQuotaManager.Lease otherUser = manager.acquire(2L, 201L)) {
            first.close();
            try (ChatQuotaManager.Lease replacement = manager.acquire(1L, 103L)) {
                assertBusy(() -> manager.acquire(1L, 104L));
            }
        }
        second.close();
    }

    @Test
    void sessionLimitAllowsConfiguredNumberOfActiveRequests() {
        ChatQuotaManager manager = manager(10, 10, 2);
        ChatQuotaManager.Lease first = manager.acquire(1L, 101L);
        ChatQuotaManager.Lease second = manager.acquire(1L, 101L);

        assertBusy(() -> manager.acquire(1L, 101L));
        first.close();
        try (ChatQuotaManager.Lease replacement = manager.acquire(1L, 101L)) {
            assertBusy(() -> manager.acquire(1L, 101L));
        }
        second.close();
    }

    @Test
    void rejectedUserRequestDoesNotConsumeGlobalOrSessionQuota() {
        ChatQuotaManager manager = manager(3, 1, 1);
        try (ChatQuotaManager.Lease first = manager.acquire(1L, 101L)) {
            assertBusy(() -> manager.acquire(1L, 102L));
            try (ChatQuotaManager.Lease second = manager.acquire(2L, 102L);
                 ChatQuotaManager.Lease third = manager.acquire(3L, 103L)) {
                assertBusy(() -> manager.acquire(4L, 104L));
            }
        }
    }

    @Test
    void rejectedSessionRequestDoesNotConsumeAnotherUsersQuota() {
        ChatQuotaManager manager = manager(2, 1, 1);
        try (ChatQuotaManager.Lease first = manager.acquire(1L, 101L)) {
            assertBusy(() -> manager.acquire(2L, 101L));
            try (ChatQuotaManager.Lease otherSession = manager.acquire(2L, 102L)) {
                assertBusy(() -> manager.acquire(3L, 103L));
            }
        }
    }

    @Test
    void closingOldLeaseAgainDoesNotReleaseItsReplacement() {
        ChatQuotaManager manager = manager(1, 1, 1);
        ChatQuotaManager.Lease first = manager.acquire(1L, 101L);
        first.close();
        ChatQuotaManager.Lease replacement = manager.acquire(1L, 101L);

        first.close();
        assertBusy(() -> manager.acquire(1L, 101L));
        replacement.close();

        try (ChatQuotaManager.Lease next = manager.acquire(1L, 101L)) {
            assertBusy(() -> manager.acquire(2L, 201L));
        }
    }

    @Test
    void onlyOneConcurrentRequestAcquiresLastGlobalSlot() throws Exception {
        ChatQuotaManager manager = manager(1, 1, 1);
        int contenders = 8;
        ExecutorService workers = Executors.newFixedThreadPool(contenders);
        CountDownLatch ready = new CountDownLatch(contenders);
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<ChatQuotaManager.Lease> winners = new ConcurrentLinkedQueue<>();
        AtomicInteger rejected = new AtomicInteger();
        List<Future<?>> results = new ArrayList<>();
        try {
            for (int i = 0; i < contenders; i++) {
                long identity = i + 1L;
                results.add(workers.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    try {
                        winners.add(manager.acquire(identity, identity));
                    } catch (BusinessException exception) {
                        assertThat(exception.getCode()).isEqualTo(1006);
                        rejected.incrementAndGet();
                    }
                    return null;
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> result : results) {
                result.get(5, TimeUnit.SECONDS);
            }

            assertThat(winners).hasSize(1);
            assertThat(rejected).hasValue(contenders - 1);
            winners.forEach(ChatQuotaManager.Lease::close);
            try (ChatQuotaManager.Lease next = manager.acquire(20L, 20L)) {
                assertBusy(() -> manager.acquire(21L, 21L));
            }
        } finally {
            start.countDown();
            winners.forEach(ChatQuotaManager.Lease::close);
            workers.shutdownNow();
        }
    }

    private static ChatQuotaManager manager(int global, int user, int session) {
        ChatProperties properties = new ChatProperties();
        properties.setMaxGlobalConcurrent(global);
        properties.setMaxUserConcurrent(user);
        properties.setMaxSessionConcurrent(session);
        return new ChatQuotaManager(properties);
    }

    private static void assertBusy(Runnable request) {
        assertThatThrownBy(request::run).isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(1006);
    }
}
