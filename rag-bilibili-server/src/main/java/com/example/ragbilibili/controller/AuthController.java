package com.example.ragbilibili.controller;

import com.example.ragbilibili.auth.AuthSessionManager;
import com.example.ragbilibili.common.Result;
import com.example.ragbilibili.dto.request.LoginRequest;
import com.example.ragbilibili.dto.request.RegisterRequest;
import com.example.ragbilibili.dto.response.UserResponse;
import com.example.ragbilibili.exception.BusinessException;
import com.example.ragbilibili.exception.ErrorCode;
import com.example.ragbilibili.service.UserService;
import com.example.ragbilibili.util.ClientIpResolver;
import com.example.ragbilibili.util.RateLimiter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

/**
 * 认证控制器
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    @Autowired
    private UserService userService;

    @Autowired
    private AuthSessionManager authSessionManager;

    @Value("${register.enabled:true}")
    private boolean registerEnabled;

    private ClientIpResolver clientIpResolver = new ClientIpResolver("");

    @Value("${auth.trusted-proxies:}")
    void configureTrustedProxies(String trustedProxies) {
        clientIpResolver = new ClientIpResolver(trustedProxies);
    }

    @PostMapping("/register")
    public Result<UserResponse> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest) {
        if (!registerEnabled) {
            throw new BusinessException(ErrorCode.REGISTER_DISABLED);
        }
        String ip = clientIpResolver.resolve(httpRequest);
        if (!RateLimiter.allowRegister(ip)) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED);
        }
        return Result.success(userService.register(request));
    }

    @PostMapping("/login")
    public Result<UserResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {
        String ip = clientIpResolver.resolve(httpRequest);
        if (!RateLimiter.allowLogin(ip)) {
            throw new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED);
        }
        UserResponse response = userService.login(request);
        String token = authSessionManager.login(response.getId());
        response.setToken(token);
        return Result.success(response);
    }

    @PostMapping("/logout")
    public Result<Void> logout() {
        authSessionManager.logout();
        return Result.success();
    }

    @GetMapping("/current")
    public Result<UserResponse> current() {
        Long userId = authSessionManager.currentUserId();
        return Result.success(userService.getCurrentUser(userId));
    }

}
