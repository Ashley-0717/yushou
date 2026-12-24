package com.yushou.api.knowledge.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 7.3 知识库详情的索引信息。
 */
public record IndexInfo(
        String status,
        int indexVersion,
        String lastIndexedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String failedReason) {
}
