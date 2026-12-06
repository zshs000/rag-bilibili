package com.example.ragbilibili.util;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterTest {
    @Test
    void retainsGreedyRefillAndIndependentIpLimits() {
        AtomicLong now = new AtomicLong();
        RateLimiter.BucketStore store = new RateLimiter.BucketStore(5, Duration.ofMinutes(1), 10, now::get);
        for (int i = 0; i < 5; i++) assertTrue(store.allow("client"));
        assertFalse(store.allow("client"));
        assertTrue(store.allow("other"));
        now.addAndGet(Duration.ofSeconds(12).toNanos());
        assertTrue(store.allow("client"));
        assertFalse(store.allow("client"));
    }

    @Test
    void rejectsNewIpsAtCapacityWithoutResettingExistingAllowance() {
        AtomicLong now = new AtomicLong();
        RateLimiter.BucketStore store = new RateLimiter.BucketStore(3, Duration.ofHours(1), 2, now::get);
        for (int i = 0; i < 3; i++) assertTrue(store.allow("first"));
        assertTrue(store.allow("second"));
        assertFalse(store.allow("third"));
        assertFalse(store.allow("first"));
        assertEquals(2, store.size());
    }

    @Test
    void reclaimsOnlyAfterOneFullPeriodWithoutAccess() {
        AtomicLong now = new AtomicLong();
        RateLimiter.BucketStore store = new RateLimiter.BucketStore(3, Duration.ofHours(1), 1, now::get);
        assertTrue(store.allow("old"));
        now.set(Duration.ofMinutes(59).toNanos());
        assertFalse(store.allow("new"));
        assertEquals(1, store.size());
        now.set(Duration.ofHours(1).toNanos());
        assertTrue(store.allow("new"));
        assertEquals(1, store.size());
    }

    @Test
    void deniedRequestsKeepAnActiveBucketFromBeingEvicted() {
        AtomicLong now = new AtomicLong();
        RateLimiter.BucketStore store = new RateLimiter.BucketStore(1, Duration.ofMinutes(1), 1, now::get);
        assertTrue(store.allow("active"));
        now.set(Duration.ofSeconds(59).toNanos());
        assertFalse(store.allow("active"));
        now.set(Duration.ofSeconds(60).toNanos());
        assertFalse(store.allow("new"));
        assertTrue(store.allow("active"));
    }

    @Test
    void concurrentRequestsShareOneQuotaAndNeverExceedCapacity() throws Exception {
        AtomicLong now = new AtomicLong();
        RateLimiter.BucketStore store = new RateLimiter.BucketStore(5, Duration.ofMinutes(1), 2, now::get);
        var executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Boolean>> requests = new ArrayList<>();
            for (int i = 0; i < 50; i++) requests.add(() -> store.allow("same"));
            int allowed = 0;
            for (var result : executor.invokeAll(requests)) if (result.get()) allowed++;
            assertEquals(5, allowed);
            requests.clear();
            for (int i = 0; i < 50; i++) {
                String ip = "other-" + i;
                requests.add(() -> store.allow(ip));
            }
            allowed = 0;
            for (var result : executor.invokeAll(requests)) if (result.get()) allowed++;
            assertEquals(1, allowed);
            assertEquals(2, store.size());
        } finally {
            executor.shutdownNow();
        }
    }
}
