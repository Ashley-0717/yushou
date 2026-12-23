package com.yushou.api.framework.auth;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/**
 * 当前请求的用户/租户上下文（由 JwtAuthFilter 写入并在请求结束时清理）。
 *
 * <p>Service / Controller 通过 {@link #require()} 取当前用户；租户一律取 JWT 中的 tenantId，
 * 不信任请求体或 query 中的 tenantId。</p>
 */
public final class AuthContext {

    private static final ThreadLocal<UserPrincipal> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(UserPrincipal principal) {
        if (principal == null) {
            HOLDER.remove();
        } else {
            HOLDER.set(principal);
        }
    }

    /** 当前登录主体，未登录（或白名单匿名接口）返回 null。 */
    public static UserPrincipal get() {
        return HOLDER.get();
    }

    /** 取当前登录主体，未登录抛 A0201（401）。 */
    public static UserPrincipal require() {
        UserPrincipal principal = HOLDER.get();
        if (principal == null) {
            throw BizException.of(ErrorCode.UNAUTHENTICATED, "missing or invalid access token");
        }
        return principal;
    }

    public static String userId() {
        return require().userId();
    }

    public static String tenantId() {
        return require().tenantId();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
