package com.yushou.api.auth;

import com.yushou.api.auth.client.FeishuOAuthClient;
import com.yushou.api.auth.dto.FeishuIdentity;
import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.service.TokenService;
import com.yushou.api.auth.service.impl.AuthServiceImpl;
import com.yushou.api.auth.support.ProvisionRequestStore;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Tenant;
import com.yushou.model.entity.UserIdentity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 5.1 未开通拒绝分支：扫码认领暂存 + 中文提示（接口设计文档 V1.2 · 15.2.2）。 */
@ExtendWith(MockitoExtension.class)
class AuthServiceImplProvisionTest {

    private static final long TENANT_ID = 1938471029384760000L;
    private static final String TENANT_KEY = "199a29a06fd61bb3";
    private static final String OPEN_ID = "ou_6ddeb46789abcdef";

    @Mock private ProvisionRequestStore store;
    @Mock private AppUserMapper appUserMapper;
    @Mock private TenantMapper tenantMapper;
    @Mock private DepartmentMapper departmentMapper;
    @Mock private RoleMapper roleMapper;
    @Mock private UserIdentityMapper identityMapper;
    @Mock private FeishuOAuthClient feishuOAuthClient;
    @Mock private TokenService tokenService;
    @Mock private AuthProperties props;
    @InjectMocks private AuthServiceImpl service;

    private static FeishuLoginRequest request() {
        return new FeishuLoginRequest("feishu-code", "https://yushou.yanlei.fun/api/auth/feishu/callback");
    }

    private static FeishuIdentity identity() {
        return new FeishuIdentity(OPEN_ID, "on_abc", "李艳雪", "", "", TENANT_KEY);
    }

    private static Tenant activeTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(TENANT_ID);
        tenant.setName("用户849494的组织");
        tenant.setStatus("ACTIVE");
        tenant.setFeishuTenantKey(TENANT_KEY);
        return tenant;
    }

    @Test
    void submitsProvisionRequestAndReturnsChineseTipWhenUserNotProvisioned() {
        when(feishuOAuthClient.exchangeCode(anyString(), anyString())).thenReturn(identity());
        when(tenantMapper.selectOne(any())).thenReturn(activeTenant());
        when(identityMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.login(request()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.getErrorCode()).isEqualTo("A0230");
                    assertThat(biz.getUserTip()).isEqualTo("账号未开通或已停用，已提交开通申请，请联系管理员");
                });
        verify(store).submit(eq(TENANT_ID), eq(TENANT_KEY), any(FeishuIdentity.class));
    }

    @Test
    void doesNotSubmitProvisionRequestWhenTenantUnknown() {
        when(feishuOAuthClient.exchangeCode(anyString(), anyString())).thenReturn(identity());
        when(tenantMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.login(request()))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo("A0230");
        verify(store, never()).submit(anyLong(), anyString(), any());
    }

    @Test
    void doesNotSubmitProvisionRequestWhenExistingUserDisabled() {
        UserIdentity bound = new UserIdentity();
        bound.setUserId(1938471029384761001L);
        AppUser disabled = new AppUser();
        disabled.setId(bound.getUserId());
        disabled.setTenantId(TENANT_ID);
        disabled.setStatus("DISABLED");
        when(feishuOAuthClient.exchangeCode(anyString(), anyString())).thenReturn(identity());
        when(tenantMapper.selectOne(any())).thenReturn(activeTenant());
        when(identityMapper.selectOne(any())).thenReturn(bound);
        when(appUserMapper.selectOne(any())).thenReturn(disabled);

        assertThatThrownBy(() -> service.login(request()))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getUserTip())
                        .isEqualTo("账号未开通或已停用，请联系管理员"));
        verify(store, never()).submit(anyLong(), anyString(), any());
    }
}
