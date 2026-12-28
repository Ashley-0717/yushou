package com.yushou.api.document.support;

import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.storage.support.FileAccessChecker;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.FileObject;
import com.yushou.mapper.DocumentMapper;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * 文件下载/元数据访问授权：DOCUMENT 类型文件按第八章文档数据权限判定。
 * 覆盖文档所有者、租户级管理员（data_scope=ALL）以及可通过可见共享知识库读取该文档的用户。
 */
@Component
public class DocumentFileAccessChecker implements FileAccessChecker {

    private final DocumentMapper documentMapper;
    private final DocAccessService docAccess;

    public DocumentFileAccessChecker(DocumentMapper documentMapper, DocAccessService docAccess) {
        this.documentMapper = documentMapper;
        this.docAccess = docAccess;
    }

    @Override
    public boolean canAccess(long tenantId, long userId, FileObject file) {
        if (file == null || !"DOCUMENT".equals(file.getBizType())) {
            return false;
        }
        UserPrincipal principal = AuthContext.get();
        if (principal == null
                || !Objects.equals(principal.tenantId(), String.valueOf(tenantId))
                || !Objects.equals(principal.userId(), String.valueOf(userId))) {
            return false;
        }
        Document doc = documentMapper.selectByFileId(tenantId, file.getId());
        return doc != null && docAccess.canAccess(doc, principal);
    }
}
