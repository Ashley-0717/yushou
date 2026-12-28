package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.impl.AdminUserServiceImpl;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.auth.support.ProvisionRequestStore;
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
import static org.mockito.ArgumentMatchers.anyString;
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
    @Mock private ProvisionRequestStore store;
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

    @Test
    void listsProvisionRequestsWithMaskedOpenId() {
        activeTenant();
        long now = System.currentTimeMillis();
        ProvisionRequestStore.ProvisionRequest claimed = new ProvisionRequestStore.ProvisionRequest(
                TENANT_ID, "199a29a06fd61bb3", OPEN_ID, "", "李艳雪", "li@example.com", now, 2);
        when(store.list(TENANT_ID)).thenReturn(List.of(claimed));

        List<AdminDtos.ProvisionRequestVO> list = service.provisionRequests();

        assertThat(list).hasSize(1);
        AdminDtos.ProvisionRequestVO vo = list.get(0);
        assertThat(vo.getRequestId()).isEqualTo(ProvisionRequestStore.requestIdOf(OPEN_ID));
        assertThat(vo.getName()).isEqualTo("李艳雪");
        assertThat(vo.getOpenIdMasked()).isEqualTo("ou_6dd****cdef");
        assertThat(vo.getEmailMasked()).isEqualTo("l***@example.com");
        assertThat(vo.getRequestCount()).isEqualTo(2);
        assertThat(vo.getOpenIdMasked()).doesNotContain(OPEN_ID);
    }

    @Test
    void approvesClaimedRequestReusingProvisionAndRemovesClaim() {
        activeTenant();
        long now = System.currentTimeMillis();
        ProvisionRequestStore.ProvisionRequest claimed = new ProvisionRequestStore.ProvisionRequest(
                TENANT_ID, "199a29a06fd61bb3", OPEN_ID, "on_abc", "李艳雪", "li@example.com", now, 1);
        String requestId = ProvisionRequestStore.requestIdOf(OPEN_ID);
        when(store.find(TENANT_ID, requestId)).thenReturn(java.util.Optional.of(claimed));
        when(identityMapper.selectOne(any())).thenReturn(null);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));
        when(departmentMapper.selectList(any())).thenReturn(List.of());

        AdminDtos.AdminUserVO vo = service.approveProvisionRequest(requestId, new AdminRequests.ApproveProvisionRequest());

        assertThat(vo.getName()).isEqualTo("李艳雪");
        assertThat(vo.getRoleCodes()).containsExactly("EMPLOYEE");
        ArgumentCaptor<UserIdentity> captor = ArgumentCaptor.forClass(UserIdentity.class);
        verify(identityMapper).insert(captor.capture());
        assertThat(captor.getValue().getOpenId()).isEqualTo(OPEN_ID);
        assertThat(captor.getValue().getUnionId()).isEqualTo("on_abc");
        verify(store).remove(TENANT_ID, OPEN_ID);
        verify(audit).record(eq("USER_PROVISION"), eq("app_user"), eq(vo.getUserId()), anyString());
    }

    @Test
    void rejectsExpiredOrUnknownClaimedRequest() {
        activeTenant();
        String requestId = ProvisionRequestStore.requestIdOf(OPEN_ID);
        when(store.find(TENANT_ID, requestId)).thenReturn(java.util.Optional.empty());

        assertThatThrownBy(() -> service.approveProvisionRequest(requestId, null))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0420");
        verify(appUserMapper, never()).insert(any(AppUser.class));
    }

    /** 回归：部门成员计数在部分列查询遇到无部门用户（映射为 null 元素）时不得 NPE 500。 */
    @Test
    void departmentsTolerateNullRowFromPartialSelectWhenUserHasNoDept() {
        long deptId = 1938471029384760100L;
        Department dept = new Department();
        dept.setId(deptId);
        dept.setTenantId(TENANT_ID);
        dept.setName("默认部门");
        dept.setSortNo(10);
        when(departmentMapper.selectList(any())).thenReturn(List.of(dept));

        AppUser withDept = new AppUser();
        withDept.setDeptId(deptId);
        AppUser noDept = new AppUser();
        noDept.setDeptId(null);
        when(appUserMapper.selectList(any())).thenReturn(java.util.Arrays.asList(noDept, null, withDept));

        List<AdminDtos.DepartmentVO> list = service.departments(null, null);

        assertThat(list).hasSize(1);
        assertThat(list.get(0).getDeptId()).isEqualTo(String.valueOf(deptId));
        assertThat(list.get(0).getMemberCount()).isEqualTo(1);
    }

    /**
     * 回归：调整角色需持久化角色并递增会话版本。
     * 线上曾因 AppUser 的 quiet_hours / default_template_ids 缺少 JSONB TypeHandler，
     * updateById 以 varchar 写 jsonb 报 500，角色已写入但 sessionVersion 未递增。
     */
    @Test
    void updateRolesReplacesRolesAndBumpsSessionVersion() {
        long userId = 2136433688833871873L;
        long kbAdminRoleId = 1938471029384762005L;
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setName("seren");
        user.setSessionVersion(0);
        user.setQuietHours("{\"enabled\":false,\"start\":\"22:00\",\"end\":\"08:00\"}");
        when(appUserMapper.selectById(userId)).thenReturn(user);

        Role employee = employeeRole();
        Role kbAdmin = new Role();
        kbAdmin.setId(kbAdminRoleId);
        kbAdmin.setTenantId(TENANT_ID);
        kbAdmin.setCode("KB_ADMIN");
        when(roleMapper.selectList(any())).thenReturn(List.of(employee, kbAdmin));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID), String.valueOf(kbAdminRoleId)));
        request.setVersion(0);

        AdminDtos.UserRoleResult result = service.updateRoles(String.valueOf(userId), request);

        verify(userRoleMapper).delete(any());
        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper, org.mockito.Mockito.times(2)).insert(roleCaptor.capture());
        assertThat(roleCaptor.getAllValues()).extracting(UserRole::getRoleId)
                .containsExactly(EMPLOYEE_ROLE_ID, kbAdminRoleId);

        ArgumentCaptor<AppUser> userCaptor = ArgumentCaptor.forClass(AppUser.class);
        verify(appUserMapper).updateById(userCaptor.capture());
        assertThat(userCaptor.getValue().getSessionVersion()).isEqualTo(1);
        assertThat(userCaptor.getValue().getQuietHours()).isNotBlank();

        assertThat(result.getSessionVersion()).isEqualTo(1);
        assertThat(result.getRoleCodes()).containsExactly("EMPLOYEE", "KB_ADMIN");
        verify(audit).record("USER_ROLE_UPDATE", "app_user", String.valueOf(userId));
    }

    private static Role role(long id, String code) {
        Role role = new Role();
        role.setId(id);
        role.setTenantId(TENANT_ID);
        role.setCode(code);
        return role;
    }

    private void loginAsExecutive() {
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "管理者", "boss@example.com",
                Set.of("EXECUTIVE"), Set.of("admin:user:read", "admin:user:write"), 0));
    }

    @Test
    void executiveWithUserWriteCannotGrantPlatformAdminRole() {
        long userId = 2136433688833871874L;
        long platformAdminRoleId = 1938471029384762004L;
        loginAsExecutive();
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole(), role(platformAdminRoleId, "PLATFORM_ADMIN")));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(platformAdminRoleId)));
        request.setVersion(0);

        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void executiveWithUserWriteCanAssignGrantableRoles() {
        long userId = 2136433688833871875L;
        long auditorRoleId = 1938471029384762006L;
        loginAsExecutive();
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole(), role(auditorRoleId, "SECURITY_AUDITOR")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID), String.valueOf(auditorRoleId)));
        request.setVersion(0);

        AdminDtos.UserRoleResult result = service.updateRoles(String.valueOf(userId), request);

        assertThat(result.getRoleCodes()).containsExactly("EMPLOYEE", "SECURITY_AUDITOR");
        verify(userRoleMapper, org.mockito.Mockito.times(2)).insert(any(UserRole.class));
    }

    @Test
    void executiveWithUserWriteCannotGrantKbAdminRole() {
        long userId = 2136433688833871878L;
        long kbAdminRoleId = 1938471029384762005L;
        loginAsExecutive();
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole(), role(kbAdminRoleId, "KB_ADMIN")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID), String.valueOf(kbAdminRoleId)));
        request.setVersion(0);

        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void deptManagerCanOnlyAssignEmployeeRoleInOwnDepartment() {
        long deptId = 100L;
        long userId = 2136433688833871879L;
        long deptManagerRoleId = 1938471029384762002L;
        AuthContext.set(new UserPrincipal(USER, TENANT, String.valueOf(deptId), "部门主管", "dm@example.com",
                Set.of("DEPT_MANAGER"), Set.of("admin:user:read", "admin:user:write"), 0));
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setDeptId(deptId);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any()))
                .thenReturn(List.of(employeeRole(), role(deptManagerRoleId, "DEPT_MANAGER")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        AdminRequests.UserRolesRequest assignEmployee = new AdminRequests.UserRolesRequest();
        assignEmployee.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID)));
        assignEmployee.setVersion(0);
        AdminDtos.UserRoleResult result = service.updateRoles(String.valueOf(userId), assignEmployee);
        assertThat(result.getRoleCodes()).containsExactly("EMPLOYEE");

        user.setSessionVersion(0);
        AdminRequests.UserRolesRequest assignManager = new AdminRequests.UserRolesRequest();
        assignManager.setRoleIds(List.of(String.valueOf(deptManagerRoleId)));
        assignManager.setVersion(0);
        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), assignManager))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
    }

    @Test
    void deptManagerCannotManageOtherDepartmentUser() {
        long ownDeptId = 100L;
        long otherDeptId = 200L;
        long userId = 2136433688833871880L;
        AuthContext.set(new UserPrincipal(USER, TENANT, String.valueOf(ownDeptId), "部门主管", "dm@example.com",
                Set.of("DEPT_MANAGER"), Set.of("admin:user:read", "admin:user:write"), 0));
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setDeptId(otherDeptId);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID)));
        request.setVersion(0);

        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void platformAdminCanAssignAllBuiltinRoles() {
        long userId = 2136433688833871881L;
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        long[] ids = {2001L, 2002L, 2003L, 2004L, 2005L, 2006L};
        String[] codes = {"EMPLOYEE", "DEPT_MANAGER", "EXECUTIVE", "PLATFORM_ADMIN", "KB_ADMIN", "SECURITY_AUDITOR"};
        List<Role> allRoles = new java.util.ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            allRoles.add(role(1938471029384760000L + ids[i], codes[i]));
        }
        when(roleMapper.selectList(any())).thenReturn(allRoles);
        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(allRoles.stream().map(r -> String.valueOf(r.getId())).toList());
        request.setVersion(0);

        AdminDtos.UserRoleResult result = service.updateRoles(String.valueOf(userId), request);

        assertThat(result.getRoleCodes()).containsExactlyInAnyOrder(codes);
        verify(userRoleMapper, org.mockito.Mockito.times(6)).insert(any(UserRole.class));
    }

    @Test
    void executiveCannotManagePlatformAdminAccount() {
        long userId = 2136433688833871876L;
        long platformAdminRoleId = 1938471029384762004L;
        loginAsExecutive();
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any()))
                .thenReturn(List.of(employeeRole(), role(platformAdminRoleId, "PLATFORM_ADMIN")));
        UserRole binding = new UserRole();
        binding.setTenantId(TENANT_ID);
        binding.setUserId(userId);
        binding.setRoleId(platformAdminRoleId);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(binding));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID)));
        request.setVersion(0);

        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0302");
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void cannotDisableCurrentLoginAccount() {
        long selfId = Long.parseLong(USER);
        AppUser user = new AppUser();
        user.setId(selfId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(selfId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));

        AdminRequests.UserStatusRequest request = new AdminRequests.UserStatusRequest();
        request.setStatus("DISABLED");

        assertThatThrownBy(() -> service.updateStatus(String.valueOf(selfId), request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430");
                    assertThat(((BizException) e).getUserTip()).contains("不能停用或移出当前登录的账号");
                });
        verify(appUserMapper, never()).updateById(any(AppUser.class));
    }

    @Test
    void canDisableAnotherAccount() {
        long userId = 2136433688833871890L;
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any())).thenReturn(List.of(employeeRole()));
        when(departmentMapper.selectList(any())).thenReturn(List.of());

        AdminRequests.UserStatusRequest request = new AdminRequests.UserStatusRequest();
        request.setStatus("DISABLED");

        AdminDtos.AdminUserVO vo = service.updateStatus(String.valueOf(userId), request);
        assertThat(vo.getStatus()).isEqualTo("DISABLED");
    }

    @Test
    void cannotRemoveLastPlatformAdminRole() {
        long userId = 2136433688833871891L;
        long platformAdminRoleId = 1938471029384762004L;
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(roleMapper.selectList(any()))
                .thenReturn(List.of(employeeRole(), role(platformAdminRoleId, "PLATFORM_ADMIN")));
        UserRole selfBinding = new UserRole();
        selfBinding.setTenantId(TENANT_ID);
        selfBinding.setUserId(userId);
        selfBinding.setRoleId(platformAdminRoleId);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(selfBinding));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID)));
        request.setVersion(0);

        assertThatThrownBy(() -> service.updateRoles(String.valueOf(userId), request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430");
                    assertThat(((BizException) e).getUserTip()).contains("不能移除最后一个平台管理员");
                });
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    void canRemovePlatformAdminRoleWhenAnotherActiveAdminRemains() {
        long userId = 2136433688833871892L;
        long otherId = 2136433688833871893L;
        long platformAdminRoleId = 1938471029384762004L;
        AppUser user = new AppUser();
        user.setId(userId);
        user.setTenantId(TENANT_ID);
        user.setSessionVersion(0);
        AppUser other = new AppUser();
        other.setId(otherId);
        other.setTenantId(TENANT_ID);
        other.setStatus("ACTIVE");
        when(appUserMapper.selectById(userId)).thenReturn(user);
        when(appUserMapper.selectById(otherId)).thenReturn(other);
        when(roleMapper.selectList(any()))
                .thenReturn(List.of(employeeRole(), role(platformAdminRoleId, "PLATFORM_ADMIN")));
        UserRole selfBinding = new UserRole();
        selfBinding.setTenantId(TENANT_ID);
        selfBinding.setUserId(userId);
        selfBinding.setRoleId(platformAdminRoleId);
        UserRole otherBinding = new UserRole();
        otherBinding.setTenantId(TENANT_ID);
        otherBinding.setUserId(otherId);
        otherBinding.setRoleId(platformAdminRoleId);
        when(userRoleMapper.selectList(any()))
                .thenReturn(List.of(selfBinding))
                .thenReturn(List.of(selfBinding, otherBinding));

        AdminRequests.UserRolesRequest request = new AdminRequests.UserRolesRequest();
        request.setRoleIds(List.of(String.valueOf(EMPLOYEE_ROLE_ID)));
        request.setVersion(0);

        AdminDtos.UserRoleResult result = service.updateRoles(String.valueOf(userId), request);

        assertThat(result.getRoleCodes()).containsExactly("EMPLOYEE");
    }
}
