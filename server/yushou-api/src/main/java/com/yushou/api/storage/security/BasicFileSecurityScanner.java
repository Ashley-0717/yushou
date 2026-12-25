package com.yushou.api.storage.security;

import org.springframework.stereotype.Component;

/**
 * 基础安全扫描：类型/扩展名已在前置校验，这里仅做最小兜底；
 * 生产应替换为病毒扫描或内容安全服务实现。
 */
@Component
public class BasicFileSecurityScanner implements FileSecurityScanner {

    @Override
    public boolean scan(String fileName, String mimeType, long sizeBytes) {
        return fileName != null && !fileName.isBlank() && sizeBytes > 0;
    }
}
