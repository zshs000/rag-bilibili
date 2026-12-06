package com.example.ragbilibili.service;

import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.entity.VideoChunkCount;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class VideoQueryServiceTest {
    @Mock private VideoMapper videoMapper;
    @Mock private ChunkMapper chunkMapper;
    @InjectMocks private VideoQueryService service;

    @Test
    void pageUsesLookaheadAndCountsOnlyReturnedVideosInOneQuery() {
        when(videoMapper.selectPageByUserId(7L, 20L, 3, "标题", "SUCCESS"))
                .thenReturn(List.of(video(19), video(18), video(17)));
        VideoChunkCount count = new VideoChunkCount();
        count.setVideoId(19L);
        count.setChunkCount(5);
        when(chunkMapper.countByVideoIds(List.of(19L, 18L))).thenReturn(List.of(count));

        var page = service.pageVideos(7L, 20L, 2, " 标题 ", "SUCCESS");

        assertEquals(List.of(19L, 18L), page.items().stream().map(item -> item.getId()).toList());
        assertEquals(List.of(5, 0), page.items().stream().map(item -> item.getChunkCount()).toList());
        assertTrue(page.hasMore());
        assertEquals(18L, page.nextCursor());
        verify(chunkMapper).countByVideoIds(List.of(19L, 18L));
        verifyNoMoreInteractions(chunkMapper);
    }

    @Test
    void compatibilityListAlsoUsesOneAggregateCountQuery() {
        when(videoMapper.selectByUserId(7L)).thenReturn(List.of(video(8), video(4)));
        when(chunkMapper.countByVideoIds(List.of(8L, 4L))).thenReturn(List.of());

        assertEquals(2, service.listVideos(7L).size());

        verify(chunkMapper).countByVideoIds(List.of(8L, 4L));
        verifyNoMoreInteractions(chunkMapper);
    }

    @Test
    void emptyPageDoesNotIssueEmptyInQuery() {
        when(videoMapper.selectPageByUserId(7L, null, 31, null, null)).thenReturn(List.of());

        var page = service.pageVideos(7L, null, 30, " ", null);

        assertEquals(List.of(), page.items());
        assertFalse(page.hasMore());
        assertNull(page.nextCursor());
        verifyNoInteractions(chunkMapper);
    }

    @Test
    void rejectsInvalidBoundsAndStatusBeforeDatabaseQueries() {
        assertThrows(BusinessException.class, () -> service.pageVideos(7L, 0L, 30, null, null));
        assertThrows(BusinessException.class, () -> service.pageVideos(7L, null, 101, null, null));
        assertThrows(BusinessException.class, () -> service.pageVideos(7L, null, 0, null, null));
        assertThrows(BusinessException.class, () -> service.pageVideos(7L, null, 30, "a".repeat(101), null));
        assertThrows(BusinessException.class, () -> service.pageVideos(7L, null, 30, null, "UNKNOWN"));
        verifyNoInteractions(videoMapper, chunkMapper);
    }

    private Video video(long id) {
        Video video = new Video();
        video.setId(id);
        video.setUserId(7L);
        video.setBvid("BV" + id);
        video.setTitle("标题" + id);
        video.setStatus("SUCCESS");
        video.setImportTime(LocalDateTime.of(2026, 12, 6, 10, 0));
        return video;
    }
}
