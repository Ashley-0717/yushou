package com.yushou.api.auth;

import com.yushou.api.auth.controller.FeishuAuthController;
import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.ReauthResponse;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.AuthService;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.config.FeishuProperties;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 旧飞书 OIDC 回调接入第五章正式登录链路的回归测试。
 *
 * <p>核心断言：callback 不再调用 FeishuAuthService 自签旧 JWT（sub=open_id、无 tenantId），
 * 而是委托 AuthService.login 拿 TokenService.createSession 签发的正式 accessToken。</p>
 */
class FeishuAuthControllerTest {

    private static final String FORMAL_TOKEN = "formal-access-token-with-numeric-tenant";

    private AuthService authService;
    private FeishuAuthService feishuAuthService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        FeishuProperties props = new FeishuProperties();
        props.setWebBaseUrl("https://yushou.yanlei.fun");
        props.setRedirectUri("https://yushou.yanlei.fun/api/auth/feishu/callback");

        feishuAuthService = mock(FeishuAuthService.class);
        authService = mock(AuthService.class);

        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.getAndDelete("feishu:oauth:state:valid-state")).thenReturn("1");
        when(valueOps.getAndDelete("feishu:reauth:state:reauth-state")).thenReturn("100100:1001");
        when(valueOps.getAndDelete("feishu:reauth:state:reauth-bad")).thenReturn("not-a-pair");

        mockMvc = MockMvcBuilders
                .standaloneSetup(new FeishuAuthController(props, feishuAuthService, authService, redis))
                .build();
    }

    private static LoginResponse formalLogin() {
        UserProfile profile = new UserProfile("1001", "林晓彤", "", "linxiaotong@example.com",
                "100100", "演示企业", "", "", List.of("EMPLOYEE"), List.of(), 1);
        return new LoginResponse(FORMAL_TOKEN, "rt_formal", "Bearer", 7200, 604800, profile);
    }

    @Test
    void callbackIssuesFormalTokenViaChapter5Login() throws Exception {
        when(authService.login(any())).thenReturn(formalLogin());

        mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "feishu-code-1").param("state", "valid-state"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("token=" + FORMAL_TOKEN)))
                .andExpect(header().string("Location", containsString("refresh_token=rt_formal")))
                .andExpect(header().string("Location", containsString("name=")));

        ArgumentCaptor<FeishuLoginRequest> captor = ArgumentCaptor.forClass(FeishuLoginRequest.class);
        verify(authService).login(captor.capture());
        assertThat(captor.getValue().code()).isEqualTo("feishu-code-1");
        assertThat(captor.getValue().redirectUri())
                .isEqualTo("https://yushou.yanlei.fun/api/auth/feishu/callback");
        // 旧链路的换 token / 取用户信息不应再被调用
        verify(feishuAuthService, never()).exchangeCode(any());
        verify(feishuAuthService, never()).getUserInfo(any());
    }

    @Test
    void invalidStateDoesNotCallLogin() throws Exception {
        mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "feishu-code-1").param("state", "bad-state"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("login_error")));
        verify(authService, never()).login(any());
    }

    @Test
    void loginFailureRedirectsWithError() throws Exception {
        when(authService.login(any()))
                .thenThrow(new BizException(ErrorCode.SESSION_EXPIRED, "tenant not provisioned for feishu tenant"));
        mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "feishu-code-1").param("state", "valid-state"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("login_error")));
    }

    @Test
    void reauthCallbackIssuesReauthTokenAndRedirectsToCallbackPage() throws Exception {
        when(authService.confirmFeishuReauth(100100L, 1001L, "reauth-code"))
                .thenReturn(new ReauthResponse("ra_token-123", 300));

        mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "reauth-code").param("state", "reauth-state"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location",
                        "https://yushou.yanlei.fun/reauth/callback#reauth_token=ra_token-123&expires_in=300"));
        verify(authService).confirmFeishuReauth(100100L, 1001L, "reauth-code");
        verify(authService, never()).login(any());
    }

    @Test
    void reauthCallbackFailureRedirectsWithReauthError() throws Exception {
        when(authService.confirmFeishuReauth(100100L, 1001L, "reauth-code"))
                .thenThrow(new BizException(ErrorCode.FEISHU_AUTH_FAILED, "feishu identity does not match current user"));

        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "reauth-code").param("state", "reauth-state"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location)
                .startsWith("https://yushou.yanlei.fun/reauth/callback#reauth_error=")
                .contains("reauth_error");
        verify(authService, never()).login(any());
    }

    @Test
    void reauthCallbackWithMalformedStateRedirectsError() throws Exception {
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "reauth-code").param("state", "reauth-bad"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).startsWith("https://yushou.yanlei.fun/reauth/callback#reauth_error=");
        verify(authService, never()).confirmFeishuReauth(anyLong(), anyLong(), any());
        verify(authService, never()).login(any());
    }

    @Test
    void reauthDeniedErrorRedirectsToReauthCallbackNotLogin() throws Exception {
        // 弹窗授权点「拒绝」：state 带二次验证标记 → 必须回 /reauth/callback#reauth_error，不能走 login_error
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("error", "access_denied").param("state", "reauth-abcdef"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).startsWith("https://yushou.yanlei.fun/reauth/callback#reauth_error=");
        assertThat(URLDecoder.decode(location, StandardCharsets.UTF_8))
                .contains("飞书授权被拒绝: access_denied")
                .doesNotContain("login_error");
        verify(authService, never()).login(any());
    }

    @Test
    void legacyUnmarkedReauthStateDeniedAlsoRedirectsToReauthCallback() throws Exception {
        // 上线窗口内未带标记的旧二次验证 state（Redis 仍有记录）：同样回 reauth_error
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("error", "access_denied").param("state", "reauth-state"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).startsWith("https://yushou.yanlei.fun/reauth/callback#reauth_error=");
        verify(authService, never()).login(any());
    }

    @Test
    void loginDeniedStillRedirectsToLoginError() throws Exception {
        // 普通登录授权被拒绝：仍走 /?login_error
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("error", "access_denied").param("state", "valid-state"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).contains("login_error=").doesNotContain("reauth/callback");
        verify(authService, never()).login(any());
    }

    @Test
    void expiredReauthStateRedirectsToReauthCallback() throws Exception {
        // 二次验证 state 超过 5 分钟过期：按标记仍回 /reauth/callback#reauth_error（提示过期）
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "reauth-code").param("state", "reauth-expired"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(location).startsWith("https://yushou.yanlei.fun/reauth/callback#reauth_error=");
        assertThat(URLDecoder.decode(location, StandardCharsets.UTF_8)).contains("过期");
        verify(authService, never()).login(any());
        verify(authService, never()).confirmFeishuReauth(anyLong(), anyLong(), any());
    }

    @Test
    void loginFailureRedirectsWithChineseUserTip() throws Exception {
        when(authService.login(any()))
                .thenThrow(new BizException(ErrorCode.SESSION_EXPIRED,
                        "user not provisioned in platform",
                        "账号未开通或已停用，已提交开通申请，请联系管理员"));
        String location = mockMvc.perform(get("/api/auth/feishu/callback")
                        .param("code", "feishu-code-1").param("state", "valid-state"))
                .andExpect(status().isFound())
                .andReturn().getResponse().getHeader("Location");
        assertThat(URLDecoder.decode(location, StandardCharsets.UTF_8))
                .contains("账号未开通或已停用，已提交开通申请，请联系管理员")
                .doesNotContain("user not provisioned in platform");
    }
}
