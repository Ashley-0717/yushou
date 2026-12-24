package com.yushou.api.knowledge.dto;

/**
 * 7.9 重建索引响应（HTTP 202）。
 */
public record ReindexResponse(String reindexJobId, String kbId, String status) {
}
