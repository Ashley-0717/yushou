package com.yushou.api.auth.validator;

import com.yushou.api.auth.service.AuthService;
import com.yushou.api.auth.service.TokenService;
import com.yushou.api.framework.auth.TokenSessionValidator;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 第五章会话校验：在 JwtAuthFilter 解析 JWT 后校验 jti 黑名单、用户状态、sessionVersion、租户状态
 * （登出/禁用/权限变更后即时失效）。登出接口允许携带已拉黑令牌重复调用，保证幂等返回成功。
 */
@Component
@RequiredArgsConstructor
public class AuthSessionValidator implements TokenSessionValidator {

    private static final String LOGOUT_PATH = "/api/auth/logout";

    private final TokenService tokenService;
    private final AuthService authService;

    @Override
    public UserPrincipal validate(UserPrincipal principal, String path) {
        boolean logoutPath = LOGOUT_PATH.equals(path);
        if (!logoutPath && tokenService.isBlacklisted(principal.jti())) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "session invalidated");
        }
        AppUser user = authService.validateSession(
                principal.userId(), principal.tenantId(), principal.sessionVersion());
        String deptId = user.getDeptId() == null ? "" : String.valueOf(user.getDeptId());
        return new UserPrincipal(
                principal.userId(),
                principal.tenantId(),
                deptId,
                principal.name(),
                principal.email(),
                principal.roles(),
                principal.permissions(),
                principal.sessionVersion(),
                principal.jti(),
                principal.tokenExpiresAt());
    }
}
