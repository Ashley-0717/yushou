package com.yushou.api.auth;

import com.yushou.api.auth.client.FeishuOAuthClient;
import com.yushou.api.auth.dto.FeishuIdentity;
import com.yushou.api.auth.dto.ReauthAuthorizeResponse;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.auth.service.TokenService;
import com.yushou.api.auth.service.impl.AuthServiceImpl;
import com.yushou.api.auth.support.ProvisionRequestStore;
import com.yushou.api.auth.support.UserProfileAssembler;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.AuthProperties;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.mapper.UserIdentityMapper;
import com.yushou.model.entity.UserIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 5.5 二次验证：授权入口（mock 直发 / 真实模式弹窗授权）与回调身份校验。 */
class AuthServiceImplReauthTest {

    private static final long TENANT_ID = 100100L;
    private static final long USER_ID = 1001L;
    private static final String REDIRECT_URI = "https://yushou.yanlei.fun/api/auth/feishu/callback";

    private ProvisionRequestStore provisionRequestStore;
    private AppUserMapper appUserMapper;
    private TenantMapper tenantMapper;
    private DepartmentMapper departmentMapper;
    private RoleMapper roleMapper;
    private UserIdentityMapper identityMapper;
    private FeishuOAuthClient feishuOAuthClient;
    private TokenService tokenService;
    private AuthProperties props;
    private StringRedisTemplate redis;
    private ValueOperations<String, String> valueOps;
    private FeishuAuthService feishuAuthService;
    private AuthServiceImpl service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        provisionRequestStore = mock(ProvisionRequestStore.class);
        appUserMapper = mock(AppUserMapper.class);
        tenantMapper = mock(TenantMapper.class);
        departmentMapper = mock(DepartmentMapper.class);
        roleMapper = mock(RoleMapper.class);
        identityMapper = mock(UserIdentityMapper.class);
        feishuOAuthClient = mock(FeishuOAuthClient.class);
        tokenService = mock(TokenService.class);
        props = new AuthProperties();
        props.getFeishu().setRedirectUri(REDIRECT_URI);
        valueOps = mock(ValueOperations.class);
        redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        feishuAuthService = mock(FeishuAuthService.class);
        service = new AuthServiceImpl(provisionRequestStore, appUserMapper, tenantMapper,
                roleMapper, identityMapper, feishuOAuthClient, tokenService, props, redis, feishuAuthService,
                mock(UserProfileAssembler.class));
        AuthContext.set(new UserPrincipal(String.valueOf(USER_ID), String.valueOf(TENANT_ID), "",
                "管理员", "", null, null, 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void mockModeAuthorizeIssuesTokenDirectlyWithoutFeishu() {
        props.setMockEnabled(true);
        when(tokenService.issueReauthToken(USER_ID)).thenReturn("ra_mock-token-123");

        ReauthAuthorizeResponse result = service.authorizeReauth();

        assertThat(result.authorizeUrl()).isNull();
        assertThat(result.reauthToken()).isEqualTo("ra_mock-token-123");
        assertThat(result.expiresIn()).isEqualTo(300);
        verify(feishuAuthService, never()).buildAuthorizeUrl(anyString());
        verify(redis, never()).opsForValue();
    }

    @Test
    void realModeAuthorizeReturnsFeishuUrlAndStoresBoundState() {
        props.setMockEnabled(false);
        when(feishuAuthService.buildAuthorizeUrl(anyString()))
                .thenAnswer(inv -> "https://accounts.feishu.cn/open-apis/authen/v1/authorize?state=" + inv.getArgument(0));

        ReauthAuthorizeResponse result = service.authorizeReauth();

        assertThat(result.reauthToken()).isNull();
        assertThat(result.expiresIn()).isEqualTo(300);
        assertThat(result.authorizeUrl()).startsWith("https://accounts.feishu.cn/open-apis/authen/v1/authorize?state=");
        ArgumentCaptor<String> stateCaptor = ArgumentCaptor.forClass(String.class);
        verify(feishuAuthService).buildAuthorizeUrl(stateCaptor.capture());
        String state = stateCaptor.getValue();
        assertThat(state).isNotBlank().startsWith("reauth-");
        verify(valueOps).set(eq("feishu:reauth:state:" + state), eq(TENANT_ID + ":" + USER_ID),
                eq(Duration.ofMinutes(5)));
        verify(tokenService, never()).issueReauthToken(USER_ID);
    }

    @Test
    void confirmFeishuReauthVerifiesIdentityOwnershipThenIssuesToken() {
        props.setMockEnabled(false);
        FeishuIdentity identity = new FeishuIdentity("ou_abc", "on_abc", "管理员", "", "", "tenant-key");
        when(feishuOAuthClient.exchangeCode("reauth-code", REDIRECT_URI)).thenReturn(identity);
        UserIdentity bound = new UserIdentity();
        bound.setTenantId(TENANT_ID);
        bound.setUserId(USER_ID);
        bound.setProvider("FEISHU");
        bound.setOpenId("ou_abc");
        when(identityMapper.selectList(any())).thenReturn(List.of(bound));
        when(tokenService.issueReauthToken(USER_ID)).thenReturn("ra_real-token-456");

        ReauthResponse result = service.confirmFeishuReauth(TENANT_ID, USER_ID, "reauth-code");

        assertThat(result.reauthToken()).isEqualTo("ra_real-token-456");
        assertThat(result.expiresIn()).isEqualTo(300);
        verify(tokenService).issueReauthToken(USER_ID);
    }

    @Test
    void confirmFeishuReauthRejectsIdentityOfAnotherUser() {
        props.setMockEnabled(false);
        FeishuIdentity identity = new FeishuIdentity("ou_other", "on_other", "别人", "", "", "tenant-key");
        when(feishuOAuthClient.exchangeCode("other-code", REDIRECT_URI)).thenReturn(identity);
        UserIdentity bound = new UserIdentity();
        bound.setTenantId(TENANT_ID);
        bound.setUserId(USER_ID);
        bound.setProvider("FEISHU");
        bound.setOpenId("ou_abc");
        when(identityMapper.selectList(any())).thenReturn(List.of(bound));

        assertThatThrownBy(() -> service.confirmFeishuReauth(TENANT_ID, USER_ID, "other-code"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0210"));
        verify(tokenService, never()).issueReauthToken(USER_ID);
    }
}
