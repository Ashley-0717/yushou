package com.yushou.api.knowledge;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.dto.AclOptionsResponse;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.impl.KnowledgeBaseAclOptionServiceImpl;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.Role;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeBaseAclOptionServiceTest {

    private static final long TENANT_ID = 100L;

    private KbAccessService access;
    private DepartmentMapper departmentMapper;
    private RoleMapper roleMapper;
    private AppUserMapper appUserMapper;
    private KnowledgeBaseAclOptionServiceImpl service;

    @BeforeEach
    void setUp() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Department.class);
        TableInfoHelper.initTableInfo(assistant, Role.class);
        TableInfoHelper.initTableInfo(assistant, AppUser.class);
        access = mock(KbAccessService.class);
        departmentMapper = mock(DepartmentMapper.class);
        roleMapper = mock(RoleMapper.class);
        appUserMapper = mock(AppUserMapper.class);
        service = new KnowledgeBaseAclOptionServiceImpl(access, departmentMapper, roleMapper, appUserMapper);
    }

    private UserPrincipal user() {
        return new UserPrincipal("3001", String.valueOf(TENANT_ID), "1001", "测试用户", "",
                Set.of("EMPLOYEE"), Set.of("kb:read"), 1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsDepartmentsRolesAndMembersWithMinimalFields() {
        when(access.requireUser()).thenReturn(user());
        Department dept = new Department();
        dept.setId(1001L);
        dept.setName("研发部");
        Department blank = new Department();
        blank.setId(1002L);
        blank.setName(null);
        when(departmentMapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(dept, blank));

        Role role = new Role();
        role.setCode("EMPLOYEE");
        role.setName("员工");
        Role invalid = new Role();
        invalid.setCode(" ");
        invalid.setName("无效");
        when(roleMapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(role, invalid));

        AppUser member = new AppUser();
        member.setId(3001L);
        member.setName("张三");
        when(appUserMapper.selectList(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(member));

        AclOptionsResponse res = service.aclOptions();

        verify(access).requirePermission(user(), KbAccessService.PERM_READ);
        assertThat(res.departments()).containsExactly(
                new AclOptionsResponse.DepartmentOption("1001", "研发部"),
                new AclOptionsResponse.DepartmentOption("1002", ""));
        assertThat(res.roles()).containsExactly(
                new AclOptionsResponse.RoleOption("EMPLOYEE", "员工"));
        assertThat(res.members()).containsExactly(
                new AclOptionsResponse.MemberOption("3001", "张三"));
    }

    @Test
    void missingKbReadPermissionIsRejected() {
        UserPrincipal noPerm = new UserPrincipal("3002", String.valueOf(TENANT_ID), "", "无权限", "",
                Set.of("EMPLOYEE"), Set.of(), 1);
        when(access.requireUser()).thenReturn(noPerm);
        doThrow(new BizException(ErrorCode.FORBIDDEN, "missing permission: kb:read"))
                .when(access).requirePermission(any(), anyString());

        assertThatThrownBy(() -> service.aclOptions())
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
    }
}
