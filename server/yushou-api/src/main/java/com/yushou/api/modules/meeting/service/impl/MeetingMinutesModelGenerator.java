package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.util.TimeFormat;
import com.yushou.model.entity.TranscriptSegment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 10.7 会议纪要模型生成（QwenService 同步调用）。
 *
 * <p>仅在配置了 {@code yushou.qwen.api-key} 时调用模型；模型不可用、返回非法 JSON、
 * 或未产出任何要点时返回 {@code null}，由 {@link MeetingMinutesHandler} 回退到本地规则抽取。</p>
 */
@Component
class MeetingMinutesModelGenerator {

    private static final Logger log = LoggerFactory.getLogger(MeetingMinutesModelGenerator.class);

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int MAX_TRANSCRIPT_CHARS = 12000;
    private static final int MAX_KEY_POINTS = 5;
    private static final int MAX_RESOLUTIONS = 8;
    private static final int MAX_ACTION_ITEMS = 8;
    private static final int MAX_SUMMARY_CHARS = 2000;
    private static final Set<String> ALLOWED_PRIORITIES = Set.of("URGENT", "HIGH", "MEDIUM", "LOW");
    private static final DateTimeFormatter LOCAL_DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter LOCAL_DT_MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter LOCAL_DT_T = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter LOCAL_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final QwenService qwenService;
    private final QwenProperties qwenProperties;
    private final ObjectMapper objectMapper;

    MeetingMinutesModelGenerator(QwenService qwenService,
                                 QwenProperties qwenProperties,
                                 ObjectMapper objectMapper) {
        this.qwenService = qwenService;
        this.qwenProperties = qwenProperties;
        this.objectMapper = objectMapper;
    }

    /**
     * 模型生成的纪要草稿；字段形状与规则抽取保持一致，便于下游版本/确认单复用。
     */
    record Draft(String summary,
                 List<String> keyPoints,
                 List<Map<String, Object>> resolutions,
                 List<Map<String, Object>> actionItems,
                 String model) {
    }

    /**
     * 调用模型生成纪要草稿；不可用或结果不可解析时返回 {@code null}。
     */
    Draft generate(String meetingTitle, String instruction, List<TranscriptSegment> segments, LocalDateTime now) {
        if (qwenService == null || qwenProperties == null || segments == null || segments.isEmpty()) {
            return null;
        }
        String apiKey = qwenProperties.getApiKey();
        if (!StringUtils.hasText(apiKey)) {
            return null;
        }
        List<String> segmentIds = new ArrayList<>();
        String transcript = buildTranscript(segments, segmentIds);
        if (!StringUtils.hasText(transcript)) {
            return null;
        }
        String systemPrompt = buildSystemPrompt(meetingTitle, instruction, now);
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", transcript));
        QwenChatResult result;
        try {
            result = qwenService.chat(messages);
        } catch (Exception e) {
            log.warn("minutes model generation unavailable, fallback to rules: {}", e.getMessage());
            return null;
        }
        if (result == null || !StringUtils.hasText(result.reply())) {
            log.warn("minutes model generation returned empty reply, fallback to rules");
            return null;
        }
        JsonNode root = readJsonObject(result.reply());
        if (root == null) {
            log.warn("minutes model reply is not a valid json object, fallback to rules");
            return null;
        }
        Set<String> validIds = new HashSet<>(segmentIds);
        List<String> keyPoints = parseKeyPoints(root.get("keyPoints"));
        if (keyPoints.isEmpty()) {
            log.warn("minutes model reply has no keyPoints, fallback to rules");
            return null;
        }
        String summary = truncate(textField(root, "summary"), MAX_SUMMARY_CHARS);
        List<Map<String, Object>> resolutions = parseResolutions(root.get("resolutions"), validIds);
        List<Map<String, Object>> actionItems = parseActionItems(root.get("actionItems"), validIds, now);
        String model = StringUtils.hasText(result.model()) ? result.model() : "";
        return new Draft(summary, keyPoints, resolutions, actionItems, model);
    }

    // ===================================================================== 提示词

    private static String buildSystemPrompt(String meetingTitle, String instruction, LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是会议纪要生成助手。请根据会议标题、补充要求与转写内容生成结构化会议纪要，")
                .append("只输出一个 JSON 对象，不要输出解释或 Markdown 代码块。\n")
                .append("JSON 字段：\n")
                .append("- summary：string，会议摘要（150~300 字，概括主题、主要讨论与结论）；\n")
                .append("- keyPoints：string[]，会议要点，最多 ").append(MAX_KEY_POINTS).append(" 条，每条不超过 80 字；\n")
                .append("- resolutions：object[]，会议决议，最多 ").append(MAX_RESOLUTIONS)
                .append(" 条，每项 {\"content\":\"决议内容\",\"sourceSegmentId\":\"来源段落 ID\"}；\n")
                .append("- actionItems：object[]，待办事项，最多 ").append(MAX_ACTION_ITEMS)
                .append(" 条，每项 {\"title\":\"待办标题\",\"description\":\"详细说明\",")
                .append("\"ownerName\":\"负责人姓名，无法确定用空串\",")
                .append("\"dueTime\":\"截止时间 yyyy-MM-dd HH:mm:ss（Asia/Shanghai），无法确定用空串\",")
                .append("\"priority\":\"URGENT|HIGH|MEDIUM|LOW\",\"sourceSegmentId\":\"来源段落 ID\"}。\n")
                .append("sourceSegmentId 只能取转写段落方括号中的段落 ID，无法对应时用空串。\n")
                .append("当前时间（Asia/Shanghai）：").append(now.format(LOCAL_DT)).append('\n');
        if (StringUtils.hasText(meetingTitle)) {
            sb.append("会议标题：").append(meetingTitle.trim()).append('\n');
        }
        if (StringUtils.hasText(instruction)) {
            sb.append("补充要求：").append(instruction.trim()).append('\n');
        }
        return sb.toString();
    }

    private static String buildTranscript(List<TranscriptSegment> segments, List<String> segmentIds) {
        StringBuilder sb = new StringBuilder();
        for (TranscriptSegment segment : segments) {
            if (segment == null) {
                continue;
            }
            String id = segment.getId() == null ? "" : String.valueOf(segment.getId());
            if (!id.isEmpty()) {
                segmentIds.add(id);
            }
            String speaker = StringUtils.hasText(segment.getSpeakerName()) ? segment.getSpeakerName().trim()
                    : (StringUtils.hasText(segment.getSpeakerId()) ? segment.getSpeakerId().trim() : "说话人");
            String text = segment.getText() == null ? "" : segment.getText().replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) {
                continue;
            }
            String line = "[" + id + "] " + speaker + "：" + text + "\n";
            if (sb.length() + line.length() > MAX_TRANSCRIPT_CHARS) {
                int remain = MAX_TRANSCRIPT_CHARS - sb.length();
                if (remain > 0) {
                    sb.append(line, 0, remain);
                }
                break;
            }
            sb.append(line);
        }
        return sb.toString().trim();
    }

    // ===================================================================== 结果解析

    private JsonNode readJsonObject(String reply) {
        String cleaned = reply.trim();
        if (cleaned.startsWith("```")) {
            int firstLine = cleaned.indexOf('\n');
            if (firstLine > 0) {
                cleaned = cleaned.substring(firstLine + 1);
            }
            int fence = cleaned.lastIndexOf("```");
            if (fence >= 0) {
                cleaned = cleaned.substring(0, fence);
            }
        }
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(cleaned.substring(start, end + 1));
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            log.warn("minutes model reply json parse error: {}", e.getMessage());
            return null;
        }
    }

    private static List<String> parseKeyPoints(JsonNode node) {
        List<String> points = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return points;
        }
        for (JsonNode item : node) {
            if (item == null || item.isNull() || points.size() >= MAX_KEY_POINTS) {
                continue;
            }
            String text = item.isTextual() ? item.asText() : "";
            text = truncate(text.trim(), 120);
            if (StringUtils.hasText(text) && !points.contains(text)) {
                points.add(text);
            }
        }
        return points;
    }

    private static List<Map<String, Object>> parseResolutions(JsonNode node, Set<String> validIds) {
        List<Map<String, Object>> resolutions = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return resolutions;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (item == null || item.isNull() || resolutions.size() >= MAX_RESOLUTIONS) {
                continue;
            }
            String content;
            String sourceSegmentId = "";
            if (item.isTextual()) {
                content = item.asText();
            } else if (item.isObject()) {
                content = textField(item, "content");
                sourceSegmentId = validSegmentId(textField(item, "sourceSegmentId"), validIds);
            } else {
                continue;
            }
            content = truncate(content.trim(), 200);
            if (!StringUtils.hasText(content) || !seen.add(content)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("resolutionId", "");
            entry.put("content", content);
            entry.put("sourceSegmentId", sourceSegmentId);
            entry.put("pendingConfirm", false);
            resolutions.add(entry);
        }
        return resolutions;
    }

    private static List<Map<String, Object>> parseActionItems(JsonNode node, Set<String> validIds, LocalDateTime now) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (node == null || !node.isArray()) {
            return items;
        }
        Set<String> seenTitles = new LinkedHashSet<>();
        for (JsonNode item : node) {
            if (item == null || !item.isObject() || items.size() >= MAX_ACTION_ITEMS) {
                continue;
            }
            String description = truncate(textField(item, "description").trim(), 500);
            String title = truncate(textField(item, "title").trim(), 60);
            if (!StringUtils.hasText(title)) {
                title = truncate(description, 60);
            }
            if (!StringUtils.hasText(title) || !seenTitles.add(title.toLowerCase(Locale.ROOT))) {
                continue;
            }
            String ownerName = truncate(textField(item, "ownerName").trim(), 64);
            OffsetDateTime due = parseDueTime(textField(item, "dueTime"), now);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("actionItemId", "");
            entry.put("title", title);
            entry.put("description", StringUtils.hasText(description) ? description : title);
            entry.put("ownerId", "");
            entry.put("ownerName", ownerName);
            entry.put("ownerPending", ownerName.isEmpty());
            entry.put("dueTime", due == null ? "" : TimeFormat.gmt(due));
            entry.put("duePending", due == null);
            entry.put("priority", normalizePriority(textField(item, "priority")));
            entry.put("sourceSegmentId", validSegmentId(textField(item, "sourceSegmentId"), validIds));
            entry.put("confirmed", false);
            items.add(entry);
        }
        return items;
    }

    private static String validSegmentId(String raw, Set<String> validIds) {
        String id = raw == null ? "" : raw.trim();
        return validIds.contains(id) ? id : "";
    }

    private static String normalizePriority(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (ALLOWED_PRIORITIES.contains(value)) {
            return value;
        }
        return switch (value) {
            case "紧急", "最高", "P0" -> "URGENT";
            case "高", "P1" -> "HIGH";
            case "低", "P3" -> "LOW";
            default -> "MEDIUM";
        };
    }

    private static OffsetDateTime parseDueTime(String raw, LocalDateTime now) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String value = raw.trim();
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC);
        } catch (Exception ignored) {
            // 继续尝试本地时间格式
        }
        for (DateTimeFormatter formatter : List.of(LOCAL_DT, LOCAL_DT_T, LOCAL_DT_MINUTE)) {
            try {
                LocalDateTime local = LocalDateTime.parse(value, formatter);
                return local.atZone(SHANGHAI).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
            } catch (Exception ignored) {
                // 尝试下一个格式
            }
        }
        try {
            LocalDate date = LocalDate.parse(value, LOCAL_DATE);
            return date.atTime(23, 59, 59).atZone(SHANGHAI).toOffsetDateTime()
                    .withOffsetSameInstant(ZoneOffset.UTC);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String textField(JsonNode node, String field) {
        if (node == null) {
            return "";
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() || !value.isValueNode() ? "" : value.asText("");
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
