package com.yushou.api.admin.controller;

import com.yushou.api.admin.dto.AdminDtos;
import com.yushou.api.admin.service.AdminAuditService;
import com.yushou.api.admin.service.AdminConnectorService;
import com.yushou.api.admin.service.AdminEvalService;
import com.yushou.api.admin.service.AdminMetricsService;
import com.yushou.api.admin.service.AdminModelService;
import com.yushou.api.admin.service.AdminPromptService;
import com.yushou.api.admin.service.AdminRoleService;
import com.yushou.api.admin.service.AdminTenantService;
import com.yushou.api.admin.service.AdminUserService;
import com.yushou.api.admin.support.ReauthGuard;
import com.yushou.api.auth.service.TokenService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.config.GlobalExceptionHandler;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 第十五章 38 端点的路由与统一信封/二次验证契约回归（接口设计文档 V1.2）。 */
class AdminEndpointContractTest {

    private static final String REAUTH = "X-Reauth-Token";
    private static final String TOKEN = "reauth-verify-token";

    private AdminTenantService tenantService;
    private AdminUserService userService;
    private AdminRoleService roleService;
    private AdminModelService modelService;
    private AdminPromptService promptService;
    private AdminConnectorService connectorService;
    private AdminAuditService auditService;
    private AdminEvalService evalService;
    private AdminMetricsService metricsService;
    private TokenService tokenService;

    private MockMvc tenants;
    private MockMvc users;
    private MockMvc roles;
    private MockMvc models;
    private MockMvc prompts;
    private MockMvc connectors;
    private MockMvc auditLogs;
    private MockMvc evals;
    private MockMvc metrics;

    @BeforeEach
    void setUp() {
        tenantService = mock(AdminTenantService.class);
        userService = mock(AdminUserService.class);
        roleService = mock(AdminRoleService.class);
        modelService = mock(AdminModelService.class);
        promptService = mock(AdminPromptService.class);
        connectorService = mock(AdminConnectorService.class);
        auditService = mock(AdminAuditService.class);
        evalService = mock(AdminEvalService.class);
        metricsService = mock(AdminMetricsService.class);
        tokenService = mock(TokenService.class);
        // 真实 ReauthGuard：只认当前用户 Redis 中存在的 TOKEN（契约测试用 mock TokenService 放行）
        when(tokenService.consumeReauthToken(anyLong(), eq(TOKEN))).thenReturn(true);
        ReauthGuard guard = new ReauthGuard(tokenService);
        AuthContext.set(new UserPrincipal("1001", "100100", "", "管理员", "", null, null, 0));
        tenants = mvc(new AdminTenantController(tenantService, guard));
        users = mvc(new AdminUserController(userService, guard));
        roles = mvc(new AdminRoleController(roleService, guard));
        models = mvc(new AdminModelController(modelService, guard));
        prompts = mvc(new AdminPromptController(promptService, guard));
        connectors = mvc(new AdminConnectorController(connectorService, guard));
        auditLogs = mvc(new AdminAuditController(auditService));
        evals = mvc(new AdminEvalController(evalService));
        metrics = mvc(new AdminMetricsController(metricsService));

        when(tenantService.list(any(), any(), any())).thenReturn(PageResult.empty(new PageQuery()));
        when(userService.users(any(), any(), any(), any())).thenReturn(PageResult.empty(new PageQuery()));
        when(auditService.query(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PageResult.empty(new PageQuery()));
        when(evalService.sets(any(), any(), any())).thenReturn(PageResult.empty(new PageQuery()));
        when(userService.departments(any(), any())).thenReturn(List.of());
        when(userService.permissions()).thenReturn(List.of());
        when(roleService.list(any())).thenReturn(List.of());
        when(modelService.list(any(), any())).thenReturn(List.of());
        when(modelService.routes()).thenReturn(List.of());
        when(promptService.list(any(), any(), any())).thenReturn(PageResult.empty(new PageQuery()));
        when(promptService.versions(any(), any())).thenReturn(List.of());
        when(connectorService.list()).thenReturn(List.of());
        when(connectorService.tools(any(), any())).thenReturn(List.of());
        when(metricsService.overview(any(), any())).thenReturn(new AdminDtos.MetricsOverviewVO());
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private MockMvc mvc(Object controller) {
        return MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static String json() {
        return "{}";
    }

    @Test
    void tenantEndpointsAndReauth() throws Exception {
        tenants.perform(get("/api/admin/tenants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.list").isArray());
        tenants.perform(post("/api/admin/tenants").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0340"));
        AdminDtos.TenantVO vo = new AdminDtos.TenantVO();
        vo.setTenantId("1001");
        vo.setStatus("ACTIVE");
        when(tenantService.create(any())).thenReturn(vo);
        tenants.perform(post("/api/admin/tenants").header(REAUTH, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("1001"));
        tenants.perform(put("/api/admin/tenants/1001")
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("A0340"));
    }

    @Test
    void userAndPermissionEndpoints() throws Exception {
        users.perform(post("/api/admin/users").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        AdminDtos.AdminUserVO provisioned = new AdminDtos.AdminUserVO();
        provisioned.setUserId("2002");
        provisioned.setName("李艳雪");
        provisioned.setRoleCodes(List.of("EMPLOYEE"));
        when(userService.provision(any())).thenReturn(provisioned);
        users.perform(post("/api/admin/users").header(REAUTH, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("2002"))
                .andExpect(jsonPath("$.data.roleCodes[0]").value("EMPLOYEE"));
        users.perform(get("/api/admin/provision_requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
        users.perform(post("/api/admin/provision_requests/req-1/approve")
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        AdminDtos.AdminUserVO approved = new AdminDtos.AdminUserVO();
        approved.setUserId("2003");
        approved.setName("李艳雪");
        when(userService.approveProvisionRequest(eq("req-1"), any())).thenReturn(approved);
        users.perform(post("/api/admin/provision_requests/req-1/approve").header(REAUTH, TOKEN)
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value("2003"));
        users.perform(post("/api/admin/organization_syncs").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        users.perform(get("/api/admin/departments"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        users.perform(post("/api/admin/departments").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        users.perform(put("/api/admin/departments/1").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        users.perform(get("/api/admin/users"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.list").isArray());
        users.perform(put("/api/admin/users/1/status").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        users.perform(put("/api/admin/users/1/roles").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        users.perform(get("/api/admin/permissions"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void roleEndpointsAndEmptyDeleteData() throws Exception {
        roles.perform(get("/api/admin/roles"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        roles.perform(post("/api/admin/roles").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        roles.perform(put("/api/admin/roles/1").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        roles.perform(delete("/api/admin/roles/1").header(REAUTH, TOKEN))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isMap());
    }

    @Test
    void modelAndRouteEndpoints() throws Exception {
        models.perform(get("/api/admin/models"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        models.perform(get("/api/admin/model_routes"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        models.perform(post("/api/admin/models").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        models.perform(put("/api/admin/models/1").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        models.perform(post("/api/admin/models/1/tests").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        models.perform(put("/api/admin/model_routes/KNOWLEDGE_QA")
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
    }

    @Test
    void promptEndpointsAndPublicationGateHeader() throws Exception {
        prompts.perform(get("/api/admin/prompts"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.list").isArray());
        prompts.perform(post("/api/admin/prompts").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        prompts.perform(get("/api/admin/prompts/1/versions"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        prompts.perform(post("/api/admin/prompts/1/versions").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        prompts.perform(post("/api/admin/prompts/1/versions/2/publications")
                        .contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
    }

    @Test
    void connectorAndToolEndpoints() throws Exception {
        connectors.perform(get("/api/admin/connectors"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        connectors.perform(get("/api/admin/tools"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").isArray());
        connectors.perform(put("/api/admin/connectors/1").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
        connectors.perform(post("/api/admin/connectors/1/tests"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("A0340"));
    }

    @Test
    void auditEndpoints() throws Exception {
        auditLogs.perform(get("/api/admin/audit_logs"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.list").isArray());
        auditLogs.perform(get("/api/admin/audit_logs/1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
    }

    @Test
    void evalEndpointsWith202() throws Exception {
        evals.perform(get("/api/admin/eval_sets"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.list").isArray());
        evals.perform(post("/api/admin/eval_sets").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
        AdminDtos.EvalRunCreated created = new AdminDtos.EvalRunCreated();
        created.setRunId("9001");
        created.setStatus("PENDING");
        when(evalService.createRun(any())).thenReturn(created);
        evals.perform(post("/api/admin/eval_runs").contentType(MediaType.APPLICATION_JSON).content(json()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.errorCode").value("00000"))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        evals.perform(get("/api/admin/eval_runs/9001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
    }

    @Test
    void metricsOverviewEndpoint() throws Exception {
        metrics.perform(get("/api/admin/metrics/overview").param("period", "30d"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value("00000"));
    }
}
