package com.yushou.api.admin.service;

import com.yushou.api.admin.service.impl.AdminRoleServiceImpl;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.UserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 15.3 角色目录查询权限：角色管理员或用户管理员（admin:user:read / admin:user:write）均可读取，
 * 以便管理者在本租户内分配用户角色；无相关权限仍返回 A0301。
 */
@ExtendWith(MockitoExtension.class)
class AdminRoleListPermissionTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final String TENANT = String.valueOf(TENANT_ID);

    @Mock private RoleMapper roleMapper;
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private AdminAuditRecorder audit;

    private ObjectProvider<PermissionProvider> provider;
    private AdminRoleServiceImpl service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        provider = mock(ObjectProvider.class);
        service = new AdminRoleServiceImpl(roleMapper, userRoleMapper, audit, provider);
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private void login(String role, Set<String> permissions) {
        AuthContext.set(new UserPrincipal("1938471029384761001", TENANT, "", "测试用户", "",
                Set.of(role), permissions, 1));
        doReturn((PermissionProvider) principal -> permissions).when(provider).getIfAvailable();
    }

    @Test
    void executiveWithUserReadCanListRoleCatalog() {
        login("EXECUTIVE", Set.of("admin:user:read", "admin:user:write"));
        when(roleMapper.selectList(any())).thenReturn(List.of());
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        assertThat(service.list(null)).isEmpty();
    }

    @Test
    void employeeWithoutAdminPermissionIsForbidden() {
        login("EMPLOYEE", Set.of("task:read"));

        assertThatThrownBy(() -> service.list(null))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0301");
    }
}
