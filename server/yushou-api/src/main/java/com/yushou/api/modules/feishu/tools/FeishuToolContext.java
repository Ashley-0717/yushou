package com.yushou.api.modules.feishu.tools;

import com.yushou.api.framework.auth.UserPrincipal;

/**
 * 16.2 工具调用上下文（由 B2 工具网关注入当前用户身份 OBO、租户与调用来源）。
 *
 * <p>B3 只交付适配器与注册契约，不实现网关；网关需按此处契约组装上下文后调
 * {@link FeishuToolInvoker#invoke(String, java.util.Map, FeishuToolContext)}。</p>
 *
 * @param source          调用来源，决定 requiresConfirmation 门控
 * @param tenantId        当前租户（OBO 注入，不得由入参携带）
 * @param userId          当前用户
 * @param principal       当前用户主体（审计用，可为 null）
 * @param selfOpenId      发起人本人 open_id（系统进度通知例外校验用，可为 null）
 * @param taskId          关联任务（审计用，可为 null）
 * @param confirmationId 关联确认单（确认执行器调用时必填语义，可为 null）
 */
public record FeishuToolContext(CallSource source, long tenantId, long userId, UserPrincipal principal,
                                String selfOpenId, Long taskId, Long confirmationId) {

    /** 调用来源：智能体直调 / 确认服务执行器 / 系统进度通知（给发起人本人）。 */
    public enum CallSource {
        AGENT,
        CONFIRMATION_EXECUTOR,
        SYSTEM_NOTIFICATION
    }

    public static FeishuToolContext agent(long tenantId, long userId) {
        return new FeishuToolContext(CallSource.AGENT, tenantId, userId, null, null, null, null);
    }

    public static FeishuToolContext confirmationExecutor(long tenantId, long userId, Long confirmationId) {
        return new FeishuToolContext(CallSource.CONFIRMATION_EXECUTOR, tenantId, userId, null, null,
                null, confirmationId);
    }
}
