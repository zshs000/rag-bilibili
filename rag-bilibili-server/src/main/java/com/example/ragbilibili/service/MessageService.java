package com.example.ragbilibili.service;

import com.example.ragbilibili.dto.response.MessageResponse;
import com.example.ragbilibili.dto.response.CursorPage;
import java.util.List;

/**
 * 消息服务接口
 */
public interface MessageService {
    /**
     * 获取会话消息列表
     */
    List<MessageResponse> listMessages(Long sessionId, Long userId);

    CursorPage<MessageResponse> pageMessages(Long sessionId, Long userId, Long beforeId, int limit);
}
