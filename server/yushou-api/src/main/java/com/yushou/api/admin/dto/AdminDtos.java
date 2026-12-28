package com.yushou.api.admin.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 第十五章管理后台响应对象（接口设计文档 15.1~15.9）。
 *
 * <p>ID 一律按 String 返回（雪花 ID 避免前端精度丢失）；时间按 UTC 的
 * yyyy-MM-dd HH:mm:ss 字符串返回；密钥只给掩码，敏感字段只给脱敏值。</p>
 */
public final class AdminDtos {

    private AdminDtos() {
    }

    /** 15.1 租户。 */
    @Data
    public static class TenantVO {
        private String tenantId;
        private String name;
        private String status;
        private String feishuTenantKey;
        private Integer userCount;
        /** 乐观锁版本：更新租户（PUT /api/admin/tenants/{tenantId}）时原样回传 */
        private Integer version;
        private String createdAt;
    }

    /** 15.2 用户目录项（邮箱/手机号脱敏）。 */
    @Data
    public static class AdminUserVO {
        private String userId;
        private String name;
        private String email;
        private String mobile;
        private String deptId;
        private String deptName;
        private List<String> roleCodes;
        private String status;
        /** 会话版本号：PUT /api/admin/users/{userId}/roles 需回传，角色/状态变更后递增使旧 JWT 失效 */
        private Integer sessionVersion;
        private String createdAt;
    }

    /** 15.2 扫码认领待开通申请（V1.2，不回显完整 openId）。 */
    @Data
    public static class ProvisionRequestVO {
        private String requestId;
        private String name;
        private String openIdMasked;
        private String unionIdMasked;
        private String emailMasked;
        private String tenantKey;
        private String requestedAt;
        private Integer requestCount;
        private String expireAt;
    }

    /** 15.2 部门平铺项（前端组装树）。 */
    @Data
    public static class DepartmentVO {
        private String deptId;
        private String name;
        private String parentId;
        private Integer sort;
        private String leaderId;
        private String leaderName;
        private Integer memberCount;
    }

    /** 15.2 权限目录分组。 */
    @Data
    public static class PermissionModuleVO {
        private String module;
        private String moduleName;
        private List<PermissionItemVO> permissions;
    }

    @Data
    public static class PermissionItemVO {
        private String code;
        private String name;
        private String description;
    }

    /** 15.2 组织同步任务。 */
    @Data
    public static class SyncJobVO {
        private String jobId;
        private String mode;
        private String status;
        private Map<String, Object> stats;
        private String createdAt;
    }

    /** 15.2 改角色结果。 */
    @Data
    public static class UserRoleResult {
        private String userId;
        private List<String> roleCodes;
        private Integer sessionVersion;
    }

    /** 15.3 角色。 */
    @Data
    public static class RoleVO {
        private String roleId;
        private String code;
        private String name;
        private String description;
        private Boolean systemFlag;
        private List<String> permissionCodes;
        private String dataScope;
        private List<String> deptIds;
        private Integer userCount;
        private Integer version;
        private String createdAt;
        private String updatedAt;
    }

    /** 15.4 模型配置（apiKey 只写不读）。 */
    @Data
    public static class ModelVO {
        private String modelId;
        private String name;
        private String provider;
        private String modelName;
        private String baseUrl;
        private String apiKeyMasked;
        private List<String> capabilities;
        private Integer contextWindow;
        private Integer maxOutputTokens;
        private Boolean enabled;
        private Integer version;
        private String createdAt;
        private String updatedAt;
    }

    /** 15.4 场景路由。 */
    @Data
    public static class ModelRouteVO {
        private String scene;
        private String primaryModelId;
        private String primaryModelName;
        private String fallbackModelId;
        private String fallbackModelName;
        private String temperature;
        private Integer maxTokens;
        private Integer timeoutMs;
        private Long dailyTokenLimit;
        private Long monthlyBudgetCent;
        private String currency;
        private Boolean enabled;
        private String updatedAt;
    }

    /** 15.4 模型连通性测试结果（HTTP 恒 200，失败在 success=false 中体现）。 */
    @Data
    public static class ModelTestResult {
        private Boolean success;
        private Long latencyMs;
        private String replySnippet;
        private String checkedAt;
        private String errorCode;
        private String errorMessage;
    }

    /** 15.5 Prompt 主记录。 */
    @Data
    public static class PromptVO {
        private String promptId;
        private String code;
        private String name;
        private String scene;
        private String description;
        private Integer activeVersion;
        private Integer latestVersion;
        private String updatedAt;
    }

    /** 15.5 Prompt 版本。 */
    @Data
    public static class PromptVersionVO {
        private Integer version;
        private String content;
        private List<Map<String, Object>> variables;
        private String status;
        private String changelog;
        private String createdBy;
        private String createdByName;
        private String createdAt;
        private String publishedAt;
        private String publishedBy;
        private String publishedByName;
    }

    /** 15.5 发布结果。 */
    @Data
    public static class PublicationResult {
        private String promptId;
        private Integer activeVersion;
        private String publishedAt;
    }

    /** 15.6 连接器（凭据仅掩码）。 */
    @Data
    public static class ConnectorVO {
        private String connectorId;
        private String code;
        private String name;
        private Boolean enabled;
        private Map<String, String> config;
        private Map<String, String> credentialMasked;
        private String status;
        private String lastHealthCheckAt;
        private Integer version;
    }

    /** 15.6 连接器健康检查。 */
    @Data
    public static class ConnectorTestResult {
        private Boolean success;
        private Long latencyMs;
        private String message;
        private String checkedAt;
    }

    /** 15.6 已注册工具。 */
    @Data
    public static class ToolVO {
        private String toolName;
        private String displayName;
        private String description;
        private String connectorCode;
        private String riskLevel;
        private Boolean requiresConfirmation;
        private Boolean enabled;
        private Map<String, Object> inputSchema;
        private String updatedAt;
    }

    /** 15.7 审计日志（不含提示词原文、模型原始输出、密钥与未脱敏个人信息）。 */
    @Data
    public static class AuditLogVO {
        private String auditId;
        private String traceId;
        private String taskId;
        private String tenantId;
        private String userId;
        private String userName;
        private List<String> roleCodes;
        private String actorType;
        private String action;
        private String resourceType;
        private String resourceId;
        private String result;
        private String errorCode;
        private String agentCode;
        private String toolName;
        private String paramsDigest;
        private String resultDigest;
        private String confirmUserId;
        private String confirmAt;
        private String clientIp;
        private String userAgent;
        private String occurredAt;
        private String errorMessage;
    }

    /** 15.8 评测集。 */
    @Data
    public static class EvalSetVO {
        private String evalSetId;
        private String name;
        private String scene;
        private String description;
        private Integer itemCount;
        private String createdAt;
        private String updatedAt;
    }

    /** 15.8 评测运行。 */
    @Data
    public static class EvalRunVO {
        private String runId;
        private String evalSetId;
        private String evalSetName;
        private String status;
        private Integer total;
        private Integer passed;
        private String passRate;
        private Boolean passedFlag;
        private Map<String, Object> metrics;
        private String startedAt;
        private String finishedAt;
        private List<Map<String, Object>> failureSamples;
        private String createdBy;
    }

    /** 15.8 创建评测任务：202 响应体。 */
    @Data
    public static class EvalRunCreated {
        private String runId;
        private String status;
    }

    /** 15.9 运营概览。 */
    @Data
    public static class MetricsOverviewVO {
        private String periodStart;
        private String periodEnd;
        private Long activeUsers;
        private Long totalUsers;
        private Long taskTotal;
        private String taskCompletionRate;
        private Long avgTaskElapsedMs;
        private String humanTakeoverRate;
        private Long pendingConfirmationCount;
        private List<Map<String, Object>> sceneUsage;
        private Long modelCostCent;
        private Long tokenTotal;
        private String apiSuccessRate;
        private Map<String, Object> knowledge;
    }
}
