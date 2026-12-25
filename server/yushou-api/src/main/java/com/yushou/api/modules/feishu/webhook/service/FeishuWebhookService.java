package com.yushou.api.modules.feishu.webhook.service;

import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;

/**
 * 16.1 飞书事件订阅与卡片回调统一入口服务。
 */
public interface FeishuWebhookService {

    /**
     * 处理一次飞书回调请求：验签 → 300s 时间窗 → 解密 → 解析 → url_verification / 事件判重落库入队。
     *
     * @param timestamp {@code X-Lark-Request-Timestamp}
     * @param nonce     {@code X-Lark-Request-Nonce}
     * @param signature {@code X-Lark-Signature}
     * @param rawBody   原始请求体（验签必须使用解密前的原文）
     * @return HTTP 状态与直接响应体（不套统一响应信封）
     */
    FeishuWebhookResult handle(String timestamp, String nonce, String signature, String rawBody);
}
