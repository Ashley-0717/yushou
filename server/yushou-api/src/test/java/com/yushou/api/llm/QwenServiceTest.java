package com.yushou.api.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.llm.service.impl.QwenServiceImpl;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Qwen 模型网关单元测试：使用本机 JDK HttpServer 模拟 DashScope OpenAI 兼容端点，不访问外网、不消耗真实额度。
 */
class QwenServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private ExecutorService serverPool;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (serverPool != null) {
            serverPool.shutdownNow();
        }
    }

    @Test
    void chat_returnsReplyUsageAndSendsExpectedRequest() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();

        String baseUrl = startServer(exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(readBody(exchange));
            sendJson(exchange, 200, chatResponse("qwen-plus", "你好，我是御助手", 12, 6), Map.of());
        });

        QwenProperties props = baseProps(baseUrl);
        props.setTemperature(0.2);
        props.setMaxTokens(256);
        QwenService service = new QwenServiceImpl(props, mapper);

        QwenChatResult result = service.chat(messages("你好"));

        assertThat(result.reply()).isEqualTo("你好，我是御助手");
        assertThat(result.model()).isEqualTo("qwen-plus");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.fallback()).isFalse();
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0L);
        assertThat(result.usage()).isEqualTo(new QwenChatResult.TokenUsage(12, 6, 18));

        assertThat(method.get()).isEqualTo("POST");
        assertThat(path.get()).isEqualTo("/v1/chat/completions");
        assertThat(auth.get()).isEqualTo("Bearer test-key");
        JsonNode sent = mapper.readTree(requestBody.get());
        assertThat(sent.path("model").asText()).isEqualTo("qwen-plus");
        assertThat(sent.path("stream").asBoolean()).isFalse();
        assertThat(sent.path("messages").get(0).path("role").asText()).isEqualTo("user");
        assertThat(sent.path("messages").get(0).path("content").asText()).isEqualTo("你好");
        assertThat(sent.path("temperature").asDouble()).isEqualTo(0.2);
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(256);
    }

    @Test
    void chat_retriesTransientErrorThenSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            if (calls.incrementAndGet() == 1) {
                sendJson(exchange, 429, "{\"error\":{\"message\":\"rate limited\"}}", Map.of("Retry-After", "0"));
            } else {
                sendJson(exchange, 200, chatResponse("qwen-plus", "重试成功", 5, 3), Map.of());
            }
        });
        QwenProperties props = baseProps(baseUrl);
        props.setMaxRetries(2);
        QwenService service = new QwenServiceImpl(props, mapper);

        QwenChatResult result = service.chat(messages("你好"));

        assertThat(result.reply()).isEqualTo("重试成功");
        assertThat(result.fallback()).isFalse();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void chat_fallsBackToSecondaryModelWhenPrimaryFails() throws Exception {
        List<String> requestedModels = Collections.synchronizedList(new ArrayList<>());
        String baseUrl = startServer(exchange -> {
            JsonNode request = mapper.readTree(readBody(exchange));
            String model = request.path("model").asText();
            requestedModels.add(model);
            if ("qwen-plus".equals(model)) {
                sendJson(exchange, 503, "{\"error\":{\"message\":\"service busy\"}}", Map.of());
            } else {
                sendJson(exchange, 200, chatResponse("qwen-turbo", "备用模型回复", 7, 4), Map.of());
            }
        });
        QwenProperties props = baseProps(baseUrl);
        props.setFallbackModel("qwen-turbo");
        QwenService service = new QwenServiceImpl(props, mapper);

        QwenChatResult result = service.chat(messages("你好"));

        assertThat(result.reply()).isEqualTo("备用模型回复");
        assertThat(result.model()).isEqualTo("qwen-turbo");
        assertThat(result.fallback()).isTrue();
        assertThat(requestedModels).containsExactly("qwen-plus", "qwen-turbo");
    }

    @Test
    void chat_mapsExhaustedRetriesToC0101WithoutLeakingKey() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            calls.incrementAndGet();
            sendJson(exchange, 503, "{\"error\":{\"message\":\"upstream overloaded\"}}", Map.of());
        });
        QwenProperties props = baseProps(baseUrl);
        props.setMaxRetries(1);
        QwenService service = new QwenServiceImpl(props, mapper);

        assertThatThrownBy(() -> service.chat(messages("你好")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0101");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getUserTip()).isEqualTo(QwenService.USER_TIP_UNAVAILABLE);
                    assertThat(e.getMessage()).contains("HTTP 503");
                    assertThat(e.getMessage()).doesNotContain("test-key");
                });
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void chat_mapsEmptyContentToC0102() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            calls.incrementAndGet();
            sendJson(exchange, 200, chatResponse("qwen-plus", "   ", 3, 0), Map.of());
        });
        QwenProperties props = baseProps(baseUrl);
        QwenService service = new QwenServiceImpl(props, mapper);

        assertThatThrownBy(() -> service.chat(messages("你好")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0102");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getUserTip()).isEqualTo(QwenService.USER_TIP_ABNORMAL);
                });
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void chat_failsFastWhenApiKeyIsMissing() {
        QwenProperties props = baseProps("http://127.0.0.1:1/v1");
        props.setApiKey("  ");
        QwenService service = new QwenServiceImpl(props, mapper);

        assertThatThrownBy(() -> service.chat(messages("你好")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0101");
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getMessage()).contains("not configured");
                });
    }

    @Test
    void circuitBreakerOpensAfterThresholdAndSkipsModel() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            calls.incrementAndGet();
            sendJson(exchange, 503, "{\"error\":{\"message\":\"down\"}}", Map.of());
        });
        QwenProperties props = baseProps(baseUrl);
        props.setCircuitBreakerFailureThreshold(2);
        props.setCircuitBreakerOpenSeconds(60);
        QwenService service = new QwenServiceImpl(props, mapper);

        assertThatThrownBy(() -> service.chat(messages("第一次")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.chat(messages("第二次")))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.chat(messages("第三次")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0101");
                    assertThat(e.getMessage()).contains("circuit open");
                });
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void stream_deliversJsonDeltasAndCompletedUsage() throws Exception {
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                writeSse(out,
                        "data: {\"id\":\"1\",\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}",
                        "data: {\"id\":\"1\",\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"你好\"},\"finish_reason\":null}]}",
                        "data: {\"id\":\"1\",\"model\":\"qwen-plus\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"，世界\"},\"finish_reason\":\"stop\"}]}",
                        "data: {\"id\":\"1\",\"model\":\"qwen-plus\",\"choices\":[],\"usage\":{\"prompt_tokens\":8,\"completion_tokens\":3,\"total_tokens\":11}}",
                        "data: [DONE]");
            }
        });
        QwenService service = new QwenServiceImpl(baseProps(baseUrl), mapper);
        CollectingListener listener = new CollectingListener();

        service.stream(messages("你好"), listener);

        assertThat(listener.deltas).containsExactly("你好", "，世界");
        assertThat(listener.error).isNull();
        assertThat(listener.result).isNotNull();
        assertThat(listener.result.reply()).isEqualTo("你好，世界");
        assertThat(listener.result.model()).isEqualTo("qwen-plus");
        assertThat(listener.result.finishReason()).isEqualTo("stop");
        assertThat(listener.result.fallback()).isFalse();
        assertThat(listener.result.usage()).isEqualTo(new QwenChatResult.TokenUsage(8, 3, 11));
    }

    @Test
    void stream_fallsBackBeforeFirstDeltaWhenPrimaryFails() throws Exception {
        List<String> requestedModels = Collections.synchronizedList(new ArrayList<>());
        String baseUrl = startServer(exchange -> {
            JsonNode request = mapper.readTree(readBody(exchange));
            String model = request.path("model").asText();
            requestedModels.add(model);
            if ("qwen-plus".equals(model)) {
                sendJson(exchange, 503, "{\"error\":{\"message\":\"busy\"}}", Map.of());
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                writeSse(out,
                        "data: {\"model\":\"qwen-turbo\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"降级回复\"},\"finish_reason\":\"stop\"}]}",
                        "data: [DONE]");
            }
        });
        QwenProperties props = baseProps(baseUrl);
        props.setFallbackModel("qwen-turbo");
        QwenService service = new QwenServiceImpl(props, mapper);
        CollectingListener listener = new CollectingListener();

        service.stream(messages("你好"), listener);

        assertThat(listener.deltas).containsExactly("降级回复");
        assertThat(listener.error).isNull();
        assertThat(listener.result).isNotNull();
        assertThat(listener.result.fallback()).isTrue();
        assertThat(listener.result.model()).isEqualTo("qwen-turbo");
        assertThat(requestedModels).containsExactly("qwen-plus", "qwen-turbo");
    }

    @Test
    void stream_doesNotRetryOrFallbackAfterPartialOutput() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String baseUrl = startServer(exchange -> {
            readBody(exchange);
            calls.incrementAndGet();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                writeSse(out,
                        "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"部分\"},\"finish_reason\":null}]}",
                        "data: {\"error\":{\"message\":\"stream interrupted\"}}");
            }
        });
        QwenProperties props = baseProps(baseUrl);
        props.setFallbackModel("qwen-turbo");
        props.setMaxRetries(2);
        QwenService service = new QwenServiceImpl(props, mapper);
        CollectingListener listener = new CollectingListener();

        service.stream(messages("你好"), listener);

        assertThat(listener.deltas).containsExactly("部分");
        assertThat(listener.result).isNull();
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo("C0102");
        assertThat(listener.error.getUserTip()).isEqualTo(QwenService.USER_TIP_ABNORMAL);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void stream_reportsSafeErrorWhenApiKeyMissing() {
        QwenProperties props = baseProps("http://127.0.0.1:1/v1");
        props.setApiKey("");
        QwenService service = new QwenServiceImpl(props, mapper);
        CollectingListener listener = new CollectingListener();

        service.stream(messages("你好"), listener);

        assertThat(listener.result).isNull();
        assertThat(listener.error).isNotNull();
        assertThat(listener.error.getErrorCode()).isEqualTo("C0101");
        assertThat(listener.error.getUserTip()).isEqualTo(QwenService.USER_TIP_UNAVAILABLE);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private QwenProperties baseProps(String baseUrl) {
        QwenProperties props = new QwenProperties();
        props.setApiKey("test-key");
        props.setBaseUrl(baseUrl);
        props.setModel("qwen-plus");
        props.setFallbackModel("");
        props.setTimeoutSeconds(2);
        props.setConnectTimeoutSeconds(1);
        props.setMaxRetries(0);
        props.setRetryBackoffMillis(1);
        props.setCircuitBreakerFailureThreshold(0);
        props.setCircuitBreakerOpenSeconds(30);
        return props;
    }

    private static List<Map<String, Object>> messages(String text) {
        return List.of(Map.of("role", "user", "content", text));
    }

    private String startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", handler);
        serverPool = Executors.newCachedThreadPool();
        server.setExecutor(serverPool);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private String chatResponse(String model, String content, int promptTokens, int completionTokens) throws IOException {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);
        Map<String, Object> choice = new LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("message", message);
        choice.put("finish_reason", "stop");
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("prompt_tokens", promptTokens);
        usage.put("completion_tokens", completionTokens);
        usage.put("total_tokens", promptTokens + completionTokens);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("id", "chatcmpl-test");
        root.put("model", model);
        root.put("choices", List.of(choice));
        root.put("usage", usage);
        return mapper.writeValueAsString(root);
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void sendJson(HttpExchange exchange, int status, String body, Map<String, String> headers)
            throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        headers.forEach((key, value) -> exchange.getResponseHeaders().add(key, value));
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void writeSse(OutputStream out, String... chunks) throws IOException {
        for (String chunk : chunks) {
            out.write((chunk + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private static final class CollectingListener implements QwenStreamListener {
        private final List<String> deltas = new CopyOnWriteArrayList<>();
        private volatile QwenChatResult result;
        private volatile BizException error;

        @Override
        public void onDelta(String delta) {
            deltas.add(delta);
        }

        @Override
        public void onComplete(QwenChatResult result) {
            this.result = result;
        }

        @Override
        public void onError(BizException error) {
            this.error = error;
        }
    }
}
