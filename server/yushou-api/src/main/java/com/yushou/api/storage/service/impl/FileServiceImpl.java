package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.service.FileService;
import com.yushou.api.storage.service.FileStorageService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.security.FileSecurityScanner;
import com.yushou.api.storage.support.FileAccessChecker;
import com.yushou.api.storage.support.StorageAuthSupport;
import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 文件元数据与下载服务（接口设计文档 14.1~14.3）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileServiceImpl implements FileService {

    private static final Set<String> BIZ_TYPES = Set.of("MEETING_AUDIO", "ATTACHMENT", "IMAGE", "DOCUMENT");
    private static final String STATUS_AVAILABLE = "AVAILABLE";
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService storageService;
    private final FileSecurityScanner securityScanner;
    private final StorageProperties properties;
    private final ObjectProvider<FileAccessChecker> accessCheckerProvider;

    /** 14.1 上传文件：校验类型/大小 → SHA-256 → 存储 → 安全扫描 → 落库 file_object。 */
    @Override
    public FileMetaResponse upload(MultipartFile file, String bizType) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = StorageAuthSupport.tenantId(principal.tenantId());
        long uploaderId = StorageAuthSupport.userId(principal.userId());

        if (file == null || file.isEmpty()) {
            throw BizException.paramMissing("file is required");
        }
        String normalizedBizType = validateBizType(bizType);
        long size = file.getSize();
        if (size > properties.getMaxUploadBytes()) {
            throw BizException.of(ErrorCode.PAYLOAD_TOO_LARGE,
                    "file size exceeds limit: " + properties.getMaxUploadBytes() + " bytes");
        }
        String originalName = sanitizeFileName(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        if (extension.isEmpty() || !properties.getAllowedExtensions().contains(extension)) {
            throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA, "unsupported file type: " + extension);
        }
        String mimeType = normalizeMimeType(file.getContentType());
        String sha256 = sha256(file);

        long fileId = IdWorker.getId();
        // 对象键规范见《09_数据库设计文档》：{tenantId}/uploads/{yyyyMM}/{fileId}/original.{ext}
        String objectKey = tenantId + "/uploads/" + OffsetDateTime.now(ZoneOffset.UTC).format(MONTH_FORMATTER)
                + "/" + fileId + "/original." + extension;
        try (InputStream in = file.getInputStream()) {
            storageService.put(objectKey, in, size, mimeType);
        } catch (IOException e) {
            log.error("read upload stream failed, fileId={}", fileId, e);
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to read uploaded file");
        }

        try {
            if (!securityScanner.scan(originalName, mimeType, size)) {
                storageService.delete(objectKey);
                throw BizException.of(ErrorCode.FILE_REJECTED, "file rejected by security scan");
            }
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            FileObject entity = new FileObject();
            entity.setId(fileId);
            entity.setTenantId(tenantId);
            entity.setUploaderId(uploaderId);
            entity.setBizType(normalizedBizType);
            entity.setName(originalName);
            entity.setMimeType(mimeType);
            entity.setSizeBytes(size);
            entity.setSha256(sha256);
            entity.setBucket(properties.getBucket());
            entity.setObjectKey(objectKey);
            entity.setStatus(STATUS_AVAILABLE);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            fileObjectMapper.insert(entity);
            return toResponse(entity);
        } catch (RuntimeException e) {
            // 落库失败时补偿删除对象，避免孤立文件
            if (!(e instanceof BizException be && ErrorCode.FILE_REJECTED.getCode().equals(be.getErrorCode()))) {
                storageService.delete(objectKey);
            }
            throw e;
        }
    }

    /** 14.2 查询文件元数据。 */
    @Override
    public FileMetaResponse getMeta(Long fileId) {
        UserPrincipal principal = AuthContext.require();
        FileObject file = requireAccessible(fileId, principal);
        return toResponse(file);
    }

    /** 14.3 获取短时下载链接；不记录链接本身到日志。 */
    @Override
    public DownloadUrlResponse getDownloadUrl(Long fileId) {
        UserPrincipal principal = AuthContext.require();
        FileObject file = requireAccessible(fileId, principal);
        long ttlSeconds = properties.getDownloadUrlTtlSeconds();
        String url = storageService.createDownloadUrl(file.getId(), file.getObjectKey(), file.getName(),
                Duration.ofSeconds(ttlSeconds));
        log.info("file download url issued: tenantId={}, userId={}, fileId={}",
                file.getTenantId(), principal.userId(), file.getId());
        return new DownloadUrlResponse(String.valueOf(file.getId()), file.getName(), url, (int) ttlSeconds);
    }

    /** 本地存储适配器的签名链接校验；通过后交给 Controller 流式输出。 */
    @Override
    public FileObject verifySignedAccess(Long fileId, long expires, String signature) {
        FileObject file = requireFile(fileId);
        if (!storageService.verifyDownloadUrl(file.getId(), file.getObjectKey(), expires, signature)) {
            throw BizException.dataForbidden("download link is invalid or expired");
        }
        return file;
    }

    @Override
    public InputStream openContent(FileObject file) {
        return storageService.get(file.getObjectKey());
    }

    private FileObject requireAccessible(Long fileId, UserPrincipal principal) {
        long tenantId = StorageAuthSupport.tenantId(principal.tenantId());
        long userId = StorageAuthSupport.userId(principal.userId());
        FileObject file = requireFile(fileId);
        if (!Objects.equals(file.getTenantId(), tenantId)) {
            throw BizException.of(ErrorCode.CROSS_TENANT, "file belongs to another tenant");
        }
        if (Objects.equals(file.getUploaderId(), userId)) {
            return file;
        }
        FileAccessChecker checker = accessCheckerProvider.getIfAvailable();
        if (checker != null && checker.canAccess(tenantId, userId, file)) {
            return file;
        }
        throw BizException.dataForbidden("no permission to access file: " + fileId);
    }

    private FileObject requireFile(Long fileId) {
        if (fileId == null) {
            throw BizException.paramMissing("fileId is required");
        }
        FileObject file = fileObjectMapper.selectById(fileId);
        if (file == null || file.getDeletedAt() != null) {
            throw BizException.notFound("file not found: " + fileId);
        }
        return file;
    }

    private String validateBizType(String bizType) {
        if (bizType == null || bizType.isBlank()) {
            throw BizException.paramMissing("bizType is required");
        }
        String normalized = bizType.trim().toUpperCase(Locale.ROOT);
        if (!BIZ_TYPES.contains(normalized)) {
            throw BizException.paramInvalid("unsupported bizType: " + bizType);
        }
        return normalized;
    }

    private static String sanitizeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "unnamed";
        }
        String name = original.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "");
        if (name.isBlank()) {
            return "unnamed";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String normalizeMimeType(String contentType) {
        return contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType;
    }

    private static String sha256(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException e) {
            throw BizException.of(ErrorCode.STORAGE_FAILED, "failed to read uploaded file");
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static FileMetaResponse toResponse(FileObject entity) {
        return new FileMetaResponse(
                String.valueOf(entity.getId()),
                entity.getName(),
                entity.getMimeType(),
                entity.getSizeBytes(),
                entity.getSha256(),
                entity.getStatus(),
                entity.getBizType(),
                entity.getCreatedAt() == null ? null
                        : entity.getCreatedAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
    }
}
