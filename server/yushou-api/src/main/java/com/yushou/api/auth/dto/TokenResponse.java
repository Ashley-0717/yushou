package com.yushou.api.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 5.2 刷新令牌返回（user 省略，前端保留原用户信息）。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TokenResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        long refreshExpiresIn,
        UserProfile user) {
}
