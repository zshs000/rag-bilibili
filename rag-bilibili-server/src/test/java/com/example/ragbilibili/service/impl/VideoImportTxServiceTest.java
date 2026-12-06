package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Chunk;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.VectorMappingMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.mapper.VideoImportItemMapper;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import com.example.ragbilibili.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoImportTxServiceTest {
    @Mock private VideoMapper videoMapper;
    @Mock private ChunkMapper chunkMapper;
    @Mock private VectorMappingMapper vectorMappingMapper;
    @Mock private VideoImportItemMapper itemMapper;
    @Mock private VectorCleanupMapper cleanupMapper;
    @InjectMocks private VideoImportTxService service;

    @Test
    void finalizeImportSuccessShouldPersistChunkTiming() {
        Video video = new Video();
        video.setId(100L);
        video.setUserId(1L);
        video.setStatus("IMPORTING");
        PreparedVideoImportData.PreparedChunkPayload payload =
                new PreparedVideoImportData.PreparedChunkPayload(
                        0, 1, "字幕正文", "vector-1", 123L, 2, 1250L, 3500L, "ai-zh");
        PreparedVideoImportData prepared = new PreparedVideoImportData(
                "BV1Test", "标题", "简介", List.of(Document.builder().text("字幕正文").build()),
                List.of("vector-1"), List.of(payload));
        when(videoMapper.selectByIdForUpdate(100L)).thenReturn(video);
        when(cleanupMapper.countImportPlans(prepared.getAttemptId(), 100L, 1L)).thenReturn(1);

        service.finalizeImportSuccess(video, 1L, prepared);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Chunk>> chunksCaptor = ArgumentCaptor.forClass(List.class);
        verify(chunkMapper).batchInsert(chunksCaptor.capture());
        Chunk chunk = chunksCaptor.getValue().get(0);
        assertEquals(123L, chunk.getCid());
        assertEquals(2, chunk.getPageNumber());
        assertEquals(1250L, chunk.getStartTimeMs());
        assertEquals(3500L, chunk.getEndTimeMs());
        assertEquals("ai-zh", chunk.getSubtitleLanguage());
        verify(cleanupMapper).deleteImportPlans(prepared.getAttemptId());
    }

    @Test
    void createImportingVideoShouldReuseFailedRecordForRetry() {
        Video failed = new Video();
        failed.setId(100L);
        failed.setStatus("FAILED");
        when(videoMapper.selectByUserIdAndBvidForUpdate(1L, "BV1Test"))
                .thenReturn(failed);
        PreparedVideoImportData prepared = new PreparedVideoImportData(
                "BV1Test", "新标题", "新简介", List.of(), List.of(), List.of());

        Video result = service.createImportingVideo(prepared, 1L);

        assertSame(failed, result);
        assertEquals("IMPORTING", result.getStatus());
        assertEquals("新标题", result.getTitle());
        verify(videoMapper).update(any(Video.class));
    }

    @Test
    void bindsNewVideoToOwnedRunningItemInCreationTransaction() {
        doAnswer(invocation -> {
            Video video = invocation.getArgument(0);
            video.setId(100L);
            return 1;
        }).when(videoMapper).insert(any(Video.class));
        when(itemMapper.bindRunningVideo(101L, 1L, "BV1Test", 100L)).thenReturn(1);

        Video video = service.createImportingVideo(prepared(), 1L, 101L);

        assertEquals(100L, video.getId());
        verify(itemMapper).bindRunningVideo(101L, 1L, "BV1Test", 100L);
    }

    @Test
    void abortsWhenItemCannotBeBoundToVideo() {
        doAnswer(invocation -> {
            Video video = invocation.getArgument(0);
            video.setId(100L);
            return 1;
        }).when(videoMapper).insert(any(Video.class));

        assertThrows(BusinessException.class,
                () -> service.createImportingVideo(prepared(), 1L, 101L));
    }

    @Test
    void persistsEveryPlannedVectorInVideoCreationTransaction() {
        PreparedVideoImportData prepared = new PreparedVideoImportData(
                "BV1Test", "标题", "简介", List.of(), List.of("planned-1", "planned-2"), List.of());
        doAnswer(invocation -> {
            Video video = invocation.getArgument(0);
            video.setId(100L);
            return 1;
        }).when(videoMapper).insert(any(Video.class));
        when(cleanupMapper.insertImportPlans(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq(100L), org.mockito.ArgumentMatchers.eq(prepared.getAttemptId()),
                org.mockito.ArgumentMatchers.eq(prepared.getVectorIds()), any())).thenReturn(2);

        service.createImportingVideo(prepared, 1L);

        verify(cleanupMapper).insertImportPlans(org.mockito.ArgumentMatchers.eq(1L),
                org.mockito.ArgumentMatchers.eq(100L), org.mockito.ArgumentMatchers.eq(prepared.getAttemptId()),
                org.mockito.ArgumentMatchers.eq(List.of("planned-1", "planned-2")), any());
    }

    @Test
    void finalizeRejectsAttemptWhosePersistedPlanIsMissing() {
        Video video = new Video();
        video.setId(100L);
        video.setUserId(1L);
        video.setStatus("IMPORTING");
        when(videoMapper.selectByIdForUpdate(100L)).thenReturn(video);
        PreparedVideoImportData prepared = new PreparedVideoImportData(
                "BV1Test", "标题", "简介", List.of(), List.of("planned-1"), List.of());

        assertThrows(BusinessException.class, () -> service.finalizeImportSuccess(video, 1L, prepared));

        verify(chunkMapper, never()).batchInsert(any());
        verify(cleanupMapper, never()).deleteImportPlans(any());
    }

    @Test
    void locksAndRejectsVideoThatIsStillImporting() {
        Video importing = new Video();
        importing.setStatus("IMPORTING");
        when(videoMapper.selectByUserIdAndBvidForUpdate(1L, "BV1Test")).thenReturn(importing);

        assertThrows(BusinessException.class,
                () -> service.createImportingVideo(prepared(), 1L, 101L));

        verify(itemMapper, never()).bindRunningVideo(any(), any(), any(), any());
        verify(videoMapper, never()).update(any());
    }

    private PreparedVideoImportData prepared() {
        return new PreparedVideoImportData("BV1Test", "标题", "简介", List.of(), List.of(), List.of());
    }
}
