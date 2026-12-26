package com.yushou.api.modules;

import com.yushou.api.auth.service.JwtService;
import com.yushou.api.framework.auth.PermissionProvider;
import com.yushou.api.framework.auth.TokenSessionValidator;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.meeting.dto.MeetingListQuery;
import com.yushou.api.modules.meeting.service.MeetingService;
import com.yushou.api.modules.workitem.service.WorkItemService;
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.common.api.PageResult;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 完整应用上下文路由冒烟：验证 B3 Controller 在真实 Security/JWT/权限拦截器/幂等切面下可达
 * （Step 5 后 31 条接口均已实现）；无令牌 401、缺权限 403、写接口缺 Idempotency-Key 400。
 */
// 主线已将 Flyway 默认开启（FLYWAY_ENABLED:true），本冒烟测试不依赖数据库，显式关闭迁移避免连接本地 PG；
// 飞书回调密钥给测试占位值，避免依赖本机/CI 环境变量，使 webhook 路由断言稳定
@SpringBootTest(properties = {
        "spring.flyway.enabled=false",
        "yushou.feishu.encrypt-key=test-encrypt-key",
        "yushou.feishu.verification-token=test-verification-token",
        "yushou.feishu.webhook-consumer.enabled=false",
        "yushou.kb.reindex.enabled=false",
        "yushou.admin.crypto-key=test-admin-crypto-key-0123456789",
        "yushou.storage.sign-secret=test-sign-secret"})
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

    // dev 合入后权限校验改为经 RolePermissionProvider 实时查库（dev 之前读 JWT claims），
    // 本冒烟测试不依赖数据库，这里桩成“直接采用令牌里的 permissions”，保持原断言语义
    @MockBean
    private PermissionProvider permissionProvider;

    // Step 3 后会议纪要已为真实实现（会查询数据库），本冒烟测试不连库，桩掉 Service 验证路由与拦截链可达
    @MockBean
    private MeetingService meetingService;

    // Step 5 后任务协同已为真实实现（会查询数据库），同样桩掉 Service 验证路由与拦截链可达
    @MockBean
    private WorkItemService workItemService;

    @BeforeEach
    void stubSessionValidator() {
        when(sessionValidator.validate(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(permissionProvider.permissionsOf(any(UserPrincipal.class))).thenAnswer(invocation -> {
            UserPrincipal principal = invocation.getArgument(0);
            return principal == null ? null : principal.permissions();
        });
        when(meetingService.list(any(MeetingListQuery.class))).thenAnswer(invocation -> {
            MeetingListQuery query = invocation.getArgument(0);
            return PageResult.of(List.of(), 0, query);
        });
        when(workItemService.board(any())).thenReturn(new WorkItemBoardVO());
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
    void getMeetingsWithReadPermissionReachesController() throws Exception {
        mockMvc.perform(get("/api/meetings").header("Authorization", bearer("meeting:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.traceId").isNotEmpty())
                .andExpect(jsonPath("$.data.pageNum").value(1))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.list").isArray());
    }

    @Test
    void getWorkItemBoardWithPermissionReachesBoardHandler() throws Exception {
        mockMvc.perform(get("/api/work_items/board").header("Authorization", bearer("work_item:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.summary.total").value(0))
                .andExpect(jsonPath("$.data.columns").isArray());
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
        // Step 2 已实现 16.1 Controller：/api/webhooks/** 不走用户 JWT，缺少 X-Lark 签名头由回调控制器
        // 直接返回飞书协议 JSON 401（非 JWT 的 A0201 统一信封）
        mockMvc.perform(post("/api/webhooks/feishu/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401))
                .andExpect(jsonPath("$.msg").value("invalid timestamp"))
                .andExpect(jsonPath("$.errorCode").doesNotExist());
    }
}
