package com.yushou.api.storage.dto;

/** 下载链接响应（接口设计文档 14.3）。 */
public record DownloadUrlResponse(
        String fileId,
        String name,
        String downloadUrl,
        int expiresIn) {
}
