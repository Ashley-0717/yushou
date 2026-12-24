package com.yushou.api.document.dto;

/**
 * 8.6 生成文档摘要请求体：focus ≤500 字，可选；templateId 可选（模板表未落地，仅记录）。
 */
public record SummaryRequest(String focus, String templateId) {
}
