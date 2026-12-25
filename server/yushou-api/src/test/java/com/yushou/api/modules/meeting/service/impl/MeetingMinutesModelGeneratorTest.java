package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.model.entity.TranscriptSegment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 10.7 会议纪要模型生成单测：提示词拼装、JSON 解析与字段清洗、不可用降级返回 null。
 */
class MeetingMinutesModelGeneratorTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 19, 30, 0);

    private QwenService qwenService;
    private QwenProperties props;
    private ObjectMapper objectMapper;
    private MeetingMinutesModelGenerator generator;

    @BeforeEach
    void setUp() {
        qwenService = mock(QwenService.class);
        props = new QwenProperties();
        props.setApiKey("test-key");
        objectMapper = new ObjectMapper();
        generator = new MeetingMinutesModelGenerator(qwenService, props, objectMapper);
    }

    private static List<TranscriptSegment> segments() {
        TranscriptSegment first = new TranscriptSegment();
        first.setId(101L);
        first.setSpeakerName("说话人 1");
        first.setText("大家好，今天讨论新版本发布安排。");
        TranscriptSegment second = new TranscriptSegment();
        second.setId(102L);
        second.setSpeakerName("张三");
        second.setText("由李四负责整理发布清单，明天下午前提交。");
        return List.of(first, second);
    }

    private static QwenChatResult reply(String content) {
        return new QwenChatResult(content, "qwen-plus", "stop",
                QwenChatResult.TokenUsage.ZERO, 120L, false);
    }

    @Test
    void returnsNullAndSkipsModelWhenApiKeyMissing() {
        props.setApiKey("  ");

        MeetingMinutesModelGenerator.Draft draft = generator.generate("产品评审会", "", segments(), NOW);

        assertThat(draft).isNull();
        verifyNoInteractions(qwenService);
    }

    @Test
    void returnsNullWhenSegmentsEmpty() {
        assertThat(generator.generate("产品评审会", "", List.of(), NOW)).isNull();
        verifyNoInteractions(qwenService);
    }

    @Test
    void parsesValidModelReplyIntoSameShapeAsRules() {
        String content = "```json\n{\n"
                + "  \"summary\": \"会议围绕新版本发布展开，明确发布前需完成清单整理。\",\n"
                + "  \"keyPoints\": [\"新版本发布安排\", \"发布清单由李四整理\", \"新版本发布安排\"],\n"
                + "  \"resolutions\": [\n"
                + "    {\"content\": \"决定下周发布新版本\", \"sourceSegmentId\": \"102\"},\n"
                + "    {\"content\": \"决定下周发布新版本\", \"sourceSegmentId\": \"102\"},\n"
                + "    {\"content\": \"决议来源无效段落\", \"sourceSegmentId\": \"999\"},\n"
                + "    \"纯文本决议\"\n"
                + "  ],\n"
                + "  \"actionItems\": [\n"
                + "    {\"title\": \"整理发布清单\", \"description\": \"整理发布清单并在明天下午前提交\",\n"
                + "     \"ownerName\": \"李四\", \"dueTime\": \"2026-12-26 18:00:00\", \"priority\": \"high\",\n"
                + "     \"sourceSegmentId\": \"102\"},\n"
                + "    {\"title\": \"整理发布清单\", \"description\": \"重复待办\", \"ownerName\": \"王五\"},\n"
                + "    {\"description\": \"只有描述没有标题的待办\", \"dueTime\": \"2026-12-26T01:00:00Z\",\n"
                + "     \"priority\": \"紧急\", \"sourceSegmentId\": \"999\"},\n"
                + "    {\"title\": \"无负责人无截止\", \"ownerName\": \"\", \"dueTime\": \"明天\", \"priority\": \"未知\"}\n"
                + "  ]\n"
                + "}\n```";
        when(qwenService.chat(anyList())).thenReturn(reply(content));

        MeetingMinutesModelGenerator.Draft draft = generator.generate("产品评审会", "突出发布风险", segments(), NOW);

        assertThat(draft).isNotNull();
        assertThat(draft.model()).isEqualTo("qwen-plus");
        assertThat(draft.summary()).isEqualTo("会议围绕新版本发布展开，明确发布前需完成清单整理。");
        assertThat(draft.keyPoints()).containsExactly("新版本发布安排", "发布清单由李四整理");

        assertThat(draft.resolutions()).hasSize(3);
        assertThat(draft.resolutions().get(0)).containsEntry("content", "决定下周发布新版本")
                .containsEntry("sourceSegmentId", "102").containsEntry("pendingConfirm", false)
                .containsEntry("resolutionId", "");
        assertThat(draft.resolutions().get(1)).containsEntry("content", "决议来源无效段落")
                .containsEntry("sourceSegmentId", "");
        assertThat(draft.resolutions().get(2)).containsEntry("content", "纯文本决议")
                .containsEntry("sourceSegmentId", "");

        assertThat(draft.actionItems()).hasSize(3);
        Map<String, Object> first = draft.actionItems().get(0);
        assertThat(first).containsEntry("title", "整理发布清单").containsEntry("ownerName", "李四")
                .containsEntry("ownerPending", false).containsEntry("duePending", false)
                .containsEntry("dueTime", "2026-12-26 10:00:00").containsEntry("priority", "HIGH")
                .containsEntry("sourceSegmentId", "102").containsEntry("confirmed", false)
                .containsEntry("actionItemId", "").containsEntry("ownerId", "");
        Map<String, Object> second = draft.actionItems().get(1);
        assertThat(second).containsEntry("title", "只有描述没有标题的待办")
                .containsEntry("ownerName", "").containsEntry("ownerPending", true)
                .containsEntry("dueTime", "2026-12-26 01:00:00").containsEntry("duePending", false)
                .containsEntry("priority", "URGENT").containsEntry("sourceSegmentId", "");
        Map<String, Object> third = draft.actionItems().get(2);
        assertThat(third).containsEntry("title", "无负责人无截止").containsEntry("ownerPending", true)
                .containsEntry("dueTime", "").containsEntry("duePending", true)
                .containsEntry("priority", "MEDIUM");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, Object>>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(qwenService).chat(messagesCaptor.capture());
        List<Map<String, Object>> messages = messagesCaptor.getValue();
        assertThat(messages).hasSize(2);
        assertThat(String.valueOf(messages.get(0).get("content")))
                .contains("JSON").contains("sourceSegmentId")
                .contains("当前时间（Asia/Shanghai）：2026-12-25 19:30:00")
                .contains("会议标题：产品评审会")
                .contains("补充要求：突出发布风险");
        assertThat(String.valueOf(messages.get(1).get("content")))
                .contains("[101] 说话人 1：大家好，今天讨论新版本发布安排。")
                .contains("[102] 张三：由李四负责整理发布清单，明天下午前提交。");
    }

    @Test
    void capsModelOutputAtConfiguredLimits() {
        List<String> points = new ArrayList<>();
        List<Map<String, Object>> actions = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            points.add("要点" + i);
            actions.add(Map.of("title", "待办" + i, "description", "说明" + i));
        }
        try {
            String content = objectMapper.writeValueAsString(Map.of(
                    "summary", "摘要", "keyPoints", points,
                    "resolutions", List.of(), "actionItems", actions));
            when(qwenService.chat(anyList())).thenReturn(reply(content));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        MeetingMinutesModelGenerator.Draft draft = generator.generate("会议", "", segments(), NOW);

        assertThat(draft).isNotNull();
        assertThat(draft.keyPoints()).hasSize(5);
        assertThat(draft.actionItems()).hasSize(8);
        assertThat(draft.resolutions()).isEmpty();
    }

    @Test
    void returnsNullWhenReplyIsNotJsonObject() {
        when(qwenService.chat(anyList())).thenReturn(reply("抱歉，我无法生成会议纪要。"));

        assertThat(generator.generate("产品评审会", "", segments(), NOW)).isNull();
    }

    @Test
    void returnsNullWhenReplyHasNoKeyPoints() {
        when(qwenService.chat(anyList())).thenReturn(reply("{\"summary\":\"只有摘要\",\"keyPoints\":[]}"));

        assertThat(generator.generate("产品评审会", "", segments(), NOW)).isNull();
    }

    @Test
    void returnsNullWhenModelCallFails() {
        when(qwenService.chat(anyList())).thenThrow(new RuntimeException("qwen call failed"));

        assertThat(generator.generate("产品评审会", "", segments(), NOW)).isNull();
    }
}
