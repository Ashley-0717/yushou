package com.yushou.api.conversation.service.impl;

import com.yushou.api.conversation.dto.ChannelBindingView;
import com.yushou.api.conversation.dto.ChannelInboundMessage;
import com.yushou.api.conversation.dto.ChannelInboundResult;
import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.CreateConversationRequest;
import com.yushou.api.conversation.dto.SendMessageRequest;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.service.ConversationChannelService;
import com.yushou.api.conversation.service.ConversationMessageService;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.modules.feishu.port.FeishuImPort;
import com.yushou.api.modules.feishu.port.FeishuImPort.SendTextCommand;
import com.yushou.api.supervisor.SupervisorScenes;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.ConversationChannelBindingMapper;
import com.yushou.mapper.ConversationInboundDedupeMapper;
import com.yushou.mapper.ConversationMapper;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationChannelBinding;
import com.yushou.model.entity.ConversationInboundDedupe;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * 通道编排实现（C1a）：同租户×通道×用户×外部会话 → 一条会话（按人各自一条）；
 * 同外部消息 ID 只处理一次；会话被用户删除时懒建新会话并改指绑定。
 */
@Service
public class ConversationChannelServiceImpl implements ConversationChannelService {

    private static final Logger log = LoggerFactory.getLogger(ConversationChannelServiceImpl.class);

    /** 飞书 IM 通道编码（与 conversation_channel_binding.channel 一致） */
    public static final String CHANNEL_FEISHU_IM = "FEISHU_IM";
    private static final int MAX_TEXT_CHARS = 4000;
    /** A1 总调度拿不准且未给出澄清文案时的兜底提示 */
    private static final String CLARIFY_FALLBACK_TEXT = "我没太确定你想办哪类事，能把话说得更具体一点吗？";

    private final ConversationService conversationService;
    private final ConversationMessageService messageService;
    private final ConversationMapper conversationMapper;
    private final ConversationChannelBindingMapper bindingMapper;
    private final ConversationInboundDedupeMapper dedupeMapper;
    private final FeishuImPort feishuImPort;

    public ConversationChannelServiceImpl(ConversationService conversationService,
                                          ConversationMessageService messageService,
                                          ConversationMapper conversationMapper,
                                          ConversationChannelBindingMapper bindingMapper,
                                          ConversationInboundDedupeMapper dedupeMapper,
                                          FeishuImPort feishuImPort) {
        this.conversationService = conversationService;
        this.messageService = messageService;
        this.conversationMapper = conversationMapper;
        this.bindingMapper = bindingMapper;
        this.dedupeMapper = dedupeMapper;
        this.feishuImPort = feishuImPort;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ChannelInboundResult submitInbound(UserPrincipal user, ChannelInboundMessage message) {
        if (user == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "user is required");
        }
        if (message == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "message is required");
        }
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        String chatId = trimToEmpty(message.externalChatId());
        String messageId = trimToEmpty(message.externalMessageId());
        String chatType = trimToEmpty(message.chatType());
        String text = message.text() == null ? "" : message.text().trim();
        if (chatId.isEmpty() || messageId.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "externalChatId and externalMessageId are required");
        }
        if (text.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "text is required");
        }
        if (text.length() > MAX_TEXT_CHARS) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "text must be at most 4000 characters");
        }

        // 1) 去重预检：已处理过的消息直接返回，不建会话不落库
        ConversationInboundDedupe existed = dedupeMapper.selectByKey(tenantId, CHANNEL_FEISHU_IM, messageId);
        if (existed != null) {
            return new ChannelInboundResult(String.valueOf(existed.getConversationId()), true);
        }

        // 2) 取/建绑定与会话
        ConversationChannelBinding binding = bindingMapper.selectByKey(tenantId, CHANNEL_FEISHU_IM, userId, chatId);
        long conversationId;
        Long createdConversationId = null;
        if (binding == null) {
            conversationId = createConversation(user, chatType, text);
            createdConversationId = conversationId;
            long bindingId = SnowflakeIdGenerator.nextId();
            int inserted = bindingMapper.insertIfAbsent(bindingId, tenantId, CHANNEL_FEISHU_IM, userId,
                    chatId, chatType, conversationId);
            if (inserted == 0) {
                // 并发首次绑定：他人先写入 → 回读赢家；本次新建的会话软删，避免孤儿会话
                ConversationChannelBinding winner = bindingMapper.selectByKey(tenantId, CHANNEL_FEISHU_IM, userId, chatId);
                if (winner == null || winner.getConversationId() == null) {
                    throw new BizException(ErrorCode.STATE_CONFLICT, "conversation binding conflict for chat");
                }
                conversationMapper.softDelete(createdConversationId, tenantId);
                createdConversationId = null;
                conversationId = winner.getConversationId();
                if (!isActive(tenantId, conversationId)) {
                    conversationId = createConversation(user, chatType, text);
                    createdConversationId = conversationId;
                    bindingMapper.moveToConversation(winner.getId(), tenantId, conversationId, chatType);
                }
            }
        } else if (isActive(tenantId, binding.getConversationId())) {
            conversationId = binding.getConversationId();
            bindingMapper.touch(binding.getId(), tenantId);
        } else {
            // 懒修复：绑定的会话已被用户删除 → 新建会话并改指绑定
            conversationId = createConversation(user, chatType, text);
            createdConversationId = conversationId;
            bindingMapper.moveToConversation(binding.getId(), tenantId, conversationId, chatType);
        }

        // 3) 去重占位：唯一索引冲突（同消息并发/重推）→ 撤销本次新建会话，返回 duplicate
        long dedupeId = SnowflakeIdGenerator.nextId();
        int dedupeInserted = dedupeMapper.insertIfAbsent(dedupeId, tenantId, CHANNEL_FEISHU_IM, messageId, conversationId);
        if (dedupeInserted == 0) {
            if (createdConversationId != null) {
                conversationMapper.softDelete(createdConversationId, tenantId);
            }
            ConversationInboundDedupe duplicate = dedupeMapper.selectByKey(tenantId, CHANNEL_FEISHU_IM, messageId);
            String existingCid = duplicate == null ? "" : String.valueOf(duplicate.getConversationId());
            return new ChannelInboundResult(existingCid, true);
        }

        // 4) 9.5 发送消息（同一事务；异步回答在事务提交后由 afterCommit 投递）
        SendMessageResponse sent = messageService.sendAs(user, String.valueOf(conversationId),
                new SendMessageRequest(text, List.of(), List.of(), null));
        if (sent != null && sent.needClarify()) {
            // A1 总调度拿不准：后端不写消息、不建任务；飞书仅支持文本，直接回澄清提示与候选场景
            sendClarifyReply(chatId, messageId, sent);
            if (createdConversationId != null) {
                // 本次新建的空会话不保留；绑定保持指向它，下条消息按懒修复新建会话
                conversationMapper.softDelete(createdConversationId, tenantId);
            }
            return new ChannelInboundResult("", false);
        }
        log.info("channel inbound accepted: channel={}, tenantId={}, userId={}, conversationId={}, messageId={}, assistantMessageId={}",
                CHANNEL_FEISHU_IM, tenantId, userId, conversationId, messageId, sent.assistantMessageId());
        return new ChannelInboundResult(String.valueOf(conversationId), false);
    }

    /**
     * A1 低置信度澄清回复：提示文案 + 候选场景中文名（飞书当前仅处理文本）；
     * 幂等键按外部消息 ID 生成，发送失败只记 WARN（不阻塞主流程，重推已由去重表拦下）。
     */
    private void sendClarifyReply(String chatId, String messageId, SendMessageResponse sent) {
        String question = trimToEmpty(sent.clarifyQuestion());
        if (question.isEmpty()) {
            question = CLARIFY_FALLBACK_TEXT;
        }
        StringBuilder sb = new StringBuilder(question);
        List<String> candidates = sent.candidates() == null ? List.of() : sent.candidates();
        if (!candidates.isEmpty()) {
            sb.append("\n可选场景：");
            for (int i = 0; i < candidates.size(); i++) {
                if (i > 0) {
                    sb.append("、");
                }
                sb.append(SupervisorScenes.displayName(candidates.get(i)));
            }
            sb.append("。请把需求描述得更具体一些，例如带上具体对象或事项，我会按对应场景处理。");
        }
        try {
            feishuImPort.sendText(new SendTextCommand("chat_id", chatId, sb.toString(), "clarify-" + messageId));
        } catch (RuntimeException e) {
            log.warn("feishu clarify reply failed: messageId={}, error={}", messageId, e.getClass().getSimpleName());
        }
    }

    @Override
    public Optional<ChannelBindingView> findBinding(long tenantId, long conversationId) {
        ConversationChannelBinding binding = bindingMapper.selectByConversation(tenantId, conversationId);
        if (binding == null) {
            return Optional.empty();
        }
        return Optional.of(new ChannelBindingView(
                binding.getConversationId() == null ? 0L : binding.getConversationId(),
                binding.getUserId() == null ? 0L : binding.getUserId(),
                trimToEmpty(binding.getChannel()),
                trimToEmpty(binding.getExternalChatId()),
                trimToEmpty(binding.getChatType())));
    }

    /** 无登录态建会话：用首条消息截取标题（≤50 字），无场景、无知识库范围（用默认可见范围） */
    private long createConversation(UserPrincipal user, String chatType, String text) {
        ConversationView created = conversationService.createAs(user,
                new CreateConversationRequest(titleOf(text), null, null));
        long cid = KbIds.parseId(created.conversationId(), "conversationId");
        log.info("channel conversation created: conversationId={}, chatType={}", cid, chatType);
        return cid;
    }

    /** 首条消息压成单行并截断到 50 字，作为通道会话标题 */
    static String titleOf(String text) {
        String t = trimToEmpty(text).replaceAll("\\s+", " ").trim();
        return t.length() <= 50 ? t : t.substring(0, 50);
    }

    private boolean isActive(long tenantId, long conversationId) {
        Conversation conversation = conversationMapper.selectActive(conversationId, tenantId);
        return conversation != null;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
