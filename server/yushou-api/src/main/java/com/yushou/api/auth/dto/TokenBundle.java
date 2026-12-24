package com.yushou.api.auth.dto;

/**
 * 登录/刷新返回的令牌组。
 */
public record TokenBundle(
        String accessToken,
        String refreshToken,
        long expiresIn,
        long refreshExpiresIn,
        long accessExpiresAt) {
}
