package com.example.ragbilibili.vectorstore.dashvector;

import com.aliyun.dashvector.DashVectorCollection;
import com.aliyun.dashvector.models.DocOpResult;
import com.aliyun.dashvector.models.requests.DeleteDocRequest;
import com.aliyun.dashvector.models.requests.UpsertDocRequest;
import com.aliyun.dashvector.models.responses.Response;
import com.alibaba.cloud.ai.dashscope.api.DashScopeApi;
import com.alibaba.cloud.ai.dashscope.embedding.DashScopeEmbeddingModel;
import com.alibaba.cloud.ai.dashscope.embedding.DashScopeEmbeddingOptions;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.content.MediaContent;
import org.springframework.ai.document.Document;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DashVectorStoreTest {
    @Test
    void embedsDocumentsInBoundedBatchesInsteadOfOneRequestPerDocument() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);
        List<Document> documents = documents(11);
        when(model.embed(any(Document.class))).thenReturn(new float[]{1.0f});
        when(model.embedForResponse(anyList())).thenAnswer(invocation -> {
            List<String> texts = invocation.getArgument(0);
            return new EmbeddingResponse(IntStream.range(0, texts.size())
                    .mapToObj(index -> new Embedding(new float[]{index}, index)).toList());
        });
        doAnswer(invocation -> {
            UpsertDocRequest request = invocation.getArgument(0);
            return success(request);
        }).when(collection).upsert(any(UpsertDocRequest.class));

        new DashVectorStore(collection, "test", model, 5, 0.0, "cosine").add(documents);

        verify(model, times(2)).embedForResponse(anyList());
        verify(model, never()).embed(any(Document.class));
        verify(collection, times(2)).upsert(any(UpsertDocRequest.class));
    }

    @Test
    void respectsTokenBudgetAndMatchesVectorsByTheirReturnedIndexes() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);
        List<Document> documents = List.of(document("a", "123456"), document("b", "1234"),
                document("c", "123456"), document("d", "1234"));
        when(model.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{4.0f, 2.0f}, 1),
                new Embedding(new float[]{6.0f, 1.0f}, 0))));
        doAnswer(invocation -> success(invocation.getArgument(0)))
                .when(collection).upsert(any(UpsertDocRequest.class));

        store(collection, model, 10, 10, 1, 2).add(documents);

        ArgumentCaptor<List<String>> texts = ArgumentCaptor.forClass(List.class);
        verify(model, times(2)).embedForResponse(texts.capture());
        assertEquals(List.of(List.of("123456", "1234"), List.of("123456", "1234")), texts.getAllValues());
        ArgumentCaptor<UpsertDocRequest> requests = ArgumentCaptor.forClass(UpsertDocRequest.class);
        verify(collection, times(4)).upsert(requests.capture());
        assertEquals(List.of("a", "b", "c", "d"), requests.getAllValues().stream()
                .map(request -> request.getDocs().get(0).getId()).toList());
        assertEquals(List.of(6.0f, 4.0f, 6.0f, 4.0f), requests.getAllValues().stream()
                .map(request -> request.getDocs().get(0).getVector().getValue().get(0)).toList());
    }

    @Test
    void preservesDashScopeOptionsAndFormattedMetadataInBatchRequests() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        List<EmbeddingRequest> captured = new ArrayList<>();
        DashScopeEmbeddingOptions options = new DashScopeEmbeddingOptions();
        options.setModel("text-embedding-v4");
        options.setDimensions(2);
        options.setTextType("document");
        DashScopeEmbeddingModel model = new DashScopeEmbeddingModel(
                DashScopeApi.builder().apiKey("test-key").build(), MetadataMode.EMBED, options) {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                captured.add(request);
                return new EmbeddingResponse(IntStream.range(0, request.getInstructions().size())
                        .mapToObj(index -> new Embedding(new float[]{1.0f, 2.0f}, index)).toList());
            }
        };
        doAnswer(invocation -> success(invocation.getArgument(0)))
                .when(collection).upsert(any(UpsertDocRequest.class));
        Document document = Document.builder().id("a").text("字幕正文").metadata("bvid", "BV-test").build();

        new DashVectorStore(collection, "test", model, 5, 0.0, "cosine").add(List.of(document));

        assertEquals(1, captured.size());
        assertEquals(List.of(document.getFormattedContent(MetadataMode.EMBED)), captured.get(0).getInstructions());
        assertEquals("text-embedding-v4", captured.get(0).getOptions().getModel());
        assertEquals(2, captured.get(0).getOptions().getDimensions());
        assertEquals("document", ((DashScopeEmbeddingOptions) captured.get(0).getOptions()).getTextType());
    }

    @Test
    void rejectsOversizedDocumentBeforeCallingExternalServices() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);

        assertThrows(IllegalArgumentException.class,
                () -> store(collection, model, 10, 4, 10, 2).add(List.of(document("a", "12345"))));

        verifyNoInteractions(model, collection);
    }

    @Test
    void stopsAfterAnIndividualDocumentFailsEvenWhenTopLevelResponseSucceeded() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{1.0f}, 0), new Embedding(new float[]{2.0f}, 1))));
        when(collection.upsert(any(UpsertDocRequest.class))).thenReturn(Response.create(0, "OK", "request-id", List.of(
                DocOpResult.builder().id("chunk-0").code(0).message("OK").build(),
                DocOpResult.builder().id("chunk-1").code(100).message("rejected").build())));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store(collection, model, 2, 100, 2, 1).add(documents(5)));

        assertTrue(error.getMessage().contains("chunk-1"));
        verify(model).embedForResponse(anyList());
        verify(collection).upsert(any(UpsertDocRequest.class));
    }

    @Test
    void rejectsUnconfirmedWritesAndUnexpectedResultIds() {
        for (List<DocOpResult> results : List.<List<DocOpResult>>of(List.of(),
                List.of(DocOpResult.builder().id("wrong-id").code(0).build()))) {
            DashVectorCollection collection = mock(DashVectorCollection.class);
            EmbeddingModel model = mock(EmbeddingModel.class);
            when(model.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(
                    List.of(new Embedding(new float[]{1.0f}, 0))));
            when(collection.upsert(any(UpsertDocRequest.class)))
                    .thenReturn(Response.create(0, "OK", "request-id", results));

            assertThrows(IllegalStateException.class,
                    () -> store(collection, model, 10, 100, 10, 1).add(documents(1)));
        }
    }

    @Test
    void rejectsWrongDimensionsOrDuplicateIndexesBeforeWritingVectors() {
        List<List<Embedding>> invalidResponses = List.of(
                List.of(new Embedding(new float[]{1.0f}, 0), new Embedding(new float[]{2.0f}, 1)),
                List.of(new Embedding(new float[]{1.0f, 2.0f}, 0), new Embedding(new float[]{2.0f, 3.0f}, 0)),
                List.of(new Embedding(new float[]{1.0f, 2.0f}, 0)));
        for (List<Embedding> results : invalidResponses) {
            DashVectorCollection collection = mock(DashVectorCollection.class);
            EmbeddingModel model = mock(EmbeddingModel.class);
            when(model.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(results));

            assertThrows(IllegalStateException.class,
                    () -> store(collection, model, 10, 100, 10, 2).add(documents(2)));

            verifyNoInteractions(collection);
        }
    }

    @Test
    void confirmsEachDeletedIdAndAcceptsAlreadyAbsentDocumentsForRetries() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(collection.delete(any(DeleteDocRequest.class))).thenReturn(Response.create(0, "OK", "request-id", List.of(
                DocOpResult.builder().id("old-a").code(0).build(),
                DocOpResult.builder().id("old-b")
                        .code(com.aliyun.dashvector.common.ErrorCode.INEXISTENT_KEY.getCode()).build())));

        store(collection, model, 10, 100, 10, 1).delete(List.of("old-a", "old-b"));

        ArgumentCaptor<DeleteDocRequest> request = ArgumentCaptor.forClass(DeleteDocRequest.class);
        verify(collection).delete(request.capture());
        assertEquals(List.of("old-a", "old-b"), request.getValue().getIds());
        verifyNoInteractions(model);
    }

    @Test
    void rejectsIndividualDeleteFailureEvenWhenTopLevelResponseSucceeded() {
        DashVectorCollection collection = mock(DashVectorCollection.class);
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(collection.delete(any(DeleteDocRequest.class))).thenReturn(Response.create(0, "OK", "request-id", List.of(
                DocOpResult.builder().id("old-a").code(0).build(),
                DocOpResult.builder().id("old-b").code(100).message("rejected").build())));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> store(collection, model, 10, 100, 10, 1).delete(List.of("old-a", "old-b")));

        assertTrue(error.getMessage().contains("old-b"));
    }

    @Test
    void rejectsMissingDuplicateOrUnexpectedDeleteConfirmations() {
        for (List<DocOpResult> results : List.<List<DocOpResult>>of(List.of(),
                List.of(DocOpResult.builder().id("old-a").code(0).build()),
                List.of(DocOpResult.builder().id("old-a").code(0).build(),
                        DocOpResult.builder().id("old-a").code(0).build()),
                List.of(DocOpResult.builder().id("old-a").code(0).build(),
                        DocOpResult.builder().id("wrong-id").code(0).build()))) {
            DashVectorCollection collection = mock(DashVectorCollection.class);
            EmbeddingModel model = mock(EmbeddingModel.class);
            when(collection.delete(any(DeleteDocRequest.class)))
                    .thenReturn(Response.create(0, "OK", "request-id", results));

            assertThrows(IllegalStateException.class,
                    () -> store(collection, model, 10, 100, 10, 1).delete(List.of("old-a", "old-b")));
        }
    }

    private static DashVectorStore store(DashVectorCollection collection, EmbeddingModel model,
                                         int batchSize, int maxTokens, int upsertSize, int dimensions) {
        TokenCountEstimator estimator = new TokenCountEstimator() {
            @Override public int estimate(String text) { return text.length(); }
            @Override public int estimate(MediaContent content) { throw new UnsupportedOperationException(); }
            @Override public int estimate(Iterable<MediaContent> contents) { throw new UnsupportedOperationException(); }
        };
        return new DashVectorStore(collection, "test", model, 5, 0.0, "cosine",
                new DashVectorStore.BatchSettings(batchSize, maxTokens, upsertSize, MetadataMode.NONE, dimensions), estimator);
    }

    private static Document document(String id, String text) {
        Document document = Document.builder().id(id).text(text).build();
        document.setContentFormatter((value, metadataMode) -> value.getText());
        return document;
    }

    private static List<Document> documents(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> Document.builder().id("chunk-" + index).text("text " + index).build())
                .toList();
    }

    private static Response<List<DocOpResult>> success(UpsertDocRequest request) {
        List<DocOpResult> results = request.getDocs().stream()
                .map(document -> DocOpResult.builder().id(document.getId()).code(0).message("OK").build())
                .toList();
        return Response.create(0, "OK", "request-id", results);
    }
}
