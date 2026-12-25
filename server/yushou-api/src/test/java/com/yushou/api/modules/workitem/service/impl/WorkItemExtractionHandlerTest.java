package com.yushou.api.modules.workitem.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.task.service.TaskSceneHandler;
import com.yushou.mapper.ConversationMessageMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.MeetingMinuteMapper;
import com.yushou.model.entity.ConversationMessage;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.MeetingMinute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 12.4 提取待办场景处理器（Step 6.3）单测：来源路由、文本规则提取、结构化 actionItems 与时间解析。
 */
class WorkItemExtractionHandlerTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;
    private static final long TASK_ID = 9001L;
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter GMT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private DocumentMapper documentMapper;
    private MeetingMinuteMapper minuteMapper;
    private ConversationMessageMapper messageMapper;
    private ObjectMapper objectMapper;
    private WorkItemExtractionHandler handler;

    @BeforeEach
    void setUp() {
        documentMapper = mock(DocumentMapper.class);
        minuteMapper = mock(MeetingMinuteMapper.class);
        messageMapper = mock(ConversationMessageMapper.class);
        objectMapper = new ObjectMapper();
        handler = new WorkItemExtractionHandler(documentMapper, minuteMapper, messageMapper, objectMapper);
    }

    private TaskSceneHandler.Context context(String sourceType, String sourceId, String text) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("operation", "EXTRACT_WORK_ITEMS");
        input.put("sourceType", sourceType);
        if (sourceId != null) {
            input.put("sourceId", sourceId);
        }
        if (text != null) {
            input.put("text", text);
        }
        return new TaskSceneHandler.Context(TASK_ID, TENANT_ID, USER_ID, null, "TASK_COLLABORATION", input);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> items(TaskSceneHandler.Result result) {
        return (List<Map<String, Object>>) result.outputRefs().get("suggestedWorkItems");
    }

    @Test
    void supportsOnlyExtractWorkItemsInTaskCollaboration() {
        assertThat(handler.supports("TASK_COLLABORATION", Map.of("operation", "EXTRACT_WORK_ITEMS"))).isTrue();
        assertThat(handler.supports("TASK_COLLABORATION", Map.of("operation", "OTHER"))).isFalse();
        assertThat(handler.supports("KNOWLEDGE_QA", Map.of("operation", "EXTRACT_WORK_ITEMS"))).isFalse();
        assertThat(handler.supports("TASK_COLLABORATION", null)).isFalse();
    }

    @Test
    void extractsTodoFromTextWithOwnerDueTimeAndPriority() {
        String text = "1. 张三负责明天下午3点前提交方案\n2. 后天整理会议纪要，时间非常紧急\n3. 今天天气不错";
        TaskSceneHandler.Result result = handler.handle(context("TEXT", null, text));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(2);
        assertThat(result.outputRefs()).containsEntry("scene", "TASK_COLLABORATION")
                .containsEntry("operation", "EXTRACT_WORK_ITEMS")
                .containsEntry("sourceType", "TEXT");
        assertThat(result.summary()).contains("2 条候选待办");

        Map<String, Object> first = items.get(0);
        assertThat(first.get("title")).asString().contains("张三负责明天下午3点前提交方案");
        assertThat(first.get("ownerName")).isEqualTo("张三");
        assertThat(first.get("priority")).isEqualTo("MEDIUM");
        assertThat(first.get("pendingFields")).isEqualTo(List.of("ownerId"));
        // 明天 15:00（上海）= 明天 07:00 GMT
        LocalDate tomorrow = LocalDate.now(SHANGHAI).plusDays(1);
        assertThat(first.get("dueTime")).isEqualTo(tomorrow + " 07:00:00");

        Map<String, Object> second = items.get(1);
        assertThat(second.get("ownerName")).isEqualTo("");
        assertThat(second.get("priority")).isEqualTo("URGENT");
        assertThat(second.get("pendingFields")).isEqualTo(List.of("ownerId", "ownerName"));
        LocalDate dayAfter = LocalDate.now(SHANGHAI).plusDays(2);
        assertThat(second.get("dueTime")).isEqualTo(dayAfter + " 15:59:59");
    }

    @Test
    void extractsOwnerFromAtMentionAndUrgencyKeywords() {
        TaskSceneHandler.Result result = handler.handle(context("TEXT", null,
                "@李四 尽快跟进客户反馈；请王五负责本周五前完成验收文档"));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("ownerName")).isEqualTo("李四");
        assertThat(items.get(0).get("priority")).isEqualTo("HIGH");
        assertThat(items.get(1).get("ownerName")).isEqualTo("王五");
        assertThat(items.get(1).get("dueTime")).asString().isNotBlank();
    }

    @Test
    void ignoresQuestionLinesAndReturnsEmptyWhenNoTodo() {
        TaskSceneHandler.Result result = handler.handle(context("TEXT", null,
                "这个方案谁负责？\n会议纪要"));

        assertThat(items(result)).isEmpty();
        assertThat(result.summary()).contains("未从内容中识别到明确待办");
    }

    @Test
    void extractsStructuredActionItemsFromMeetingMinutes() throws Exception {
        MeetingMinute minute = new MeetingMinute();
        minute.setMeetingId(3001L);
        minute.setSummary("讨论了发布计划");
        minute.setKeyPoints(objectMapper.writeValueAsString(List.of("发布窗口定在周五")));
        minute.setResolutions("[]");
        minute.setActionItems(objectMapper.writeValueAsString(List.of(
                Map.of("title", "整理发布清单", "description", "按模块输出清单",
                        "ownerId", "5001", "ownerName", "赵六",
                        "dueTime", "2026-12-26 10:00:00", "priority", "high"),
                Map.of("title", "通知测试团队", "ownerName", "赵六"),
                "钱七负责完成回归测试")));
        when(minuteMapper.selectByMeeting(TENANT_ID, 3001L)).thenReturn(minute);

        TaskSceneHandler.Result result = handler.handle(context("MEETING_MINUTES", "3001", null));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(3);
        Map<String, Object> first = items.get(0);
        assertThat(first.get("title")).isEqualTo("整理发布清单");
        assertThat(first.get("description")).isEqualTo("按模块输出清单");
        assertThat(first.get("ownerId")).isEqualTo("5001");
        assertThat(first.get("ownerName")).isEqualTo("赵六");
        assertThat(first.get("dueTime")).isEqualTo("2026-12-26 02:00:00");
        assertThat(first.get("priority")).isEqualTo("HIGH");
        assertThat(first.get("pendingFields")).isEqualTo(List.of());

        Map<String, Object> second = items.get(1);
        assertThat(second.get("priority")).isEqualTo("MEDIUM");
        assertThat(second.get("pendingFields")).isEqualTo(List.of("ownerId", "dueTime"));

        assertThat(items.get(2).get("ownerName")).isEqualTo("钱七");
        assertThat(result.outputRefs()).containsEntry("sourceId", "3001");
    }

    @Test
    void extractsFromDocumentParseBlocks() throws Exception {
        Document document = new Document();
        document.setId(4001L);
        document.setName("需求文档");
        document.setParseStatus("PARSED");
        document.setParseBlocks(objectMapper.writeValueAsString(List.of(
                Map.of("text", "需求评审通过后由周八负责整理开发任务", "pageNo", 1),
                Map.of("text", "背景介绍：本季度重点是效率提升", "pageNo", 1))));
        when(documentMapper.selectActive(4001L, TENANT_ID)).thenReturn(document);

        TaskSceneHandler.Result result = handler.handle(context("DOCUMENT", "4001", null));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("ownerName")).isEqualTo("周八");
        assertThat(items.get(0).get("pendingFields")).isEqualTo(List.of("ownerId", "dueTime"));
    }

    @Test
    void extractsFromConversationMessage() {
        ConversationMessage message = new ConversationMessage();
        message.setId(5001L);
        message.setTenantId(TENANT_ID);
        message.setUserId(USER_ID);
        message.setContent("麻烦 @吴九 在周五前提交周报");
        when(messageMapper.selectById(5001L, TENANT_ID)).thenReturn(message);

        TaskSceneHandler.Result result = handler.handle(context("CONVERSATION_MESSAGE", "5001", null));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("ownerName")).isEqualTo("吴九");
        assertThat(items.get(0).get("dueTime")).asString().isNotBlank();
    }

    @Test
    void returnsEmptyWhenSourceMissingOrInvalidId() {
        when(documentMapper.selectActive(4002L, TENANT_ID)).thenReturn(null);
        when(minuteMapper.selectByMeeting(TENANT_ID, 3002L)).thenReturn(null);
        when(messageMapper.selectById(5002L, TENANT_ID)).thenReturn(null);

        assertThat(items(handler.handle(context("DOCUMENT", "4002", null)))).isEmpty();
        assertThat(items(handler.handle(context("MEETING_MINUTES", "3002", null)))).isEmpty();
        assertThat(items(handler.handle(context("CONVERSATION_MESSAGE", "5002", null)))).isEmpty();
        assertThat(items(handler.handle(context("DOCUMENT", "bad", null)))).isEmpty();
    }

    @Test
    void deduplicatesAndLimitsToTwentyItems() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            sb.append("第").append(i).append("项待办：跟进事项").append(i).append("并完成\n");
        }
        sb.append("第1项待办：跟进事项1并完成\n");

        List<Map<String, Object>> items = items(handler.handle(context("TEXT", null, sb.toString())));

        assertThat(items).hasSize(20);
        assertThat(items.get(0).get("title")).isEqualTo("第1项待办：跟进事项1并完成");
    }

    @Test
    void resolvesAbsoluteDatesAndClockFormats() {
        TaskSceneHandler.Result result = handler.handle(context("TEXT", null,
                "2027-01-05 18:30 前提交年度预算\n12月31日之前完成年度总结\n明天上午9点半开评审会"));

        List<Map<String, Object>> items = items(result);
        assertThat(items).hasSize(3);
        assertThat(items.get(0).get("dueTime")).isEqualTo("2027-01-05 10:30:00");
        assertThat(String.valueOf(items.get(1).get("dueTime"))).endsWith("-12-31 15:59:59");
        LocalDate tomorrow = LocalDate.now(SHANGHAI).plusDays(1);
        assertThat(items.get(2).get("dueTime")).isEqualTo(tomorrow + " 01:30:00");
    }

    @Test
    void verifyTimeFormattingRoundTrip() {
        // 确保测试时间基准与 TimeFormat.gmt 一致（GMT 字符串可直接用 GMT 解析）
        String gmt = LocalDateTime.of(2026, 12, 26, 7, 0, 0)
                .atZone(SHANGHAI).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC)
                .format(GMT_FMT);
        assertThat(gmt).isEqualTo("2026-12-25 23:00:00");
    }
}
