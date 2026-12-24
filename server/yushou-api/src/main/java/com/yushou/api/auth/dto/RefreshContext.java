package com.yushou.api.auth.dto;

/**
 * refreshToken 对应的服务端会话记录。
 */
public record RefreshContext(
        long userId,
        long tenantId,
        String sessionId,
        int sessionVersion) {
}
