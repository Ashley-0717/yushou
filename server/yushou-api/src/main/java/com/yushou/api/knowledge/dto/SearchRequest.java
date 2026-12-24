package com.yushou.api.knowledge.dto;

/**
 * 7.10 检索测试请求体。
 */
public record SearchRequest(String query, Integer topK, String mode) {
}
