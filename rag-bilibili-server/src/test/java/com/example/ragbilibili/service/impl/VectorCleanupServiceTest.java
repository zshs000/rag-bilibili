package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.VectorCleanupTask;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import com.example.ragbilibili.service.RagDependencyProvider;
import com.example.ragbilibili.vectorstore.dashvector.DashVectorStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VectorCleanupServiceTest {
    private static final Instant START = Instant.parse("2026-12-06T10:00:00Z");
    private static final LocalDateTime NOW = LocalDateTime.ofInstant(START, ZoneOffset.UTC);

    @Mock private VectorCleanupMapper mapper;
    @Mock private RagDependencyProvider ragDependencyProvider;
    @Mock private DashVectorStore store;
    private MutableClock clock;
    private VectorCleanupService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        service = new VectorCleanupService(mapper, ragDependencyProvider, clock);
    }

    @Test
    void acknowledgesOrdinaryDeleteOnlyAfterRemoteConfirmation() {
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task(1L, false)));
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);

        service.cleanupPending();

        var order = inOrder(store, mapper);
        order.verify(store).delete(List.of("vector-1"));
        order.verify(mapper).deletePendingByIds(List.of(1L));
        verify(mapper, never()).confirmFirstDeletion(any(), any(), any());
    }

    @Test
    void retainsTaskAndSchedulesRetryWhenRemoteDeleteFails() {
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task(1L, false)));
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);
        doThrow(new IllegalStateException("remote failure")).when(store).delete(List.of("vector-1"));

        assertDoesNotThrow(service::cleanupPending);

        verify(mapper, never()).deletePendingByIds(any());
        verify(mapper, never()).confirmFirstDeletion(any(), any(), any());
        verify(mapper).recordFailure(List.of(1L), "IllegalStateException", NOW.plusSeconds(10));
    }

    @Test
    void retainsTaskWhenVectorServiceIsUnavailable() {
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task(1L, false)));

        service.cleanupPending();

        verifyNoInteractions(store);
        verify(mapper, never()).deletePendingByIds(any());
        verify(mapper, never()).recordFailure(any(), any(), any());
    }

    @Test
    void skipsVectorDependencyWhenNoTaskIsDue() {
        service.cleanupPending();

        verifyNoInteractions(ragDependencyProvider, store);
    }

    @Test
    void uncertainWriteNeedsTwoSuccessfulDeletesSeparatedByConfirmationDelay() {
        VectorCleanupTask task = task(1L, true);
        task.setNextAttemptTime(NOW);
        when(mapper.selectDue(any(LocalDateTime.class), eq(100))).thenAnswer(invocation -> {
            LocalDateTime now = invocation.getArgument(0);
            return task.getNextAttemptTime().isAfter(now) ? List.of() : List.of(task);
        });
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);
        doAnswer(invocation -> {
            task.setConfirmedDeleteTime(invocation.getArgument(1));
            task.setNextAttemptTime(invocation.getArgument(2));
            return 1;
        }).when(mapper).confirmFirstDeletion(List.of(1L), NOW, NOW.plusSeconds(60));

        service.cleanupPending();

        verify(mapper, never()).deletePendingByIds(any());
        clock.advanceSeconds(59);
        service.cleanupPending();
        verify(store, times(1)).delete(List.of("vector-1"));
        clock.advanceSeconds(1);
        service.cleanupPending();

        verify(store, times(2)).delete(List.of("vector-1"));
        verify(mapper).deletePendingByIds(List.of(1L));
    }

    @Test
    void retriesTaskWhenRemoteDeleteSucceedsButAcknowledgementFails() {
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task(1L, false)));
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);
        doThrow(new IllegalStateException("database unavailable")).when(mapper).deletePendingByIds(List.of(1L));

        assertDoesNotThrow(service::cleanupPending);

        verify(store).delete(List.of("vector-1"));
        verify(mapper).recordFailure(List.of(1L), "IllegalStateException", NOW.plusSeconds(10));
    }

    @Test
    void retainsTaskEvenWhenRetryTimeCannotBePersisted() {
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task(1L, false)));
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);
        doThrow(new IllegalStateException("remote failure")).when(store).delete(anyList());
        doThrow(new IllegalStateException("database failure")).when(mapper).recordFailure(any(), any(), any());

        assertDoesNotThrow(service::cleanupPending);

        verify(mapper, never()).deletePendingByIds(any());
    }

    @Test
    void capsFailureBackoffWithoutDroppingTask() {
        VectorCleanupTask task = task(1L, false);
        task.setRetryCount(100);
        when(mapper.selectDue(NOW, 100)).thenReturn(List.of(task));
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);
        doThrow(new IllegalStateException()).when(store).delete(anyList());

        service.cleanupPending();

        verify(mapper).recordFailure(List.of(1L), "IllegalStateException", NOW.plusSeconds(3600));
        verify(mapper, never()).deletePendingByIds(any());
    }

    @Test
    void targetedCleanupQueriesAndDeletesAtMostOneHundredIdsPerBatch() {
        List<String> vectorIds = IntStream.rangeClosed(1, 205).mapToObj(i -> "vector-" + i).toList();
        when(mapper.selectDueByVectorIds(any(), eq(NOW))).thenAnswer(invocation -> {
            List<String> ids = invocation.getArgument(0);
            return ids.stream().map(id -> task(Long.parseLong(id.substring(7)), false)).toList();
        });
        when(ragDependencyProvider.vectorStoreIfAvailable()).thenReturn(store);

        service.cleanupNow(vectorIds);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> batches = ArgumentCaptor.forClass(List.class);
        verify(store, times(3)).delete(batches.capture());
        assertThat(batches.getAllValues()).extracting(List::size).containsExactly(100, 100, 5);
        assertThat(batches.getAllValues().stream().flatMap(List::stream).toList()).isEqualTo(vectorIds);
        verify(mapper, never()).selectDue(any(), anyInt());
    }

    @Test
    void skipsOverlappingCleanupAndReleasesGuardAfterFailure() {
        when(mapper.selectDue(NOW, 100)).thenAnswer(invocation -> {
            service.cleanupNow(List.of("vector-2"));
            throw new IllegalStateException("database unavailable");
        });

        assertDoesNotThrow(service::cleanupPending);
        assertDoesNotThrow(service::cleanupPending);

        verify(mapper, times(2)).selectDue(NOW, 100);
        verify(mapper, never()).selectDueByVectorIds(any(), any());
    }

    private VectorCleanupTask task(Long id, boolean uncertain) {
        VectorCleanupTask task = new VectorCleanupTask();
        task.setId(id);
        task.setVectorId("vector-" + id);
        task.setState("PENDING");
        task.setUncertainWrite(uncertain);
        task.setRetryCount(0);
        return task;
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advanceSeconds(long seconds) {
            instant = instant.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
