package com.yushou.api.framework.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.JwtService;
import com.yushou.api.auth.service.impl.JwtServiceImpl;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.framework.web.TraceIdFilter;
import com.yushou.common.api.ApiResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class JwtAuthFilterTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JwtService jwtService;
    private AuthProperties authProperties;
    private MockMvc mockMvc;

    @RestController
    @RequestMapping("/api/test")
    static class SecureController {
        @GetMapping("/me")
        public ApiResponse<Map<String, Object>> me() {
            UserPrincipal principal = AuthContext.require();
            Map<String, Object> data = new HashMap<>();
            data.put("userId", principal.userId());
            data.put("tenantId", principal.tenantId());
            data.put("deptId", principal.deptId());
            data.put("name", principal.name());
            data.put("roles", principal.roles());
            data.put("sessionVersion", principal.sessionVersion());
            return ApiResponse.ok(data);
        }

        @GetMapping("/secured")
        @RequirePermissions("kb:manage")
        public ApiResponse<String> secured() {
            return ApiResponse.ok("ok");
        }
    }

    @RestController
    @RequestMapping("/api/auth/feishu")
    static class PublicController {
        @GetMapping("/ping")
        public ApiResponse<String> ping() {
            return ApiResponse.ok("pong");
        }
    }

    @RestController
    @RequestMapping("/api/files")
    static class SignedFileController {
        @GetMapping("/{fileId}/content")
        public ApiResponse<String> content() {
            return ApiResponse.ok("content-ok");
        }

        @GetMapping("/{fileId}/masked_content")
        public ApiResponse<String> maskedContent() {
            return ApiResponse.ok("masked-ok");
        }
    }

    @BeforeEach
    void setUp() {
        jwtService = new JwtServiceImpl(SECRET, 1);
        authProperties = new AuthProperties();
        authProperties.setEnforce(true);
        buildMvc(null);
    }

    private void buildMvc(PermissionProvider provider) {
        @SuppressWarnings("unchecked")
        ObjectProvider<PermissionProvider> providerHolder = mock(ObjectProvider.class);
        if (provider != null) {
            when(providerHolder.getIfAvailable()).thenReturn(provider);
        }
        JwtAuthFilter jwtAuthFilter = new JwtAuthFilter(jwtService, authProperties, MAPPER);
        mockMvc = MockMvcBuilders.standaloneSetup(new SecureController(), new PublicController(),
                        new SignedFileController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter(), jwtAuthFilter)
                .addInterceptors(new AuthInterceptor(providerHolder))
                .build();
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private String token(List<String> roles, List<String> permissions) {
        Map<String, Object> claims = new HashMap<>();
        // 第五章正式 JWT 契约：sub / tenantId 均为雪花 ID 的十进制字符串
        claims.put("tenantId", "100100");
        claims.put("deptId", "d-1");
        claims.put("name", "张三");
        claims.put("email", "zhangsan@example.com");
        claims.put("roles", roles);
        claims.put("permissions", permissions);
        claims.put("sessionVersion", 3);
        return jwtService.issue("1001", claims);
    }

    @Test
    void validTokenPopulatesPrincipal() throws Exception {
        String token = token(List.of("EMPLOYEE"), List.of("kb:manage"));
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.userId").value("1001"))
                .andExpect(jsonPath("$.data.tenantId").value("100100"))
                .andExpect(jsonPath("$.data.deptId").value("d-1"))
                .andExpect(jsonPath("$.data.name").value("张三"))
                .andExpect(jsonPath("$.data.roles[0]").value("EMPLOYEE"))
                .andExpect(jsonPath("$.data.sessionVersion").value(3));
        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void missingTokenRejectedWhenEnforced() throws Exception {
        mockMvc.perform(get("/api/test/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.errorCode").value("A0201"))
                .andExpect(jsonPath("$.userTip").value("登录已过期，请重新登录。"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void signedFileDownloadEndpointsPassWithoutJwtWhenEnforced() throws Exception {
        mockMvc.perform(get("/api/files/1/content").param("expires", "1").param("signature", "s"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"));
        mockMvc.perform(get("/api/files/1/masked_content").param("expires", "1").param("signature", "s"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"));
    }

    @Test
    void malformedTokenReturnsA0202() throws Exception {
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0202"));
    }

    @Test
    void expiredTokenReturnsA0201() throws Exception {
        JwtService expiredIssuer = new JwtServiceImpl(SECRET, -1);
        String expired = expiredIssuer.issue("1001", Map.of("tenantId", "100100"));
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"));
    }

    @Test
    void tenantHeaderMismatchReturnsA0303() throws Exception {
        String token = token(List.of("EMPLOYEE"), List.of());
        mockMvc.perform(get("/api/test/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Tenant-Id", "999999"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0303"))
                .andExpect(jsonPath("$.userTip").value("无权访问该资源，请确认账号与租户是否正确。"));

        mockMvc.perform(get("/api/test/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Tenant-Id", "100100"))
                .andExpect(status().isOk());
    }

    @Test
    void permissionRequiredAndGrantedFromClaims() throws Exception {
        String without = token(List.of("EMPLOYEE"), List.of("task:read"));
        mockMvc.perform(get("/api/test/secured").header("Authorization", "Bearer " + without))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0301"))
                .andExpect(jsonPath("$.errorMessage").value("missing permission: kb:manage"));

        String with = token(List.of("EMPLOYEE"), List.of("kb:manage"));
        mockMvc.perform(get("/api/test/secured").header("Authorization", "Bearer " + with))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("ok"));
    }

    @Test
    void permissionProviderOverridesJwtPermissions() throws Exception {
        buildMvc(principal -> Set.of("kb:manage"));
        String token = token(List.of("EMPLOYEE"), List.of());
        mockMvc.perform(get("/api/test/secured").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("ok"));
    }

    @Test
    void publicPathAllowedWithoutToken() throws Exception {
        mockMvc.perform(get("/api/auth/feishu/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("pong"));
        mockMvc.perform(get("/api/auth/feishu/ping").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isOk());
    }

    /** 旧飞书 OIDC 回调自签令牌：sub=union_id、claims 无 tenantId，必须在入口被明确拒绝。 */
    @Test
    void legacyFeishuTokenIsRejectedWithA0202() throws Exception {
        Map<String, Object> claims = new HashMap<>();
        claims.put("openId", "ou_legacy_user");
        claims.put("unionId", "on_legacy_user");
        claims.put("name", "林晓彤");
        claims.put("email", "linxiaotong@example.com");
        String legacy = jwtService.issue("on_legacy_user", claims);
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0202"))
                .andExpect(jsonPath("$.userTip").value("登录凭证为旧版或无效，请重新登录获取新的访问令牌。"));
        assertThat(AuthContext.get()).isNull();
    }

    /** 回落值 "default" / 飞书 tenant_key 这类非数值 tenantId 同样不得进入业务层。 */
    @Test
    void nonNumericTenantIdIsRejected() throws Exception {
        mockMvc.perform(get("/api/test/me")
                        .header("Authorization", "Bearer " + jwtService.issue("1001", Map.of("tenantId", "default"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0202"));
        mockMvc.perform(get("/api/test/me")
                        .header("Authorization", "Bearer " + jwtService.issue("1001", Map.of("tenantId", "feishu_demo_tenant"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0202"));
    }

    /** 登录/刷新等白名单接口不因残留旧令牌而失败（BizException 分支仅在非 publicPath 输出）。 */
    @Test
    void publicPathStillAcceptsLegacyToken() throws Exception {
        String legacy = jwtService.issue("ou_legacy_user", Map.of("openId", "ou_legacy_user"));
        mockMvc.perform(get("/api/auth/feishu/ping").header("Authorization", "Bearer " + legacy))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("pong"));
    }

    @Test
    void nonEnforcedModeAllowsAnonymousRequests() throws Exception {
        authProperties.setEnforce(false);
        buildMvc(null);
        mockMvc.perform(get("/api/test/secured"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"));

        String token = token(List.of("EMPLOYEE"), List.of("kb:manage"));
        mockMvc.perform(get("/api/test/secured").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    /** TC-05-022：enforce=false 时携带非法令牌也不得放行到业务层（否则会误报 A0201），必须在入口返回 A0202。 */
    @Test
    void nonEnforcedModeStillRejectsMalformedTokenWithA0202() throws Exception {
        authProperties.setEnforce(false);
        buildMvc(null);
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer not.a.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.errorCode").value("A0202"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
        assertThat(AuthContext.get()).isNull();
    }

    /** enforce=false 时携带过期令牌同样在入口返回 A0201，与 enforce=true 行为一致。 */
    @Test
    void nonEnforcedModeStillRejectsExpiredTokenWithA0201() throws Exception {
        authProperties.setEnforce(false);
        buildMvc(null);
        JwtService expiredIssuer = new JwtServiceImpl(SECRET, -1);
        String expired = expiredIssuer.issue("1001", Map.of("tenantId", "100100"));
        mockMvc.perform(get("/api/test/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"));
        assertThat(AuthContext.get()).isNull();
    }

    /** enforce=false 时白名单路径仍忽略残留的坏令牌，保证登录/刷新不被旧令牌阻断。 */
    @Test
    void nonEnforcedModePublicPathIgnoresBadToken() throws Exception {
        authProperties.setEnforce(false);
        buildMvc(null);
        mockMvc.perform(get("/api/auth/feishu/ping").header("Authorization", "Bearer bad-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("pong"));
    }
}
