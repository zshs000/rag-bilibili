package com.example.ragbilibili.vectorstore.dashvector;

import com.aliyun.dashvector.DashVectorCollection;
import com.aliyun.dashvector.models.Doc;
import com.aliyun.dashvector.models.DocOpResult;
import com.aliyun.dashvector.models.Vector;
import com.aliyun.dashvector.models.requests.DeleteDocRequest;
import com.aliyun.dashvector.models.requests.QueryDocRequest;
import com.aliyun.dashvector.models.requests.UpsertDocRequest;
import com.aliyun.dashvector.models.responses.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.util.Assert;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public class DashVectorStore implements VectorStore {
    private final DashVectorCollection collection;
    private final String collectionName;
    private final EmbeddingModel embeddingModel;
    private final int defaultTopK;
    private final double defaultSimilarityThreshold;
    private final String metric;
    private final DashVectorFilterExpressionConverter filterExpressionConverter;
    private final BatchSettings batchSettings;
    private final TokenCountEstimator tokenCountEstimator;

    private static final Logger logger = LoggerFactory.getLogger(DashVectorStore.class);

    public DashVectorStore(DashVectorCollection collection, String collectionName, EmbeddingModel embeddingModel,
                           int defaultTopK, double defaultSimilarityThreshold, String metric) {
        this(collection, collectionName, embeddingModel, defaultTopK, defaultSimilarityThreshold, metric,
                new BatchSettings(10, 6000, 10, MetadataMode.EMBED, null));
    }

    public DashVectorStore(DashVectorCollection collection, String collectionName, EmbeddingModel embeddingModel,
                           int defaultTopK, double defaultSimilarityThreshold, String metric, BatchSettings batchSettings) {
        this(collection, collectionName, embeddingModel, defaultTopK, defaultSimilarityThreshold, metric,
                batchSettings, new JTokkitTokenCountEstimator());
    }

    DashVectorStore(DashVectorCollection collection, String collectionName, EmbeddingModel embeddingModel,
                    int defaultTopK, double defaultSimilarityThreshold, String metric, BatchSettings batchSettings,
                    TokenCountEstimator tokenCountEstimator) {
        this.collection = collection;
        this.collectionName = collectionName;
        this.embeddingModel = embeddingModel;
        this.defaultTopK = defaultTopK;
        this.defaultSimilarityThreshold = defaultSimilarityThreshold;
        this.metric = metric == null ? "cosine" : metric;
        this.filterExpressionConverter = new DashVectorFilterExpressionConverter();
        this.batchSettings = batchSettings;
        this.tokenCountEstimator = tokenCountEstimator;
    }

    public record BatchSettings(int embeddingBatchSize, int maxBatchTokens, int upsertBatchSize,
                                MetadataMode metadataMode, Integer dimensions) {
        public BatchSettings {
            Assert.isTrue(embeddingBatchSize > 0, "embeddingBatchSize must be positive");
            Assert.isTrue(maxBatchTokens > 0, "maxBatchTokens must be positive");
            Assert.isTrue(upsertBatchSize > 0, "upsertBatchSize must be positive");
            Assert.notNull(metadataMode, "metadataMode must not be null");
            Assert.isTrue(dimensions == null || dimensions > 0, "dimensions must be positive");
        }
    }

    @Override
    public String getName() {
        return collectionName;
    }

    @Override
    public void add(List<Document> documents) {
        if (CollectionUtils.isEmpty(documents)) {
            return;
        }

        List<Document> batch = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        long batchTokens = 0;
        Integer dimensions = batchSettings.dimensions();
        for (Document document : documents) {
            String text = document.getFormattedContent(batchSettings.metadataMode());
            int tokens = tokenCountEstimator.estimate(text);
            if (tokens > batchSettings.maxBatchTokens()) {
                throw new IllegalArgumentException("Document exceeds embedding batch token budget: " + document.getId());
            }
            if (!batch.isEmpty() && (batch.size() >= batchSettings.embeddingBatchSize()
                    || batchTokens + tokens > batchSettings.maxBatchTokens())) {
                dimensions = embedAndUpsert(batch, texts, dimensions);
                batch.clear();
                texts.clear();
                batchTokens = 0;
            }
            batch.add(document);
            texts.add(text);
            batchTokens += tokens;
        }
        if (!batch.isEmpty()) {
            embedAndUpsert(batch, texts, dimensions);
        }
    }

    private int embedAndUpsert(List<Document> documents, List<String> texts, Integer expectedDimensions) {
        // 该批量入口沿用 DashScope 配置的模型、维度和文本类型。
        EmbeddingResponse embeddingResponse = embeddingModel.embedForResponse(List.copyOf(texts));
        List<Embedding> results = embeddingResponse.getResults();
        if (results.size() != documents.size()) {
            throw new IllegalStateException("Embedding result count does not match document count");
        }
        float[][] embeddings = new float[documents.size()][];
        Integer dimensions = expectedDimensions;
        for (Embedding result : results) {
            int index = result.getIndex();
            if (index < 0 || index >= documents.size() || embeddings[index] != null) {
                throw new IllegalStateException("Embedding result index is invalid or duplicated: " + index);
            }
            float[] embedding = result.getOutput();
            if (embedding.length == 0 || (dimensions != null && embedding.length != dimensions)) {
                throw new IllegalStateException("Embedding dimensions do not match the configured collection");
            }
            dimensions = embedding.length;
            embeddings[index] = embedding;
        }

        List<Doc> docs = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            Document document = documents.get(i);
            float[] embedding = embeddings[i];
            List<Float> vectorValues = new ArrayList<>(embedding.length);
            for (float value : embedding) {
                vectorValues.add(value);
            }

            Doc.DocBuilder builder = Doc.builder()
                    .vector(Vector.builder().value(vectorValues).build())
                    .field("content", document.getText());

            if (document.getId() != null && !document.getId().isBlank()) {
                builder.id(document.getId());
            }
            if (document.getMetadata() != null && !document.getMetadata().isEmpty()) {
                builder.fields(document.getMetadata());
            }
            docs.add(builder.build());
            if (docs.size() == batchSettings.upsertBatchSize()) {
                upsertBatch(docs);
                docs.clear();
            }
        }
        if (!docs.isEmpty()) {
            upsertBatch(docs);
        }
        return dimensions;
    }

    private void upsertBatch(List<Doc> docs) {
        Response<List<DocOpResult>> response = collection.upsert(
                UpsertDocRequest.builder().docs(List.copyOf(docs)).build());
        if (!Boolean.TRUE.equals(response.isSuccess())) {
            throw new IllegalStateException("Failed to upsert documents to DashVector: " + response.getMessage());
        }
        List<DocOpResult> results = response.getOutput();
        if (results == null || results.size() != docs.size()) {
            throw new IllegalStateException("DashVector did not confirm every document write");
        }
        Set<String> expectedIds = docs.stream().map(Doc::getId).collect(Collectors.toCollection(HashSet::new));
        for (DocOpResult result : results) {
            if (result.getCode() != com.aliyun.dashvector.common.ErrorCode.SUCCESS.getCode()) {
                throw new IllegalStateException("DashVector document write failed: id=" + result.getId()
                        + ", code=" + result.getCode() + ", message=" + result.getMessage());
            }
            if (!expectedIds.remove(result.getId())) {
                throw new IllegalStateException("DashVector returned an unexpected document write result");
            }
        }
    }

    @Override
    public void delete(List<String> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }

        DeleteDocRequest request = DeleteDocRequest.builder().ids(ids).build();
        Response<List<DocOpResult>> response = collection.delete(request);

        if (!Boolean.TRUE.equals(response.isSuccess())) {
            throw new IllegalStateException("Failed to delete documents from DashVector: " + response.getMessage());
        }
        List<DocOpResult> results = response.getOutput();
        if (results == null || results.size() != ids.size()) {
            throw new IllegalStateException("DashVector did not confirm every document deletion");
        }
        Set<String> expectedIds = new HashSet<>(ids);
        for (DocOpResult result : results) {
            // 已不存在的 ID 同样满足补偿任务的删除目标，允许重复消费。
            if (result.getCode() != com.aliyun.dashvector.common.ErrorCode.SUCCESS.getCode()
                    && result.getCode() != com.aliyun.dashvector.common.ErrorCode.INEXISTENT_KEY.getCode()) {
                throw new IllegalStateException("DashVector document deletion failed: id=" + result.getId()
                        + ", code=" + result.getCode() + ", message=" + result.getMessage());
            }
            if (!expectedIds.remove(result.getId())) {
                throw new IllegalStateException("DashVector returned an unexpected document deletion result");
            }
        }

        logger.debug("Successfully deleted {} documents from DashVector collection '{}'", ids.size(), collectionName);
    }

    @Override
    public void delete(Filter.Expression filterExpression) {
        throw new UnsupportedOperationException(
                "DashVector does not support filter-based deletion. " +
                        "Use doDelete(List<String> ids) instead."
        );
    }

    @Override
    public List<Document> similaritySearch(SearchRequest searchRequest) {
        int topK = searchRequest.getTopK() > 0 ? searchRequest.getTopK() : defaultTopK;
        float[] queryEmbedding = embeddingModel.embed(searchRequest.getQuery());
        List<Float> vectorValues = new ArrayList<>(queryEmbedding.length);
        for (float value : queryEmbedding) {
            vectorValues.add(value);
        }

        var requestBuilder = QueryDocRequest.builder()
                .vector(Vector.builder().value(vectorValues).build())
                .topk(topK)
                .includeVector(false);

        if (searchRequest.hasFilterExpression()) {
            requestBuilder.filter(filterExpressionConverter.convertExpression(searchRequest.getFilterExpression()));
        }

        Response<List<Doc>> response = collection.query(requestBuilder.build());
        if (!Boolean.TRUE.equals(response.isSuccess())) {
            throw new IllegalStateException("Failed to query DashVector: " + response.getMessage());
        }

        List<Doc> results = response.getOutput();
        if (results == null) {
            return List.of();
        }

        double threshold = searchRequest.getSimilarityThreshold();
        return results.stream()
                .filter(doc -> matchesThreshold(doc.getScore(), threshold))
                .map(this::toDocument)
                .collect(Collectors.toList());
    }

    @Override
    public List<Document> similaritySearch(String query) {
        return similaritySearch(SearchRequest.builder()
                .query(query)
                .topK(this.defaultTopK)
                .similarityThreshold(this.defaultSimilarityThreshold)
                .build());
    }

    private boolean matchesThreshold(float rawScore, double threshold) {
        if (threshold <= 0) {
            return true;
        }
        if ("euclidean".equalsIgnoreCase(metric)) {
            return rawScore <= threshold;
        }
        return toSimilarity(rawScore) >= threshold;
    }

    private double toSimilarity(float rawScore) {
        if ("cosine".equalsIgnoreCase(metric)) {
            return 1.0d - rawScore;
        }
        return rawScore;
    }

    private Document toDocument(Doc doc) {
        Map<String, Object> metadata = new HashMap<>();
        if (doc.getFields() != null) {
            metadata.putAll(doc.getFields());
        }
        Object contentValue = metadata.remove("content");
        metadata.put("score", toSimilarity(doc.getScore()));

        return Document.builder()
                .id(doc.getId())
                .text(contentValue == null ? "" : String.valueOf(contentValue))
                .metadata(metadata)
                .build();
    }
}
