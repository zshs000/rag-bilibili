package com.example.ragbilibili.util;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * IP 级内存限流工具
 */
public final class RateLimiter {
    private static final int MAX_BUCKETS_PER_ACTION = 10_000;

    // 注册：每个 IP 每小时最多 3 次
    private static final BucketStore REGISTER_BUCKETS =
            new BucketStore(3, Duration.ofHours(1), MAX_BUCKETS_PER_ACTION, System::nanoTime);

    // 登录：每个 IP 每分钟最多 5 次
    private static final BucketStore LOGIN_BUCKETS =
            new BucketStore(5, Duration.ofMinutes(1), MAX_BUCKETS_PER_ACTION, System::nanoTime);

    private RateLimiter() {
    }

    public static boolean allowRegister(String ip) {
        return REGISTER_BUCKETS.allow(ip);
    }

    public static boolean allowLogin(String ip) {
        return LOGIN_BUCKETS.allow(ip);
    }

    static final class BucketStore {
        private final Map<String, Entry> entries = new HashMap<>();
        private final int capacity;
        private final Duration refillPeriod;
        private final long idleNanos;
        private final long cleanupIntervalNanos;
        private final int maxEntries;
        private final LongSupplier ticker;
        private final TimeMeter timeMeter;
        private long lastCleanup;

        BucketStore(int capacity, Duration refillPeriod, int maxEntries, LongSupplier ticker) {
            if (capacity <= 0 || maxEntries <= 0 || refillPeriod.isNegative() || refillPeriod.isZero()) {
                throw new IllegalArgumentException("限流容量和补充周期必须为正数");
            }
            this.capacity = capacity;
            this.refillPeriod = refillPeriod;
            this.idleNanos = refillPeriod.toNanos();
            this.cleanupIntervalNanos = Math.min(idleNanos, Duration.ofMinutes(1).toNanos());
            this.maxEntries = maxEntries;
            this.ticker = ticker;
            this.lastCleanup = ticker.getAsLong();
            this.timeMeter = new TimeMeter() {
                @Override
                public long currentTimeNanos() {
                    return ticker.getAsLong();
                }

                @Override
                public boolean isWallClockBased() {
                    return false;
                }
            };
        }

        // 查找、回收和消费共用锁，防止回收旧桶后并发创建满桶绕过额度。
        synchronized boolean allow(String key) {
            long now = ticker.getAsLong();
            if (now - lastCleanup >= cleanupIntervalNanos) {
                entries.entrySet().removeIf(entry -> now - entry.getValue().lastAccess >= idleNanos);
                lastCleanup = now;
            }
            Entry entry = entries.get(key);
            if (entry == null) {
                if (entries.size() >= maxEntries) {
                    return false;
                }
                Bucket bucket = Bucket.builder()
                        .addLimit(Bandwidth.builder().capacity(capacity).refillGreedy(capacity, refillPeriod).build())
                        .withCustomTimePrecision(timeMeter)
                        .build();
                entry = new Entry(bucket, now);
                entries.put(key, entry);
            }
            entry.lastAccess = now;
            return entry.bucket.tryConsume(1);
        }

        synchronized int size() {
            return entries.size();
        }

        private static final class Entry {
            private final Bucket bucket;
            private long lastAccess;

            private Entry(Bucket bucket, long lastAccess) {
                this.bucket = bucket;
                this.lastAccess = lastAccess;
            }
        }
    }
}
