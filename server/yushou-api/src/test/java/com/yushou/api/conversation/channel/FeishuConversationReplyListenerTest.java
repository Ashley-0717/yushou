package com.yushou.api.conversation.channel;

import com.yushou.api.conversation.dto.ChannelBindingView;
import com.yushou.api.conversation.event.ConversationAnswerFinishedEvent;
import com.yushou.api.conversation.service.ConversationChannelService;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FeishuConversationReplyListenerTest {

    private final ConversationChannelService channelService = mock(ConversationChannelService.class);
    private final FeishuImPort feishuImPort = mock(FeishuImPort.class);
    private final FeishuConversationReplyListener listener = new FeishuConversationReplyListener(channelService, feishuImPort);

    private static ConversationAnswerFinishedEvent completed() {
        return new ConversationAnswerFinishedEvent(1L, 11L, 9001L, 100L, "COMPLETED",
                "年假每年 5 天。",
                List.of(Map.of("documentName", "员工手册", "pageNo", 12),
                        Map.of("documentName", "差旅制度", "pageNo", 3)),
                "STOP", "", "trace-1");
    }

    private static ConversationAnswerFinishedEvent event(String status, String content, String userTip) {
        return new ConversationAnswerFinishedEvent(1L, 11L, 9001L, 100L, status, content,
                List.of(), "STOP", userTip, "trace-1");
    }

    private static ChannelBindingView binding(long userId, String channel) {
        return new ChannelBindingView(9001L, userId, channel, "oc_chat_1", "p2p");
    }

    @Test
    void completedSendsTextWithCitations() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.of(binding(11L, "FEISHU_IM")));

        listener.onAnswerFinished(completed());

        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        SendTextCommand sent = captor.getValue();
        assertThat(sent.receiveIdType()).isEqualTo("chat_id");
        assertThat(sent.receiveId()).isEqualTo("oc_chat_1");
        assertThat(sent.idempotencyKey()).isEqualTo("reply-100");
        assertThat(sent.text()).contains("年假每年 5 天。")
                .contains("参考来源：")
                .contains("1. 《员工手册》第 12 页")
                .contains("2. 《差旅制度》第 3 页");
    }

    @Test
    void failedSendsUserTip() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.of(binding(11L, "FEISHU_IM")));

        listener.onAnswerFinished(event("FAILED", "", "回答生成失败，请稍后重试。"));
        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        assertThat(captor.getValue().text()).isEqualTo("回答生成失败，请稍后重试。");

        listener.onAnswerFinished(event("FAILED", "已生成片段", "回答生成失败，请稍后重试。"));
        ArgumentCaptor<SendTextCommand> second = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort, org.mockito.Mockito.times(2)).sendText(second.capture());
        assertThat(second.getAllValues().get(1).text()).isEqualTo("已生成片段\n\n回答生成失败，请稍后重试。");
    }

    @Test
    void ignoresNonFeishuBinding() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.of(binding(11L, "WECOM")));

        listener.onAnswerFinished(completed());

        verifyNoInteractions(feishuImPort);
    }

    @Test
    void ignoresUserMismatch() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.of(binding(22L, "FEISHU_IM")));

        listener.onAnswerFinished(completed());

        verifyNoInteractions(feishuImPort);
    }

    @Test
    void ignoresMissingBinding() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.empty());

        listener.onAnswerFinished(completed());

        verifyNoInteractions(feishuImPort);
    }

    @Test
    void ignoresOtherStatus() {
        listener.onAnswerFinished(event("CANCELLED", "x", ""));
        listener.onAnswerFinished(event("", "x", ""));

        verifyNoInteractions(channelService, feishuImPort);
    }

    @Test
    void sendFailureIsSwallowed() {
        when(channelService.findBinding(1L, 9001L)).thenReturn(Optional.of(binding(11L, "FEISHU_IM")));
        doThrow(new RuntimeException("feishu down")).when(feishuImPort).sendText(any());

        assertThatCode(() -> listener.onAnswerFinished(completed())).doesNotThrowAnyException();
    }

    @Test
    void longReplyTruncatedTo4000WithEllipsis() {
        ConversationAnswerFinishedEvent longEvent = event("COMPLETED", "字".repeat(4005), "");

        String text = FeishuConversationReplyListener.buildReplyText(longEvent);

        assertThat(text).hasSize(4001);
        assertThat(text).endsWith("…");
    }

    @Test
    void completedContentMentioningSourcesStillAppendsCitations() {
        // A3 起正文不再自带参考来源块；正文里恰好出现「参考来源」字样时仍按 citations 追加，不丢引用
        ConversationAnswerFinishedEvent a3Event = new ConversationAnswerFinishedEvent(1L, 11L, 9001L, 100L,
                "COMPLETED", "回答里提到参考来源的展示方式。",
                List.of(Map.of("documentName", "员工手册", "pageNo", 12)), "STOP", "", "trace-1");

        String text = FeishuConversationReplyListener.buildReplyText(a3Event);

        assertThat(text).contains("回答里提到参考来源的展示方式。");
        assertThat(text).contains("参考来源：");
        assertThat(text).contains("1. 《员工手册》第 12 页");
    }

    @Test
    void buildReplyTextCompletedWithoutCitations() {
        assertThat(FeishuConversationReplyListener.buildReplyText(event("COMPLETED", "正文", "")))
                .isEqualTo("正文");
        assertThat(FeishuConversationReplyListener.buildReplyText(event("COMPLETED", "", "")))
                .isEmpty();
    }
}
