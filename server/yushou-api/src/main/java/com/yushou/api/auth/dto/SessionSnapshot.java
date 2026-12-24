package com.yushou.api.auth.dto;

/**
 * 当前会话信息（GET /api/auth/me 的 session 字段）。
 */
public record SessionSnapshot(
        long loginAtMillis,
        long expiresAtEpochSecond,
        int sessionVersion) {
}
