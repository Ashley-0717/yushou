package com.yushou.api.admin.support;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/**
 * ⚠ 二次验证接口（接口文档 2.9）的请求头门禁。
 *
 * <p>当前框架尚无 {@code POST /api/auth/reauths} 与 {@code X-Reauth-Token} 拦截器实现，
 * 这里做契约级校验：缺失或非法的二次验证令牌返回 A0340 / A0402；正式版由 B1 认证章节
 * 换成会话内短时令牌校验（校验签发主体、有效期、一次性），并保留本入口供回归测试。</p>
 */
public final class ReauthGuard {

    public static final String HEADER = "X-Reauth-Token";
    private static final int MIN_LENGTH = 8;

    private ReauthGuard() {
    }

    public static void require(String token) {
        if (token == null || token.isBlank()) {
            throw BizException.of(ErrorCode.REAUTH_REQUIRED, "missing " + HEADER);
        }
        String value = token.trim();
        if (value.length() < MIN_LENGTH || value.length() > 256 || !value.matches("[A-Za-z0-9._~-]+")) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "invalid " + HEADER + " format");
        }
    }
}
