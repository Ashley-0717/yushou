package com.yushou.api.document.dto;

import com.yushou.api.document.service.ParseModels.ParseBlock;
import com.yushou.api.document.service.ParseModels.ParseWarning;

import java.util.List;

/**
 * 8.5 解析结果：解析未完成时 parseStatus=PARSING 且 blocks 为空（HTTP 200）。
 */
public record ParseResultResponse(
        String documentId,
        String parseStatus,
        int pageCount,
        boolean ocrUsed,
        String parserVersion,
        List<ParseBlock> blocks,
        List<ParseWarning> warnings,
        long elapsedMs) {
}
