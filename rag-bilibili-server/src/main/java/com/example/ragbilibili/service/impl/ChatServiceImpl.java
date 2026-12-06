package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import com.example.ragbilibili.config.ChatProperties;
import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.dto.sse.SseContentEvent;
import com.example.ragbilibili.dto.sse.SseEndEvent;
import com.example.ragbilibili.dto.sse.SseStartEvent;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.entity.MessageSource;
import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.MessageRole;
import com.example.ragbilibili.enums.SessionType;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.service.ChatService;
import com.example.ragbilibili.service.CitationService;
import com.example.ragbilibili.service.RetrievedSourceCandidate;
import com.example.ragbilibili.service.RetrievedSourceResolution;
import com.example.ragbilibili.service.RagDependencyProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class ChatServiceImpl implements ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatServiceImpl.class);

    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private MessageMapper messageMapper;

    @Autowired
    private VideoMapper videoMapper;

    @Autowired
    private RagDependencyProvider ragDependencyProvider;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CitationService citationService;

    @Autowired
    private AssistantMessageTxService assistantMessageTxService;

    @Autowired
    private ChatProperties chatProperties;

    @Autowired
    private ChatQuotaManager quotaManager;

    @Autowired
    private ChatPromptBudget promptBudget;

    @Autowired
    private RetrievalProperties retrievalProperties;

    @Autowired
    private ConversationRetrievalQuery retrievalQuery;

    @Autowired
    @Qualifier("taskExecutor")
    private TaskExecutor taskExecutor;

    private static final long SSE_TIMEOUT = 60000L;
    private static final int HISTORY_FETCH_LIMIT = 20;

    @Override
    public SseEmitter streamMessage(Long sessionId, String content, Long userId) {
        // 1. 验证会话
        Session session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }
        promptBudget.validateInput(content);

        DashVectorStore dashVectorStore = ragDependencyProvider.requireVectorStore();
        ChatClient.Builder chatClientBuilder = ragDependencyProvider.requireChatClientBuilder();
        ChatQuotaManager.Lease lease = quotaManager.acquire(userId, sessionId);
        try {
            return startStream(session, content, userId, dashVectorStore, chatClientBuilder, lease);
        } catch (RuntimeException error) {
            lease.close();
            throw error;
        }
    }

    private SseEmitter startStream(Session session, String content, Long userId,
                                   DashVectorStore dashVectorStore, ChatClient.Builder chatClientBuilder,
                                   ChatQuotaManager.Lease lease) {
        Long sessionId = session.getId();
        // 2. 保存用户消息
        Message userMessage = new Message();
        userMessage.setSessionId(sessionId);
        userMessage.setRole(MessageRole.USER.getCode());
        userMessage.setContent(content);
        userMessage.setCreateTime(LocalDateTime.now());
        messageMapper.insert(userMessage);

        // 3. 创建 SSE Emitter
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT);
        ChatStreamLifecycle lifecycle = new ChatStreamLifecycle(emitter, objectMapper, lease::close);

        // 4. 使用TaskExecutor异步处理
        Runnable generationTask = () -> {
            try {
                if (!lifecycle.isActive()) {
                    return;
                }
                // 5. 发送start事件
                SseStartEvent startEvent = new SseStartEvent(userMessage.getId());
                if (!lifecycle.send("start", startEvent)) {
                    return;
                }

                // 6. 在检索前读取有限历史，排除刚插入的当前用户消息。
                List<Message> historyMessages = messageMapper.selectRecentBeforeId(
                        sessionId, userMessage.getId(), HISTORY_FETCH_LIMIT);
                if (!lifecycle.isActive()) {
                    return;
                }
                String query = retrievalQuery.build(content, historyMessages);
                List<Document> relevantDocs = retrieveRelevantDocuments(session, query, userId, dashVectorStore);
                if (!lifecycle.isActive()) {
                    return;
                }

                RetrievedSourceResolution sourceResolution = citationService.resolve(relevantDocs, userId);
                List<RetrievedSourceCandidate> sourceCandidates = sourceResolution.candidates();

                // 7. 构建上下文
                String context = citationService.buildContext(relevantDocs, sourceResolution);

                // 9. 构建提示词
                String systemPrompt = buildSystemPrompt(context);
                List<org.springframework.ai.chat.messages.Message> springAiMessages =
                        promptBudget.selectHistory(systemPrompt, content, historyMessages);
                if (!lifecycle.isActive()) {
                    return;
                }

                // 10. 流式调用 LLM
                ChatClient chatClient = chatClientBuilder.build();
                Flux<ChatResponse> responseFlux = chatClient.prompt()
                        .system(systemPrompt)
                        .messages(springAiMessages)
                        .user(content)
                        .options(ChatOptions.builder().maxTokens(chatProperties.getReservedOutputTokens()).build())
                        .stream()
                        .chatResponse();

                // 11. 收集完整响应
                StringBuilder fullResponse = new StringBuilder();

                // 12. 流式发送
                BaseSubscriber<ChatResponse> subscriber = new BaseSubscriber<>() {
                    @Override
                    protected void hookOnNext(ChatResponse response) {
                        if (!lifecycle.isActive()) {
                            return;
                        }
                        String chunk = response.getResult().getOutput().getText();
                        if (chunk != null && !chunk.isEmpty()) {
                            fullResponse.append(chunk);
                            try {
                                lifecycle.send("content", new SseContentEvent(chunk));
                            } catch (Exception e) {
                                log.error("SSE发送失败", e);
                                lifecycle.fail(e);
                            }
                        }
                    }

                    @Override
                    protected void hookOnError(Throwable error) {
                        log.error("LLM调用失败", error);
                        lifecycle.fail(error);
                    }

                    @Override
                    protected void hookOnComplete() {
                        if (!lifecycle.beginSave()) {
                            return;
                        }
                        try {
                            // 13. 保存助手消息及实际引用的来源快照
                            List<MessageSource> citedSources = citationService.extractCitedSources(
                                    fullResponse.toString(), sourceCandidates);
                            Message assistantMessage = assistantMessageTxService.save(
                                    sessionId, userId, fullResponse.toString(), citedSources);

                            // 14. 提交成功后再构造并发送 end，传输失败不改变已保存的状态。
                            lifecycle.saved(() -> new SseEndEvent(
                                    assistantMessage.getId(),
                                    fullResponse.toString(),
                                    citationService.toResponses(citedSources)));
                            log.info("对话完成: sessionId={}, userId={}", sessionId, userId);
                        } catch (Exception e) {
                            log.error("保存回答或发送end事件失败", e);
                            lifecycle.fail(e);
                        }
                    }
                };
                // 先登记订阅，保证同步发布者在 subscribe 返回前发送失败时也能立即取消。
                lifecycle.setSubscription(subscriber);
                if (lifecycle.isActive()) {
                    responseFlux.subscribe(subscriber);
                }

            } catch (Exception e) {
                log.error("对话处理失败: sessionId={}, userId={}", sessionId, userId, e);
                lifecycle.fail(e);
            }
        };
        try {
            taskExecutor.execute(generationTask);
        } catch (RuntimeException error) {
            log.error("提交对话任务失败: sessionId={}, userId={}", sessionId, userId, error);
            lifecycle.fail(error);
        }

        return emitter;
    }

    /**
     * 检索相关文档
     */
    private List<Document> retrieveRelevantDocuments(Session session, String query, Long userId,
                                                      DashVectorStore dashVectorStore) {
        FilterExpressionBuilder filterExpressionBuilder = new FilterExpressionBuilder();

        if (session.getSessionType().equals(SessionType.SINGLE_VIDEO.getCode())) {
            Video video = videoMapper.selectById(session.getVideoId());
            if (video == null) {
                return List.of();
            }

            return dashVectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(query)
                            .topK(retrievalProperties.getTopK())
                            .similarityThreshold(retrievalProperties.getSimilarityThreshold())
                            .filterExpression(
                                    filterExpressionBuilder.and(
                                            filterExpressionBuilder.eq("userId", userId),
                                            filterExpressionBuilder.eq("bvid", video.getBvid())
                                    ).build()
                            )
                            .build()
            );
        } else {
            return dashVectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(query)
                            .topK(retrievalProperties.getTopK())
                            .similarityThreshold(retrievalProperties.getSimilarityThreshold())
                            .filterExpression(filterExpressionBuilder.eq("userId", userId).build())
                            .build()
            );
        }
    }

    /**
     * 构建上下文
     */
    private String buildContext(List<Document> documents) {
        if (documents.isEmpty()) {
            return "没有找到相关的视频内容。";
        }

        StringBuilder context = new StringBuilder();
        context.append("以下是相关的视频内容：\n\n");

        for (int i = 0; i < documents.size(); i++) {
            Document doc = documents.get(i);
            context.append(String.format("[片段 %d]\n", i + 1));
            context.append(doc.getText());
            context.append("\n\n");
        }

        return context.toString();
    }

    /**
     * 构建系统提示词
     */
    private String buildSystemPrompt(String context) {
        return String.format(
                "你是一个基于B站视频内容的智能问答助手。\n\n" +
                "你的任务是根据提供的视频内容片段，准确、详细地回答用户的问题。\n\n" +
                "注意事项：\n" +
                "1. 仅基于提供的视频内容回答问题\n" +
                "2. 如果视频内容中没有相关信息，请明确告知用户\n" +
                "3. 回答要准确、简洁、有条理\n" +
                "4. 每个有来源支持的关键结论必须在句末标注对应来源编号，例如 [1] 或 [1][2]\n" +
                "5. 只能使用上下文中存在的来源编号，不要编造编号；没有依据时不要添加引用\n\n" +
                "%s",
                context
        );
    }
}
