package com.yushou.api.document.dto;

/**
 * 8.4 删除文档结果：accepted=true 表示已创建/复用待确认单（HTTP 202）；
 * accepted=false 表示文档已删除，按幂等成功返回（HTTP 200）。
 */
public record DocumentDeleteOutcome(
        boolean accepted,
        String confirmationId,
        String status,
        String expiresAt,
        String documentId,
        boolean deleted) {
}
