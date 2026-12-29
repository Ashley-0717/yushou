package com.yushou.api.conversation.channel;

import com.yushou.api.conversation.dto.ChannelInboundResult;
import com.yushou.api.conversation.service.ConversationChannelService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.common.port.ConversationEntryPort.ConversationMessage;
import com.yushou.api.modules.common.port.ConversationEntryPort.SubmitResult;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RealConversationEntryPortTest {

    private UserPrincipalFactory principalFactory;
    private ConversationChannelService channelService;
    private FeishuImPort feishuImPort;
    private RealConversationEntryPort port;

    private final UserPrincipal user = new UserPrincipal("11", "1", "", "张三", "zhangsan@example.com",
            Set.of("EMPLOYEE"), Set.of(), 0);
    private final ConversationMessage message = new ConversationMessage(
            "1", "11", "oc_chat_1", "p2p", "om_1", "text", "年假怎么请");

    @BeforeEach
    void setUp() {
        principalFactory = mock(UserPrincipalFactory.class);
        channelService = mock(ConversationChannelService.class);
        feishuImPort = mock(FeishuImPort.class);
        port = new RealConversationEntryPort(principalFactory, channelService, feishuImPort);
    }

    @Test
    void activeUserSubmitsToChannelService() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.of(user));
        when(channelService.submitInbound(eq(user), any())).thenReturn(new ChannelInboundResult("9001", false));

        SubmitResult result = port.submit(message);

        assertThat(result.accepted()).isTrue();
        assertThat(result.conversationId()).isEqualTo("9001");
        verify(channelService).submitInbound(eq(user), argThat(m ->
                "om_1".equals(m.externalMessageId()) && "年假怎么请".equals(m.text())
                        && "oc_chat_1".equals(m.externalChatId()) && "p2p".equals(m.chatType())));
        verify(feishuImPort, never()).sendText(any());
    }

    @Test
    void inactiveUserReceivesGuideAndIsAccepted() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.empty());

        SubmitResult result = port.submit(message);

        assertThat(result.accepted()).isTrue();
        verify(feishuImPort).sendText(new SendTextCommand("chat_id", "oc_chat_1",
                RealConversationEntryPort.INACTIVE_TEXT, "guide-inactive-om_1"));
        verifyNoInteractions(channelService);
    }

    @Test
    void overlongTextReceivesGuideWithoutCreatingConversation() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.of(user));
        ConversationMessage tooLong = new ConversationMessage(
                "1", "11", "oc_chat_1", "p2p", "om_9", "text", "字".repeat(4001));

        SubmitResult result = port.submit(tooLong);

        assertThat(result.accepted()).isTrue();
        verify(feishuImPort).sendText(new SendTextCommand("chat_id", "oc_chat_1",
                RealConversationEntryPort.TOO_LONG_TEXT, "guide-toolong-om_9"));
        verifyNoInteractions(channelService);
    }

    @Test
    void duplicateResultStillAcceptedWithConversationId() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.of(user));
        when(channelService.submitInbound(eq(user), any())).thenReturn(new ChannelInboundResult("9001", true));

        SubmitResult result = port.submit(message);

        assertThat(result.accepted()).isTrue();
        assertThat(result.conversationId()).isEqualTo("9001");
        verify(feishuImPort, never()).sendText(any());
    }

    @Test
    void invalidIdsReturnRejectedWithoutInteractions() {
        ConversationMessage bad = new ConversationMessage(
                "abc", "11", "oc_chat_1", "p2p", "om_1", "text", "年假怎么请");

        SubmitResult result = port.submit(bad);

        assertThat(result.accepted()).isFalse();
        verifyNoInteractions(principalFactory, channelService, feishuImPort);
    }

    @Test
    void bizExceptionFromChannelServicePropagates() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.of(user));
        when(channelService.submitInbound(eq(user), any()))
                .thenThrow(new BizException(ErrorCode.INTERNAL_ERROR, "db down"));

        assertThatThrownBy(() -> port.submit(message))
                .isInstanceOf(BizException.class);
    }

    @Test
    void guideSendFailureStillReturnsAccepted() {
        when(principalFactory.findActive(1L, 11L)).thenReturn(Optional.empty());
        doThrow(new RuntimeException("feishu down")).when(feishuImPort).sendText(any());

        SubmitResult result = port.submit(message);

        assertThat(result.accepted()).isTrue();
        verify(feishuImPort).sendText(any());
    }

    @Test
    void blankTextIgnoredWithoutCallingService() {
        ConversationMessage blank = new ConversationMessage(
                "1", "11", "oc_chat_1", "p2p", "om_1", "text", "   ");

        SubmitResult result = port.submit(blank);

        assertThat(result.accepted()).isTrue();
        verifyNoInteractions(principalFactory, channelService, feishuImPort);
    }
}
