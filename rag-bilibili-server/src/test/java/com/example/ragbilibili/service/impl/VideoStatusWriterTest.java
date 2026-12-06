package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoStatusWriterTest {
    @Mock private VideoMapper videoMapper;
    @Mock private VectorCleanupMapper cleanupMapper;
    @InjectMocks private VideoStatusWriter writer;

    @Test
    void marksOwnedAttemptFailedAndActivatesItsPersistedCleanupPlan() {
        Video video = importingVideo();
        when(videoMapper.selectByIdForUpdate(100L)).thenReturn(video);
        when(cleanupMapper.countImportPlans("attempt-one", 100L, 1L)).thenReturn(3);

        writer.markFailed(video, "upsert timeout", "attempt-one");

        assertThat(video.getStatus()).isEqualTo("FAILED");
        verify(videoMapper).update(video);
        verify(cleanupMapper).activateImportAttempt(eq("attempt-one"), any(), any());
    }

    @Test
    void staleAttemptFailureDoesNotChangeNewImportStatus() {
        Video video = importingVideo();
        when(videoMapper.selectByIdForUpdate(100L)).thenReturn(video);

        writer.markFailed(video, "old timeout", "old-attempt");

        verify(videoMapper, never()).update(any());
        verify(cleanupMapper).activateImportAttempt(eq("old-attempt"), any(), any());
    }

    @Test
    void deletedVideoStillLeavesAttemptScheduledForCleanup() {
        writer.markFailed(importingVideo(), "database finalize failed", "attempt-one");

        verify(cleanupMapper).activateImportAttempt(eq("attempt-one"), any(), any());
        verify(videoMapper, never()).update(any());
    }

    private Video importingVideo() {
        Video video = new Video();
        video.setId(100L);
        video.setUserId(1L);
        video.setStatus("IMPORTING");
        return video;
    }
}
