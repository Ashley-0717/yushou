package com.yushou.api.framework.web;

import com.yushou.common.api.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;

/**
 * 请求级链路追踪过滤器（最先执行）。
 *
 * <ul>
 *   <li>读取请求头 X-Trace-Id（必须为 32 位十六进制），非法或缺失则生成新的 traceId；</li>
 *   <li>写入 {@link TraceContext}（同时进入 MDC，日志模板可用 %X{traceId}）；</li>
 *   <li>响应头回写 X-Trace-Id 与 X-API-Version，与响应体 traceId 一致；</li>
 *   <li>请求结束后清理上下文，避免线程池复用串号。</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String API_VERSION_HEADER = "X-API-Version";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(TraceContext.HEADER);
        String traceId = TraceContext.isValid(incoming)
                ? incoming.toLowerCase(Locale.ROOT)
                : TraceContext.newTraceId();
        TraceContext.set(traceId);
        response.setHeader(TraceContext.HEADER, traceId);
        response.setHeader(API_VERSION_HEADER, ApiProperties.DEFAULT_VERSION);
        try {
            chain.doFilter(request, response);
        } finally {
            TraceContext.clear();
        }
    }
}
