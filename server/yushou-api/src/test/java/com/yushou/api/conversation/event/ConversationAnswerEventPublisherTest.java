package com.yushou.api.conversation.event;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ConversationAnswerEventPublisherTest {

    private final ApplicationEventPublisher publisher = mock(ApplicationEventPublisher.class);
    private final ConversationAnswerEventPublisher eventPublisher = new ConversationAnswerEventPublisher(publisher);

    private static ConversationAnswerFinishedEvent event() {
        return new ConversationAnswerFinishedEvent(1L, 11L, 9001L, 100L, "COMPLETED",
                "年假每年 5 天。", List.of(), "STOP", "", "trace-1");
    }

    @Test
    void publishesEventToApplicationPublisher() {
        ConversationAnswerFinishedEvent event = event();
        eventPublisher.publish(event);
        verify(publisher).publishEvent(event);
    }

    @Test
    void listenerExceptionIsSwallowed() {
        doThrow(new IllegalStateException("boom")).when(publisher).publishEvent(any(Object.class));
        assertThatCode(() -> eventPublisher.publish(event())).doesNotThrowAnyException();
        verify(publisher).publishEvent(any(Object.class));
    }

    @Test
    void nullEventIgnored() {
        eventPublisher.publish(null);
        verifyNoInteractions(publisher);
    }
}
