package com.yushou.api.auth.support;

import com.yushou.api.auth.dto.UserProfile;
import com.yushou.api.storage.support.AvatarUrlSigner;
import com.yushou.model.entity.AppUser;
import com.yushou.model.entity.Department;
import com.yushou.model.entity.Tenant;
import com.yushou.mapper.DepartmentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 组装 {@link UserProfile}（5.1 / 5.4 / 5.8 共用）。
 *
 * <p>{@code app_user.avatar_url} 存内部标识（fileId）；输出时按 5.9 方案 A 组装为同源签名地址，
 * 无头像返回空串；兼容历史 Feishu 外链（http/https 原样返回）。</p>
 */
@Component
@RequiredArgsConstructor
public class UserProfileAssembler {

    private final DepartmentMapper departmentMapper;
    private final AvatarUrlSigner avatarUrlSigner;

    public UserProfile assemble(AppUser user, Tenant tenant, List<String> roles, List<String> permissions) {
        String deptName = "";
        if (user.getDeptId() != null) {
            Department dept = departmentMapper.selectById(user.getDeptId());
            if (dept != null && user.getTenantId().equals(dept.getTenantId())) {
                deptName = nullToEmpty(dept.getName());
            }
        }
        int sessionVersion = user.getSessionVersion() == null ? 0 : user.getSessionVersion();
        return new UserProfile(
                String.valueOf(user.getId()),
                nullToEmpty(user.getName()),
                avatarUrlOf(user),
                nullToEmpty(user.getEmail()),
                String.valueOf(tenant.getId()),
                nullToEmpty(tenant.getName()),
                user.getDeptId() == null ? "" : String.valueOf(user.getDeptId()),
                deptName,
                roles == null ? List.of() : roles,
                permissions == null ? List.of() : permissions,
                sessionVersion);
    }

    /** 将 app_user.avatar_url 转为可直接展示的地址：fileId → 同源签名地址；历史外链原样返回；其余为空串。 */
    public String avatarUrlOf(AppUser user) {
        if (user == null || !StringUtils.hasText(user.getAvatarUrl())) {
            return "";
        }
        String raw = user.getAvatarUrl().trim();
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            return raw;
        }
        Long fileId = parsePositiveLong(raw);
        if (fileId == null) {
            return "";
        }
        return avatarUrlSigner.signUrl(user.getId(), fileId);
    }

    private static Long parsePositiveLong(String raw) {
        if (!raw.matches("^\\d{1,19}$")) {
            return null;
        }
        try {
            long value = Long.parseLong(raw);
            return value > 0 ? value : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
