package com.yushou.api.knowledge.dto;

import java.util.List;

/**
 * 7.10 检索测试响应。
 */
public record SearchResponse(List<SearchChunk> chunks, long elapsedMs) {
}
