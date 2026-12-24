package com.yushou.api.auth;

import com.yushou.api.auth.controller.AuthController;
import com.yushou.api.auth.dto.FeishuLoginRequest;
import com.yushou.api.auth.dto.LoginResponse;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.AuthService;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.api.framework.idempotency.Idempotent;
import com.yushou.api.framework.web.TraceIdFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthControllerTest {

    private AuthService authService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new TraceIdFilter())
                .build();
    }

    @Test
    void feishuLoginReturnsUnifiedResponseWithoutIdempotencyKey() throws Exception {
        UserProfile profile = new UserProfile("1001", "林晓彤", "", "linxiaotong@example.com",
                "1", "示例企业", "10", "产品部", List.of("EMPLOYEE"), List.of("kb:read"), 0);
        when(authService.login(any(FeishuLoginRequest.class)))
                .thenReturn(new LoginResponse("access-token", "refresh-token", "Bearer", 7200, 604800, profile));

        mockMvc.perform(post("/api/auth/feishu_login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"code-1\",\"redirectUri\":\"https://yushou.yanlei.fun/cb\"}"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Trace-Id"))
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.errorMessage").value("success"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.accessToken").value("access-token"))
                .andExpect(jsonPath("$.data.refreshToken").value("refresh-token"))
                .andExpect(jsonPath("$.data.user.name").value("林晓彤"));
    }

    @Test
    void feishuLoginMissingCodeReturnsA0401() throws Exception {
        mockMvc.perform(post("/api/auth/feishu_login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"\",\"redirectUri\":\"https://yushou.yanlei.fun/cb\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.userTip").value("请补全必填信息后重试。"));
    }

    @Test
    void authEndpointsAreExemptFromIdempotency() {
        for (Method method : AuthController.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(Idempotent.class))
                    .as("auth endpoint %s must not require Idempotency-Key", method.getName())
                    .isFalse();
        }
    }
}
