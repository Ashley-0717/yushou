package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.common.exception.BizException;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 6.1 真实飞书妙记端口：对应 16.2 的 {@code feishu_minutes_get_transcript}，10.4 source=FEISHU_MINUTES 时获取转写产物。
 *
 * <p>接口映射：{@code GET /open-apis/minutes/v1/minutes/{minutesToken}/transcript}（tenant_access_token）；
 * 兼容响应字段位置 {@code data.paragraphs} / {@code data.transcript.paragraphs} / {@code data.sentences}，
 * 段落时间取 {@code start_ms/startMs/start_time} 与 {@code end_ms/endMs/end_time}，说话人取
 * {@code speaker/speaker_name/name}；响应缺 transcript_id 时回退为 {@code minutesToken}。
 * 失败由 {@link FeishuOpenApiClient} 统一映射为 {@code C0201}（C0202 限流）。</p>
 */
public class RealFeishuMinutesPort implements FeishuMinutesPort {

    private final FeishuOpenApiClient client;

    public RealFeishuMinutesPort(FeishuOpenApiClient client) {
        this.client = client;
    }

    @Override
    public Transcript getTranscript(String minutesToken) {
        if (!StringUtils.hasText(minutesToken)) {
            throw BizException.paramMissing("minutesToken is required");
        }
        String token = minutesToken.trim();
        JsonNode root = client.get("/open-apis/minutes/v1/minutes/" + encode(token) + "/transcript", null);
        JsonNode data = root.path("data");
        JsonNode transcript = data.has("transcript") && data.path("transcript").isObject()
                ? data.path("transcript") : data;

        String transcriptId = firstText(data, "transcript_id", "transcriptId");
        if (!StringUtils.hasText(transcriptId)) {
            transcriptId = firstText(transcript, "transcript_id", "transcriptId");
        }
        if (!StringUtils.hasText(transcriptId)) {
            transcriptId = token;
        }
        String language = firstText(data, "language", "lang");
        if (!StringUtils.hasText(language)) {
            language = firstText(transcript, "language", "lang");
        }
        if (!StringUtils.hasText(language)) {
            language = "zh";
        }
        List<Paragraph> paragraphs = parseParagraphs(firstArray(data, "paragraphs", "sentences"));
        if (paragraphs.isEmpty()) {
            paragraphs = parseParagraphs(firstArray(transcript, "paragraphs", "sentences"));
        }
        long durationMs = firstLong(data, "duration_ms", "durationMs");
        if (durationMs <= 0) {
            durationMs = firstLong(transcript, "duration_ms", "durationMs");
        }
        if (durationMs <= 0 && !paragraphs.isEmpty()) {
            durationMs = paragraphs.get(paragraphs.size() - 1).endMs();
        }
        return new Transcript(transcriptId, language, durationMs, paragraphs);
    }

    private List<Paragraph> parseParagraphs(JsonNode array) {
        List<Paragraph> result = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return result;
        }
        for (JsonNode node : array) {
            String speaker = firstText(node, "speaker", "speaker_name", "name");
            long startMs = firstLong(node, "start_ms", "startMs", "start_time");
            long endMs = firstLong(node, "end_ms", "endMs", "end_time");
            String text = firstText(node, "text", "content");
            result.add(new Paragraph(speaker, startMs, endMs, text));
        }
        return result;
    }

    private JsonNode firstArray(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (value.isArray()) {
                return value;
            }
        }
        return null;
    }

    private String firstText(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (value.isTextual() && StringUtils.hasText(value.asText())) {
                return value.asText();
            }
        }
        return "";
    }

    private long firstLong(JsonNode node, String... names) {
        for (String name : names) {
            JsonNode value = node.path(name);
            if (value.isNumber()) {
                return value.asLong();
            }
            if (value.isTextual() && value.asText().matches("\\d+")) {
                return Long.parseLong(value.asText());
            }
        }
        return 0L;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
