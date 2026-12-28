package com.yushou.api.llm.asr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * 阿里云百炼 Qwen-Audio-ASR Filetrans 异步文件转写实现（复用 {@code yushou.qwen.api-key}）。
 *
 * <p>流程：POST /services/audio/asr/transcription（X-DashScope-Async: enable）→ 轮询
 * GET /tasks/{task_id} → 下载 output.results[].transcription_url 指向的 JSON 并解析
 * transcripts[].sentences[]（begin_time/end_time/speaker_id/text）。</p>
 *
 * <p>API Key 只放在请求头，不进入日志；文件 URL 含签名不打印完整地址。</p>
 */
@Slf4j
@Component
public class DashScopeQwenAsrClient implements QwenAsrClient {

    private static final int MAX_ERROR_DETAIL = 200;

    private final QwenProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public DashScopeQwenAsrClient(QwenProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        int connectTimeout = Math.max(1, Math.min(properties.getConnectTimeoutSeconds(), 60));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(connectTimeout))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public AsrTranscript transcribe(String fileUrl, String language, List<String> hotWords, IntConsumer onProgress) {
        if (!StringUtils.hasText(fileUrl)) {
            throw new BizException(ErrorCode.ASR_FAILED, "audio file url is empty");
        }
        String apiKey = requireApiKey();
        QwenProperties.Asr asr = asrConfig();
        String baseUrl = trimTrailingSlash(asr.getBaseUrl());
        int pollIntervalMs = Math.max(200, asr.getPollIntervalMillis());
        long timeoutMs = Math.max(10, asr.getTimeoutSeconds()) * 1000L;
        long startedNanos = System.nanoTime();

        notifyProgress(onProgress, 15);
        String taskId = submit(baseUrl, apiKey, asr, fileUrl, language);
        notifyProgress(onProgress, 30);

        String transcriptionUrl = null;
        long deadline = startedNanos + timeoutMs * 1_000_000L;
        while (true) {
            if (!sleepQuietly(pollIntervalMs)) {
                throw new BizException(ErrorCode.ASR_FAILED, "asr polling interrupted");
            }
            TaskState state = query(baseUrl, apiKey, taskId);
            if ("SUCCEEDED".equals(state.status())) {
                transcriptionUrl = state.transcriptionUrl();
                break;
            }
            if ("FAILED".equals(state.status()) || "CANCELED".equals(state.status())) {
                throw new BizException(ErrorCode.ASR_FAILED,
                        "dashscope asr task " + state.status() + ": " + state.message());
            }
            long elapsedSeconds = (System.nanoTime() - startedNanos) / 1_000_000_000L;
            notifyProgress(onProgress, (int) Math.min(88L, 32L + elapsedSeconds));
            if (System.nanoTime() > deadline) {
                throw new BizException(ErrorCode.ASR_FAILED,
                        "dashscope asr task timeout after " + (timeoutMs / 1000) + "s, taskId=" + taskId);
            }
        }
        if (!StringUtils.hasText(transcriptionUrl)) {
            throw new BizException(ErrorCode.ASR_FAILED, "dashscope asr succeeded but transcription_url is empty");
        }
        notifyProgress(onProgress, 92);
        String resultBody = download(transcriptionUrl);
        AsrTranscript transcript = parseTranscript(resultBody);
        notifyProgress(onProgress, 97);
        long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
        log.info("dashscope asr ok model={} sentences={} durationMs={} elapsedMs={}",
                asr.getModel(), transcript.sentences().size(), transcript.durationMs(), elapsedMs);
        return transcript;
    }

    // ------------------------------------------------------------------ 提交 / 查询 / 下载

    private String submit(String baseUrl, String apiKey, QwenProperties.Asr asr,
                          String fileUrl, String language) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("channel_id", List.of(0));
        if (asr.isDiarizationEnabled()) {
            parameters.put("diarization_enabled", true);
        }
        String normalizedLanguage = language == null ? "" : language.trim().toLowerCase(Locale.ROOT);
        if ("zh".equals(normalizedLanguage) || "en".equals(normalizedLanguage)) {
            parameters.put("language_hints", List.of(normalizedLanguage));
        }
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("file_urls", List.of(fileUrl));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", asr.getModel());
        body.put("input", input);
        body.put("parameters", parameters);
        String json;
        try {
            json = objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException(ErrorCode.ASR_FAILED, "failed to serialize asr request");
        }
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/services/audio/asr/transcription"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("X-DashScope-Async", "enable")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = send(request, "submit");
        if (response.statusCode() != 200) {
            throw asrHttpError("submit", response);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(response.body());
        } catch (Exception e) {
            throw new BizException(ErrorCode.ASR_FAILED, "dashscope asr submit returned invalid JSON");
        }
        String taskId = root.path("output").path("task_id").asText("");
        if (!StringUtils.hasText(taskId)) {
            throw new BizException(ErrorCode.ASR_FAILED,
                    "dashscope asr submit returned no task_id: " + extractErrorMessage(root));
        }
        return taskId;
    }

    private TaskState query(String baseUrl, String apiKey, String taskId) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/tasks/" + taskId))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + apiKey)
                .GET()
                .build();
        HttpResponse<String> response = send(request, "query");
        if (response.statusCode() != 200) {
            throw asrHttpError("query", response);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(response.body());
        } catch (Exception e) {
            throw new BizException(ErrorCode.ASR_FAILED, "dashscope asr query returned invalid JSON");
        }
        JsonNode output = root.path("output");
        String taskStatus = output.path("task_status").asText("");
        if ("SUCCEEDED".equals(taskStatus)) {
            JsonNode results = output.path("results");
            if (results.isArray() && !results.isEmpty()) {
                List<String> failures = new ArrayList<>();
                for (JsonNode item : results) {
                    if ("SUCCEEDED".equals(item.path("subtask_status").asText(""))) {
                        String url = item.path("transcription_url").asText("");
                        if (StringUtils.hasText(url)) {
                            return new TaskState("SUCCEEDED", url, "");
                        }
                    } else {
                        failures.add(extractErrorMessage(item));
                    }
                }
                String message = failures.isEmpty() ? "no transcription_url in results" : String.join("; ", failures);
                return new TaskState("FAILED", "", message);
            }
            return new TaskState("FAILED", "", "dashscope asr returned no results");
        }
        String message = output.path("message").asText(root.path("message").asText(""));
        return new TaskState(taskStatus, "", message);
    }

    private String download(String url) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(120))
                .GET()
                .build();
        HttpResponse<String> response = send(request, "download");
        if (response.statusCode() != 200) {
            throw asrHttpError("download", response);
        }
        return response.body();
    }

    private AsrTranscript parseTranscript(String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            throw new BizException(ErrorCode.ASR_FAILED, "asr transcription result is not valid JSON");
        }
        List<AsrSentence> sentences = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        long durationMs = 0L;
        JsonNode transcripts = root.path("transcripts");
        if (transcripts.isArray()) {
            for (JsonNode channel : transcripts) {
                String channelText = channel.path("text").asText("").trim();
                JsonNode sentenceNodes = channel.path("sentences");
                if (sentenceNodes.isArray()) {
                    for (JsonNode node : sentenceNodes) {
                        String sentenceText = node.path("text").asText("").trim();
                        if (sentenceText.isEmpty()) {
                            continue;
                        }
                        long beginMs = Math.max(0L, node.path("begin_time").asLong(0L));
                        long endMs = Math.max(beginMs, node.path("end_time").asLong(beginMs));
                        sentences.add(new AsrSentence(beginMs, endMs, sentenceText, extractSpeaker(node.path("speaker_id"))));
                        durationMs = Math.max(durationMs, endMs);
                    }
                }
                if (StringUtils.hasText(channelText)) {
                    if (text.length() > 0) {
                        text.append('\n');
                    }
                    text.append(channelText);
                }
            }
        }
        if (sentences.isEmpty()) {
            String fallback = text.toString().trim();
            if (!StringUtils.hasText(fallback)) {
                throw new BizException(ErrorCode.ASR_FAILED, "asr transcription result is empty");
            }
            sentences.add(new AsrSentence(0L, durationMs, fallback, ""));
        }
        if (text.length() == 0) {
            for (int i = 0; i < sentences.size(); i++) {
                if (i > 0) {
                    text.append('\n');
                }
                text.append(sentences.get(i).text());
            }
        }
        return new AsrTranscript(text.toString(), sentences, durationMs);
    }

    // ------------------------------------------------------------------ 辅助

    private HttpResponse<String> send(HttpRequest request, String stage) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.ASR_FAILED, "dashscope asr " + stage + " interrupted");
        } catch (Exception e) {
            log.warn("dashscope asr {} network error: {}", stage, e.getClass().getSimpleName());
            throw new BizException(ErrorCode.ASR_FAILED,
                    "dashscope asr " + stage + " network error: " + e.getClass().getSimpleName());
        }
    }

    private BizException asrHttpError(String stage, HttpResponse<String> response) {
        String detail = extractErrorMessage(response.body());
        log.warn("dashscope asr {} failed HTTP {} detail={}", stage, response.statusCode(), detail);
        return new BizException(ErrorCode.ASR_FAILED,
                "dashscope asr " + stage + " failed HTTP " + response.statusCode() + ": " + detail);
    }

    private String extractErrorMessage(JsonNode root) {
        if (root == null || root.isNull()) {
            return "empty response";
        }
        String[] candidates = {
                root.path("message").asText(""),
                root.path("error").path("message").asText(""),
                root.path("output").path("message").asText(""),
                root.path("code").asText("")
        };
        for (String candidate : candidates) {
            if (StringUtils.hasText(candidate)) {
                return truncate(candidate.replaceAll("\\s+", " ").trim(), MAX_ERROR_DETAIL);
            }
        }
        return "";
    }

    private String extractErrorMessage(String body) {
        if (!StringUtils.hasText(body)) {
            return "empty response";
        }
        String trimmed = body.trim();
        try {
            JsonNode root = objectMapper.readTree(trimmed);
            String message = extractErrorMessage(root);
            if (StringUtils.hasText(message)) {
                return message;
            }
        } catch (Exception ignored) {
            // 非 JSON 响应按纯文本截断
        }
        return truncate(trimmed.replaceAll("\\s+", " "), MAX_ERROR_DETAIL);
    }

    private String requireApiKey() {
        String apiKey = properties.getApiKey();
        if (!StringUtils.hasText(apiKey)) {
            throw new BizException(ErrorCode.ASR_FAILED, "qwen api key is not configured for speech recognition");
        }
        return apiKey.trim();
    }

    private QwenProperties.Asr asrConfig() {
        QwenProperties.Asr asr = properties.getAsr();
        return asr == null ? new QwenProperties.Asr() : asr;
    }

    private static String extractSpeaker(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        String value = node.asText("").trim();
        return value.length() > 31 ? value.substring(0, 31) : value;
    }

    private static void notifyProgress(IntConsumer onProgress, int progress) {
        if (onProgress == null) {
            return;
        }
        try {
            onProgress.accept(Math.max(0, Math.min(100, progress)));
        } catch (RuntimeException ignored) {
            // 进度回调失败不影响转写主流程
        }
    }

    private static boolean sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String trimTrailingSlash(String url) {
        String base = StringUtils.hasText(url) ? url.trim() : "https://dashscope.aliyuncs.com/api/v1";
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record TaskState(String status, String transcriptionUrl, String message) {
    }
}
