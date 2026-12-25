package com.yushou.api.modules.feishu.webhook.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.modules.feishu.webhook.FeishuWebhookResult;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.WebhookEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 6.4 Webhook 事件分发器单测：按 event_type 路由、未知事件 IGNORED、审计摘要、非法 payload 抛 A0402。
 */
class FeishuWebhookEventProcessorTest {

    private ImMessageHandler imMessageHandler;
    private CardActionHandler cardActionHandler;
    private ContactChangeHandler contactChangeHandler;
    private AuditService auditService;
    private FeishuWebhookEventProcessor processor;

    @BeforeEach
    void setUp() {
        imMessageHandler = mock(ImMessageHandler.class);
        cardActionHandler = mock(CardActionHandler.class);
        contactChangeHandler = mock(ContactChangeHandler.class);
        auditService = mock(AuditService.class);
        processor = new FeishuWebhookEventProcessor(imMessageHandler, cardActionHandler,
                contactChangeHandler, auditService, new ObjectMapper());
    }

    private WebhookEvent event(String eventType, String payload) {
        WebhookEvent event = new WebhookEvent();
        event.setId(9300L);
        event.setEventId("fc_proc");
        event.setEventType(eventType);
        event.setPayload(payload);
        event.setTenantId(100L);
        return event;
    }

    @Test
    void imMessageEventIsRoutedToImHandlerAndAudited() {
        WebhookEvent event = event("im.message.receive_v1", "{\"event\":{}}");
        when(imMessageHandler.handle(eq(event), any())).thenReturn(WebhookHandleResult.processed("submitted to conversation entry"));

        WebhookHandleResult result = processor.process(event);

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(imMessageHandler).handle(eq(event), any());
        verify(auditService).recordOutcome(any(), eq(100L), eq(0L), eq("webhook.feishu.im.message.receive_v1"),
                eq("WEBHOOK_EVENT"), eq("fc_proc"), eq("PROCESSED:submitted to conversation entry"),
                eq(true), eq(""), eq(""), any(), any(), any());
        verifyNoInteractions(cardActionHandler, contactChangeHandler);
    }

    @Test
    void cardActionEventIsRoutedToCardHandler() {
        WebhookEvent event = event("card.action.trigger", "{\"event\":{}}");
        when(cardActionHandler.handle(eq(event), any()))
                .thenReturn(new CardActionResult(FeishuWebhookResult.toast("success", "已确认，正在处理"),
                        true, "decision APPROVE accepted"));

        WebhookHandleResult result = processor.process(event);

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        assertThat(result.detail()).contains("decision APPROVE accepted");
        verify(cardActionHandler).handle(eq(event), any());
        verifyNoInteractions(imMessageHandler, contactChangeHandler);
    }

    @Test
    void rejectedCardActionIsRecordedAsProcessedWithDetail() {
        WebhookEvent event = event("card.action.trigger", "{\"event\":{}}");
        when(cardActionHandler.handle(eq(event), any()))
                .thenReturn(new CardActionResult(FeishuWebhookResult.toast("warning", "已过期"),
                        false, "A0430:confirmation has expired"));

        WebhookHandleResult result = processor.process(event);

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        assertThat(result.detail()).contains("card action rejected").contains("A0430");
    }

    @Test
    void contactEventIsRoutedToContactHandler() {
        WebhookEvent event = event("contact.user.deleted_v3", "{\"event\":{}}");
        when(contactChangeHandler.supports("contact.user.deleted_v3")).thenReturn(true);
        when(contactChangeHandler.handle(eq(event), any())).thenReturn(WebhookHandleResult.processed("affected=1"));

        WebhookHandleResult result = processor.process(event);

        assertThat(result.status().name()).isEqualTo("PROCESSED");
        verify(contactChangeHandler).handle(eq(event), any());
    }

    @Test
    void unsupportedEventTypeIsIgnoredAndAudited() {
        WebhookEvent event = event("calendar.event.changed_v1", "{\"event\":{}}");
        when(contactChangeHandler.supports("calendar.event.changed_v1")).thenReturn(false);

        WebhookHandleResult result = processor.process(event);

        assertThat(result.status().name()).isEqualTo("IGNORED");
        assertThat(result.detail()).contains("unsupported event_type");
        verify(auditService).recordOutcome(any(), eq(100L), eq(0L), eq("webhook.feishu.calendar.event.changed_v1"),
                eq("WEBHOOK_EVENT"), eq("fc_proc"), any(), eq(false), eq(""), any(), any(), any(), any());
        verifyNoInteractions(imMessageHandler, cardActionHandler);
    }

    @Test
    void invalidJsonPayloadThrowsParamInvalid() {
        WebhookEvent event = event("im.message.receive_v1", "{not-json");

        assertThatThrownBy(() -> processor.process(event))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
        verifyNoInteractions(imMessageHandler, cardActionHandler, auditService);
    }
}
