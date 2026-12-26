package com.yushou.api.storage.service;

import java.io.InputStream;
import java.time.Duration;

/**
 * 对象存储适配接口（接口设计文档 2.11 / 14.1~14.3）。
 *
 * <p>默认实现为本地文件存储 LocalFileStorageServiceImpl；MinIO 实现已在仓库，
 * 切换只需设置 STORAGE_TYPE=minio 与 MINIO_SECRET_KEY，无需新增实现。</p>
 */
public interface FileStorageService {

    /** 写入对象；objectKey 形如 {tenantId}/{yyyyMM}/{fileId}。 */
    void put(String objectKey, InputStream inputStream, long size, String contentType);

    /** 读取对象内容。 */
    InputStream get(String objectKey);

    /** 删除对象（扫描不通过或补偿时使用）。 */
    void delete(String objectKey);

    /** 生成短时下载链接。 */
    String createDownloadUrl(Long fileId, String objectKey, String fileName, Duration ttl);

    /** 校验下载链接签名与有效期（本地存储适配器使用；外部预签名 URL 直接返回 false 即可）。 */
    boolean verifyDownloadUrl(Long fileId, String objectKey, long expiresAtEpochSeconds, String signature);
}
