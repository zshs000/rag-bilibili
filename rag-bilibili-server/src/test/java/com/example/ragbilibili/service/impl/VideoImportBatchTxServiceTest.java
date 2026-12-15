package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.VideoImportBatch;
import com.example.ragbilibili.entity.VideoImportItem;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.mapper.VideoImportBatchMapper;
import com.example.ragbilibili.mapper.VideoImportItemMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
class VideoImportBatchTxServiceTest {
    @Mock private VideoImportBatchMapper batchMapper;
    @Mock private VideoImportItemMapper itemMapper;
    @Mock private VideoMapper videoMapper;
    @Mock private VectorCleanupMapper cleanupMapper;
    @InjectMocks private VideoImportBatchTxService service;

    @Test
    void lostClaimsKeepUserCursorForAllTenAttempts() {
        VideoImportItem lost = new VideoImportItem();
        lost.setId(101L);
        lost.setBatchId(10L);
        when(itemMapper.selectNextQueued(7L)).thenReturn(lost);
        when(itemMapper.claim(eq(101L), any())).thenReturn(0);

        assertThat(service.claimNext(7L)).isNull();

        verify(itemMapper, org.mockito.Mockito.times(10)).selectNextQueued(7L);
        verify(itemMapper, org.mockito.Mockito.times(10)).claim(eq(101L), any());
        verify(batchMapper, never()).refreshSummary(anyLong());
        verify(itemMapper, never()).selectById(anyLong());
    }

    @Test
    void successfulClaimRefreshesTheClaimedBatch() {
        VideoImportItem claimed = new VideoImportItem();
        claimed.setId(102L);
        claimed.setBatchId(11L);
        when(itemMapper.selectNextQueued(7L)).thenReturn(claimed);
        when(itemMapper.claim(eq(102L), any())).thenReturn(1);
        when(itemMapper.selectById(102L)).thenReturn(claimed);

        assertThat(service.claimNext(7L)).isSameAs(claimed);

        verify(itemMapper).selectNextQueued(7L);
        verify(batchMapper).refreshSummary(11L);
    }

    @Test
    void emptyQueueDoesNotAttemptAClaim() {
        when(itemMapper.selectNextQueued(7L)).thenReturn(null);

        assertThat(service.claimNext(7L)).isNull();

        verify(itemMapper, never()).claim(anyLong(), any());
        verify(batchMapper, never()).refreshSummary(anyLong());
    }

    @Test
    void queueCheckStartsAtUserZero() {
        when(itemMapper.selectNextQueued(0L)).thenReturn(new VideoImportItem(), (VideoImportItem) null);

        assertThat(service.hasQueuedItems()).isTrue();
        assertThat(service.hasQueuedItems()).isFalse();

        verify(itemMapper, org.mockito.Mockito.times(2)).selectNextQueued(0L);
    }

    @Test
    void createsQueuedSkippedAndFailedItemsWithoutFailingWholeBatch() {
        doAnswer(invocation -> {
            VideoImportBatch batch = invocation.getArgument(0);
            batch.setId(10L);
            return 1;
        }).when(batchMapper).insert(any(VideoImportBatch.class));
        when(itemMapper.insertQueuedIfAbsent(any(VideoImportItem.class))).thenReturn(1);

        long batchId = service.createBatch(
                7L,
                List.of("BV1xx411c7mD", "https://bilibili.com/video/BV1xx411c7mD", "不是视频"),
                "ciphertext");

        assertThat(batchId).isEqualTo(10L);
        ArgumentCaptor<VideoImportItem> itemCaptor = ArgumentCaptor.forClass(VideoImportItem.class);
        verify(itemMapper, org.mockito.Mockito.times(2)).insert(itemCaptor.capture());
        assertThat(itemCaptor.getAllValues())
                .extracting(VideoImportItem::getStatus)
                .containsExactly("SKIPPED", "FAILED");
        assertThat(itemCaptor.getAllValues().get(1).getFailReason()).isEqualTo("无法解析 BV 号");
        verify(batchMapper).refreshSummary(10L);
        ArgumentCaptor<VideoImportBatch> batchCaptor = ArgumentCaptor.forClass(VideoImportBatch.class);
        verify(batchMapper).insert(batchCaptor.capture());
        assertThat(batchCaptor.getValue().getCredentialsExpireTime())
                .isEqualTo(batchCaptor.getValue().getCreateTime().plusMinutes(30));
    }

    @Test
    void retriesWithUnexpiredCredentialsWithoutExtendingExpiry() {
        when(itemMapper.resetFailedByBatchId(10L)).thenReturn(1);
        VideoImportBatch batch = batchWithCredentials(LocalDateTime.now().plusMinutes(5));
        when(batchMapper.selectByIdForUpdate(10L)).thenReturn(batch);

        assertThat(service.retryFailed(10L, null)).isEqualTo(1);

        verify(batchMapper, never()).updateCredentials(any(), any(), any());
        verify(batchMapper).refreshSummary(10L);
    }

    @Test
    void expiredRetryRaisesCredentialError() {
        when(itemMapper.resetFailedByBatchId(10L)).thenReturn(1);
        when(batchMapper.selectByIdForUpdate(10L))
                .thenReturn(batchWithCredentials(LocalDateTime.now().minusMinutes(1)));

        assertThatThrownBy(() -> service.retryFailed(10L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(2012);

        verify(batchMapper, never()).refreshSummary(any());
        verify(batchMapper, never()).updateCredentials(any(), any(), any());
    }

    @Test
    void newRetryCredentialsReplaceExpiredCiphertextForThirtyMinutes() {
        when(itemMapper.resetFailedByBatchId(10L)).thenReturn(1);
        when(batchMapper.selectByIdForUpdate(10L))
                .thenReturn(batchWithCredentials(LocalDateTime.now().minusMinutes(1)));
        LocalDateTime before = LocalDateTime.now();

        assertThat(service.retryFailed(10L, "new-ciphertext")).isEqualTo(1);

        ArgumentCaptor<LocalDateTime> expiry = ArgumentCaptor.forClass(LocalDateTime.class);
        var order = inOrder(itemMapper, batchMapper);
        order.verify(itemMapper).resetFailedByBatchId(10L);
        order.verify(batchMapper).selectByIdForUpdate(10L);
        order.verify(batchMapper).updateCredentials(org.mockito.ArgumentMatchers.eq(10L),
                org.mockito.ArgumentMatchers.eq("new-ciphertext"), expiry.capture());
        assertThat(expiry.getValue()).isBetween(before.plusMinutes(30), LocalDateTime.now().plusMinutes(30));
        verify(batchMapper).refreshSummary(10L);
    }

    @Test
    void clearedCredentialsRequireNewCredentialsForRetry() {
        when(itemMapper.resetFailedByBatchId(10L)).thenReturn(1);
        when(batchMapper.selectByIdForUpdate(10L)).thenReturn(new VideoImportBatch());

        assertThatThrownBy(() -> service.retryFailed(10L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(2012);
    }

    @Test
    void recordsSkippedItemWhenConcurrentBatchWinsActiveUniqueness() {
        doAnswer(invocation -> {
            VideoImportBatch batch = invocation.getArgument(0);
            batch.setId(10L);
            return 1;
        }).when(batchMapper).insert(any(VideoImportBatch.class));
        when(itemMapper.insertQueuedIfAbsent(any(VideoImportItem.class))).thenReturn(0);

        service.createBatch(7L, List.of("BV1xx411c7mD"), "ciphertext");

        ArgumentCaptor<VideoImportItem> itemCaptor = ArgumentCaptor.forClass(VideoImportItem.class);
        verify(itemMapper).insert(itemCaptor.capture());
        assertThat(itemCaptor.getValue().getStatus()).isEqualTo("SKIPPED");
        assertThat(itemCaptor.getValue().getFailReason()).isEqualTo("视频正在导入");
        verify(batchMapper).clearCredentials(10L);
    }

    @Test
    void clearsCredentialsWhenEveryItemIsSkipped() {
        doAnswer(invocation -> {
            VideoImportBatch batch = invocation.getArgument(0);
            batch.setId(10L);
            return 1;
        }).when(batchMapper).insert(any(VideoImportBatch.class));
        when(videoMapper.selectByUserIdAndBvid(7L, "BV1xx411c7mD"))
                .thenReturn(new Video());

        service.createBatch(7L, List.of("BV1xx411c7mD"), "ciphertext");

        verify(batchMapper).clearCredentials(10L);
    }

    @Test
    void clearsCredentialsWhenEveryItemIsInvalidAndCannotBeClaimed() {
        doAnswer(invocation -> {
            VideoImportBatch batch = invocation.getArgument(0);
            batch.setId(10L);
            return 1;
        }).when(batchMapper).insert(any(VideoImportBatch.class));

        service.createBatch(7L, List.of("不是视频"), "ciphertext");

        verify(batchMapper).clearCredentials(10L);
    }

    @Test
    void retainsEncryptedCredentialsAfterFailureSoItemCanBeRetried() {
        VideoImportBatch partialFailed = new VideoImportBatch();
        partialFailed.setStatus("PARTIAL_FAILED");
        when(batchMapper.selectById(10L)).thenReturn(partialFailed);

        service.markFailed(101L, "临时失败", 10L);

        verify(batchMapper, never()).clearCredentials(10L);
    }

    @Test
    void queuesFailedVideoAgainInNewBatch() {
        doAnswer(invocation -> {
            VideoImportBatch batch = invocation.getArgument(0);
            batch.setId(10L);
            return 1;
        }).when(batchMapper).insert(any(VideoImportBatch.class));
        Video failed = new Video();
        failed.setStatus("FAILED");
        when(videoMapper.selectByUserIdAndBvid(7L, "BV1xx411c7mD")).thenReturn(failed);
        when(itemMapper.insertQueuedIfAbsent(any(VideoImportItem.class))).thenReturn(1);

        service.createBatch(7L, List.of("BV1xx411c7mD"), "ciphertext");

        ArgumentCaptor<VideoImportItem> captor = ArgumentCaptor.forClass(VideoImportItem.class);
        verify(itemMapper).insertQueuedIfAbsent(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("QUEUED");
        verify(batchMapper, never()).clearCredentials(10L);
    }

    @Test
    void recoversSuccessfulAndInterruptedImportsBeforeRefreshingAffectedBatches() {
        when(itemMapper.selectRunningBatchIds()).thenReturn(List.of(10L, 11L));
        VideoImportBatch completed = new VideoImportBatch();
        completed.setStatus("COMPLETED");
        VideoImportBatch running = new VideoImportBatch();
        running.setStatus("RUNNING");
        when(batchMapper.selectById(10L)).thenReturn(completed);
        when(batchMapper.selectById(11L)).thenReturn(running);

        service.recoverInterruptedItems();

        var order = inOrder(itemMapper, videoMapper, batchMapper, cleanupMapper);
        order.verify(itemMapper).backfillRunningVideoIds();
        order.verify(itemMapper).completeRunningWithSuccessfulVideo(any());
        order.verify(videoMapper).markInterruptedImportsFailed("服务重启中断导入，请重试");
        order.verify(cleanupMapper).activateAbandonedImportPlans(any(), any());
        order.verify(itemMapper).resetRunningToQueued();
        order.verify(batchMapper).refreshSummary(10L);
        verify(batchMapper).refreshSummary(11L);
        verify(batchMapper).clearCredentials(10L);
        verify(batchMapper, never()).clearCredentials(11L);
        verify(batchMapper, never()).refreshRunningSummaries();
    }

    @Test
    void completesRunningItemWithAlreadySuccessfulVideo() {
        VideoImportItem item = new VideoImportItem();
        item.setId(101L);
        item.setBatchId(10L);
        item.setUserId(7L);
        item.setBvid("BV1xx411c7mD");
        Video successful = new Video();
        successful.setId(99L);
        successful.setStatus("SUCCESS");
        when(videoMapper.selectByUserIdAndBvid(7L, item.getBvid())).thenReturn(successful);

        assertThat(service.completeIfAlreadyImported(item)).isTrue();

        verify(itemMapper).markSucceeded(org.mockito.ArgumentMatchers.eq(101L),
                org.mockito.ArgumentMatchers.eq(99L), any());
        verify(batchMapper).refreshSummary(10L);
    }

    @Test
    void doesNotCompleteItemWithImportStillInProgress() {
        VideoImportItem item = new VideoImportItem();
        item.setUserId(7L);
        item.setBvid("BV1xx411c7mD");
        Video importing = new Video();
        importing.setStatus("IMPORTING");
        when(videoMapper.selectByUserIdAndBvid(7L, item.getBvid())).thenReturn(importing);

        assertThat(service.completeIfAlreadyImported(item)).isFalse();

        verify(itemMapper, never()).markSucceeded(any(), any(), any());
    }

    private VideoImportBatch batchWithCredentials(LocalDateTime expireTime) {
        VideoImportBatch batch = new VideoImportBatch();
        batch.setCredentialsCiphertext("ciphertext");
        batch.setCredentialsExpireTime(expireTime);
        return batch;
    }
}
