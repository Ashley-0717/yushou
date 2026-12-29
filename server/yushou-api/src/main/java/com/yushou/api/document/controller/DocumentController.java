package com.yushou.api.document.controller;

import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.document.dto.DocumentBatchDeleteRequest;
import com.yushou.api.document.dto.DocumentBatchDeleteResponse;
import com.yushou.api.document.dto.DocumentDeleteAcceptedResponse;
import com.yushou.api.document.dto.DocumentDeleteOutcome;
import com.yushou.api.document.dto.DocumentDeletedResponse;
import com.yushou.api.document.dto.DocumentSummaryDetailView;
import com.yushou.api.document.dto.DocumentSummaryView;
import com.yushou.api.document.dto.DocumentView;
import com.yushou.api.document.dto.ParseResultResponse;
import com.yushou.api.document.dto.SummaryRequest;
import com.yushou.api.document.dto.UpdateDocumentRequest;
import com.yushou.api.document.dto.TaskAcceptedResponse;
import com.yushou.api.document.service.DocumentService;
import com.yushou.api.document.service.DocumentTaskService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 第八章 文档处理（8.1~8.6）。
 */
@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    private final DocumentService documentService;
    private final DocumentTaskService taskService;

    public DocumentController(DocumentService documentService, DocumentTaskService taskService) {
        this.documentService = documentService;
        this.taskService = taskService;
    }

    /** 8.1 上传文档 POST /api/documents（multipart/form-data；异步解析） */
    @Idempotent
    @RequirePermissions("document:upload")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<DocumentView> upload(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(value = "sensitivityLevel", required = false) String sensitivityLevel,
            @RequestParam(value = "kbId", required = false) String kbId,
            @RequestParam(value = "name", required = false) String name) {
        return ApiResponse.ok(documentService.upload(file, sensitivityLevel, kbId, name));
    }

    /** 8.2 查询我的文档 GET /api/documents */
    @RequirePermissions("document:read")
    @GetMapping
    public ApiResponse<PageResult<DocumentSummaryView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String fileType,
            @RequestParam(required = false) String parseStatus,
            @RequestParam(required = false) String sensitivityLevel,
            @RequestParam(required = false) String kbId,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(documentService.list(keyword, fileType, parseStatus, sensitivityLevel, kbId,
                pageNum, pageSize, sortBy, sortOrder));
    }

    /** 8.3 文档详情 GET /api/documents/{documentId} */
    @RequirePermissions("document:read")
    @GetMapping("/{documentId}")
    public ApiResponse<DocumentView> detail(@PathVariable String documentId) {
        return ApiResponse.ok(documentService.detail(documentId));
    }

    /** 8.3.1 修改文档信息 PUT /api/documents/{documentId}（名称/密级，version 乐观锁） */
    @Idempotent
    @RequirePermissions("document:process")
    @PutMapping("/{documentId}")
    public ApiResponse<DocumentView> update(@PathVariable String documentId,
                                            @RequestBody(required = false) UpdateDocumentRequest request) {
        return ApiResponse.ok(documentService.update(documentId, request));
    }

    /** 8.4 删除文档 DELETE /api/documents/{documentId}（创建 DOCUMENT_DELETE 确认单，HTTP 202） */
    @Idempotent
    @RequirePermissions("document:process")
    @DeleteMapping("/{documentId}")
    public ResponseEntity<ApiResponse<?>> delete(@PathVariable String documentId) {
        DocumentDeleteOutcome outcome = documentService.delete(documentId);
        if (outcome.accepted()) {
            DocumentDeleteAcceptedResponse data = new DocumentDeleteAcceptedResponse(
                    outcome.confirmationId(), outcome.status(), outcome.expiresAt());
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
        }
        DocumentDeletedResponse data = new DocumentDeletedResponse(outcome.documentId(), outcome.deleted());
        return ResponseEntity.ok(ApiResponse.ok(data));
    }

    /** 8.4 批量删除文档 POST /api/documents/batch_deletions（汇总为一张 DOCUMENT_DELETE 确认单，HTTP 202） */
    @Idempotent
    @RequirePermissions("document:process")
    @PostMapping("/batch_deletions")
    public ResponseEntity<ApiResponse<DocumentBatchDeleteResponse>> batchDelete(
            @RequestBody(required = false) DocumentBatchDeleteRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.ok(documentService.batchDelete(request)));
    }

    /** 8.5 解析结果 GET /api/documents/{documentId}/parse_result */
    @RequirePermissions("document:read")
    @GetMapping("/{documentId}/parse_result")
    public ApiResponse<ParseResultResponse> parseResult(
            @PathVariable String documentId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) String blockType) {
        return ApiResponse.ok(documentService.parseResult(documentId, pageNo, blockType));
    }

    /** 8.6 文档最新摘要 GET /api/documents/{documentId}/summaries/latest（详情弹窗查看/回显） */
    @RequirePermissions("document:read")
    @GetMapping("/{documentId}/summaries/latest")
    public ApiResponse<DocumentSummaryDetailView> latestSummary(@PathVariable String documentId) {
        return ApiResponse.ok(documentService.latestSummary(documentId));
    }

    /** 8.6 生成文档摘要 POST /api/documents/{documentId}/summaries（HTTP 202） */
    @Idempotent
    @RequirePermissions("document:process")
    @PostMapping("/{documentId}/summaries")
    public ResponseEntity<ApiResponse<TaskAcceptedResponse>> summarize(
            @PathVariable String documentId,
            @RequestBody(required = false) SummaryRequest request) {
        TaskAcceptedResponse data = taskService.summarize(documentId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }
}
