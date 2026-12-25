package com.yushou.api.modules.feishu.webhook.consumer;

import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;

/**
 * 16.1 卡片回调处理结果：同步返回给飞书的应答（toast）与是否业务成功。
 *
 * <p>业务失败（未开通、过期、越权、版本冲突等）通过 {@code success=false} 表达并正常返回 warning/error toast；
 * 系统级异常（数据库/网络不可用）由处理器抛出运行时异常，由调用方标记 webhook_event FAILED 并进入重试。</p>
 *
 * @param response 同步应答（toast JSON，HTTP 200）
 * @param success  业务是否成功
 * @param detail   脱敏处理摘要（写 webhook_event.error_message 与审计摘要）
 */
public record CardActionResult(FeishuWebhookResult response, boolean success, String detail) {
}
