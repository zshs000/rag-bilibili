package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.config.RetrievalProperties;
import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.SessionType;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorFilterExpressionConverter;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatRetrievalTest {
    private final ChatServiceImpl service = new ChatServiceImpl();
    private final DashVectorStore vectorStore = mock(DashVectorStore.class);
    private final VideoMapper videos = mock(VideoMapper.class);

    @Test
    void configuredRetrievalKeepsTheCurrentUsersFilterForAllVideos() {
        RetrievalProperties properties = new RetrievalProperties();
        properties.setTopK(3);
        properties.setSimilarityThreshold(0.4);
        ReflectionTestUtils.setField(service, "retrievalProperties", properties);
        Session session = new Session();
        session.setSessionType(SessionType.ALL_VIDEOS.getCode());
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        ReflectionTestUtils.invokeMethod(service, "retrieveRelevantDocuments", session, "当前问题", 7L, vectorStore);

        ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        assertThat(request.getValue().getQuery()).isEqualTo("当前问题");
        assertThat(request.getValue().getTopK()).isEqualTo(3);
        assertThat(request.getValue().getSimilarityThreshold()).isEqualTo(0.4);
        assertThat(new DashVectorFilterExpressionConverter().convertExpression(request.getValue().getFilterExpression()))
                .isEqualTo("userId = 7");
    }

    @Test
    void singleVideoRetrievalKeepsBothUserAndVideoFilters() {
        ReflectionTestUtils.setField(service, "retrievalProperties", new RetrievalProperties());
        ReflectionTestUtils.setField(service, "videoMapper", videos);
        Session session = new Session();
        session.setSessionType(SessionType.SINGLE_VIDEO.getCode());
        session.setVideoId(20L);
        Video video = new Video();
        video.setBvid("BV1J7oMBAEtu");
        when(videos.selectById(20L)).thenReturn(video);
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        ReflectionTestUtils.invokeMethod(service, "retrieveRelevantDocuments", session, "手机", 7L, vectorStore);

        ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        assertThat(new DashVectorFilterExpressionConverter().convertExpression(request.getValue().getFilterExpression()))
                .isEqualTo("userId = 7 AND bvid = 'BV1J7oMBAEtu'");
    }

    @Test
    void deletedVideoDoesNotFallBackToSearchingOtherVideos() {
        ReflectionTestUtils.setField(service, "videoMapper", videos);
        Session session = new Session();
        session.setSessionType(SessionType.SINGLE_VIDEO.getCode());
        session.setVideoId(20L);

        List<?> documents = ReflectionTestUtils.invokeMethod(service, "retrieveRelevantDocuments", session, "手机", 7L, vectorStore);

        assertThat(documents).isEmpty();
        verifyNoInteractions(vectorStore);
    }
}
