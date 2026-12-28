package com.yushou.api.storage.support;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.model.entity.FileObject;

/**
 * 文件下载内容脱敏扩展点：敏感文档（L3）被共享知识库内非所有者/非管理员访问时，
 * 下载链接改为后端生成的脱敏文本副本，避免原文件绕过密级脱敏。
 */
public interface FileContentSanitizer {

    /** 当前用户下载该文件时是否需要改用脱敏副本 */
    boolean requiresMasking(UserPrincipal user, FileObject file);

    /** 生成脱敏副本；文件不存在/不属于敏感文档时返回 null */
    SanitizedDownload buildMasked(FileObject file);

    default String maskedFileName(String originalName) {
        String name = originalName == null ? "" : originalName.trim();
        if (name.isEmpty()) {
            return "document-脱敏.txt";
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base + "-脱敏.txt";
    }

    /** 脱敏副本（文本类，UTF-8 字节） */
    record SanitizedDownload(String fileName, String mimeType, byte[] content) {
    }
}
