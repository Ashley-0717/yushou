package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;

/**
 * 本地文件存储适配器（默认实现）。
 *
 * <p>对象落在 {@code yushou.storage.root} 下，下载链接由本服务签名，
 * 指向 {@code GET /api/files/{fileId}/content?expires=...&signature=...}。</p>
 */
@Slf4j
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "yushou.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalFileStorageServiceImpl implements FileStorageService {

    private final StorageProperties properties;
    private final byte[] signKey;

    public LocalFileStorageServiceImpl(StorageProperties properties) {
        this.properties = properties;
        String configured = properties.getSignSecret() == null ? "" : properties.getSignSecret().trim();
        if (configured.isEmpty()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.signKey = random;
            log.warn("STORAGE_SIGN_SECRET(yushou.storage.sign-secret) 未配置，本地存储使用进程内随机签名密钥，"
                    + "重启后已签发下载链接失效；生产请通过环境变量显式配置");
        } else {
            this.signKey = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    @Override
    public void put(String objectKey, InputStream inputStream, long size, String contentType) {
        Path target = resolvePath(objectKey);
        try {
            Files.createDirectories(target.getParent());
            Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("local file store failed, objectKey={}", objectKey, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to store file object");
        }
    }

    @Override
    public InputStream get(String objectKey) {
        Path target = resolvePath(objectKey);
        if (!Files.exists(target)) {
            throw BizException.notFound("file object not found");
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException e) {
            log.error("local file read failed, objectKey={}", objectKey, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to read file object");
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            Files.deleteIfExists(resolvePath(objectKey));
        } catch (IOException e) {
            log.warn("local file delete failed, objectKey={}, msg={}", objectKey, e.getMessage());
        }
    }

    @Override
    public String createDownloadUrl(Long fileId, String objectKey, String fileName, Duration ttl) {
        long expires = java.time.Instant.now().plus(ttl).getEpochSecond();
        String signature = sign(fileId, objectKey, expires);
        String base = properties.getDownloadBaseUrl() == null ? "" : properties.getDownloadBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String encodedName = URLEncoder.encode(fileName == null ? "" : fileName, StandardCharsets.UTF_8);
        return base + "/api/files/" + fileId + "/content?expires=" + expires
                + "&signature=" + signature + "&name=" + encodedName;
    }

    @Override
    public boolean verifyDownloadUrl(Long fileId, String objectKey, long expiresAtEpochSeconds, String signature) {
        if (expiresAtEpochSeconds < java.time.Instant.now().getEpochSecond() || signature == null || signature.isBlank()) {
            return false;
        }
        String expected = sign(fileId, objectKey, expiresAtEpochSeconds);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    private String sign(Long fileId, String objectKey, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signKey, "HmacSHA256"));
            String payload = fileId + ":" + objectKey + ":" + expires;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign download url", e);
        }
    }

    /** 归一化并防止路径穿越。 */
    private Path resolvePath(String objectKey) {
        if (objectKey == null || objectKey.isBlank() || objectKey.contains("..")) {
            throw BizException.paramInvalid("invalid object key");
        }
        Path root = Paths.get(properties.getRoot()).toAbsolutePath().normalize();
        Path target = root.resolve(objectKey).normalize();
        if (!target.startsWith(root)) {
            throw BizException.paramInvalid("invalid object key");
        }
        return target;
    }
}
