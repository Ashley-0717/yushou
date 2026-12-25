package com.yushou.api.storage.support;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/** 从登录主体解析数值型租户/用户 ID（正式版 JWT 中均为雪花 ID 字符串）。 */
public final class StorageAuthSupport {

    private StorageAuthSupport() {
    }

    public static long tenantId(String tenantId) {
        return parseId(tenantId, "tenantId");
    }

    public static long userId(String userId) {
        return parseId(userId, "userId");
    }

    private static long parseId(String value, String name) {
        if (value == null || value.isBlank()) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid principal: " + name + " is missing");
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            // 与第五章 AuthService.parseId / AdminAuthSupport 一致：旧版飞书 JWT 是无效令牌，
            // 不是会话过期；入口已由 JwtAuthFilter 的 A0202 门禁拦下，这里仅作防御性兜底。
            throw BizException.of(ErrorCode.INVALID_TOKEN,
                    "invalid principal: " + name + " (legacy feishu token, sign in again)");
        }
    }
}
