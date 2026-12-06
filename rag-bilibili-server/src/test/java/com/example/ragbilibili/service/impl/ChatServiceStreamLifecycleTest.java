package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.dto.response.MessageSourceResponse;
import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.entity.MessageSource;
import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.enums.SessionType;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.service.CitationService;
import com.example.ragbilibili.service.RagDependencyProvider;
import com.example.ragbilibili.service.RetrievedSourceResolution;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChatServiceStreamLifecycleTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private ChatServiceImpl service;
    private MessageMapper messageMapper;
    private DashVectorStore vectorStore;
    private AssistantMessageTxService assistantMessageTxService;
    private CitationService citationService;
    private ChatClient chatClient;
    private ChatProperties properties;
    private RetrievalProperties retrievalProperties;
    private ChatQuotaManager quotaManager;
    private MockedConstruction<SseEmitter> emitterConstruction;
    private final AtomicReference<Runnable> task = new AtomicReference<>();
    private final AtomicReference<Runnable> timeout = new AtomicReference<>();
    private final AtomicReference<Runnable> completion = new AtomicReference<>();
    private final AtomicReference<Consumer<Throwable>> transportError = new AtomicReference<>();
    private final List<String> events = new ArrayList<>();
    private String failingEvent;

    @BeforeEach
    void setUp() throws Exception {
        service = new ChatServiceImpl();
        SessionMapper sessionMapper = mock(SessionMapper.class);
        messageMapper = mock(MessageMapper.class);
        vectorStore = mock(DashVectorStore.class);
        assistantMessageTxService = mock(AssistantMessageTxService.class);
        citationService = mock(CitationService.class);
        RagDependencyProvider dependencies = mock(RagDependencyProvider.class);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        TaskExecutor executor = command -> task.set(command);
        properties = new ChatProperties();
        quotaManager = new ChatQuotaManager(properties);
        ReflectionTestUtils.setField(service, "sessionMapper", sessionMapper);
        ReflectionTestUtils.setField(service, "messageMapper", messageMapper);
        ReflectionTestUtils.setField(service, "ragDependencyProvider", dependencies);
        ReflectionTestUtils.setField(service, "objectMapper", objectMapper);
        ReflectionTestUtils.setField(service, "citationService", citationService);
        ReflectionTestUtils.setField(service, "assistantMessageTxService", assistantMessageTxService);
        ReflectionTestUtils.setField(service, "taskExecutor", executor);
        ReflectionTestUtils.setField(service, "chatProperties", properties);
        ReflectionTestUtils.setField(service, "quotaManager", quotaManager);
        ReflectionTestUtils.setField(service, "promptBudget", new ChatPromptBudget(properties));
        retrievalProperties = new RetrievalProperties();
        ReflectionTestUtils.setField(service, "retrievalProperties", retrievalProperties);
        ReflectionTestUtils.setField(service, "retrievalQuery", new ConversationRetrievalQuery(retrievalProperties));
        Session session = new Session();
        session.setId(10L);
        session.setUserId(7L);
        session.setSessionType(SessionType.ALL_VIDEOS.getCode());
        when(sessionMapper.selectById(10L)).thenReturn(session);
        when(dependencies.requireVectorStore()).thenReturn(vectorStore);
        when(dependencies.requireChatClientBuilder()).thenReturn(builder);
        when(builder.build()).thenReturn(chatClient);
        doAnswer(invocation -> {
            invocation.<Message>getArgument(0).setId(100L);
            return 1;
        }).when(messageMapper).insert(any());
        when(messageMapper.selectRecentBeforeId(10L, 100L, 20)).thenReturn(List.of());
        when(vectorStore.similaritySearch(any(org.springframework.ai.vectorstore.SearchRequest.class)))
                .thenReturn(List.of());
        when(citationService.resolve(anyList(), eq(7L)))
                .thenReturn(new RetrievedSourceResolution(List.of(), Set.of()));
        when(citationService.buildContext(anyList(), any())).thenReturn("字幕上下文");
        when(citationService.extractCitedSources(anyString(), anyList())).thenReturn(List.of());
        Message assistant = new Message();
        assistant.setId(101L);
        when(assistantMessageTxService.save(eq(10L), eq(7L), anyString(), anyList()))
                .thenReturn(assistant);
        emitterConstruction = mockConstruction(SseEmitter.class, (emitter, context) -> {
            doAnswer(call -> { timeout.set(call.getArgument(0)); return null; })
                    .when(emitter).onTimeout(any());
            doAnswer(call -> { completion.set(call.getArgument(0)); return null; })
                    .when(emitter).onCompletion(any());
            doAnswer(call -> { transportError.set(call.getArgument(0)); return null; })
                    .when(emitter).onError(any());
            doAnswer(call -> {
                StringBuilder encoded = new StringBuilder();
                call.<SseEmitter.SseEventBuilder>getArgument(0).build()
                        .forEach(part -> encoded.append(part.getData()));
                String event = encoded.toString();
                if (failingEvent != null && event.startsWith("event:" + failingEvent + "\n")) {
                    throw new IOException("连接已关闭");
                }
                events.add(event);
                return null;
            }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        });
    }

    @AfterEach
    void tearDown() {
        emitterConstruction.close();
    }

    @Test
    void sendsEndOnlyAfterSavingAnswerAndItsSources() throws Exception {
        MessageSource source = new MessageSource();
        source.setCitationIndex(1);
        MessageSourceResponse sourceResponse = new MessageSourceResponse();
        sourceResponse.setIndex(1);
        when(citationService.extractCitedSources("完整回答[1]", List.of())).thenReturn(List.of(source));
        when(citationService.toResponses(List.of(source))).thenReturn(List.of(sourceResponse));
        SseEmitter emitter = start(Flux.just(response("完整"), response("回答[1]")));

        task.get().run();

        verify(assistantMessageTxService).save(10L, 7L, "完整回答[1]", List.of(source));
        assertThat(eventNames()).containsExactly("start", "content", "content", "end");
        JsonNode end = eventPayload("end");
        assertThat(end.path("assistantMessageId").asLong()).isEqualTo(101L);
        assertThat(end.path("fullContent").asText()).isEqualTo("完整回答[1]");
        assertThat(end.path("sources").get(0).path("index").asInt()).isEqualTo(1);
        completion.get().run();
        verify(emitter).complete();
        verify(emitter, never()).completeWithError(any());
        assertQuotaAvailable();
    }

    @Test
    void timeoutCancelsModelAndDoesNotSavePartialAnswer() {
        AtomicBoolean cancelled = new AtomicBoolean();
        Sinks.Many<ChatResponse> sink = Sinks.many().unicast().onBackpressureBuffer();
        SseEmitter emitter = start(sink.asFlux().doOnCancel(() -> cancelled.set(true)));
        task.get().run();
        sink.tryEmitNext(response("部分回答"));

        timeoutCallback().run();
        timeoutCallback().run();
        sink.tryEmitComplete();

        assertThat(cancelled).isTrue();
        assertThat(eventNames()).doesNotContain("end");
        verifyNoInteractions(assistantMessageTxService);
        verify(emitter, times(1)).completeWithError(any());
        assertQuotaAvailable();
    }

    @Test
    void completionCallbackCancelsDisconnectedModel() {
        AtomicBoolean cancelled = new AtomicBoolean();
        start(Flux.<ChatResponse>never().doOnCancel(() -> cancelled.set(true)));
        task.get().run();

        assertThat(completion.get()).isNotNull();
        completion.get().run();

        assertThat(cancelled).isTrue();
        verifyNoInteractions(assistantMessageTxService);
    }

    @Test
    void timeoutCancelsUpstreamBeforeWaitingForBlockedNetworkWrite() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch releaseWrite = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        Sinks.Many<ChatResponse> sink = Sinks.many().unicast().onBackpressureBuffer();
        SseEmitter emitter = start(sink.asFlux().doOnCancel(cancelled::countDown));
        task.get().run();
        doAnswer(call -> {
            writing.countDown();
            assertThat(releaseWrite.await(5, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> sink.tryEmitNext(response("回答")));
        CompletableFuture<Void> expiring = null;
        try {
            assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
            expiring = CompletableFuture.runAsync(timeoutCallback());
            assertThat(cancelled.await(2, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseWrite.countDown();
        }
        writer.get(5, TimeUnit.SECONDS);
        if (expiring != null) {
            expiring.get(5, TimeUnit.SECONDS);
        }
        verifyNoInteractions(assistantMessageTxService);
    }

    @Test
    void transportErrorCancelsModelWithoutTryingToSendAnotherEvent() {
        AtomicBoolean cancelled = new AtomicBoolean();
        start(Flux.<ChatResponse>never().doOnCancel(() -> cancelled.set(true)));
        task.get().run();

        assertThat(transportError.get()).isNotNull();
        transportError.get().accept(new IOException("断开"));

        assertThat(cancelled).isTrue();
        assertThat(eventNames()).containsExactly("start");
        verifyNoInteractions(assistantMessageTxService);
    }

    @Test
    void timeoutBeforeQueuedTaskRunsSkipsRetrievalAndModel() {
        start(Flux.never());

        timeoutCallback().run();
        task.get().run();

        verifyNoInteractions(vectorStore, assistantMessageTxService);
        verify(chatClient, never()).prompt();
        assertThat(eventNames()).doesNotContain("start", "content", "end");
    }

    @Test
    void cancellationDuringRetrievalDoesNotStartModelAfterRetrievalReturns() throws Exception {
        CountDownLatch retrieving = new CountDownLatch(1);
        CountDownLatch releaseRetrieval = new CountDownLatch(1);
        when(vectorStore.similaritySearch(any(org.springframework.ai.vectorstore.SearchRequest.class)))
                .thenAnswer(call -> {
                    retrieving.countDown();
                    assertThat(releaseRetrieval.await(5, TimeUnit.SECONDS)).isTrue();
                    return List.of();
                });
        start(Flux.never());
        CompletableFuture<Void> work = CompletableFuture.runAsync(() -> task.get().run());
        try {
            assertThat(retrieving.await(5, TimeUnit.SECONDS)).isTrue();
            completion.get().run();
        } finally {
            releaseRetrieval.countDown();
        }
        work.get(5, TimeUnit.SECONDS);

        verify(chatClient, never()).prompt();
        verifyNoInteractions(assistantMessageTxService);
        assertThat(eventNames()).containsExactly("start");
    }

    @Test
    void cancellationDuringHistoryReadSkipsRetrievalAfterTheDatabaseReturns() {
        when(messageMapper.selectRecentBeforeId(10L, 100L, 20)).thenAnswer(call -> {
            completion.get().run();
            return List.of();
        });
        start(Flux.never());

        task.get().run();

        verifyNoInteractions(vectorStore, assistantMessageTxService);
        verify(chatClient, never()).prompt();
        assertThat(eventNames()).containsExactly("start");
        assertQuotaAvailable();
    }

    @Test
    void sendFailureCancelsEvenWhenSourceEmitsSynchronouslyDuringSubscribe() {
        AtomicBoolean cancelled = new AtomicBoolean();
        failingEvent = "content";
        SseEmitter emitter = start(Flux.create(sink -> {
            sink.onCancel(() -> cancelled.set(true));
            sink.next(response("第一段"));
            sink.next(response("第二段"));
            sink.complete();
        }));

        task.get().run();

        assertThat(cancelled).isTrue();
        verifyNoInteractions(assistantMessageTxService);
        assertThat(eventNames()).doesNotContain("end");
        verify(emitter, times(1)).completeWithError(any());
    }

    @Test
    void modelErrorSendsOneErrorWithoutSavingPartialAnswer() {
        SseEmitter emitter = start(Flux.concat(Flux.just(response("部分回答")),
                Flux.error(new IllegalStateException("模型调用失败"))));

        task.get().run();

        assertThat(eventNames()).containsExactly("start", "content", "error");
        verifyNoInteractions(assistantMessageTxService);
        verify(emitter, times(1)).completeWithError(any());
        assertQuotaAvailable();
    }

    @Test
    void saveFailureSendsErrorInsteadOfEnd() {
        when(assistantMessageTxService.save(eq(10L), eq(7L), anyString(), anyList()))
                .thenThrow(new IllegalStateException("保存失败"));
        SseEmitter emitter = start(Flux.just(response("完整回答")));

        task.get().run();

        assertThat(eventNames()).containsExactly("start", "content", "error");
        verify(emitter, times(1)).completeWithError(any());
        assertQuotaAvailable();
    }

    @Test
    void timeoutDuringAtomicSaveSuppressesEndAndDoesNotRepeatSave() throws Exception {
        CountDownLatch saving = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);
        when(assistantMessageTxService.save(eq(10L), eq(7L), anyString(), anyList()))
                .thenAnswer(call -> {
                    saving.countDown();
                    assertThat(allowCommit.await(5, TimeUnit.SECONDS)).isTrue();
                    Message message = new Message();
                    message.setId(101L);
                    return message;
                });
        Sinks.Many<ChatResponse> sink = Sinks.many().unicast().onBackpressureBuffer();
        SseEmitter emitter = start(sink.asFlux());
        task.get().run();
        sink.tryEmitNext(response("完整回答"));
        CompletableFuture<Void> generation = CompletableFuture.runAsync(sink::tryEmitComplete);
        try {
            assertThat(saving.await(5, TimeUnit.SECONDS)).isTrue();
            timeoutCallback().run();
            assertThatThrownBy(() -> quotaManager.acquire(7L, 10L))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(1006);
        } finally {
            allowCommit.countDown();
        }
        generation.get(5, TimeUnit.SECONDS);

        verify(assistantMessageTxService, times(1)).save(10L, 7L, "完整回答", List.of());
        assertThat(eventNames()).doesNotContain("end");
        verify(emitter, never()).complete();
        verify(emitter, times(1)).completeWithError(any());
        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    void endSendFailureDoesNotSaveAnswerTwiceOrSendErrorAfterCommit() {
        failingEvent = "end";
        SseEmitter emitter = start(Flux.just(response("完整回答")));

        task.get().run();

        verify(assistantMessageTxService, times(1)).save(10L, 7L, "完整回答", List.of());
        assertThat(eventNames()).containsExactly("start", "content");
        verify(emitter, times(1)).completeWithError(any());
        assertQuotaAvailable();
    }

    @Test
    void rejectsTokenLimitBeforeSavingUserMessageOrTakingQuota() {
        properties.setMaxInputTokens(1);

        assertThatThrownBy(() -> service.streamMessage(10L, "这是一条明显超出单个token的消息", 7L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        verify(messageMapper, never()).insert(any());
        try (ChatQuotaManager.Lease ignored = quotaManager.acquire(7L, 10L)) {
            assertThat(ignored).isNotNull();
        }
    }

    @Test
    void busySessionRejectsBeforeSavingUserMessage() {
        try (ChatQuotaManager.Lease ignored = quotaManager.acquire(7L, 10L)) {
            assertThatThrownBy(() -> service.streamMessage(10L, "问题", 7L))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(1006);
        }
        verify(messageMapper, never()).insert(any());
    }

    @Test
    void cancellationReleasesQuotaExactlyOnce() {
        start(Flux.never());
        task.get().run();
        assertThatThrownBy(() -> quotaManager.acquire(7L, 10L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(1006);
        completion.get().run();
        completion.get().run();

        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            completion.get().run();
            assertThatThrownBy(() -> quotaManager.acquire(7L, 10L))
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(1006);
        }
    }

    @Test
    void insertFailureReturnsQuotaToPool() {
        doThrow(new IllegalStateException("数据库不可用")).when(messageMapper).insert(any());

        assertThatThrownBy(() -> service.streamMessage(10L, "问题", 7L))
                .isInstanceOf(IllegalStateException.class);

        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    void taskSubmissionFailureSendsErrorAndReturnsQuota() {
        ReflectionTestUtils.setField(service, "taskExecutor", (TaskExecutor) command -> {
            throw new org.springframework.core.task.TaskRejectedException("线程池关闭");
        });

        SseEmitter emitter = service.streamMessage(10L, "问题", 7L);

        assertThat(eventNames()).containsExactly("error");
        verify(emitter).completeWithError(any());
        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    void mandatoryPromptOverBudgetDoesNotStartModelAndReturnsQuota() {
        properties.setPromptTokens(properties.getReservedOutputTokens() + 1);
        start(Flux.never());

        task.get().run();

        assertThat(eventNames()).containsExactly("start", "error");
        verify(chatClient, never()).prompt();
        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    void usesCurrentMessageAsHistoryBoundaryAndConstrainsOutputTokens() {
        properties.setReservedOutputTokens(321);
        start(Flux.just(response("完整回答")));

        task.get().run();

        verify(messageMapper).selectRecentBeforeId(10L, 100L, 20);
        verify(messageMapper, never()).selectBySessionId(anyLong());
        ArgumentCaptor<ChatOptions> options = ArgumentCaptor.forClass(ChatOptions.class);
        verify(chatClient.prompt().system(anyString()).messages(anyList()).user(anyString()))
                .options(options.capture());
        assertThat(options.getValue().getMaxTokens()).isEqualTo(321);
        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    @Test
    void enabledFollowUpHistoryOnlyChangesRetrievalAndKeepsTheCurrentModelQuestion() {
        retrievalProperties.setFollowUpHistoryEnabled(true);
        Message question = new Message();
        question.setId(98L);
        question.setRole("USER");
        question.setContent("OPPO Find X9s Pro 的影像怎么样？");
        Message answer = new Message();
        answer.setId(99L);
        answer.setRole("ASSISTANT");
        answer.setContent("这段视频介绍了这款手机的影像。");
        when(messageMapper.selectRecentBeforeId(10L, 100L, 20)).thenReturn(List.of(question, answer));
        start("它的主摄有什么特点？", Flux.just(response("完整回答")));

        task.get().run();

        ArgumentCaptor<org.springframework.ai.vectorstore.SearchRequest> request =
                ArgumentCaptor.forClass(org.springframework.ai.vectorstore.SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        assertThat(request.getValue().getQuery()).isEqualTo(
                "历史问题：OPPO Find X9s Pro 的影像怎么样？\n当前追问：它的主摄有什么特点？");
        verify(chatClient.prompt().system(anyString()).messages(anyList())).user("它的主摄有什么特点？");
        verify(messageMapper, times(1)).selectRecentBeforeId(10L, 100L, 20);
    }

    @Test
    void savedAnswerReleasesQuotaBeforeBlockedEndWrite() throws Exception {
        CountDownLatch writingEnd = new CountDownLatch(1);
        CountDownLatch releaseWrite = new CountDownLatch(1);
        SseEmitter emitter = start(Flux.just(response("完整回答")));
        doAnswer(call -> {
            StringBuilder encoded = new StringBuilder();
            call.<SseEmitter.SseEventBuilder>getArgument(0).build()
                    .forEach(part -> encoded.append(part.getData()));
            if (encoded.toString().startsWith("event:end\n")) {
                writingEnd.countDown();
                assertThat(releaseWrite.await(5, TimeUnit.SECONDS)).isTrue();
            }
            return null;
        }).when(emitter).send(any(SseEmitter.SseEventBuilder.class));
        CompletableFuture<Void> generation = CompletableFuture.runAsync(() -> task.get().run());
        try {
            assertThat(writingEnd.await(5, TimeUnit.SECONDS)).isTrue();
            assertQuotaAvailable();
        } finally {
            releaseWrite.countDown();
        }
        generation.get(5, TimeUnit.SECONDS);
        verify(assistantMessageTxService).save(10L, 7L, "完整回答", List.of());
    }

    private void assertQuotaAvailable() {
        try (ChatQuotaManager.Lease next = quotaManager.acquire(7L, 10L)) {
            assertThat(next).isNotNull();
        }
    }

    private SseEmitter start(Flux<ChatResponse> responses) {
        return start("问题", responses);
    }

    private SseEmitter start(String content, Flux<ChatResponse> responses) {
        when(chatClient.prompt().system(anyString()).messages(anyList()).user(anyString())
                .options(any(ChatOptions.class)).stream().chatResponse()).thenReturn(responses);
        clearInvocations(chatClient.prompt().system(anyString()).messages(anyList()).user(anyString()));
        clearInvocations(chatClient);
        return service.streamMessage(10L, content, 7L);
    }

    private Runnable timeoutCallback() {
        assertThat(timeout.get()).as("SSE must register a timeout callback").isNotNull();
        return timeout.get();
    }

    private List<String> eventNames() {
        return events.stream().map(event -> event.substring(6, event.indexOf('\n'))).toList();
    }

    private JsonNode eventPayload(String name) throws Exception {
        String event = events.stream().filter(value -> value.startsWith("event:" + name + "\n"))
                .findFirst().orElseThrow();
        return objectMapper.readTree(event.substring(event.indexOf("data:") + 5).trim());
    }

    private static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }
}
