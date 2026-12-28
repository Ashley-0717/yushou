package com.yushou.api.auth.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.EffectiveDataScope;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.mapper.RoleMapper;
import com.yushou.model.dto.RoleDataScopeRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 统一数据范围解析：以 role.data_scope / dept_ids 为唯一口径，多角色取最宽，失败 fail-closed 为 SELF。
 */
class DataScopeServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;

    private RoleMapper roleMapper;
    private DataScopeServiceImpl service;

    @BeforeEach
    void setUp() {
        roleMapper = mock(RoleMapper.class);
        service = new DataScopeServiceImpl(roleMapper, new ObjectMapper());
    }

    private UserPrincipal user(String deptId, Set<String> roles) {
        return new UserPrincipal(String.valueOf(USER_ID), String.valueOf(TENANT_ID), deptId,
                "林晓彤", "a@example.com", roles, Set.of(), 1);
    }

    private RoleDataScopeRow row(String code, String scope, String deptIds) {
        RoleDataScopeRow r = new RoleDataScopeRow();
        r.setCode(code);
        r.setDataScope(scope);
        r.setDeptIds(deptIds);
        return r;
    }

    @Test
    void widestScopeWinsAcrossMultipleRoles() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(
                row("EMPLOYEE", "SELF", "[]"),
                row("DEPT_MANAGER", "DEPT", "[]"),
                row("EXECUTIVE", "ALL", "[]")));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("EMPLOYEE", "DEPT_MANAGER", "EXECUTIVE")));

        assertThat(scope.scope()).isEqualTo("ALL");
        assertThat(scope.isAll()).isTrue();
        assertThat(scope.hasDept()).isTrue();
        assertThat(scope.deptIds()).isEmpty();
        assertThat(service.isAllScope(user("300", Set.of("EXECUTIVE")))).isTrue();
    }

    @Test
    void deptScopeUsesPrimaryDepartment() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(
                row("EMPLOYEE", "SELF", "[]"),
                row("DEPT_MANAGER", "DEPT", "[]")));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("EMPLOYEE", "DEPT_MANAGER")));

        assertThat(scope.scope()).isEqualTo("DEPT");
        assertThat(scope.hasDept()).isTrue();
        assertThat(scope.isAll()).isFalse();
        assertThat(scope.deptIds()).containsExactly("300");
        assertThat(service.hasDeptScope(user("300", Set.of("DEPT_MANAGER")))).isTrue();
        assertThat(service.deptScopeIds(user("300", Set.of("DEPT_MANAGER")))).containsExactly("300");
    }

    @Test
    void customDeptScopeParsesDeptIdsAndMergesPrimaryDepartment() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(
                row("AUDITOR_A", "CUSTOM_DEPT", "[\"301\",\"302\"]"),
                row("AUDITOR_B", "CUSTOM_DEPT", "[\"302\",\"303\"]")));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("AUDITOR_A", "AUDITOR_B")));

        assertThat(scope.scope()).isEqualTo("CUSTOM_DEPT");
        assertThat(scope.deptIds()).containsExactlyInAnyOrder("300", "301", "302", "303");
    }

    @Test
    void customDeptScopeWiderThanDeptButNarrowerThanAll() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(
                row("DEPT_MANAGER", "DEPT", "[]"),
                row("AUDITOR_A", "CUSTOM_DEPT", "[\"301\"]")));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("DEPT_MANAGER", "AUDITOR_A")));

        assertThat(scope.scope()).isEqualTo("CUSTOM_DEPT");
        assertThat(scope.deptIds()).containsExactlyInAnyOrder("300", "301");
    }

    @Test
    void invalidDeptIdsJsonIsIgnoredAndPrimaryDepartmentKept() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(
                row("AUDITOR_A", "CUSTOM_DEPT", "not-json")));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("AUDITOR_A")));

        assertThat(scope.scope()).isEqualTo("CUSTOM_DEPT");
        assertThat(scope.deptIds()).containsExactly("300");
    }

    @Test
    void noRolesOrEmptyRowsFallsBackToSelf() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of());

        EffectiveDataScope scope = service.resolve(user("300", Set.of()));

        assertThat(scope).isEqualTo(EffectiveDataScope.self());
        assertThat(scope.hasDept()).isFalse();
        assertThat(scope.isAll()).isFalse();
    }

    @Test
    void lookupFailureFallsBackToSelfFailClosed() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenThrow(new IllegalStateException("db down"));

        EffectiveDataScope scope = service.resolve(user("300", Set.of("EXECUTIVE")));

        assertThat(scope).isEqualTo(EffectiveDataScope.self());
        assertThat(service.isAllScope(user("300", Set.of("EXECUTIVE")))).isFalse();
    }

    @Test
    void nullUserOrInvalidPrincipalFallsBackToSelf() {
        assertThat(service.resolve(null)).isEqualTo(EffectiveDataScope.self());

        UserPrincipal bad = new UserPrincipal("bad", "bad", "300", "测试", "", Set.of("EMPLOYEE"), Set.of(), 1);
        assertThat(service.resolve(bad)).isEqualTo(EffectiveDataScope.self());
    }

    @Test
    void canAccessChecksOwnerThenScope() {
        when(roleMapper.selectDataScopes(TENANT_ID, USER_ID)).thenReturn(List.of(row("DEPT_MANAGER", "DEPT", "[]")));

        UserPrincipal manager = user("300", Set.of("DEPT_MANAGER"));

        assertThat(service.canAccess(manager, USER_ID, "999")).isTrue();
        assertThat(service.canAccess(manager, 999L, "300")).isTrue();
        assertThat(service.canAccess(manager, 999L, "301")).isFalse();
        assertThat(service.canAccess(manager, 999L, "")).isFalse();
    }
}
