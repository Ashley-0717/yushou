package com.yushou.api.conversation.channel;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.entity.AppUser;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 无登录态通道（飞书等）构造 {@link UserPrincipal}：与 {@code CardActionHandler.buildPrincipal} 同口径
 * （角色/权限实时查库；deptId/sessionVersion 取 app_user），仅同租户且状态 ACTIVE 的未删除用户可用。
 */
@Component
public class UserPrincipalFactory {

    private final AppUserMapper appUserMapper;
    private final RoleMapper roleMapper;

    public UserPrincipalFactory(AppUserMapper appUserMapper, RoleMapper roleMapper) {
        this.appUserMapper = appUserMapper;
        this.roleMapper = roleMapper;
    }

    /** 查在职用户并构造主体；不存在/跨租户/非 ACTIVE 返回 empty（调用方回引导文本，不抛异常） */
    public Optional<UserPrincipal> findActive(long tenantId, long userId) {
        AppUser user = appUserMapper.selectById(userId);
        if (user == null || user.getTenantId() == null || user.getTenantId() != tenantId) {
            return Optional.empty();
        }
        if (!"ACTIVE".equals(user.getStatus())) {
            return Optional.empty();
        }
        List<String> roleCodes = roleMapper.selectRoleCodes(tenantId, userId);
        List<String> permissionCodes = roleMapper.selectPermissionCodes(tenantId, userId);
        String deptId = user.getDeptId() == null ? "" : String.valueOf(user.getDeptId());
        int sessionVersion = user.getSessionVersion() == null ? 0 : user.getSessionVersion();
        return Optional.of(new UserPrincipal(
                String.valueOf(userId),
                String.valueOf(tenantId),
                deptId,
                user.getName() == null ? "" : user.getName(),
                user.getEmail() == null ? "" : user.getEmail(),
                new LinkedHashSet<>(roleCodes == null ? List.of() : roleCodes),
                new LinkedHashSet<>(permissionCodes == null ? List.of() : permissionCodes),
                sessionVersion));
    }
}
