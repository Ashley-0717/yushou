package com.yushou.api.conversation.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 同步发布问答终态事件：任何监听器异常（含飞书发送失败）在此吞掉记 WARN，保证不影响回答主流程。
 */
@Component
public class ConversationAnswerEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(ConversationAnswerEventPublisher.class);

    private final ApplicationEventPublisher publisher;

    public ConversationAnswerEventPublisher(ApplicationEventPublisher publisher) {
        this.publisher = publisher;
    }

    public void publish(ConversationAnswerFinishedEvent event) {
        if (event == null) {
            return;
        }
        try {
            publisher.publishEvent(event);
        } catch (Exception e) {
            log.warn("publish conversation answer event failed, messageId={}", event.assistantMessageId(), e);
        }
    }
}
