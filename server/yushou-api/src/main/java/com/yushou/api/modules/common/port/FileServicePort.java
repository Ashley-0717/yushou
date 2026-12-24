package com.yushou.api.modules.common.port;

import java.util.Optional;

/**
 * 文件服务（B1，14.1~14.3）端口：10.4 UPLOAD 来源校验录音 fileId，
 * 10.11 分发时获取文件元数据。
 */
public interface FileServicePort {

    /** 按租户 + fileId 查询文件元数据；文件不存在或已删除返回 empty。 */
    Optional<FileMeta> findById(String tenantId, String fileId);

    /**
     * @param status  文件状态：AVAILABLE / REJECTED
     * @param bizType 业务类型：MEETING_AUDIO / ATTACHMENT / DOCUMENT / EXPORT / IMAGE
     */
    record FileMeta(String fileId, String name, String mimeType, long sizeBytes, String status, String bizType) {
    }
}
