package com.yushou.api.auth.dto;

/**
 * 5.4 GET /api/auth/me 响应 data。
 */
public record MeResponse(UserProfile user, TenantInfo tenant, SessionInfo session) {

    public record TenantInfo(String tenantId, String name, String status) {
    }

    public record SessionInfo(String loginAt, String expiresAt, int sessionVersion) {
    }
}
