package com.yushou.api.document.service;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.Document;

/**
 * 第八章文档数据权限：
 *  - 员工仅本人上传的文档可见；
 *  - 数据范围为全租户（role.data_scope=ALL：管理者/平台管理员/知识库管理员）可查看、管理租户内全部文档；
 *  - 功能权限通过 {@link #requirePermission} 校验 document:upload/read/process；
 *  - 越权访问返回 A0302，不存在/已删除返回 A0420。
 */
public interface DocAccessService {

    UserPrincipal requireUser();

    boolean isTenantAdmin(UserPrincipal user);

    boolean canAccess(Document doc, UserPrincipal user);

    void requireReadable(Document doc, UserPrincipal user);

    /** 是否可管理（删除等破坏性操作）该文档：仅文档所有者或租户级管理员；共享知识库读者不含 */
    boolean canManage(Document doc, UserPrincipal user);

    /**
     * 当前用户读取该文档内容时是否需要脱敏：
     * L3 敏感文档（或所在可见知识库密级为 L3），对所有非文档所有者的访问者生效（含管理员，与检索脱敏一致）。
     */
    boolean requiresSensitivityMask(Document doc, UserPrincipal user);

    /** 校验文档功能权限码（document:upload / document:read / document:process），缺失返回 A0301 */
    void requirePermission(UserPrincipal user, String permissionCode);

    long parseId(String raw, String field);
}
