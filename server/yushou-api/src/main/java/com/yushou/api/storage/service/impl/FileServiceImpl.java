package com.yushou.api.storage.service.impl;

import com.yushou.api.storage.service.FileService;
import com.yushou.api.storage.service.FileStorageService;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.security.FileSecurityScanner;
import com.yushou.api.storage.support.FileAccessChecker;
import com.yushou.api.storage.support.FileContentSanitizer;
import com.yushou.api.storage.support.StorageAuthSupport;
import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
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
public class FileServiceImpl implements FileService {

    private static final Set<String> BIZ_TYPES = Set.of("MEETING_AUDIO", "ATTACHMENT", "IMAGE", "DOCUMENT", "AVATAR");
    private static final String BIZ_TYPE_AVATAR = "AVATAR";
    private static final String STATUS_AVAILABLE = "AVAILABLE";
    private static final String TIP_AVATAR_TOO_LARGE = "头像不能超过 2MB";
    private static final String TIP_AVATAR_UNSUPPORTED = "头像仅支持 PNG、JPG、WEBP 格式";
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    private final FileObjectMapper fileObjectMapper;
    private final FileStorageService storageService;
    private final FileSecurityScanner securityScanner;
    private final StorageProperties properties;
    private final ObjectProvider<FileAccessChecker> accessCheckerProvider;
    private final ObjectProvider<FileContentSanitizer> contentSanitizerProvider;
    private final byte[] maskedSignKey;

    public FileServiceImpl(FileObjectMapper fileObjectMapper,
                           FileStorageService storageService,
                           FileSecurityScanner securityScanner,
                           StorageProperties properties,
                           ObjectProvider<FileAccessChecker> accessCheckerProvider,
                           ObjectProvider<FileContentSanitizer> contentSanitizerProvider) {
        this.fileObjectMapper = fileObjectMapper;
        this.storageService = storageService;
        this.securityScanner = securityScanner;
        this.properties = properties;
        this.accessCheckerProvider = accessCheckerProvider;
        this.contentSanitizerProvider = contentSanitizerProvider;
        String configured = properties.getSignSecret() == null ? "" : properties.getSignSecret().trim();
        if (configured.isEmpty()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.maskedSignKey = random;
        } else {
            this.maskedSignKey = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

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
        boolean avatar = BIZ_TYPE_AVATAR.equals(normalizedBizType);
        long size = file.getSize();
        long maxBytes = avatar ? properties.getAvatarMaxUploadBytes() : properties.getMaxUploadBytes();
        if (size > maxBytes) {
            if (avatar) {
                throw BizException.of(ErrorCode.PAYLOAD_TOO_LARGE,
                        "avatar size exceeds limit: " + maxBytes + " bytes", TIP_AVATAR_TOO_LARGE);
            }
            throw BizException.of(ErrorCode.PAYLOAD_TOO_LARGE,
                    "file size exceeds limit: " + maxBytes + " bytes");
        }
        String originalName = sanitizeFileName(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        if (avatar) {
            // 头像单独校验：仅 png/jpg/jpeg/webp，拒绝 svg/gif 等
            if (extension.isEmpty() || !properties.getAvatarAllowedExtensions().contains(extension)) {
                throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA,
                        "unsupported avatar file type: " + extension, TIP_AVATAR_UNSUPPORTED);
            }
        } else if (extension.isEmpty() || !properties.getAllowedExtensions().contains(extension)) {
            throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA, "unsupported file type: " + extension);
        }
        String mimeType = normalizeMimeType(file.getContentType());
        if (avatar) {
            String baseMime = baseMimeType(mimeType);
            if (!properties.getAvatarAllowedMimeTypes().contains(baseMime)) {
                throw BizException.of(ErrorCode.UNSUPPORTED_MEDIA,
                        "unsupported avatar mime type: " + mimeType, TIP_AVATAR_UNSUPPORTED);
            }
            mimeType = baseMime;
        }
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

    /** 14.3 获取短时下载链接；不记录链接本身到日志。L3 敏感文档对共享访问者签发脱敏副本链接。 */
    @Override
    public DownloadUrlResponse getDownloadUrl(Long fileId) {
        UserPrincipal principal = AuthContext.require();
        FileObject file = requireAccessible(fileId, principal);
        long ttlSeconds = properties.getDownloadUrlTtlSeconds();
        FileContentSanitizer sanitizer = contentSanitizerProvider.getIfAvailable();
        if (sanitizer != null && sanitizer.requiresMasking(principal, file)) {
            long expires = Instant.now().plusSeconds(ttlSeconds).getEpochSecond();
            String signature = signMasked(file.getId(), expires);
            String url = downloadBase() + "/api/files/" + file.getId()
                    + "/masked_content?expires=" + expires + "&signature=" + signature;
            String maskedName = sanitizer.maskedFileName(file.getName());
            log.info("masked file download url issued: tenantId={}, userId={}, fileId={}",
                    file.getTenantId(), principal.userId(), file.getId());
            return new DownloadUrlResponse(String.valueOf(file.getId()), maskedName, url, (int) ttlSeconds);
        }
        String url = createSignedDownloadUrl(file, file.getName());
        log.info("file download url issued: tenantId={}, userId={}, fileId={}",
                file.getTenantId(), principal.userId(), file.getId());
        return new DownloadUrlResponse(String.valueOf(file.getId()), file.getName(), url, (int) ttlSeconds);
    }

    /** 统一经后端签名下载端点输出：MinIO 预签名地址指向内网/白名单 9000 端口，浏览器无法直接访问。 */
    @Override
    public String createSignedDownloadUrl(FileObject file, String fileName) {
        long ttlSeconds = properties.getDownloadUrlTtlSeconds();
        long expires = Instant.now().plusSeconds(ttlSeconds).getEpochSecond();
        String signature = signContent(file.getId(), file.getObjectKey(), expires);
        String encodedName = URLEncoder.encode(fileName == null ? "" : fileName, StandardCharsets.UTF_8);
        return downloadBase() + "/api/files/" + file.getId() + "/content?expires=" + expires
                + "&signature=" + signature + "&name=" + encodedName;
    }

    /** 校验脱敏下载链接签名并生成脱敏副本内容；链接由 14.3 签发，浏览器直接打开无需携带 JWT。 */
    @Override
    public MaskedDownload openMaskedDownload(Long fileId, long expires, String signature) {
        if (fileId == null) {
            throw BizException.paramMissing("fileId is required");
        }
        if (expires < Instant.now().getEpochSecond() || signature == null || signature.isBlank()) {
            throw BizException.dataForbidden("masked download link is invalid or expired");
        }
        String expected = signMasked(fileId, expires);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            throw BizException.dataForbidden("masked download link is invalid or expired");
        }
        FileObject file = requireFile(fileId);
        FileContentSanitizer sanitizer = contentSanitizerProvider.getIfAvailable();
        if (sanitizer == null) {
            throw BizException.dataForbidden("masked download is not available");
        }
        FileContentSanitizer.SanitizedDownload masked = sanitizer.buildMasked(file);
        if (masked == null) {
            throw BizException.notFound("document not found for file: " + fileId);
        }
        log.info("masked file content served: tenantId={}, fileId={}", file.getTenantId(), file.getId());
        return new MaskedDownload(masked.fileName(), masked.mimeType(), masked.content());
    }

    /** 供后台任务（无登录态，如语音识别拉取录音）生成可访问的下载链接，有效期至少 1 小时。 */
    @Override
    public String createTaskDownloadUrl(long tenantId, long fileId) {
        FileObject file = requireFile(fileId);
        if (!Objects.equals(file.getTenantId(), tenantId)) {
            throw BizException.notFound("file not found: " + fileId);
        }
        long ttlSeconds = Math.max(properties.getDownloadUrlTtlSeconds(), 3600L);
        long expires = Instant.now().plusSeconds(ttlSeconds).getEpochSecond();
        String signature = signTask(file.getId(), file.getObjectKey(), expires);
        String encodedName = URLEncoder.encode(file.getName() == null ? "" : file.getName(), StandardCharsets.UTF_8);
        return downloadBase() + "/api/files/" + file.getId() + "/content?expires=" + expires
                + "&signature=" + signature + "&name=" + encodedName;
    }

    /** 签名下载链接校验（后端内容签名、旧本地存储签名或后台任务签名）；通过后交给 Controller 流式输出。 */
    @Override
    public FileObject verifySignedAccess(Long fileId, long expires, String signature) {
        FileObject file = requireFile(fileId);
        boolean valid = verifyContent(file.getId(), file.getObjectKey(), expires, signature)
                || storageService.verifyDownloadUrl(file.getId(), file.getObjectKey(), expires, signature)
                || verifyTask(file.getId(), file.getObjectKey(), expires, signature);
        if (!valid) {
            throw BizException.dataForbidden("download link is invalid or expired");
        }
        return file;
    }

    @Override
    public InputStream openContent(FileObject file) {
        return storageService.get(file.getObjectKey());
    }

    private String downloadBase() {
        String base = properties.getDownloadBaseUrl() == null ? "" : properties.getDownloadBaseUrl().trim();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    private String signMasked(Long fileId, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(maskedSignKey, "HmacSHA256"));
            String payload = "masked:" + fileId + ":" + expires;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign masked download url", e);
        }
    }

    /** 浏览器/导出/文档下载公网签名：绑定 fileId + objectKey + 过期时间，所有存储适配器一致。 */
    private String signContent(Long fileId, String objectKey, long expires) {
        return sign("content", fileId, objectKey, expires);
    }

    private boolean verifyContent(Long fileId, String objectKey, long expires, String signature) {
        return verify("content", fileId, objectKey, expires, signature);
    }

    /** 后台任务（ASR 拉取录音）公网下载链接签名：绑定 fileId + objectKey + 过期时间。 */
    private String signTask(Long fileId, String objectKey, long expires) {
        return sign("task", fileId, objectKey, expires);
    }

    private boolean verifyTask(Long fileId, String objectKey, long expires, String signature) {
        return verify("task", fileId, objectKey, expires, signature);
    }

    private String sign(String scope, Long fileId, String objectKey, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(maskedSignKey, "HmacSHA256"));
            String payload = scope + ":" + fileId + ":" + objectKey + ":" + expires;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("failed to sign download url", e);
        }
    }

    private boolean verify(String scope, Long fileId, String objectKey, long expires, String signature) {
        if (expires < Instant.now().getEpochSecond() || signature == null || signature.isBlank()) {
            return false;
        }
        String expected = sign(scope, fileId, objectKey, expires);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    /** 5.8 更新资料时校验头像文件归属与规格。 */
    @Override
    public FileObject requireAvatarFile(long tenantId, long uploaderId, long fileId) {
        FileObject file = fileObjectMapper.selectById(fileId);
        if (file == null || file.getDeletedAt() != null) {
            throw BizException.notFound("file not found: " + fileId);
        }
        if (!Objects.equals(file.getTenantId(), tenantId) || !Objects.equals(file.getUploaderId(), uploaderId)) {
            throw BizException.dataForbidden("avatar file does not belong to current user");
        }
        if (!STATUS_AVAILABLE.equals(file.getStatus())) {
            throw BizException.paramInvalid("avatar file is not available: " + fileId);
        }
        if (!BIZ_TYPE_AVATAR.equals(file.getBizType())) {
            throw BizException.paramInvalid("file bizType is not AVATAR: " + fileId);
        }
        long size = file.getSizeBytes() == null ? 0L : file.getSizeBytes();
        if (size <= 0 || size > properties.getAvatarMaxUploadBytes()) {
            throw BizException.paramInvalid("avatar file size out of allowed range: " + fileId);
        }
        String mime = baseMimeType(file.getMimeType());
        if (!properties.getAvatarAllowedMimeTypes().contains(mime)) {
            throw BizException.paramInvalid("avatar file mime type is not allowed: " + fileId);
        }
        return file;
    }

    /** 5.9 读取头像对象元数据（不做归属校验，由调用方核对是否当前头像）。 */
    @Override
    public FileObject findAvatarFile(long fileId) {
        FileObject file = fileObjectMapper.selectById(fileId);
        if (file == null || file.getDeletedAt() != null) {
            return null;
        }
        if (!STATUS_AVAILABLE.equals(file.getStatus()) || !BIZ_TYPE_AVATAR.equals(file.getBizType())) {
            return null;
        }
        return file;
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

    /** 去掉 MIME 参数（如 charset）并转小写，用于白名单比对。 */
    private static String baseMimeType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "";
        }
        String value = contentType.trim();
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi);
        }
        return value.trim().toLowerCase(Locale.ROOT);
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
