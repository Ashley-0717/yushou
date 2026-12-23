package com.yushou.api.framework.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.JwtService;
import com.yushou.api.framework.web.FilterErrors;
import com.yushou.common.api.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * JWT 鉴权过滤器（接口设计文档 2.8）。
 *
 * <ul>
 *   <li>解析 Authorization: Bearer &lt;accessToken&gt;，把 JWT Claims 转为 {@link UserPrincipal} 写入 {@link AuthContext}；</li>
 *   <li>校验 X-Tenant-Id：与 JWT 中 tenantId 不一致直接 A0303（403）；</li>
 *   <li>enforce=false 时仅解析不拦截（过渡兼容），enforce=true 时非白名单接口缺少有效令牌返回 A0201/A0202；</li>
 *   <li>不处理 /api/webhooks/**（外部回调由飞书验签负责）。</li>
 * </ul>
 *
 * <p>JWT 中不存权限明细：具体接口权限由 {@link RequirePermissions} + {@link PermissionProvider} 校验。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 30)
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final AuthProperties properties;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!path.startsWith("/api/") || path.startsWith("/api/webhooks/")
                || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        boolean publicPath = isPublic(path);
        try {
            String authorization = request.getHeader("Authorization");
            if (authorization != null && authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                String token = authorization.substring(BEARER_PREFIX.length()).trim();
                if (token.isEmpty()) {
                    if (properties.isEnforce() && !publicPath) {
                        FilterErrors.write(objectMapper, response, ErrorCode.UNAUTHENTICATED,
                                "missing access token");
                        return;
                    }
                } else {
                    try {
                        AuthContext.set(toPrincipal(jwtService.parse(token)));
                    } catch (ExpiredJwtException e) {
                        if (properties.isEnforce() && !publicPath) {
                            FilterErrors.write(objectMapper, response, ErrorCode.UNAUTHENTICATED,
                                    "access token expired");
                            return;
                        }
                    } catch (JwtException | IllegalArgumentException e) {
                        if (properties.isEnforce() && !publicPath) {
                            FilterErrors.write(objectMapper, response, ErrorCode.INVALID_TOKEN,
                                    "invalid access token");
                            return;
                        }
                    }
                }
            } else if (properties.isEnforce() && !publicPath) {
                FilterErrors.write(objectMapper, response, ErrorCode.UNAUTHENTICATED,
                        "missing Authorization header");
                return;
            }

            UserPrincipal principal = AuthContext.get();
            if (principal != null) {
                String tenantHeader = request.getHeader("X-Tenant-Id");
                if (tenantHeader != null && !tenantHeader.isBlank()
                        && !principal.tenantId().equals(tenantHeader.trim())) {
                    FilterErrors.write(objectMapper, response, ErrorCode.CROSS_TENANT,
                            "X-Tenant-Id does not match token tenantId");
                    return;
                }
            }
            chain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private boolean isPublic(String path) {
        List<String> patterns = properties.getPublicPaths();
        if (patterns == null) {
            return false;
        }
        for (String pattern : patterns) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private UserPrincipal toPrincipal(Claims claims) {
        return new UserPrincipal(
                claims.getSubject(),
                text(claims.get("tenantId"), "default"),
                text(claims.get("deptId"), ""),
                text(claims.get("name"), ""),
                text(claims.get("email"), ""),
                toStringSet(claims.get("roles")),
                toStringSet(claims.get("permissions")),
                toInt(claims.get("sessionVersion")));
    }

    private static String text(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static int toInt(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    private static Set<String> toStringSet(Object value) {
        Set<String> result = new LinkedHashSet<>();
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    result.add(String.valueOf(item).trim());
                }
            }
        } else if (value instanceof String text) {
            for (String part : text.split("[,\\s]+")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        }
        return result;
    }
}
