package com.example.ragbilibili.service.impl;

import com.example.ragbilibili.dto.request.CreateSessionRequest;
import com.example.ragbilibili.dto.response.SessionResponse;
import com.example.ragbilibili.dto.response.CursorPage;
import com.example.ragbilibili.entity.Session;
import com.example.ragbilibili.entity.SessionWithVideoTitle;
import com.example.ragbilibili.entity.Video;
import com.example.ragbilibili.enums.SessionType;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.mapper.MessageMapper;
import com.example.ragbilibili.mapper.MessageSourceMapper;
import com.example.ragbilibili.mapper.SessionMapper;
import com.example.ragbilibili.mapper.VideoMapper;
import com.example.ragbilibili.service.SessionService;
import com.example.ragbilibili.service.CursorQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class SessionServiceImpl implements SessionService {
    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private VideoMapper videoMapper;

    @Autowired
    private MessageMapper messageMapper;

    @Autowired
    private MessageSourceMapper messageSourceMapper;

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    public SessionResponse createSession(CreateSessionRequest request, Long userId) {
        String sessionType = request.getSessionType();
        if (!sessionType.equals(SessionType.SINGLE_VIDEO.getCode()) &&
            !sessionType.equals(SessionType.ALL_VIDEOS.getCode())) {
            throw new BusinessException(ErrorCode.SESSION_TYPE_ERROR);
        }

        if (sessionType.equals(SessionType.SINGLE_VIDEO.getCode())) {
            if (request.getVideoId() == null) {
                throw new BusinessException(ErrorCode.PARAM_ERROR);
            }
            Video video = videoMapper.selectById(request.getVideoId());
            if (video == null || !video.getUserId().equals(userId)) {
                throw new BusinessException(ErrorCode.VIDEO_NOT_FOUND);
            }
        }

        Session session = new Session();
        session.setUserId(userId);
        session.setSessionType(sessionType);
        session.setVideoId(sessionType.equals(SessionType.SINGLE_VIDEO.getCode()) ? request.getVideoId() : null);
        session.setCreateTime(LocalDateTime.now());

        sessionMapper.insert(session);

        return convertToResponse(session);
    }

    @Override
    public List<SessionResponse> listSessions(Long userId) {
        List<SessionWithVideoTitle> sessions = sessionMapper.selectWithVideoTitleByUserId(userId);
        return sessions.stream()
                .map(this::convertToResponse)
                .collect(Collectors.toList());
    }

    @Override
    public CursorPage<SessionResponse> pageSessions(Long userId, Long beforeId, int limit, String query) {
        CursorQuery.validate(beforeId, limit, query);
        List<SessionWithVideoTitle> found = sessionMapper.selectPageWithVideoTitleByUserId(
                userId, beforeId, limit + 1, CursorQuery.normalizeQuery(query));
        boolean hasMore = found.size() > limit;
        List<SessionWithVideoTitle> sessions = found.subList(0, Math.min(limit, found.size()));
        Long nextCursor = hasMore ? sessions.get(sessions.size() - 1).getId() : null;
        return new CursorPage<>(sessions.stream().map(this::convertToResponse).toList(), nextCursor, hasMore);
    }

    @Override
    public SessionResponse getSession(Long sessionId, Long userId) {
        Session session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }
        return convertToResponse(session);
    }

    @Override
    @Transactional
    public void deleteSession(Long sessionId, Long userId) {
        Session session = sessionMapper.selectById(sessionId);
        if (session == null || !session.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }

        messageSourceMapper.deleteBySessionId(sessionId);
        messageMapper.deleteBySessionId(sessionId);
        sessionMapper.deleteById(sessionId);
    }

    private SessionResponse convertToResponse(Session session) {
        SessionResponse response = new SessionResponse();
        response.setId(session.getId());
        response.setSessionType(session.getSessionType());
        response.setVideoId(session.getVideoId());
        response.setCreateTime(session.getCreateTime().format(FORMATTER));

        if (session.getVideoId() != null) {
            Video video = videoMapper.selectById(session.getVideoId());
            if (video != null) {
                response.setVideoTitle(video.getTitle());
            }
        }

        return response;
    }

    private SessionResponse convertToResponse(SessionWithVideoTitle session) {
        SessionResponse response = new SessionResponse();
        response.setId(session.getId());
        response.setSessionType(session.getSessionType());
        response.setVideoId(session.getVideoId());
        response.setCreateTime(session.getCreateTime().format(FORMATTER));
        response.setVideoTitle(session.getVideoTitle());
        return response;
    }
}
