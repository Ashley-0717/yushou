package com.yushou.api.document.dto;

import java.util.List;

/**
 * 8.8 生成文档初稿请求体：instruction 必填 ≤2000 字；参考文档最多 5 份；outputFormat=DOCX/PDF；lengthHint=SHORT/MEDIUM/LONG。
 */
public record DraftRequest(
        String instruction,
        List<String> referenceDocumentIds,
        String templateId,
        String outputFormat,
        String lengthHint) {
}
