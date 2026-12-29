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
import com.yushou.model.entity.Department;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 15.2 部门最小维护：新建 / 改名（不做删除与层级树）。 */
@ExtendWith(MockitoExtension.class)
class AdminDepartmentManageTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final String TENANT = "1938471029384760000";
    private static final String USER = "1938471029384761001";
    private static final long DEPT_ID = 1938471029384760100L;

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

    private static AdminRequests.DepartmentCreateRequest createRequest(String name) {
        AdminRequests.DepartmentCreateRequest request = new AdminRequests.DepartmentCreateRequest();
        request.setName(name);
        return request;
    }

    private static AdminRequests.DepartmentUpdateRequest updateRequest(String name) {
        AdminRequests.DepartmentUpdateRequest request = new AdminRequests.DepartmentUpdateRequest();
        request.setName(name);
        return request;
    }

    private static Department existing(long id, long tenantId, String name) {
        Department dept = new Department();
        dept.setId(id);
        dept.setTenantId(tenantId);
        dept.setName(name);
        dept.setSortNo(10);
        dept.setLeaderName("");
        dept.setPath("/" + id + "/");
        dept.setDepth(0);
        dept.setStatus("ACTIVE");
        return dept;
    }

    @Test
    void createRootDepartmentTrimsNameAndFillsPath() {
        when(departmentMapper.selectCount(any())).thenReturn(0L);

        AdminDtos.DepartmentVO created = service.createDepartment(createRequest("  研发部  "));

        ArgumentCaptor<Department> captor = ArgumentCaptor.forClass(Department.class);
        verify(departmentMapper).insert(captor.capture());
        Department inserted = captor.getValue();
        assertThat(inserted.getId()).isNotNull();
        assertThat(inserted.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(inserted.getName()).isEqualTo("研发部");
        assertThat(inserted.getParentId()).isNull();
        assertThat(inserted.getDepth()).isZero();
        assertThat(inserted.getPath()).isEqualTo("/" + inserted.getId() + "/");
        assertThat(inserted.getSortNo()).isZero();
        assertThat(inserted.getStatus()).isEqualTo("ACTIVE");
        assertThat(created.getDeptId()).isEqualTo(String.valueOf(inserted.getId()));
        assertThat(created.getName()).isEqualTo("研发部");
        assertThat(created.getMemberCount()).isZero();
        verify(audit).record("DEPARTMENT_CREATE", "department", String.valueOf(inserted.getId()));
    }

    @Test
    void createChildDepartmentBuildsPathAndDepthFromParent() {
        Department parent = existing(5001L, TENANT_ID, "技术中心");
        parent.setPath("/5001/");
        parent.setDepth(0);
        when(departmentMapper.selectCount(any())).thenReturn(0L);
        when(departmentMapper.selectById(5001L)).thenReturn(parent);
        AdminRequests.DepartmentCreateRequest request = createRequest("平台组");
        request.setParentId("5001");
        request.setSort(20);

        AdminDtos.DepartmentVO created = service.createDepartment(request);

        ArgumentCaptor<Department> captor = ArgumentCaptor.forClass(Department.class);
        verify(departmentMapper).insert(captor.capture());
        Department inserted = captor.getValue();
        assertThat(inserted.getParentId()).isEqualTo(5001L);
        assertThat(inserted.getPath()).isEqualTo("/5001/" + inserted.getId() + "/");
        assertThat(inserted.getDepth()).isEqualTo(1);
        assertThat(inserted.getSortNo()).isEqualTo(20);
        assertThat(created.getParentId()).isEqualTo("5001");
    }

    @Test
    void createRejectsDuplicateNameInSameTenant() {
        when(departmentMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> service.createDepartment(createRequest("默认部门")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0430");
        verify(departmentMapper, never()).insert(any(Department.class));
    }

    @Test
    void createRejectsBlankOrOverlongName() {
        assertThatThrownBy(() -> service.createDepartment(createRequest("   ")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0401");
        assertThatThrownBy(() -> service.createDepartment(createRequest("部".repeat(65))))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0402");
        verify(departmentMapper, never()).insert(any(Department.class));
    }

    @Test
    void createRejectsUnknownParent() {
        when(departmentMapper.selectCount(any())).thenReturn(0L);
        when(departmentMapper.selectById(5001L)).thenReturn(null);
        AdminRequests.DepartmentCreateRequest request = createRequest("平台组");
        request.setParentId("5001");

        assertThatThrownBy(() -> service.createDepartment(request))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0420");
    }

    @Test
    void deptManagerCannotCreateOrRenameDepartment() {
        AuthContext.set(new UserPrincipal(USER, TENANT, String.valueOf(DEPT_ID), "部门主管", "dm@example.com",
                Set.of("DEPT_MANAGER"), Set.of(), 1));

        assertThatThrownBy(() -> service.createDepartment(createRequest("新部门")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0302");
        assertThatThrownBy(() -> service.updateDepartment("5002", updateRequest("改名")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0302");
        verify(departmentMapper, never()).insert(any(Department.class));
        verify(departmentMapper, never()).updateById(any(Department.class));
    }

    @Test
    void renameDepartmentUpdatesNameAndAudits() {
        Department dept = existing(5002L, TENANT_ID, "默认部门");
        when(departmentMapper.selectById(5002L)).thenReturn(dept);
        when(departmentMapper.selectCount(any())).thenReturn(0L);
        lenient().when(appUserMapper.selectList(any())).thenReturn(java.util.List.of());

        AdminDtos.DepartmentVO updated = service.updateDepartment("5002", updateRequest("综合管理部"));

        ArgumentCaptor<Department> captor = ArgumentCaptor.forClass(Department.class);
        verify(departmentMapper).updateById(captor.capture());
        assertThat(captor.getValue().getName()).isEqualTo("综合管理部");
        assertThat(captor.getValue().getUpdatedAt()).isNotNull();
        assertThat(updated.getDeptId()).isEqualTo("5002");
        assertThat(updated.getName()).isEqualTo("综合管理部");
        verify(audit).record("DEPARTMENT_UPDATE", "department", "5002");
    }

    @Test
    void renameToSameNameIsNoopAndDoesNotWrite() {
        Department dept = existing(5002L, TENANT_ID, "产品部");
        when(departmentMapper.selectById(5002L)).thenReturn(dept);
        lenient().when(appUserMapper.selectList(any())).thenReturn(java.util.List.of());

        AdminDtos.DepartmentVO result = service.updateDepartment("5002", updateRequest(" 产品部 "));

        assertThat(result.getName()).isEqualTo("产品部");
        verify(departmentMapper, never()).updateById(any(Department.class));
        verify(audit, never()).record(any(), any(), any());
    }

    @Test
    void renameRejectsDuplicateName() {
        Department dept = existing(5002L, TENANT_ID, "默认部门");
        when(departmentMapper.selectById(5002L)).thenReturn(dept);
        when(departmentMapper.selectCount(any())).thenReturn(1L);

        assertThatThrownBy(() -> service.updateDepartment("5002", updateRequest("产品部")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0430");
        verify(departmentMapper, never()).updateById(any(Department.class));
    }

    @Test
    void renameRejectsDepartmentFromAnotherTenant() {
        when(departmentMapper.selectById(5002L)).thenReturn(existing(5002L, 999L, "其他租户部门"));

        assertThatThrownBy(() -> service.updateDepartment("5002", updateRequest("产品部")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode")
                .isEqualTo("A0420");
    }
}
