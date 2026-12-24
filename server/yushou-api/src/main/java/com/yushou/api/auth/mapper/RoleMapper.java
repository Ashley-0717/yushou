package com.yushou.api.auth.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 角色与权限查询：按用户取角色编码与权限码并集（role.permission_codes 为 JSONB 数组）。
 */
public interface RoleMapper {

    @Select("""
            SELECT r.code
            FROM role r
            JOIN user_role ur ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND ur.user_id = #{userId}
              AND r.deleted_at IS NULL
            ORDER BY r.code
            """)
    List<String> selectRoleCodes(@Param("tenantId") long tenantId, @Param("userId") long userId);

    @Select("""
            SELECT DISTINCT jsonb_array_elements_text(r.permission_codes) AS permission_code
            FROM role r
            JOIN user_role ur ON ur.role_id = r.id AND ur.tenant_id = r.tenant_id
            WHERE ur.tenant_id = #{tenantId}
              AND ur.user_id = #{userId}
              AND r.deleted_at IS NULL
            ORDER BY permission_code
            """)
    List<String> selectPermissionCodes(@Param("tenantId") long tenantId, @Param("userId") long userId);
}
