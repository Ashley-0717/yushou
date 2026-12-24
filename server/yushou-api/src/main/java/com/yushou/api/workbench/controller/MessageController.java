package com.yushou.api.workbench.controller;

import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.workbench.dto.NotificationView;
import com.yushou.api.workbench.dto.ReadFlagsRequest;
import com.yushou.api.workbench.dto.ReadFlagsResponse;
import com.yushou.api.workbench.service.MessageService;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第六章 通知：6.3 通知列表、6.4 更新通知阅读状态（接口路径 /api/messages）。
 */
@RestController
@RequestMapping("/api/messages")
public class MessageController {

    private final MessageService messageService;

    public MessageController(MessageService messageService) {
        this.messageService = messageService;
    }

    /** 6.3 通知列表 GET /api/messages */
    @GetMapping
    public ApiResponse<PageResult<NotificationView>> list(
            @RequestParam(required = false) String readStatus,
            @RequestParam(required = false) String messageType,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(messageService.list(readStatus, messageType, pageNum, pageSize, sortBy, sortOrder));
    }

    /** 6.4 更新通知阅读状态 PUT /api/messages/read_flags（需 Idempotency-Key） */
    @Idempotent
    @PutMapping("/read_flags")
    public ApiResponse<ReadFlagsResponse> readFlags(@RequestBody ReadFlagsRequest request) {
        return ApiResponse.ok(messageService.markRead(request));
    }
}
