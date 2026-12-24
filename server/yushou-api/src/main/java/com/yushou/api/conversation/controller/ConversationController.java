package com.yushou.api.conversation.controller;

import com.yushou.api.conversation.dto.ConversationView;
import com.yushou.api.conversation.dto.CreateConversationRequest;
import com.yushou.api.conversation.dto.MessageView;
import com.yushou.api.conversation.dto.SendMessageRequest;
import com.yushou.api.conversation.dto.SendMessageResponse;
import com.yushou.api.conversation.service.ConversationMessageService;
import com.yushou.api.conversation.service.ConversationService;
import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 第九章 对话与知识问答：9.1 创建会话、9.2 会话列表、9.3 会话详情、9.4 删除会话、
 * 9.5 发送消息、9.6 会话消息列表。
 */
@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService conversationService;
    private final ConversationMessageService messageService;

    public ConversationController(ConversationService conversationService,
                                  ConversationMessageService messageService) {
        this.conversationService = conversationService;
        this.messageService = messageService;
    }

    /** 9.1 创建会话 POST /api/conversations */
    @Idempotent
    @PostMapping
    public ApiResponse<ConversationView> create(@RequestBody(required = false) CreateConversationRequest request) {
        return ApiResponse.ok(conversationService.create(request));
    }

    /** 9.2 会话列表 GET /api/conversations */
    @GetMapping
    public ApiResponse<PageResult<ConversationView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(conversationService.list(keyword, pageNum, pageSize, sortBy, sortOrder));
    }

    /** 9.3 会话详情 GET /api/conversations/{conversationId} */
    @GetMapping("/{conversationId}")
    public ApiResponse<ConversationView> detail(@PathVariable String conversationId) {
        return ApiResponse.ok(conversationService.detail(conversationId));
    }

    /** 9.4 删除会话 DELETE /api/conversations/{conversationId} */
    @Idempotent
    @DeleteMapping("/{conversationId}")
    public ApiResponse<Map<String, Object>> delete(@PathVariable String conversationId) {
        return ApiResponse.ok(conversationService.delete(conversationId));
    }

    /** 9.5 发送消息 POST /api/conversations/{conversationId}/messages（HTTP 202，异步生成回答） */
    @Idempotent
    @PostMapping("/{conversationId}/messages")
    public ResponseEntity<ApiResponse<SendMessageResponse>> sendMessage(
            @PathVariable String conversationId,
            @RequestBody(required = false) SendMessageRequest request) {
        SendMessageResponse data = messageService.send(conversationId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /** 9.6 会话消息列表 GET /api/conversations/{conversationId}/messages */
    @GetMapping("/{conversationId}/messages")
    public ApiResponse<PageResult<MessageView>> listMessages(
            @PathVariable String conversationId,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(conversationService.listMessages(conversationId, pageNum, pageSize, sortOrder));
    }
}
