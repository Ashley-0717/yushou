package com.yushou.api.knowledge.service.impl;

import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.support.KbIds;

import com.yushou.api.framework.auth.AuthContext;

import com.yushou.mapper.RoleMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.mapper.AppUserMapper;
import com.yushou.model.dto.AclRow;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.KnowledgeBaseAclMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * 第七章知识库权限判定：
 *  - 功能权限（RBAC 权限码 kb:read / kb:manage）来自 role.permission_codes；
 *  - 数据权限（ACL）来自 knowledge_base_acl：ALL / DEPT / ROLE / USER，知识库 owner 始终可见可管理；
 *  - 管理操作（7.2/7.4/7.7/7.8/7.9）需 kb:manage 或 owner；
 *  - 删除（7.5）允许创建人本人、知识库管理员（KB_ADMIN / kb:manage）、管理者（EXECUTIVE）与平台管理员（PLATFORM_ADMIN）。
 */
@Service
public class KbAccessServiceImpl implements KbAccessService {

    /** 7.5 可直接删除知识库的管理角色：知识库管理员、管理者、平台管理员 */
    private static final Set<String> KB_ADMIN_ROLES = Set.of("KB_ADMIN", "EXECUTIVE", "PLATFORM_ADMIN");

    private final RoleMapper roleMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeBaseAclMapper aclMapper;
    private final AppUserMapper appUserMapper;

    public KbAccessServiceImpl(RoleMapper roleMapper,
                           KnowledgeBaseMapper kbMapper,
                           KnowledgeBaseAclMapper aclMapper,
                           AppUserMapper appUserMapper) {
        this.roleMapper = roleMapper;
        this.kbMapper = kbMapper;
        this.aclMapper = aclMapper;
        this.appUserMapper = appUserMapper;
    }

    @Override
    public UserPrincipal requireUser() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        return user;
    }

    @Override
    public long tenantId() {
        return KbIds.parseId(requireUser().tenantId(), "tenantId");
    }

    @Override
    public long userId() {
        return KbIds.parseId(requireUser().userId(), "userId");
    }

    @Override
    public List<String> permissions(UserPrincipal user) {
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long userId = KbIds.parseId(user.userId(), "userId");
        List<String> perms = roleMapper.selectPermissionCodes(tenantId, userId);
        return perms == null ? List.of() : perms;
    }

    @Override
    public boolean hasPermission(UserPrincipal user, String permissionCode) {
        return permissions(user).contains(permissionCode);
    }

    @Override
    public void requirePermission(UserPrincipal user, String permissionCode) {
        if (!hasPermission(user, permissionCode)) {
            throw new BizException(ErrorCode.FORBIDDEN, "missing permission: " + permissionCode);
        }
    }

    /** 租户内未删除的知识库，不存在返回 A0420 */
    @Override
    public KnowledgeBase requireKb(long tenantId, long kbId) {
        KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
        if (kb == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "knowledge base not found: " + kbId);
        }
        return kb;
    }

    /** 知识库是否对当前用户可见（owner、租户级知识库管理员、ALL 或 ACL 命中） */
    @Override
    public boolean canRead(KnowledgeBase kb, UserPrincipal user) {
        long userId = KbIds.parseId(user.userId(), "userId");
        if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
            return true;
        }
        if (isTenantKbAdmin(user)) {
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

    @Override
    public boolean isTenantKbAdmin(UserPrincipal user) {
        if (user == null || user.roles() == null) {
            return false;
        }
        return user.roles().stream().anyMatch(KB_ADMIN_ROLES::contains);
    }

    /** 读权限校验：需要 kb:read 且通过 ACL，否则 A0301 / A0302 */
    @Override
    public void requireReadable(KnowledgeBase kb, UserPrincipal user) {
        requirePermission(user, PERM_READ);
        if (!canRead(kb, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kb.getId());
        }
    }

    /** 管理权限校验：kb:manage 或知识库 owner */
    @Override
    public void requireManage(KnowledgeBase kb, UserPrincipal user) {
        long userId = KbIds.parseId(user.userId(), "userId");
        if (hasPermission(user, PERM_MANAGE)) {
            return;
        }
        if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
            return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "missing permission: " + PERM_MANAGE);
    }

    /** 删除权限校验：创建人本人、知识库管理员（KB_ADMIN / kb:manage）、管理者（EXECUTIVE）、平台管理员（PLATFORM_ADMIN） */
    @Override
    public void requireDelete(KnowledgeBase kb, UserPrincipal user) {
        long userId = KbIds.parseId(user.userId(), "userId");
        boolean owner = kb.getOwnerId() != null && kb.getOwnerId() == userId;
        if (owner) {
            return;
        }
        if (hasPermission(user, PERM_MANAGE)) {
            return;
        }
        if (user.roles().stream().anyMatch(KB_ADMIN_ROLES::contains)) {
            return;
        }
        throw new BizException(ErrorCode.DATA_FORBIDDEN,
                "only owner, knowledge base admin, executive or platform admin can delete knowledge base");
    }

    @Override
    public String resolveUserName(long tenantId, long userId) {
        AppUser user = appUserMapper.selectById(userId);
        if (user == null || user.getTenantId() == null || user.getTenantId() != tenantId) {
            return "";
        }
        return user.getName() == null ? "" : user.getName();
    }
}
