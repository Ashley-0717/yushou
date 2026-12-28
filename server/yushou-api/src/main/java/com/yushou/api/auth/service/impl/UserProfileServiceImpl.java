package com.yushou.api.auth.service.impl;

import com.yushou.api.audit.service.AuditService;
import com.yushou.api.auth.dto.UpdateProfileRequest;
import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.auth.service.UserProfileService;
import com.yushou.api.auth.support.UserProfileAssembler;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.service.FileService;
import com.yushou.api.storage.support.AvatarUrlSigner;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.AppUserMapper;
import com.yushou.mapper.RoleMapper;
import com.yushou.mapper.TenantMapper;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.FileObject;
import com.yushou.model.entity.Tenant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 第五章 5.8 更新当前用户资料、5.9 头像读取（签名 URL 方案 A）。
 *
 * <p>所有操作一律取 JWT 当前用户的 tenantId / userId，不接收请求体中的 userId；
 * {@code app_user.avatar_url} 只存 fileId，签名地址在输出时组装，不落库。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserProfileServiceImpl implements UserProfileService {

    private static final int MAX_NAME_LENGTH = 64;
    private static final String AUDIT_ACTION = "user.profile.update";
    private static final String AUDIT_RESOURCE_TYPE = "USER";
    private static final Set<String> AVATAR_MIME_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    private final AppUserMapper appUserMapper;
    private final TenantMapper tenantMapper;
    private final RoleMapper roleMapper;
    private final FileService fileService;
    private final UserProfileAssembler profileAssembler;
    private final AvatarUrlSigner avatarUrlSigner;
    private final AuditService auditService;

    /** 5.8 更新当前用户资料（name / avatarFileId 均支持 presence 语义）。 */
    @Override
    public UserProfile updateProfile(UpdateProfileRequest request) {
        UserPrincipal principal = AuthContext.require();
        long tenantId = parseId(principal.tenantId(), "tenantId");
        long userId = parseId(principal.userId(), "userId");
        if (request == null || (!request.isNamePresent() && !request.isAvatarFileIdPresent())) {
            throw BizException.paramMissing("name or avatarFileId is required");
        }

        AppUser user = loadUser(tenantId, userId);
        List<String> changedFields = new ArrayList<>();
        String newName = user.getName();
        if (request.isNamePresent()) {
            newName = validateName(request.getName());
            changedFields.add("name");
        }
        String currentAvatar = user.getAvatarUrl() == null ? "" : user.getAvatarUrl();
        String newAvatar = currentAvatar;
        if (request.isAvatarFileIdPresent()) {
            String rawFileId = request.getAvatarFileId();
            if (rawFileId == null || rawFileId.trim().isEmpty()) {
                // 出现且为 "" / null：清空头像
                newAvatar = "";
            } else {
                long fileId = parseFileId(rawFileId.trim());
                fileService.requireAvatarFile(tenantId, userId, fileId);
                newAvatar = String.valueOf(fileId);
            }
            changedFields.add("avatarFileId");
        }

        int updated = appUserMapper.updateProfile(tenantId, userId,
                request.isNamePresent(), newName,
                request.isAvatarFileIdPresent(), newAvatar);
        if (updated == 0) {
            throw BizException.notFound("user not found: " + userId);
        }

        // 审计只记录本次请求涉及的字段名（AuditService 内部对摘要做 SHA-256，不落原文），失败不阻塞主流程
        auditService.record(principal, tenantId, userId, AUDIT_ACTION, AUDIT_RESOURCE_TYPE,
                String.valueOf(userId), "fields=" + String.join(",", changedFields));
        log.info("user profile updated: tenantId={}, userId={}, fields={}", tenantId, userId, changedFields);

        user.setName(newName);
        user.setAvatarUrl(newAvatar);
        Tenant tenant = tenantMapper.selectById(tenantId);
        if (tenant == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "tenant not found");
        }
        List<String> roles = nullToEmptyList(roleMapper.selectRoleCodes(tenantId, userId));
        List<String> permissions = nullToEmptyList(roleMapper.selectPermissionCodes(tenantId, userId));
        return profileAssembler.assemble(user, tenant, roles, permissions);
    }

    /** 5.9 校验签名 + 当前头像一致性后返回图片流；任一不满足返回 null。 */
    @Override
    public AvatarContent resolveAvatar(String userIdRaw, String fileIdRaw, String expiresRaw, String signature) {
        Long userId = parseLongOrNull(userIdRaw);
        Long fileId = parseLongOrNull(fileIdRaw);
        Long expires = parseLongOrNull(expiresRaw);
        if (userId == null || userId <= 0 || fileId == null || fileId <= 0 || expires == null) {
            return null;
        }
        if (!avatarUrlSigner.verify(userId, fileId, expires, signature)) {
            return null;
        }
        AppUser user = appUserMapper.selectById(userId);
        if (user == null || user.getDeletedAt() != null) {
            return null;
        }
        // 被清除或更换头像后，旧链接（fileId 不再是当前头像）立即失效
        String currentAvatar = user.getAvatarUrl() == null ? "" : user.getAvatarUrl().trim();
        if (!String.valueOf(fileId).equals(currentAvatar)) {
            return null;
        }
        FileObject file = fileService.findAvatarFile(fileId);
        if (file == null || !Objects.equals(file.getTenantId(), user.getTenantId())) {
            return null;
        }
        String mimeType = normalizeMimeType(file.getMimeType());
        if (!AVATAR_MIME_TYPES.contains(mimeType)) {
            return null;
        }
        InputStream stream = fileService.openContent(file);
        long size = file.getSizeBytes() == null ? 0L : file.getSizeBytes();
        return new AvatarContent(stream, mimeType, size, file.getSha256());
    }

    private String validateName(String raw) {
        if (raw == null) {
            throw BizException.paramInvalid("name must not be null");
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME_LENGTH) {
            throw BizException.paramInvalid("name must be 1-" + MAX_NAME_LENGTH + " characters after trim");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                throw BizException.paramInvalid("name must not contain control characters");
            }
        }
        return trimmed;
    }

    private long parseFileId(String raw) {
        try {
            long fileId = Long.parseLong(raw);
            if (fileId <= 0) {
                throw new NumberFormatException();
            }
            return fileId;
        } catch (NumberFormatException e) {
            throw BizException.paramInvalid("avatarFileId must be a numeric file id");
        }
    }

    private AppUser loadUser(long tenantId, long userId) {
        AppUser user = appUserMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getId, userId)
                .eq(AppUser::getTenantId, tenantId)
                .isNull(AppUser::getDeletedAt)
                .last("LIMIT 1"));
        if (user == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "current user not found");
        }
        return user;
    }

    private long parseId(String raw, String field) {
        try {
            return Long.parseLong(raw);
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }

    private static Long parseLongOrNull(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        if (!trimmed.matches("^\\d{1,19}$")) {
            return null;
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String normalizeMimeType(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "";
        }
        String value = raw.trim();
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi);
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private List<String> nullToEmptyList(List<String> list) {
        return list == null ? List.of() : list;
    }
}
