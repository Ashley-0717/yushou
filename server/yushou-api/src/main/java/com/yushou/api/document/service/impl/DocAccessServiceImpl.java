package com.yushou.api.document.service.impl;

import com.yushou.api.auth.service.DataScopeService;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.support.SensitivityMasker;

import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;
import com.yushou.mapper.KnowledgeBaseDocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 第八章文档数据权限：
 *  - 文档所有者始终可见；
 *  - 数据范围为全租户（role.data_scope=ALL：管理者/平台管理员/知识库管理员）可查看、管理租户内全部文档；
 *  - 文档被加入知识库后，所在知识库对当前用户可见（持有 kb:read 且 ACL 命中/owner/租户级知识库管理员）时也可读；
 *  - 功能权限通过 requirePermission 校验 document:upload/read/process；
 *  - 越权访问返回 A0302，不存在/已删除返回 A0420。
 */
@Service
public class DocAccessServiceImpl implements DocAccessService {

    private final KbAccessService kbAccess;
    private final DataScopeService dataScopeService;
    private final KnowledgeBaseDocumentMapper linkMapper;
    private final KnowledgeBaseMapper kbMapper;

    public DocAccessServiceImpl(KbAccessService kbAccess,
                                DataScopeService dataScopeService,
                                KnowledgeBaseDocumentMapper linkMapper,
                                KnowledgeBaseMapper kbMapper) {
        this.kbAccess = kbAccess;
        this.dataScopeService = dataScopeService;
        this.linkMapper = linkMapper;
        this.kbMapper = kbMapper;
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
        if (isTenantAdmin(user)) {
            return true;
        }
        return canAccessViaSharedKb(doc, user);
    }

    @Override
    public void requireReadable(Document doc, UserPrincipal user) {
        if (!canAccess(doc, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "document is not accessible to current user: " + doc.getId());
        }
    }

    @Override
    public boolean canManage(Document doc, UserPrincipal user) {
        if (doc == null || user == null) {
            return false;
        }
        long userId = KbIds.parseId(user.userId(), "userId");
        return (doc.getOwnerId() != null && doc.getOwnerId() == userId) || isTenantAdmin(user);
    }

    @Override
    public boolean requiresSensitivityMask(Document doc, UserPrincipal user) {
        if (doc == null || user == null) {
            return false;
        }
        long userId = KbIds.parseId(user.userId(), "userId");
        if (doc.getOwnerId() != null && doc.getOwnerId() == userId) {
            return false;
        }
        String level = doc.getSensitivityLevel();
        if (SensitivityMasker.isSensitive(level)) {
            return true;
        }
        long tenantId = doc.getTenantId() == null ? KbIds.parseId(user.tenantId(), "tenantId") : doc.getTenantId();
        List<Long> kbIds = linkMapper.selectActiveKbIdsByDocument(tenantId, doc.getId());
        for (Long kbId : kbIds) {
            KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
            if (kb != null && kbAccess.canRead(kb, user)) {
                level = SensitivityMasker.maxLevel(level, kb.getSensitivityLevel());
                if (SensitivityMasker.isSensitive(level)) {
                    return true;
                }
            }
        }
        return false;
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

    /** 经由当前用户可见的知识库共享读取文档：需要 kb:read，且至少一个包含该文档的知识库对用户可见 */
    private boolean canAccessViaSharedKb(Document doc, UserPrincipal user) {
        if (!kbAccess.hasPermission(user, KbAccessService.PERM_READ)) {
            return false;
        }
        long tenantId = doc.getTenantId() == null ? KbIds.parseId(user.tenantId(), "tenantId") : doc.getTenantId();
        List<Long> kbIds = linkMapper.selectActiveKbIdsByDocument(tenantId, doc.getId());
        for (Long kbId : kbIds) {
            KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
            if (kb != null && kbAccess.canRead(kb, user)) {
                return true;
            }
        }
        return false;
    }
}
