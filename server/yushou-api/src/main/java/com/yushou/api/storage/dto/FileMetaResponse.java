package com.yushou.api.storage.dto;

import java.time.LocalDateTime;

/** 文件元数据（接口设计文档 3.4 FileMeta / 14.1）。 */
public record FileMetaResponse(
        String fileId,
        String name,
        String mimeType,
        Long sizeBytes,
        String sha256,
        String status,
        String bizType,
        LocalDateTime createdAt) {
}
