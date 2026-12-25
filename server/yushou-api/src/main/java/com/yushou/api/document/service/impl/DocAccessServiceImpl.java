package com.yushou.api.document.service.impl;

import com.yushou.api.document.service.DocAccessService;

import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Document;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * 第八章文档数据权限：
 *  - 员工仅本人上传的文档可见；
 *  - 同租户管理员（EXECUTIVE / PLATFORM_ADMIN / KB_ADMIN）可查看、管理租户内全部文档；
 *  - 越权访问返回 A0302，不存在/已删除返回 A0420。
 */
@Service
public class DocAccessServiceImpl implements DocAccessService {

    private static final Set<String> TENANT_ADMIN_ROLES = Set.of("EXECUTIVE", "PLATFORM_ADMIN", "KB_ADMIN");

    private final KbAccessService kbAccess;

    public DocAccessServiceImpl(KbAccessService kbAccess) {
        this.kbAccess = kbAccess;
    }

    @Override
    public UserPrincipal requireUser() {
        return kbAccess.requireUser();
    }

    @Override
    public boolean isTenantAdmin(UserPrincipal user) {
        Set<String> roles = user == null ? Set.of() : user.roles();
        for (String role : roles) {
            if (TENANT_ADMIN_ROLES.contains(role)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean canAccess(Document doc, UserPrincipal user) {
        if (doc == null || user == null) {
            return false;
        }
        long userId = KbIds.parseId(user.userId(), "userId");
        if (doc.getOwnerId() != null && doc.getOwnerId() == userId) {
            return true;
        }
        return isTenantAdmin(user);
    }

    @Override
    public void requireReadable(Document doc, UserPrincipal user) {
        if (!canAccess(doc, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "document is not accessible to current user: " + doc.getId());
        }
    }

    @Override
    public long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        try {
            long id = Long.parseLong(raw.trim());
            if (id <= 0) {
                throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
            }
            return id;
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }
}
