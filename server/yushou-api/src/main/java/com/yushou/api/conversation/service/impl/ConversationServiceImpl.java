package com.yushou.api.conversation.service.impl;

import com.yushou.api.conversation.service.ChatAccessService;
import com.yushou.api.conversation.service.ConversationService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.CreateConversationRequest;
import com.yushou.api.conversation.dto.FeedbackRequest;
import com.yushou.api.conversation.dto.FeedbackResponse;
import com.yushou.api.conversation.dto.MessageView;
import com.yushou.model.entity.Conversation;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.MessageFeedback;
import com.yushou.mapper.ConversationMapper;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.MessageFeedbackMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.api.PageResult;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 第九章 9.1 创建会话、9.2 会话列表、9.3 会话详情、9.4 删除会话、9.6 会话消息列表、9.7 回答反馈。
 */
@Service
public class ConversationServiceImpl implements ConversationService {

    private static final Set<String> FEEDBACK_TYPES = Set.of("LIKE", "DISLIKE", "CORRECTION");
    private static final Set<String> FEEDBACK_REASONS = Set.of(
            "WRONG_FACT", "MISSING_CITATION", "OUTDATED", "IRRELEVANT", "INCOMPLETE", "OTHER");
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final ChatAccessService chatAccess;
    private final ConversationMapper conversationMapper;
    private final ConversationMessageMapper messageMapper;
    private final MessageFeedbackMapper feedbackMapper;
    private final ObjectMapper objectMapper;

    public ConversationServiceImpl(ChatAccessService chatAccess,
                               ConversationMapper conversationMapper,
                               ConversationMessageMapper messageMapper,
                               MessageFeedbackMapper feedbackMapper,
                               ObjectMapper objectMapper) {
        this.chatAccess = chatAccess;
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.feedbackMapper = feedbackMapper;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 9.1 创建会话

    @Override
    public ConversationView create(CreateConversationRequest request) {
        return createAs(chatAccess.requireUser(), request);
    }

    @Override
    public ConversationView createAs(UserPrincipal user, CreateConversationRequest request) {
        if (user == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "user is required");
        }
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        String title = "新对话";
        String primaryScene = null;
        List<Long> kbIds = List.of();
        if (request != null) {
            if (request.title() != null) {
                String t = request.title().trim();
                if (t.length() > 50) {
                    throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "title must be at most 50 characters");
                }
                if (!t.isEmpty()) {
                    title = t;
                }
            }
            if (StringUtils.hasText(request.primaryScene())) {
                primaryScene = chatAccess.normalizeScene(request.primaryScene(), true);
            }
            if (request.knowledgeBaseIds() != null && !request.knowledgeBaseIds().isEmpty()) {
                kbIds = chatAccess.validateKbs(tenantId, user, request.knowledgeBaseIds());
            }
        }
        long conversationId = SnowflakeIdGenerator.nextId();
        List<String> kbIdText = kbIds.stream().map(String::valueOf).toList();
        conversationMapper.insertConversation(conversationId, tenantId, userId, title, primaryScene,
                toJson(kbIdText));
        Conversation saved = conversationMapper.selectActive(conversationId, tenantId);
        return toView(saved);
    }

    // ------------------------------------------------------------------ 9.2 会话列表

    @Override
    public PageResult<ConversationView> list(String keyword, Integer pageNum, Integer pageSize,
                                             String sortByRaw, String sortOrderRaw) {
        UserPrincipal user = chatAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        if (StringUtils.hasText(sortByRaw) && !"updatedAt".equals(sortByRaw.trim())) {
            throw new BizException(ErrorCode.PARAM_INVALID, "unsupported sortBy: " + sortByRaw);
        }
        String sortOrder;
        if (!StringUtils.hasText(sortOrderRaw)) {
            sortOrder = "DESC";
        } else if ("ASC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "ASC";
        } else if ("DESC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "DESC";
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrderRaw);
        }
        String kw = StringUtils.hasText(keyword) ? escapeLike(keyword.trim()) : null;
        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        long total = conversationMapper.countList(tenantId, userId, kw);
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<Conversation> rows = conversationMapper.selectList(tenantId, userId, kw, sortOrder, size, offset);
        List<ConversationView> list = new ArrayList<>(rows.size());
        for (Conversation c : rows) {
            list.add(toView(c));
        }
        return PageResult.of(page, size, total, list);
    }

    // ------------------------------------------------------------------ 9.3 会话详情

    @Override
    public ConversationView detail(String conversationIdRaw) {
        UserPrincipal user = chatAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        Conversation conversation = chatAccess.requireOwned(tenantId, userId, conversationIdRaw);
        return toView(conversation);
    }

    // ------------------------------------------------------------------ 9.4 删除会话

    @Override
    public Map<String, Object> delete(String conversationIdRaw) {
        UserPrincipal user = chatAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long conversationId = chatAccess.parseId(conversationIdRaw, "conversationId");
        Conversation conversation = conversationMapper.selectAny(conversationId, tenantId);
        if (conversation == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "conversation not found: " + conversationId);
        }
        if (conversation.getUserId() == null || conversation.getUserId() != userId) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "conversation is not accessible to current user: " + conversationId);
        }
        if (conversation.getDeletedAt() == null) {
            conversationMapper.softDelete(conversationId, tenantId);
        }
        return Map.of();
    }

    // ------------------------------------------------------------------ 9.6 会话消息列表

    @Override
    public PageResult<MessageView> listMessages(String conversationIdRaw, Integer pageNum, Integer pageSize,
                                                String sortOrderRaw) {
        UserPrincipal user = chatAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        Conversation conversation = chatAccess.requireOwned(tenantId, userId, conversationIdRaw);
        String sortOrder;
        if (!StringUtils.hasText(sortOrderRaw)) {
            sortOrder = "DESC";
        } else if ("ASC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "ASC";
        } else if ("DESC".equalsIgnoreCase(sortOrderRaw)) {
            sortOrder = "DESC";
        } else {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid sortOrder: " + sortOrderRaw);
        }
        int page = (pageNum == null || pageNum < 1) ? 1 : pageNum;
        int size = pageSize == null ? DEFAULT_PAGE_SIZE : pageSize;
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "pageSize must be between 1 and 100");
        }
        long total = messageMapper.countByConversation(tenantId, conversation.getId());
        if (total == 0) {
            return PageResult.empty(page, size);
        }
        long pages = (total + size - 1) / size;
        if (page > pages) {
            page = (int) pages;
        }
        long offset = (long) (page - 1) * size;
        List<ConversationMessage> rows = messageMapper.selectList(tenantId, conversation.getId(),
                sortOrder, size, offset);

        List<Long> feedbackIds = new ArrayList<>();
        for (ConversationMessage msg : rows) {
            if (msg.getFeedbackId() != null) {
                feedbackIds.add(msg.getFeedbackId());
            }
        }
        Map<Long, MessageFeedback> feedbackById = new LinkedHashMap<>();
        if (!feedbackIds.isEmpty()) {
            for (MessageFeedback fb : feedbackMapper.selectByIds(tenantId, feedbackIds)) {
                feedbackById.put(fb.getId(), fb);
            }
        }
        List<MessageView> list = new ArrayList<>(rows.size());
        for (ConversationMessage msg : rows) {
            list.add(toMessageView(msg, feedbackById.get(msg.getFeedbackId())));
        }
        return PageResult.of(page, size, total, list);
    }

    // ------------------------------------------------------------------ 9.7 提交回答反馈

    @Override
    public FeedbackResponse submitFeedback(String messageIdRaw, FeedbackRequest request) {
        UserPrincipal user = chatAccess.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        long messageId = chatAccess.parseId(messageIdRaw, "messageId");
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (!StringUtils.hasText(request.feedbackType())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "feedbackType is required");
        }
        String feedbackType = request.feedbackType().trim().toUpperCase(Locale.ROOT);
        if (!FEEDBACK_TYPES.contains(feedbackType)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid feedbackType: " + request.feedbackType());
        }
        String reasonCode = request.reasonCode() == null ? "" : request.reasonCode().trim().toUpperCase(Locale.ROOT);
        if (("DISLIKE".equals(feedbackType) || "CORRECTION".equals(feedbackType)) && reasonCode.isEmpty()) {
            throw new BizException(ErrorCode.PARAM_MISSING, "reasonCode is required when feedbackType is DISLIKE/CORRECTION");
        }
        if (!reasonCode.isEmpty() && !FEEDBACK_REASONS.contains(reasonCode)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid reasonCode: " + request.reasonCode());
        }
        String content = request.content() == null ? "" : request.content().trim();
        if (content.length() > 500) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "content must be at most 500 characters");
        }
        String expectedAnswer = request.expectedAnswer() == null ? "" : request.expectedAnswer().trim();
        if (expectedAnswer.length() > 1000) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "expectedAnswer must be at most 1000 characters");
        }

        ConversationMessage message = messageMapper.selectById(messageId, tenantId);
        if (message == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "message not found: " + messageId);
        }
        Conversation conversation = conversationMapper.selectActive(message.getConversationId(), tenantId);
        if (conversation == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "conversation not found for message: " + messageId);
        }
        if (conversation.getUserId() == null || conversation.getUserId() != userId) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "message is not in current user's conversation: " + messageId);
        }
        if (!"ASSISTANT".equals(message.getRole())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "feedback is only allowed for ASSISTANT messages");
        }
        if ("GENERATING".equals(message.getStatus())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "message is still generating");
        }

        long feedbackId = SnowflakeIdGenerator.nextId();
        feedbackMapper.insertFeedback(feedbackId, tenantId, message.getConversationId(), messageId,
                userId, feedbackType, reasonCode, content, expectedAnswer);
        messageMapper.updateFeedback(messageId, tenantId, feedbackId);
        MessageFeedback saved = feedbackMapper.selectFeedbackById(feedbackId, tenantId);
        String createdAt = saved == null ? TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC)) : TimeFormat.gmt(saved.getCreatedAt());
        return new FeedbackResponse(String.valueOf(feedbackId), String.valueOf(messageId), feedbackType, createdAt);
    }

    // ------------------------------------------------------------------ helpers

    private ConversationView toView(Conversation c) {
        return new ConversationView(
                String.valueOf(c.getId()),
                StringUtils.hasText(c.getTitle()) ? c.getTitle() : "新对话",
                c.getPrimaryScene() == null ? "" : c.getPrimaryScene(),
                c.getMessageCount() == null ? 0 : c.getMessageCount(),
                c.getLastMessagePreview() == null ? "" : c.getLastMessagePreview(),
                TimeFormat.gmt(c.getCreatedAt()),
                TimeFormat.gmt(c.getUpdatedAt()),
                parseKbIds(c.getKbIds()));
    }

    /** 会话级知识库范围：kb_ids 为 JSON 字符串数组，空或非法时返回空列表（表示全部可见知识库） */
    private List<String> parseKbIds(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> raw = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            if (raw == null) {
                return List.of();
            }
            return raw.stream().filter(StringUtils::hasText).map(String::trim).toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private MessageView toMessageView(ConversationMessage msg, MessageFeedback feedback) {
        Map<String, Object> feedbackMap = new LinkedHashMap<>();
        if (feedback != null) {
            feedbackMap.put("feedbackId", String.valueOf(feedback.getId()));
            feedbackMap.put("feedbackType", nullToEmpty(feedback.getFeedbackType()));
            if (StringUtils.hasText(feedback.getReasonCode())) {
                feedbackMap.put("reasonCode", feedback.getReasonCode());
            }
        }
        return new MessageView(
                String.valueOf(msg.getId()),
                String.valueOf(msg.getConversationId()),
                nullToEmpty(msg.getRole()),
                nullToEmpty(msg.getStatus()),
                nullToEmpty(msg.getContent()),
                msg.getTaskId() == null ? "" : String.valueOf(msg.getTaskId()),
                parseList(msg.getCitations()),
                parseList(msg.getAttachments()),
                feedbackMap,
                nullToEmpty(msg.getFinishReason()),
                parseMap(msg.getError()),
                msg.getElapsedMs() == null ? 0L : msg.getElapsedMs(),
                TimeFormat.gmt(msg.getCreatedAt()));
    }

    private List<Map<String, Object>> parseList(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json,
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            return list == null ? List.of() : list;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Map<String, Object> parseMap(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
