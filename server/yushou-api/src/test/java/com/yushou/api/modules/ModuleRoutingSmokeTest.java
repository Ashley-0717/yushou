package com.yushou.api.modules;

import com.yushou.api.auth.JwtService;
import com.yushou.api.framework.auth.TokenSessionValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 完整应用上下文路由冒烟：验证 B3 Controller 在真实 Security/JWT/权限拦截器/幂等切面下可达，
 * 未实现接口返回统一信封 B0201；无令牌 401、缺权限 403、写接口缺 Idempotency-Key 400。
 */
// 主线已将 Flyway 默认开启（FLYWAY_ENABLED:true），本冒烟测试不依赖数据库，显式关闭迁移避免连接本地 PG
@SpringBootTest(properties = {"spring.flyway.enabled=false"})
@AutoConfigureMockMvc
class ModuleRoutingSmokeTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    // 主线第五章已提供真实 AuthSessionValidator（查 Redis 黑名单 + 查库校验会话），
    // 本冒烟测试不依赖外部存储，用桩替换为“原样放行”
    @MockBean
    private TokenSessionValidator sessionValidator;

    @BeforeEach
    void stubSessionValidator() {
        when(sessionValidator.validate(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private String bearer(String... permissions) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("tenantId", "1");
        claims.put("name", "测试用户");
        claims.put("permissions", List.of(permissions));
        claims.put("sessionVersion", 1);
        return "Bearer " + jwtService.issue("1938471029384751001", claims);
    }

    @Test
    void getMeetingsWithoutTokenReturnsA0201() throws Exception {
        mockMvc.perform(get("/api/meetings"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("A0201"));
    }

    @Test
    void getMeetingsWithoutPermissionReturnsA0301() throws Exception {
        mockMvc.perform(get("/api/meetings").header("Authorization", bearer("schedule:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0301"));
    }

    @Test
    void getMeetingsWithReadPermissionReachesControllerStub() throws Exception {
        mockMvc.perform(get("/api/meetings").header("Authorization", bearer("meeting:read")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 10.2 GET /api/meetings"))
                .andExpect(jsonPath("$.userTip").value("当前部分功能暂时受限，其他功能仍可使用。"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data").value(nullValue()));
    }

    @Test
    void getWorkItemBoardWithPermissionReachesBoardHandler() throws Exception {
        mockMvc.perform(get("/api/work_items/board").header("Authorization", bearer("work_item:read")))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("B0201"))
                .andExpect(jsonPath("$.errorMessage").value("not implemented yet: 12.3 GET /api/work_items/board"));
    }

    @Test
    void postMeetingWithoutIdempotencyKeyReturnsA0401BeforeRedisIsTouched() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .header("Authorization", bearer("meeting:manage"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"startTime\":\"2026-12-30 06:00:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0401"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("Idempotency-Key")));
    }

    @Test
    void postMeetingWithMalformedIdempotencyKeyReturnsA0402() throws Exception {
        mockMvc.perform(post("/api/meetings")
                        .header("Authorization", bearer("meeting:manage"))
                        .header("Idempotency-Key", "short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"评审\",\"startTime\":\"2026-12-30 06:00:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("A0402"))
                .andExpect(jsonPath("$.errorMessage").value(containsString("Idempotency-Key")));
    }

    @Test
    void webhookPathIsNotBlockedByJwtAuthentication() throws Exception {
        // Step 2 才实现 webhook 控制器，当前应为 404（资源不存在）而不是 401/403
        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isNotFound());
    }
}
