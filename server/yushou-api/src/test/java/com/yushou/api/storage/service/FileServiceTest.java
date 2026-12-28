package com.yushou.api.storage.service;

import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.security.FileSecurityScanner;
import com.yushou.api.storage.service.impl.FileServiceImpl;
import com.yushou.api.storage.support.FileAccessChecker;
import com.yushou.api.storage.support.FileContentSanitizer;
import com.yushou.api.storage.dto.DownloadUrlResponse;
import com.yushou.api.storage.dto.FileMetaResponse;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileServiceTest {

    private static final String TENANT = "1938471029384750000";
    private static final String USER = "1938471029384751001";

    private FileObjectMapper mapper;
    private FileStorageService storage;
    private FileSecurityScanner scanner;
    private StorageProperties properties;
    @SuppressWarnings("unchecked")
    private ObjectProvider<FileAccessChecker> accessCheckerProvider;
    @SuppressWarnings("unchecked")
    private ObjectProvider<FileContentSanitizer> contentSanitizerProvider;
    private FileService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mapper = mock(FileObjectMapper.class);
        storage = mock(FileStorageService.class);
        scanner = mock(FileSecurityScanner.class);
        accessCheckerProvider = mock(ObjectProvider.class);
        contentSanitizerProvider = mock(ObjectProvider.class);
        properties = new StorageProperties();
        properties.setMaxUploadBytes(1024);
        properties.setDownloadUrlTtlSeconds(600);
        service = new FileServiceImpl(mapper, storage, scanner, properties, accessCheckerProvider,
                contentSanitizerProvider);
        AuthContext.set(new UserPrincipal(USER, TENANT, "d-1", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of(), 0));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private FileObject storedFile(String uploader, String tenant) {
        FileObject file = new FileObject();
        file.setId(1938471029384754001L);
        file.setTenantId(Long.parseLong(tenant));
        file.setUploaderId(Long.parseLong(uploader));
        file.setBizType("MEETING_AUDIO");
        file.setName("产品评审会录音.m4a");
        file.setMimeType("audio/mp4");
        file.setSizeBytes(48234496L);
        file.setSha256("abc");
        file.setBucket("yushou-prod");
        file.setObjectKey(tenant + "/202612/1938471029384754001");
        file.setStatus("AVAILABLE");
        file.setCreatedAt(OffsetDateTime.of(2026, 12, 23, 7, 10, 0, 0, ZoneOffset.UTC));
        file.setUpdatedAt(file.getCreatedAt());
        return file;
    }

    @Test
    void uploadSuccessComputesShaAndPersistsMeta() {
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        MultipartFile multipart = new MockMultipartFile("file", "notes.txt", "text/plain", content);
        when(scanner.scan("notes.txt", "text/plain", 5)).thenReturn(true);

        FileMetaResponse result = service.upload(multipart, "ATTACHMENT");

        assertThat(result.fileId()).isNotBlank();
        assertThat(result.name()).isEqualTo("notes.txt");
        assertThat(result.mimeType()).isEqualTo("text/plain");
        assertThat(result.sizeBytes()).isEqualTo(5L);
        assertThat(result.sha256()).isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        assertThat(result.status()).isEqualTo("AVAILABLE");
        assertThat(result.bizType()).isEqualTo("ATTACHMENT");
        assertThat(result.createdAt()).isNotNull();

        ArgumentCaptor<FileObject> captor = ArgumentCaptor.forClass(FileObject.class);
        verify(mapper).insert(captor.capture());
        FileObject saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(Long.parseLong(TENANT));
        assertThat(saved.getUploaderId()).isEqualTo(Long.parseLong(USER));
        assertThat(saved.getBucket()).isEqualTo("yushou-prod");
        assertThat(saved.getObjectKey())
                .matches(TENANT + "/uploads/\\d{6}/" + saved.getId() + "/original\\.txt");
        verify(storage).put(eq(saved.getObjectKey()), any(InputStream.class), eq(5L), eq("text/plain"));
    }

    @Test
    void uploadRejectsMissingFileAndBadBizType() {
        assertThatThrownBy(() -> service.upload(null, "ATTACHMENT"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0401");

        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", "a".getBytes());
        assertThatThrownBy(() -> service.upload(file, "OTHER"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        assertThatThrownBy(() -> service.upload(file, ""))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0401");
        verifyNoInteractions(storage, mapper);
    }

    @Test
    void uploadRejectsUnsupportedExtensionAndOversize() {
        MockMultipartFile exe = new MockMultipartFile("file", "virus.exe", "application/octet-stream", "x".getBytes());
        assertThatThrownBy(() -> service.upload(exe, "ATTACHMENT"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0410");

        properties.setMaxUploadBytes(3);
        MockMultipartFile big = new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes());
        assertThatThrownBy(() -> service.upload(big, "ATTACHMENT"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0404");
        verifyNoInteractions(storage, mapper);
    }

    @Test
    void uploadSecurityScanFailureDeletesStoredObject() {
        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes());
        when(scanner.scan("a.txt", "text/plain", 5)).thenReturn(false);

        assertThatThrownBy(() -> service.upload(file, "ATTACHMENT"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0421");
        verify(storage).delete(anyString());
        verify(mapper, never()).insert(any(FileObject.class));
    }

    @Test
    void getMetaAllowsOwnerAndRejectsOthersOrOtherTenant() {
        FileObject ownerFile = storedFile(USER, TENANT);
        when(mapper.selectById(ownerFile.getId())).thenReturn(ownerFile);
        FileMetaResponse meta = service.getMeta(ownerFile.getId());
        assertThat(meta.fileId()).isEqualTo(String.valueOf(ownerFile.getId()));
        assertThat(meta.createdAt()).isEqualTo(java.time.LocalDateTime.of(2026, 12, 23, 7, 10, 0));

        FileObject othersFile = storedFile("999", TENANT);
        when(mapper.selectById(othersFile.getId())).thenReturn(othersFile);
        assertThatThrownBy(() -> service.getMeta(othersFile.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");

        FileObject otherTenant = storedFile(USER, "888");
        when(mapper.selectById(otherTenant.getId())).thenReturn(otherTenant);
        assertThatThrownBy(() -> service.getMeta(otherTenant.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0303");

        when(mapper.selectById(404L)).thenReturn(null);
        assertThatThrownBy(() -> service.getMeta(404L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0420");
    }

    @Test
    void accessCheckerCanGrantNonOwner() {
        FileObject file = storedFile("999", TENANT);
        when(mapper.selectById(file.getId())).thenReturn(file);
        FileAccessChecker checker = mock(FileAccessChecker.class);
        when(checker.canAccess(anyLong(), anyLong(), eq(file))).thenReturn(true);
        when(accessCheckerProvider.getIfAvailable()).thenReturn(checker);

        assertThat(service.getMeta(file.getId()).fileId()).isEqualTo(String.valueOf(file.getId()));
    }

    @Test
    void downloadUrlReturnsSignedLinkAndChecksAccess() {
        FileObject file = storedFile(USER, TENANT);
        when(mapper.selectById(file.getId())).thenReturn(file);

        DownloadUrlResponse response = service.getDownloadUrl(file.getId());
        assertThat(response.fileId()).isEqualTo(String.valueOf(file.getId()));
        // 所有存储适配器统一走后端签名下载端点，避免浏览器直连内网 MinIO
        assertThat(response.downloadUrl())
                .startsWith("/api/files/" + file.getId() + "/content?expires=");
        assertThat(response.downloadUrl()).contains("&signature=");
        assertThat(response.expiresIn()).isEqualTo(600);
        verify(storage, never()).createDownloadUrl(anyLong(), anyString(), anyString(), any());

        String query = response.downloadUrl().substring(response.downloadUrl().indexOf('?') + 1);
        String[] params = query.split("&");
        long expires = Long.parseLong(params[0].substring("expires=".length()));
        String signature = params[1].substring("signature=".length());
        assertThat(service.verifySignedAccess(file.getId(), expires, signature).getId()).isEqualTo(file.getId());

        when(storage.verifyDownloadUrl(file.getId(), file.getObjectKey(), 123L, "sig")).thenReturn(false);
        assertThatThrownBy(() -> service.verifySignedAccess(file.getId(), 123L, "sig"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");
    }

    @Test
    void taskDownloadUrlUsesPublicSignedEndpointAndIsVerifiable() {
        FileObject file = storedFile(USER, TENANT);
        when(mapper.selectById(file.getId())).thenReturn(file);
        properties.setDownloadBaseUrl("https://yushou.example.com/");

        String url = service.createTaskDownloadUrl(Long.parseLong(TENANT), file.getId());
        assertThat(url).startsWith("https://yushou.example.com/api/files/" + file.getId() + "/content?expires=");
        assertThat(url).contains("&signature=");
        String query = url.substring(url.indexOf('?') + 1);
        String[] params = query.split("&");
        long expires = Long.parseLong(params[0].substring("expires=".length()));
        String signature = params[1].substring("signature=".length());
        assertThat(service.verifySignedAccess(file.getId(), expires, signature).getId()).isEqualTo(file.getId());
        assertThatThrownBy(() -> service.verifySignedAccess(file.getId(), expires, "bad"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");
    }

    @Test
    void sensitiveDownloadIssuesMaskedLinkAndServesMaskedContent() {
        FileObject file = storedFile(USER, TENANT);
        when(mapper.selectById(file.getId())).thenReturn(file);
        FileContentSanitizer sanitizer = mock(FileContentSanitizer.class);
        when(sanitizer.requiresMasking(any(), eq(file))).thenReturn(true);
        when(sanitizer.maskedFileName(file.getName())).thenReturn("产品评审会录音-脱敏.txt");
        when(sanitizer.buildMasked(file)).thenReturn(new FileContentSanitizer.SanitizedDownload(
                "产品评审会录音-脱敏.txt", "text/plain;charset=UTF-8",
                "手机号 138****1234".getBytes(StandardCharsets.UTF_8)));
        when(contentSanitizerProvider.getIfAvailable()).thenReturn(sanitizer);

        DownloadUrlResponse response = service.getDownloadUrl(file.getId());
        assertThat(response.name()).isEqualTo("产品评审会录音-脱敏.txt");
        assertThat(response.downloadUrl()).contains("/api/files/" + file.getId() + "/masked_content?expires=");

        String query = response.downloadUrl().substring(response.downloadUrl().indexOf('?') + 1);
        String[] params = query.split("&");
        long expires = Long.parseLong(params[0].substring("expires=".length()));
        String signature = params[1].substring("signature=".length());
        FileService.MaskedDownload masked = service.openMaskedDownload(file.getId(), expires, signature);
        assertThat(masked.fileName()).isEqualTo("产品评审会录音-脱敏.txt");
        assertThat(new String(masked.content(), StandardCharsets.UTF_8)).isEqualTo("手机号 138****1234");

        assertThatThrownBy(() -> service.openMaskedDownload(file.getId(), expires, "bad-signature"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");
        verify(storage, never()).createDownloadUrl(anyLong(), anyString(), anyString(), any());
    }

    // ===== B1-1：bizType=AVATAR 上传规则 =====

    @Test
    void uploadAvatarAcceptsPngWithinLimit() {
        byte[] content = "fake-png".getBytes(StandardCharsets.UTF_8);
        MultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", content);
        when(scanner.scan("avatar.png", "image/png", content.length)).thenReturn(true);

        FileMetaResponse result = service.upload(file, "AVATAR");

        assertThat(result.bizType()).isEqualTo("AVATAR");
        assertThat(result.mimeType()).isEqualTo("image/png");
        assertThat(result.status()).isEqualTo("AVAILABLE");
        ArgumentCaptor<FileObject> captor = ArgumentCaptor.forClass(FileObject.class);
        verify(mapper).insert(captor.capture());
        assertThat(captor.getValue().getBizType()).isEqualTo("AVATAR");
        assertThat(captor.getValue().getObjectKey()).endsWith("/original.png");
    }

    @Test
    void uploadAvatarStripsCharsetFromMime() {
        byte[] content = "fake-jpeg".getBytes(StandardCharsets.UTF_8);
        MultipartFile file = new MockMultipartFile("file", "avatar.jpg", "image/jpeg; charset=UTF-8", content);
        when(scanner.scan("avatar.jpg", "image/jpeg", content.length)).thenReturn(true);

        FileMetaResponse result = service.upload(file, "AVATAR");

        assertThat(result.mimeType()).isEqualTo("image/jpeg");
    }

    @Test
    void uploadAvatarRejectsOversizeWithA0404AndTip() {
        properties.setAvatarMaxUploadBytes(4);
        MultipartFile file = new MockMultipartFile("file", "avatar.png", "image/png", "hello".getBytes());

        assertThatThrownBy(() -> service.upload(file, "AVATAR"))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException be = (BizException) e;
                    assertThat(be.getErrorCode()).isEqualTo("A0404");
                    assertThat(be.getUserTip()).isEqualTo("头像不能超过 2MB");
                });
        verifyNoInteractions(storage, mapper);
    }

    @Test
    void uploadAvatarRejectsSvgGifAndNonImageMimeWithA0410() {
        MockMultipartFile svg = new MockMultipartFile("file", "a.svg", "image/svg+xml", "<svg/>".getBytes());
        MockMultipartFile gif = new MockMultipartFile("file", "a.gif", "image/gif", "GIF89a".getBytes());
        MockMultipartFile disguised = new MockMultipartFile("file", "a.png", "application/octet-stream", "x".getBytes());
        MockMultipartFile gifMime = new MockMultipartFile("file", "a.png", "image/gif", "x".getBytes());

        for (MultipartFile file : new MultipartFile[]{svg, gif, disguised, gifMime}) {
            assertThatThrownBy(() -> service.upload(file, "AVATAR"))
                    .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0410");
        }
        verifyNoInteractions(storage, mapper);
    }

    @Test
    void uploadNonAvatarStillUsesGlobalLimit() {
        // 非 AVATAR 业务类型不受 2MB 头像上限约束（测试用全局上限 1024 字节）
        properties.setMaxUploadBytes(1024);
        properties.setAvatarMaxUploadBytes(4);
        byte[] content = "0123456789".getBytes(StandardCharsets.UTF_8);
        MultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain", content);
        when(scanner.scan("notes.txt", "text/plain", content.length)).thenReturn(true);

        FileMetaResponse result = service.upload(file, "ATTACHMENT");
        assertThat(result.bizType()).isEqualTo("ATTACHMENT");
    }

    // ===== B1-2：头像文件归属与规格校验 =====

    private FileObject avatarFile(String uploader, String tenant) {
        FileObject file = storedFile(uploader, tenant);
        file.setBizType("AVATAR");
        file.setName("avatar.jpg");
        file.setMimeType("image/jpeg");
        file.setSizeBytes(1024L);
        return file;
    }

    @Test
    void requireAvatarFileAcceptsValidUpload() {
        FileObject file = avatarFile(USER, TENANT);
        when(mapper.selectById(file.getId())).thenReturn(file);

        FileObject result = service.requireAvatarFile(Long.parseLong(TENANT), Long.parseLong(USER), file.getId());
        assertThat(result).isSameAs(file);
    }

    @Test
    void requireAvatarFileRejectsMissingCrossTenantNonOwnerAndBadSpec() {
        long tenantId = Long.parseLong(TENANT);
        long userId = Long.parseLong(USER);

        when(mapper.selectById(404L)).thenReturn(null);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, 404L))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0420");

        FileObject otherTenant = avatarFile(USER, "888");
        when(mapper.selectById(otherTenant.getId())).thenReturn(otherTenant);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, otherTenant.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");

        FileObject otherOwner = avatarFile("999", TENANT);
        when(mapper.selectById(otherOwner.getId())).thenReturn(otherOwner);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, otherOwner.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");

        FileObject wrongBizType = avatarFile(USER, TENANT);
        wrongBizType.setBizType("IMAGE");
        when(mapper.selectById(wrongBizType.getId())).thenReturn(wrongBizType);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, wrongBizType.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        FileObject oversize = avatarFile(USER, TENANT);
        oversize.setSizeBytes(2L * 1024 * 1024 + 1);
        when(mapper.selectById(oversize.getId())).thenReturn(oversize);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, oversize.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        FileObject badMime = avatarFile(USER, TENANT);
        badMime.setMimeType("image/svg+xml");
        when(mapper.selectById(badMime.getId())).thenReturn(badMime);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, badMime.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");

        FileObject unavailable = avatarFile(USER, TENANT);
        unavailable.setStatus("REJECTED");
        when(mapper.selectById(unavailable.getId())).thenReturn(unavailable);
        assertThatThrownBy(() -> service.requireAvatarFile(tenantId, userId, unavailable.getId()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
    }

    @Test
    void findAvatarFileReturnsOnlyAvailableAvatar() {
        FileObject ok = avatarFile(USER, TENANT);
        when(mapper.selectById(ok.getId())).thenReturn(ok);
        assertThat(service.findAvatarFile(ok.getId())).isSameAs(ok);

        FileObject image = avatarFile(USER, TENANT);
        image.setBizType("IMAGE");
        when(mapper.selectById(image.getId())).thenReturn(image);
        assertThat(service.findAvatarFile(image.getId())).isNull();

        when(mapper.selectById(404L)).thenReturn(null);
        assertThat(service.findAvatarFile(404L)).isNull();
    }
}
