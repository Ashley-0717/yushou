package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.WebhookEvent;
import com.yushou.model.enums.WebhookEventStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 6.4 Webhook 事件分发器：按 {@code event_type} 路由到对应处理器并记录审计摘要。
 *
 * <p>事件类型：{@code im.message.receive_v1}（机器人消息）、{@code card.action.trigger}（卡片回调，
 * 正常由回调线程同步应答，流内出现时同样处理，依赖确认单 version 幂等）、通讯录变更事件；
 * 其余事件（日历变更等）V1.0 忽略并记日志，返回 IGNORED。</p>
 */
@Component
public class FeishuWebhookEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(FeishuWebhookEventProcessor.class);

    public static final String EVENT_IM_MESSAGE = "im.message.receive_v1";
    public static final String EVENT_CARD_ACTION = "card.action.trigger";

    private final ImMessageHandler imMessageHandler;
    private final CardActionHandler cardActionHandler;
    private final ContactChangeHandler contactChangeHandler;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    public FeishuWebhookEventProcessor(ImMessageHandler imMessageHandler,
                                       CardActionHandler cardActionHandler,
                                       ContactChangeHandler contactChangeHandler,
                                       AuditService auditService,
                                       ObjectMapper objectMapper) {
        this.imMessageHandler = imMessageHandler;
        this.cardActionHandler = cardActionHandler;
        this.contactChangeHandler = contactChangeHandler;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    /**
     * 处理一条 webhook_event 记录；系统级异常向上抛出由消费者记录失败并重试。
     */
    public WebhookHandleResult process(WebhookEvent event) {
        JsonNode root = parsePayload(event);
        String eventType = event.getEventType() == null ? "" : event.getEventType();
        WebhookHandleResult result;
        if (EVENT_IM_MESSAGE.equals(eventType)) {
            result = imMessageHandler.handle(event, root);
        } else if (EVENT_CARD_ACTION.equals(eventType)) {
            CardActionResult cardResult = cardActionHandler.handle(event, root);
            result = cardResult.success()
                    ? WebhookHandleResult.processed(cardResult.detail())
                    : WebhookHandleResult.processed("card action rejected: " + cardResult.detail());
        } else if (contactChangeHandler.supports(eventType)) {
            result = contactChangeHandler.handle(event, root);
        } else {
            log.info("feishu webhook event ignored: eventType={}, eventId={}", eventType, event.getEventId());
            result = WebhookHandleResult.ignored("unsupported event_type: " + eventType);
        }
        audit(event, eventType, result);
        return result;
    }

    private JsonNode parsePayload(WebhookEvent event) {
        String payload = event.getPayload();
        if (payload == null || payload.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(payload);
        } catch (Exception e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "webhook payload is not valid json");
        }
    }

    private void audit(WebhookEvent event, String eventType, WebhookHandleResult result) {
        try {
            long tenantId = event.getTenantId() == null ? 0L : event.getTenantId();
            boolean success = result.status() == WebhookEventStatus.PROCESSED;
            auditService.recordOutcome(null, tenantId, 0L, "webhook.feishu." + eventType, "WEBHOOK_EVENT",
                    event.getEventId(), result.status().name() + ":" + result.detail(), success,
                    success ? "" : "", success ? "" : result.detail(), null, null, null);
        } catch (RuntimeException e) {
            log.warn("webhook event audit failed: eventId={}, error={}", event.getEventId(),
                    e.getClass().getSimpleName());
        }
    }
}
