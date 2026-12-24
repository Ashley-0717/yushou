package com.yushou.api.conversation.controller;

import com.yushou.api.conversation.dto.FeedbackRequest;
import com.yushou.api.conversation.dto.FeedbackResponse;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第九章 9.7 提交回答反馈 POST /api/messages/{messageId}/feedbacks。
 */
@RestController
@RequestMapping("/api/messages")
public class ChatMessageController {

    private final ConversationService conversationService;

    public ChatMessageController(ConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @Idempotent
    @PostMapping("/{messageId}/feedbacks")
    public ApiResponse<FeedbackResponse> submitFeedback(@PathVariable String messageId,
                                                   @RequestBody(required = false) FeedbackRequest request) {
        return ApiResponse.ok(conversationService.submitFeedback(messageId, request));
    }
}
