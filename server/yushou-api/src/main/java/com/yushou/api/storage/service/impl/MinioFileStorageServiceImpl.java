package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.http.Method;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * MinIO 对象存储适配器（对应 B 数据服务器 121.196.226.27:9000 / bucket yushou-prod）。
 *
 * <p>启用方式：设置 {@code yushou.storage.type=minio} 并提供 {@code MINIO_ACCESS_KEY} /
 * {@code MINIO_SECRET_KEY}（应用账号 yushou-app，仅 yushou-prod 读写删）；S3 访问采用
 * path-style（MinIO 默认），下载链接使用 MinIO 预签名 URL（无需经过后端下载端点）。</p>
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "yushou.storage.type", havingValue = "minio")
public class MinioFileStorageServiceImpl implements FileStorageService {

    private final StorageProperties properties;
    private final MinioClient client;

    public MinioFileStorageServiceImpl(StorageProperties properties) {
        this.properties = properties;
        this.client = buildClient(properties);
    }

    private static MinioClient buildClient(StorageProperties properties) {
        if (isBlank(properties.getEndpoint()) || isBlank(properties.getAccessKey()) || isBlank(properties.getSecretKey())) {
            throw new IllegalStateException(
                    "yushou.storage.type=minio requires MINIO_ENDPOINT, MINIO_ACCESS_KEY and MINIO_SECRET_KEY");
        }
        return MinioClient.builder()
                .endpoint(properties.getEndpoint().trim())
                .credentials(properties.getAccessKey().trim(), properties.getSecretKey())
                .region(properties.getRegion())
                .build();
    }

    @Override
    public void put(String objectKey, InputStream inputStream, long size, String contentType) {
        try {
            client.putObject(PutObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .stream(inputStream, size, -1)
                    .contentType(contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType)
                    .build());
        } catch (Exception e) {
            log.error("minio put failed, bucket={}, objectKey={}", properties.getBucket(), objectKey, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to store file to minio");
        }
    }

    @Override
    public InputStream get(String objectKey) {
        try {
            return client.getObject(GetObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
        } catch (Exception e) {
            log.error("minio get failed, bucket={}, objectKey={}", properties.getBucket(), objectKey, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to read file from minio");
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            client.removeObject(RemoveObjectArgs.builder()
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .build());
        } catch (Exception e) {
            log.warn("minio delete failed, bucket={}, objectKey={}, msg={}",
                    properties.getBucket(), objectKey, e.getMessage());
        }
    }

    @Override
    public String createDownloadUrl(Long fileId, String objectKey, String fileName, Duration ttl) {
        long seconds = Math.max(1, Math.min(ttl == null ? 600 : ttl.getSeconds(), 604800));
        try {
            return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET)
                    .bucket(properties.getBucket())
                    .object(objectKey)
                    .expiry((int) seconds, TimeUnit.SECONDS)
                    .build());
        } catch (Exception e) {
            log.error("minio presign failed, bucket={}, objectKey={}", properties.getBucket(), objectKey, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to create download url");
        }
    }

    @Override
    public boolean verifyDownloadUrl(Long fileId, String objectKey, long expiresAtEpochSeconds, String signature) {
        // MinIO 预签名 URL 由对象存储校验，不经过后端 /content 端点
        return false;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
