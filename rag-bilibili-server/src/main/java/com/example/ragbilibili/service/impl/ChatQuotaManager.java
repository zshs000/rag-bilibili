package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** 当前服务实例内的在途额度；每次请求同时占用全局、用户和会话名额。 */
@Component
public class ChatQuotaManager {
    private final ChatProperties properties;
    private final Map<Long, Integer> activeByUser = new HashMap<>();
    private final Map<Long, Integer> activeBySession = new HashMap<>();
    private int activeGlobal;

    public ChatQuotaManager(ChatProperties properties) {
        this.properties = properties;
    }

    public synchronized Lease acquire(Long userId, Long sessionId) {
        int activeUser = activeByUser.getOrDefault(userId, 0);
        int activeSession = activeBySession.getOrDefault(sessionId, 0);
        if (activeGlobal >= properties.getMaxGlobalConcurrent()
                || activeUser >= properties.getMaxUserConcurrent()
                || activeSession >= properties.getMaxSessionConcurrent()) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED);
        }
        activeGlobal++;
        activeByUser.put(userId, activeUser + 1);
        activeBySession.put(sessionId, activeSession + 1);
        return new Lease(this, userId, sessionId);
    }

    private synchronized void release(Long userId, Long sessionId) {
        activeGlobal--;
        decrement(activeByUser, userId);
        decrement(activeBySession, sessionId);
    }

    private void decrement(Map<Long, Integer> counts, Long id) {
        counts.compute(id, (ignored, count) -> count == 1 ? null : count - 1);
    }

    public static final class Lease implements AutoCloseable {
        private final ChatQuotaManager owner;
        private final Long userId;
        private final Long sessionId;
        private final AtomicBoolean closed = new AtomicBoolean();

        private Lease(ChatQuotaManager owner, Long userId, Long sessionId) {
            this.owner = owner;
            this.userId = userId;
            this.sessionId = sessionId;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                owner.release(userId, sessionId);
            }
        }
    }
}
