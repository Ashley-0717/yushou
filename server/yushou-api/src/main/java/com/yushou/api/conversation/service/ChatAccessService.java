package com.yushou.api.conversation.service;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.Conversation;

import java.util.List;

/**
 * 第九章对话数据权限：
 *  - 会话仅本人可见（管理员也不可跨用户查看对话正文）；不存在 A0420，非本人 A0302；
 *  - 知识库范围校验沿用第七章 ACL（不可见 A0302，不存在 A0420）。
 */
public interface ChatAccessService {

    UserPrincipal requireUser();

    long parseId(String raw, String field);

    /** 校验会话存在且属于当前用户：不存在 A0420，非本人 A0302 */
    Conversation requireOwned(long tenantId, long userId, String conversationIdRaw);

    /** 校验知识库范围：必须存在且对当前用户可见（ACL），返回去重后的 ID 列表 */
    List<Long> validateKbs(long tenantId, UserPrincipal user, List<String> raw);

    /** 场景枚举校验：allowAuto=true 时 AUTO 返回 null；非法值 A0402 */
    String normalizeScene(String raw, boolean allowAuto);
}
