package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskSceneHandler;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.MeetingMinuteMapper;
import com.yushou.mapper.MeetingMinuteVersionMapper;
import com.yushou.mapper.MeetingTranscriptionMapper;
import com.yushou.mapper.TranscriptSegmentMapper;
import com.yushou.model.entity.Meeting;
import com.yushou.model.entity.MeetingMinute;
import com.yushou.model.entity.MeetingMinuteVersion;
import com.yushou.model.entity.MeetingTranscription;
import com.yushou.model.entity.TranscriptSegment;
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
 * 10.7 生成会议纪要的任务场景处理器（Step 6.3）。
 *
 * <p>匹配 {@code scene=MEETING_MINUTES} 且 {@code input.operation=GENERATE_MINUTES}：
 * 读取 10.4 产出的 {@code transcript_segment}，优先调用 {@link MeetingMinutesModelGenerator}
 * （配置了 Qwen API Key 时经 {@code QwenService} 生成结构化纪要），未配置/调用失败/结果不可解析时
 * 回退到本地规则抽取要点/决议/待办；写入 {@code meeting_minute}（version+1、状态回 DRAFT）与
 * {@code meeting_minute_version}（change_type=AI_GENERATED），并把草稿作为 {@code message.delta}
 * 事件写入任务事件流（供 13.6 SSE 流式展示）；完成后 {@code meeting.status=MINUTES_READY}。</p>
 * 任务结果 {@code outputRefs.generateMode} 标识本次生成方式：{@code QWEN} 或 {@code RULE}。
 */
@Component
public class MeetingMinutesHandler implements TaskSceneHandler {

    private static final Logger log = LoggerFactory.getLogger(MeetingMinutesHandler.class);

    private static final String SCENE = "MEETING_MINUTES";
    private static final String OPERATION = "GENERATE_MINUTES";
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private static final int MAX_KEY_POINTS = 5;
    private static final int MAX_RESOLUTIONS = 8;
    private static final int MAX_ACTION_ITEMS = 8;
    private static final int MAX_DELTA_CHUNK = 60;
    private static final int MAX_DELTA_EVENTS = 12;

    private static final String RESOLUTION_KEYWORDS = "决定|确定|同意|通过|达成一致|结论|明确";
    private static final String ACTION_KEYWORDS = "负责|跟进|完成|提交|截止|待办|处理|反馈|安排|准备|整理";
    private static final String URGENT_KEYWORDS = "紧急|加急|立刻|立即|马上|最高优先|asap";
    private static final String HIGH_KEYWORDS = "尽快|重要|优先|务必";
    private static final Pattern RESOLUTION_PATTERN = Pattern.compile(RESOLUTION_KEYWORDS);
    private static final Pattern ACTION_PATTERN = Pattern.compile(ACTION_KEYWORDS);
    private static final Pattern URGENT_PATTERN = Pattern.compile(URGENT_KEYWORDS, Pattern.CASE_INSENSITIVE);
    private static final Pattern HIGH_PATTERN = Pattern.compile(HIGH_KEYWORDS, Pattern.CASE_INSENSITIVE);

    private static final Pattern OWNER_BY = Pattern.compile(
            "(?:由|请|让|找)\\s*([\\u4e00-\\u9fa5]{2,4}?|[A-Za-z][A-Za-z0-9_.-]{1,19}?)\\s*(?:来)?"
                    + "(?:负责|跟进|处理|完成|推进|确认|准备|整理|提交|安排|输出|汇总)");
    private static final Pattern OWNER_AT = Pattern.compile("@([\\u4e00-\\u9fa5A-Za-z0-9_.-]{2,20})");
    private static final Pattern OWNER_LEAD = Pattern.compile(
            "^([\\u4e00-\\u9fa5]{2,4}?)\\s*(?:负责|跟进|处理|完成)");
    private static final Pattern ABS_DATE = Pattern.compile("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})日?");
    private static final Pattern WEEK_DAY = Pattern.compile("(本周|这周|下周|周|星期)([一二三四五六日天])");
    private static final Pattern CLOCK = Pattern.compile(
            "(?:(上午|早上|早晨|中午|下午|傍晚|晚上)\\s*)?(\\d{1,2})\\s*(?:点|时|:)\\s*(?:(半)|(\\d{1,2})\\s*分?)?");

    private static final Set<String> OWNER_STOPWORDS = Set.of(
            "需要", "必须", "安排", "重点", "主要", "大家", "我们", "今天", "明天", "后天", "本周", "下周",
            "尽快", "务必", "相关", "负责", "跟进", "处理", "完成", "同事", "部门", "团队", "全员", "各位", "同学");

    private final MeetingMapper meetingMapper;
    private final MeetingTranscriptionMapper transcriptionMapper;
    private final TranscriptSegmentMapper segmentMapper;
    private final MeetingMinuteMapper minuteMapper;
    private final MeetingMinuteVersionMapper minuteVersionMapper;
    private final TaskExecutionService taskExecution;
    private final ObjectMapper objectMapper;
    private final MeetingMinutesModelGenerator modelGenerator;

    public MeetingMinutesHandler(MeetingMapper meetingMapper,
                                 MeetingTranscriptionMapper transcriptionMapper,
                                 TranscriptSegmentMapper segmentMapper,
                                 MeetingMinuteMapper minuteMapper,
                                 MeetingMinuteVersionMapper minuteVersionMapper,
                                 TaskExecutionService taskExecution,
                                 ObjectMapper objectMapper,
                                 MeetingMinutesModelGenerator modelGenerator) {
        this.meetingMapper = meetingMapper;
        this.transcriptionMapper = transcriptionMapper;
        this.segmentMapper = segmentMapper;
        this.minuteMapper = minuteMapper;
        this.minuteVersionMapper = minuteVersionMapper;
        this.taskExecution = taskExecution;
        this.objectMapper = objectMapper;
        this.modelGenerator = modelGenerator;
    }

    @Override
    public boolean supports(String scene, Map<String, Object> input) {
        return SCENE.equals(scene) && input != null
                && OPERATION.equalsIgnoreCase(stringValue(input.get("operation")));
    }

    @Override
    public Result handle(Context context) {
        Map<String, Object> input = context.input() == null ? Map.of() : context.input();
        long tenantId = context.tenantId();
        Long meetingId = parseLong(input.get("meetingId"));
        Long minutesId = parseLong(input.get("minutesId"));
        Long transcriptionId = parseLong(input.get("transcriptionId"));
        if (meetingId == null || minutesId == null || transcriptionId == null) {
            throw new BizException(ErrorCode.PARAM_INVALID,
                    "minutes task requires meetingId, minutesId and transcriptionId");
        }
        Meeting meeting = meetingMapper.selectActive(meetingId, tenantId);
        if (meeting == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "meeting not found: " + meetingId);
        }
        MeetingTranscription transcription = transcriptionMapper.selectById(transcriptionId);
        if (transcription == null || transcription.getTenantId() == null
                || transcription.getTenantId() != tenantId
                || transcription.getMeetingId() == null || !transcription.getMeetingId().equals(meetingId)) {
            throw new BizException(ErrorCode.NOT_FOUND, "transcription not found: " + transcriptionId);
        }
        if (!"COMPLETED".equals(transcription.getStatus())) {
            throw new BizException(ErrorCode.STATE_CONFLICT, "transcription is not completed yet");
        }
        MeetingMinute minute = minuteMapper.selectMinuteById(tenantId, minutesId);
        if (minute == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "minutes not found: " + minutesId);
        }
        int expectedVersion = minute.getVersion() == null ? 0 : minute.getVersion();
        List<TranscriptSegment> segments = segmentMapper.selectByTranscription(tenantId, transcriptionId);

        String instruction = stringValue(input.get("instruction")).trim();
        LocalDateTime now = LocalDateTime.now(SHANGHAI);
        try {
            if (segments == null || segments.isEmpty()) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "transcript is empty, cannot generate minutes");
            }
            minuteMapper.markProgress(minutesId, tenantId, 30);
            minuteMapper.markProgress(minutesId, tenantId, 45);
            MeetingMinutesModelGenerator.Draft draft = modelGenerator == null ? null
                    : modelGenerator.generate(meeting.getTitle(), instruction, segments, now);
            minuteMapper.markProgress(minutesId, tenantId, 85);
            String generateMode = "QWEN";
            if (draft == null) {
                draft = ruleDraft(meeting, segments, instruction, now);
                generateMode = "RULE";
            }
            List<String> keyPoints = draft.keyPoints();
            List<Map<String, Object>> resolutions = new ArrayList<>(draft.resolutions());
            List<Map<String, Object>> actionItems = new ArrayList<>(draft.actionItems());
            // 录音内容优先：模型未给出待办/决议时用转写文本规则抽取补齐，保证步骤3能直接看到可编辑待办
            if (actionItems.isEmpty() || resolutions.isEmpty()) {
                MeetingMinutesModelGenerator.Draft ruleDraft = ruleDraft(meeting, segments, instruction, now);
                if (actionItems.isEmpty() && !ruleDraft.actionItems().isEmpty()) {
                    actionItems.addAll(ruleDraft.actionItems());
                }
                if (resolutions.isEmpty() && !ruleDraft.resolutions().isEmpty()) {
                    resolutions.addAll(ruleDraft.resolutions());
                }
            }
            String summary = draft.summary();
            if (!StringUtils.hasText(summary)) {
                summary = defaultSummary(meeting, segments.size(), keyPoints.size(),
                        resolutions.size(), actionItems.size(), instruction);
            }

            // 流式草稿：通过 message.delta 写入任务事件流（13.6 SSE 推送）
            appendDeltas(context, minutesId, summary, keyPoints);

            String keyPointsJson = objectMapper.writeValueAsString(keyPoints);
            String resolutionsJson = objectMapper.writeValueAsString(resolutions);
            String actionItemsJson = objectMapper.writeValueAsString(actionItems);
            int updated = minuteMapper.finishGeneration(minutesId, tenantId, summary, keyPointsJson,
                    resolutionsJson, actionItemsJson, expectedVersion);
            if (updated == 0) {
                throw new BizException(ErrorCode.STATE_CONFLICT, "minutes was modified concurrently, please retry");
            }

            int newVersion = expectedVersion + 1;
            MeetingMinuteVersion version = new MeetingMinuteVersion();
            version.setId(SnowflakeIdGenerator.nextId());
            version.setTenantId(tenantId);
            version.setMinuteId(minutesId);
            version.setMeetingId(meetingId);
            version.setVersion(newVersion);
            version.setSummary(summary);
            version.setKeyPoints(keyPointsJson);
            version.setResolutions(resolutionsJson);
            version.setActionItems(actionItemsJson);
            version.setChangeType("AI_GENERATED");
            version.setCreatedBy(context.userId());
            version.setCreatedByName(context.actor() == null ? "" : truncate(context.actor().name(), 64));
            version.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
            minuteVersionMapper.insertVersion(version);

            meetingMapper.updateStatus(meetingId, tenantId, "MINUTES_READY", "{}");
            log.info("meeting minutes task completed, meetingId={}, minutesId={}, version={}, mode={}",
                    meetingId, minutesId, newVersion, generateMode);

            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("meetingId", String.valueOf(meetingId));
            refs.put("minutesId", String.valueOf(minutesId));
            refs.put("version", newVersion);
            refs.put("keyPointCount", keyPoints.size());
            refs.put("resolutionCount", resolutions.size());
            refs.put("actionItemCount", actionItems.size());
            refs.put("generateMode", generateMode);
            if ("QWEN".equals(generateMode) && StringUtils.hasText(draft.model())) {
                refs.put("model", draft.model());
            }
            return new Result(summary, refs);
        } catch (RuntimeException e) {
            markFailed(meetingId, tenantId, minutesId, e);
            throw e;
        } catch (Exception e) {
            markFailed(meetingId, tenantId, minutesId, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "minutes generation failed: " + e.getMessage());
        }
    }

    // ===================================================================== 规则抽取（模型不可用时回退）

    private MeetingMinutesModelGenerator.Draft ruleDraft(Meeting meeting,
                                                         List<TranscriptSegment> segments,
                                                         String instruction,
                                                         LocalDateTime now) {
        List<String> keyPoints = new ArrayList<>();
        List<Map<String, Object>> resolutions = new ArrayList<>();
        List<Map<String, Object>> actionItems = new ArrayList<>();
        Set<String> seenTitles = new LinkedHashSet<>();
        for (TranscriptSegment segment : segments) {
            String text = nullToEmpty(segment.getText());
            String firstSentence = "";
            for (String sentence : splitSentences(text)) {
                if (firstSentence.isEmpty()) {
                    firstSentence = sentence;
                }
                String segmentId = segment.getId() == null ? "" : String.valueOf(segment.getId());
                if (RESOLUTION_PATTERN.matcher(sentence).find()
                        && resolutions.size() < MAX_RESOLUTIONS) {
                    resolutions.add(resolution(sentence, segmentId));
                }
                if (ACTION_PATTERN.matcher(sentence).find()
                        && actionItems.size() < MAX_ACTION_ITEMS) {
                    Map<String, Object> item = actionItem(sentence, segmentId, now);
                    String titleKey = String.valueOf(item.get("title")).toLowerCase(Locale.ROOT);
                    if (seenTitles.add(titleKey)) {
                        actionItems.add(item);
                    }
                }
            }
            if (!firstSentence.isEmpty() && keyPoints.size() < MAX_KEY_POINTS) {
                addKeyPoint(keyPoints, truncate(firstSentence, 120));
            }
        }
        if (keyPoints.isEmpty()) {
            addKeyPoint(keyPoints, truncate(nullToEmpty(segments.get(0).getText()), 120));
        }
        String summary = defaultSummary(meeting, segments.size(), keyPoints.size(),
                resolutions.size(), actionItems.size(), instruction);
        return new MeetingMinutesModelGenerator.Draft(summary, keyPoints, resolutions, actionItems, "");
    }

    private static String defaultSummary(Meeting meeting, int segmentCount, int keyPointCount,
                                         int resolutionCount, int actionItemCount, String instruction) {
        String summary = "本次会议围绕《" + nullToEmpty(meeting.getTitle()) + "》展开，共转写 "
                + segmentCount + " 段发言，形成 " + keyPointCount + " 条要点、"
                + resolutionCount + " 条决议、" + actionItemCount + " 项待办。";
        if (StringUtils.hasText(instruction)) {
            summary += "补充要求：" + truncate(instruction, 100);
        }
        return summary;
    }

    private void appendDeltas(Context context, long minutesId, String summary, List<String> keyPoints) {
        StringBuilder draft = new StringBuilder(summary);
        for (String point : keyPoints) {
            draft.append("\n· ").append(point);
        }
        String text = draft.toString();
        int seq = 1;
        for (int offset = 0; offset < text.length() && seq <= MAX_DELTA_EVENTS; offset += MAX_DELTA_CHUNK) {
            String chunk = text.substring(offset, Math.min(text.length(), offset + MAX_DELTA_CHUNK));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("taskId", String.valueOf(context.taskId()));
            data.put("messageId", String.valueOf(minutesId));
            data.put("delta", chunk);
            data.put("seq", seq);
            taskExecution.appendEvent(context.tenantId(), context.taskId(), "message.delta", data);
            seq++;
        }
    }

    private void markFailed(long meetingId, long tenantId, long minutesId, Exception e) {
        try {
            minuteMapper.resetGenerating(minutesId, tenantId);
            String code = e instanceof BizException be ? be.getErrorCode() : ErrorCode.INTERNAL_ERROR.getCode();
            String message = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 300);
            Map<String, Object> reason = new LinkedHashMap<>();
            reason.put("errorCode", code);
            reason.put("errorMessage", message);
            meetingMapper.updateStatus(meetingId, tenantId, "FAILED", objectMapper.writeValueAsString(reason));
        } catch (Exception ex) {
            log.warn("mark minutes generation failed error, minutesId={}", minutesId, ex);
        }
    }

    // ===================================================================== 规则抽取

    private static List<String> splitSentences(String text) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(text)) {
            return result;
        }
        for (String part : text.split("[。；;！!？?\\n]")) {
            String trimmed = part.trim();
            if (trimmed.length() >= 4) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private static void addKeyPoint(List<String> keyPoints, String point) {
        if (StringUtils.hasText(point) && !keyPoints.contains(point)) {
            keyPoints.add(point);
        }
    }

    private static Map<String, Object> resolution(String sentence, String segmentId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("resolutionId", "");
        item.put("content", truncate(sentence, 200));
        item.put("sourceSegmentId", segmentId);
        item.put("pendingConfirm", false);
        return item;
    }

    private Map<String, Object> actionItem(String sentence, String segmentId, LocalDateTime now) {
        String ownerName = extractOwner(sentence);
        OffsetDateTime due = parseDueTime(sentence, now);
        String title = truncate(cleanTitle(sentence), 60);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("actionItemId", "");
        item.put("title", title);
        item.put("description", truncate(sentence, 500));
        item.put("ownerId", "");
        item.put("ownerName", truncate(ownerName, 64));
        item.put("ownerPending", ownerName.isEmpty());
        item.put("dueTime", due == null ? "" : TimeFormat.gmt(due));
        item.put("duePending", due == null);
        item.put("priority", priorityOf(sentence));
        item.put("sourceSegmentId", segmentId);
        item.put("confirmed", false);
        return item;
    }

    private static String cleanTitle(String sentence) {
        String title = sentence.trim();
        title = title.replaceAll("^(?:请|需要|务必|记得|麻烦)\\s*", "");
        title = title.replaceAll("^(?:由|让|找)\\s*[\\u4e00-\\u9fa5A-Za-z0-9_]{1,20}\\s*(?:负责|跟进|处理|完成|推进|确认|准备|整理|提交|安排)\\s*[，,：:]?\\s*", "");
        title = title.replaceAll("^[，,：:、\\s]+", "");
        title = title.replaceAll("[，,。；;\\s]+$", "");
        return title.trim();
    }

    private static String extractOwner(String text) {
        Matcher by = OWNER_BY.matcher(text);
        if (by.find() && !OWNER_STOPWORDS.contains(by.group(1))) {
            return by.group(1);
        }
        Matcher at = OWNER_AT.matcher(text);
        if (at.find()) {
            return at.group(1);
        }
        Matcher lead = OWNER_LEAD.matcher(text.trim());
        if (lead.find() && !OWNER_STOPWORDS.contains(lead.group(1))) {
            return lead.group(1);
        }
        return "";
    }

    private static String priorityOf(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (URGENT_PATTERN.matcher(lower).find()) {
            return "URGENT";
        }
        if (HIGH_PATTERN.matcher(lower).find()) {
            return "HIGH";
        }
        return "MEDIUM";
    }

    // ===================================================================== 中文时间解析

    private OffsetDateTime parseDueTime(String text, LocalDateTime base) {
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
            try {
                return LocalDate.of(Integer.parseInt(abs.group(1)), Integer.parseInt(abs.group(2)),
                        Integer.parseInt(abs.group(3)));
            } catch (Exception ignored) {
                return null;
            }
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
        Matcher week = WEEK_DAY.matcher(text);
        if (week.find()) {
            String prefix = week.group(1);
            int target = switch (week.group(2)) {
                case "一" -> 0;
                case "二" -> 1;
                case "三" -> 2;
                case "四" -> 3;
                case "五" -> 4;
                case "六" -> 5;
                default -> 6;
            };
            LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1L);
            LocalDate date = monday.plusDays(target);
            if (prefix.startsWith("下")) {
                date = date.plusWeeks(1);
            } else if ((prefix.equals("周") || prefix.equals("星期")) && date.isBefore(today)) {
                date = date.plusWeeks(1);
            }
            return date;
        }
        return null;
    }

    private LocalTime parseTime(String text) {
        Matcher clock = CLOCK.matcher(text);
        if (!clock.find()) {
            return null;
        }
        String period = clock.group(1);
        int hour = parseInt(clock.group(2), 0);
        int minute = clock.group(4) == null || clock.group(4).isEmpty() ? 0 : parseInt(clock.group(4), 0);
        if (clock.group(3) != null) {
            minute = 30;
        }
        if (("下午".equals(period) || "傍晚".equals(period) || "晚上".equals(period)) && hour < 12) {
            hour += 12;
        }
        try {
            return LocalTime.of(hour, minute);
        } catch (Exception e) {
            return null;
        }
    }

    // ===================================================================== 辅助

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
