package com.yushou.api.framework.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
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
import java.util.List;

/**
 * X-API-Version 校验（接口设计文档 2.1 / 2.3）。
 *
 * <ul>
 *   <li>缺省按 1.0 处理（当前不强制携带，require-version=true 时缺失返回 A0401）；</li>
 *   <li>不支持的版本返回 A0403（400）。</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class ApiVersionFilter extends OncePerRequestFilter {

    private final ApiProperties properties;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!properties.isVersionCheckEnabled() || !path.startsWith("/api/") || isExcluded(path)) {
            chain.doFilter(request, response);
            return;
        }
        String version = request.getHeader(TraceIdFilter.API_VERSION_HEADER);
        if (version == null || version.isBlank()) {
            if (properties.isRequireVersion()) {
                FilterErrors.write(objectMapper, response, ErrorCode.PARAM_MISSING,
                        "X-API-Version header is required");
                return;
            }
        } else if (!properties.getVersion().equals(version.trim())) {
            FilterErrors.write(objectMapper, response, ErrorCode.PARAM_OUT_OF_RANGE,
                    "unsupported X-API-Version: " + version.trim() + ", expected " + properties.getVersion());
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isExcluded(String path) {
        List<String> excluded = properties.getExcludedPaths();
        if (excluded == null) {
            return false;
        }
        for (String pattern : excluded) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }
}
