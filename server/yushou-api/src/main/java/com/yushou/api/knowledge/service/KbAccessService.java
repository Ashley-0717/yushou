package com.yushou.api.knowledge.service;

import com.yushou.api.framework.auth.AuthContext;

import com.yushou.api.auth.mapper.RoleMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.api.workbench.mapper.AppUserMapper;
import com.yushou.api.knowledge.dto.AclRow;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.api.knowledge.mapper.KnowledgeBaseAclMapper;
import com.yushou.api.knowledge.mapper.KnowledgeBaseMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * 第七章知识库权限判定：
 *  - 功能权限（RBAC 权限码 kb:read / kb:manage）来自 role.permission_codes；
 *  - 数据权限（ACL）来自 knowledge_base_acl：ALL / DEPT / ROLE / USER，知识库 owner 始终可见可管理；
 *  - 管理操作（7.2/7.4/7.7/7.8/7.9）需 kb:manage 或 owner；删除（7.5）需 kb:manage 且为 owner/admin。
 */
@Service
public class KbAccessService {

    public static final String PERM_READ = "kb:read";
    public static final String PERM_MANAGE = "kb:manage";
    /** 7.5 中的 admin：租户管理者（EXECUTIVE）与平台管理员 */
    private static final Set<String> TENANT_ADMIN_ROLES = Set.of("EXECUTIVE", "PLATFORM_ADMIN");

    private final RoleMapper roleMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeBaseAclMapper aclMapper;
    private final AppUserMapper appUserMapper;

    public KbAccessService(RoleMapper roleMapper,
                           KnowledgeBaseMapper kbMapper,
                           KnowledgeBaseAclMapper aclMapper,
                           AppUserMapper appUserMapper) {
        this.roleMapper = roleMapper;
        this.kbMapper = kbMapper;
        this.aclMapper = aclMapper;
        this.appUserMapper = appUserMapper;
    }

    public UserPrincipal requireUser() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    public long tenantId() {
        return parseId(requireUser().tenantId(), "tenantId");
    }

    public long userId() {
        return parseId(requireUser().userId(), "userId");
    }

    public static long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal: " + field);
        }
    }

    public List<String> permissions(UserPrincipal user) {
        long tenantId = parseId(user.tenantId(), "tenantId");
        long userId = parseId(user.userId(), "userId");
        List<String> perms = roleMapper.selectPermissionCodes(tenantId, userId);
        return perms == null ? List.of() : perms;
    }

    public boolean hasPermission(UserPrincipal user, String permissionCode) {
        return permissions(user).contains(permissionCode);
    }

    public void requirePermission(UserPrincipal user, String permissionCode) {
        if (!hasPermission(user, permissionCode)) {
            throw new BizException(ErrorCode.FORBIDDEN, "missing permission: " + permissionCode);
        }
    }

    /** 租户内未删除的知识库，不存在返回 A0420 */
    public KnowledgeBase requireKb(long tenantId, long kbId) {
        KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
        if (kb == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "knowledge base not found: " + kbId);
        }
        return kb;
    }

    /** 知识库是否对当前用户可见（owner、ALL 或 ACL 命中） */
    public boolean canRead(KnowledgeBase kb, UserPrincipal user) {
        long userId = parseId(user.userId(), "userId");
        if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
            return true;
        }
        if ("ALL".equals(kb.getAclScope())) {
            return true;
        }
        List<AclRow> rows = aclMapper.selectByKb(kb.getTenantId(), kb.getId());
        String deptId = user.deptId();
        Set<String> roles = user.roles();
        for (AclRow row : rows) {
            String type = row.getSubjectType();
            String key = row.getSubjectKey();
            if ("USER".equals(type) && String.valueOf(userId).equals(key)) {
                return true;
            }
            if ("DEPT".equals(type) && StringUtils.hasText(deptId) && deptId.equals(key)) {
                return true;
            }
            if ("ROLE".equals(type) && roles != null && roles.contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** 读权限校验：需要 kb:read 且通过 ACL，否则 A0301 / A0302 */
    public void requireReadable(KnowledgeBase kb, UserPrincipal user) {
        requirePermission(user, PERM_READ);
        if (!canRead(kb, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kb.getId());
        }
    }

    /** 管理权限校验：kb:manage 或知识库 owner */
    public void requireManage(KnowledgeBase kb, UserPrincipal user) {
        long userId = parseId(user.userId(), "userId");
        if (hasPermission(user, PERM_MANAGE)) {
            return;
        }
        if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
            return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "missing permission: " + PERM_MANAGE);
    }

    /** 删除权限校验：kb:manage + owner/admin */
    public void requireDelete(KnowledgeBase kb, UserPrincipal user) {
        requirePermission(user, PERM_MANAGE);
        long userId = parseId(user.userId(), "userId");
        boolean owner = kb.getOwnerId() != null && kb.getOwnerId() == userId;
        boolean admin = user.roles().stream().anyMatch(TENANT_ADMIN_ROLES::contains);
        if (!owner && !admin) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "only owner or admin can delete knowledge base");
        }
    }

    public String resolveUserName(long tenantId, long userId) {
        AppUser user = appUserMapper.selectById(userId);
        if (user == null || user.getTenantId() == null || user.getTenantId() != tenantId) {
            return "";
        }
        return user.getName() == null ? "" : user.getName();
    }
}
