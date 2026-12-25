package com.yushou.api.modules.feishu.tools;

/**
 * 16.2 工具注册契约（对应 {@code tool_registry} 字典的字段与网关注册格式）。
 *
 * @param name                    工具名（小写下划线）
 * @param displayName             展示名
 * @param description             用途说明
 * @param riskLevel               READ / WRITE_SENSITIVE（与 tool_registry.risk_level CHECK 一致）
 * @param requiresConfirmation   true 时禁止智能体直调，仅确认执行器（或系统进度通知给发起人本人）可调用
 * @param enabled                 V1.0 是否注册给网关；false 为 V1.1 契约占位（适配器可已实现但不暴露）
 * @param selfNotificationAllowed 写工具中「系统进度通知给发起人本人」例外（仅 feishu_im_send_card）
 * @param inputSchema              JSON Schema 字符串（工具网关与入参校验共用）
 */
public record FeishuToolDefinition(String name, String displayName, String description,
                                   String riskLevel, boolean requiresConfirmation, boolean enabled,
                                   boolean selfNotificationAllowed, String inputSchema) {

    public static final String RISK_READ = "READ";
    public static final String RISK_WRITE = "WRITE_SENSITIVE";

    public boolean isWrite() {
        return RISK_WRITE.equals(riskLevel);
    }

    /** 仅幂等读允许重试（指数退避 + 抖动）。 */
    public boolean retryable() {
        return RISK_READ.equals(riskLevel) && enabled;
    }

    /** 16.2 默认超时：读 5s / 写 10s。 */
    public long defaultTimeoutMs() {
        return isWrite() ? 10_000L : 5_000L;
    }
}
