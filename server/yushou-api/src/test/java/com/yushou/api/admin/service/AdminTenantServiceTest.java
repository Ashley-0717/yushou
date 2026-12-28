package com.yushou.api.admin.service;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.dto.AdminRequests;
import com.yushou.api.admin.service.impl.AdminTenantServiceImpl;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.api.admin.support.AdminAuditRecorder;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminTenantServiceTest {

    private static final String TENANT = "1938471029384750000";
    private static final String USER = "1938471029384751001";

    private TenantMapper tenantMapper;
    private AppUserMapper appUserMapper;
    private AdminTenantService service;

    @BeforeEach
    void setUp() {
        tenantMapper = mock(TenantMapper.class);
        appUserMapper = mock(AppUserMapper.class);
        AdminAuditRecorder audit = mock(AdminAuditRecorder.class);
        service = new AdminTenantServiceImpl(tenantMapper, appUserMapper, audit);
        when(appUserMapper.selectList(any())).thenReturn(List.of());
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "管理员", "admin@example.com",
                Set.of("PLATFORM_ADMIN"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void duplicateFeishuTenantKeyReturnsA0429() {
        when(tenantMapper.selectCount(any())).thenReturn(1L);
        AdminRequests.TenantCreateRequest request = new AdminRequests.TenantCreateRequest();
        request.setName("新租户");
        request.setFeishuTenantKey("tenant-key-1");
        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0429"));
    }

    @Test
    void createReturnsTenantWithActiveStatusAndZeroUsers() {
        when(tenantMapper.selectCount(any())).thenReturn(0L);
        AdminRequests.TenantCreateRequest request = new AdminRequests.TenantCreateRequest();
        request.setName("新租户");
        request.setFeishuTenantKey("tenant-key-1");
        AdminDtos.TenantVO vo = service.create(request);
        assertThat(vo.getTenantId()).isNotBlank();
        assertThat(vo.getStatus()).isEqualTo("ACTIVE");
        assertThat(vo.getFeishuTenantKey()).isEqualTo("tenant-key-1");
        assertThat(vo.getUserCount()).isZero();
        assertThat(vo.getCreatedAt()).matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
    }

    @Test
    void listPaginatesAndClampsToLastPage() {
        when(tenantMapper.selectList(any())).thenReturn(List.of(
                tenant(1L, "A"), tenant(2L, "B"), tenant(3L, "C")));
        PageResult<AdminDtos.TenantVO> page = service.list(null, null, PageQuery.of(9, 2));
        assertThat(page.getTotal()).isEqualTo(3);
        assertThat(page.getPageNum()).isEqualTo(2);
        assertThat(page.getList()).hasSize(1);
        assertThat(page.getList().get(0).getName()).isEqualTo("C");
    }

    @Test
    void versionMismatchReturnsA0430() {
        Tenant existing = tenant(1L, "A");
        existing.setVersion(3);
        when(tenantMapper.selectById(1L)).thenReturn(existing);
        AdminRequests.TenantUpdateRequest request = new AdminRequests.TenantUpdateRequest();
        request.setVersion(2);
        request.setStatus("SUSPENDED");
        assertThatThrownBy(() -> service.update("1", request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430"));
    }

    @Test
    void cannotSuspendOrCloseCurrentTenant() {
        long selfTenantId = Long.parseLong(TENANT);
        Tenant existing = tenant(selfTenantId, "当前租户");
        when(tenantMapper.selectById(selfTenantId)).thenReturn(existing);
        AdminRequests.TenantUpdateRequest request = new AdminRequests.TenantUpdateRequest();
        request.setVersion(0);
        request.setStatus("SUSPENDED");

        assertThatThrownBy(() -> service.update(TENANT, request))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    assertThat(((BizException) e).getErrorCode()).isEqualTo("A0430");
                    assertThat(((BizException) e).getUserTip()).contains("不能停用或注销当前登录账号所属的租户");
                });
        verify(tenantMapper, never()).updateById(any(Tenant.class));
    }

    @Test
    void renamingCurrentTenantWithoutChangingStatusIsAllowed() {
        long selfTenantId = Long.parseLong(TENANT);
        Tenant existing = tenant(selfTenantId, "旧名称");
        when(tenantMapper.selectById(selfTenantId)).thenReturn(existing);
        when(appUserMapper.selectCount(any())).thenReturn(0L);
        AdminRequests.TenantUpdateRequest request = new AdminRequests.TenantUpdateRequest();
        request.setVersion(0);
        request.setName("新名称");

        AdminDtos.TenantVO vo = service.update(TENANT, request);

        assertThat(vo.getName()).isEqualTo("新名称");
        assertThat(vo.getStatus()).isEqualTo("ACTIVE");
    }

    private static Tenant tenant(long id, String name) {
        Tenant t = new Tenant();
        t.setId(id);
        t.setName(name);
        t.setStatus("ACTIVE");
        t.setVersion(0);
        t.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        return t;
    }
}
