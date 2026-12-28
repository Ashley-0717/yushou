package com.yushou.api.admin.service.impl;

import com.yushou.api.admin.service.AdminRoleService;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.admin.support.AdminAuthSupport;
import com.yushou.api.admin.support.AdminCodes;
import com.yushou.api.admin.support.AdminIds;
import com.yushou.api.admin.support.AdminJson;
import com.yushou.api.admin.support.AdminTime;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Role;
import com.yushou.model.entity.UserRole;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 15.3 角色管理（4 端点）。 */
@Service
@RequiredArgsConstructor
public class AdminRoleServiceImpl implements AdminRoleService {

    private final RoleMapper roleMapper;
    private final UserRoleMapper userRoleMapper;
    private final AdminAuditRecorder audit;
    private final ObjectProvider<PermissionProvider> permissionProvider;

    /**
     * 角色目录查询：角色权限管理（admin:role:manage）或用户管理（admin:user:read / admin:user:write）均可访问。
     * 用户管理页分配角色时需要拉取角色目录，但用户管理员不应因此获得角色配置/变更权限。
     */
    @Override
    public List<AdminDtos.RoleVO> list(String keyword) {
        UserPrincipal principal = AuthContext.require();
        Set<String> perms = permissionsOf(principal);
        if (!perms.contains(AdminCodes.ROLE_MANAGE)
                && !perms.contains(AdminCodes.USER_READ)
                && !perms.contains(AdminCodes.USER_WRITE)) {
            throw BizException.of(ErrorCode.FORBIDDEN, "missing permission: " + AdminCodes.ROLE_MANAGE);
        }
        long tenantId = AdminAuthSupport.tenantId();
        List<Role> rows = roleMapper.selectList(new LambdaQueryWrapper<Role>()
                .eq(Role::getTenantId, tenantId)
                .like(keyword != null && !keyword.isBlank(), Role::getName, keyword)
                .orderByAsc(Role::getCode));
        Map<Long, Integer> counts = userCounts(tenantId);
        return rows.stream().map(r -> toVO(r, counts.getOrDefault(r.getId(), 0))).toList();
    }

    @Override
    public AdminDtos.RoleVO create(AdminRequests.RoleUpsertRequest request) {
        requireCreate(request);
        long tenantId = AdminAuthSupport.tenantId();
        Long duplicate = roleMapper.selectCount(new LambdaQueryWrapper<Role>()
                .eq(Role::getTenantId, tenantId).eq(Role::getCode, request.getCode()));
        if (duplicate != null && duplicate > 0) {
            throw BizException.of(ErrorCode.IDEMPOTENCY_CONFLICT, "role code already exists: " + request.getCode());
        }
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Role role = new Role();
        role.setId(IdWorker.getId());
        role.setTenantId(tenantId);
        role.setCode(request.getCode());
        role.setName(request.getName().trim());
        role.setDescription(request.getDescription() == null ? "" : request.getDescription());
        role.setSystemFlag(false);
        role.setPermissionCodes(AdminJson.stringify(request.getPermissionCodes()));
        role.setDataScope(validateDataScope(request.getDataScope()));
        role.setDeptIds(AdminJson.stringify(request.getDeptIds()));
        role.setVersion(0);
        role.setCreatedAt(now);
        role.setUpdatedAt(now);
        roleMapper.insert(role);
        audit.record("ROLE_CREATE", "role", String.valueOf(role.getId()));
        return toVO(role, 0);
    }

    @Override
    public AdminDtos.RoleVO update(String roleId, AdminRequests.RoleUpsertRequest request) {
        if (request == null || request.getVersion() == null) {
            throw BizException.paramMissing("version is required");
        }
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(roleId, "roleId");
        Role role = requireRole(id, tenantId);
        if (!Objects.equals(request.getVersion(), role.getVersion())) {
            throw BizException.of(ErrorCode.STATE_CONFLICT, "role version mismatch");
        }
        boolean system = Boolean.TRUE.equals(role.getSystemFlag());
        // 内置角色仅允许改 name/description/dataScope
        if (request.getName() != null && !request.getName().isBlank()) {
            role.setName(request.getName().trim());
        }
        if (request.getDescription() != null) {
            role.setDescription(request.getDescription());
        }
        if (request.getDataScope() != null && !request.getDataScope().isBlank()) {
            role.setDataScope(validateDataScope(request.getDataScope()));
        }
        if (!system) {
            if (request.getPermissionCodes() != null) {
                role.setPermissionCodes(AdminJson.stringify(request.getPermissionCodes()));
            }
            if (request.getDeptIds() != null) {
                role.setDeptIds(AdminJson.stringify(request.getDeptIds()));
            }
        }
        role.setVersion(role.getVersion() == null ? 1 : role.getVersion() + 1);
        role.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        roleMapper.updateById(role);
        audit.record("ROLE_UPDATE", "role", roleId);
        return toVO(role, countUsers(tenantId, id));
    }

    /** 仅允许删除非内置且 userCount=0 的角色，否则 A0430。 */
    @Override
    public void delete(String roleId) {
        long tenantId = AdminAuthSupport.tenantId();
        long id = AdminIds.require(roleId, "roleId");
        Role role = requireRole(id, tenantId);
        if (Boolean.TRUE.equals(role.getSystemFlag()) || countUsers(tenantId, id) > 0) {
            throw BizException.of(ErrorCode.STATE_CONFLICT,
                    "system role or role still assigned cannot be deleted: " + roleId);
        }
        roleMapper.deleteById(id);
        audit.record("ROLE_DELETE", "role", roleId);
    }

    private void requireCreate(AdminRequests.RoleUpsertRequest request) {
        if (request == null || request.getName() == null || request.getName().isBlank()) {
            throw BizException.paramMissing("name is required");
        }
        if (!AdminCodes.isValidRoleCode(request.getCode())) {
            throw BizException.paramInvalid("role code must match ^[A-Z][A-Z0-9_]{1,31}$");
        }
        if (request.getPermissionCodes() == null) {
            throw BizException.paramMissing("permissionCodes is required");
        }
        if (request.getDataScope() == null || request.getDataScope().isBlank()) {
            throw BizException.paramMissing("dataScope is required");
        }
        validateDataScope(request.getDataScope());
    }

    private String validateDataScope(String value) {
        if (value == null || !AdminCodes.DATA_SCOPES.contains(value)) {
            throw BizException.paramInvalid("invalid dataScope: " + value);
        }
        return value;
    }

    private Set<String> permissionsOf(UserPrincipal principal) {
        PermissionProvider provider = permissionProvider.getIfAvailable();
        if (provider != null) {
            Set<String> resolved = provider.permissionsOf(principal);
            if (resolved != null) {
                return resolved;
            }
        }
        return principal.permissions() == null ? Set.of() : principal.permissions();
    }

    private Role requireRole(long id, long tenantId) {
        Role role = roleMapper.selectById(id);
        if (role == null || !Objects.equals(role.getTenantId(), tenantId)) {
            throw BizException.notFound("role not found: " + id);
        }
        return role;
    }

    private int countUsers(long tenantId, long roleId) {
        Long count = userRoleMapper.selectCount(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId).eq(UserRole::getRoleId, roleId));
        return count == null ? 0 : count.intValue();
    }

    private Map<Long, Integer> userCounts(long tenantId) {
        Map<Long, Integer> counts = new HashMap<>();
        for (UserRole ur : userRoleMapper.selectList(new LambdaQueryWrapper<UserRole>()
                .eq(UserRole::getTenantId, tenantId))) {
            if (ur.getRoleId() != null) {
                counts.merge(ur.getRoleId(), 1, Integer::sum);
            }
        }
        return counts;
    }

    private AdminDtos.RoleVO toVO(Role r, int userCount) {
        AdminDtos.RoleVO vo = new AdminDtos.RoleVO();
        vo.setRoleId(String.valueOf(r.getId()));
        vo.setCode(r.getCode());
        vo.setName(r.getName());
        vo.setDescription(r.getDescription());
        vo.setSystemFlag(r.getSystemFlag());
        vo.setPermissionCodes(AdminJson.stringList(r.getPermissionCodes()));
        vo.setDataScope(r.getDataScope());
        vo.setDeptIds(AdminJson.stringList(r.getDeptIds()));
        vo.setUserCount(userCount);
        vo.setVersion(r.getVersion());
        vo.setCreatedAt(AdminTime.format(r.getCreatedAt()));
        vo.setUpdatedAt(AdminTime.format(r.getUpdatedAt()));
        return vo;
    }
}
