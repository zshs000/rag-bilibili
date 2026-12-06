package com.example.ragbilibili.service;

import com.example.ragbilibili.dto.response.CursorPage;
import com.example.ragbilibili.dto.response.VideoResponse;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.entity.VideoChunkCount;
import com.example.ragbilibili.enums.VideoStatus;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class VideoQueryService {
    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final VideoMapper videoMapper;
    private final ChunkMapper chunkMapper;

    public VideoQueryService(VideoMapper videoMapper, ChunkMapper chunkMapper) {
        this.videoMapper = videoMapper;
        this.chunkMapper = chunkMapper;
    }

    public List<VideoResponse> listVideos(Long userId) {
        return toResponses(videoMapper.selectByUserId(userId));
    }

    public CursorPage<VideoResponse> pageVideos(Long userId, Long beforeId, int limit, String query, String status) {
        CursorQuery.validate(beforeId, limit, query);
        if (status != null && !status.isBlank()) {
            boolean valid = false;
            for (VideoStatus value : VideoStatus.values()) {
                valid |= value.getCode().equals(status);
            }
            if (!valid) {
                throw new BusinessException(ErrorCode.PARAM_ERROR);
            }
        } else {
            status = null;
        }
        List<Video> found = videoMapper.selectPageByUserId(
                userId, beforeId, limit + 1, CursorQuery.normalizeQuery(query), status);
        boolean hasMore = found.size() > limit;
        List<Video> videos = found.subList(0, Math.min(limit, found.size()));
        Long nextCursor = hasMore ? videos.get(videos.size() - 1).getId() : null;
        return new CursorPage<>(toResponses(videos), nextCursor, hasMore);
    }

    private List<VideoResponse> toResponses(List<Video> videos) {
        if (videos.isEmpty()) {
            return List.of();
        }
        List<Long> videoIds = videos.stream().map(Video::getId).toList();
        Map<Long, VideoChunkCount> counts = chunkMapper.countByVideoIds(videoIds).stream()
                .collect(Collectors.toMap(VideoChunkCount::getVideoId, Function.identity()));
        return videos.stream().map(video -> {
            VideoResponse response = new VideoResponse();
            response.setId(video.getId());
            response.setBvid(video.getBvid());
            response.setTitle(video.getTitle());
            response.setDescription(video.getDescription());
            response.setImportTime(video.getImportTime().format(FORMATTER));
            response.setStatus(video.getStatus());
            response.setFailReason(video.getFailReason());
            VideoChunkCount count = counts.get(video.getId());
            response.setChunkCount(count == null ? 0 : count.getChunkCount());
            return response;
        }).toList();
    }
}
