package com.yushou.common.api;

import org.slf4j.MDC;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 请求级 traceId 上下文（接口设计文档 2.3 / 2.13）。
 *
 * <p>由 {@code TraceIdFilter} 在请求入口设置并清理；同时写入 SLF4J MDC，日志模板可通过 %X{traceId} 输出。
 * 异步线程需要手工传递 traceId（禁止依赖 ThreadLocal 自动继承）。</p>
 */
public final class TraceContext {

    public static final String HEADER = "X-Trace-Id";
    public static final String MDC_KEY = "traceId";

    private static final Pattern TRACE_ID_PATTERN = Pattern.compile("^[0-9a-fA-F]{32}$");
    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();

    private TraceContext() {
    }

    public static void set(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            clear();
            return;
        }
        String normalized = traceId.toLowerCase(Locale.ROOT);
        HOLDER.set(normalized);
        MDC.put(MDC_KEY, normalized);
    }

    /** 当前请求的 traceId；未设置时返回 null。 */
    public static String current() {
        return HOLDER.get();
    }

    /** 当前请求的 traceId；未设置时临时生成一个（不写入上下文，避免线程复用污染）。 */
    public static String currentOrNew() {
        String current = HOLDER.get();
        return current != null ? current : newTraceId();
    }

    public static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "").toLowerCase(Locale.ROOT);
    }

    public static boolean isValid(String traceId) {
        return traceId != null && TRACE_ID_PATTERN.matcher(traceId).matches();
    }

    public static void clear() {
        HOLDER.remove();
        MDC.remove(MDC_KEY);
    }
}
