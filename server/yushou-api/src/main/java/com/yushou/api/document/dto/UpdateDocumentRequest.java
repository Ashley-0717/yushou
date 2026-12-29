package com.yushou.api.document.dto;

/**
 * 8.3.1 修改文档信息请求体：字段均可选（未传不改），version 必填用于乐观锁。
 */
public record UpdateDocumentRequest(
        String name,
        String sensitivityLevel,
        Integer version) {
}
