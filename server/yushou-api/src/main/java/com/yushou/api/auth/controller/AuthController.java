package com.yushou.api.auth.controller;

import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.LogoutRequest;
import com.yushou.api.auth.dto.MeResponse;
import com.yushou.api.auth.dto.ReauthAuthorizeResponse;
import com.yushou.api.auth.dto.ReauthRequest;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.dto.RefreshRequest;
import com.yushou.api.auth.dto.TokenResponse;
import com.yushou.api.auth.service.AuthService;
import com.yushou.common.api.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 第五章 认证与用户会话：5.1 ~ 5.5。
 * 登录、刷新、登出、二次验证不要求 Idempotency-Key（按框架约定不加 @Idempotent）。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** 5.1 飞书登录 */
    @PostMapping("/feishu_login")
    public ApiResponse<LoginResponse> feishuLogin(@Valid @RequestBody FeishuLoginRequest request) {
        return ApiResponse.ok(authService.login(request));
    }

    /** 5.2 刷新令牌（refreshToken 一次性轮换） */
    @PostMapping("/refresh")
    public ApiResponse<TokenResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        return ApiResponse.ok(authService.refresh(request));
    }

    /** 5.3 退出登录（重复调用返回成功） */
    @PostMapping("/logout")
    public ApiResponse<Map<String, Object>> logout(@RequestBody(required = false) LogoutRequest request) {
        return ApiResponse.ok(authService.logout(request == null ? null : request.refreshToken()));
    }

    /** 5.4 当前用户 */
    @GetMapping("/me")
    public ApiResponse<MeResponse> me() {
        return ApiResponse.ok(authService.me());
    }

    /** 5.5 高危操作二次验证 */
    @PostMapping("/reauths")
    public ApiResponse<ReauthResponse> reauth(@Valid @RequestBody ReauthRequest request) {
        return ApiResponse.ok(authService.reauth(request));
    }

    /**
     * 5.5 二次验证授权入口（不要求 Idempotency-Key）：需已登录；
     * 真实模式返回飞书授权地址供前端弹窗打开，mock 模式直接返回一次性令牌。
     */
    @PostMapping("/reauths/authorize")
    public ApiResponse<ReauthAuthorizeResponse> authorizeReauth() {
        return ApiResponse.ok(authService.authorizeReauth());
    }
}
