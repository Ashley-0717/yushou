package com.yushou.api.modules.feishu.webhook.consumer;

import com.yushou.model.enums.WebhookEventStatus;

/**
 * 6.4 Webhook 事件消费结果：终态（PROCESSED / IGNORED）与脱敏摘要（写 webhook_event.error_message / 审计摘要）。
 *
 * @param status 终态：PROCESSED（已处理）/ IGNORED（按规则忽略）
 * @param detail 处理摘要（不包含密钥、完整消息原文或用户隐私）
 */
public record WebhookHandleResult(WebhookEventStatus status, String detail) {

    public static WebhookHandleResult processed(String detail) {
        return new WebhookHandleResult(WebhookEventStatus.PROCESSED, detail == null ? "" : detail);
    }

    public static WebhookHandleResult ignored(String detail) {
        return new WebhookHandleResult(WebhookEventStatus.IGNORED, detail == null ? "" : detail);
    }
}
