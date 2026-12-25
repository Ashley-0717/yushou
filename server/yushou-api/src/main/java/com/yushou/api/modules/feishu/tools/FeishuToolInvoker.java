package com.yushou.api.modules.feishu.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.audit.service.AuditService;
import com.yushou.api.config.AsyncConfig;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 16.2 工具统一调用入口（B2 网关经此调用 B3 适配器与注册契约）。
 *
 * <p>按接口文档 16.2 顺序执行：定义/启用校验 → requiresConfirmation 门控 → JSON Schema 校验
 * → 超时（读 5s / 写 10s）→ 仅幂等读重试（指数退避 + 抖动，总耗时不超读超时）→ tool_call 审计
 * （入参/结果摘要、外部单号、耗时）。任何失败都返回 {@code success=false} 的统一结果，不向网关抛异常。</p>
 */
@Service
public class FeishuToolInvoker {

    private static final Logger log = LoggerFactory.getLogger(FeishuToolInvoker.class);

    private static final Set<String> TRANSIENT_ERRORS = Set.of(
            ErrorCode.INTERNAL_ERROR.getCode(), ErrorCode.TIMEOUT.getCode(), ErrorCode.DEGRADED.getCode(),
            ErrorCode.SYSTEM_PROTECTED.getCode(), ErrorCode.THIRD_PARTY_ERROR.getCode(),
            ErrorCode.FEISHU_API_ERROR.getCode(), ErrorCode.FEISHU_RATE_LIMITED.getCode());

    private static final List<String> EXTERNAL_ID_KEYS = List.of(
            "messageId", "eventId", "taskId", "docToken", "transcriptId");

    private final FeishuToolRegistry registry;
    private final FeishuToolSchemaValidator validator;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Executor executor;
    private final long readTimeoutMs;
    private final long writeTimeoutMs;
    private final int maxReadAttempts;
    private final long backoffBaseMs;

    public FeishuToolInvoker(FeishuToolRegistry registry,
                            FeishuToolSchemaValidator validator,
                            AuditService auditService,
                            ObjectMapper objectMapper,
                            @Qualifier(AsyncConfig.TASK_EXECUTOR) Executor executor,
                            @Value("${yushou.feishu.tool.read-timeout-ms:5000}") long readTimeoutMs,
                            @Value("${yushou.feishu.tool.write-timeout-ms:10000}") long writeTimeoutMs,
                            @Value("${yushou.feishu.tool.max-read-attempts:3}") int maxReadAttempts,
                            @Value("${yushou.feishu.tool.retry-backoff-ms:40}") long backoffBaseMs) {
        this.registry = registry;
        this.validator = validator;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.executor = executor;
        this.readTimeoutMs = readTimeoutMs;
        this.writeTimeoutMs = writeTimeoutMs;
        this.maxReadAttempts = maxReadAttempts;
        this.backoffBaseMs = backoffBaseMs;
    }

    public FeishuToolResult invoke(String toolName, Map<String, Object> arguments, FeishuToolContext context) {
        long started = System.currentTimeMillis();
        FeishuToolContext ctx = context == null ? FeishuToolContext.agent(0L, 0L) : context;
        FeishuToolDefinition definition = registry.find(toolName);
        if (definition == null) {
            return finish(started, toolName, ctx, arguments,
                    FeishuToolResult.fail(ErrorCode.NOT_FOUND.getCode(), "tool not found: " + toolName));
        }
        if (!definition.enabled() || registry.adapter(toolName) == null) {
            return finish(started, toolName, ctx, arguments,
                    FeishuToolResult.fail(ErrorCode.FORBIDDEN.getCode(),
                            "tool is reserved for V1.1 and not registered in V1.0: " + toolName));
        }
        if (!allowed(definition, arguments, ctx)) {
            return finish(started, toolName, ctx, arguments,
                    FeishuToolResult.fail(ErrorCode.FORBIDDEN.getCode(),
                            "tool requires confirmation, only confirmation executor may call"));
        }
        try {
            validator.validate(definition, arguments);
        } catch (BizException e) {
            return finish(started, toolName, ctx, arguments,
                    FeishuToolResult.fail(e.getErrorCode(), e.getMessage()));
        }

        long timeoutMs = definition.isWrite() ? writeTimeoutMs : readTimeoutMs;
        long deadline = started + timeoutMs;
        int attempts = definition.retryable() ? Math.max(1, maxReadAttempts) : 1;
        FeishuToolResult result = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                result = FeishuToolResult.fail(ErrorCode.TIMEOUT.getCode(), "tool call deadline exceeded");
                break;
            }
            result = callWithTimeout(definition, arguments, ctx, remaining);
            if (result.success() || attempt == attempts || !TRANSIENT_ERRORS.contains(result.errorCode())) {
                break;
            }
            long base = backoffBaseMs * (1L << Math.min(attempt - 1, 5));
            long wait = base + ThreadLocalRandom.current().nextLong(base / 2 + 1);
            if (System.currentTimeMillis() + wait >= deadline) {
                break;
            }
            try {
                Thread.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return finish(started, toolName, ctx, arguments, result);
    }

    private boolean allowed(FeishuToolDefinition definition, Map<String, Object> arguments,
                             FeishuToolContext context) {
        if (!definition.requiresConfirmation()) {
            return true;
        }
        if (context.source() == FeishuToolContext.CallSource.CONFIRMATION_EXECUTOR) {
            return true;
        }
        // 16.2 例外：系统进度通知给发起人本人（仅 feishu_im_send_card）
        if (context.source() == FeishuToolContext.CallSource.SYSTEM_NOTIFICATION
                && definition.selfNotificationAllowed()
                && "open_id".equals(arguments.get("receiveIdType"))
                && context.selfOpenId() != null
                && context.selfOpenId().equals(arguments.get("receiveId"))) {
            return true;
        }
        return false;
    }

    private FeishuToolResult callWithTimeout(FeishuToolDefinition definition, Map<String, Object> arguments,
                                             FeishuToolContext context, long remainingMs) {
        FeishuToolAdapter adapter = registry.adapter(definition.name());
        CompletableFuture<FeishuToolResult> future = CompletableFuture.supplyAsync(
                () -> safeInvoke(adapter, definition.name(), arguments, context), executor);
        try {
            return future.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            return FeishuToolResult.fail(ErrorCode.TIMEOUT.getCode(), "tool call timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return FeishuToolResult.fail(ErrorCode.INTERNAL_ERROR.getCode(), "tool call interrupted");
        } catch (ExecutionException e) {
            return FeishuToolResult.fail(ErrorCode.INTERNAL_ERROR.getCode(), e.getClass().getSimpleName());
        }
    }

    private FeishuToolResult safeInvoke(FeishuToolAdapter adapter, String toolName,
                                        Map<String, Object> arguments, FeishuToolContext context) {
        try {
            return adapter.invoke(toolName, arguments, context);
        } catch (BizException e) {
            return FeishuToolResult.fail(e.getErrorCode(), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("feishu tool invocation failed: tool={}, error={}", toolName, e.getClass().getSimpleName());
            return FeishuToolResult.fail(ErrorCode.INTERNAL_ERROR.getCode(), e.getClass().getSimpleName());
        }
    }

    private FeishuToolResult finish(long started, String toolName, FeishuToolContext context,
                                    Map<String, Object> arguments, FeishuToolResult result) {
        long latencyMs = System.currentTimeMillis() - started;
        String externalId = externalId(result);
        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("tool", toolName);
        digest.put("source", context.source().name());
        digest.put("argumentKeys", arguments == null ? List.of() : arguments.keySet());
        digest.put("resultKeys", result.data().keySet());
        digest.put("externalId", externalId);
        digest.put("confirmationId", context.confirmationId());
        digest.put("latencyMs", latencyMs);
        String digestSource;
        try {
            digestSource = objectMapper.writeValueAsString(digest);
        } catch (Exception e) {
            digestSource = toolName + ":" + latencyMs;
        }
        try {
            auditService.recordOutcome(context.principal(), context.tenantId(), context.userId(), "tool_call",
                    "MCP_TOOL", toolName, digestSource, result.success(), result.errorCode(),
                    result.errorMessage(), context.taskId(),
                    context.source() == FeishuToolContext.CallSource.CONFIRMATION_EXECUTOR ? context.userId() : null,
                    null);
        } catch (RuntimeException e) {
            log.warn("feishu tool audit failed: tool={}, error={}", toolName, e.getClass().getSimpleName());
        }
        log.info("tool_call: tool={}, source={}, success={}, errorCode={}, externalId={}, latencyMs={}",
                toolName, context.source(), result.success(), result.errorCode(), externalId, latencyMs);
        return result;
    }

    private String externalId(FeishuToolResult result) {
        for (String key : EXTERNAL_ID_KEYS) {
            Object value = result.data().get(key);
            if (value != null && !String.valueOf(value).isBlank()) {
                return String.valueOf(value);
            }
        }
        return "";
    }
}
