package com.yushou.api.modules.schedule.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.modules.support.ContractTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 11.1/11.2 日程自然语言解析单测：规则优先（日期/星期/中文与冒号时间/时长/提醒/地点/标题提取）、
 * 跨时区换算 GMT、规则缺字段时 QwenService 补全及模型失败/非法输出静默降级。
 */
class ScheduleTextParserTest {

    /** 2026-12-25 14:00:00（Asia/Shanghai），周五 */
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 25, 6, 0, 0, 0, ZoneOffset.UTC);
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private QwenService qwenService;
    private ScheduleTextParser parser;

    @BeforeEach
    void setUp() {
        qwenService = mock(QwenService.class);
        ObjectMapper objectMapper = ContractTestSupport.objectMapper();
        parser = new ScheduleTextParser(qwenService, objectMapper);
    }

    private static QwenChatResult reply(String text) {
        return new QwenChatResult(text, "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 12, false);
    }

    @Test
    void parse_fullNaturalLanguageSentence() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("产品部评审");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isNull();
        assertThat(parsed.location()).isEqualTo("会议室 A");
        assertThat(parsed.reminderMinutes()).containsExactly(15);
        assertThat(parsed.usedModel()).isFalse();
        verify(qwenService, never()).chat(anyList());
    }

    @Test
    void parse_relativeDayWithChinesePeriodAndEndTime() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("明天上午10点到11点半开周会", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("周会");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 26, 2, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 26, 3, 30, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.location()).isNull();
        assertThat(parsed.reminderMinutes()).isEmpty();
    }

    @Test
    void parse_todayColonTimesInheritAfternoonPeriod() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("今天下午2:30-4:00 项目评审", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("项目评审");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 25, 6, 30, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 25, 8, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void parse_explicitMonthDayWithChineseHours() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("12月31日 9点-10点 年度复盘", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("年度复盘");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 31, 1, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 31, 2, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void parse_durationComputesEndTime() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三下午两点和产品部评审一个半小时，会议室 A",
                SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("产品部评审");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 7, 30, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.location()).isEqualTo("会议室 A");
    }

    @Test
    void parse_usesRequestTimeZoneWhenConvertingToGmt() {
        ZoneId newYork = ZoneId.of("America/New_York");
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("12月30日下午2点评审", newYork, NOW);

        // 2026-12-30 14:00 EST (UTC-5) = 19:00 UTC
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 19, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.title()).isEqualTo("评审");
    }

    @Test
    void parse_modelFillsMissingStartAndEndWhenRulesOnlyRecognizeDateAndTitle() {
        when(qwenService.chat(anyList())).thenReturn(reply("""
                {"title":"不应覆盖规则标题","startTime":"2026-12-30 14:00:00","endTime":"2026-12-30 15:00:00",
                 "location":"线上","reminderMinutes":[15, 30, 15]}
                """));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三和产品部评审", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("产品部评审");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 6, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 7, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.location()).isEqualTo("线上");
        assertThat(parsed.reminderMinutes()).containsExactly(15, 30);
        assertThat(parsed.usedModel()).isTrue();
        verify(qwenService).chat(anyList());
    }

    @Test
    void parse_modelReplyWithMarkdownFenceIsAccepted() {
        when(qwenService.chat(anyList())).thenReturn(reply("""
                ```json
                {"title":"","startTime":"2026-12-30 09:00:00","endTime":"","location":"","reminderMinutes":[]}
                ```
                """));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三和产品部评审", SHANGHAI, NOW);

        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 30, 1, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isNull();
        assertThat(parsed.usedModel()).isTrue();
    }

    @Test
    void parse_modelThrowsDegradesToRuleResultSilently() {
        when(qwenService.chat(anyList())).thenThrow(new RuntimeException("model unavailable"));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三和产品部评审", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("产品部评审");
        assertThat(parsed.startTime()).isNull();
        assertThat(parsed.endTime()).isNull();
        assertThat(parsed.usedModel()).isFalse();
    }

    @Test
    void parse_modelInvalidJsonDegradesToRuleResult() {
        when(qwenService.chat(anyList())).thenReturn(reply("这不是 JSON，也没有花括号"));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三和产品部评审", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("产品部评审");
        assertThat(parsed.startTime()).isNull();
        assertThat(parsed.usedModel()).isFalse();
    }

    @Test
    void parse_blankTextOrNullContextReturnsEmpty() {
        assertThat(parser.parse("   ", SHANGHAI, NOW)).isEqualTo(ScheduleTextParser.ParsedSchedule.empty());
        assertThat(parser.parse("明天下午两点评审", null, NOW)).isEqualTo(ScheduleTextParser.ParsedSchedule.empty());
        assertThat(parser.parse("明天下午两点评审", SHANGHAI, null)).isEqualTo(ScheduleTextParser.ParsedSchedule.empty());
        verify(qwenService, never()).chat(anyList());
    }

    @Test
    void parseNumberSupportsArabicAndChineseUpTo59() {
        assertThat(ScheduleTextParser.parseNumber("15")).isEqualTo(15);
        assertThat(ScheduleTextParser.parseNumber("十")).isEqualTo(10);
        assertThat(ScheduleTextParser.parseNumber("十二")).isEqualTo(12);
        assertThat(ScheduleTextParser.parseNumber("二十三")).isEqualTo(23);
        assertThat(ScheduleTextParser.parseNumber("三十")).isEqualTo(30);
        assertThat(ScheduleTextParser.parseNumber("两")).isEqualTo(2);
        assertThat(ScheduleTextParser.parseNumber("abc")).isEqualTo(-1);
        assertThat(ScheduleTextParser.parseNumber(null)).isEqualTo(-1);
    }

    // =====================================================================
    // 11.1 自然语言参与人抽取
    // =====================================================================

    @Test
    void parse_attendeeAfterExplicitGuideIsExtractedAndRemovedFromTitle() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "下周五晚上八点到十点 新人欢迎会 参与人 Linda", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("新人欢迎会");
        assertThat(parsed.attendeeTokens()).containsExactly("Linda");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2027, 1, 1, 12, 0, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2027, 1, 1, 14, 0, 0, 0, ZoneOffset.UTC));
        verify(qwenService, never()).chat(anyList());
    }

    @Test
    void parse_attendeeListWithSeparators() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "明天上午10点周会 参会人：张三、李四、王五", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("周会");
        assertThat(parsed.attendeeTokens()).containsExactly("张三", "李四", "王五");
    }

    @Test
    void parse_verbGuideInviteExtractsName() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "下周三下午两点评审 邀请王五", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("评审");
        assertThat(parsed.attendeeTokens()).containsExactly("王五");
    }

    @Test
    void parse_attendeeEmailAndNameWithLocation() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "今天下午2:30-4:00 项目评审，地点：三楼，参与人：a@b.com 和 陈默", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("项目评审");
        assertThat(parsed.location()).isEqualTo("三楼");
        assertThat(parsed.attendeeTokens()).containsExactly("a@b.com", "陈默");
        assertThat(parsed.startTime()).isEqualTo(OffsetDateTime.of(2026, 12, 25, 6, 30, 0, 0, ZoneOffset.UTC));
        assertThat(parsed.endTime()).isEqualTo(OffsetDateTime.of(2026, 12, 25, 8, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    void parse_noAttendeeGuideDoesNotExtractAttendee() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse(
                "下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒", SHANGHAI, NOW);

        assertThat(parsed.attendeeTokens()).isEmpty();
        assertThat(parsed.title()).isEqualTo("产品部评审");
    }

    @Test
    void parse_weakGuideWithoutSeparatorDoesNotExtract() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("明天下午两点参与评审", SHANGHAI, NOW);

        assertThat(parsed.attendeeTokens()).isEmpty();
        assertThat(parsed.title()).isEqualTo("参与评审");
    }

    @Test
    void parse_verbGuideWithEventWordsIsNotAttendee() {
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("明天下午两点邀请客户参加产品评审", SHANGHAI, NOW);

        assertThat(parsed.attendeeTokens()).isEmpty();
        assertThat(parsed.title()).contains("邀请客户");
    }

    @Test
    void parse_modelAttendeesFillWhenRulesFoundNoAttendee() {
        when(qwenService.chat(anyList())).thenReturn(reply("""
                {"title":"","startTime":"2026-12-30 14:00:00","endTime":"","location":"","reminderMinutes":[],
                 "attendees":["王五","lisi@example.com","", "王五"]}
                """));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三和产品部评审", SHANGHAI, NOW);

        assertThat(parsed.attendeeTokens()).containsExactly("王五", "lisi@example.com");
        assertThat(parsed.usedModel()).isTrue();
    }

    @Test
    void parse_modelAttendeesIgnoredWhenRulesFoundAttendee() {
        when(qwenService.chat(anyList())).thenReturn(reply("""
                {"title":"","startTime":"2026-12-30 14:00:00","endTime":"","location":"","reminderMinutes":[],
                 "attendees":["李四"]}
                """));
        ScheduleTextParser.ParsedSchedule parsed = parser.parse("下周三评审 参与人 张三", SHANGHAI, NOW);

        assertThat(parsed.title()).isEqualTo("评审");
        assertThat(parsed.attendeeTokens()).containsExactly("张三");
        assertThat(parsed.usedModel()).isTrue();
    }

}
