package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.dto.request.ImportVideoRequest;
import com.example.ragbilibili.dto.response.VideoResponse;
import com.example.ragbilibili.entity.VideoImportBatch;
import com.example.ragbilibili.entity.VideoImportItem;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.service.BatchCredentialCipher;
import com.example.ragbilibili.service.BatchImportCredentials;
import com.example.ragbilibili.service.VideoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoImportBatchDispatcherTest {
    @Mock private VideoImportBatchTxService txService;
    @Mock private VideoService videoService;
    @Mock private BatchCredentialCipher credentialCipher;
    @Mock private TaskExecutor batchImportExecutor;
    @InjectMocks private VideoImportBatchDispatcher dispatcher;

    @BeforeEach
    void allowDispatchAfterRecovery() {
        ReflectionTestUtils.setField(dispatcher, "recoveryComplete", true);
    }

    @Test
    void dispatchesExactlyTwoWorkersAndMarksSuccessfulItem() {
        VideoImportItem item = item();
        when(txService.claimNext(anyLong())).thenReturn(item, null, null);
        when(txService.loadBatch(10L)).thenReturn(batch());
        when(credentialCipher.decrypt("ciphertext"))
                .thenReturn(new BatchImportCredentials("sess", "csrf", "buvid"));
        VideoResponse response = new VideoResponse();
        response.setId(99L);
        when(videoService.importBatchVideo(any(ImportVideoRequest.class), eq(7L), eq(101L))).thenReturn(response);

        dispatcher.dispatch();

        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);
        verify(txService).markSucceeded(101L, 99L, 10L);
    }

    @Test
    void isolatesItemFailureAndContinuesDraining() {
        VideoImportItem first = item();
        VideoImportItem second = item();
        second.setId(102L);
        when(txService.claimNext(anyLong())).thenReturn(first, second, null, null);
        when(txService.loadBatch(10L)).thenReturn(batch());
        when(credentialCipher.decrypt("ciphertext"))
                .thenReturn(new BatchImportCredentials("sess", "csrf", "buvid"));
        doThrow(new RuntimeException("secret detail"))
                .doReturn(null)
                .when(videoService).importBatchVideo(any(ImportVideoRequest.class), eq(7L), any());

        dispatcher.dispatch();
        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);

        verify(txService).markFailed(101L, "导入失败，请稍后重试", 10L);
        verify(txService).markSucceeded(102L, null, 10L);
    }

    @Test
    void advancesUserCursorAndStartsEachWorkerFromZero() {
        VideoImportItem first = item();
        VideoImportItem second = item();
        second.setId(102L);
        second.setUserId(8L);
        when(txService.claimNext(0L)).thenReturn(first, (VideoImportItem) null);
        when(txService.claimNext(7L)).thenReturn(second);
        when(txService.claimNext(8L)).thenReturn(null);
        when(txService.completeIfAlreadyImported(any())).thenReturn(true);

        dispatcher.dispatch();
        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);

        ArgumentCaptor<Long> cursors = ArgumentCaptor.forClass(Long.class);
        verify(txService, org.mockito.Mockito.times(4)).claimNext(cursors.capture());
        assertThat(cursors.getAllValues()).containsExactly(0L, 7L, 8L, 0L);
    }

    @Test
    void recoversInterruptedItemsWhenApplicationStarts() {
        ReflectionTestUtils.setField(dispatcher, "recoveryComplete", false);
        dispatcher.recoverAndDispatch();

        verify(txService).recoverInterruptedItems();
        verify(txService).clearExpiredCredentials();
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(any(Runnable.class));
    }

    @Test
    void expiredItemFailsWithoutDecryptingOrImporting() {
        when(txService.claimNext(anyLong())).thenReturn(item(), null, null);
        VideoImportBatch expired = batch();
        expired.setCredentialsExpireTime(LocalDateTime.now().minusMinutes(1));
        when(txService.loadBatch(10L)).thenReturn(expired);

        dispatcher.dispatch();
        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);

        verify(credentialCipher, never()).decrypt(any());
        verify(videoService, never()).importBatchVideo(any(), any(), any());
        verify(txService).markFailed(101L, ErrorCode.VIDEO_IMPORT_CREDENTIAL_EXPIRED.getMessage(), 10L);
    }

    @Test
    void periodicallyClearsExpiredCredentials() {
        dispatcher.expireCredentials();

        verify(txService).clearExpiredCredentials();
    }

    @Test
    void doesNotDispatchBeforeStartupRecoveryCompletes() {
        ReflectionTestUtils.setField(dispatcher, "recoveryComplete", false);

        dispatcher.dispatch();
        dispatcher.compensateMissedNotification();

        verify(txService, never()).hasQueuedItems();
        verify(batchImportExecutor, never()).execute(any(Runnable.class));
    }

    @Test
    void completesExistingSuccessfulVideoBeforeReadingCredentials() {
        VideoImportItem item = item();
        when(txService.claimNext(anyLong())).thenReturn(item, null, null);
        when(txService.completeIfAlreadyImported(item)).thenReturn(true);

        dispatcher.dispatch();
        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);

        verify(txService, never()).loadBatch(any());
        verify(videoService, never()).importBatchVideo(any(), any(), any());
    }

    @Test
    void completesVideoThatSucceedsBetweenPrecheckAndImport() {
        VideoImportItem item = item();
        when(txService.claimNext(anyLong())).thenReturn(item, null, null);
        when(txService.completeIfAlreadyImported(item)).thenReturn(false, true);
        when(txService.loadBatch(10L)).thenReturn(batch());
        when(credentialCipher.decrypt("ciphertext"))
                .thenReturn(new BatchImportCredentials("sess", "csrf", "buvid"));
        when(videoService.importBatchVideo(any(), eq(7L), eq(101L)))
                .thenThrow(new BusinessException(ErrorCode.VIDEO_ALREADY_EXISTS));

        dispatcher.dispatch();
        ArgumentCaptor<Runnable> workers = ArgumentCaptor.forClass(Runnable.class);
        verify(batchImportExecutor, org.mockito.Mockito.times(2)).execute(workers.capture());
        workers.getAllValues().forEach(Runnable::run);

        verify(txService, org.mockito.Mockito.times(2)).completeIfAlreadyImported(item);
        verify(txService, never()).markFailed(any(), any(), any());
    }

    @Test
    void rejectedExecutorDoesNotRecursivelyResubmit() {
        doThrow(new org.springframework.core.task.TaskRejectedException("busy"))
                .when(batchImportExecutor).execute(any(Runnable.class));

        dispatcher.dispatch();

        verify(batchImportExecutor).execute(any(Runnable.class));
    }

    private VideoImportItem item() {
        VideoImportItem item = new VideoImportItem();
        item.setId(101L);
        item.setBatchId(10L);
        item.setUserId(7L);
        item.setBvid("BV1xx411c7mD");
        return item;
    }

    private VideoImportBatch batch() {
        VideoImportBatch batch = new VideoImportBatch();
        batch.setId(10L);
        batch.setCredentialsCiphertext("ciphertext");
        batch.setCredentialsExpireTime(LocalDateTime.now().plusMinutes(30));
        return batch;
    }
}
