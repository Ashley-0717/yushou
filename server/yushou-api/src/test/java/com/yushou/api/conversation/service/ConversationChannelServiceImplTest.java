package com.yushou.api.conversation.service;

import com.yushou.api.conversation.dto.ChannelBindingView;
import com.yushou.api.conversation.dto.ChannelInboundMessage;
import com.yushou.api.conversation.dto.ChannelInboundResult;
import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.service.impl.ConversationChannelServiceImpl;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConversationChannelBindingMapper;
import com.yushou.mapper.ConversationInboundDedupeMapper;
import com.yushou.mapper.ConversationMapper;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationChannelBinding;
import com.yushou.model.entity.ConversationInboundDedupe;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConversationChannelServiceImplTest {

    private ConversationService conversationService;
    private ConversationMessageService messageService;
    private ConversationMapper conversationMapper;
    private ConversationChannelBindingMapper bindingMapper;
    private ConversationInboundDedupeMapper dedupeMapper;
    private FeishuImPort feishuImPort;
    private ConversationChannelServiceImpl service;

    private final UserPrincipal user = new UserPrincipal("11", "1", "", "张三", "zhangsan@example.com",
            Set.of("EMPLOYEE"), Set.of("chat:use"), 0);
    private final ChannelInboundMessage message =
            new ChannelInboundMessage("oc_chat_1", "p2p", "om_1", "年假怎么请");

    @BeforeEach
    void setUp() {
        conversationService = mock(ConversationService.class);
        messageService = mock(ConversationMessageService.class);
        conversationMapper = mock(ConversationMapper.class);
        bindingMapper = mock(ConversationChannelBindingMapper.class);
        dedupeMapper = mock(ConversationInboundDedupeMapper.class);
        feishuImPort = mock(FeishuImPort.class);
        service = new ConversationChannelServiceImpl(conversationService, messageService,
                conversationMapper, bindingMapper, dedupeMapper, feishuImPort);
    }

    private static ConversationView view(String id) {
        return new ConversationView(id, "新对话", "", 0, "", "2026-12-29 00:00:00", "2026-12-29 00:00:00", List.of());
    }

    private void stubSendOk(String conversationId) {
        when(messageService.sendAs(any(), eq(conversationId), any()))
                .thenReturn(new SendMessageResponse("m1", "m2", "t1", "CREATED"));
    }

    @Test
    void firstInboundCreatesBindingAndConversationThenSends() {
        when(conversationService.createAs(any(), any())).thenReturn(view("9001"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9001L))).thenReturn(1);
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        stubSendOk("9001");

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isFalse();
        assertThat(result.conversationId()).isEqualTo("9001");
        verify(bindingMapper).insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9001L));
        verify(dedupeMapper).insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L));
        verify(messageService).sendAs(eq(user), eq("9001"),
                argThat(req -> "年假怎么请".equals(req.content())));
        verify(conversationMapper, never()).softDelete(anyLong(), anyLong());
    }

    @Test
    void sameUserSameChatReusesConversation() {
        ConversationChannelBinding binding = new ConversationChannelBinding();
        binding.setId(77L);
        binding.setConversationId(9001L);
        when(bindingMapper.selectByKey(1L, "FEISHU_IM", 11L, "oc_chat_1")).thenReturn(binding);
        when(conversationMapper.selectActive(9001L, 1L)).thenReturn(new Conversation());
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        stubSendOk("9001");

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.conversationId()).isEqualTo("9001");
        verify(conversationService, never()).createAs(any(), any());
        verify(bindingMapper).touch(77L, 1L);
    }

    @Test
    void differentUserSameChatCreatesOwnConversation() {
        UserPrincipal other = new UserPrincipal("22", "1", "", "李四", "lisi@example.com",
                Set.of("EMPLOYEE"), Set.of("chat:use"), 0);
        when(conversationService.createAs(any(), any())).thenReturn(view("9002"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(22L),
                eq("oc_chat_1"), eq("p2p"), eq(9002L))).thenReturn(1);
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9002L))).thenReturn(1);
        stubSendOk("9002");

        ChannelInboundResult result = service.submitInbound(other, message);

        assertThat(result.conversationId()).isEqualTo("9002");
        verify(conversationService).createAs(eq(other), any());
        verify(bindingMapper).insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(22L),
                eq("oc_chat_1"), eq("p2p"), eq(9002L));
    }

    @Test
    void deletedConversationIsRebuiltAndBindingMoved() {
        ConversationChannelBinding binding = new ConversationChannelBinding();
        binding.setId(77L);
        binding.setConversationId(9001L);
        when(bindingMapper.selectByKey(1L, "FEISHU_IM", 11L, "oc_chat_1")).thenReturn(binding);
        when(conversationMapper.selectActive(9001L, 1L)).thenReturn(null);
        when(conversationService.createAs(any(), any())).thenReturn(view("9002"));
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9002L))).thenReturn(1);
        stubSendOk("9002");

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.conversationId()).isEqualTo("9002");
        verify(bindingMapper).moveToConversation(77L, 1L, 9002L, "p2p");
        verify(messageService).sendAs(eq(user), eq("9002"), any());
    }

    @Test
    void duplicateMessageReturnsExistingWithoutSending() {
        ConversationInboundDedupe existed = new ConversationInboundDedupe();
        existed.setConversationId(9001L);
        when(dedupeMapper.selectByKey(1L, "FEISHU_IM", "om_1")).thenReturn(existed);

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isTrue();
        assertThat(result.conversationId()).isEqualTo("9001");
        verifyNoInteractions(bindingMapper, messageService, conversationService);
    }

    @Test
    void concurrentBindingInsertLossUsesWinnerConversation() {
        when(conversationService.createAs(any(), any())).thenReturn(view("9002"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9002L))).thenReturn(0);
        ConversationChannelBinding winner = new ConversationChannelBinding();
        winner.setId(78L);
        winner.setConversationId(9001L);
        when(bindingMapper.selectByKey(1L, "FEISHU_IM", 11L, "oc_chat_1")).thenReturn(null, winner);
        when(conversationMapper.selectActive(9001L, 1L)).thenReturn(new Conversation());
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        stubSendOk("9001");

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.conversationId()).isEqualTo("9001");
        verify(conversationMapper).softDelete(9002L, 1L);
        verify(bindingMapper, never()).touch(anyLong(), anyLong());
        verify(messageService).sendAs(eq(user), eq("9001"), any());
    }

    @Test
    void concurrentDedupeConflictReturnsDuplicateAndRollsBackNewConversation() {
        when(bindingMapper.selectByKey(1L, "FEISHU_IM", 11L, "oc_chat_1")).thenReturn(null);
        when(conversationService.createAs(any(), any())).thenReturn(view("9002"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9002L))).thenReturn(1);
        ConversationInboundDedupe existing = new ConversationInboundDedupe();
        existing.setConversationId(9001L);
        when(dedupeMapper.selectByKey(1L, "FEISHU_IM", "om_1")).thenReturn(null, existing);
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9002L))).thenReturn(0);

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isTrue();
        assertThat(result.conversationId()).isEqualTo("9001");
        verify(conversationMapper).softDelete(9002L, 1L);
        verify(messageService, never()).sendAs(any(), any(), any());
    }

    @Test
    void overlongTextRejectedWithA0403() {
        ChannelInboundMessage tooLong = new ChannelInboundMessage("oc_chat_1", "p2p", "om_2", "字".repeat(4001));
        assertThatThrownBy(() -> service.submitInbound(user, tooLong))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0403"));
        verifyNoInteractions(dedupeMapper, bindingMapper, conversationService, messageService);
    }

    @Test
    void blankTextAndBlankIdsRejectedWithA0401() {
        assertThatThrownBy(() -> service.submitInbound(user, new ChannelInboundMessage("oc_chat_1", "p2p", "om_1", "   ")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        assertThatThrownBy(() -> service.submitInbound(user, new ChannelInboundMessage("oc_chat_1", "p2p", " ", "你好")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        assertThatThrownBy(() -> service.submitInbound(user, new ChannelInboundMessage("", "p2p", "om_1", "你好")))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        verifyNoInteractions(dedupeMapper, bindingMapper, conversationService, messageService);
    }

    @Test
    void findBindingMapsFieldsAndReturnsEmptyWhenAbsent() {
        ConversationChannelBinding binding = new ConversationChannelBinding();
        binding.setConversationId(9001L);
        binding.setUserId(11L);
        binding.setChannel("FEISHU_IM");
        binding.setExternalChatId("oc_chat_1");
        binding.setChatType("p2p");
        when(bindingMapper.selectByConversation(1L, 9001L)).thenReturn(binding);

        Optional<ChannelBindingView> found = service.findBinding(1L, 9001L);

        assertThat(found).contains(new ChannelBindingView(9001L, 11L, "FEISHU_IM", "oc_chat_1", "p2p"));
        when(bindingMapper.selectByConversation(1L, 9999L)).thenReturn(null);
        assertThat(service.findBinding(1L, 9999L)).isEmpty();
    }

    @Test
    void nullMessageRejectedWithA0401() {
        assertThatThrownBy(() -> service.submitInbound(user, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getErrorCode()).isEqualTo("A0401"));
        verifyNoInteractions(dedupeMapper, bindingMapper, conversationService, messageService);
    }

    // ------------------------------------------------------------------ A1 澄清

    @Test
    void clarifyRepliesInFeishuAndDropsNewEmptyConversation() {
        when(conversationService.createAs(any(), any())).thenReturn(view("9001"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9001L))).thenReturn(1);
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        when(messageService.sendAs(any(), eq("9001"), any())).thenReturn(SendMessageResponse.clarification(
                "我没太确定你想办哪类事，选一个我好接着办：", List.of("KNOWLEDGE_QA", "MEETING_MINUTES")));

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isFalse();
        assertThat(result.conversationId()).isEmpty();
        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        SendTextCommand sent = captor.getValue();
        assertThat(sent.receiveIdType()).isEqualTo("chat_id");
        assertThat(sent.receiveId()).isEqualTo("oc_chat_1");
        assertThat(sent.idempotencyKey()).isEqualTo("clarify-om_1");
        assertThat(sent.text()).contains("我没太确定你想办哪类事")
                .contains("知识问答")
                .contains("会议纪要");
        // 新的空会话软删；绑定保留，下次消息走懒修复新建
        verify(conversationMapper).softDelete(9001L, 1L);
    }

    @Test
    void clarifyOnExistingConversationKeepsConversation() {
        ConversationChannelBinding binding = new ConversationChannelBinding();
        binding.setId(77L);
        binding.setConversationId(9001L);
        when(bindingMapper.selectByKey(1L, "FEISHU_IM", 11L, "oc_chat_1")).thenReturn(binding);
        when(conversationMapper.selectActive(9001L, 1L)).thenReturn(new Conversation());
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        when(messageService.sendAs(any(), eq("9001"), any()))
                .thenReturn(SendMessageResponse.clarification("", List.of("GENERAL")));

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isFalse();
        verify(conversationMapper, never()).softDelete(anyLong(), anyLong());
        ArgumentCaptor<SendTextCommand> captor = ArgumentCaptor.forClass(SendTextCommand.class);
        verify(feishuImPort).sendText(captor.capture());
        assertThat(captor.getValue().text()).contains("日常对话");
    }

    @Test
    void clarifyReplyFailureIsSwallowed() {
        when(conversationService.createAs(any(), any())).thenReturn(view("9001"));
        when(bindingMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq(11L),
                eq("oc_chat_1"), eq("p2p"), eq(9001L))).thenReturn(1);
        when(dedupeMapper.insertIfAbsent(anyLong(), eq(1L), eq("FEISHU_IM"), eq("om_1"), eq(9001L))).thenReturn(1);
        when(messageService.sendAs(any(), eq("9001"), any()))
                .thenReturn(SendMessageResponse.clarification("请说得更具体些", List.of()));
        org.mockito.Mockito.doThrow(new RuntimeException("feishu down")).when(feishuImPort).sendText(any());

        ChannelInboundResult result = service.submitInbound(user, message);

        assertThat(result.duplicate()).isFalse();
        verify(conversationMapper).softDelete(9001L, 1L);
    }
}
