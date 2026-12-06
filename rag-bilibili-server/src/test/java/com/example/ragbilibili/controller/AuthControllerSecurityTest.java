package com.example.ragbilibili.controller;

import com.example.ragbilibili.dto.request.LoginRequest;
import com.example.ragbilibili.dto.request.RegisterRequest;
import com.example.ragbilibili.dto.response.UserResponse;
import com.example.ragbilibili.auth.AuthSessionManager;
import com.example.ragbilibili.service.UserService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 针对安全加固改动的回归测试
 */
@WebMvcTest(AuthController.class)
class AuthControllerSecurityTest {
    private static final AtomicInteger NEXT_CLIENT = new AtomicInteger();
    private String clientIp;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private UserService userService;

    @MockBean
    private AuthSessionManager authSessionManager;

    @BeforeEach
    void useDistinctClientAddress() {
        clientIp = "2001:db8::" + Integer.toHexString(NEXT_CLIENT.incrementAndGet());
    }

    private MockHttpServletRequestBuilder clientPost(String path) {
        return post(path).with(request -> {
            request.setRemoteAddr(clientIp);
            return request;
        });
    }

    @Test
    void testRegisterRateLimit() throws Exception {
        UserResponse response = new UserResponse();
        response.setId(1L);
        response.setUsername("user");
        when(userService.register(any())).thenReturn(response);

        RegisterRequest request = new RegisterRequest();
        request.setUsername("validuser");
        request.setPassword("password123");
        String body = objectMapper.writeValueAsString(request);

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(clientPost("/api/auth/register")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(jsonPath("$.code").value(200));
        }

        mockMvc.perform(clientPost("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1006))
                .andExpect(jsonPath("$.message").value("操作过于频繁，请稍后再试"));
    }

    @Test
    void testLoginRateLimit() throws Exception {
        UserResponse response = new UserResponse();
        response.setId(1L);
        response.setUsername("testuser");
        when(userService.login(any())).thenReturn(response);
        when(authSessionManager.login(any())).thenReturn("mocked.satoken.token");

        LoginRequest request = new LoginRequest();
        request.setUsername("testuser");
        request.setPassword("password123");
        String body = objectMapper.writeValueAsString(request);

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(clientPost("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(jsonPath("$.code").value(200));
        }

        mockMvc.perform(clientPost("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(1006))
                .andExpect(jsonPath("$.message").value("操作过于频繁，请稍后再试"));
    }

    @Test
    void testRegisterInvalidUsernameSpecialChars() throws Exception {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("bad user!");
        request.setPassword("password123");

        mockMvc.perform(clientPost("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("用户名只能包含字母、数字和下划线"));
    }

    @Test
    void testRegisterUsernameTooShort() throws Exception {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("ab");
        request.setPassword("password123");

        mockMvc.perform(clientPost("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void testLoginReturnsToken() throws Exception {
        UserResponse response = new UserResponse();
        response.setId(42L);
        response.setUsername("testuser");
        when(userService.login(any())).thenReturn(response);
        when(authSessionManager.login(42L)).thenReturn("mocked.satoken.token");

        LoginRequest request = new LoginRequest();
        request.setUsername("testuser");
        request.setPassword("password123");

        mockMvc.perform(clientPost("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").value("mocked.satoken.token"));
    }

    @Test
    void changingForwardedHeadersCannotBypassLoginLimitWithoutTrustedProxy() throws Exception {
        UserResponse response = new UserResponse();
        response.setId(1L);
        response.setUsername("testuser");
        when(userService.login(any())).thenReturn(response);

        for (int i = 1; i <= 6; i++) {
            mockMvc.perform(clientPost("/api/auth/login")
                            .header("X-Forwarded-For", "198.51.100." + i)
                            .header("X-Real-IP", "203.0.113." + i)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"username\":\"testuser\",\"password\":\"password123\"}"))
                    .andExpect(jsonPath("$.code").value(i <= 5 ? 200 : 1006));
        }
    }
}
