package com.yushou.api.admin.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 第十五章管理后台请求体（接口设计文档 15.1~15.8）。
 *
 * <p>ID 按 String 传输；version 为乐观锁版本号；带 version 的写接口与
 * ⚠ 二次验证接口由 Service / Controller 分别校验。</p>
 */
public final class AdminRequests {

    private AdminRequests() {
    }

    /** 15.1 创建租户。 */
    @Data
    public static class TenantCreateRequest {
        private String name;
        private String feishuTenantKey;
        private String contactName;
        private String contactEmail;
    }

    /** 15.1 修改租户。 */
    @Data
    public static class TenantUpdateRequest {
        private String name;
        private String status;
        private Integer version;
    }

    /** 15.2 受控开通成员并绑定飞书身份（接口设计文档 V1.1）。 */
    @Data
    public static class UserProvisionRequest {
        private String name;
        private String deptId;
        private String email;
        private String openId;
        private String unionId;
        private List<String> roleIds;
    }

    /** 15.2 一键批准扫码认领申请（字段均选填，缺省沿用认领身份并仅赋 EMPLOYEE，V1.2）。 */
    @Data
    public static class ApproveProvisionRequest {
        private String deptId;
        private String email;
        private List<String> roleIds;
    }

    /** 15.2 组织同步。 */
    @Data
    public static class OrganizationSyncRequest {
        private String mode;
    }

    /** 15.2 修改用户状态。 */
    @Data
    public static class UserStatusRequest {
        private String status;
    }

    /** 15.2 全量覆盖用户角色。 */
    @Data
    public static class UserRolesRequest {
        private List<String> roleIds;
        private Integer version;
    }

    /** 15.2 新建部门（最小维护：名称必填，parentId 选填，缺省为根部门）。 */
    @Data
    public static class DepartmentCreateRequest {
        private String name;
        private String parentId;
        private Integer sort;
    }

    /** 15.2 部门改名（最小维护，不支持删除与层级调整）。 */
    @Data
    public static class DepartmentUpdateRequest {
        private String name;
    }

    /** 15.3 新建/修改角色（PUT 时 code 忽略、version 必填）。 */
    @Data
    public static class RoleUpsertRequest {
        private String code;
        private String name;
        private String description;
        private List<String> permissionCodes;
        private String dataScope;
        private List<String> deptIds;
        private Integer version;
    }

    /** 15.4 新建/修改模型（PUT 时 apiKey 留空表示不改）。 */
    @Data
    public static class ModelUpsertRequest {
        private String name;
        private String provider;
        private String modelName;
        private String baseUrl;
        private String apiKey;
        private List<String> capabilities;
        private Integer contextWindow;
        private Integer maxOutputTokens;
        private Boolean enabled;
        private Integer version;
    }

    /** 15.4 模型连通性测试。 */
    @Data
    public static class ModelTestRequest {
        private String prompt;
    }

    /** 15.4 场景路由配置。 */
    @Data
    public static class ModelRouteUpdateRequest {
        private String primaryModelId;
        private String fallbackModelId;
        private String temperature;
        private Integer maxTokens;
        private Integer timeoutMs;
        private Long dailyTokenLimit;
        private Long monthlyBudgetCent;
        private Boolean enabled;
    }

    /** 15.5 创建 Prompt 及 v1 草稿。 */
    @Data
    public static class PromptCreateRequest {
        private String code;
        private String name;
        private String scene;
        private String description;
        private String initialContent;
    }

    /** 15.5 创建新草稿版本。 */
    @Data
    public static class PromptVersionCreateRequest {
        private String content;
        private List<Map<String, Object>> variables;
        private String changelog;
        private Integer basedOnVersion;
    }

    /** 15.5 发布（evalRunId 必须通过门禁）。 */
    @Data
    public static class PromptPublishRequest {
        private String evalRunId;
        private String note;
    }

    /** 15.6 修改连接器；credential 留空字段表示不修改。 */
    @Data
    public static class ConnectorUpdateRequest {
        private Boolean enabled;
        private Map<String, String> config;
        private Map<String, String> credential;
        private Integer version;
    }

    /** 15.8 创建评测集（items 1~200）。 */
    @Data
    public static class EvalSetCreateRequest {
        private String name;
        private String scene;
        private String description;
        private List<Map<String, Object>> items;
    }

    /** 15.8 创建异步评测任务。 */
    @Data
    public static class EvalRunCreateRequest {
        private String evalSetId;
        private Map<String, Object> target;
        private String note;
    }
}
