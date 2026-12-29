package com.yushou.api.llm.service.impl;

import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.safety.ContentSafetyDecision;
import com.yushou.api.safety.ContentSafetyGuard;
import com.yushou.api.safety.ContentSafetyVerdict;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Qwen（DashScope OpenAI 兼容模式）模型网关。
 *
 * <p>职责：
 * <ul>
 *   <li>统一封装对话模型调用（同步 / SSE 流式），业务侧不直接依赖供应商 SDK；</li>
 *   <li>校验输入与密钥配置，密钥只出现在请求头，绝不进入日志或响应；</li>
 *   <li>对 429/5xx/超时/网络异常做有限次指数退避重试，重试耗尽后可按配置切换备用模型；</li>
 *   <li>按模型维度熔断，避免下游持续故障时被反复打满；</li>
 *   <li>把上游错误映射为接口文档定义的 C0101/C0102 错误码与安全的 userTip；</li>
 *   <li>解析 token 用量并输出不含提示词/回复正文的结构化日志，供后续租户计费接入。</li>
 * </ul>
 *
 * <p>流式调用在已经向用户输出增量后不会再自动重试或切换模型，避免内容重复或拼接错乱。</p>
 */
@Slf4j
@Service
public class QwenServiceImpl implements QwenService {

    private static final String USER_TIP_BAD_INPUT = "提交的内容格式不正确，请检查后重试。";

    private static final Set<String> ALLOWED_ROLES = Set.of("system", "user", "assistant");
    private static final int MAX_ERROR_DETAIL = 200;
    private static final int MAX_ERROR_BODY_LINES = 20;
    private static final long MAX_RETRY_AFTER_MS = 5_000L;

    private final QwenProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final QwenCircuitBreaker circuitBreaker;
    private final ContentSafetyGuard contentSafetyGuard;
    private final MeterRegistry meterRegistry;
    private final Duration requestTimeout;
    private final int maxRetries;
    private final long retryBackoffMillis;
    private final String completionsUrl;

    @Autowired
    public QwenServiceImpl(QwenProperties props, ObjectMapper objectMapper,
                           ContentSafetyGuard contentSafetyGuard, MeterRegistry meterRegistry) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.contentSafetyGuard = contentSafetyGuard == null ? ContentSafetyGuard.NO_OP : contentSafetyGuard;
        this.meterRegistry = meterRegistry;
        this.requestTimeout = Duration.ofSeconds(clamp(props.getTimeoutSeconds(), 1, 600));
        this.maxRetries = clamp(props.getMaxRetries(), 0, 5);
        this.retryBackoffMillis = clamp(props.getRetryBackoffMillis(), 0L, 10_000L);
        this.completionsUrl = buildCompletionsUrl(props.getBaseUrl());
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(clamp(props.getConnectTimeoutSeconds(), 1, 60)))
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        this.circuitBreaker = new QwenCircuitBreaker(
                props.getCircuitBreakerFailureThreshold(),
                clamp(props.getCircuitBreakerOpenSeconds(), 0, 86_400) * 1000L);
    }

    /** 单测/工具构造：内容安全直通、指标写入独立 SimpleMeterRegistry（不影响业务）。 */
    public QwenServiceImpl(QwenProperties props, ObjectMapper objectMapper) {
        this(props, objectMapper, ContentSafetyGuard.NO_OP, new SimpleMeterRegistry());
    }

    /** 同步对话：返回完整回复、实际模型、用量与耗时。 */
    @Override
    public QwenChatResult chat(List<Map<String, Object>> messages) {
        validateMessages(messages);
        checkInputSafety(messages);
        long callStartedNanos = System.nanoTime();
        String apiKey = requireApiKey();
        List<String> candidates = candidateModels();
        ModelCallException lastError = null;

        chatLoop:
        for (int modelIndex = 0; modelIndex < candidates.size(); modelIndex++) {
            String model = candidates.get(modelIndex);
            boolean fallback = modelIndex > 0;
            if (circuitBreaker.isOpen(model)) {
                lastError = unavailable("qwen circuit open for model " + model, false, 0);
                log.warn("qwen chat skip model={} reason=circuit_open", model);
                continue;
            }
            for (int attempt = 0; attempt <= maxRetries; attempt++) {
                long startedNanos = System.nanoTime();
                try {
                    QwenChatResult result = applyOutputSafety(
                            callSync(model, apiKey, messages, fallback, startedNanos));
                    circuitBreaker.recordSuccess(model);
                    logSuccess("chat", result, model, attempt + 1);
                    recordLlmMetric("chat", "success", result.model(), result.latencyMs());
                    return result;
                } catch (ModelCallException e) {
                    lastError = e;
                    if (e.retryable && attempt < maxRetries) {
                        log.warn("qwen chat retry model={} nextAttempt={} code={} detail={}",
                                model, attempt + 2, e.error.getErrorCode(), safeDetail(e.error.getMessage()));
                        if (!sleepBackoff(attempt, e.retryAfterMs)) {
                            lastError = unavailable("qwen call interrupted during retry backoff", false, 0);
                            break chatLoop;
                        }
                        continue;
                    }
                    boolean opened = circuitBreaker.recordFailure(model);
                    log.warn("qwen chat failed model={} attempts={} code={} circuitOpened={} detail={}",
                            model, attempt + 1, e.error.getErrorCode(), opened, safeDetail(e.error.getMessage()));
                    break;
                }
            }
        }
        recordLlmMetric("chat", "error", candidates.isEmpty() ? "unknown" : candidates.get(0),
                elapsedMillis(callStartedNanos));
        throw lastError != null ? lastError.error : unavailable("no model available", false, 0).error;
    }

    /**
     * 流式对话：逐增量回调，结束时回调完整汇总；失败时回调映射后的业务异常。
     * 本方法不抛出业务异常（校验/配置错误也通过 onError 返回），并保证只触发一次终态回调。
     */
    @Override
    public void stream(List<Map<String, Object>> messages, QwenStreamListener listener) {
        try {
            validateMessages(messages);
            checkInputSafety(messages);
            long callStartedNanos = System.nanoTime();
            String apiKey = requireApiKey();
            List<String> candidates = candidateModels();
            ModelCallException lastError = null;

            streamLoop:
            for (int modelIndex = 0; modelIndex < candidates.size(); modelIndex++) {
                String model = candidates.get(modelIndex);
                boolean fallback = modelIndex > 0;
                if (circuitBreaker.isOpen(model)) {
                    lastError = unavailable("qwen circuit open for model " + model, false, 0);
                    log.warn("qwen stream skip model={} reason=circuit_open", model);
                    continue;
                }
                for (int attempt = 0; attempt <= maxRetries; attempt++) {
                    StreamState state = new StreamState(System.nanoTime());
                    SafetyDeltaBuffer deltaBuffer = outputMaskActive() ? new SafetyDeltaBuffer(listener) : null;
                    QwenStreamListener upstreamListener = deltaBuffer == null ? listener : deltaBuffer.asListener();
                    try {
                        streamOnce(model, apiKey, messages, fallback, state, upstreamListener);
                        if (state.reply.isEmpty()) {
                            throw abnormal("qwen stream returned empty content", true, 0);
                        }
                        circuitBreaker.recordSuccess(model);
                        String finishReason = state.finishReason == null || state.finishReason.isBlank()
                                ? "stop" : state.finishReason;
                        String actualModel = state.usedModel == null || state.usedModel.isBlank()
                                ? model : state.usedModel;
                        QwenChatResult rawResult = new QwenChatResult(
                                state.reply.toString(), actualModel, finishReason, state.usage,
                                elapsedMillis(state.startedNanos), fallback);
                        if (deltaBuffer != null) {
                            deltaBuffer.flushPending();
                        }
                        QwenChatResult result = applyOutputSafety(rawResult);
                        logSuccess("stream", result, model, attempt + 1);
                        recordLlmMetric("stream", "success", result.model(), result.latencyMs());
                        try {
                            listener.onComplete(result);
                        } catch (RuntimeException e) {
                            log.debug("qwen stream onComplete listener failed: {}", e.getClass().getSimpleName());
                        }
                        return;
                    } catch (StreamAbortedException e) {
                        log.debug("qwen stream aborted by caller: {}", e.getClass().getSimpleName());
                        return;
                    } catch (ModelCallException e) {
                        lastError = e;
                        if (state.emitted) {
                            // 已产生部分输出，不能重试或切换模型，否则前端会看到重复/错乱内容
                            boolean opened = circuitBreaker.recordFailure(model);
                            log.warn("qwen stream interrupted after partial output model={} code={} circuitOpened={} detail={}",
                                    model, e.error.getErrorCode(), opened, safeDetail(e.error.getMessage()));
                            recordLlmMetric("stream", "error", model, elapsedMillis(callStartedNanos));
                            notifyError(listener, e.error);
                            return;
                        }
                        if (e.retryable && attempt < maxRetries) {
                            log.warn("qwen stream retry model={} nextAttempt={} code={} detail={}",
                                    model, attempt + 2, e.error.getErrorCode(), safeDetail(e.error.getMessage()));
                            if (!sleepBackoff(attempt, e.retryAfterMs)) {
                                lastError = unavailable("qwen call interrupted during retry backoff", false, 0);
                                break streamLoop;
                            }
                            continue;
                        }
                        boolean opened = circuitBreaker.recordFailure(model);
                        log.warn("qwen stream failed model={} attempts={} code={} circuitOpened={} detail={}",
                                model, attempt + 1, e.error.getErrorCode(), opened, safeDetail(e.error.getMessage()));
                        break;
                    }
                }
            }
            recordLlmMetric("stream", "error", candidates.isEmpty() ? "unknown" : candidates.get(0),
                    elapsedMillis(callStartedNanos));
            notifyError(listener, lastError != null
                    ? lastError.error : unavailable("no model available", false, 0).error);
        } catch (BizException e) {
            notifyError(listener, e);
        } catch (RuntimeException e) {
            log.error("qwen stream unexpected failure: {}", e.getClass().getSimpleName());
            notifyError(listener, new BizException("B0001", "unexpected model gateway error",
                    "系统开小差了，请稍后重试；如持续失败请联系管理员。", HttpStatus.INTERNAL_SERVER_ERROR));
        }
    }

    // ------------------------------------------------------------------
    // 同步调用
    // ------------------------------------------------------------------

    private QwenChatResult callSync(String model, String apiKey, List<Map<String, Object>> messages,
                                    boolean fallback, long startedNanos) throws ModelCallException {
        HttpRequest request = buildRequest(model, messages, false, apiKey);
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            throw unavailable("qwen request timeout after " + requestTimeout.toSeconds() + "s", true, 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("qwen call interrupted", false, 0);
        } catch (IOException e) {
            throw unavailable("qwen network error: " + e.getClass().getSimpleName(), true, 0);
        }
        if (response.statusCode() != 200) {
            throw classifyHttpError(response.statusCode(),
                    response.headers().firstValue("Retry-After").orElse(null), response.body());
        }
        return parseSyncResponse(response.body(), model, fallback, startedNanos);
    }

    private QwenChatResult parseSyncResponse(String responseBody, String requestedModel,
                                             boolean fallback, long startedNanos) throws ModelCallException {
        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody);
        } catch (Exception e) {
            throw abnormal("qwen returned invalid JSON", true, 0);
        }
        if (root == null || !root.isObject()) {
            throw abnormal("qwen returned non-object JSON", true, 0);
        }
        if (root.hasNonNull("error")) {
            throw abnormal("qwen returned error payload: " + extractErrorMessage(root), true, 0);
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw abnormal("qwen response has no choices", true, 0);
        }
        JsonNode choice = choices.get(0);
        JsonNode contentNode = choice.path("message").path("content");
        if (contentNode.isMissingNode() || contentNode.isNull() || !contentNode.isTextual()) {
            throw abnormal("qwen response content is missing", true, 0);
        }
        String reply = contentNode.asText();
        if (reply == null || reply.isBlank()) {
            throw abnormal("qwen response content is empty", true, 0);
        }
        String finishReason = choice.path("finish_reason").asText("");
        if (finishReason.isBlank()) {
            finishReason = "stop";
        }
        String actualModel = root.path("model").asText("");
        if (actualModel.isBlank()) {
            actualModel = requestedModel;
        }
        return new QwenChatResult(reply, actualModel, finishReason, parseUsage(root.path("usage")),
                elapsedMillis(startedNanos), fallback);
    }

    // ------------------------------------------------------------------
    // 流式调用
    // ------------------------------------------------------------------

    private void streamOnce(String model, String apiKey, List<Map<String, Object>> messages,
                            boolean fallback, StreamState state, QwenStreamListener listener)
            throws ModelCallException {
        HttpRequest request = buildRequest(model, messages, true, apiKey);
        HttpResponse<Stream<String>> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
        } catch (HttpTimeoutException e) {
            throw unavailable("qwen stream timeout after " + requestTimeout.toSeconds() + "s", true, 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("qwen stream interrupted", false, 0);
        } catch (IOException e) {
            throw unavailable("qwen stream network error: " + e.getClass().getSimpleName(), true, 0);
        }
        if (response.statusCode() != 200) {
            String body;
            try (Stream<String> lines = response.body()) {
                body = lines.limit(MAX_ERROR_BODY_LINES).collect(Collectors.joining("\n"));
            }
            throw classifyHttpError(response.statusCode(),
                    response.headers().firstValue("Retry-After").orElse(null), body);
        }
        try (Stream<String> lines = response.body()) {
            Iterator<String> iterator = lines.iterator();
            while (iterator.hasNext()) {
                String line = iterator.next();
                if (line == null || line.isBlank() || line.startsWith(":")) {
                    continue;
                }
                if (!line.startsWith("data:")) {
                    continue;
                }
                String data = line.substring(5).trim();
                if (data.isEmpty()) {
                    continue;
                }
                if ("[DONE]".equals(data)) {
                    return;
                }
                JsonNode chunk;
                try {
                    chunk = objectMapper.readTree(data);
                } catch (Exception e) {
                    log.debug("qwen stream skip malformed chunk");
                    continue;
                }
                if (chunk == null || !chunk.isObject()) {
                    continue;
                }
                if (chunk.hasNonNull("error")) {
                    throw abnormal("qwen stream error payload: " + extractErrorMessage(chunk), true, 0);
                }
                String chunkModel = chunk.path("model").asText("");
                if (!chunkModel.isBlank()) {
                    state.usedModel = chunkModel;
                }
                JsonNode usageNode = chunk.path("usage");
                if (!usageNode.isMissingNode() && !usageNode.isNull()) {
                    state.usage = parseUsage(usageNode);
                }
                JsonNode choices = chunk.path("choices");
                if (!choices.isArray() || choices.isEmpty()) {
                    continue;
                }
                JsonNode choice = choices.get(0);
                String finishReason = choice.path("finish_reason").asText("");
                if (!finishReason.isBlank()) {
                    state.finishReason = finishReason;
                }
                JsonNode contentNode = choice.path("delta").path("content");
                if (contentNode.isMissingNode() || contentNode.isNull() || !contentNode.isTextual()) {
                    continue;
                }
                String delta = contentNode.asText();
                if (delta.isEmpty()) {
                    continue;
                }
                state.emitted = true;
                state.reply.append(delta);
                try {
                    listener.onDelta(delta);
                } catch (RuntimeException e) {
                    throw new StreamAbortedException(e);
                }
            }
        } catch (StreamAbortedException | ModelCallException e) {
            throw e;
        } catch (Exception e) {
            // 读取流过程中连接中断 / 上游异常；若已输出过内容，外层不会再自动重试
            throw unavailable("qwen stream read failed: " + e.getClass().getSimpleName(), true, 0);
        }
    }

    // ------------------------------------------------------------------
    // 请求构造、校验与错误映射
    // ------------------------------------------------------------------

    private HttpRequest buildRequest(String model, List<Map<String, Object>> messages,
                                     boolean stream, String apiKey) throws ModelCallException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", stream);
        if (props.getTemperature() != null) {
            body.put("temperature", props.getTemperature());
        }
        if (props.getMaxTokens() != null && props.getMaxTokens() > 0) {
            body.put("max_tokens", props.getMaxTokens());
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new ModelCallException(new BizException("A0402", "消息内容无法序列化",
                    USER_TIP_BAD_INPUT, HttpStatus.BAD_REQUEST), false, 0);
        }
        return HttpRequest.newBuilder()
                .uri(URI.create(completionsUrl))
                .timeout(requestTimeout)
                .header("Content-Type", "application/json")
                .header("Accept", stream ? "text/event-stream" : "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
    }

    private void validateMessages(List<Map<String, Object>> messages) {
        if (messages == null || messages.isEmpty()) {
            throw BizException.badRequest("messages 不能为空");
        }
        for (Map<String, Object> message : messages) {
            if (message == null) {
                throw badInput("messages 中存在空元素");
            }
            Object role = message.get("role");
            Object content = message.get("content");
            if (!(role instanceof String) || !ALLOWED_ROLES.contains(role)) {
                throw badInput("消息 role 仅支持 system/user/assistant");
            }
            if (!(content instanceof String) || ((String) content).isBlank()) {
                throw badInput("消息 content 不能为空");
            }
        }
    }

    private BizException badInput(String detail) {
        return new BizException("A0402", detail, USER_TIP_BAD_INPUT, HttpStatus.BAD_REQUEST);
    }

    private String requireApiKey() {
        String apiKey = props.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            log.error("qwen api key is not configured; check QWEN_API_KEY");
            throw new BizException("C0101", "Qwen API key is not configured",
                    USER_TIP_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE);
        }
        return apiKey.trim();
    }

    private List<String> candidateModels() {
        String primary = props.getModel() == null || props.getModel().isBlank()
                ? "qwen-plus" : props.getModel().trim();
        List<String> models = new ArrayList<>(2);
        models.add(primary);
        String fallback = props.getFallbackModel();
        if (fallback != null && !fallback.isBlank()) {
            String trimmed = fallback.trim();
            if (!trimmed.equals(primary)) {
                models.add(trimmed);
            }
        }
        return models;
    }

    private static String buildCompletionsUrl(String baseUrl) {
        String base = baseUrl == null || baseUrl.isBlank()
                ? "https://dashscope.aliyuncs.com/compatible-mode/v1" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.endsWith("/chat/completions") ? base : base + "/chat/completions";
    }

    private ModelCallException classifyHttpError(int status, String retryAfterHeader, String body) {
        String detail = extractErrorMessage(body);
        boolean retryable = status == 408 || status == 425 || status == 429 || status >= 500;
        long retryAfterMs = parseRetryAfterMillis(retryAfterHeader);
        if (status == 401 || status == 403) {
            // 凭证或权限问题属于服务端配置/账号问题，不向用户暴露上游鉴权细节
            return unavailable("qwen upstream auth/config error HTTP " + status + ": " + detail,
                    false, retryAfterMs);
        }
        if (retryable || status == 408) {
            return unavailable("qwen upstream error HTTP " + status + ": " + detail,
                    true, retryAfterMs);
        }
        return abnormal("qwen upstream rejected request HTTP " + status + ": " + detail,
                false, retryAfterMs);
    }

    private ModelCallException unavailable(String detail, boolean retryable, long retryAfterMs) {
        return new ModelCallException(new BizException("C0101", detail,
                USER_TIP_UNAVAILABLE, HttpStatus.SERVICE_UNAVAILABLE), retryable, retryAfterMs);
    }

    private ModelCallException abnormal(String detail, boolean retryable, long retryAfterMs) {
        return new ModelCallException(new BizException("C0102", detail,
                USER_TIP_ABNORMAL, HttpStatus.BAD_GATEWAY), retryable, retryAfterMs);
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "empty response";
        }
        String trimmed = body.trim();
        // 简单尝试解析 JSON 中的 error.message / message，失败则退回纯文本摘要
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            String message = extractErrorMessage(root);
            if (!message.isBlank()) {
                return message;
            }
        } catch (Exception ignored) {
            // 非 JSON 错误体（如网关 HTML）按纯文本截断
        }
        return sanitizeDetail(trimmed);
    }

    private String extractErrorMessage(JsonNode root) {
        if (root == null || root.isNull()) {
            return "";
        }
        JsonNode error = root.get("error");
        if (error != null && !error.isNull()) {
            if (error.isTextual()) {
                return sanitizeDetail(error.asText());
            }
            String message = error.path("message").asText("");
            if (!message.isBlank()) {
                return sanitizeDetail(message);
            }
            String code = error.path("code").asText("");
            if (!code.isBlank()) {
                return sanitizeDetail(code);
            }
        }
        return sanitizeDetail(root.path("message").asText(""));
    }

    private static String sanitizeDetail(String text) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() > MAX_ERROR_DETAIL) {
            return normalized.substring(0, MAX_ERROR_DETAIL) + "…";
        }
        return normalized;
    }

    private static String safeDetail(String detail) {
        return sanitizeDetail(detail);
    }

    private static long parseRetryAfterMillis(String retryAfterHeader) {
        if (retryAfterHeader == null || retryAfterHeader.isBlank()) {
            return 0;
        }
        try {
            long seconds = Long.parseLong(retryAfterHeader.trim());
            if (seconds <= 0) {
                return 0;
            }
            return Math.min(seconds * 1000L, MAX_RETRY_AFTER_MS);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 指数退避 + 少量抖动，并尊重上游 Retry-After（上限 5 秒）。
     *
     * @return false 表示等待期间线程被中断（已恢复中断标记），调用方应终止后续尝试
     */
    private boolean sleepBackoff(int attempt, long retryAfterMs) {
        long exponential = retryBackoffMillis * (1L << Math.min(attempt, 4));
        long base = Math.max(exponential, Math.min(Math.max(retryAfterMs, 0), MAX_RETRY_AFTER_MS));
        if (base <= 0) {
            return true;
        }
        long jitter = ThreadLocalRandom.current().nextLong(0, Math.min(250L, base / 4 + 1));
        long delay = Math.min(base + jitter, MAX_RETRY_AFTER_MS + 250);
        try {
            Thread.sleep(delay);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private QwenChatResult.TokenUsage parseUsage(JsonNode usageNode) {
        if (usageNode == null || usageNode.isMissingNode() || usageNode.isNull()) {
            return QwenChatResult.TokenUsage.ZERO;
        }
        int prompt = usageNode.path("prompt_tokens").asInt(0);
        int completion = usageNode.path("completion_tokens").asInt(0);
        int total = usageNode.path("total_tokens").asInt(prompt + completion);
        return new QwenChatResult.TokenUsage(prompt, completion, total);
    }

    private void logSuccess(String mode, QwenChatResult result, String requestedModel, int attempts) {
        log.info("qwen {} ok model={} requestedModel={} fallback={} attempts={} finishReason={} "
                        + "promptTokens={} completionTokens={} totalTokens={} latencyMs={}",
                mode, result.model(), requestedModel, result.fallback(), attempts, result.finishReason(),
                result.usage().promptTokens(), result.usage().completionTokens(),
                result.usage().totalTokens(), result.latencyMs());
    }

    /** F1：按模式与结果记录 LLM 调用次数与成功耗时（指标 yushou_llm_requests_total / yushou_llm_latency_seconds）。 */
    private void recordLlmMetric(String mode, String outcome, String model, long latencyMs) {
        if (meterRegistry == null) {
            return;
        }
        try {
            String modelTag = model == null || model.isBlank() ? "unknown" : model;
            Counter.builder("yushou.llm.requests")
                    .description("LLM gateway calls by mode and outcome")
                    .tag("mode", mode)
                    .tag("outcome", outcome)
                    .tag("model", modelTag)
                    .register(meterRegistry)
                    .increment();
            if ("success".equals(outcome)) {
                Timer.builder("yushou.llm.latency")
                        .description("LLM gateway call latency for successful calls")
                        .tag("mode", mode)
                        .tag("model", modelTag)
                        .register(meterRegistry)
                        .record(Duration.ofMillis(Math.max(0L, latencyMs)));
            }
        } catch (RuntimeException e) {
            log.debug("llm metric record failed: {}", e.getClass().getSimpleName());
        }
    }

    private void notifyError(QwenStreamListener listener, BizException error) {
        try {
            listener.onError(error);
        } catch (RuntimeException e) {
            log.debug("qwen stream onError listener failed: {}", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------
    // B5 内容安全守卫（输入阻断 / 输出脱敏 / 流式尾部缓冲）
    // ------------------------------------------------------------------

    private void checkInputSafety(List<Map<String, Object>> messages) {
        if (!contentSafetyGuard.isEnabled()) {
            return;
        }
        String userText = collectUserText(messages);
        if (userText.isEmpty()) {
            return;
        }
        ContentSafetyDecision decision = contentSafetyGuard.checkInput("llm", userText);
        if (decision.verdict() == ContentSafetyVerdict.BLOCK) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "input blocked by content safety policy",
                    "内容包含不合规信息，请修改后重试。");
        }
    }

    /** 仅检查 user 消息；system 提示词由平台控制，不参与用户输入检查。 */
    private static String collectUserText(List<Map<String, Object>> messages) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> message : messages) {
            if (message != null && "user".equals(message.get("role"))
                    && message.get("content") instanceof String text) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(text);
            }
        }
        return sb.toString();
    }

    /** 输出侧安全处理：命中规则统一替换为等长掩码（不中断业务）。 */
    private QwenChatResult applyOutputSafety(QwenChatResult result) {
        if (result == null || !contentSafetyGuard.isEnabled()) {
            return result;
        }
        ContentSafetyDecision decision = contentSafetyGuard.checkOutput("llm", result.reply());
        if (decision.text().equals(result.reply())) {
            return result;
        }
        log.info("qwen output masked by content safety categories={}", decision.categories());
        return new QwenChatResult(decision.text(), result.model(), result.finishReason(),
                result.usage(), result.latencyMs(), result.fallback());
    }

    /** 输出侧存在可掩码规则时，流式增量需要尾部缓冲以避免敏感词跨分片漏检。 */
    private boolean outputMaskActive() {
        return contentSafetyGuard.isEnabled() && contentSafetyGuard.maxMaskKeywordLength() > 0;
    }

    /**
     * 流式输出安全缓冲：每次先对 pending 做掩码，再只发出尾部 holdBack（最长规则长度 - 1）之外的安全前缀。
     * 这样任何尚未完整到达的敏感词都会留在尾部，等待后续增量拼接后再判定与替换。
     */
    private final class SafetyDeltaBuffer {
        private final QwenStreamListener delegate;
        private final int holdBack;
        private final StringBuilder pending = new StringBuilder();

        private SafetyDeltaBuffer(QwenStreamListener delegate) {
            this.delegate = delegate;
            this.holdBack = Math.max(0, contentSafetyGuard.maxMaskKeywordLength() - 1);
        }

        private QwenStreamListener asListener() {
            return new QwenStreamListener() {
                @Override
                public void onDelta(String delta) {
                    accept(delta);
                }

                @Override
                public void onComplete(QwenChatResult result) {
                    delegate.onComplete(result);
                }

                @Override
                public void onError(BizException error) {
                    delegate.onError(error);
                }
            };
        }

        private void accept(String delta) {
            if (delta == null || delta.isEmpty()) {
                return;
            }
            pending.append(delta);
            if (pending.length() <= holdBack) {
                return;
            }
            String masked = contentSafetyGuard.checkOutput("llm", pending.toString()).text();
            int cut = masked.length() - holdBack;
            if (cut <= 0) {
                return;
            }
            String segment = masked.substring(0, cut);
            pending.setLength(0);
            pending.append(masked.substring(cut));
            if (!segment.isEmpty()) {
                delegate.onDelta(segment);
            }
        }

        private void flushPending() {
            if (pending.length() == 0) {
                return;
            }
            String rest = pending.toString();
            pending.setLength(0);
            String masked = contentSafetyGuard.checkOutput("llm", rest).text();
            if (!masked.isEmpty()) {
                delegate.onDelta(masked);
            }
        }
    }

    private static long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------------
    // 内部辅助类型
    // ------------------------------------------------------------------

    private static final class StreamState {
        private final long startedNanos;
        private final StringBuilder reply = new StringBuilder();
        private boolean emitted;
        private String finishReason;
        private String usedModel;
        private QwenChatResult.TokenUsage usage = QwenChatResult.TokenUsage.ZERO;

        private StreamState(long startedNanos) {
            this.startedNanos = startedNanos;
        }
    }

    private static final class ModelCallException extends Exception {
        private final BizException error;
        private final boolean retryable;
        private final long retryAfterMs;

        private ModelCallException(BizException error, boolean retryable, long retryAfterMs) {
            super(error.getMessage());
            this.error = error;
            this.retryable = retryable;
            this.retryAfterMs = retryAfterMs;
        }
    }

    private static final class StreamAbortedException extends RuntimeException {
        private StreamAbortedException(Throwable cause) {
            super(cause);
        }
    }
}
