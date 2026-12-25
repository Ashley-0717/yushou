package com.yushou.api.modules.meeting.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.modules.feishu.port.FeishuMinutesPort;
import com.yushou.api.task.service.TaskSceneHandler;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.MeetingMapper;
import com.yushou.mapper.MeetingTranscriptionMapper;
import com.yushou.mapper.TranscriptSegmentMapper;
import com.yushou.model.entity.Meeting;
import com.yushou.model.entity.MeetingTranscription;
import com.yushou.model.entity.TranscriptSegment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 10.4 发起语音转写的任务场景处理器（Step 6.3）。
 *
 * <p>匹配 {@code scene=MEETING_MINUTES} 且 {@code input.operation=TRANSCRIPTION}：</p>
 * <ul>
 *   <li>{@code source=FEISHU_MINUTES}：调用 {@link FeishuMinutesPort}
 *       （由 {@code yushou.feishu.mock-enabled} 决定 Mock 或 6.1 真实妙记适配器）按 {@code minutesToken}
 *       获取转写段落，按段落开始/结束毫秒落 {@code transcript_segment}；缺 token、获取失败或转写为空
 *       均按失败处理，不伪造成功；</li>
 *   <li>{@code source=UPLOAD}（录音上传，真实 ASR 端口 P-04 未落地）：按既定决策直接以 {@code C0301}
 *       （{@link ErrorCode#ASR_FAILED}）失败，写 {@code meeting_transcription.failed_reason} 并置
 *       {@code meeting.status=FAILED}，不生成任何演示转写。</li>
 * </ul>
 * <p>完成后写入 {@code transcript_segment}，回写 {@code meeting_transcription}（COMPLETED）与
 * {@code meeting.status=TRANSCRIBED}，供 10.5 查询、10.6 校正与 10.7 生成纪要使用。</p>
 */
@Component
public class MeetingTranscriptionHandler implements TaskSceneHandler {

    private static final Logger log = LoggerFactory.getLogger(MeetingTranscriptionHandler.class);

    private static final String SCENE = "MEETING_MINUTES";
    private static final String OPERATION = "TRANSCRIPTION";
    private static final long SEGMENT_STEP_MS = 15_000L;
    private static final long SEGMENT_DURATION_MS = 12_000L;
    private static final BigDecimal DEFAULT_CONFIDENCE = new BigDecimal("0.92");

    private final MeetingMapper meetingMapper;
    private final MeetingTranscriptionMapper transcriptionMapper;
    private final TranscriptSegmentMapper segmentMapper;
    private final ObjectMapper objectMapper;
    private final FeishuMinutesPort feishuMinutesPort;

    public MeetingTranscriptionHandler(MeetingMapper meetingMapper,
                                       MeetingTranscriptionMapper transcriptionMapper,
                                       TranscriptSegmentMapper segmentMapper,
                                       ObjectMapper objectMapper,
                                       FeishuMinutesPort feishuMinutesPort) {
        this.meetingMapper = meetingMapper;
        this.transcriptionMapper = transcriptionMapper;
        this.segmentMapper = segmentMapper;
        this.objectMapper = objectMapper;
        this.feishuMinutesPort = feishuMinutesPort;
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
        Long transcriptionId = parseLong(input.get("transcriptionId"));
        if (meetingId == null || transcriptionId == null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "transcription task requires meetingId and transcriptionId");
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

        // 幂等：重试时若已 COMPLETED 直接返回当前结果
        if ("COMPLETED".equals(transcription.getStatus())) {
            List<TranscriptSegment> existing = segmentMapper.selectByTranscription(tenantId, transcriptionId);
            return buildResult(meetingId, transcriptionId, existing.size(),
                    transcription.getDurationMs() == null ? 0L : transcription.getDurationMs(),
                    nullToEmpty(transcription.getLanguage()));
        }

        String language = normalizeLanguage(stringValue(input.get("language")));
        String source = StringUtils.hasText(transcription.getSource())
                ? transcription.getSource().toUpperCase(Locale.ROOT)
                : stringValue(input.get("source")).toUpperCase(Locale.ROOT);
        try {
            transcriptionMapper.markProcessing(transcriptionId, tenantId, 30);
            // 双模式：仅 FEISHU_MINUTES 走 FeishuMinutesPort（mock 或 6.1 真实适配器由开关装配）；
            // UPLOAD 等录音来源未接真实 ASR（P-04 未落地），按既定决策直接 C0301 失败，不生成演示转写
            if (!"FEISHU_MINUTES".equals(source)) {
                throw new BizException(ErrorCode.ASR_FAILED,
                        "transcription source " + (source.isEmpty() ? "UNKNOWN" : source)
                                + " requires ASR service which is not available");
            }
            if (!StringUtils.hasText(transcription.getMinutesToken())) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "minutesToken is required for FEISHU_MINUTES source");
            }
            FeishuMinutesPort.Transcript minutesTranscript =
                    feishuMinutesPort.getTranscript(transcription.getMinutesToken().trim());
            List<SegmentDraft> drafts = draftsFromMinutes(minutesTranscript);
            if (StringUtils.hasText(minutesTranscript.language())) {
                language = normalizeLanguage(minutesTranscript.language());
            }
            if (drafts.isEmpty()) {
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu minutes transcript is empty");
            }

            // 幂等重试：清理可能残留的旧片段后再写入
            segmentMapper.delete(Wrappers.<TranscriptSegment>lambdaQuery()
                    .eq(TranscriptSegment::getTenantId, tenantId)
                    .eq(TranscriptSegment::getTranscriptionId, transcriptionId));

            Set<String> speakers = new LinkedHashSet<>();
            List<Map<String, String>> speakerList = new ArrayList<>();
            int seq = 1;
            long durationMs = 0L;
            for (SegmentDraft draft : drafts) {
                TranscriptSegment segment = new TranscriptSegment();
                segment.setId(com.yushou.api.util.SnowflakeIdGenerator.nextId());
                segment.setTenantId(tenantId);
                segment.setTranscriptionId(transcriptionId);
                segment.setSeq(seq);
                long startMs = draft.startMs() != null && draft.startMs() >= 0
                        ? draft.startMs() : (long) (seq - 1) * SEGMENT_STEP_MS;
                long endMs = draft.endMs() != null && draft.endMs() > startMs
                        ? draft.endMs() : startMs + SEGMENT_DURATION_MS;
                segment.setStartMs(startMs);
                segment.setEndMs(endMs);
                segment.setSpeakerId(draft.speakerId());
                segment.setSpeakerName(draft.speakerName());
                segment.setText(draft.text());
                segment.setConfidence(DEFAULT_CONFIDENCE);
                segmentMapper.insertSegment(segment);
                durationMs = Math.max(durationMs, Math.max(endMs, startMs + SEGMENT_STEP_MS));
                if (speakers.add(draft.speakerId())) {
                    Map<String, String> speaker = new LinkedHashMap<>();
                    speaker.put("speakerId", draft.speakerId());
                    speaker.put("speakerName", draft.speakerName());
                    speakerList.add(speaker);
                }
                seq++;
            }

            if (minutesTranscript.durationMs() > 0) {
                durationMs = Math.max(durationMs, minutesTranscript.durationMs());
            }
            transcriptionMapper.markCompleted(transcriptionId, tenantId, language, durationMs,
                    objectMapper.writeValueAsString(speakerList));
            meetingMapper.updateStatus(meetingId, tenantId, "TRANSCRIBED", "{}");
            log.info("meeting transcription task completed, meetingId={}, transcriptionId={}, segments={}",
                    meetingId, transcriptionId, drafts.size());
            return buildResult(meetingId, transcriptionId, drafts.size(), durationMs, language);
        } catch (RuntimeException e) {
            markFailed(meetingId, tenantId, transcriptionId, e);
            throw e;
        } catch (Exception e) {
            markFailed(meetingId, tenantId, transcriptionId, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "transcription failed: " + e.getMessage());
        }
    }

    private Result buildResult(long meetingId, long transcriptionId, int segmentCount, long durationMs,
                               String language) {
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("meetingId", String.valueOf(meetingId));
        refs.put("transcriptionId", String.valueOf(transcriptionId));
        refs.put("segmentCount", segmentCount);
        refs.put("durationMs", durationMs);
        refs.put("language", nullToEmpty(language));
        String summary = "语音转写完成，共 " + segmentCount + " 段（来源：飞书妙记转写）。";
        return new Result(summary, refs);
    }

    /** 飞书妙记转写段落 → 片段草稿：保留段落起止毫秒与说话人，空文本段落跳过。 */
    private List<SegmentDraft> draftsFromMinutes(FeishuMinutesPort.Transcript transcript) {
        List<SegmentDraft> drafts = new ArrayList<>();
        if (transcript == null || transcript.paragraphs() == null) {
            return drafts;
        }
        Map<String, String> speakerIds = new LinkedHashMap<>();
        for (FeishuMinutesPort.Paragraph paragraph : transcript.paragraphs()) {
            if (paragraph == null || !StringUtils.hasText(paragraph.text())) {
                continue;
            }
            String speakerName = StringUtils.hasText(paragraph.speaker())
                    ? paragraph.speaker().trim() : "说话人 " + (speakerIds.size() + 1);
            String speakerId = speakerIds.get(speakerName);
            if (speakerId == null) {
                speakerId = "speaker_" + (speakerIds.size() + 1);
                speakerIds.put(speakerName, speakerId);
            }
            drafts.add(new SegmentDraft(speakerId, speakerName, paragraph.text().trim(),
                    paragraph.startMs(), paragraph.endMs()));
        }
        return drafts;
    }

    private void markFailed(long meetingId, long tenantId, long transcriptionId, Exception e) {
        try {
            String code = e instanceof BizException be ? be.getErrorCode() : ErrorCode.INTERNAL_ERROR.getCode();
            String message = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 300);
            String userTip = e instanceof BizException be ? be.getUserTip()
                    : ErrorCode.INTERNAL_ERROR.getUserTip();
            Map<String, Object> reason = new LinkedHashMap<>();
            reason.put("errorCode", code);
            reason.put("errorMessage", message);
            reason.put("userTip", userTip);
            String json = objectMapper.writeValueAsString(reason);
            transcriptionMapper.markFailed(transcriptionId, tenantId, json);
            meetingMapper.updateStatus(meetingId, tenantId, "FAILED", json);
        } catch (Exception ex) {
            log.warn("mark transcription failed error, transcriptionId={}", transcriptionId, ex);
        }
    }

    private static String normalizeLanguage(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return "en".equals(value) ? "en" : "zh";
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

    private record SegmentDraft(String speakerId, String speakerName, String text, Long startMs, Long endMs) {
        SegmentDraft(String speakerId, String speakerName, String text) {
            this(speakerId, speakerName, text, null, null);
        }
    }
}
