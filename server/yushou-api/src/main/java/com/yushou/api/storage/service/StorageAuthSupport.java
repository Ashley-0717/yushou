package com.yushou.api.storage.service;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/** 从登录主体解析数值型租户/用户 ID（正式版 JWT 中均为雪花 ID 字符串）。 */
final class StorageAuthSupport {

    private StorageAuthSupport() {
    }

    static long tenantId(String tenantId) {
        return parseId(tenantId, "tenantId");
    }

    static long userId(String userId) {
        return parseId(userId, "userId");
    }

    private static long parseId(String value, String name) {
        if (value == null || value.isBlank()) {
            throw BizException.of(ErrorCode.SESSION_EXPIRED, "missing " + name + " in token");
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.SESSION_EXPIRED, "invalid " + name + " in token");
        }
    }
}
