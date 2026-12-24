package com.yushou.api.framework.auth;

import java.util.Set;

/**
 * 当前请求的登录主体（由 JWT 解析而来，禁止放入手机号/邮箱之外的敏感信息）。
 *
 * @param userId         平台用户 ID（JWT sub）
 * @param tenantId       租户 ID；旧版 JWT 未携带时回落为 "default"
 * @param deptId         主部门 ID，可为空串
 * @param name           用户姓名
 * @param email          邮箱
 * @param roles          角色编码集合，如 EMPLOYEE / DEPT_MANAGER
 * @param permissions    功能权限码集合（JWT 可选的兜底；服务端仍应通过 PermissionProvider 实时校验）
 * @param sessionVersion 会话版本号（登出/权限回收时递增，由 B1 校验）
 * @param jti            accessToken 唯一标识（用于登出黑名单）
 * @param tokenExpiresAt accessToken 过期时间（Unix 秒，用于 /api/auth/me 的 session.expiresAt）
 */
public record UserPrincipal(
        String userId,
        String tenantId,
        String deptId,
        String name,
        String email,
        Set<String> roles,
        Set<String> permissions,
        int sessionVersion,
        String jti,
        long tokenExpiresAt) {

    public UserPrincipal {
        userId = userId == null ? "" : userId;
        tenantId = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        deptId = deptId == null ? "" : deptId;
        name = name == null ? "" : name;
        email = email == null ? "" : email;
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
        jti = jti == null ? "" : jti;
    }

    /** 兼容旧构造（未携带 jti / exp 的场景，如单测）。 */
    public UserPrincipal(String userId, String tenantId, String deptId, String name, String email,
                         Set<String> roles, Set<String> permissions, int sessionVersion) {
        this(userId, tenantId, deptId, name, email, roles, permissions, sessionVersion, "", 0L);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }
}
