package com.yushou.api.auth.service;

import java.util.Set;

/**
 * 有效数据范围（多角色取最宽）：ALL > CUSTOM_DEPT/DEPT > SELF。
 *
 * @param scope   最宽范围取值，恒为 SELF / DEPT / CUSTOM_DEPT / ALL 之一
 * @param deptIds 部门范围下可访问的部门 ID 集合（DEPT 为主部门，CUSTOM_DEPT 为角色配置的授权部门并集）
 */
public record EffectiveDataScope(String scope, Set<String> deptIds) {

    public static EffectiveDataScope self() {
        return new EffectiveDataScope("SELF", Set.of());
    }

    public boolean isAll() {
        return "ALL".equals(scope);
    }

    /** 是否具备部门及以上范围（DEPT / CUSTOM_DEPT / ALL） */
    public boolean hasDept() {
        return isAll() || "DEPT".equals(scope) || "CUSTOM_DEPT".equals(scope);
    }

    /** 数据归属是否在范围内：本人恒可访问；ALL 全部；DEPT/CUSTOM_DEPT 按部门集合匹配；SELF 仅本人 */
    public boolean covers(long currentUserId, Long ownerUserId, String ownerDeptId) {
        if (ownerUserId != null && ownerUserId == currentUserId) {
            return true;
        }
        if (isAll()) {
            return true;
        }
        if (!hasDept() || ownerDeptId == null || ownerDeptId.isBlank()) {
            return false;
        }
        return deptIds.contains(ownerDeptId.trim());
    }
}
