package com.yushou.api.storage.security;

/**
 * 文件安全扫描扩展点（接口设计文档 14.1：同步完成病毒/违规内容检测）。
 *
 * <p>当前提供基础实现；接入病毒扫描/内容安全服务时替换该 Bean 即可。</p>
 */
@FunctionalInterface
public interface FileSecurityScanner {

    /** 返回 true 表示通过；false 会触发 A0421 并删除已上传对象。 */
    boolean scan(String fileName, String mimeType, long sizeBytes);
}
