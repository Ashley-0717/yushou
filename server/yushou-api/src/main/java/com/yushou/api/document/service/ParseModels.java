package com.yushou.api.document.service;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 文档解析产物（8.5 解析结果的数据结构，结构块字段与接口文档一致）。
 */
public final class ParseModels {

    private ParseModels() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ParseBlock(
            String blockId,
            String blockType,
            int pageNo,
            String sectionPath,
            String text,
            String confidence,
            List<List<String>> table) {
    }

    public record ParseWarning(int pageNo, String message) {
    }

    public record ParseOutcome(
            List<ParseBlock> blocks,
            int pageCount,
            boolean ocrUsed,
            String parserVersion,
            List<ParseWarning> warnings,
            long elapsedMs) {
    }
}
