package com.yushou.api.modules.schedule.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 11.1/11.2 日程自然语言解析：规则优先，规则无法确定的字段再交由 QwenService 混合补全。
 *
 * <p>解析口径：日期/时间/时长/提醒/地点按规则从原文提取；标题 = 去除日期时间、地点、提醒等片段后的剩余主题；
 * 规则未识别出标题或开始时间时调用模型（要求只回 JSON），模型失败/超时/非法输出静默降级为规则结果，
 * 不因模型不可用阻断草稿创建。返回值时间均为 GMT（UTC+0），时区只用于解释自然语言中的本地时间。</p>
 *
 * <p>日志只记录是否降级与字段缺失情况，不打印用户原文。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleTextParser {

    /** 模型约定的时间格式（与接口 GMT 格式同形，按请求 timeZone 解释） */
    private static final DateTimeFormatter DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 绝对日期：2026-12-30 / 2026/12/30 / 2026年12月30日 */
    private static final Pattern DATE_YMD =
            Pattern.compile("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})\\s*[日号]?");
    /** 月日：12月30日 / 12月30号 */
    private static final Pattern DATE_MD =
            Pattern.compile("(?<![\\d年])(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]");
    /** 相对日：今天/明天/后天/大后天 */
    private static final Pattern RELATIVE_DAY = Pattern.compile("(大后天|后天|明天|今天)");
    /** 星期：下周三 / 本周五 / 下下周一 / 周三 / 星期日 */
    private static final Pattern WEEKDAY =
            Pattern.compile("(下下|下|本|这)?\\s*(?:周|星期|礼拜)\\s*([一二三四五六日天1-7])");

    private static final String PERIOD_GROUP = "(上午|早上|早晨|中午|下午|傍晚|晚上|夜里|夜间|凌晨)?";
    private static final String HOUR_GROUP = "([0-9]{1,2}|十[一二]?|[一二两三四五六七八九])";
    private static final String MINUTE_GROUP =
            "([0-9]{1,2}|[一二三四五]?十[一二三四五]?|[一二三四五六七八九])";
    /** 冒号时间：14:30 / 下午 2:30 */
    private static final Pattern TIME_COLON =
            Pattern.compile(PERIOD_GROUP + "\\s*([0-9]{1,2})\\s*[:：]\\s*([0-9]{2})");
    /** 中文时间：下午两点 / 十一点半 / 9点15分 / 上午9点一刻 */
    private static final Pattern TIME_CN =
            Pattern.compile(PERIOD_GROUP + "\\s*" + HOUR_GROUP
                    + "\\s*[点时]\\s*(半|一刻|三刻|" + MINUTE_GROUP + "\\s*分?)?");
    /** 时长：1小时 / 两小时 / 一个半小时 / 30分钟 / 半小时 */
    private static final Pattern DURATION =
            Pattern.compile("(?:(\\d+(?:\\.\\d+)?)|([一二两三四五六七八九十]+))?\\s*个?\\s*(半)?\\s*(小时|钟头|分钟)");
    /** 提醒：提前 15 分钟 */
    private static final Pattern REMINDER =
            Pattern.compile("提前\\s*([0-9]{1,3}|[一二三四五六七八九十两]+)\\s*分钟");
    /** 会议室地点：会议室 A / 会议室301 */
    private static final Pattern LOCATION_ROOM =
            Pattern.compile("会议室\\s*[:：]?\\s*[A-Za-z0-9\\-]+");
    /** 显式地点：地点：xxx */
    private static final Pattern LOCATION_PLACE =
            Pattern.compile("(?:地点|位置)\\s*[:：]?\\s*([^\\s，,。；;]+)");

    /** 参与人强引导词（带“人/者”后缀，可直接跟名单）：参与人：张三 / 参会人 李四 / 参与者：王五 */
    private static final Pattern ATTENDEE_STRONG =
            Pattern.compile("(?:参与人|参会人|参加人|与会人|参与者)\\s*[:：]?\\s*");
    /** 参与人弱引导词（“参与/参会/参加”须冒号或空白分隔，避免“参与评审”误判）：参与：张三 / 参会 李四 */
    private static final Pattern ATTENDEE_WEAK =
            Pattern.compile("(?:参与|参会|参加)\\s*(?:[:：]\\s*|\\s+)");
    /** 动词引导（邀请/叫上/拉上 + 姓名）：邀请王五 / 叫上张三、李四 */
    private static final Pattern ATTENDEE_VERB =
            Pattern.compile("(?:邀请|叫上|拉上)\\s*[:：]?\\s*");
    /** 参与人名单分隔符：顿号/中英文逗号/斜杠/和/与/跟/及/以及 */
    private static final Pattern ATTENDEE_SEPARATOR =
            Pattern.compile("\\s*(?:[、,，/]|以及|和|与|跟|及)\\s*");
    /** 参与人名单终止标点（句子边界） */
    private static final String ATTENDEE_STOP_CHARS = "。；;！!？?\n\r";
    /** 动词/弱引导名单中若出现事件性词语，多为“邀请客户参加发布会”这类标题补语，不按参与人抽取 */
    private static final Pattern ATTENDEE_EVENT_WORDS =
            Pattern.compile("会议|开会|评审|讨论|培训|活动|发布|沟通|分享|答辩|面试|复盘|汇报|路演|团建|出差|值班");
    /** 参与人 token 上限（与 MAX_DRAFT_ATTENDEES 一致）与 token 长度上限 */
    private static final int MAX_ATTENDEE_TOKENS = 50;
    private static final int MAX_ATTENDEE_TOKEN_LENGTH = 30;
    /** 动词引导名单的总长度/词元数上限，超过视为普通文本 */
    private static final int MAX_VERB_ATTENDEE_SEGMENT_LENGTH = 60;
    private static final int MAX_VERB_ATTENDEE_TOKENS = 8;

    /** 标题前缀填充词（和产品部评审→产品部评审、开项目周会→项目周会、14:30-16:00 产品评审→产品评审） */
    private static final Pattern TITLE_FILLER = Pattern.compile(
            "^(?:(?:和|与|跟|同|约|在|去|到|至|开|召开|参加|举办|安排|组织|进行|讨论|请|帮我|麻烦|预约|订|一个|一场|一下)+|[-~—–\\s]+)");
    /** 纯填充无主题的片段 */
    private static final Set<String> GENERIC_TITLE_TOKENS = Set.of(
            "开会", "会议", "日程", "安排", "提醒", "通知", "一下", "吧", "呢", "啊", "会");
    private static final Pattern PUNCTUATION_SPLIT = Pattern.compile("[，,。；;！!？?\\n\\r]+");
    private static final int MAX_TITLE_LENGTH = 100;
    private static final int MAX_LOCATION_LENGTH = 200;
    private static final int MAX_TEXT_LENGTH = 500;
    private static final int MAX_REMINDER_MINUTES = 1440;

    private final QwenService qwenService;
    private final ObjectMapper objectMapper;

    /**
     * 解析自然语言为草稿字段；无法识别的字段返回 null/空列表，由调用方写入 missingFields。
     *
     * @param text 自然语言原文（≤500 字）
     * @param zone 请求时区（用于解释“下周三下午两点”等本地时间）
     * @param now  当前时刻（UTC）
     */
    public ParsedSchedule parse(String text, ZoneId zone, OffsetDateTime now) {
        if (!StringUtils.hasText(text) || zone == null || now == null) {
            return ParsedSchedule.empty();
        }
        String normalized = text.trim();
        if (normalized.length() > MAX_TEXT_LENGTH) {
            normalized = normalized.substring(0, MAX_TEXT_LENGTH);
        }
        ZonedDateTime nowLocal = now.atZoneSameInstant(zone);
        RuleResult rule = parseByRules(normalized, zone, nowLocal);
        boolean usedModel = false;
        if (!StringUtils.hasText(rule.title) || rule.startTime == null) {
            ModelResult model = parseByModel(normalized, zone, now);
            if (model != null) {
                if (!StringUtils.hasText(rule.title) && StringUtils.hasText(model.title())) {
                    rule.title = model.title();
                    usedModel = true;
                }
                if (rule.startTime == null && model.startTime() != null) {
                    rule.startTime = model.startTime();
                    usedModel = true;
                }
                if (rule.endTime == null && model.endTime() != null) {
                    rule.endTime = model.endTime();
                    usedModel = true;
                }
                if (!StringUtils.hasText(rule.location) && StringUtils.hasText(model.location())) {
                    rule.location = model.location();
                    usedModel = true;
                }
                if (rule.reminderMinutes.isEmpty() && !model.reminderMinutes().isEmpty()) {
                    rule.reminderMinutes = new ArrayList<>(model.reminderMinutes());
                    usedModel = true;
                }
                // 参与人只在规则未解析出时采用模型结果（规则优先）
                if (rule.attendeeTokens.isEmpty() && !model.attendees().isEmpty()) {
                    rule.attendeeTokens = new ArrayList<>(model.attendees());
                    usedModel = true;
                }
            }
        }
        return new ParsedSchedule(
                StringUtils.hasText(rule.title) ? truncate(rule.title, MAX_TITLE_LENGTH) : null,
                rule.startTime,
                rule.endTime,
                StringUtils.hasText(rule.location) ? truncate(rule.location, MAX_LOCATION_LENGTH) : null,
                rule.reminderMinutes,
                usedModel,
                rule.attendeeTokens);
    }

    // =====================================================================
    // 规则解析
    // =====================================================================

    private RuleResult parseByRules(String text, ZoneId zone, ZonedDateTime nowLocal) {
        RuleResult result = new RuleResult();
        List<Span> removals = new ArrayList<>();

        // 1) 日期：绝对日期 > 月日 > 相对日 > 星期
        LocalDate baseDate = nowLocal.toLocalDate();
        LocalDate parsedDate = null;
        Matcher ymd = DATE_YMD.matcher(text);
        if (ymd.find()) {
            parsedDate = safeDate(parseInt(ymd.group(1)), parseInt(ymd.group(2)), parseInt(ymd.group(3)));
            removals.add(new Span(ymd.start(), ymd.end()));
        }
        if (parsedDate == null) {
            Matcher md = DATE_MD.matcher(text);
            if (md.find()) {
                int month = parseInt(md.group(1));
                int day = parseInt(md.group(2));
                LocalDate candidate = safeDate(baseDate.getYear(), month, day);
                if (candidate != null && candidate.isBefore(baseDate)) {
                    candidate = safeDate(baseDate.getYear() + 1, month, day);
                }
                parsedDate = candidate;
                removals.add(new Span(md.start(), md.end()));
            }
        }
        if (parsedDate == null) {
            Matcher rel = RELATIVE_DAY.matcher(text);
            if (rel.find()) {
                int offset = switch (rel.group(1)) {
                    case "今天" -> 0;
                    case "明天" -> 1;
                    case "后天" -> 2;
                    default -> 3;
                };
                parsedDate = baseDate.plusDays(offset);
                removals.add(new Span(rel.start(), rel.end()));
            }
        }
        if (parsedDate == null) {
            Matcher week = WEEKDAY.matcher(text);
            if (week.find()) {
                String prefix = week.group(1);
                int dowIndex = parseWeekdayIndex(week.group(2));
                if (dowIndex >= 0) {
                    DayOfWeek dow = DayOfWeek.of(dowIndex);
                    LocalDate mondayThisWeek = baseDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                    if (prefix == null) {
                        parsedDate = baseDate.with(TemporalAdjusters.nextOrSame(dow));
                    } else if ("下".equals(prefix)) {
                        parsedDate = mondayThisWeek.plusWeeks(1).plusDays(dowIndex - 1L);
                    } else if ("下下".equals(prefix)) {
                        parsedDate = mondayThisWeek.plusWeeks(2).plusDays(dowIndex - 1L);
                    } else {
                        // 本周/这周：按当周计算（可能早于今天，由调用方按原文接受）
                        parsedDate = mondayThisWeek.plusDays(dowIndex - 1L);
                    }
                    removals.add(new Span(week.start(), week.end()));
                }
            }
        }

        // 2) 提醒（先识别，避免“提前 15 分钟”被时长规则误当成时长）
        List<Span> reminderSpans = new ArrayList<>();
        Matcher reminder = REMINDER.matcher(text);
        while (reminder.find()) {
            int minutes = parseNumber(reminder.group(1));
            if (minutes >= 0 && minutes <= MAX_REMINDER_MINUTES
                    && !result.reminderMinutes.contains(minutes)) {
                result.reminderMinutes.add(minutes);
            }
            Span span = new Span(reminder.start(), reminder.end());
            reminderSpans.add(span);
            removals.add(span);
        }

        // 3) 时间点（冒号时间与中文时间合并按出现顺序排序，重叠取先出现的）
        List<TimeToken> times = extractTimes(text);
        for (TimeToken token : times) {
            removals.add(new Span(token.start(), token.end()));
        }

        // 4) 时长（跳过与提醒重叠的片段；仅在未给出两个时间点时用于推算结束时间）
        Integer durationMinutes = null;
        Matcher durationMatcher = DURATION.matcher(text);
        while (durationMatcher.find()) {
            if (overlapsAny(durationMatcher.start(), durationMatcher.end(), reminderSpans)) {
                continue;
            }
            Integer parsed = parseDurationMinutes(durationMatcher);
            if (parsed != null) {
                durationMinutes = parsed;
                removals.add(new Span(durationMatcher.start(), durationMatcher.end()));
                break;
            }
        }

        // 5) 地点
        Matcher room = LOCATION_ROOM.matcher(text);
        if (room.find()) {
            result.location = room.group().trim();
            removals.add(new Span(room.start(), room.end()));
        } else {
            Matcher place = LOCATION_PLACE.matcher(text);
            if (place.find()) {
                result.location = place.group(1).trim();
                removals.add(new Span(place.start(), place.end()));
            }
        }

        // 5.5) 参与人：显式引导词后的名单（姓名/邮箱/userId），整段移出标题；边界为已识别片段与句末标点
        extractAttendees(text, removals, result);

        // 6) 计算本地日期时间 → 转 GMT
        LocalTime startLocalTime = times.isEmpty() ? null : timeOf(times.get(0));
        LocalTime endLocalTime = times.size() < 2 ? null : timeOf(times.get(1));
        if (startLocalTime != null) {
            LocalDate date = parsedDate;
            if (date == null) {
                // 仅给时间：取今天/明天中最近的未来时刻
                LocalDateTime candidate = LocalDateTime.of(baseDate, startLocalTime);
                date = candidate.isAfter(nowLocal.toLocalDateTime()) ? baseDate : baseDate.plusDays(1);
            }
            LocalDateTime startLocal = LocalDateTime.of(date, startLocalTime);
            if (endLocalTime != null) {
                // “下午两点到三点”：结束时间未写时段且早于开始时间时，沿用开始的下午/晚上时段
                TimeToken first = times.get(0);
                TimeToken second = times.get(1);
                if (!second.hasPeriod && first.hasPeriod && first.hour >= 12
                        && second.hour < 12 && second.hour + 12 > first.hour) {
                    endLocalTime = endLocalTime.plusHours(12);
                }
                result.endTime = toUtc(LocalDateTime.of(date, endLocalTime), zone);
            } else if (durationMinutes != null) {
                result.endTime = toUtc(startLocal.plusMinutes(durationMinutes), zone);
            }
            result.startTime = toUtc(startLocal, zone);
        }

        // 7) 标题：去除已识别片段后的剩余主题
        result.title = extractTitle(text, removals);
        return result;
    }

    private static boolean overlapsAny(int start, int end, List<Span> spans) {
        for (Span span : spans) {
            if (start < span.end() && end > span.start()) {
                return true;
            }
        }
        return false;
    }

    private static LocalTime timeOf(TimeToken token) {
        return LocalTime.of(token.hour(), token.minute());
    }

    private List<TimeToken> extractTimes(String text) {
        List<TimeToken> candidates = new ArrayList<>();
        Matcher colon = TIME_COLON.matcher(text);
        while (colon.find()) {
            String period = colon.group(1);
            int hour = parseInt(colon.group(2));
            int minute = parseInt(colon.group(3));
            TimeToken token = buildTimeToken(colon.start(), colon.end(), period, hour, minute);
            if (token != null) {
                candidates.add(token);
            }
        }
        Matcher cn = TIME_CN.matcher(text);
        while (cn.find()) {
            String period = cn.group(1);
            int hour = parseNumber(cn.group(2));
            int minute = parseMinuteSuffix(cn.group(3));
            TimeToken token = buildTimeToken(cn.start(), cn.end(), period, hour, minute);
            if (token != null) {
                candidates.add(token);
            }
        }
        candidates.sort(Comparator.comparingInt(TimeToken::start).thenComparingInt(TimeToken::end));
        List<TimeToken> result = new ArrayList<>();
        int lastEnd = -1;
        for (TimeToken token : candidates) {
            if (token.start() < lastEnd) {
                continue;
            }
            result.add(token);
            lastEnd = token.end();
        }
        return result;
    }

    private static TimeToken buildTimeToken(int start, int end, String period, int rawHour, int minute) {
        if (rawHour < 0 || rawHour > 23 || minute < 0 || minute > 59) {
            return null;
        }
        int hour = rawHour;
        if (period != null) {
            switch (period) {
                case "下午", "傍晚", "晚上", "夜里", "夜间" -> {
                    if (hour >= 1 && hour <= 11) {
                        hour += 12;
                    }
                }
                case "中午" -> {
                    if (hour >= 1 && hour <= 5) {
                        hour += 12;
                    }
                }
                case "凌晨" -> {
                    if (hour == 12) {
                        hour = 0;
                    }
                }
                default -> {
                    // 上午/早上/早晨：保持原小时
                }
            }
        }
        return new TimeToken(start, end, hour, minute, period != null);
    }

    private static int parseMinuteSuffix(String suffix) {
        if (!StringUtils.hasText(suffix)) {
            return 0;
        }
        return switch (suffix.trim()) {
            case "半" -> 30;
            case "一刻" -> 15;
            case "三刻" -> 45;
            default -> {
                String digits = suffix.replace("分", "").trim();
                int value = parseNumber(digits);
                yield value < 0 || value > 59 ? 0 : value;
            }
        };
    }

    private static Integer parseDurationMinutes(Matcher matcher) {
        String numberGroup = matcher.group(1);
        String chineseGroup = matcher.group(2);
        boolean half = matcher.group(3) != null;
        String unit = matcher.group(4);
        double amount;
        if (numberGroup != null) {
            try {
                amount = Double.parseDouble(numberGroup);
            } catch (NumberFormatException e) {
                return null;
            }
        } else if (chineseGroup != null) {
            int parsed = parseNumber(chineseGroup);
            if (parsed < 0) {
                return null;
            }
            amount = parsed;
        } else if (half) {
            // “半小时”：无数字只有“半”
            amount = 0;
        } else {
            return null;
        }
        if (half) {
            amount += 0.5;
        }
        double minutes = "分钟".equals(unit) ? amount : amount * 60d;
        int rounded = (int) Math.round(minutes);
        return rounded > 0 ? rounded : null;
    }

    /**
     * 抽取参与人片段：引导词（参与人/参会人/参加人/与会人/参与者、参与/参会/参加+冒号或空白、邀请/叫上/拉上）
     * 后的名单，名单由顿号/逗号/斜杠/和/与/跟/及/以及 分隔，到下一个已识别片段（日期/时间/地点/提醒/时长）
     * 或句末标点为止；名单内每个词元原样保留为 token（不推断拆分），并把整段加入 removals 以免混入标题。
     *
     * <p>不做泛化词解析（“全员/大家/所有人”按未匹配 token 原样保留）。动词/弱引导若名单像标题补语
     * （含事件性词语、过长、词元过多）则整段放弃，避免“邀请客户参加发布会”被误当参与人。</p>
     */
    private static void extractAttendees(String text, List<Span> removals, RuleResult result) {
        List<Guide> guides = new ArrayList<>();
        Matcher strong = ATTENDEE_STRONG.matcher(text);
        while (strong.find()) {
            guides.add(new Guide(strong.start(), strong.end(), GuideKind.STRONG));
        }
        Matcher weak = ATTENDEE_WEAK.matcher(text);
        while (weak.find()) {
            guides.add(new Guide(weak.start(), weak.end(), GuideKind.WEAK));
        }
        Matcher verb = ATTENDEE_VERB.matcher(text);
        while (verb.find()) {
            guides.add(new Guide(verb.start(), verb.end(), GuideKind.VERB));
        }
        if (guides.isEmpty()) {
            return;
        }
        // 长引导优先（同起点时 end 大者先），按出现顺序处理
        guides.sort(Comparator.comparingInt(Guide::start).thenComparing(Comparator.comparingInt(Guide::end).reversed()));
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        int acceptedEnd = -1;
        for (Guide guide : guides) {
            if (guide.start() < acceptedEnd) {
                continue;
            }
            if (overlapsAny(guide.start(), guide.end(), removals)) {
                continue;
            }
            int limit = text.length();
            for (Span span : removals) {
                if (span.start() > guide.end() && span.start() < limit) {
                    limit = span.start();
                }
            }
            for (Guide other : guides) {
                if (other.start() > guide.end() && other.start() < limit) {
                    limit = other.start();
                }
            }
            for (int i = guide.end(); i < limit; i++) {
                if (ATTENDEE_STOP_CHARS.indexOf(text.charAt(i)) >= 0) {
                    limit = i;
                    break;
                }
            }
            String segment = text.substring(guide.end(), limit);
            if (!StringUtils.hasText(segment)) {
                continue;
            }
            if (guide.kind() == GuideKind.VERB) {
                // 动词引导：名单到第一个空白为止，再校验是否像名单而非标题补语
                int ws = firstWhitespaceIndex(segment);
                if (ws >= 0) {
                    segment = segment.substring(0, ws);
                    limit = guide.end() + ws;
                }
                String trimmed = segment.trim();
                if (trimmed.isEmpty() || trimmed.length() > MAX_VERB_ATTENDEE_SEGMENT_LENGTH
                        || ATTENDEE_EVENT_WORDS.matcher(trimmed).find()) {
                    continue;
                }
            } else if (guide.kind() == GuideKind.WEAK) {
                if (ATTENDEE_EVENT_WORDS.matcher(segment.trim()).find()) {
                    continue;
                }
            }
            List<String> tokens = new ArrayList<>();
            for (String raw : ATTENDEE_SEPARATOR.split(segment)) {
                String token = raw.trim();
                if (token.isEmpty() || token.length() > MAX_ATTENDEE_TOKEN_LENGTH) {
                    continue;
                }
                tokens.add(token);
            }
            if (tokens.isEmpty() || (guide.kind() == GuideKind.VERB && tokens.size() > MAX_VERB_ATTENDEE_TOKENS)) {
                continue;
            }
            removals.add(new Span(guide.start(), limit));
            acceptedEnd = Math.max(acceptedEnd, limit);
            for (String token : tokens) {
                if (result.attendeeTokens.size() >= MAX_ATTENDEE_TOKENS) {
                    break;
                }
                if (seen.add(token)) {
                    result.attendeeTokens.add(token);
                }
            }
        }
    }

    private static int firstWhitespaceIndex(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static String extractTitle(String text, List<Span> removals) {
        boolean[] removed = new boolean[text.length()];
        for (Span span : removals) {
            int from = Math.max(0, Math.min(span.start(), text.length()));
            int to = Math.max(from, Math.min(span.end(), text.length()));
            for (int i = from; i < to; i++) {
                removed[i] = true;
            }
        }
        StringBuilder remaining = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (!removed[i]) {
                remaining.append(text.charAt(i));
            }
        }
        List<String> tokens = new ArrayList<>();
        for (String raw : PUNCTUATION_SPLIT.split(remaining.toString())) {
            String token = raw.trim();
            if (token.isEmpty()) {
                continue;
            }
            token = TITLE_FILLER.matcher(token).replaceFirst("").trim();
            if (token.isEmpty() || GENERIC_TITLE_TOKENS.contains(token)) {
                continue;
            }
            tokens.add(token);
        }
        if (tokens.isEmpty()) {
            return null;
        }
        String title = String.join("，", tokens).trim();
        return title.isEmpty() ? null : title;
    }

    // =====================================================================
    // 模型补全（规则缺标题或开始时间时）
    // =====================================================================

    private ModelResult parseByModel(String text, ZoneId zone, OffsetDateTime now) {
        if (qwenService == null) {
            return null;
        }
        String nowLocal = now.atZoneSameInstant(zone).format(DATE_TIME_FMT);
        String systemPrompt = "你是日程解析助手。请从用户的日程描述中提取字段，只输出一个 JSON 对象，不要输出解释或 Markdown。"
                + "字段：title（去掉日期、时间、地点、提醒、参与人后的日程主题，无法判断用空串）、"
                + "startTime（格式 yyyy-MM-dd HH:mm:ss，按给定时区）、endTime（同格式，无法判断用空串）、"
                + "location（地点，没有用空串）、reminderMinutes（提前提醒分钟整数数组）、"
                + "attendees（用户提到的参与人姓名或邮箱字符串数组，未提及用空数组）。"
                + "当前时间（时区 " + zone.getId() + "）：" + nowLocal;
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", text));
        QwenChatResult chatResult;
        try {
            chatResult = qwenService.chat(messages);
        } catch (Exception e) {
            log.warn("schedule text model parse unavailable, fallback to rules: {}", e.getMessage());
            return null;
        }
        if (chatResult == null || !StringUtils.hasText(chatResult.reply())) {
            return null;
        }
        JsonNode node = readJsonObject(chatResult.reply());
        if (node == null) {
            return null;
        }
        String title = textField(node, "title");
        String location = textField(node, "location");
        OffsetDateTime start = parseModelTime(textField(node, "startTime"), zone);
        OffsetDateTime end = parseModelTime(textField(node, "endTime"), zone);
        List<Integer> reminders = new ArrayList<>();
        JsonNode reminderNode = node.get("reminderMinutes");
        if (reminderNode != null && reminderNode.isArray()) {
            for (JsonNode item : reminderNode) {
                if (item != null && item.canConvertToInt()) {
                    int value = item.asInt();
                    if (value >= 0 && value <= MAX_REMINDER_MINUTES && !reminders.contains(value)) {
                        reminders.add(value);
                    }
                }
            }
        }
        List<String> attendees = new ArrayList<>();
        JsonNode attendeeNode = node.get("attendees");
        if (attendeeNode != null && attendeeNode.isArray()) {
            LinkedHashSet<String> seen = new LinkedHashSet<>();
            for (JsonNode item : attendeeNode) {
                if (item == null || !item.isTextual()) {
                    continue;
                }
                String token = item.asText().trim();
                if (token.isEmpty() || token.length() > MAX_ATTENDEE_TOKEN_LENGTH) {
                    continue;
                }
                if (seen.add(token) && attendees.size() < MAX_ATTENDEE_TOKENS) {
                    attendees.add(token);
                }
            }
        }
        return new ModelResult(StringUtils.hasText(title) ? truncate(title.trim(), MAX_TITLE_LENGTH) : null,
                start, end,
                StringUtils.hasText(location) ? truncate(location.trim(), MAX_LOCATION_LENGTH) : null,
                reminders, attendees);
    }

    private JsonNode readJsonObject(String reply) {
        String cleaned = reply.trim();
        int start = cleaned.indexOf('{');
        int end = cleaned.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(cleaned.substring(start, end + 1));
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            log.warn("schedule text model reply is not valid json: {}", e.getMessage());
            return null;
        }
    }

    private static String textField(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static OffsetDateTime parseModelTime(String raw, ZoneId zone) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            LocalDateTime local = LocalDateTime.parse(raw.trim(), DATE_TIME_FMT);
            return toUtc(local, zone);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    // =====================================================================
    // 基础工具
    // =====================================================================

    private static OffsetDateTime toUtc(LocalDateTime local, ZoneId zone) {
        return local.atZone(zone).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    private static LocalDate safeDate(int year, int month, int day) {
        try {
            return LocalDate.of(year, month, day);
        } catch (Exception e) {
            return null;
        }
    }

    private static int parseWeekdayIndex(String raw) {
        return switch (raw) {
            case "一", "1" -> 1;
            case "二", "2" -> 2;
            case "三", "3" -> 3;
            case "四", "4" -> 4;
            case "五", "5" -> 5;
            case "六", "6" -> 6;
            case "日", "天", "7" -> 7;
            default -> -1;
        };
    }

    private static int parseInt(String raw) {
        if (raw == null) {
            return -1;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 支持阿拉伯数字与 0~59 的中文数字（一/二/两/三…十/十一/二十三）。 */
    static int parseNumber(String raw) {
        if (raw == null) {
            return -1;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return -1;
        }
        if (s.chars().allMatch(Character::isDigit)) {
            return parseInt(s);
        }
        int tenIndex = s.indexOf('十');
        if (tenIndex < 0) {
            if (s.length() != 1) {
                return -1;
            }
            return chineseDigit(s.charAt(0));
        }
        int tens;
        if (tenIndex == 0) {
            tens = 1;
        } else if (tenIndex == 1) {
            tens = chineseDigit(s.charAt(0));
        } else {
            return -1;
        }
        int ones = 0;
        if (tenIndex < s.length() - 1) {
            if (s.length() != tenIndex + 2) {
                return -1;
            }
            ones = chineseDigit(s.charAt(tenIndex + 1));
        }
        if (tens < 0 || ones < 0) {
            return -1;
        }
        return tens * 10 + ones;
    }

    private static int chineseDigit(char c) {
        return switch (c) {
            case '零', '〇' -> 0;
            case '一' -> 1;
            case '二', '两' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> -1;
        };
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    // =====================================================================
    // 内部数据结构
    // =====================================================================

    /** 解析结果：时间为 GMT，未识别字段为 null/空列表；attendeeTokens 为原文中的参与人标识（保持顺序、去重）。 */
    public record ParsedSchedule(String title, OffsetDateTime startTime, OffsetDateTime endTime,
                                 String location, List<Integer> reminderMinutes, boolean usedModel,
                                 List<String> attendeeTokens) {

        /** 兼容旧调用（无参与人字段）。 */
        public ParsedSchedule(String title, OffsetDateTime startTime, OffsetDateTime endTime,
                              String location, List<Integer> reminderMinutes, boolean usedModel) {
            this(title, startTime, endTime, location, reminderMinutes, usedModel, List.of());
        }

        public static ParsedSchedule empty() {
            return new ParsedSchedule(null, null, null, null, List.of(), false, List.of());
        }
    }

    private record ModelResult(String title, OffsetDateTime startTime, OffsetDateTime endTime,
                               String location, List<Integer> reminderMinutes, List<String> attendees) {
    }

    private record Span(int start, int end) {
    }

    private enum GuideKind {
        STRONG, WEAK, VERB
    }

    /** 参与人引导词匹配片段：[start, end) 为引导词本身，名单从 end 开始。 */
    private record Guide(int start, int end, GuideKind kind) {
    }

    /** hour 为已按上/下午修正后的 24 小时制小时；hasPeriod 表示原文是否带时段词。 */
    private record TimeToken(int start, int end, int hour, int minute, boolean hasPeriod) {
    }

    private static final class RuleResult {
        private String title;
        private OffsetDateTime startTime;
        private OffsetDateTime endTime;
        private String location;
        private List<Integer> reminderMinutes = new ArrayList<>();
        private List<String> attendeeTokens = new ArrayList<>();
    }
}
