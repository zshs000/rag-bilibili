package com.example.ragbilibili.controller;

import com.example.ragbilibili.auth.AuthSessionManager;
import com.example.ragbilibili.dto.response.CursorPage;
import com.example.ragbilibili.dto.response.MessageResponse;
import com.example.ragbilibili.dto.response.SessionResponse;
import com.example.ragbilibili.dto.response.VideoResponse;
import com.example.ragbilibili.service.MessageService;
import com.example.ragbilibili.service.SessionService;
import com.example.ragbilibili.service.VideoQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LibraryPageController.class)
class LibraryPageControllerTest {
    @Autowired private MockMvc mockMvc;
    @MockBean private AuthSessionManager authSessionManager;
    @MockBean private VideoQueryService videoQueryService;
    @MockBean private SessionService sessionService;
    @MockBean private MessageService messageService;

    @BeforeEach
    void authenticate() {
        when(authSessionManager.currentUserId()).thenReturn(7L);
    }

    @Test
    void videoPageUsesDefaultsAndKeepsCursorResponse() throws Exception {
        VideoResponse video = new VideoResponse();
        video.setId(19L);
        when(videoQueryService.pageVideos(7L, null, 30, null, null))
                .thenReturn(new CursorPage<>(List.of(video), 19L, true));

        mockMvc.perform(get("/api/videos/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items[0].id").value(19))
                .andExpect(jsonPath("$.data.nextCursor").value(19))
                .andExpect(jsonPath("$.data.hasMore").value(true));
    }

    @Test
    void sessionPagePassesSearchAndCursorToCurrentUserService() throws Exception {
        when(sessionService.pageSessions(7L, 20L, 10, "视频"))
                .thenReturn(new CursorPage<SessionResponse>(List.of(), null, false));

        mockMvc.perform(get("/api/sessions/page")
                        .param("beforeId", "20").param("limit", "10").param("q", "视频"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.hasMore").value(false));

        verify(sessionService).pageSessions(7L, 20L, 10, "视频");
    }

    @Test
    void messagePagePassesSessionAndCursorWithoutChangingItemOrder() throws Exception {
        MessageResponse first = new MessageResponse();
        first.setId(18L);
        MessageResponse second = new MessageResponse();
        second.setId(19L);
        when(messageService.pageMessages(5L, 7L, 20L, 2))
                .thenReturn(new CursorPage<>(List.of(first, second), 18L, true));

        mockMvc.perform(get("/api/sessions/5/messages/page")
                        .param("beforeId", "20").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value(18))
                .andExpect(jsonPath("$.data.items[1].id").value(19))
                .andExpect(jsonPath("$.data.nextCursor").value(18));
    }

    @Test
    void malformedCursorParametersReturnParameterErrorBeforeCallingServices() throws Exception {
        mockMvc.perform(get("/api/videos/page").param("limit", "abc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(get("/api/sessions/not-a-number/messages/page"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verifyNoInteractions(videoQueryService, sessionService, messageService);
    }
}
