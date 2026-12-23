package com.yushou.api.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Qwen（DashScope OpenAI 兼容模式）模型网关。
 * 同步 chat 与 SSE 流式 stream 两种调用方式。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QwenService {

    private final QwenProperties props;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** 同步对话：返回完整回复文本 */
    public String chat(List<Map<String, Object>> messages) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", props.getModel());
        body.put("messages", messages);
        try {
            HttpResponse<String> resp = send(body);
            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode message = root.path("choices").path(0).path("message");
            if (message.isMissingNode()) {
                throw new BizException("C0102", "model returned abnormal: " + abbrev(resp.body()),
                        "生成结果异常，请重试。", org.springframework.http.HttpStatus.BAD_GATEWAY);
            }
            return message.path("content").asText("");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("qwen chat failed", e);
            throw new BizException("C0101", "model call failed: " + e.getMessage(),
                    "模型服务繁忙，已为你保留内容，请稍后重试。",
                    org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    /**
     * 流式对话：逐 token 回调 delta，结束回调 done，失败回调 error。
     * 在调用线程上阻塞执行，调用方需放入独立线程/执行器。
     */
    public void stream(List<Map<String, Object>> messages,
                       Consumer<String> onDelta,
                       Runnable onDone,
                       Consumer<String> onError) {
        Map<String, Object> body = new HashMap<>();
        body.put("model", props.getModel());
        body.put("messages", messages);
        body.put("stream", true);
        try {
            HttpResponse<java.util.stream.Stream<String>> resp = httpClient.send(
                    buildRequest(body),
                    HttpResponse.BodyHandlers.ofLines());
            if (resp.statusCode() != 200) {
                onError.accept("模型服务返回 HTTP " + resp.statusCode());
                return;
            }
            try (var lines = resp.body()) {
                lines.forEach(line -> {
                    if (!line.startsWith("data:")) {
                        return;
                    }
                    String data = line.substring(5).trim();
                    if ("[DONE]".equals(data)) {
                        return;
                    }
                    try {
                        JsonNode delta = objectMapper.readTree(data)
                                .path("choices").path(0).path("delta").path("content");
                        if (!delta.isMissingNode() && !delta.isNull()) {
                            onDelta.accept(delta.asText());
                        }
                    } catch (Exception ignored) {
                        // 跳过无法解析的行
                    }
                });
            }
            onDone.run();
        } catch (Exception e) {
            log.error("qwen stream failed", e);
            onError.accept("模型流式调用失败: " + e.getMessage());
        }
    }

    private HttpResponse<String> send(Map<String, Object> body) throws Exception {
        return httpClient.send(buildRequest(body), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest buildRequest(Map<String, Object> body) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        return HttpRequest.newBuilder()
                .uri(URI.create(props.getBaseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(props.getTimeoutSeconds()))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + props.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
    }

    private String abbrev(String s) {
        return s == null ? "" : s.substring(0, Math.min(s.length(), 200));
    }
}
