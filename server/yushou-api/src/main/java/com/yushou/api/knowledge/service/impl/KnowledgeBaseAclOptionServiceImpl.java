package com.yushou.api.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.dto.AclOptionsResponse;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.KnowledgeBaseAclOptionService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.Role;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 7.11 知识库可见范围选择器：返回当前租户的部门、角色与在职成员（最小字段：ID + 名称），
 * 供持有 kb:read 的用户在「指定部门 / 指定角色 / 指定成员」下拉列表中选择；严格按 tenantId 隔离。
 * 成员列表最多返回 {@value #MAX_MEMBERS} 条在职成员（按姓名排序），超出时前端可按关键字筛选。
 */
@Service
public class KnowledgeBaseAclOptionServiceImpl implements KnowledgeBaseAclOptionService {

    static final int MAX_MEMBERS = 2000;

    private final KbAccessService access;
    private final DepartmentMapper departmentMapper;
    private final RoleMapper roleMapper;
    private final AppUserMapper appUserMapper;

    public KnowledgeBaseAclOptionServiceImpl(KbAccessService access,
                                             DepartmentMapper departmentMapper,
                                             RoleMapper roleMapper,
                                             AppUserMapper appUserMapper) {
        this.access = access;
        this.departmentMapper = departmentMapper;
        this.roleMapper = roleMapper;
        this.appUserMapper = appUserMapper;
    }

    @Override
    public AclOptionsResponse aclOptions() {
        UserPrincipal user = access.requireUser();
        access.requirePermission(user, KbAccessService.PERM_READ);
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");

        List<AclOptionsResponse.DepartmentOption> departments = new ArrayList<>();
        List<Department> deptRows = departmentMapper.selectList(new LambdaQueryWrapper<Department>()
                .eq(Department::getTenantId, tenantId)
                .orderByAsc(Department::getSortNo)
                .orderByAsc(Department::getId));
        if (deptRows != null) {
            for (Department d : deptRows) {
                if (d == null || d.getId() == null) {
                    continue;
                }
                departments.add(new AclOptionsResponse.DepartmentOption(
                        String.valueOf(d.getId()), d.getName() == null ? "" : d.getName()));
            }
        }

        List<AclOptionsResponse.RoleOption> roles = new ArrayList<>();
        List<Role> roleRows = roleMapper.selectList(new LambdaQueryWrapper<Role>()
                .eq(Role::getTenantId, tenantId)
                .orderByAsc(Role::getCode));
        if (roleRows != null) {
            for (Role r : roleRows) {
                if (r == null || r.getCode() == null || r.getCode().isBlank()) {
                    continue;
                }
                roles.add(new AclOptionsResponse.RoleOption(
                        r.getCode(), r.getName() == null ? "" : r.getName()));
            }
        }

        List<AclOptionsResponse.MemberOption> members = new ArrayList<>();
        List<AppUser> memberRows = appUserMapper.selectList(new LambdaQueryWrapper<AppUser>()
                .select(AppUser::getId, AppUser::getName)
                .eq(AppUser::getTenantId, tenantId)
                .eq(AppUser::getStatus, "ACTIVE")
                .orderByAsc(AppUser::getName)
                .orderByAsc(AppUser::getId)
                .last("LIMIT " + MAX_MEMBERS));
        if (memberRows != null) {
            for (AppUser u : memberRows) {
                if (u == null || u.getId() == null) {
                    continue;
                }
                members.add(new AclOptionsResponse.MemberOption(
                        String.valueOf(u.getId()), u.getName() == null ? "" : u.getName()));
            }
        }

        return new AclOptionsResponse(departments, roles, members);
    }
}
