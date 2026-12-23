package com.yushou.api.framework.auth;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/**
 * 功能权限拦截器：处理 Controller 上的 {@link RequirePermissions}。
 *
 * <p>登录后的权限集合优先取 {@link PermissionProvider}；数据级权限（ACL/数据范围/敏感级别）
 * 仍在 Service 内按资源校验，不由此处替代。</p>
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private final ObjectProvider<PermissionProvider> permissionProvider;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        RequirePermissions required = handlerMethod.getMethodAnnotation(RequirePermissions.class);
        if (required == null) {
            required = handlerMethod.getBeanType().getAnnotation(RequirePermissions.class);
        }
        if (required == null || required.value().length == 0) {
            return true;
        }
        UserPrincipal principal = AuthContext.require();
        Set<String> permissions = principal.permissions();
        PermissionProvider provider = permissionProvider.getIfAvailable();
        if (provider != null) {
            Set<String> resolved = provider.permissionsOf(principal);
            if (resolved != null) {
                permissions = resolved;
            }
        }
        for (String code : required.value()) {
            if (!permissions.contains(code)) {
                throw BizException.of(ErrorCode.FORBIDDEN, "missing permission: " + code);
            }
        }
        return true;
    }
}
