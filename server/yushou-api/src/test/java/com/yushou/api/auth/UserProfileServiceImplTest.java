package com.yushou.api.auth;

import com.yushou.api.audit.service.AuditService;
import com.yushou.api.auth.dto.UpdateProfileRequest;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.UserProfileService;
import com.yushou.api.auth.service.impl.UserProfileServiceImpl;
import com.yushou.api.auth.support.UserProfileAssembler;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileService;
import com.yushou.api.storage.support.AvatarUrlSigner;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.DepartmentMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.FileObject;
import com.yushou.model.entity.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 5.8 更新资料 / 5.9 头像读取（签名 URL 方案 A）。 */
class UserProfileServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 1001L;
    private static final long FILE_ID = 9001L;
    private static final Pattern URL_PATTERN =
            Pattern.compile("^/api/users/(\\d+)/avatar\\?file=(\\d+)&expires=(\\d+)&signature=([0-9a-f]{64})$");

    private AppUserMapper appUserMapper;
    private TenantMapper tenantMapper;
    private RoleMapper roleMapper;
    private FileService fileService;
    private DepartmentMapper departmentMapper;
    private AuditService auditService;
    private StorageProperties storageProperties;
    private AvatarUrlSigner avatarUrlSigner;
    private UserProfileServiceImpl service;
    private AppUser user;
    private Tenant tenant;

    @BeforeEach
    void setUp() {
        appUserMapper = mock(AppUserMapper.class);
        tenantMapper = mock(TenantMapper.class);
        roleMapper = mock(RoleMapper.class);
        fileService = mock(FileService.class);
        departmentMapper = mock(DepartmentMapper.class);
        auditService = mock(AuditService.class);
        storageProperties = new StorageProperties();
        storageProperties.setSignSecret("unit-test-avatar-secret");
        avatarUrlSigner = new AvatarUrlSigner(storageProperties);
        UserProfileAssembler assembler = new UserProfileAssembler(departmentMapper, avatarUrlSigner);
        service = new UserProfileServiceImpl(appUserMapper, tenantMapper, roleMapper, fileService,
                assembler, avatarUrlSigner, auditService);

        user = new AppUser();
        user.setId(USER_ID);
        user.setTenantId(TENANT_ID);
        user.setName("林晓彤");
        user.setEmail("linxiaotong@example.com");
        user.setAvatarUrl("");
        user.setStatus("ACTIVE");
        user.setSessionVersion(3);

        tenant = new Tenant();
        tenant.setId(TENANT_ID);
        tenant.setName("示例科技有限公司");
        tenant.setStatus("ACTIVE");

        when(appUserMapper.selectOne(any())).thenReturn(user);
        when(tenantMapper.selectById(TENANT_ID)).thenReturn(tenant);
        when(roleMapper.selectRoleCodes(TENANT_ID, USER_ID)).thenReturn(List.of("EMPLOYEE"));
        when(roleMapper.selectPermissionCodes(TENANT_ID, USER_ID)).thenReturn(List.of("schedule:read"));
        when(appUserMapper.updateProfile(anyLong(), anyLong(), anyBoolean(), any(), anyBoolean(), any()))
                .thenReturn(1);

        AuthContext.set(new UserPrincipal(String.valueOf(USER_ID), String.valueOf(TENANT_ID), "",
                "林晓彤", "linxiaotong@example.com", Set.of("EMPLOYEE"), Set.of(), 3));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    private UpdateProfileRequest nameRequest(String name) {
        UpdateProfileRequest request = new UpdateProfileRequest();
        request.setName(name);
        return request;
    }

    private UpdateProfileRequest avatarRequest(String fileId) {
        UpdateProfileRequest request = new UpdateProfileRequest();
        request.setAvatarFileId(fileId);
        return request;
    }

    private FileObject avatarFile() {
        FileObject file = new FileObject();
        file.setId(FILE_ID);
        file.setTenantId(TENANT_ID);
        file.setUploaderId(USER_ID);
        file.setBizType("AVATAR");
        file.setStatus("AVAILABLE");
        file.setMimeType("image/png");
        file.setSizeBytes(2048L);
        file.setSha256("abc123");
        file.setObjectKey(TENANT_ID + "/uploads/202612/" + FILE_ID + "/original.png");
        return file;
    }

    // ===== 5.8 =====

    @Test
    void updateNameOnlyReturnsRefreshedProfileAndAudits() {
        when(appUserMapper.updateProfile(TENANT_ID, USER_ID, true, "林晓晓", false, "")).thenReturn(1);

        UserProfile profile = service.updateProfile(nameRequest("  林晓晓  "));

        assertThat(profile.userId()).isEqualTo(String.valueOf(USER_ID));
        assertThat(profile.name()).isEqualTo("林晓晓");
        assertThat(profile.avatarUrl()).isEqualTo("");
        assertThat(profile.email()).isEqualTo("linxiaotong@example.com");
        assertThat(profile.tenantName()).isEqualTo("示例科技有限公司");
        assertThat(profile.roles()).containsExactly("EMPLOYEE");
        assertThat(profile.permissions()).containsExactly("schedule:read");
        // sessionVersion 不变，不强制下线
        assertThat(profile.sessionVersion()).isEqualTo(3);
        verify(auditService).record(any(), eq(TENANT_ID), eq(USER_ID), eq("user.profile.update"),
                eq("USER"), eq(String.valueOf(USER_ID)), eq("fields=name"));
    }

    @Test
    void updateRejectsRequestWithNoFields() {
        assertThatThrownBy(() -> service.updateProfile(new UpdateProfileRequest()))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0401");
        assertThatThrownBy(() -> service.updateProfile(null))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0401");
        verify(appUserMapper, never()).updateProfile(anyLong(), anyLong(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    @Test
    void updateRejectsInvalidName() {
        for (String bad : new String[]{null, "", "   ", "a".repeat(65), "林\t晓彤", "林\n晓彤"}) {
            assertThatThrownBy(() -> service.updateProfile(nameRequest(bad)))
                    .as("name=%s", bad)
                    .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        }
        verify(appUserMapper, never()).updateProfile(anyLong(), anyLong(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    @Test
    void updateNameOf64CharsIsAccepted() {
        String name = "林".repeat(64);
        when(appUserMapper.updateProfile(TENANT_ID, USER_ID, true, name, false, "")).thenReturn(1);
        assertThat(service.updateProfile(nameRequest(name)).name()).isEqualTo(name);
    }

    @Test
    void updateWithValidAvatarFileStoresFileIdAndReturnsSignedUrl() {
        FileObject file = avatarFile();
        when(fileService.requireAvatarFile(TENANT_ID, USER_ID, FILE_ID)).thenReturn(file);
        when(appUserMapper.updateProfile(TENANT_ID, USER_ID, false, "林晓彤", true, String.valueOf(FILE_ID)))
                .thenReturn(1);

        UserProfile profile = service.updateProfile(avatarRequest(String.valueOf(FILE_ID)));

        assertThat(profile.avatarUrl()).isNotBlank();
        Matcher m = URL_PATTERN.matcher(profile.avatarUrl());
        assertThat(m.matches()).isTrue();
        assertThat(m.group(1)).isEqualTo(String.valueOf(USER_ID));
        assertThat(m.group(2)).isEqualTo(String.valueOf(FILE_ID));
        assertThat(avatarUrlSigner.verify(USER_ID, FILE_ID, Long.parseLong(m.group(3)), m.group(4))).isTrue();
        verify(auditService).record(any(), eq(TENANT_ID), eq(USER_ID), eq("user.profile.update"),
                eq("USER"), eq(String.valueOf(USER_ID)), eq("fields=avatarFileId"));
    }

    @Test
    void updateWithEmptyOrNullAvatarFileIdClearsAvatar() {
        user.setAvatarUrl(String.valueOf(FILE_ID));
        when(appUserMapper.updateProfile(TENANT_ID, USER_ID, false, "林晓彤", true, "")).thenReturn(1);

        UserProfile cleared = service.updateProfile(avatarRequest(""));
        assertThat(cleared.avatarUrl()).isEqualTo("");

        UserProfile clearedByNull = service.updateProfile(avatarRequest(null));
        assertThat(clearedByNull.avatarUrl()).isEqualTo("");
    }

    @Test
    void updateWithInvalidAvatarFileIdFormatIsA0402() {
        assertThatThrownBy(() -> service.updateProfile(avatarRequest("not-a-number")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        assertThatThrownBy(() -> service.updateProfile(avatarRequest("0")))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0402");
        verify(appUserMapper, never()).updateProfile(anyLong(), anyLong(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    @Test
    void updatePropagatesAvatarFileValidationErrors() {
        when(fileService.requireAvatarFile(TENANT_ID, USER_ID, FILE_ID))
                .thenThrow(BizException.dataForbidden("avatar file does not belong to current user"));

        assertThatThrownBy(() -> service.updateProfile(avatarRequest(String.valueOf(FILE_ID))))
                .isInstanceOf(BizException.class).extracting("errorCode").isEqualTo("A0302");
        verify(appUserMapper, never()).updateProfile(anyLong(), anyLong(), anyBoolean(), any(),
                anyBoolean(), any());
    }

    @Test
    void updateBothFieldsAuditsBoth() {
        FileObject file = avatarFile();
        UpdateProfileRequest request = nameRequest("新名字");
        request.setAvatarFileId(String.valueOf(FILE_ID));
        when(fileService.requireAvatarFile(TENANT_ID, USER_ID, FILE_ID)).thenReturn(file);
        when(appUserMapper.updateProfile(TENANT_ID, USER_ID, true, "新名字", true, String.valueOf(FILE_ID)))
                .thenReturn(1);

        UserProfile profile = service.updateProfile(request);
        assertThat(profile.name()).isEqualTo("新名字");
        assertThat(profile.avatarUrl()).contains("file=" + FILE_ID);
        verify(auditService).record(any(), eq(TENANT_ID), eq(USER_ID), eq("user.profile.update"),
                eq("USER"), eq(String.valueOf(USER_ID)), eq("fields=name,avatarFileId"));
    }

    // ===== 5.9 =====

    private long[] urlParts(String avatarUrl) {
        Matcher m = URL_PATTERN.matcher(avatarUrl);
        assertThat(m.matches()).isTrue();
        return new long[]{Long.parseLong(m.group(1)), Long.parseLong(m.group(2)), Long.parseLong(m.group(3))};
    }

    private String urlSignature(String avatarUrl) {
        Matcher m = URL_PATTERN.matcher(avatarUrl);
        assertThat(m.matches()).isTrue();
        return m.group(4);
    }

    @Test
    void resolveAvatarReturnsStreamForCurrentAvatarWithValidSignature() {
        FileObject file = avatarFile();
        user.setAvatarUrl(String.valueOf(FILE_ID));
        InputStream stream = new ByteArrayInputStream("PNG".getBytes());
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
        when(fileService.findAvatarFile(FILE_ID)).thenReturn(file);
        when(fileService.openContent(file)).thenReturn(stream);

        UserProfile profile = service.updateProfile(avatarRequest(String.valueOf(FILE_ID)));
        // 用同一签名规则直接生成地址
        String signedUrl = avatarUrlSigner.signUrl(USER_ID, FILE_ID);
        long[] parts = urlParts(signedUrl);

        UserProfileService.AvatarContent content = service.resolveAvatar(
                String.valueOf(parts[0]), String.valueOf(parts[1]), String.valueOf(parts[2]), urlSignature(signedUrl));

        assertThat(content).isNotNull();
        assertThat(content.mimeType()).isEqualTo("image/png");
        assertThat(content.sizeBytes()).isEqualTo(2048L);
        assertThat(content.sha256()).isEqualTo("abc123");
        assertThat(content.stream()).isSameAs(stream);
        // 更新后返回的签名地址同样可用
        assertThat(profile.avatarUrl()).contains("file=" + FILE_ID);
    }

    @Test
    void resolveAvatarReturnsNullWhenSignatureInvalidOrExpired() {
        user.setAvatarUrl(String.valueOf(FILE_ID));
        String signedUrl = avatarUrlSigner.signUrl(USER_ID, FILE_ID);
        long[] parts = urlParts(signedUrl);

        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2]), "0".repeat(64))).isNull();
        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2] - 7200), urlSignature(signedUrl))).isNull();
        assertThat(service.resolveAvatar("abc", String.valueOf(FILE_ID), String.valueOf(parts[2]),
                urlSignature(signedUrl))).isNull();
        assertThat(service.resolveAvatar(String.valueOf(USER_ID), null, null, null)).isNull();
        verify(fileService, never()).openContent(any());
    }

    @Test
    void resolveAvatarReturnsNullWhenAvatarWasClearedOrChanged() {
        // 用户当前头像为空（已清除）
        user.setAvatarUrl("");
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
        String signedUrl = avatarUrlSigner.signUrl(USER_ID, FILE_ID);
        long[] parts = urlParts(signedUrl);

        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2]), urlSignature(signedUrl))).isNull();

        // 头像已更换为另一个文件
        user.setAvatarUrl("9002");
        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2]), urlSignature(signedUrl))).isNull();
        verify(fileService, never()).openContent(any());
    }

    @Test
    void resolveAvatarReturnsNullWhenFileMissingOrMimeNotImage() {
        user.setAvatarUrl(String.valueOf(FILE_ID));
        when(appUserMapper.selectById(USER_ID)).thenReturn(user);
        String signedUrl = avatarUrlSigner.signUrl(USER_ID, FILE_ID);
        long[] parts = urlParts(signedUrl);

        when(fileService.findAvatarFile(FILE_ID)).thenReturn(null);
        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2]), urlSignature(signedUrl))).isNull();

        FileObject badMime = avatarFile();
        badMime.setMimeType("text/html");
        when(fileService.findAvatarFile(FILE_ID)).thenReturn(badMime);
        assertThat(service.resolveAvatar(String.valueOf(USER_ID), String.valueOf(FILE_ID),
                String.valueOf(parts[2]), urlSignature(signedUrl))).isNull();
        verify(fileService, never()).openContent(any());
    }
}
