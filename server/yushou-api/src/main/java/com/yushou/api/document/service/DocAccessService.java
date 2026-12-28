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

    /** 校验文档功能权限码（document:upload / document:read / document:process），缺失返回 A0301 */
    void requirePermission(UserPrincipal user, String permissionCode);

    long parseId(String raw, String field);
}
