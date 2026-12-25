package com.yushou.api.knowledge.service;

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
import com.yushou.api.knowledge.dto.UpdateKnowledgeBaseRequest;
import com.yushou.common.api.PageResult;

/**
 * 第七章 知识库与检索：7.1~7.9（7.10 检索测试见 KbSearchService）。
 * 所有操作严格按 tenantId 隔离；管理动作需 kb:manage 或知识库 owner；删除需 X-Reauth-Token。
 */
public interface KnowledgeBaseService {

    // ------------------------------------------------------------------ 7.1 列表

    PageResult<KnowledgeBaseView> list(String keyword, String sensitivityLevel, Boolean enabled,
                                       Integer pageNum, Integer pageSize,
                                       String sortBy, String sortOrder);

    // ------------------------------------------------------------------ 7.2 创建

    KnowledgeBaseView create(CreateKnowledgeBaseRequest request);

    // ------------------------------------------------------------------ 7.3 详情

    KnowledgeBaseDetail detail(String kbIdRaw);

    // ------------------------------------------------------------------ 7.4 修改

    KnowledgeBaseView update(String kbIdRaw, UpdateKnowledgeBaseRequest request);

    // ------------------------------------------------------------------ 7.5 删除

    DeleteKnowledgeBaseResponse delete(String kbIdRaw, String reauthToken);

    // ------------------------------------------------------------------ 7.6 知识库内文档列表

    PageResult<DocumentSummary> listDocuments(String kbIdRaw, String parseStatus, String indexStatus,
                                              String keyword, Integer pageNum, Integer pageSize);

    // ------------------------------------------------------------------ 7.7 添加文档

    AddDocumentsResponse addDocuments(String kbIdRaw, AddDocumentsRequest request);

    // ------------------------------------------------------------------ 7.8 移除文档

    RemoveDocumentResponse removeDocument(String kbIdRaw, String documentIdRaw);

    // ------------------------------------------------------------------ 7.9 重建索引

    ReindexResponse reindex(String kbIdRaw, ReindexRequest request);
}
