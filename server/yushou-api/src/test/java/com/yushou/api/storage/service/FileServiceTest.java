package com.yushou.api.storage.service;

import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.security.FileSecurityScanner;
import com.yushou.api.storage.service.impl.FileServiceImpl;
import com.yushou.api.storage.support.FileAccessChecker;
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
import java.time.Duration;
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
    private FileService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        mapper = mock(FileObjectMapper.class);
        storage = mock(FileStorageService.class);
        scanner = mock(FileSecurityScanner.class);
        accessCheckerProvider = mock(ObjectProvider.class);
        properties = new StorageProperties();
        properties.setMaxUploadBytes(1024);
        properties.setDownloadUrlTtlSeconds(600);
        service = new FileServiceImpl(mapper, storage, scanner, properties, accessCheckerProvider);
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
        when(storage.createDownloadUrl(eq(file.getId()), eq(file.getObjectKey()), eq(file.getName()),
                eq(Duration.ofSeconds(600)))).thenReturn("https://example.com/signed");

        DownloadUrlResponse response = service.getDownloadUrl(file.getId());
        assertThat(response.fileId()).isEqualTo(String.valueOf(file.getId()));
        assertThat(response.downloadUrl()).isEqualTo("https://example.com/signed");
        assertThat(response.expiresIn()).isEqualTo(600);

        when(storage.verifyDownloadUrl(file.getId(), file.getObjectKey(), 123L, "sig")).thenReturn(false);
        assertThatThrownBy(() -> service.verifySignedAccess(file.getId(), 123L, "sig"))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");
    }
}
