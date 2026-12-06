package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.VideoStatus;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.mapper.VectorCleanupMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 视频状态写入器
 *
 * 使用独立事务（REQUIRES_NEW）更新视频失败状态，确保即使外层事务回滚，
 * 失败记录也能持久化。这解决了 @Transactional + catch-rethrow 场景下
 * 失败状态被一同回滚的问题。
 */
@Component
public class VideoStatusWriter {

    @Autowired
    private VideoMapper videoMapper;

    @Autowired
    private VectorCleanupMapper cleanupMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(Video video, String reason, String attemptId) {
        Video current = videoMapper.selectByIdForUpdate(video.getId());
        if (current != null && video.getUserId().equals(current.getUserId())
                && VideoStatus.IMPORTING.getCode().equals(current.getStatus())
                && cleanupMapper.countImportPlans(attemptId, video.getId(), video.getUserId()) > 0) {
            String safeReason = reason == null ? "视频导入失败" : reason;
            current.setStatus(VideoStatus.FAILED.getCode());
            current.setFailReason(safeReason.substring(0, Math.min(safeReason.length(), 500)));
            videoMapper.update(current);
            video.setStatus(current.getStatus());
            video.setFailReason(current.getFailReason());
        }
        LocalDateTime now = LocalDateTime.now();
        cleanupMapper.activateImportAttempt(attemptId, now,
                now.plusSeconds(VectorCleanupService.UNCERTAIN_CONFIRMATION_DELAY_SECONDS));
    }
}
