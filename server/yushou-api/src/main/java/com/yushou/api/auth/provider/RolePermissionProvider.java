package com.yushou.api.auth.provider;

import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.RoleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 功能权限实时解析（框架 {@link PermissionProvider} 的数据库实现）。
 *
 * <p>接口文档 2.8 明确 JWT 中不存权限明细，服务端每次请求校验。框架在 {@code AuthInterceptor}
 * 中通过 {@code ObjectProvider<PermissionProvider>} 自动发现本实现；未提供实现时会退回
 * JWT claims 的 permissions（恒为空集），导致所有 {@code @RequirePermissions} 端点一律 403。</p>
 *
 * <p>权限来源与 {@code AuthService.login} 一致：{@code role.permission_codes} JSONB 经
 * {@code RoleMapper.selectPermissionCodes} 按数值型 tenantId/userId 展开。这里不读 JWT
 * 的 roles 声明，避免角色变更后仍按旧令牌放行；后续可在本层加 Redis 缓存（注意与
 * sessionVersion / 权限回收 ≤15 分钟生效的约定对齐）。</p>
 *
 * <p>fail-closed：主体为空、claim 非数值（旧版 JWT）、查询异常时一律返回空权限集，
 * 由拦截器输出 A0301，而不是 500 或越权放行。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RolePermissionProvider implements PermissionProvider {

    private final RoleMapper roleMapper;

    @Override
    public Set<String> permissionsOf(UserPrincipal principal) {
        if (principal == null) {
            return Set.of();
        }
        long tenantId;
        long userId;
        try {
            tenantId = Long.parseLong(principal.tenantId());
            userId = Long.parseLong(principal.userId());
        } catch (NumberFormatException e) {
            // 旧版 JWT 的 "default" 租户 / 字符串型 sub 在 JwtAuthFilter 门禁已被拒绝（A0202）
            return Set.of();
        }
        if (tenantId <= 0 || userId <= 0) {
            return Set.of();
        }
        try {
            List<String> codes = roleMapper.selectPermissionCodes(tenantId, userId);
            if (codes == null || codes.isEmpty()) {
                return Set.of();
            }
            Set<String> distinct = new LinkedHashSet<>();
            for (String code : codes) {
                if (Objects.nonNull(code)) {
                    distinct.add(code);
                }
            }
            return Set.copyOf(distinct);
        } catch (RuntimeException e) {
            log.warn("permission lookup failed: tenantId={}, userId={}, detail={}", tenantId, userId, e.toString());
            return Set.of();
        }
    }
}
