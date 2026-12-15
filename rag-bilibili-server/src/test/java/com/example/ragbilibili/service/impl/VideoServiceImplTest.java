package com.example.ragbilibili.service.impl;

import com.alibaba.cloud.ai.reader.bilibili.BilibiliDocumentReader;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleCue;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitlePage;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliSubtitleTrack;
import com.alibaba.cloud.ai.reader.bilibili.BilibiliVideoSubtitles;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import com.example.ragbilibili.config.SubtitleChunkingProperties;
import com.example.ragbilibili.config.SubtitleProbeProperties;
import com.example.ragbilibili.dto.request.ImportVideoRequest;
import com.example.ragbilibili.dto.response.VideoResponse;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.entity.VideoChunkCount;
import com.example.ragbilibili.enums.VideoStatus;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.probe.PlaywrightSubtitleProbeService;
import com.example.ragbilibili.probe.SubtitleProbeResult;
import com.example.ragbilibili.transformer.SubtitleCleaningTransformer;
import com.example.ragbilibili.transformer.SubtitleCueChunker;
import com.example.ragbilibili.transformer.TimestampedSubtitleChunk;
import com.example.ragbilibili.service.RagDependencyProvider;
import com.example.ragbilibili.service.VideoQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.test.util.ReflectionTestUtils;
import java.math.BigDecimal;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoServiceImplTest {

    @Mock
    private VideoMapper videoMapper;

    @Mock
    private ChunkMapper chunkMapper;

    @Mock
    private SubtitleCleaningTransformer subtitleCleaningTransformer;

    @Mock
    private SubtitleCueChunker subtitleCueChunker;

    @Mock
    private DashVectorStore dashVectorStore;

    @Mock
    private RagDependencyProvider ragDependencyProvider;

    @Mock
    private VideoStatusWriter videoStatusWriter;

    @Mock
    private VideoImportTxService videoImportTxService;

    @Mock
    private VideoDeleteTxService videoDeleteTxService;

    @Mock
    private VectorCleanupService vectorCleanupService;

    @Mock
    private PlaywrightSubtitleProbeService subtitleProbeService;

    @Mock
    private SubtitleProbeProperties subtitleProbeProperties;

    @InjectMocks
    private VideoServiceImpl videoService;

    @BeforeEach
    void setUpRagDependencies() {
        org.mockito.Mockito.lenient().when(ragDependencyProvider.requireVectorStore()).thenReturn(dashVectorStore);
        org.mockito.Mockito.lenient().when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(dashVectorStore);
    }

    @Test
    void listVideosShouldCountChunksForAllVideosInOneQuery() {
        ReflectionTestUtils.setField(videoService, "videoQueryService", new VideoQueryService(videoMapper, chunkMapper));
        Video first = importingVideo();
        Video second = importingVideo();
        second.setId(101L);
        when(videoMapper.selectByUserId(1L)).thenReturn(List.of(first, second));
        VideoChunkCount count = new VideoChunkCount();
        count.setVideoId(100L);
        count.setChunkCount(3);
        when(chunkMapper.countByVideoIds(List.of(100L, 101L))).thenReturn(List.of(count));

        List<VideoResponse> videos = videoService.listVideos(1L);

        assertEquals(List.of(100L, 101L), videos.stream().map(VideoResponse::getId).toList());
        assertEquals(List.of(3, 0), videos.stream().map(VideoResponse::getChunkCount).toList());
        verify(chunkMapper).countByVideoIds(List.of(100L, 101L));
        verifyNoMoreInteractions(chunkMapper);
    }

    @Test
    void importVideoShouldRejectBeforeCreatingDataWhenRagIsUnavailable() {
        when(ragDependencyProvider.requireVectorStore())
                .thenThrow(new BusinessException(ErrorCode.RAG_UNAVAILABLE));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> videoService.importVideo(buildRequest(), 1L));

        assertEquals(4003, exception.getCode());
        verify(videoImportTxService, never()).createImportingVideo(any(), any());
    }

    @Test
    void importVideoShouldRejectDuplicateBeforeReadingSubtitles() {
        Video successful = importingVideo();
        successful.setStatus(VideoStatus.SUCCESS.getCode());
        when(videoMapper.selectByUserIdAndBvid(1L, "BV1KMwgeKECx")).thenReturn(successful);

        try (MockedConstruction<BilibiliDocumentReader> readers = mockConstruction(BilibiliDocumentReader.class)) {
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> videoService.importVideo(buildRequest(), 1L));

            assertEquals(ErrorCode.VIDEO_ALREADY_EXISTS.getCode(), exception.getCode());
            assertEquals(0, readers.constructed().size());
            verify(dashVectorStore, never()).add(any());
        }
    }

    @Test
    void importBatchVideoShouldPassItemToVideoCreationTransaction() {
        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        Video failed = importingVideo();
        failed.setStatus(VideoStatus.FAILED.getCode());
        when(videoMapper.selectByUserIdAndBvid(1L, "BV1KMwgeKECx")).thenReturn(failed);
        Video importing = importingVideo();
        when(videoImportTxService.createImportingVideo(any(), eq(1L), eq(101L))).thenReturn(importing);

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {
            videoService.importBatchVideo(buildRequest(), 1L, 101L);

            verify(videoImportTxService).createImportingVideo(any(), eq(1L), eq(101L));
            verify(videoImportTxService, never()).createImportingVideo(any(), any());
        }
    }

    @Test
    void importVideoShouldInsertVideoAfterFetchingTitle() {
        ImportVideoRequest request = buildRequest();

        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        stubSuccessfulImportFlow();

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {

            VideoResponse response = videoService.importVideo(request, 1L);

            assertEquals(VideoStatus.SUCCESS.getCode(), response.getStatus());
            assertEquals("测试标题", response.getTitle());
            assertNotNull(response.getId());
            verify(dashVectorStore, times(1)).add(any());
            verify(videoImportTxService, times(1)).createImportingVideo(any(PreparedVideoImportData.class), eq(1L));
            verify(videoImportTxService, times(1)).finalizeImportSuccess(any(Video.class), eq(1L), any(PreparedVideoImportData.class));
            InOrder importOrder = inOrder(videoImportTxService, dashVectorStore);
            importOrder.verify(videoImportTxService).createImportingVideo(any(), eq(1L));
            importOrder.verify(dashVectorStore).add(any());
            importOrder.verify(videoImportTxService).finalizeImportSuccess(any(), eq(1L), any());
            verify(subtitleProbeService, never()).probe(any(), any());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Document>> documentsCaptor = ArgumentCaptor.forClass(List.class);
            verify(dashVectorStore).add(documentsCaptor.capture());
            Document indexed = documentsCaptor.getValue().get(0);
            assertEquals("切分片段", indexed.getText());
            assertEquals(123L, indexed.getMetadata().get("cid"));
            assertEquals(1, indexed.getMetadata().get("pageNumber"));
            assertEquals(1250L, indexed.getMetadata().get("startTimeMs"));
            assertEquals(3500L, indexed.getMetadata().get("endTimeMs"));
            assertEquals("ai-zh", indexed.getMetadata().get("subtitleLanguage"));
        }
    }

    @Test
    void importVideoShouldKeepEachPartTitleInIndexedAndStoredText() {
        BilibiliSubtitleTrack firstTrack = subtitleTrack(1L, "zh-CN", "第一P字幕");
        BilibiliSubtitleTrack secondTrack = subtitleTrack(2L, "zh-CN", "第二P字幕");
        BilibiliSubtitlePage firstPage = new BilibiliSubtitlePage(123L, 1, "开场", List.of(firstTrack));
        BilibiliSubtitlePage secondPage = new BilibiliSubtitlePage(456L, 2, "正文", List.of(secondTrack));
        BilibiliVideoSubtitles subtitles = new BilibiliVideoSubtitles(
                "BV1KMwgeKECx", "测试标题", "测试描述", List.of(firstPage, secondPage));
        ReflectionTestUtils.setField(videoService, "subtitleCueChunker",
                new SubtitleCueChunker(new SubtitleChunkingProperties()));
        when(subtitleCleaningTransformer.cleanCues(firstTrack.cues())).thenReturn(firstTrack.cues());
        when(subtitleCleaningTransformer.cleanCues(secondTrack.cues())).thenReturn(secondTrack.cues());
        stubSuccessfulImportFlow();

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {
            videoService.importVideo(buildRequest(), 1L);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Document>> documents = ArgumentCaptor.forClass(List.class);
            verify(dashVectorStore).add(documents.capture());
            ArgumentCaptor<PreparedVideoImportData> prepared = ArgumentCaptor.forClass(PreparedVideoImportData.class);
            verify(videoImportTxService).createImportingVideo(prepared.capture(), eq(1L));
            List<Document> indexed = documents.getValue();
            List<PreparedVideoImportData.PreparedChunkPayload> payloads = prepared.getValue().getChunkPayloads();
            assertEquals(2, indexed.size());
            assertEquals(2, payloads.size());
            assertEquals("分P标题：开场\n第一P字幕", indexed.get(0).getText());
            assertEquals("分P标题：正文\n第二P字幕", indexed.get(1).getText());
            for (int index = 0; index < indexed.size(); index++) {
                assertEquals(indexed.get(index).getText(), payloads.get(index).getChunkText());
                assertEquals(subtitles.pages().get(index).cid(), indexed.get(index).getMetadata().get("cid"));
                assertEquals(index + 1, indexed.get(index).getMetadata().get("pageNumber"));
                assertEquals(index + 1, payloads.get(index).getPageNumber());
            }
        }
    }

    @Test
    void importVideoShouldUseAvailableTrackAfterEmptyFirstTrackWithoutProbing() {
        BilibiliSubtitleTrack empty = new BilibiliSubtitleTrack(1L, "zh-CN", "中文", false, List.of());
        BilibiliSubtitleTrack available = subtitleTrack(2L, "ai-zh", "后轨自动字幕内容");

        assertSelectedTrackImported(List.of(empty, available), available);
    }

    @Test
    void importVideoShouldPreferManualChineseTrackAfterAutomaticChineseTrack() {
        BilibiliSubtitleTrack automatic = subtitleTrack(1L, "ai-zh", "自动字幕内容");
        BilibiliSubtitleTrack manual = subtitleTrack(2L, "zh-CN", "人工字幕内容");

        assertSelectedTrackImported(List.of(automatic, manual), manual);
    }

    @Test
    void importVideoShouldUseFirstNonEmptyForeignTrackWhenNoChineseTrackIsAvailable() {
        BilibiliSubtitleTrack empty = new BilibiliSubtitleTrack(1L, "zh-CN", "中文", false, List.of());
        BilibiliSubtitleTrack english = subtitleTrack(2L, "en", "First English subtitle track.");
        BilibiliSubtitleTrack japanese = subtitleTrack(3L, "ja", "後ろの日本語字幕です。");

        assertSelectedTrackImported(List.of(empty, english, japanese), english);
    }

    @Test
    void importVideoShouldReportCredentialErrorWithoutProbing() {
        assertReaderFailureMapped(new BilibiliDocumentReader.ApiException(-101, "账号未登录"),
                ErrorCode.BILIBILI_CREDENTIAL_INVALID, false);
    }

    @Test
    void importVideoShouldReportApiRiskControlWithoutProbing() {
        assertReaderFailureMapped(new BilibiliDocumentReader.ApiException(-412, "请求被风控限制"),
                ErrorCode.BILIBILI_RISK_CONTROLLED, false);
    }

    @Test
    void importVideoShouldReportHttpRiskControlWithoutProbing() {
        assertReaderFailureMapped(BilibiliDocumentReader.ApiException.forHttpStatus(412),
                ErrorCode.BILIBILI_RISK_CONTROLLED, false);
    }

    @Test
    void importVideoShouldPreserveOtherApiErrorWithoutProbing() {
        assertReaderFailureMapped(new BilibiliDocumentReader.ApiException(-400, "请求错误"),
                ErrorCode.BILIBILI_SOURCE_REQUEST_FAILED, false);
    }

    @Test
    void importBatchVideoShouldPreserveApiErrorForFailedItem() {
        assertReaderFailureMapped(new BilibiliDocumentReader.ApiException(-412, "请求被风控限制"),
                ErrorCode.BILIBILI_RISK_CONTROLLED, true);
    }

    @Test
    void importVideoShouldKeepNetworkFailureAsImportFailure() {
        try (MockedConstruction<BilibiliDocumentReader> readers = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenThrow(new RuntimeException(
                        "Failed to read bilibili video", new java.io.IOException("connection reset"))))) {
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> videoService.importVideo(buildRequest(), 1L));

            assertEquals(ErrorCode.VIDEO_IMPORT_FAILED.getCode(), exception.getCode());
            assertEquals(ErrorCode.VIDEO_IMPORT_FAILED.getMessage(), exception.getMessage());
            assertEquals(1, readers.constructed().size());
            verify(subtitleProbeService, never()).probe(any(), any());
        }
    }

    @Test
    void importVideoShouldRejectWhenCleaningRemovesAllSubtitleSegments() {
        ImportVideoRequest request = buildRequest();

        BilibiliVideoSubtitles subtitles = subtitles();
        when(subtitleCleaningTransformer.cleanCues(cues(subtitles))).thenReturn(List.of());
        when(subtitleCueChunker.split(page(subtitles), track(subtitles), List.of(), false)).thenReturn(List.of());

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> videoService.importVideo(request, 1L)
            );

            assertEquals(ErrorCode.VIDEO_NO_SUBTITLE.getCode(), exception.getCode());
            assertEquals("已读取到字幕，但清洗后未保留有效内容，当前视频暂不支持导入。", exception.getMessage());
            verify(videoImportTxService, never()).createImportingVideo(any(), any());
            verify(dashVectorStore, never()).add(any());
            verify(videoStatusWriter, never()).markFailed(any(Video.class), any(), any());
            verify(subtitleProbeService, never()).probe(any(), any());
        }
    }

    @Test
    void importVideoShouldTellUserToCheckSubtitleButtonWhenProbeFindsNoButton() {
        ImportVideoRequest request = buildRequest();
        when(subtitleProbeService.probe(any(), any())).thenReturn(SubtitleProbeResult.noSubtitleButton("no button"));

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of()))) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> videoService.importVideo(request, 1L)
            );

            assertEquals(ErrorCode.VIDEO_NO_SUBTITLE.getCode(), exception.getCode());
            assertEquals(
                    "未检测到 B 站官方字幕（含 AI 字幕）。请先去视频主页确认播放器右下角是否有“字幕”按钮；若没有，则当前视频暂不支持导入。",
                    exception.getMessage()
            );
            verify(videoImportTxService, never()).createImportingVideo(any(), any());
            verify(subtitleCleaningTransformer, never()).cleanCues(any());
            verify(dashVectorStore, never()).add(any());
            verify(subtitleProbeService, times(1)).probe(any(), any());
        }
    }

    @Test
    void importVideoShouldRetryWhenProbeFindsSubtitleButton() {
        ImportVideoRequest request = buildRequest();
        when(subtitleProbeService.probe(any(), any())).thenReturn(SubtitleProbeResult.hasSubtitleButton("button found"));
        when(subtitleProbeProperties.getRetryDelaysMillis()).thenReturn(new long[]{0, 0, 0});

        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        stubSuccessfulImportFlow();

        AtomicInteger attemptCounter = new AtomicInteger();
        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> {
                    int attempt = attemptCounter.incrementAndGet();
                    if (attempt < 3) {
                        when(mock.readSubtitles()).thenReturn(List.of());
                    } else {
                        when(mock.readSubtitles()).thenReturn(List.of(subtitles));
                    }
                })) {

            VideoResponse response = videoService.importVideo(request, 1L);

            assertEquals(VideoStatus.SUCCESS.getCode(), response.getStatus());
            verify(subtitleProbeService, times(1)).probe(any(), any());
            verify(videoImportTxService, times(1)).createImportingVideo(any(PreparedVideoImportData.class), eq(1L));
            verify(dashVectorStore, times(1)).add(any());
        }
    }

    @Test
    void importVideoShouldFailAfterRetriesWhenProbeFindsSubtitleButton() {
        ImportVideoRequest request = buildRequest();
        when(subtitleProbeService.probe(any(), any())).thenReturn(SubtitleProbeResult.hasSubtitleButton("button found"));
        when(subtitleProbeProperties.getRetryDelaysMillis()).thenReturn(new long[]{0, 0, 0});

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of()))) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> videoService.importVideo(request, 1L)
            );

            assertEquals(ErrorCode.VIDEO_NO_SUBTITLE.getCode(), exception.getCode());
            assertEquals(
                    "已检测到视频主页存在“字幕”按钮，但当前官方字幕接口暂未返回内容，可能仍在处理或发生了短暂波动，请稍后重试。",
                    exception.getMessage()
            );
            verify(subtitleProbeService, times(1)).probe(any(), any());
            verify(videoImportTxService, never()).createImportingVideo(any(), any());
        }
    }

    @Test
    void importVideoShouldMarkFailedWhenVectorWriteFails() {
        ImportVideoRequest request = buildRequest();

        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        Video importingVideo = importingVideo();
        when(videoImportTxService.createImportingVideo(any(PreparedVideoImportData.class), eq(1L))).thenReturn(importingVideo);
        doThrow(new RuntimeException("DashVector 写入失败")).when(dashVectorStore).add(any());

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {

            assertThrows(BusinessException.class, () -> videoService.importVideo(request, 1L));

            ArgumentCaptor<Video> videoCaptor = ArgumentCaptor.forClass(Video.class);
            ArgumentCaptor<PreparedVideoImportData> preparedCaptor = ArgumentCaptor.forClass(PreparedVideoImportData.class);
            verify(videoImportTxService).createImportingVideo(preparedCaptor.capture(), eq(1L));
            verify(videoStatusWriter, times(1)).markFailed(videoCaptor.capture(), eq("DashVector 写入失败"),
                    eq(preparedCaptor.getValue().getAttemptId()));
            assertEquals(100L, videoCaptor.getValue().getId());
            verify(dashVectorStore, never()).delete(org.mockito.ArgumentMatchers.<java.util.List<String>>any());
            verify(videoImportTxService, never()).finalizeImportSuccess(any(Video.class), any(), any());
        }
    }

    @Test
    void importVideoShouldActivateDurableCleanupWhenFinalizeFailsAfterVectorWrite() {
        ImportVideoRequest request = buildRequest();

        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        Video importingVideo = importingVideo();
        when(videoImportTxService.createImportingVideo(any(PreparedVideoImportData.class), eq(1L))).thenReturn(importingVideo);
        doNothing().when(dashVectorStore).add(any());
        doThrow(new RuntimeException("finalize failed"))
                .when(videoImportTxService)
                .finalizeImportSuccess(any(Video.class), eq(1L), any(PreparedVideoImportData.class));

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {

            assertThrows(BusinessException.class, () -> videoService.importVideo(request, 1L));

            verify(dashVectorStore, never()).delete(org.mockito.ArgumentMatchers.<java.util.List<String>>any());
            verify(videoStatusWriter, times(1)).markFailed(any(Video.class), eq("finalize failed"), any());
        }
    }

    @Test
    void deleteVideoShouldDeleteVectorsAfterDatabaseDelete() {
        List<String> vectorIds = List.of("1_BV1KMwgeKECx_0", "1_BV1KMwgeKECx_1");
        when(videoDeleteTxService.deleteVideoData(100L, 1L)).thenReturn(vectorIds);

        videoService.deleteVideo(100L, 1L);

        InOrder inOrder = inOrder(videoDeleteTxService, vectorCleanupService);
        inOrder.verify(videoDeleteTxService, times(1)).deleteVideoData(100L, 1L);
        inOrder.verify(vectorCleanupService, times(1)).cleanupNow(vectorIds);

        verify(videoDeleteTxService, times(1)).deleteVideoData(100L, 1L);
        verify(vectorCleanupService, times(1)).cleanupNow(vectorIds);
    }

    @Test
    void deleteVideoShouldSkipDashVectorDeleteWhenNoVectorIds() {
        when(videoDeleteTxService.deleteVideoData(100L, 1L)).thenReturn(List.of());

        videoService.deleteVideo(100L, 1L);

        verify(videoDeleteTxService, times(1)).deleteVideoData(100L, 1L);
        verify(vectorCleanupService, never()).cleanupNow(any());
    }

    @Test
    void importVideoShouldActivateCleanupWhenFinalizeRejectsCurrentAttempt() {
        BilibiliVideoSubtitles subtitles = subtitles();
        stubChunking(subtitles);
        when(videoImportTxService.createImportingVideo(any(), eq(1L))).thenReturn(importingVideo());
        doThrow(new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED))
                .when(videoImportTxService).finalizeImportSuccess(any(), eq(1L), any());

        try (MockedConstruction<BilibiliDocumentReader> ignored = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {
            assertThrows(BusinessException.class, () -> videoService.importVideo(buildRequest(), 1L));

            verify(videoStatusWriter).markFailed(any(), eq(ErrorCode.VIDEO_IMPORT_FAILED.getMessage()), any());
        }
    }

    private ImportVideoRequest buildRequest() {
        ImportVideoRequest request = new ImportVideoRequest();
        request.setBvidOrUrl("BV1KMwgeKECx");
        request.setSessdata("sessdata");
        request.setBiliJct("biliJct");
        request.setBuvid3("buvid3");
        return request;
    }

    private void assertReaderFailureMapped(BilibiliDocumentReader.ApiException failure,
                                          ErrorCode expectedCode, boolean batchImport) {
        try (MockedConstruction<BilibiliDocumentReader> readers = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenThrow(failure))) {
            BusinessException exception = assertThrows(BusinessException.class, () -> {
                if (batchImport) {
                    videoService.importBatchVideo(buildRequest(), 1L, 101L);
                } else {
                    videoService.importVideo(buildRequest(), 1L);
                }
            });

            assertEquals(expectedCode.getCode(), exception.getCode());
            assertEquals(failure.getMessage(), exception.getMessage());
            assertEquals(1, readers.constructed().size());
            verify(subtitleProbeService, never()).probe(any(), any());
            verify(dashVectorStore, never()).add(any());
            verify(videoImportTxService, never()).createImportingVideo(any(), any());
            verify(videoImportTxService, never()).createImportingVideo(any(), any(), any());
        }
    }

    private BilibiliSubtitleTrack subtitleTrack(long id, String language, String text) {
        BilibiliSubtitleCue cue = new BilibiliSubtitleCue(
                BigDecimal.valueOf(id).add(new BigDecimal("0.25")),
                BigDecimal.valueOf(id + 1).add(new BigDecimal("0.50")), id, 2, text);
        return new BilibiliSubtitleTrack(id, language, "", false, List.of(cue));
    }

    private void assertSelectedTrackImported(List<BilibiliSubtitleTrack> tracks,
                                            BilibiliSubtitleTrack selected) {
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试分P", tracks);
        BilibiliVideoSubtitles subtitles = new BilibiliVideoSubtitles(
                "BV1KMwgeKECx", "测试标题", "测试描述", List.of(page));
        ReflectionTestUtils.setField(videoService, "subtitleCueChunker",
                new SubtitleCueChunker(new SubtitleChunkingProperties()));
        when(subtitleCleaningTransformer.cleanCues(selected.cues())).thenReturn(selected.cues());
        stubSuccessfulImportFlow();

        try (MockedConstruction<BilibiliDocumentReader> readers = mockConstruction(
                BilibiliDocumentReader.class,
                (mock, context) -> when(mock.readSubtitles()).thenReturn(List.of(subtitles)))) {
            VideoResponse response = videoService.importVideo(buildRequest(), 1L);

            assertEquals(VideoStatus.SUCCESS.getCode(), response.getStatus());
            assertEquals(1, readers.constructed().size());
            verify(subtitleProbeService, never()).probe(any(), any());

            @SuppressWarnings("unchecked")
            ArgumentCaptor<List<Document>> documents = ArgumentCaptor.forClass(List.class);
            verify(dashVectorStore).add(documents.capture());
            assertEquals(1, documents.getValue().size());
            Document indexed = documents.getValue().get(0);
            BilibiliSubtitleCue cue = selected.cues().get(0);
            assertEquals(cue.content(), indexed.getText());
            assertEquals(selected.language(), indexed.getMetadata().get("subtitleLanguage"));
            assertEquals(123L, indexed.getMetadata().get("cid"));
            assertEquals(1, indexed.getMetadata().get("pageNumber"));
            assertEquals(cue.from().movePointRight(3).longValueExact(), indexed.getMetadata().get("startTimeMs"));
            assertEquals(cue.to().movePointRight(3).longValueExact(), indexed.getMetadata().get("endTimeMs"));

            ArgumentCaptor<PreparedVideoImportData> prepared = ArgumentCaptor.forClass(PreparedVideoImportData.class);
            verify(videoImportTxService).createImportingVideo(prepared.capture(), eq(1L));
            PreparedVideoImportData.PreparedChunkPayload payload = prepared.getValue().getChunkPayloads().get(0);
            assertEquals(indexed.getText(), payload.getChunkText());
            assertEquals(selected.language(), payload.getSubtitleLanguage());
        }
    }

    private BilibiliVideoSubtitles subtitles() {
        BilibiliSubtitleCue cue = new BilibiliSubtitleCue(
                new BigDecimal("1.25"), new BigDecimal("3.50"), 1L, 2, "切分片段");
        BilibiliSubtitleTrack track = new BilibiliSubtitleTrack(10L, "ai-zh", "中文（自动生成）", false, List.of(cue));
        BilibiliSubtitlePage page = new BilibiliSubtitlePage(123L, 1, "测试分P", List.of(track));
        return new BilibiliVideoSubtitles("BV1KMwgeKECx", "测试标题", "测试描述", List.of(page));
    }

    private void stubChunking(BilibiliVideoSubtitles subtitles) {
        List<BilibiliSubtitleCue> cues = cues(subtitles);
        when(subtitleCleaningTransformer.cleanCues(cues)).thenReturn(cues);
        when(subtitleCueChunker.split(page(subtitles), track(subtitles), cues, false)).thenReturn(List.of(
                new TimestampedSubtitleChunk(123L, 1, "ai-zh", 1250L, 3500L, "切分片段")
        ));
    }

    private BilibiliSubtitlePage page(BilibiliVideoSubtitles subtitles) {
        return subtitles.pages().get(0);
    }

    private BilibiliSubtitleTrack track(BilibiliVideoSubtitles subtitles) {
        return page(subtitles).tracks().get(0);
    }

    private List<BilibiliSubtitleCue> cues(BilibiliVideoSubtitles subtitles) {
        return track(subtitles).cues();
    }

    private Video importingVideo() {
        Video video = new Video();
        video.setId(100L);
        video.setUserId(1L);
        video.setBvid("BV1KMwgeKECx");
        video.setTitle("测试标题");
        video.setDescription("测试描述");
        video.setImportTime(LocalDateTime.now());
        video.setStatus(VideoStatus.IMPORTING.getCode());
        return video;
    }

    private void stubSuccessfulImportFlow() {
        when(videoImportTxService.createImportingVideo(any(PreparedVideoImportData.class), eq(1L)))
                .thenReturn(importingVideo());
        org.mockito.Mockito.doAnswer(invocation -> {
            Video video = invocation.getArgument(0);
            video.setStatus(VideoStatus.SUCCESS.getCode());
            return null;
        }).when(videoImportTxService)
                .finalizeImportSuccess(any(Video.class), eq(1L), any(PreparedVideoImportData.class));
        when(chunkMapper.countByVideoId(100L)).thenReturn(1);
        doNothing().when(dashVectorStore).add(any());
    }
}
