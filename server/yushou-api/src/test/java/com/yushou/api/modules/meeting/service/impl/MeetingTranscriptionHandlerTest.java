package com.yushou.api.modules.meeting.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.asr.QwenAsrClient;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Paragraph;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort.Transcript;
import com.yushou.api.storage.service.FileService;
import com.yushou.api.task.service.TaskSceneHandler;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.MeetingTranscriptionMapper;
import com.yushou.mapper.TranscriptSegmentMapper;
import com.yushou.model.entity.Meeting;
import com.yushou.model.entity.MeetingTranscription;
import com.yushou.model.entity.TranscriptSegment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 10.4 语音转写任务处理器（Step 6.3）单测：FEISHU_MINUTES 走 FeishuMinutesPort 落片段并回写状态、
 * UPLOAD 来源按既定决策 C0301 失败（不生成演示转写）、幂等与失败回滚。
 */
class MeetingTranscriptionHandlerTest {

    private static final long TENANT_ID = 100L;
    private static final long MEETING_ID = 3001L;
    private static final long TRANSCRIPTION_ID = 4001L;

    private MeetingMapper meetingMapper;
    private MeetingTranscriptionMapper transcriptionMapper;
    private TranscriptSegmentMapper segmentMapper;
    private ObjectMapper objectMapper;
    private FeishuMinutesPort feishuMinutesPort;
    private QwenAsrClient qwenAsrClient;
    private FileService fileService;
    private MeetingTranscriptionHandler handler;

    @BeforeEach
    void setUp() {
        meetingMapper = mock(MeetingMapper.class);
        transcriptionMapper = mock(MeetingTranscriptionMapper.class);
        segmentMapper = mock(TranscriptSegmentMapper.class);
        objectMapper = new ObjectMapper();
        feishuMinutesPort = mock(FeishuMinutesPort.class);
        qwenAsrClient = mock(QwenAsrClient.class);
        fileService = mock(FileService.class);
        handler = new MeetingTranscriptionHandler(meetingMapper, transcriptionMapper, segmentMapper,
                objectMapper, feishuMinutesPort, qwenAsrClient, fileService);
    }

    private TaskSceneHandler.Context context(String source) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("operation", "TRANSCRIPTION");
        input.put("meetingId", String.valueOf(MEETING_ID));
        input.put("transcriptionId", String.valueOf(TRANSCRIPTION_ID));
        input.put("source", source);
        input.put("language", "auto");
        input.put("hotWords", List.of("发布窗口", "验收标准"));
        return new TaskSceneHandler.Context(9001L, TENANT_ID, 200L, null, "MEETING_MINUTES", input);
    }

    private Meeting meeting() {
        Meeting meeting = new Meeting();
        meeting.setId(MEETING_ID);
        meeting.setTenantId(TENANT_ID);
        meeting.setTitle("产品评审会");
        meeting.setAgenda("讨论 Q1 发布计划");
        return meeting;
    }

    private MeetingTranscription transcription(String source, String status) {
        MeetingTranscription tr = new MeetingTranscription();
        tr.setId(TRANSCRIPTION_ID);
        tr.setTenantId(TENANT_ID);
        tr.setMeetingId(MEETING_ID);
        tr.setSource(source);
        tr.setLanguage("auto");
        tr.setStatus(status);
        return tr;
    }

    private MeetingTranscription transcriptionFromMinutes(String status, String token) {
        MeetingTranscription tr = transcription("FEISHU_MINUTES", status);
        tr.setMinutesToken(token);
        return tr;
    }

    @Test
    void supportsOnlyTranscriptionOperationInMeetingScene() {
        assertThat(handler.supports("MEETING_MINUTES", Map.of("operation", "TRANSCRIPTION"))).isTrue();
        assertThat(handler.supports("MEETING_MINUTES", Map.of("operation", "GENERATE_MINUTES"))).isFalse();
        assertThat(handler.supports("KNOWLEDGE_QA", Map.of("operation", "TRANSCRIPTION"))).isFalse();
        assertThat(handler.supports("MEETING_MINUTES", null)).isFalse();
    }

    @Test
    void uploadSourceTranscribesThroughAsrAndPersistsSegments() throws Exception {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        MeetingTranscription tr = transcription("UPLOAD", "PENDING");
        tr.setFileId(5001L);
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(tr);
        when(fileService.createTaskDownloadUrl(TENANT_ID, 5001L)).thenReturn("https://cdn.example.com/a.m4a");
        when(qwenAsrClient.transcribe(eq("https://cdn.example.com/a.m4a"), eq("auto"), anyList(), any()))
                .thenAnswer(invocation -> {
                    IntConsumer callback = invocation.getArgument(3);
                    callback.accept(30);
                    callback.accept(60);
                    return new QwenAsrClient.AsrTranscript("大家好。开始评审。", List.of(
                            new QwenAsrClient.AsrSentence(0L, 1500L, "大家好。", "0"),
                            new QwenAsrClient.AsrSentence(1500L, 3200L, "开始评审。", "1")), 3200L);
                });

        TaskSceneHandler.Result result = handler.handle(context("UPLOAD"));

        verify(qwenAsrClient).transcribe(eq("https://cdn.example.com/a.m4a"), eq("auto"), eq(List.of("发布窗口", "验收标准")), any());
        verify(transcriptionMapper).markProcessing(TRANSCRIPTION_ID, TENANT_ID, 10);
        verify(transcriptionMapper).markProcessing(TRANSCRIPTION_ID, TENANT_ID, 30);
        verify(transcriptionMapper).markProcessing(TRANSCRIPTION_ID, TENANT_ID, 60);
        ArgumentCaptor<TranscriptSegment> captor = ArgumentCaptor.forClass(TranscriptSegment.class);
        verify(segmentMapper, times(2)).insertSegment(captor.capture());
        List<TranscriptSegment> segments = captor.getAllValues();
        assertThat(segments).extracting(TranscriptSegment::getSeq).containsExactly(1, 2);
        assertThat(segments.get(0)).extracting(TranscriptSegment::getSpeakerId, TranscriptSegment::getSpeakerName,
                        TranscriptSegment::getStartMs, TranscriptSegment::getEndMs, TranscriptSegment::getText)
                .containsExactly("speaker_1", "说话人 1", 0L, 1500L, "大家好。");
        assertThat(segments.get(1)).extracting(TranscriptSegment::getSpeakerId, TranscriptSegment::getSpeakerName,
                        TranscriptSegment::getStartMs, TranscriptSegment::getEndMs, TranscriptSegment::getText)
                .containsExactly("speaker_2", "说话人 2", 1500L, 3200L, "开始评审。");
        ArgumentCaptor<String> speakersCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptionMapper).markCompleted(eq(TRANSCRIPTION_ID), eq(TENANT_ID), eq("zh"),
                eq(3200L), speakersCaptor.capture());
        assertThat(speakersCaptor.getValue()).contains("说话人 1").contains("说话人 2");
        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "TRANSCRIBED", "{}");
        assertThat(result.summary()).contains("录音上传");
        assertThat(result.outputRefs()).containsEntry("segmentCount", 2).containsEntry("durationMs", 3200L);
        verify(feishuMinutesPort, never()).getTranscript(anyString());
    }

    @Test
    void uploadSourceAsrFailureMarksFailedWithC0301() throws Exception {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        MeetingTranscription tr = transcription("UPLOAD", "PENDING");
        tr.setFileId(5001L);
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(tr);
        when(fileService.createTaskDownloadUrl(TENANT_ID, 5001L)).thenReturn("https://cdn.example.com/a.m4a");
        when(qwenAsrClient.transcribe(anyString(), anyString(), anyList(), any()))
                .thenThrow(new BizException(ErrorCode.ASR_FAILED, "dashscope asr task FAILED: audio decode error"));

        assertThatThrownBy(() -> handler.handle(context("UPLOAD")))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ASR_FAILED.getCode());
                    assertThat(e.getUserTip()).isEqualTo(ErrorCode.ASR_FAILED.getUserTip());
                });

        verify(segmentMapper, never()).insertSegment(any());
        verify(transcriptionMapper, never()).markCompleted(anyLong(), anyLong(), anyString(), anyLong(), anyString());
        ArgumentCaptor<String> failedCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptionMapper).markFailed(eq(TRANSCRIPTION_ID), eq(TENANT_ID), failedCaptor.capture());
        JsonNode failed = objectMapper.readTree(failedCaptor.getValue());
        assertThat(failed.path("errorCode").asText()).isEqualTo("C0301");
        assertThat(failed.path("errorMessage").asText().toLowerCase()).contains("asr").contains("audio decode error");
        assertThat(failed.path("userTip").asText()).isEqualTo(ErrorCode.ASR_FAILED.getUserTip());
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
    }

    @Test
    void completedTranscriptionIsIdempotent() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        MeetingTranscription tr = transcriptionFromMinutes("COMPLETED", "mt_done");
        tr.setDurationMs(60000L);
        tr.setLanguage("zh");
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(tr);
        when(segmentMapper.selectByTranscription(TENANT_ID, TRANSCRIPTION_ID)).thenReturn(List.of(
                new TranscriptSegment(), new TranscriptSegment()));

        TaskSceneHandler.Result result = handler.handle(context("FEISHU_MINUTES"));

        verify(transcriptionMapper, never()).markProcessing(anyLong(), anyLong(), org.mockito.ArgumentMatchers.anyInt());
        verify(segmentMapper, never()).insertSegment(any());
        verify(transcriptionMapper, never()).markCompleted(anyLong(), anyLong(), anyString(), anyLong(), anyString());
        verify(meetingMapper, never()).updateStatus(anyLong(), anyLong(), anyString(), anyString());
        verify(feishuMinutesPort, never()).getTranscript(anyString());
        assertThat(result.outputRefs()).containsEntry("segmentCount", 2);
        assertThat(result.summary()).contains("共 2 段");
    }

    @Test
    void feishuMinutesSourceReadsTranscriptThroughPortAndMapsParagraphs() throws Exception {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID))
                .thenReturn(transcriptionFromMinutes("PENDING", "mt_123"));
        when(feishuMinutesPort.getTranscript("mt_123")).thenReturn(new Transcript("tr_1", "zh", 90000L, List.of(
                new Paragraph("张三", 0L, 30000L, "先同步发布计划"),
                new Paragraph("李四", 30000L, 60000L, "确认验收标准"),
                new Paragraph("张三", 60000L, 90000L, "  "))));

        TaskSceneHandler.Result result = handler.handle(context("FEISHU_MINUTES"));

        verify(feishuMinutesPort).getTranscript("mt_123");
        ArgumentCaptor<TranscriptSegment> captor = ArgumentCaptor.forClass(TranscriptSegment.class);
        verify(segmentMapper, times(2)).insertSegment(captor.capture());
        List<TranscriptSegment> segments = captor.getAllValues();
        assertThat(segments).extracting(TranscriptSegment::getSeq).containsExactly(1, 2);
        assertThat(segments.get(0)).extracting(TranscriptSegment::getSpeakerId, TranscriptSegment::getSpeakerName,
                        TranscriptSegment::getStartMs, TranscriptSegment::getEndMs, TranscriptSegment::getText)
                .containsExactly("speaker_1", "张三", 0L, 30000L, "先同步发布计划");
        assertThat(segments.get(1)).extracting(TranscriptSegment::getSpeakerId, TranscriptSegment::getSpeakerName,
                        TranscriptSegment::getStartMs, TranscriptSegment::getEndMs, TranscriptSegment::getText)
                .containsExactly("speaker_2", "李四", 30000L, 60000L, "确认验收标准");

        ArgumentCaptor<String> speakersCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptionMapper).markCompleted(eq(TRANSCRIPTION_ID), eq(TENANT_ID), eq("zh"),
                eq(90000L), speakersCaptor.capture());
        assertThat(speakersCaptor.getValue()).contains("张三").contains("李四");
        verify(meetingMapper).updateStatus(MEETING_ID, TENANT_ID, "TRANSCRIBED", "{}");
        assertThat(result.summary()).contains("飞书妙记").doesNotContain("本地演示");
        assertThat(result.outputRefs())
                .containsEntry("meetingId", "3001")
                .containsEntry("transcriptionId", "4001")
                .containsEntry("segmentCount", 2)
                .containsEntry("durationMs", 90000L)
                .containsEntry("language", "zh");
    }

    @Test
    void feishuMinutesMissingTokenFailsWithA0402() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID))
                .thenReturn(transcriptionFromMinutes("PENDING", "  "));

        assertThatThrownBy(() -> handler.handle(context("FEISHU_MINUTES")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID.getCode()));

        verify(feishuMinutesPort, never()).getTranscript(anyString());
        verify(segmentMapper, never()).insertSegment(any());
        verify(transcriptionMapper).markFailed(eq(TRANSCRIPTION_ID), eq(TENANT_ID), anyString());
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
    }

    @Test
    void feishuMinutesFailureMarksFailedAndDoesNotFallBackToDemoText() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID))
                .thenReturn(transcriptionFromMinutes("PENDING", "mt_bad"));
        when(feishuMinutesPort.getTranscript("mt_bad"))
                .thenThrow(new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api error: GET transcript"));

        assertThatThrownBy(() -> handler.handle(context("FEISHU_MINUTES")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode()));

        verify(segmentMapper, never()).insertSegment(any());
        verify(transcriptionMapper, never()).markCompleted(anyLong(), anyLong(), anyString(), anyLong(), anyString());
        verify(transcriptionMapper).markFailed(eq(TRANSCRIPTION_ID), eq(TENANT_ID), anyString());
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
    }

    @Test
    void feishuMinutesEmptyTranscriptFailsInsteadOfFakingSuccess() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID))
                .thenReturn(transcriptionFromMinutes("PENDING", "mt_empty"));
        when(feishuMinutesPort.getTranscript("mt_empty"))
                .thenReturn(new Transcript("tr_empty", "zh", 0L, List.of()));

        assertThatThrownBy(() -> handler.handle(context("FEISHU_MINUTES")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode()));

        verify(segmentMapper, never()).insertSegment(any());
        verify(transcriptionMapper).markFailed(eq(TRANSCRIPTION_ID), eq(TENANT_ID), anyString());
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
    }

    @Test
    void failureWhilePersistingSegmentsMarksTranscriptionFailedAndMeetingFailed() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID))
                .thenReturn(transcriptionFromMinutes("PENDING", "mt_123"));
        when(feishuMinutesPort.getTranscript("mt_123")).thenReturn(new Transcript("tr_1", "zh", 30000L, List.of(
                new Paragraph("张三", 0L, 30000L, "先同步发布计划"))));
        when(segmentMapper.insertSegment(any())).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> handler.handle(context("FEISHU_MINUTES")))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("db down");

        verify(transcriptionMapper).markFailed(eq(TRANSCRIPTION_ID), eq(TENANT_ID), anyString());
        verify(meetingMapper).updateStatus(eq(MEETING_ID), eq(TENANT_ID), eq("FAILED"), anyString());
    }

    @Test
    void rejectsMissingMeetingOrTranscription() {
        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(null);
        assertThatThrownBy(() -> handler.handle(context("UPLOAD")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0420"));

        when(meetingMapper.selectActive(MEETING_ID, TENANT_ID)).thenReturn(meeting());
        when(transcriptionMapper.selectById(TRANSCRIPTION_ID)).thenReturn(null);
        assertThatThrownBy(() -> handler.handle(context("UPLOAD")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("A0420"));
    }
}
