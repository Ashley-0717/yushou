package com.yushou.api.conversation.service.impl;

import com.yushou.api.conversation.service.ChatAccessService;

import com.yushou.model.entity.Conversation;
import com.yushou.mapper.ConversationMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.api.knowledge.service.KbAccessService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 第九章对话数据权限：
 *  - 会话仅本人可见（管理员也不可跨用户查看对话正文）；不存在 A0420，非本人 A0302；
 *  - 知识库范围校验沿用第七章 ACL（不可见 A0302，不存在 A0420）。
 */
@Service
public class ChatAccessServiceImpl implements ChatAccessService {

    /** 附录 A Scene 枚举（CHAPTER 9 可路由/可指定的场景；APPROVAL 为 V1.1 预留） */
    private static final Set<String> SCENES = Set.of(
            "MEETING_MINUTES", "DOCUMENT_PROCESSING", "SCHEDULE_MANAGEMENT",
            "KNOWLEDGE_QA", "TASK_COLLABORATION", "GENERAL");

    private final KbAccessService kbAccess;
    private final ConversationMapper conversationMapper;

    public ChatAccessServiceImpl(KbAccessService kbAccess, ConversationMapper conversationMapper) {
        this.kbAccess = kbAccess;
        this.conversationMapper = conversationMapper;
    }

    @Override
    public UserPrincipal requireUser() {
        return kbAccess.requireUser();
    }

    @Override
    public long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        try {
            long id = Long.parseLong(raw.trim());
            if (id <= 0) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }

    /** 校验会话存在且属于当前用户：不存在 A0420，非本人 A0302 */
    @Override
    public Conversation requireOwned(long tenantId, long userId, String conversationIdRaw) {
        long conversationId = parseId(conversationIdRaw, "conversationId");
        Conversation conversation = conversationMapper.selectActive(conversationId, tenantId);
        if (conversation == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "conversation not found: " + conversationId);
        }
        if (conversation.getUserId() == null || conversation.getUserId() != userId) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "conversation is not accessible to current user: " + conversationId);
        }
        return conversation;
    }

    /** 校验知识库范围：必须存在且对当前用户可见（ACL），返回去重后的 ID 列表 */
    @Override
    public List<Long> validateKbs(long tenantId, UserPrincipal user, List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        if (raw.size() > 50) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "knowledgeBaseIds must contain at most 50 items");
        }
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        for (String item : raw) {
            long kbId = parseId(item, "knowledgeBaseIds");
            KnowledgeBase kb = kbAccess.requireKb(tenantId, kbId);
            if (!kbAccess.canRead(kb, user)) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kbId);
            }
            ids.add(kbId);
        }
        return new ArrayList<>(ids);
    }

    /** 场景枚举校验：allowAuto=true 时 AUTO 返回 null；非法值 A0402 */
    @Override
    public String normalizeScene(String raw, boolean allowAuto) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (allowAuto && "AUTO".equals(value)) {
            return null;
        }
        if (!SCENES.contains(value)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid scene: " + raw);
        }
        return value;
    }
}
