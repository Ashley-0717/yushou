package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskSceneHandler;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 10.7 生成会议纪要任务处理器（Step 6.3）单测：规则抽取、版本写入、message.delta 流式事件与失败回滚。
 */
class MeetingMinutesHandlerTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;
    private static final long MEETING_ID = 3001L;
    private static final long MINUTES_ID = 5001L;
    private static final long TRANSCRIPTION_ID = 4001L;
    private static final long TASK_ID = 9001L;
    private static final UserPrincipal ACTOR = new UserPrincipal("200", "100", "300", "林晓彤",
            "a@example.com", Set.of("EMPLOYEE"), Set.of(), 0);

    private MeetingMapper meetingMapper;
    private MeetingTranscriptionMapper transcriptionMapper;
    private TranscriptSegmentMapper segmentMapper;
    private MeetingMinuteMapper minuteMapper;
    private MeetingMinuteVersionMapper versionMapper;
    private TaskExecutionService taskExecution;
    private ObjectMapper objectMapper;
    private MeetingMinutesHandler handler;

    @BeforeEach
    void setUp() {
        meetingMapper = mock(MeetingMapper.class);
        transcriptionMapper = mock(MeetingTranscriptionMapper.class);
        segmentMapper = mock(TranscriptSegmentMapper.class);
        minuteMapper = mock(MeetingMinuteMapper.class);
        versionMapper = mock(MeetingMinuteVersionMapper.class);
        taskExecution = mock(TaskExecutionService.class);
        objectMapper = new ObjectMapper();
        handler = new MeetingMinutesHandler(meetingMapper, transcriptionMapper, segmentMapper,
                minuteMapper, versionMapper, taskExecution, objectMapper);
    }

    private TaskSceneHandler.Context context() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("operation", "GENERATE_MINUTES");
        input.put("meetingId", String.valueOf(MEETING_ID));
        input.put("minutesId", String.valueOf(MINUTES_ID));
        input.put("transcriptionId", String.valueOf(TRANSCRIPTION_ID));
        input.put("instruction", "突出发布风险");
        return new TaskSceneHandler.Context(TASK_ID, TENANT_ID, USER_ID, ACTOR, "MEETING_MINUTES", input);
    }

    private void stubBasics() {
        Meeting meeting = new Meeting();
        meeting.setId(MEETING_ID);
        meeting.setTenantId(TENANT_ID);
        meeting.setTitle("产品评审会");
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting);

        MeetingTranscription tr = new MeetingTranscription();
        tr.setId(TRANSCRIPTION_ID);
        tr.setTenantId(TENANT_ID);
        tr.setMeetingId(MEETING_ID);
        tr.setStatus("COMPLETED");
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(tr);

        MeetingMinute minute = new MeetingMinute();
        minute.setId(MINUTES_ID);
        minute.setTenantId(TENANT_ID);
        minute.setMeetingId(MEETING_ID);
        minute.setStatus("GENERATING");
        minute.setVersion(0);
        when(minuteMapper.selectMinuteById(TENANT_ID, MINUTES_ID)).thenReturn(minute);

        when(segmentMapper.selectByTranscription(TENANT_ID, TRANSCRIPTION_ID)).thenReturn(List.of(
                segment(101L, 1, "大家好，今天我们讨论产品评审会。"),
                segment(102L, 2, "会议决定下周发布新版本。请相关同学在会后跟进待办，明天下午前反馈结果。"),
                segment(103L, 3, "张三负责整理发布清单并尽快提交。")));
    }

    private static TranscriptSegment segment(long id, int seq, String text) {
        TranscriptSegment segment = new TranscriptSegment();
        segment.setId(id);
        segment.setTenantId(TENANT_ID);
        segment.setTranscriptionId(TRANSCRIPTION_ID);
        segment.setSeq(seq);
        segment.setSpeakerId("speaker_1");
        segment.setSpeakerName("说话人 1");
        segment.setText(text);
        return segment;
    }

    @Test
    void supportsOnlyGenerateMinutesOperationInMeetingScene() {
        assertThat(handler.supports("MEETING_MINUTES", Map.of("operation", "GENERATE_MINUTES"))).isTrue();
        assertThat(handler.supports("MEETING_MINUTES", Map.of("operation", "TRANSCRIPTION"))).isFalse();
        assertThat(handler.supports("KNOWLEDGE_QA", Map.of("operation", "GENERATE_MINUTES"))).isFalse();
    }

    @Test
    void handleGeneratesStructuredMinutesWritesVersionAndStreamsDeltas() throws Exception {
        stubBasics();
        when(minuteMapper.finishGeneration(eq(MINUTES_ID), eq(TENANT_ID), anyString(), anyString(),
                anyString(), anyString(), eq(0))).thenReturn(1);

        TaskSceneHandler.Result result = handler.handle(context());

        ArgumentCaptor<String> summaryCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> keyPointsCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> resolutionsCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> actionItemsCaptor = ArgumentCaptor.forClass(String.class);
        verify(minuteMapper).finishGeneration(eq(MINUTES_ID), eq(TENANT_ID), summaryCaptor.capture(),
                keyPointsCaptor.capture(), resolutionsCaptor.capture(), actionItemsCaptor.capture(), eq(0));

        String summary = summaryCaptor.getValue();
        assertThat(summary).contains("产品评审会").contains("补充要求：突出发布风险");

        List<String> keyPoints = objectMapper.readValue(keyPointsCaptor.getValue(), new TypeReference<>() {
        });
        assertThat(keyPoints).containsExactly("大家好，今天我们讨论产品评审会", "会议决定下周发布新版本",
                "张三负责整理发布清单并尽快提交");

        List<Map<String, Object>> resolutions = objectMapper.readValue(resolutionsCaptor.getValue(),
                new TypeReference<>() {
                });
        assertThat(resolutions).hasSize(1);
        assertThat(resolutions.get(0)).containsEntry("content", "会议决定下周发布新版本")
                .containsEntry("sourceSegmentId", "102")
                .containsEntry("pendingConfirm", false);

        List<Map<String, Object>> actionItems = objectMapper.readValue(actionItemsCaptor.getValue(),
                new TypeReference<>() {
                });
        assertThat(actionItems).hasSize(2);
        Map<String, Object> first = actionItems.get(0);
        assertThat(first).containsEntry("ownerName", "").containsEntry("ownerPending", true)
                .containsEntry("duePending", false).containsEntry("priority", "MEDIUM")
                .containsEntry("sourceSegmentId", "102").containsEntry("confirmed", false);
        assertThat(String.valueOf(first.get("dueTime"))).endsWith(" 15:59:59");
        Map<String, Object> second = actionItems.get(1);
        assertThat(second).containsEntry("ownerName", "张三").containsEntry("ownerPending", false)
                .containsEntry("duePending", true).containsEntry("priority", "HIGH");

        ArgumentCaptor<MeetingMinuteVersion> versionCaptor = ArgumentCaptor.forClass(MeetingMinuteVersion.class);
        verify(versionMapper).insertVersion(versionCaptor.capture());
        MeetingMinuteVersion version = versionCaptor.getValue();
        assertThat(version.getVersion()).isEqualTo(1);
        assertThat(version.getMinuteId()).isEqualTo(MINUTES_ID);
        assertThat(version.getMeetingId()).isEqualTo(MEETING_ID);
        assertThat(version.getChangeType()).isEqualTo("AI_GENERATED");
        assertThat(version.getCreatedBy()).isEqualTo(USER_ID);
        assertThat(version.getCreatedByName()).isEqualTo("林晓彤");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> deltaCaptor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution, org.mockito.Mockito.atLeastOnce()).appendEvent(eq(TENANT_ID), eq(TASK_ID),
                eq("message.delta"), deltaCaptor.capture());
        Map<String, Object> delta = deltaCaptor.getAllValues().get(0);
        assertThat(delta).containsEntry("taskId", "9001").containsEntry("messageId", "5001")
                .containsEntry("seq", 1);
        assertThat(String.valueOf(delta.get("delta"))).isNotBlank();

        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "MINUTES_READY", "{}");
        assertThat(result.summary()).isEqualTo(summary);
        assertThat(result.outputRefs())
                .containsEntry("meetingId", "3001")
                .containsEntry("minutesId", "5001")
                .containsEntry("version", 1)
                .containsEntry("keyPointCount", 3)
                .containsEntry("resolutionCount", 1)
                .containsEntry("actionItemCount", 2);
    }

    @Test
    void rejectsWhenTranscriptionIsNotCompleted() {
        stubBasics();
        MeetingTranscription tr = new MeetingTranscription();
        tr.setId(TRANSCRIPTION_ID);
        tr.setTenantId(TENANT_ID);
        tr.setMeetingId(MEETING_ID);
        tr.setStatus("PROCESSING");
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(tr);

        assertThatThrownBy(() -> handler.handle(context()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0430"));
    }

    @Test
    void versionConflictResetsGeneratingAndMarksMeetingFailed() {
        stubBasics();
        when(minuteMapper.finishGeneration(eq(MINUTES_ID), eq(TENANT_ID), anyString(), anyString(),
                anyString(), anyString(), eq(0))).thenReturn(0);

        assertThatThrownBy(() -> handler.handle(context()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0430"));

        verify(minuteMapper).resetGenerating(MINUTES_ID, TENANT_ID);
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
        verify(versionMapper, never()).insertVersion(any());
    }

    @Test
    void emptyTranscriptFailsTaskAndResetsMinute() {
        stubBasics();
        when(segmentMapper.selectByTranscription(TENANT_ID, TRANSCRIPTION_ID)).thenReturn(List.of());

        assertThatThrownBy(() -> handler.handle(context()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0430"));

        verify(minuteMapper).resetGenerating(MINUTES_ID, TENANT_ID);
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
        verify(minuteMapper, never()).finishGeneration(anyLong(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), anyInt());
    }
}
