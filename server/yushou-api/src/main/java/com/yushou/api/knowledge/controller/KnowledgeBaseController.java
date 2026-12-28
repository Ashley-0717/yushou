package com.yushou.api.knowledge.controller;

import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.knowledge.dto.AclOptionsResponse;
import com.yushou.api.knowledge.dto.AddDocumentsRequest;
import com.yushou.api.knowledge.dto.AddDocumentsResponse;
import com.yushou.api.knowledge.dto.CreateKnowledgeBaseRequest;
import com.yushou.api.knowledge.dto.DeleteKnowledgeBaseResponse;
import com.yushou.api.knowledge.dto.DocumentSummary;
import com.yushou.api.knowledge.dto.KnowledgeBaseDetail;
import com.yushou.api.knowledge.dto.KnowledgeBaseView;
import com.yushou.api.knowledge.dto.ReindexRequest;
import com.yushou.api.knowledge.dto.ReindexResponse;
import com.yushou.api.knowledge.dto.RemoveDocumentResponse;
import com.yushou.api.knowledge.dto.SearchRequest;
import com.yushou.api.knowledge.dto.SearchResponse;
import com.yushou.api.knowledge.dto.UpdateKnowledgeBaseRequest;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.knowledge.service.KnowledgeBaseAclOptionService;
import com.yushou.api.knowledge.service.KnowledgeBaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 第七章 知识库与检索（7.1~7.10）。
 */
@RestController
@RequestMapping("/api/knowledge_bases")
public class KnowledgeBaseController {

    private final KnowledgeBaseService kbService;
    private final KbSearchService searchService;
    private final KnowledgeBaseAclOptionService aclOptionService;

    public KnowledgeBaseController(KnowledgeBaseService kbService,
                                   KbSearchService searchService,
                                   KnowledgeBaseAclOptionService aclOptionService) {
        this.kbService = kbService;
        this.searchService = searchService;
        this.aclOptionService = aclOptionService;
    }

    /** 7.1 查询知识库列表 GET /api/knowledge_bases */
    @GetMapping
    public ApiResponse<PageResult<KnowledgeBaseView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sensitivityLevel,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder) {
        return ApiResponse.ok(kbService.list(keyword, sensitivityLevel, enabled, pageNum, pageSize, sortBy, sortOrder));
    }

    /** 7.2 创建知识库 POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） */
    @Idempotent
    @PostMapping
    public ApiResponse<KnowledgeBaseView> create(@RequestBody(required = false) CreateKnowledgeBaseRequest request) {
        return ApiResponse.ok(kbService.create(request));
    }

    /** 7.11 可见范围选择器选项 GET /api/knowledge_bases/acl_options（需 kb:read） */
    @GetMapping("/acl_options")
    public ApiResponse<AclOptionsResponse> aclOptions() {
        return ApiResponse.ok(aclOptionService.aclOptions());
    }

    /** 7.3 查询知识库详情 GET /api/knowledge_bases/{kbId} */
    @GetMapping("/{kbId}")
    public ApiResponse<KnowledgeBaseDetail> detail(@PathVariable String kbId) {
        return ApiResponse.ok(kbService.detail(kbId));
    }

    /** 7.4 修改知识库 PUT /api/knowledge_bases/{kbId}（需 kb:manage/owner + Idempotency-Key） */
    @Idempotent
    @PutMapping("/{kbId}")
    public ApiResponse<KnowledgeBaseView> update(@PathVariable String kbId,
                                            @RequestBody(required = false) UpdateKnowledgeBaseRequest request) {
        return ApiResponse.ok(kbService.update(kbId, request));
    }

    /** 7.5 删除知识库 DELETE /api/knowledge_bases/{kbId}（需创建人本人/知识库管理员/管理者/平台管理员 + X-Reauth-Token） */
    @Idempotent
    @DeleteMapping("/{kbId}")
    public ApiResponse<DeleteKnowledgeBaseResponse> delete(
            @PathVariable String kbId,
            @RequestHeader(value = "X-Reauth-Token", required = false) String reauthToken) {
        return ApiResponse.ok(kbService.delete(kbId, reauthToken));
    }

    /** 7.6 查询知识库内文档 GET /api/knowledge_bases/{kbId}/documents */
    @GetMapping("/{kbId}/documents")
    public ApiResponse<PageResult<DocumentSummary>> listDocuments(
            @PathVariable String kbId,
            @RequestParam(required = false) String parseStatus,
            @RequestParam(required = false) String indexStatus,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize) {
        return ApiResponse.ok(kbService.listDocuments(kbId, parseStatus, indexStatus, keyword, pageNum, pageSize));
    }

    /** 7.7 向知识库添加文档 POST /api/knowledge_bases/{kbId}/documents（202） */
    @Idempotent
    @PostMapping("/{kbId}/documents")
    public ResponseEntity<ApiResponse<AddDocumentsResponse>> addDocuments(
            @PathVariable String kbId,
            @RequestBody(required = false) AddDocumentsRequest request) {
        AddDocumentsResponse data = kbService.addDocuments(kbId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /** 7.8 从知识库移除文档 DELETE /api/knowledge_bases/{kbId}/documents/{documentId} */
    @Idempotent
    @DeleteMapping("/{kbId}/documents/{documentId}")
    public ApiResponse<RemoveDocumentResponse> removeDocument(@PathVariable String kbId,
                                                          @PathVariable String documentId) {
        return ApiResponse.ok(kbService.removeDocument(kbId, documentId));
    }

    /** 7.9 重建索引 POST /api/knowledge_bases/{kbId}/reindex_jobs（202） */
    @Idempotent
    @PostMapping("/{kbId}/reindex_jobs")
    public ResponseEntity<ApiResponse<ReindexResponse>> reindex(
            @PathVariable String kbId,
            @RequestBody(required = false) ReindexRequest request) {
        ReindexResponse data = kbService.reindex(kbId, request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /** 7.10 检索测试 POST /api/knowledge_bases/{kbId}/searches（只读，无需 Idempotency-Key） */
    @PostMapping("/{kbId}/searches")
    public ApiResponse<SearchResponse> search(@PathVariable String kbId,
                                         @RequestBody(required = false) SearchRequest request) {
        return ApiResponse.ok(searchService.search(kbId, request));
    }
}
