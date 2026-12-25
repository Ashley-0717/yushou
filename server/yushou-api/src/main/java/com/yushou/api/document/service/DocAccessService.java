package com.yushou.api.document.service;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.Document;

/**
 * 第八章文档数据权限：
 *  - 员工仅本人上传的文档可见；
 *  - 同租户管理员（EXECUTIVE / PLATFORM_ADMIN / KB_ADMIN）可查看、管理租户内全部文档；
 *  - 越权访问返回 A0302，不存在/已删除返回 A0420。
 */
public interface DocAccessService {

    UserPrincipal requireUser();

    boolean isTenantAdmin(UserPrincipal user);

    boolean canAccess(Document doc, UserPrincipal user);

    void requireReadable(Document doc, UserPrincipal user);

    long parseId(String raw, String field);
}
