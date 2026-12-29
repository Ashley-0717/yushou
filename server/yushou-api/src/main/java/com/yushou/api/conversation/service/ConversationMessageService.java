package com.yushou.api.conversation.service;

import com.yushou.api.conversation.dto.SendMessageRequest;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.framework.auth.UserPrincipal;

/**
 * 第九章 9.5 发送消息：校验附件与知识库范围 → 同一事务内写入用户消息与 GENERATING 助手消息（共享 taskId）
 * → 事务提交后异步生成回答（本地抽取式：知识问答走 KbSearchService 检索并带引用；其他场景给出场景提示）
 * → 生成过程写 message.delta / message.completed 事件并增量更新消息内容。
 */
public interface ConversationMessageService {

    SendMessageResponse send(String conversationIdRaw, SendMessageRequest request);

    /** 9.5 发送消息（无登录态通道：显式传入主体；调用方已保证会话归属该用户） */
    SendMessageResponse sendAs(UserPrincipal user, String conversationIdRaw, SendMessageRequest request);

    /**
     * 9.8 重新生成回答：仅允许会话最后一条 ASSISTANT 消息且当前不在生成中。
     * 复用原用户消息与助手消息（messageId 不变），清空旧回答并创建新任务异步生成。
     */
    SendMessageResponse regenerate(String messageIdRaw);
}
