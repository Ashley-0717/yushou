package com.yushou.api.document.service.impl;

import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.document.service.DocAccessService;

import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Document;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 第八章文档数据权限：
 *  - 员工仅本人上传的文档可见；
 *  - 数据范围为全租户（role.data_scope=ALL：管理者/平台管理员/知识库管理员）可查看、管理租户内全部文档；
 *  - 功能权限通过 requirePermission 校验 document:upload/read/process；
 *  - 越权访问返回 A0302，不存在/已删除返回 A0420。
 */
@Service
public class DocAccessServiceImpl implements DocAccessService {

    private final KbAccessService kbAccess;
    private final DataScopeService dataScopeService;

    public DocAccessServiceImpl(KbAccessService kbAccess, DataScopeService dataScopeService) {
        this.kbAccess = kbAccess;
        this.dataScopeService = dataScopeService;
    }

    @Override
    public UserPrincipal requireUser() {
        return kbAccess.requireUser();
    }

    @Override
    public boolean isTenantAdmin(UserPrincipal user) {
        return user != null && dataScopeService.isAllScope(user);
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
    public void requirePermission(UserPrincipal user, String permissionCode) {
        kbAccess.requirePermission(user, permissionCode);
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
