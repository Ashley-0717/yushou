package com.yushou.api.modules.common.port;

/**
 * 审计日志（audit_log，B1/B2）端口：写操作、高危读、Webhook 验签摘要、外部调用回执等只追加审计。
 *
 * <p>实现方负责脱敏与持久化；调用方不得在 detail 中放密钥、JWT、完整手机号/邮箱或原文提示词。</p>
 */
public interface AuditPort {

    void record(AuditEvent event);

    /**
     * @param action       动作，如 "meeting.create"、"webhook.feishu.received"
     * @param resourceType 资源类型，如 MEETING / WORK_ITEM / WEBHOOK_EVENT
     * @param result       结果，如 SUCCESS / FAILED / DENIED
     * @param detail       脱敏后的补充摘要（可为空）
     */
    record AuditEvent(String tenantId, String actorId, String action, String resourceType,
                      String resourceId, String result, String detail) {
    }
}
