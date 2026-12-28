package com.yushou.api.knowledge.service.impl;

import com.yushou.api.auth.service.DataScopeService;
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
 *  - 租户级知识库管理员 = 数据范围为全租户（role.data_scope=ALL）且持有 kb:manage；
 *  - 管理操作（7.2/7.4/7.7/7.8/7.9）需 kb:manage 或 owner，且知识库须在可见范围（本人/ACL/公开）内；
 *  - 删除（7.5）需创建人本人，或 kb:manage 且知识库在可见范围内。
 */
@Service
public class KbAccessServiceImpl implements KbAccessService {

    private final RoleMapper roleMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KnowledgeBaseAclMapper aclMapper;
    private final AppUserMapper appUserMapper;
    private final DataScopeService dataScopeService;

    public KbAccessServiceImpl(RoleMapper roleMapper,
                           KnowledgeBaseMapper kbMapper,
                           KnowledgeBaseAclMapper aclMapper,
                           AppUserMapper appUserMapper,
                           DataScopeService dataScopeService) {
        this.roleMapper = roleMapper;
        this.kbMapper = kbMapper;
        this.aclMapper = aclMapper;
        this.appUserMapper = appUserMapper;
        this.dataScopeService = dataScopeService;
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

    /** 租户级知识库管理员：数据范围为全租户（ALL）且持有 kb:manage（知识库管理员/管理者/平台管理员均满足） */
    @Override
    public boolean isTenantKbAdmin(UserPrincipal user) {
        if (user == null) {
            return false;
        }
        return dataScopeService.isAllScope(user) && hasPermission(user, PERM_MANAGE);
    }

    /** 读权限校验：需要 kb:read 且通过 ACL，否则 A0301 / A0302 */
    @Override
    public void requireReadable(KnowledgeBase kb, UserPrincipal user) {
        requirePermission(user, PERM_READ);
        if (!canRead(kb, user)) {
            throw new BizException(ErrorCode.DATA_FORBIDDEN, "knowledge base is not visible to current user: " + kb.getId());
        }
    }

    /**
     * 管理权限校验：kb:manage（且知识库在可见范围内）或知识库 owner。
     * 不具备 kb:manage 返回 A0301；有权限但不可见（如仅授部门范围的主管操作部门外知识库）返回 A0302。
     */
    @Override
    public void requireManage(KnowledgeBase kb, UserPrincipal user) {
        long userId = KbIds.parseId(user.userId(), "userId");
        if (kb.getOwnerId() != null && kb.getOwnerId() == userId) {
            return;
        }
        if (hasPermission(user, PERM_MANAGE)) {
            if (!canRead(kb, user)) {
                throw new BizException(ErrorCode.DATA_FORBIDDEN,
                        "knowledge base is not visible to current user: " + kb.getId());
            }
            return;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "missing permission: " + PERM_MANAGE);
    }

    /**
     * 删除权限校验：创建人本人，或持有 kb:manage 且知识库在可见范围内（本人/ACL/公开；租户级知识库管理员天然可见全租户）。
     */
    @Override
    public void requireDelete(KnowledgeBase kb, UserPrincipal user) {
        long userId = KbIds.parseId(user.userId(), "userId");
        boolean owner = kb.getOwnerId() != null && kb.getOwnerId() == userId;
        if (owner) {
            return;
        }
        if (hasPermission(user, PERM_MANAGE) && canRead(kb, user)) {
            return;
        }
        throw new BizException(ErrorCode.DATA_FORBIDDEN,
                "knowledge base is out of visible scope or missing kb:manage permission");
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
