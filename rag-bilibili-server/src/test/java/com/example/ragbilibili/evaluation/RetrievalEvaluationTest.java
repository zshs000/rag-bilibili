package com.example.ragbilibili.evaluation;

import com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeConnectionProperties;
import com.alibaba.cloud.ai.autoconfigure.dashscope.DashScopeEmbeddingProperties;
import com.alibaba.cloud.ai.dashscope.embedding.DashScopeEmbeddingOptions;
import com.example.ragbilibili.config.DashScopeEmbeddingConfig;
import com.example.ragbilibili.config.DashVectorConfig;
import com.example.ragbilibili.config.DashVectorProperties;
import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.entity.Message;
import com.example.ragbilibili.service.impl.ConversationRetrievalQuery;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** 显式启用后调用真实 Embedding 和专用 DashVector collection，不连接业务数据库。 */
@EnabledIfEnvironmentVariable(named = "RUN_RETRIEVAL_EVAL", matches = "true")
class RetrievalEvaluationTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void comparesCurrentQuestionWithBoundedHistoryAndRetrievalParameters() throws Exception {
        Fixture fixture;
        try (var input = getClass().getResourceAsStream("/retrieval-eval/cases.json")) {
            fixture = mapper.readValue(input, Fixture.class);
        }
        String collectionName = requiredEnvironment("RETRIEVAL_EVAL_COLLECTION");
        assertThat(collectionName).as("使用预先创建的专用评测 collection")
                .startsWith("retrieval_eval_");
        DashVectorProperties vectorProperties = new DashVectorProperties();
        vectorProperties.setApiKey(requiredEnvironment("DASHVECTOR_API_KEY"));
        vectorProperties.setEndpoint(requiredEnvironment("DASHVECTOR_ENDPOINT"));
        vectorProperties.setCollection(collectionName);
        DashScopeConnectionProperties connection = new DashScopeConnectionProperties();
        connection.setApiKey(requiredEnvironment("DASHSCOPE_API_KEY"));
        DashScopeEmbeddingProperties embeddingProperties = new DashScopeEmbeddingProperties();
        DashScopeEmbeddingOptions options = new DashScopeEmbeddingOptions();
        options.setModel("text-embedding-v4");
        options.setDimensions(1024);
        embeddingProperties.setOptions(options);
        embeddingProperties.setMetadataMode(MetadataMode.EMBED);
        var embeddingModel = new DashScopeEmbeddingConfig().dashscopeEmbeddingModel(connection, embeddingProperties);
        DashVectorConfig config = new DashVectorConfig();
        var client = config.dashVectorClient(vectorProperties);
        DashVectorStore store = config.dashVectorStore(config.dashVectorCollection(client, vectorProperties),
                embeddingModel, vectorProperties, embeddingProperties);

        String run = UUID.randomUUID().toString().substring(0, 8);
        long userId = -System.currentTimeMillis();
        Map<String, String> ids = new LinkedHashMap<>();
        List<Document> documents = fixture.documents().stream().map(snippet -> {
            String id = "retrieval-eval-" + run + "-" + snippet.id();
            ids.put(id, snippet.id());
            return Document.builder().id(id).text(snippet.text())
                    .metadata(Map.of("userId", userId, "bvid", snippet.bvid())).build();
        }).toList();
        List<Map<String, Object>> reports = new ArrayList<>();
        try {
            store.add(documents);
            awaitIndexed(store, documents, userId);
            for (boolean history : List.of(false, true)) {
                for (int topK : List.of(3, 5)) {
                    for (double threshold : List.of(0.0, 0.25)) {
                        reports.add(evaluate(store, fixture, ids, userId, history, topK, threshold));
                    }
                }
            }
            Path output = Path.of("target", "retrieval-eval", run);
            Files.createDirectories(output);
            mapper.writerWithDefaultPrettyPrinter().writeValue(output.resolve("report.json").toFile(), Map.of(
                    "createdAt", Instant.now().toString(), "collection", collectionName,
                    "model", "text-embedding-v4", "dimensions", 1024, "metric", "cosine",
                    "datasetDescription", fixture.description(), "variants", reports));
            System.out.println("Retrieval evaluation: " + output.resolve("report.json").toAbsolutePath());
        } finally {
            // 即使某次请求失败，也使用本轮已知 ID 补偿部分写入。
            store.delete(new ArrayList<>(ids.keySet()));
        }
    }

    private Map<String, Object> evaluate(DashVectorStore store, Fixture fixture, Map<String, String> ids,
                                         long userId, boolean history, int topK, double threshold) {
        RetrievalProperties properties = new RetrievalProperties();
        properties.setFollowUpHistoryEnabled(history);
        ConversationRetrievalQuery queryBuilder = new ConversationRetrievalQuery(properties);
        List<Map<String, Object>> rankings = new ArrayList<>();
        Map<String, List<RetrievalEvalMetrics.Judgement>> grouped = new LinkedHashMap<>();
        for (EvalCase sample : fixture.cases()) {
            List<Message> messages = new ArrayList<>();
            long id = 1;
            for (Turn turn : sample.history()) {
                messages.add(message(id++, "USER", turn.user()));
                messages.add(message(id++, "ASSISTANT", turn.assistant()));
            }
            String query = queryBuilder.build(sample.question(), messages);
            long started = System.nanoTime();
            List<Document> found = store.similaritySearch(SearchRequest.builder().query(query).topK(topK)
                    .similarityThreshold(threshold).filterExpression(filter(userId, sample.bvid())).build());
            double elapsedMillis = (System.nanoTime() - started) / 1_000_000.0;
            List<String> retrieved = found.stream().map(document -> ids.get(document.getId())).toList();
            assertThat(retrieved).as("查询只能返回本轮 userId 的样例").doesNotContainNull();
            var judgement = new RetrievalEvalMetrics.Judgement(sample.expectedIds(), retrieved);
            grouped.computeIfAbsent("all", ignored -> new ArrayList<>()).add(judgement);
            grouped.computeIfAbsent(sample.group(), ignored -> new ArrayList<>()).add(judgement);
            rankings.add(Map.of("caseId", sample.id(), "group", sample.group(), "query", query,
                    "expectedIds", sample.expectedIds(), "retrievedIds", retrieved,
                    "scores", found.stream().map(document -> document.getMetadata().get("score")).toList(),
                    "elapsedMillis", elapsedMillis));
        }
        Map<String, RetrievalEvalMetrics.Metrics> metrics = new LinkedHashMap<>();
        grouped.forEach((group, judgements) -> metrics.put(group, RetrievalEvalMetrics.score(judgements)));
        return Map.of("historyEnabled", history, "topK", topK, "similarityThreshold", threshold,
                "metrics", metrics, "rankings", rankings);
    }

    private void awaitIndexed(DashVectorStore store, List<Document> documents, long userId) throws Exception {
        var expected = documents.stream().map(Document::getId).collect(Collectors.toSet());
        for (int attempt = 0; attempt < 20; attempt++) {
            var actual = store.similaritySearch(SearchRequest.builder().query(documents.get(0).getText())
                            .topK(50).similarityThreshold(0).filterExpression(filter(userId, null)).build())
                    .stream().map(Document::getId).collect(Collectors.toSet());
            if (actual.equals(expected)) {
                return;
            }
            Thread.sleep(500);
        }
        throw new IllegalStateException("评测片段未全部可检索，停止计分");
    }

    private Filter.Expression filter(long userId, String bvid) {
        FilterExpressionBuilder builder = new FilterExpressionBuilder();
        return bvid == null ? builder.eq("userId", userId).build()
                : builder.and(builder.eq("userId", userId), builder.eq("bvid", bvid)).build();
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        assertThat(value).as("环境变量 %s", name).isNotBlank();
        return value;
    }

    private static Message message(long id, String role, String content) {
        Message message = new Message();
        message.setId(id);
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    record Fixture(String description, List<Snippet> documents, List<EvalCase> cases) {
    }

    record Snippet(String id, String bvid, String source, int firstLine, int lastLine, String text) {
    }

    record EvalCase(String id, String group, String bvid, String question, List<Turn> history, List<String> expectedIds) {
    }

    record Turn(String user, String assistant) {
    }
}
