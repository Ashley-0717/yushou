package com.yushou.api.document.dto;

import java.util.List;

/**
 * 8.4 批量删除文档请求：一次提交多个文档，汇总生成一张 DOCUMENT_DELETE 确认单。
 */
public record DocumentBatchDeleteRequest(List<String> documentIds) {
}
