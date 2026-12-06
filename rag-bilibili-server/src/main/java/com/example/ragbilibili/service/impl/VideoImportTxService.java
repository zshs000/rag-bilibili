package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Chunk;
import com.example.ragbilibili.entity.VectorMapping;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.VideoStatus;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.ChunkMapper;
import com.example.ragbilibili.mapper.VideoImportItemMapper;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import com.example.ragbilibili.mapper.VectorMappingMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 字幕导入数据库事务服务。
 */
@Service
public class VideoImportTxService {

    @Autowired
    private VideoMapper videoMapper;

    @Autowired
    private ChunkMapper chunkMapper;

    @Autowired
    private VectorMappingMapper vectorMappingMapper;

    @Autowired
    private VideoImportItemMapper itemMapper;

    @Autowired
    private VectorCleanupMapper cleanupMapper;

    @Transactional
    public Video createImportingVideo(PreparedVideoImportData prepared, Long userId) {
        return createImportingVideo(prepared, userId, null);
    }

    @Transactional
    public Video createImportingVideo(PreparedVideoImportData prepared, Long userId, Long itemId) {
        Video existingVideo = videoMapper.selectByUserIdAndBvidForUpdate(userId, prepared.getBvid());
        if (existingVideo != null) {
            if (VideoStatus.FAILED.getCode().equals(existingVideo.getStatus())) {
                existingVideo.setTitle(prepared.getTitle());
                existingVideo.setDescription(prepared.getDescription());
                existingVideo.setStatus(VideoStatus.IMPORTING.getCode());
                existingVideo.setFailReason(null);
                existingVideo.setImportTime(LocalDateTime.now());
                videoMapper.update(existingVideo);
                bindItem(itemId, userId, prepared.getBvid(), existingVideo.getId());
                saveImportPlans(prepared, userId, existingVideo.getId());
                return existingVideo;
            }
            throw new BusinessException(ErrorCode.VIDEO_ALREADY_EXISTS);
        }

        Video video = new Video();
        video.setUserId(userId);
        video.setBvid(prepared.getBvid());
        video.setTitle(prepared.getTitle());
        video.setDescription(prepared.getDescription());
        video.setStatus(VideoStatus.IMPORTING.getCode());
        video.setImportTime(LocalDateTime.now());
        videoMapper.insert(video);
        bindItem(itemId, userId, prepared.getBvid(), video.getId());
        saveImportPlans(prepared, userId, video.getId());
        return video;
    }

    private void saveImportPlans(PreparedVideoImportData prepared, Long userId, Long videoId) {
        if (!prepared.getVectorIds().isEmpty()) {
            int saved = cleanupMapper.insertImportPlans(userId, videoId, prepared.getAttemptId(),
                    prepared.getVectorIds(), LocalDateTime.now());
            if (saved != prepared.getVectorIds().size()) {
                throw new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED);
            }
        }
    }

    private void bindItem(Long itemId, Long userId, String bvid, Long videoId) {
        if (itemId != null && itemMapper.bindRunningVideo(itemId, userId, bvid, videoId) != 1) {
            throw new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED);
        }
    }

    @Transactional
    public void finalizeImportSuccess(Video video, Long userId, PreparedVideoImportData prepared) {
        Video current = videoMapper.selectByIdForUpdate(video.getId());
        if (current == null || !userId.equals(current.getUserId())
                || !VideoStatus.IMPORTING.getCode().equals(current.getStatus())
                || cleanupMapper.countImportPlans(prepared.getAttemptId(), video.getId(), userId)
                        != prepared.getVectorIds().size()) {
            throw new BusinessException(ErrorCode.VIDEO_IMPORT_FAILED);
        }
        LocalDateTime now = LocalDateTime.now();
        List<Chunk> chunks = new ArrayList<>(prepared.getChunkPayloads().size());
        for (PreparedVideoImportData.PreparedChunkPayload payload : prepared.getChunkPayloads()) {
            Chunk chunk = new Chunk();
            chunk.setVideoId(video.getId());
            chunk.setUserId(userId);
            chunk.setBvid(prepared.getBvid());
            chunk.setTitle(prepared.getTitle());
            chunk.setChunkIndex(payload.getChunkIndex());
            chunk.setTotalChunks(payload.getTotalChunks());
            chunk.setChunkText(payload.getChunkText());
            chunk.setCid(payload.getCid());
            chunk.setPageNumber(payload.getPageNumber());
            chunk.setStartTimeMs(payload.getStartTimeMs());
            chunk.setEndTimeMs(payload.getEndTimeMs());
            chunk.setSubtitleLanguage(payload.getSubtitleLanguage());
            chunk.setCreateTime(now);
            chunks.add(chunk);
        }

        if (!chunks.isEmpty()) {
            chunkMapper.batchInsert(chunks);
        }

        List<VectorMapping> mappings = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            PreparedVideoImportData.PreparedChunkPayload payload = prepared.getChunkPayloads().get(i);

            VectorMapping mapping = new VectorMapping();
            mapping.setUserId(userId);
            mapping.setVideoId(video.getId());
            mapping.setChunkId(chunk.getId());
            mapping.setVectorId(payload.getVectorId());
            mapping.setCreateTime(now);
            mappings.add(mapping);
        }

        if (!mappings.isEmpty()) {
            vectorMappingMapper.batchInsert(mappings);
        }

        video.setStatus(VideoStatus.SUCCESS.getCode());
        video.setFailReason(null);
        videoMapper.update(video);
        cleanupMapper.deleteImportPlans(prepared.getAttemptId());
    }
}
