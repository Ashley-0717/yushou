package com.yushou.api.auth.dto;

/**
 * 5.5 二次验证授权入口响应 data。
 *
 * <p>真实飞书模式（{@code AUTH_MOCK_ENABLED=false}）：{@code authorizeUrl} 指向飞书授权页，
 * 前端在弹窗中打开；授权完成后飞书回调本服务，最终 302 到
 * {@code /reauth/callback#reauth_token=...&expires_in=...}。</p>
 *
 * <p>mock 模式：直接签发一次性令牌（{@code reauthToken} 非空），无需打开授权页。</p>
 */
public record ReauthAuthorizeResponse(String authorizeUrl, String reauthToken, int expiresIn) {
}
