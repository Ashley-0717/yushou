package com.yushou.api.auth.service;

import com.yushou.api.framework.auth.UserPrincipal;

import java.util.Set;

/**
 * 统一数据范围解析：以 role.data_scope 与 role.dept_ids 为唯一口径，取代各模块按角色编码硬编码。
 *
 * <p>多角色叠加取最宽范围：ALL > CUSTOM_DEPT/DEPT > SELF；部门范围下 DEPT 取用户主部门，
 * CUSTOM_DEPT 取角色配置的授权部门（多个角色取并集）。解析失败/无角色一律按 SELF 兜底（fail-closed）。</p>
 */
public interface DataScopeService {

    /** 解析当前用户有效数据范围；无角色或解析失败返回 SELF */
    EffectiveDataScope resolve(UserPrincipal user);

    /** 是否租户级全部数据范围 */
    boolean isAllScope(UserPrincipal user);

    /** 是否具备部门及以上范围（可查看部门视图） */
    boolean hasDeptScope(UserPrincipal user);

    /** 部门范围下可访问的部门 ID 集合（ALL 范围返回空集合，调用方应先判断 isAllScope） */
    Set<String> deptScopeIds(UserPrincipal user);

    /**
     * 数据归属是否在当前用户数据范围内：本人始终可见；ALL 可见租户内全部；
     * 部门范围按归属人部门是否在授权部门内判断；SELF 仅本人。
     */
    boolean canAccess(UserPrincipal user, Long ownerUserId, String ownerDeptId);
}
