package com.yushou.api.conversation.controller;

import com.yushou.api.conversation.dto.FeedbackRequest;
import com.yushou.api.conversation.dto.FeedbackResponse;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.service.ConversationMessageService;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第九章 9.7 提交回答反馈 POST /api/messages/{messageId}/feedbacks；
 * 9.8 重新生成回答 POST /api/messages/{messageId}/regenerations。
 */
@RestController
@RequestMapping("/api/messages")
public class ChatMessageController {

    private final ConversationService conversationService;
    private final ConversationMessageService messageService;

    public ChatMessageController(ConversationService conversationService,
                                 ConversationMessageService messageService) {
        this.conversationService = conversationService;
        this.messageService = messageService;
    }

    @Idempotent
    @PostMapping("/{messageId}/feedbacks")
    public ApiResponse<FeedbackResponse> submitFeedback(@PathVariable String messageId,
                                                   @RequestBody(required = false) FeedbackRequest request) {
        return ApiResponse.ok(conversationService.submitFeedback(messageId, request));
    }

    /** 9.8 重新生成回答 POST /api/messages/{messageId}/regenerations（HTTP 202，异步生成新回答） */
    @Idempotent
    @PostMapping("/{messageId}/regenerations")
    public ResponseEntity<ApiResponse<SendMessageResponse>> regenerate(@PathVariable String messageId) {
        SendMessageResponse data = messageService.regenerate(messageId);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }
}
