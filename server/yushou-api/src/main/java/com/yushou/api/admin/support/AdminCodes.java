package com.yushou.api.admin.support;

import java.util.Set;

/** 第十五章权限码与受控枚举常量（接口文档 2.8、15.x）。 */
public final class AdminCodes {

    private AdminCodes() {
    }

    public static final String TENANT_READ = "admin:tenant:read";
    public static final String TENANT_WRITE = "admin:tenant:write";
    public static final String USER_READ = "admin:user:read";
    public static final String USER_WRITE = "admin:user:write";
    public static final String ROLE_MANAGE = "admin:role:manage";
    public static final String MODEL_MANAGE = "admin:model:manage";
    public static final String PROMPT_MANAGE = "admin:prompt:manage";
    public static final String CONNECTOR_MANAGE = "admin:connector:manage";
    public static final String AUDIT_READ = "admin:audit:read";
    public static final String EVAL_MANAGE = "admin:eval:manage";
    public static final String METRICS_READ = "admin:metrics:read";

    public static final Set<String> TENANT_STATUS = Set.of("ACTIVE", "SUSPENDED", "CLOSED");
    public static final Set<String> USER_STATUS = Set.of("ACTIVE", "DISABLED", "LEFT");
    public static final Set<String> DATA_SCOPES = Set.of("SELF", "DEPT", "CUSTOM_DEPT", "ALL");
    public static final Set<String> PROVIDERS = Set.of("DEEPSEEK", "QWEN", "ZHIPU", "PRIVATE_OPENAI_COMPAT");
    public static final Set<String> CAPABILITIES = Set.of("CHAT", "EMBEDDING", "ASR", "OCR", "RERANK");
    public static final Set<String> PROMPT_VERSION_STATUS = Set.of("DRAFT", "PUBLISHED", "ARCHIVED");
    public static final Set<String> CONNECTOR_STATUS = Set.of("HEALTHY", "DEGRADED", "DISABLED");
    public static final Set<String> EVAL_RUN_STATUS = Set.of("PENDING", "RUNNING", "SUCCEEDED", "FAILED");
    public static final Set<String> SYNC_MODES = Set.of("INCREMENTAL", "FULL");
    public static final Set<String> AUDIT_RESULTS = Set.of("SUCCESS", "FAILED");
    public static final Set<String> AUDIT_ACTOR_TYPES = Set.of("USER", "AGENT_ON_BEHALF", "SERVICE");

    /** 15.7 审计查询允许排序字段（接口文档 2.6 白名单）。 */
    public static final Set<String> AUDIT_SORT_FIELDS = Set.of("occurredAt", "createdAt");

    /** 角色 code 约束：^[A-Z][A-Z0-9_]{1,31}$。 */
    public static boolean isValidRoleCode(String code) {
        return code != null && code.matches("^[A-Z][A-Z0-9_]{1,31}$");
    }

    /** Prompt code 约束：^[a-z][a-z0-9_]{2,63}$。 */
    public static boolean isValidPromptCode(String code) {
        return code != null && code.matches("^[a-z][a-z0-9_]{2,63}$");
    }
}
