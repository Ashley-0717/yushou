package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.impl.AdminUserServiceImpl;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.OrganizationSyncJobMapper;
import com.yushou.mapper.PermissionMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.mapper.UserRoleMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.Role;
import com.yushou.model.entity.Tenant;
import com.yushou.model.entity.UserIdentity;
import com.yushou.model.entity.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 15.2 受控开通成员并绑定飞书身份（接口设计文档 V1.1）。 */
@ExtendWith(MockitoExtension.class)
class AdminUserProvisionTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final String TENANT = "1938471029384760000";
    private static final String USER = "1938471029384761001";
    private static final String OPEN_ID = "ou_6ddeb46789abcdef";
    private static final long EMPLOYEE_ROLE_ID = 1999000000000000003L;

    @Mock private DepartmentMapper departmentMapper;
    @Mock private AppUserMapper appUserMapper;
    @Mock private RoleMapper roleMapper;
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private PermissionMapper permissionMapper;
    @Mock private OrganizationSyncJobMapper syncJobMapper;
    @Mock private UserIdentityMapper identityMapper;
    @Mock private TenantMapper tenantMapper;
    @Mock private AdminAuditRecorder audit;

    @InjectMocks private AdminUserServiceImpl service;

    @BeforeEach
    void setUp() {
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "管理员", "admin@example.com",
                Set.of("PLATFORM_ADMIN"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private static AdminRequests.UserProvisionRequest request() {
        AdminRequests.UserProvisionRequest request = new AdminRequests.UserProvisionRequest();
        request.setName("李艳雪");
        request.setOpenId(OPEN_ID);
        return request;
    }

    private static Role employeeRole() {
        Role role = new Role();
        role.setId(EMPLOYEE_ROLE_ID);
        role.setTenantId(TENANT_ID);
        role.setCode("EMPLOYEE");
        return role;
    }

    private void activeTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(TENANT_ID);
        tenant.setStatus("ACTIVE");
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant);
    }

    @Test
    void provisionsUserWithDefaultEmployeeRoleAndAuditsOpenIdDigest() throws Exception {
        activeTenant();
        when(identityMapper.selectOne(any())).thenReturn(null);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));
        when(departmentMapper.selectList(any())).thenReturn(List.of());

        AdminDtos.AdminUserVO vo = service.provision(request());

        ArgumentCaptor<AppUser> userCaptor = ArgumentCaptor.forClass(AppUser.class);
        verify(appUserMapper).insert(userCaptor.capture());
        AppUser user = userCaptor.getValue();
        assertThat(user.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(user.getName()).isEqualTo("李艳雪");
        assertThat(user.getStatus()).isEqualTo("ACTIVE");
        assertThat(user.getSessionVersion()).isZero();
        assertThat(user.getDeptId()).isNull();
        assertThat(user.getEmail()).isEmpty();

        ArgumentCaptor<UserIdentity> identityCaptor = ArgumentCaptor.forClass(UserIdentity.class);
        verify(identityMapper).insert(identityCaptor.capture());
        UserIdentity identity = identityCaptor.getValue();
        assertThat(identity.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(identity.getUserId()).isEqualTo(user.getId());
        assertThat(identity.getProvider()).isEqualTo("FEISHU");
        assertThat(identity.getOpenId()).isEqualTo(OPEN_ID);
        assertThat(identity.getUnionId()).isEmpty();

        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper).insert(roleCaptor.capture());
        assertThat(roleCaptor.getValue().getUserId()).isEqualTo(user.getId());
        assertThat(roleCaptor.getValue().getRoleId()).isEqualTo(EMPLOYEE_ROLE_ID);

        assertThat(vo.getUserId()).isEqualTo(String.valueOf(user.getId()));
        assertThat(vo.getName()).isEqualTo("李艳雪");
        assertThat(vo.getRoleCodes()).containsExactly("EMPLOYEE");
        String expectedDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(OPEN_ID.getBytes(StandardCharsets.UTF_8)));
        verify(audit).record(eq("USER_PROVISION"), eq("app_user"), eq(String.valueOf(user.getId())), eq(expectedDigest));
    }

    @Test
    void rejectsAlreadyBoundOpenId() {
        activeTenant();
        when(identityMapper.selectOne(any())).thenReturn(new UserIdentity());

        assertThatThrownBy(() -> service.provision(request()))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0429");
        verify(appUserMapper, never()).insert(any(AppUser.class));
        verify(userRoleMapper, never()).insert(any(UserRole.class));
    }

    @Test
    void rejectsDepartmentFromOtherTenant() {
        activeTenant();
        when(identityMapper.selectOne(any())).thenReturn(null);
        Department dept = new Department();
        dept.setId(42L);
        dept.setTenantId(TENANT_ID + 1);
        when(departmentMapper.selectById(42L)).thenReturn(dept);
        AdminRequests.UserProvisionRequest request = request();
        request.setDeptId("42");

        assertThatThrownBy(() -> service.provision(request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0420");
        verify(appUserMapper, never()).insert(any(AppUser.class));
    }

    @Test
    void rejectsUnknownRole() {
        activeTenant();
        when(identityMapper.selectOne(any())).thenReturn(null);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));
        AdminRequests.UserProvisionRequest request = request();
        request.setRoleIds(List.of("888888"));

        assertThatThrownBy(() -> service.provision(request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0420");
        verify(appUserMapper, never()).insert(any(AppUser.class));
    }

    @Test
    void rejectsMissingOpenId() {
        AdminRequests.UserProvisionRequest request = new AdminRequests.UserProvisionRequest();
        request.setName("李艳雪");
        assertThatThrownBy(() -> service.provision(request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0401");
        verify(appUserMapper, never()).insert(any(AppUser.class));
    }
}
