package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Role;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：Role 表访问。 */
@Mapper
@Component("adminRoleMapper")
public interface RoleMapper extends BaseMapper<Role> {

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
