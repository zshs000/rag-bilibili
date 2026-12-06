package com.example.ragbilibili.controller;

import com.example.ragbilibili.auth.AuthSessionManager;
import com.example.ragbilibili.common.Result;
import com.example.ragbilibili.dto.response.CursorPage;
import com.example.ragbilibili.dto.response.MessageResponse;
import com.example.ragbilibili.dto.response.SessionResponse;
import com.example.ragbilibili.dto.response.VideoResponse;
import com.example.ragbilibili.service.MessageService;
import com.example.ragbilibili.service.SessionService;
import com.example.ragbilibili.service.VideoQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class LibraryPageController {
    private final VideoQueryService videoQueryService;
    private final SessionService sessionService;
    private final MessageService messageService;
    private final AuthSessionManager authSessionManager;

    public LibraryPageController(VideoQueryService videoQueryService, SessionService sessionService,
                                 MessageService messageService, AuthSessionManager authSessionManager) {
        this.videoQueryService = videoQueryService;
        this.sessionService = sessionService;
        this.messageService = messageService;
        this.authSessionManager = authSessionManager;
    }

    @GetMapping("/videos/page")
    public Result<CursorPage<VideoResponse>> pageVideos(
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "30") int limit,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String status) {
        return Result.success(videoQueryService.pageVideos(
                authSessionManager.currentUserId(), beforeId, limit, q, status));
    }

    @GetMapping("/sessions/page")
    public Result<CursorPage<SessionResponse>> pageSessions(
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "30") int limit,
            @RequestParam(required = false) String q) {
        return Result.success(sessionService.pageSessions(authSessionManager.currentUserId(), beforeId, limit, q));
    }

    @GetMapping("/sessions/{sessionId}/messages/page")
    public Result<CursorPage<MessageResponse>> pageMessages(
            @PathVariable Long sessionId,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "30") int limit) {
        return Result.success(messageService.pageMessages(sessionId, authSessionManager.currentUserId(), beforeId, limit));
    }
}
