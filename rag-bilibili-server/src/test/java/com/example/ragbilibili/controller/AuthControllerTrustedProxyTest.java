package com.example.ragbilibili.controller;

import com.example.ragbilibili.auth.AuthSessionManager;
import com.example.ragbilibili.dto.response.UserResponse;
import com.example.ragbilibili.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@WebMvcTest(AuthController.class)
@TestPropertySource(properties = "auth.trusted-proxies=10.0.0.0/8")
class AuthControllerTrustedProxyTest {
    @Autowired private MockMvc mockMvc;
    @MockBean private UserService userService;
    @MockBean private AuthSessionManager authSessionManager;

    @Test
    void configuredProxySeparatesClientsButIgnoresSpoofedPrefix() throws Exception {
        UserResponse response = new UserResponse();
        response.setId(1L);
        response.setUsername("testuser");
        when(userService.login(any())).thenReturn(response);

        for (int i = 1; i <= 6; i++) {
            login("203.0.113." + i + ", 198.51.100.220, 10.0.0.1", i <= 5 ? 200 : 1006);
        }
        login("198.51.100.221, 10.0.0.1", 200);
    }

    private void login(String forwardedFor, int expectedCode) throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("10.0.0.2");
                            return request;
                        })
                        .header("X-Forwarded-For", forwardedFor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"testuser\",\"password\":\"password123\"}"))
                .andExpect(jsonPath("$.code").value(expectedCode));
    }
}
