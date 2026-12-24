package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 7.7 向知识库添加文档请求体（1~50 个）。
 */
public record AddDocumentsRequest(List<String> documentIds) {
}
