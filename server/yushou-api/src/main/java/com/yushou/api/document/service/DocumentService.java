package com.yushou.api.document.service;

import com.yushou.api.document.dto.DocumentBatchDeleteRequest;
import com.yushou.api.document.dto.DocumentBatchDeleteResponse;
import com.yushou.api.document.dto.DocumentDeleteOutcome;
import com.yushou.api.document.dto.DocumentSummaryDetailView;
import com.yushou.api.document.dto.DocumentSummaryView;
import com.yushou.api.document.dto.DocumentView;
import com.yushou.api.document.dto.ParseResultResponse;
import com.yushou.common.api.PageResult;
import org.springframework.web.multipart.MultipartFile;

/**
 * 第八章文档处理：8.1 上传、8.2 我的文档、8.3 详情、8.4 删除（创建待确认单）、8.5 解析结果。
 * 上传落 MinIO + file_object + document 后，事务提交再异步触发解析（见 DocumentParseService）。
 */
public interface DocumentService {

    // ------------------------------------------------------------------ 8.1 上传文档

    DocumentView upload(MultipartFile file, String sensitivityLevelRaw, String kbIdRaw, String nameRaw);

    // ------------------------------------------------------------------ 8.2 查询我的文档

    PageResult<DocumentSummaryView> list(String keyword, String fileTypeRaw, String parseStatusRaw,
                                         String sensitivityRaw, String kbIdRaw,
                                         Integer pageNum, Integer pageSize,
                                         String sortByRaw, String sortOrderRaw);

    // ------------------------------------------------------------------ 8.3 文档详情

    DocumentView detail(String documentIdRaw);

    /** 8.3.1 修改文档信息（名称/密级；乐观锁 version） */
    DocumentView update(String documentIdRaw, com.yushou.api.document.dto.UpdateDocumentRequest request);

    // ------------------------------------------------------------------ 8.4 删除文档（进入确认单）

    DocumentDeleteOutcome delete(String documentIdRaw);

    /** 8.4 批量删除：一次提交多个文档，汇总为一张 DOCUMENT_DELETE 确认单 */
    DocumentBatchDeleteResponse batchDelete(DocumentBatchDeleteRequest request);

    // ------------------------------------------------------------------ 8.6 最新摘要（详情弹窗查看）

    DocumentSummaryDetailView latestSummary(String documentIdRaw);

    // ------------------------------------------------------------------ 8.5 解析结果

    ParseResultResponse parseResult(String documentIdRaw, Integer pageNo, String blockTypeRaw);
}
