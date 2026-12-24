package com.yushou.api.document.dto;

import java.util.List;

/**
 * 8.7 多文档比对请求体：documentIds 2~5 份；dimensions 可选；instruction ≤500 字。
 */
public record ComparisonRequest(List<String> documentIds, List<String> dimensions, String instruction) {
}
