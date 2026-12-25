package com.yushou.api.framework.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.JwtService;
import com.yushou.api.framework.web.FilterErrors;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
 *   <li>enforce=false 时仅解析不拦截（过渡兼容）：未携带令牌放行；携带但无效/过期的令牌在非白名单接口仍按 A0201/A0202 拒绝；
 *       enforce=true 时非白名单接口缺少有效令牌返回 A0201/A0202；</li>
 *   <li>若容器中注册了 {@link TokenSessionValidator}（认证章节实现），进一步校验 jti 黑名单、sessionVersion、
 *       用户/租户状态，失效返回 A0230；</li>
 *   <li>不处理 /api/webhooks/**（外部回调由飞书验签负责）。</li>
 * </ul>
 *
 * <p>JWT 中不存权限明细：具体接口权限由 {@link RequirePermissions} + {@link PermissionProvider} 校验。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 30)
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String LEGACY_TOKEN_TIP = "登录凭证为旧版或无效，请重新登录获取新的访问令牌。";

    private final JwtService jwtService;
    private final AuthProperties properties;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<TokenSessionValidator> sessionValidatorProvider;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    /** 兼容单测/无会话校验场景的构造。 */
    public JwtAuthFilter(JwtService jwtService, AuthProperties properties, ObjectMapper objectMapper) {
        this(jwtService, properties, objectMapper, null);
    }

    @Autowired
    public JwtAuthFilter(JwtService jwtService, AuthProperties properties, ObjectMapper objectMapper,
                         ObjectProvider<TokenSessionValidator> sessionValidatorProvider) {
        this.jwtService = jwtService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.sessionValidatorProvider = sessionValidatorProvider;
    }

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
                        UserPrincipal principal = toPrincipal(jwtService.parse(token));
                        TokenSessionValidator validator = sessionValidatorProvider == null
                                ? null : sessionValidatorProvider.getIfAvailable();
                        if (validator != null && !publicPath) {
                            principal = validator.validate(principal, path);
                        }
                        AuthContext.set(principal);
                    } catch (ExpiredJwtException e) {
                        if (!publicPath) {
                            FilterErrors.write(objectMapper, response, ErrorCode.UNAUTHENTICATED,
                                    "access token expired");
                            return;
                        }
                    } catch (BizException e) {
                        if (!publicPath) {
                            FilterErrors.write(objectMapper, response, e.getErrorCode(), e.getMessage(), e.getUserTip());
                            return;
                        }
                    } catch (JwtException | IllegalArgumentException e) {
                        if (!publicPath) {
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
        long expiresAt = claims.getExpiration() == null ? 0L : claims.getExpiration().toInstant().getEpochSecond();
        String jti = claims.getId();
        if (jti == null) {
            Object claim = claims.get("jti");
            jti = claim == null ? "" : String.valueOf(claim);
        }
        return new UserPrincipal(
                numericSnowflakeId(claims.getSubject(), "userId"),
                numericSnowflakeId(claims.get("tenantId"), "tenantId"),
                text(claims.get("deptId"), ""),
                text(claims.get("name"), ""),
                text(claims.get("email"), ""),
                toStringSet(claims.get("roles")),
                toStringSet(claims.get("permissions")),
                toInt(claims.get("sessionVersion")),
                jti,
                expiresAt);
    }

    /**
     * 第五章正式登录 JWT 的 sub 与 tenantId 必须是雪花 ID 的十进制字符串
     * （{@code TokenService.issueBundle} 用 {@code String.valueOf(id)} 写入 claims）。
     *
     * <p>旧版飞书 JWT 以 open_id / union_id 作 sub 且不带 tenantId，过去会被静默回落成
     * {@code "default"}，一路漏到业务层抛 A0230「当前会话已失效」，且租户隔离失效。
     * 这里在入口统一识别并拒绝为 A0202，提示前端重新登录换取正式令牌；
     * 白名单接口（登录/刷新等）不受影响，因为 {@code catch (BizException)} 分支只在
     * 非 publicPath 时输出错误。</p>
     */
    private static String numericSnowflakeId(Object value, String name) {
        String textValue = value == null ? "" : String.valueOf(value).trim();
        if (textValue.isEmpty()) {
            throw BizException.of(ErrorCode.INVALID_TOKEN,
                    "legacy or invalid access token: " + name + " is missing", LEGACY_TOKEN_TIP);
        }
        try {
            if (Long.parseLong(textValue) <= 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw BizException.of(ErrorCode.INVALID_TOKEN,
                    "legacy or invalid access token: " + name + " is not a numeric snowflake id", LEGACY_TOKEN_TIP);
        }
        return textValue;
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
