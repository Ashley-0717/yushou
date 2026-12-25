package com.yushou.api.modules.workitem.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.task.service.TaskSceneHandler;
import com.yushou.api.util.TimeFormat;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.MeetingMinuteMapper;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.MeetingMinute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 12.4 从内容提取待办的任务场景处理器（Step 6.3）。
 *
 * <p>匹配 {@code scene=TASK_COLLABORATION} 且 {@code input.operation=EXTRACT_WORK_ITEMS}：
 * 按 {@code sourceType} 读取 TEXT / MEETING_MINUTES / DOCUMENT / CONVERSATION_MESSAGE 的原文，
 * 用本地规则识别候选待办（不调用大模型），把结果写入任务 {@code outputRefs.suggestedWorkItems}，
 * 由用户确认后再调用 12.1 创建；本处理器不落库（既定决策 L12）。</p>
 *
 * <p>输出条目结构对齐接口文档 12.4：
 * {@code { title, description, ownerId?, ownerName, dueTime?, priority, pendingFields }}。</p>
 */
@Component
public class WorkItemExtractionHandler implements TaskSceneHandler {

    private static final Logger log = LoggerFactory.getLogger(WorkItemExtractionHandler.class);

    private static final String SCENE = "TASK_COLLABORATION";
    private static final String OPERATION = "EXTRACT_WORK_ITEMS";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter GMT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final int MAX_ITEMS = 20;
    private static final int MAX_TITLE = 60;
    private static final int MAX_DESCRIPTION = 500;
    private static final int MAX_TEXT = 20_000;
    private static final int MAX_DOC_BLOCKS = 200;

    private static final Pattern LIST_PREFIX = Pattern.compile(
            "^\\s*(?:[-*•·]|\\d+[.、)）]|[（(]\\d+[)）]|[①-⑳]|\\[[ xX]?\\]|(?:TODO|待办)[:：]?)\\s*");
    private static final Pattern EXPLICIT_TODO = Pattern.compile(
            "^\\s*(?:[-*•·]\\s*)?\\[[ xX]?\\]|^\\s*(?:TODO|待办)[:：]?");
    private static final Pattern OWNER_BY = Pattern.compile(
            "(?:由|请|让|找)\\s*([\\u4e00-\\u9fa5A-Za-z][\\u4e00-\\u9fa5A-Za-z0-9_]{1,19}?)\\s*(?:来)?"
                    + "(?:负责|跟进|处理|完成|推进|确认|准备|整理|提交|安排|输出|汇总)");
    private static final Pattern OWNER_AT = Pattern.compile("@([\\u4e00-\\u9fa5A-Za-z0-9_.-]{2,20})");
    private static final Pattern OWNER_LEAD = Pattern.compile(
            "^([\\u4e00-\\u9fa5]{2,4}?)\\s*(?:负责|跟进|处理|完成)");

    private static final Pattern ABS_DATE = Pattern.compile(
            "(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})日?");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})月(\\d{1,2})日");
    private static final Pattern WEEK_DAY = Pattern.compile(
            "(?:(本周|这周|下周|下个?星期|下下?周|周|星期)([一二三四五六日天]))");
    private static final Pattern DAY_OFFSET = Pattern.compile("(\\d{1,3})\\s*天(?:后|之后|内)");
    private static final Pattern CLOCK = Pattern.compile(
            "(?:(上午|早上|早晨|中午|下午|傍晚|晚上)\\s*)?(\\d{1,2})\\s*(?:点|时|:)\\s*(?:(半)|(\\d{1,2})\\s*分?)?");
    private static final Pattern CLOCK_HALF = Pattern.compile("(?:上午|早上|下午|晚上)?\\s*(\\d{1,2})\\s*点\\s*半");

    private static final Set<String> OWNER_STOPWORDS = Set.of(
            "需要", "必须", "安排", "重点", "主要", "大家", "我们", "今天", "明天", "后天", "本周", "下周",
            "尽快", "务必", "相关", "负责", "跟进", "处理", "完成", "同事", "部门", "团队", "全员", "各位");

    private static final String ACTION_VERBS = "负责|跟进|处理|完成|提交|安排|准备|确认|推进|整理|汇总|联系|输出|同步"
            + "|修复|上线|评审|复盘|更新|补充|核对|发送|通知|协调|落地|交付|截止|review|deadline|todo";

    private static final List<String> PRIORITIES = List.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final DocumentMapper documentMapper;
    private final MeetingMinuteMapper minuteMapper;
    private final ConversationMessageMapper messageMapper;
    private final ObjectMapper objectMapper;

    public WorkItemExtractionHandler(DocumentMapper documentMapper,
                                     MeetingMinuteMapper minuteMapper,
                                     ConversationMessageMapper messageMapper,
                                     ObjectMapper objectMapper) {
        this.documentMapper = documentMapper;
        this.minuteMapper = minuteMapper;
        this.messageMapper = messageMapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(String scene, Map<String, Object> input) {
        return SCENE.equals(scene) && input != null
                && OPERATION.equalsIgnoreCase(stringValue(input.get("operation")));
    }

    @Override
    public Result handle(Context context) {
        Map<String, Object> input = context.input() == null ? Map.of() : context.input();
        String sourceType = stringValue(input.get("sourceType")).trim().toUpperCase(Locale.ROOT);
        String sourceId = stringValue(input.get("sourceId")).trim();
        LocalDateTime now = LocalDateTime.now(SHANGHAI);

        List<Map<String, Object>> candidates = new ArrayList<>();
        switch (sourceType) {
            case "TEXT" -> candidates.addAll(extractFromText(stringValue(input.get("text")), now));
            case "MEETING_MINUTES" -> candidates.addAll(extractFromMinutes(context.tenantId(), sourceId, now));
            case "DOCUMENT" -> candidates.addAll(extractFromDocument(context.tenantId(), sourceId, now));
            case "CONVERSATION_MESSAGE" -> candidates.addAll(extractFromMessage(context.tenantId(), sourceId, now));
            default -> {
                // 未知来源：返回空结果，由任务 summary 提示
            }
        }

        List<Map<String, Object>> items = dedupeAndLimit(candidates);
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", SCENE);
        refs.put("operation", OPERATION);
        refs.put("sourceType", sourceType);
        if (StringUtils.hasText(sourceId)) {
            refs.put("sourceId", sourceId);
        }
        refs.put("suggestedWorkItems", items);

        String summary = items.isEmpty()
                ? "未从内容中识别到明确待办，请补充更具体的任务描述（负责人、截止时间、动作）后重试。"
                : "已从 " + sourceType + " 提取 " + items.size() + " 条候选待办，请确认后再创建。";
        return new Result(summary, refs);
    }

    // ===================================================================== 来源读取

    private List<Map<String, Object>> extractFromMinutes(long tenantId, String sourceId, LocalDateTime now) {
        Long meetingId = parseLong(sourceId);
        if (meetingId == null) {
            return List.of();
        }
        MeetingMinute minute = minuteMapper.selectByMeeting(tenantId, meetingId);
        if (minute == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        // 优先使用结构化的 action_items
        List<Map<String, Object>> structured = parseActionItems(minute.getActionItems(), now);
        result.addAll(structured);
        // 再用 summary / key_points / resolutions 的文本补充
        StringBuilder text = new StringBuilder();
        appendLine(text, minute.getSummary());
        for (String point : parseStringArray(minute.getKeyPoints())) {
            appendLine(text, point);
        }
        for (String resolution : parseStringArray(minute.getResolutions())) {
            appendLine(text, resolution);
        }
        if (!StringUtils.hasText(minute.getActionItems()) && structured.isEmpty()) {
            appendLine(text, minute.getActionItems());
        }
        result.addAll(extractFromText(text.toString(), now));
        return result;
    }

    private List<Map<String, Object>> extractFromDocument(long tenantId, String sourceId, LocalDateTime now) {
        Long documentId = parseLong(sourceId);
        if (documentId == null) {
            return List.of();
        }
        Document document = documentMapper.selectActive(documentId, tenantId);
        if (document == null || !StringUtils.hasText(document.getParseBlocks())) {
            return List.of();
        }
        StringBuilder text = new StringBuilder();
        try {
            JsonNode root = objectMapper.readTree(document.getParseBlocks());
            if (root != null && root.isArray()) {
                int count = 0;
                for (JsonNode node : root) {
                    if (count >= MAX_DOC_BLOCKS) {
                        break;
                    }
                    if (node == null || !node.isObject()) {
                        continue;
                    }
                    String blockText = node.hasNonNull("text") ? node.get("text").asText("") : "";
                    if (StringUtils.hasText(blockText)) {
                        appendLine(text, blockText);
                        count++;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("parse document blocks failed in work item extraction, documentId={}", documentId, e);
        }
        return extractFromText(text.toString(), now);
    }

    private List<Map<String, Object>> extractFromMessage(long tenantId, String sourceId, LocalDateTime now) {
        Long messageId = parseLong(sourceId);
        if (messageId == null) {
            return List.of();
        }
        ConversationMessage message = messageMapper.selectById(messageId, tenantId);
        if (message == null || !StringUtils.hasText(message.getContent())) {
            return List.of();
        }
        return extractFromText(message.getContent(), now);
    }

    // ===================================================================== 结构化 actionItems

    private List<Map<String, Object>> parseActionItems(String json, LocalDateTime now) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return result;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root == null || !root.isArray()) {
                return result;
            }
            for (JsonNode node : root) {
                if (node == null) {
                    continue;
                }
                if (node.isTextual()) {
                    result.addAll(extractFromText(node.asText(""), now));
                    continue;
                }
                if (!node.isObject()) {
                    continue;
                }
                String title = firstText(node, "title", "content", "task", "name");
                if (!StringUtils.hasText(title)) {
                    continue;
                }
                Map<String, Object> item = baseItem(truncate(cleanTitle(title), MAX_TITLE));
                String description = firstText(node, "description", "content");
                item.put("description", truncate(StringUtils.hasText(description) ? description : title, MAX_DESCRIPTION));

                String ownerIdRaw = firstText(node, "ownerId");
                String ownerName = firstText(node, "ownerName", "owner");
                List<String> pending = new ArrayList<>();
                if (StringUtils.hasText(ownerIdRaw)) {
                    item.put("ownerId", ownerIdRaw);
                } else {
                    pending.add("ownerId");
                }
                item.put("ownerName", truncate(ownerName, 64));
                if (!StringUtils.hasText(ownerName)) {
                    pending.add("ownerName");
                }
                OffsetDateTime due = parseTimeValue(node.get("dueTime"));
                if (due == null && StringUtils.hasText(firstText(node, "dueTime"))) {
                    due = parseDueTime(firstText(node, "dueTime"), now);
                }
                if (due != null) {
                    item.put("dueTime", TimeFormat.gmt(due));
                } else {
                    pending.add("dueTime");
                }
                item.put("priority", normalizePriority(firstText(node, "priority"),
                        String.valueOf(item.get("description"))));
                item.put("pendingFields", pending);
                result.add(item);
            }
        } catch (Exception e) {
            log.warn("parse action items failed in work item extraction", e);
        }
        return result;
    }

    // ===================================================================== 文本规则提取

    private List<Map<String, Object>> extractFromText(String raw, LocalDateTime now) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!StringUtils.hasText(raw)) {
            return result;
        }
        String text = raw.length() > MAX_TEXT ? raw.substring(0, MAX_TEXT) : raw;
        for (String line : text.split("\\r?\\n")) {
            if (!StringUtils.hasText(line)) {
                continue;
            }
            boolean explicitTodo = EXPLICIT_TODO.matcher(line).find();
            for (String sentence : splitSentences(line)) {
                String trimmed = sentence.trim();
                if (trimmed.length() < 4 || isQuestion(trimmed)) {
                    continue;
                }
                boolean explicit = explicitTodo || EXPLICIT_TODO.matcher(trimmed).find();
                if (!explicit && !containsActionVerb(trimmed)) {
                    continue;
                }
                String title = cleanTitle(trimmed);
                if (!StringUtils.hasText(title) || title.length() < 2) {
                    continue;
                }
                Map<String, Object> item = baseItem(truncate(title, MAX_TITLE));
                item.put("description", truncate(trimmed, MAX_DESCRIPTION));

                String ownerName = extractOwner(trimmed);
                List<String> pending = new ArrayList<>();
                pending.add("ownerId");
                item.put("ownerName", truncate(ownerName, 64));
                if (!StringUtils.hasText(ownerName)) {
                    pending.add("ownerName");
                }
                OffsetDateTime due = parseDueTime(trimmed, now);
                if (due != null) {
                    item.put("dueTime", TimeFormat.gmt(due));
                } else {
                    pending.add("dueTime");
                }
                item.put("priority", priorityOf(trimmed));
                item.put("pendingFields", pending);
                result.add(item);
            }
        }
        return result;
    }

    private static Map<String, Object> baseItem(String title) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("description", "");
        item.put("ownerName", "");
        item.put("priority", "MEDIUM");
        item.put("pendingFields", List.of());
        return item;
    }

    private static List<String> splitSentences(String line) {
        List<String> parts = new ArrayList<>();
        for (String part : line.split("[；;。]")) {
            if (StringUtils.hasText(part)) {
                parts.add(part);
            }
        }
        return parts.isEmpty() ? List.of(line) : parts;
    }

    private static boolean isQuestion(String text) {
        String trimmed = text.trim();
        return trimmed.endsWith("?") || trimmed.endsWith("？");
    }

    private static boolean containsActionVerb(String text) {
        return Pattern.compile(ACTION_VERBS, Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    private static String cleanTitle(String text) {
        String title = LIST_PREFIX.matcher(text).replaceFirst("").trim();
        title = title.replaceAll("^(?:请|需要|务必|记得)\\s*", "");
        title = title.replaceAll("^(?:由|让|找)\\s*[\\u4e00-\\u9fa5A-Za-z0-9_]{1,20}\\s*(?:负责|跟进|处理|完成|推进|确认|准备|整理|提交|安排)\\s*[，,：:]?\\s*", "");
        title = title.replaceAll("^[，,：:、\\s]+", "");
        title = title.replaceAll("[，,。；;\\s]+$", "");
        return title.trim();
    }

    private static String extractOwner(String text) {
        Matcher by = OWNER_BY.matcher(text);
        if (by.find()) {
            String candidate = by.group(1);
            if (!OWNER_STOPWORDS.contains(candidate)) {
                return candidate;
            }
        }
        Matcher at = OWNER_AT.matcher(text);
        if (at.find()) {
            return at.group(1);
        }
        Matcher lead = OWNER_LEAD.matcher(LIST_PREFIX.matcher(text).replaceFirst("").trim());
        if (lead.find()) {
            String candidate = lead.group(1);
            if (!OWNER_STOPWORDS.contains(candidate)) {
                return candidate;
            }
        }
        return "";
    }

    private static String priorityOf(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (containsAny(lower, "紧急", "加急", "立刻", "立即", "马上", "最高优先", "asap", "p0")) {
            return "URGENT";
        }
        if (containsAny(lower, "尽快", "重要", "优先", "务必", "p1")) {
            return "HIGH";
        }
        if (containsAny(lower, "不急", "低优", "有空", "低优先级", "p3")) {
            return "LOW";
        }
        return "MEDIUM";
    }

    private static String normalizePriority(String raw, String fallbackText) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (PRIORITIES.contains(value)) {
            return value;
        }
        return priorityOf(fallbackText == null ? "" : fallbackText);
    }

    private static boolean containsAny(String text, String... keys) {
        for (String key : keys) {
            if (text.contains(key)) {
                return true;
            }
        }
        return false;
    }

    // ===================================================================== 中文时间解析

    private OffsetDateTime parseDueTime(String text, LocalDateTime base) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        LocalDate date = parseDate(text, base.toLocalDate());
        LocalTime time = parseTime(text);
        if (date == null && time == null) {
            return null;
        }
        LocalDate targetDate = date == null ? base.toLocalDate() : date;
        LocalTime targetTime = time == null ? LocalTime.of(23, 59, 59) : time;
        return targetDate.atTime(targetTime).atZone(SHANGHAI).toOffsetDateTime()
                .withOffsetSameInstant(ZoneOffset.UTC);
    }

    private LocalDate parseDate(String text, LocalDate today) {
        Matcher abs = ABS_DATE.matcher(text);
        if (abs.find()) {
            return safeDate(intOf(abs.group(1)), intOf(abs.group(2)), intOf(abs.group(3)));
        }
        Matcher md = MONTH_DAY.matcher(text);
        if (md.find()) {
            int month = intOf(md.group(1));
            int day = intOf(md.group(2));
            LocalDate date = safeDate(today.getYear(), month, day);
            if (date != null && date.isBefore(today)) {
                date = safeDate(today.getYear() + 1, month, day);
            }
            return date;
        }
        if (text.contains("大后天")) {
            return today.plusDays(3);
        }
        if (text.contains("后天")) {
            return today.plusDays(2);
        }
        if (text.contains("明天") || text.contains("明日")) {
            return today.plusDays(1);
        }
        if (text.contains("今天") || text.contains("今日") || text.contains("今晚")) {
            return today;
        }
        Matcher offset = DAY_OFFSET.matcher(text);
        if (offset.find()) {
            return today.plusDays(intOf(offset.group(1)));
        }
        Matcher week = WEEK_DAY.matcher(text);
        if (week.find()) {
            String prefix = week.group(1);
            int target = weekDayIndex(week.group(2));
            LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
            LocalDate date = monday.plusDays(target);
            if (prefix.startsWith("下下")) {
                date = date.plusWeeks(2);
            } else if (prefix.startsWith("下")) {
                date = date.plusWeeks(1);
            } else if (prefix.equals("周") || prefix.equals("星期")) {
                if (date.isBefore(today)) {
                    date = date.plusWeeks(1);
                }
            }
            return date;
        }
        return null;
    }

    private LocalTime parseTime(String text) {
        Matcher half = CLOCK_HALF.matcher(text);
        if (half.find()) {
            int hour = applyPeriod(intOf(half.group(1)), precedingPeriod(text, half.start()));
            return safeTime(hour, 30);
        }
        Matcher clock = CLOCK.matcher(text);
        if (clock.find()) {
            String period = clock.group(1);
            int hour = intOf(clock.group(2));
            int minute = clock.group(4) == null || clock.group(4).isEmpty() ? 0 : intOf(clock.group(4));
            if (clock.group(3) != null) {
                minute = 30;
            }
            return safeTime(applyPeriod(hour, period), minute);
        }
        if (text.contains("中午")) {
            return LocalTime.of(12, 0);
        }
        return null;
    }

    private static String precedingPeriod(String text, int clockStart) {
        int from = Math.max(0, clockStart - 4);
        String window = text.substring(from, Math.max(from, clockStart));
        for (String period : List.of("上午", "早上", "早晨", "中午", "下午", "傍晚", "晚上")) {
            if (window.contains(period)) {
                return period;
            }
        }
        return "";
    }

    private static int applyPeriod(int hour, String period) {
        if (("下午".equals(period) || "傍晚".equals(period) || "晚上".equals(period)) && hour < 12) {
            return hour + 12;
        }
        return hour;
    }

    private static LocalDate safeDate(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalTime safeTime(int hour, int minute) {
        try {
            return LocalTime.of(hour, minute);
        } catch (Exception e) {
            return null;
        }
    }

    private static int weekDayIndex(String day) {
        return switch (day) {
            case "一" -> 0;
            case "二" -> 1;
            case "三" -> 2;
            case "四" -> 3;
            case "五" -> 4;
            case "六" -> 5;
            default -> 6;
        };
    }

    private OffsetDateTime parseTimeValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String raw = node.asText("").trim();
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return OffsetDateTime.parse(raw).withOffsetSameInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            // try next
        }
        try {
            return LocalDateTime.parse(raw, GMT_FMT).atZone(SHANGHAI).toOffsetDateTime()
                    .withOffsetSameInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            // try next
        }
        try {
            return LocalDate.parse(raw).atTime(23, 59, 59).atZone(SHANGHAI).toOffsetDateTime()
                    .withOffsetSameInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    // ===================================================================== 去重与辅助

    private static List<Map<String, Object>> dedupeAndLimit(List<Map<String, Object>> candidates) {
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> item : candidates) {
            if (item == null || result.size() >= MAX_ITEMS) {
                break;
            }
            String title = stringValue(item.get("title")).trim();
            if (!StringUtils.hasText(title)) {
                continue;
            }
            String key = title.toLowerCase(Locale.ROOT);
            if (seen.add(key)) {
                result.add(item);
            }
        }
        return result;
    }

    private List<String> parseStringArray(String json) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return result;
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            if (root != null && root.isArray()) {
                for (JsonNode node : root) {
                    if (node != null && node.isTextual() && StringUtils.hasText(node.asText())) {
                        result.add(node.asText());
                    }
                }
            }
        } catch (Exception e) {
            log.debug("parse string array failed in work item extraction");
        }
        return result;
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            if (node.hasNonNull(field) && !node.get(field).isNull()) {
                String value = node.get(field).asText("").trim();
                if (StringUtils.hasText(value)) {
                    return value;
                }
            }
        }
        return "";
    }

    private static void appendLine(StringBuilder sb, String line) {
        if (StringUtils.hasText(line)) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
    }

    private static Long parseLong(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int intOf(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
