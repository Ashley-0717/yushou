package com.yushou.api.admin.support;

import com.yushou.api.framework.auth.AuthContext;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/**
 * 管理后台从登录主体解析数值型雪花 ID（第五章正式 JWT 中 sub / tenantId 均为十进制字符串）。
 *
 * <p>旧版飞书 JWT 缺 tenantId 或非数值时，入口已被 JwtAuthFilter 以 A0202 拒绝；
 * 这里保持一致的错误码语义（与第五章 AuthService.parseId 相同），作为绕过 filter 时的
 * 防御性兜底，不再误报 A0230「会话已失效」。</p>
 */
public final class AdminAuthSupport {

    private AdminAuthSupport() {
    }

    public static UserPrincipal principal() {
        return AuthContext.require();
    }

    public static long tenantId() {
        return parseId(AuthContext.tenantId(), "tenantId");
    }

    public static long userId() {
        return parseId(AuthContext.userId(), "userId");
    }

    public static long parseId(String value, String name) {
        if (value == null || value.isBlank()) {
            throw BizException.of(ErrorCode.INVALID_TOKEN, "invalid principal: " + name + " is missing");
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN,
                    "invalid principal: " + name + " (legacy feishu token, sign in again)");
        }
    }
}
