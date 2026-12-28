package com.yushou.api.document.controller;

import com.yushou.common.api.ApiResponse;
import com.yushou.api.document.dto.ComparisonRequest;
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
 * 8.7 多文档比对 POST /api/document_comparisons（HTTP 202，结果在任务 outputRefs.comparison）。
 */
@RestController
@RequestMapping("/api/document_comparisons")
public class DocumentComparisonController {

    private final DocumentTaskService taskService;

    public DocumentComparisonController(DocumentTaskService taskService) {
        this.taskService = taskService;
    }

    @Idempotent
    @RequirePermissions("document:process")
    @PostMapping
    public ResponseEntity<ApiResponse<TaskAcceptedResponse>> compare(
            @RequestBody(required = false) ComparisonRequest request) {
        TaskAcceptedResponse data = taskService.compare(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }
}
