package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.dto.sse.SseEndEvent;
import com.example.ragbilibili.dto.sse.SseErrorEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.Disposables;

import java.io.IOException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** 协调单轮生成、原子保存与 SSE 连接的结束。 */
final class ChatStreamLifecycle {
    private enum State { ACTIVE, SAVING, COMPLETED, FAILED, CANCELLED }

    private final SseEmitter emitter;
    private final ObjectMapper objectMapper;
    private final AtomicReference<State> state = new AtomicReference<>(State.ACTIVE);
    private final Disposable.Swap subscription = Disposables.swap();
    private final Runnable onTerminal;
    private final Object transportLock = new Object();
    private boolean transportClosed;

    ChatStreamLifecycle(SseEmitter emitter, ObjectMapper objectMapper, Runnable onTerminal) {
        this.emitter = emitter;
        this.objectMapper = objectMapper;
        this.onTerminal = onTerminal;
        emitter.onTimeout(() -> closeWithError(new TimeoutException("回答生成超时")));
        emitter.onCompletion(this::disconnect);
        emitter.onError(ignored -> disconnect());
    }

    boolean isActive() {
        return state.get() == State.ACTIVE;
    }

    void setSubscription(Disposable disposable) {
        subscription.update(disposable);
    }

    boolean send(String name, Object payload) throws IOException {
        String json = objectMapper.writeValueAsString(payload);
        try {
            synchronized (transportLock) {
                if (transportClosed) {
                    return false;
                }
                emitter.send(SseEmitter.event().name(name).data(json));
                return true;
            }
        } catch (IOException | RuntimeException error) {
            closeWithError(error);
            throw error;
        }
    }

    boolean beginSave() {
        return state.compareAndSet(State.ACTIVE, State.SAVING);
    }

    void saved(Supplier<SseEndEvent> endEvent) throws IOException {
        if (!state.compareAndSet(State.SAVING, State.COMPLETED)) {
            return;
        }
        onTerminal.run();
        try {
            synchronized (transportLock) {
                if (!transportClosed && send("end", endEvent.get())) {
                    transportClosed = true;
                    emitter.complete();
                }
            }
        } catch (IOException | RuntimeException error) {
            closeWithError(error);
            throw error;
        } finally {
            subscription.dispose();
        }
    }

    void fail(Throwable error) {
        if (!state.compareAndSet(State.ACTIVE, State.FAILED)
                && !state.compareAndSet(State.SAVING, State.FAILED)) {
            return;
        }
        onTerminal.run();
        try {
            send("error", new SseErrorEvent(error.getMessage() == null ? "处理失败" : error.getMessage()));
        } catch (Exception ignored) {
            // 连接已失败，保留最初触发结束的异常。
        } finally {
            closeWithError(error);
        }
    }

    private void closeWithError(Throwable error) {
        // 取消不等待网络写返回；传输收尾仍与发送互斥。
        if (state.compareAndSet(State.ACTIVE, State.CANCELLED)) {
            onTerminal.run();
        }
        subscription.dispose();
        boolean close;
        synchronized (transportLock) {
            close = !transportClosed;
            transportClosed = true;
        }
        if (close) {
            emitter.completeWithError(error);
        }
    }

    private void disconnect() {
        // 已开始的保存事务允许在断开后完成。
        if (state.compareAndSet(State.ACTIVE, State.CANCELLED)) {
            onTerminal.run();
        }
        subscription.dispose();
        synchronized (transportLock) {
            transportClosed = true;
        }
    }
}
