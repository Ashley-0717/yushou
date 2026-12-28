package com.yushou.api.support;

import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.auth.service.EffectiveDataScope;
import com.yushou.api.framework.auth.UserPrincipal;

import java.util.Set;

/**
 * 测试用统一数据范围解析：按 {@link UserPrincipal#roles()} 推导，口径与内置角色数据范围种子一致：
 * <ul>
 *   <li>EXECUTIVE / PLATFORM_ADMIN / KB_ADMIN / SECURITY_AUDITOR：ALL（租户全量）</li>
 *   <li>DEPT_MANAGER：DEPT（主部门）</li>
 *   <li>其余：SELF</li>
 * </ul>
 */
public class RoleBasedDataScope implements DataScopeService {

    @Override
    public EffectiveDataScope resolve(UserPrincipal user) {
        if (user == null) {
            return EffectiveDataScope.self();
        }
        Set<String> roles = user.roles() == null ? Set.of() : user.roles();
        if (roles.contains("EXECUTIVE") || roles.contains("PLATFORM_ADMIN")
                || roles.contains("KB_ADMIN") || roles.contains("SECURITY_AUDITOR")) {
            return new EffectiveDataScope("ALL", Set.of());
        }
        if (roles.contains("DEPT_MANAGER")) {
            String deptId = user.deptId();
            if (deptId == null || deptId.isBlank()) {
                return new EffectiveDataScope("DEPT", Set.of());
            }
            return new EffectiveDataScope("DEPT", Set.of(deptId.trim()));
        }
        return EffectiveDataScope.self();
    }

    @Override
    public boolean isAllScope(UserPrincipal user) {
        return resolve(user).isAll();
    }

    @Override
    public boolean hasDeptScope(UserPrincipal user) {
        return resolve(user).hasDept();
    }

    @Override
    public Set<String> deptScopeIds(UserPrincipal user) {
        return resolve(user).deptIds();
    }

    @Override
    public boolean canAccess(UserPrincipal user, Long ownerUserId, String ownerDeptId) {
        if (user == null) {
            return false;
        }
        long currentUserId;
        try {
            currentUserId = Long.parseLong(user.userId());
        } catch (RuntimeException e) {
            return false;
        }
        return resolve(user).covers(currentUserId, ownerUserId, ownerDeptId);
    }
}
