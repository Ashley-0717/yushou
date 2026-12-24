package com.yushou.api.auth.dto;

/**
 * 5.1 / 5.2 返回的令牌响应；refresh 时 user 省略（@JsonInclude 由调用方控制）。
 */
public record LoginResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        long refreshExpiresIn,
        UserProfile user) {
}
