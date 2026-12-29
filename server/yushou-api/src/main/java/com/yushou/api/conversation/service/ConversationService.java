package com.yushou.api.conversation.service;

import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.CreateConversationRequest;
import com.yushou.api.conversation.dto.FeedbackRequest;
import com.yushou.api.conversation.dto.FeedbackResponse;
import com.yushou.api.conversation.dto.MessageView;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.PageResult;

import java.util.Map;

/**
 * 第九章 9.1 创建会话、9.2 会话列表、9.3 会话详情、9.4 删除会话、9.6 会话消息列表、9.7 回答反馈。
 */
public interface ConversationService {

    // ------------------------------------------------------------------ 9.1 创建会话

    ConversationView create(CreateConversationRequest request);

    /** 9.1 创建会话（无登录态通道：显式传入主体，供飞书等调用；调用方负责主体与权限） */
    ConversationView createAs(UserPrincipal user, CreateConversationRequest request);

    // ------------------------------------------------------------------ 9.2 会话列表

    PageResult<ConversationView> list(String keyword, Integer pageNum, Integer pageSize,
                                      String sortByRaw, String sortOrderRaw);

    // ------------------------------------------------------------------ 9.3 会话详情

    ConversationView detail(String conversationIdRaw);

    // ------------------------------------------------------------------ 9.4 删除会话

    Map<String, Object> delete(String conversationIdRaw);

    // ------------------------------------------------------------------ 9.6 会话消息列表

    PageResult<MessageView> listMessages(String conversationIdRaw, Integer pageNum, Integer pageSize,
                                         String sortOrderRaw);

    // ------------------------------------------------------------------ 9.7 提交回答反馈

    FeedbackResponse submitFeedback(String messageIdRaw, FeedbackRequest request);
}
