package com.yushou.api.llm.asr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yushou.api.config.QwenProperties;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 百炼文件转写客户端单测：使用本机 HttpServer 模拟提交/查询/结果下载，不访问外网、不消耗额度。
 */
class DashScopeQwenAsrClientTest {

    private HttpServer server;
    private String baseUrl;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() throws IOException {
        objectMapper = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private QwenProperties props() {
        QwenProperties props = new QwenProperties();
        props.setApiKey("test-key");
        props.getAsr().setBaseUrl(baseUrl);
        props.getAsr().setPollIntervalMillis(20);
        props.getAsr().setTimeoutSeconds(5);
        return props;
    }

    @Test
    void submitPollDownloadParsesSentencesAndSpeakers() throws Exception {
        AtomicInteger queryCount = new AtomicInteger();
        List<String> submitBodies = new ArrayList<>();
        server.createContext("/api/v1/services/audio/asr/transcription", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("X-DashScope-Async")).isEqualTo("enable");
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer test-key");
            submitBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 200, "{\"output\":{\"task_id\":\"task_1\",\"task_status\":\"PENDING\"}}");
        });
        server.createContext("/api/v1/tasks/task_1", exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer test-key");
            int count = queryCount.incrementAndGet();
            if (count == 1) {
                sendJson(exchange, 200, "{\"output\":{\"task_id\":\"task_1\",\"task_status\":\"RUNNING\"}}");
                return;
            }
            sendJson(exchange, 200, "{\"output\":{\"task_id\":\"task_1\",\"task_status\":\"SUCCEEDED\","
                    + "\"results\":[{\"subtask_status\":\"SUCCEEDED\","
                    + "\"transcription_url\":\"http://127.0.0.1:" + server.getAddress().getPort()
                    + "/result.json\"}]}}");
        });
        server.createContext("/result.json", exchange -> sendJson(exchange, 200,
                "{\"transcripts\":[{\"channel_id\":\"0\",\"text\":\"\",\"sentences\":["
                        + "{\"begin_time\":0,\"end_time\":1200,\"text\":\"大家好\",\"speaker_id\":\"0\"},"
                        + "{\"begin_time\":1200,\"end_time\":2500,\"text\":\" 开始评审 \",\"speaker_id\":\"1\"}]}]}"));

        DashScopeQwenAsrClient client = new DashScopeQwenAsrClient(props(), objectMapper);
        List<Integer> progress = new ArrayList<>();
        QwenAsrClient.AsrTranscript transcript = client.transcribe(
                "https://cdn.example.com/audio.m4a", "zh", List.of("发布窗口"), progress::add);

        assertThat(transcript.sentences()).hasSize(2);
        assertThat(transcript.sentences().get(0)).isEqualTo(
                new QwenAsrClient.AsrSentence(0L, 1200L, "大家好", "0"));
        assertThat(transcript.sentences().get(1)).isEqualTo(
                new QwenAsrClient.AsrSentence(1200L, 2500L, "开始评审", "1"));
        assertThat(transcript.durationMs()).isEqualTo(2500L);
        assertThat(transcript.text()).contains("大家好").contains("开始评审");
        assertThat(queryCount.get()).isEqualTo(2);
        assertThat(progress).isNotEmpty();
        assertThat(progress).isSorted();
        assertThat(progress.get(progress.size() - 1)).isLessThanOrEqualTo(100);

        JsonNode submit = objectMapper.readTree(submitBodies.get(0));
        assertThat(submit.path("model").asText()).isEqualTo("qwen-audio-3.1-asr-flash-filetrans");
        assertThat(submit.path("input").path("file_urls").get(0).asText()).isEqualTo("https://cdn.example.com/audio.m4a");
        assertThat(submit.path("parameters").path("diarization_enabled").asBoolean()).isTrue();
        assertThat(submit.path("parameters").path("language_hints").get(0).asText()).isEqualTo("zh");
    }

    @Test
    void autoLanguageOmitsLanguageHints() throws Exception {
        List<String> submitBodies = new ArrayList<>();
        server.createContext("/api/v1/services/audio/asr/transcription", exchange -> {
            submitBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            sendJson(exchange, 200, "{\"output\":{\"task_id\":\"task_2\"}}");
        });
        server.createContext("/api/v1/tasks/task_2", exchange -> sendJson(exchange, 200,
                "{\"output\":{\"task_status\":\"SUCCEEDED\",\"results\":[{\"subtask_status\":\"SUCCEEDED\","
                        + "\"transcription_url\":\"http://127.0.0.1:" + server.getAddress().getPort()
                        + "/result2.json\"}]}}"));
        server.createContext("/result2.json", exchange -> sendJson(exchange, 200,
                "{\"transcripts\":[{\"text\":\"整段转写文本\",\"sentences\":[]}]}"));

        DashScopeQwenAsrClient client = new DashScopeQwenAsrClient(props(), objectMapper);
        QwenAsrClient.AsrTranscript transcript = client.transcribe(
                "https://cdn.example.com/a.wav", "auto", List.of(), null);

        assertThat(transcript.sentences()).hasSize(1);
        assertThat(transcript.sentences().get(0).text()).isEqualTo("整段转写文本");
        JsonNode submit = objectMapper.readTree(submitBodies.get(0));
        assertThat(submit.path("parameters").has("language_hints")).isFalse();
    }

    @Test
    void submitHttpErrorMapsToC0301() {
        server.createContext("/api/v1/services/audio/asr/transcription", exchange ->
                sendJson(exchange, 401, "{\"code\":\"InvalidApiKey\",\"message\":\"Invalid API-key provided.\"}"));

        DashScopeQwenAsrClient client = new DashScopeQwenAsrClient(props(), objectMapper);
        assertThatThrownBy(() -> client.transcribe("https://cdn.example.com/a.wav", "zh", List.of(), null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0301");
                    assertThat(e.getMessage()).contains("HTTP 401");
                });
    }

    @Test
    void failedTaskMapsToC0301WithUpstreamMessage() {
        server.createContext("/api/v1/services/audio/asr/transcription", exchange ->
                sendJson(exchange, 200, "{\"output\":{\"task_id\":\"task_3\"}}"));
        server.createContext("/api/v1/tasks/task_3", exchange -> sendJson(exchange, 200,
                "{\"output\":{\"task_status\":\"FAILED\",\"message\":\"audio decode error\"}}"));

        DashScopeQwenAsrClient client = new DashScopeQwenAsrClient(props(), objectMapper);
        assertThatThrownBy(() -> client.transcribe("https://cdn.example.com/a.wav", "zh", List.of(), null))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("C0301");
                    assertThat(e.getMessage()).contains("audio decode error");
                });
    }

    @Test
    void missingApiKeyFailsFast() {
        QwenProperties props = props();
        props.setApiKey("");
        DashScopeQwenAsrClient client = new DashScopeQwenAsrClient(props, objectMapper);
        assertThatThrownBy(() -> client.transcribe("https://cdn.example.com/a.wav", "zh", List.of(), null))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("C0301"));
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
