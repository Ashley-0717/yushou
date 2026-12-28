package com.yushou.api.document.controller;

import com.yushou.common.api.ApiResponse;
import com.yushou.api.document.dto.DraftRequest;
import com.yushou.api.document.dto.TaskAcceptedResponse;
import com.yushou.api.document.service.DocumentTaskService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 8.8 生成文档初稿 POST /api/document_drafts（HTTP 202，结果在任务 outputRefs.documentId/exportId）。
 */
@RestController
@RequestMapping("/api/document_drafts")
public class DocumentDraftController {

    private final DocumentTaskService taskService;

    public DocumentDraftController(DocumentTaskService taskService) {
        this.taskService = taskService;
    }

    @Idempotent
    @RequirePermissions("document:process")
    @PostMapping
    public ResponseEntity<ApiResponse<TaskAcceptedResponse>> draft(
            @RequestBody(required = false) DraftRequest request) {
        TaskAcceptedResponse data = taskService.draft(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }
}
