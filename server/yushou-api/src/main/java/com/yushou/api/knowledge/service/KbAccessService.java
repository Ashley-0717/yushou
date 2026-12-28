package com.yushou.api.knowledge.service;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.KnowledgeBase;

import java.util.List;

/**
 * 第七章知识库权限判定：
 *  - 功能权限（RBAC 权限码 kb:read / kb:manage）来自 role.permission_codes；
 *  - 数据权限（ACL）来自 knowledge_base_acl：ALL / DEPT / ROLE / USER，知识库 owner 始终可见可管理；
 *  - 管理操作（7.2/7.4/7.7/7.8/7.9）需 kb:manage 或 owner；
 *  - 删除（7.5）允许创建人本人、知识库管理员（KB_ADMIN / kb:manage）、管理者（EXECUTIVE）与平台管理员（PLATFORM_ADMIN）；
 *  - 租户级知识库管理员（知识库管理员/管理者/平台管理员）可查看并管理所属租户内全部用户的知识库（仍严格按 tenantId 隔离）。
 */
public interface KbAccessService {

    String PERM_READ = "kb:read";
    String PERM_MANAGE = "kb:manage";

    UserPrincipal requireUser();

    long tenantId();

    long userId();

    List<String> permissions(UserPrincipal user);

    boolean hasPermission(UserPrincipal user, String permissionCode);

    void requirePermission(UserPrincipal user, String permissionCode);

    /** 租户内未删除的知识库，不存在返回 A0420 */
    KnowledgeBase requireKb(long tenantId, long kbId);

    /** 知识库是否对当前用户可见（owner、ALL、ACL 命中，或租户级知识库管理员） */
    boolean canRead(KnowledgeBase kb, UserPrincipal user);

    /** 是否租户级知识库管理员（知识库管理员/管理者/平台管理员）：仅可管理所在租户内全部用户的知识库，不跨租户 */
    boolean isTenantKbAdmin(UserPrincipal user);

    /** 读权限校验：需要 kb:read 且通过 ACL，否则 A0301 / A0302 */
    void requireReadable(KnowledgeBase kb, UserPrincipal user);

    /** 管理权限校验：kb:manage 或知识库 owner */
    void requireManage(KnowledgeBase kb, UserPrincipal user);

    /** 删除权限校验：创建人本人、知识库管理员（KB_ADMIN / kb:manage）、管理者（EXECUTIVE）、平台管理员（PLATFORM_ADMIN） */
    void requireDelete(KnowledgeBase kb, UserPrincipal user);

    String resolveUserName(long tenantId, long userId);
}
