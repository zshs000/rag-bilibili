package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.VideoStatus;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.MessageSourceMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.mapper.VectorMappingMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;

/**
 * 视频删除数据库事务服务。
 */
@Slf4j
@Service
public class VideoDeleteTxService {

    @Autowired
    private VideoMapper videoMapper;

    @Autowired
    private ChunkMapper chunkMapper;

    @Autowired
    private VectorMappingMapper vectorMappingMapper;

    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private MessageMapper messageMapper;

    @Autowired
    private MessageSourceMapper messageSourceMapper;

    @Autowired
    private VectorCleanupMapper cleanupMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<String> deleteVideoData(Long videoId, Long userId) {
        Video video = videoMapper.selectByIdForUpdate(videoId);
        if (video == null || !video.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.VIDEO_NOT_FOUND);
        }
        if (VideoStatus.IMPORTING.getCode().equals(video.getStatus())) {
            throw new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED.getCode(), "视频正在导入，请完成后再删除");
        }

        List<String> vectorIds = vectorMappingMapper.selectVectorIdsByVideoId(videoId);
        if (!vectorIds.isEmpty()) {
            cleanupMapper.enqueueDeletedVectors(userId, videoId, vectorIds, LocalDateTime.now());
        }
        messageSourceMapper.deleteByVideoIdSessions(videoId);
        messageMapper.deleteByVideoId(videoId);

        sessionMapper.deleteByVideoId(videoId);
        vectorMappingMapper.deleteByVideoId(videoId);
        chunkMapper.deleteByVideoId(videoId);
        String bvid = video.getBvid();
        videoMapper.deleteById(videoId);

        log.info("视频DB删除成功: userId={}, videoId={}, bvid={}", userId, videoId, bvid);
        return vectorIds == null ? Collections.emptyList() : vectorIds;
    }
}
