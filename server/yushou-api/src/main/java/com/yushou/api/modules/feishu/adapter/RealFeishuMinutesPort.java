package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 6.1 真实飞书妙记端口：对应 16.2 的 {@code feishu_minutes_get_transcript}，10.4 source=FEISHU_MINUTES 时获取转写产物。
 *
 * <p>接口映射：{@code GET /open-apis/minutes/v1/minutes/{minutesToken}/transcript?need_speaker=true
 * &need_timestamp=true&file_format=txt}（tenant_access_token）。该接口成功时返回 {@code text/plain}
 * 转写文本（不是 JSON 信封），每段以 {@code 说话人 N HH:MM:SS.mmm} 标题行开头、正文在标题行之后，
 * 空行分段；首个时间戳之前是日期/关键词等前置块，解析时忽略。</p>
 *
 * <p>段落时间取标题行时间戳，{@code endMs} 取下一段起始时间；整篇时长取妙记元数据
 * {@code GET /open-apis/minutes/v1/minutes/{minutesToken}} 的 {@code data.minute.duration}（毫秒），
 * 元数据不可用时回退最后一段起始时间，末段 {@code endMs} 同该时长（上层对 {@code endMs<=startMs}
 * 已有默认片段时长兜底）。{@code transcriptId} 回退为 {@code minutesToken}，语言缺省 {@code zh}。</p>
 *
 * <p>失败由 {@link FeishuOpenApiClient} 统一映射为 {@code C0201}（C0202 限流）。</p>
 */
public class RealFeishuMinutesPort implements FeishuMinutesPort {

    private static final Logger log = LoggerFactory.getLogger(RealFeishuMinutesPort.class);
    /** 段落标题行：{@code [说话人标识] HH:MM:SS[.mmm]}，如 {@code 说话人 1 00:00:01.5}。 */
    private static final Pattern HEADER = Pattern.compile("^(.*?)\\s*(\\d{1,2}:\\d{2}:\\d{2}(?:\\.\\d{1,3})?)\\s*$");
    private static final String DEFAULT_LANGUAGE = "zh";
    private static final String PATH_PREFIX = "/open-apis/minutes/v1/minutes/";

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
        Map<String, String> query = new LinkedHashMap<>();
        query.put("need_speaker", "true");
        query.put("need_timestamp", "true");
        query.put("file_format", "txt");
        String text = client.getText(PATH_PREFIX + encode(token) + "/transcript", query);
        List<Paragraph> paragraphs = parseTranscriptText(text);
        long durationMs = fetchDurationMs(token);
        if (durationMs <= 0 && !paragraphs.isEmpty()) {
            durationMs = paragraphs.get(paragraphs.size() - 1).startMs();
        }
        if (durationMs > 0 && !paragraphs.isEmpty()) {
            int lastIndex = paragraphs.size() - 1;
            Paragraph last = paragraphs.get(lastIndex);
            if (durationMs > last.startMs()) {
                paragraphs.set(lastIndex,
                        new Paragraph(last.speaker(), last.startMs(), durationMs, last.text()));
            }
        }
        return new Transcript(token, DEFAULT_LANGUAGE, durationMs, paragraphs);
    }

    /** 解析 {@code file_format=txt} 转写文本：忽略首个时间戳前的前置块，按标题行切段并回填上一段 endMs。 */
    private List<Paragraph> parseTranscriptText(String text) {
        List<Paragraph> paragraphs = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return paragraphs;
        }
        String speaker = "";
        long startMs = -1L;
        boolean inBlock = false;
        StringBuilder buffer = new StringBuilder();
        for (String rawLine : text.split("\\R")) {
            String line = rawLine.strip();
            Matcher matcher = HEADER.matcher(line);
            if (matcher.matches()) {
                appendBlock(paragraphs, speaker, startMs, buffer);
                speaker = matcher.group(1).trim();
                startMs = parseTimestampMs(matcher.group(2));
                inBlock = true;
                buffer.setLength(0);
                continue;
            }
            if (!inBlock || line.isEmpty()) {
                continue;
            }
            if (buffer.length() > 0) {
                buffer.append('\n');
            }
            buffer.append(line);
        }
        appendBlock(paragraphs, speaker, startMs, buffer);
        for (int i = 0; i + 1 < paragraphs.size(); i++) {
            Paragraph current = paragraphs.get(i);
            long nextStart = paragraphs.get(i + 1).startMs();
            if (nextStart > current.startMs()) {
                paragraphs.set(i, new Paragraph(current.speaker(), current.startMs(), nextStart, current.text()));
            }
        }
        return paragraphs;
    }

    private void appendBlock(List<Paragraph> paragraphs, String speaker, long startMs, StringBuilder buffer) {
        if (startMs < 0 || buffer.length() == 0) {
            return;
        }
        String content = buffer.toString().trim();
        if (content.isEmpty()) {
            return;
        }
        paragraphs.add(new Paragraph(speaker, startMs, startMs, content));
    }

    private long parseTimestampMs(String timestamp) {
        String[] parts = timestamp.split(":");
        int dot = parts[2].indexOf('.');
        long seconds = Long.parseLong(dot < 0 ? parts[2] : parts[2].substring(0, dot));
        long millis = 0L;
        if (dot >= 0) {
            millis = Long.parseLong((parts[2].substring(dot + 1) + "000").substring(0, 3));
        }
        return ((Long.parseLong(parts[0]) * 60 + Long.parseLong(parts[1])) * 60 + seconds) * 1000 + millis;
    }

    /** 妙记元数据只用于取整篇时长（毫秒）；不可用时不影响转写解析。 */
    private long fetchDurationMs(String token) {
        try {
            JsonNode root = client.get(PATH_PREFIX + encode(token), null);
            JsonNode duration = root.path("data").path("minute").path("duration");
            if (duration.isNumber()) {
                return duration.asLong();
            }
            if (duration.isTextual() && duration.asText().matches("\\d+")) {
                return Long.parseLong(duration.asText());
            }
        } catch (RuntimeException e) {
            log.warn("feishu minutes metadata unavailable, fallback to transcript timestamps, error={}",
                    e.getClass().getSimpleName());
        }
        return 0L;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
