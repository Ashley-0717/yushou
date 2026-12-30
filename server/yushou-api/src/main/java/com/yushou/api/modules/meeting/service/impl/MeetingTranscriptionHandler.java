package com.yushou.api.modules.meeting.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.asr.QwenAsrClient;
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
 *   <li>{@code source=UPLOAD}：通过 {@link FileService#createTaskDownloadUrl} 生成录音公网访问地址，
 *       调用 {@link QwenAsrClient}（阿里云百炼 Qwen-Audio-ASR Filetrans）异步转写并把进度回写
 *       {@code meeting_transcription.progress}，结果按句子落 {@code transcript_segment}；</li>
 *   <li>缺 fileId、ASR 失败或转写为空均按失败处理，不伪造成功。</li>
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
    private final QwenAsrClient qwenAsrClient;
    private final FileService fileService;

    public MeetingTranscriptionHandler(MeetingMapper meetingMapper,
                                       MeetingTranscriptionMapper transcriptionMapper,
                                       TranscriptSegmentMapper segmentMapper,
                                       ObjectMapper objectMapper,
                                       QwenAsrClient qwenAsrClient,
                                       FileService fileService) {
        this.meetingMapper = meetingMapper;
        this.transcriptionMapper = transcriptionMapper;
        this.segmentMapper = segmentMapper;
        this.objectMapper = objectMapper;
        this.qwenAsrClient = qwenAsrClient;
        this.fileService = fileService;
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

        String requestedLanguage = stringValue(input.get("language")).trim().toLowerCase(Locale.ROOT);
        String language = normalizeLanguage(requestedLanguage);
        String source = StringUtils.hasText(transcription.getSource())
                ? transcription.getSource().toUpperCase(Locale.ROOT)
                : stringValue(input.get("source")).toUpperCase(Locale.ROOT);
        try {
            if (!"UPLOAD".equals(source)) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "transcription source " + (source.isEmpty() ? "UNKNOWN" : source) + " is not supported");
            }
            List<SegmentDraft> drafts;
            long durationMs = 0L;
            transcriptionMapper.markProcessing(transcriptionId, tenantId, 10);
            if (transcription.getFileId() == null) {
                throw new BizException(ErrorCode.PARAM_INVALID,
                        "fileId is required for UPLOAD source");
            }
            String fileUrl;
            try {
                fileUrl = fileService.createTaskDownloadUrl(tenantId, transcription.getFileId());
            } catch (RuntimeException e) {
                throw new BizException(ErrorCode.ASR_FAILED,
                        "failed to resolve public url for audio file " + transcription.getFileId()
                                + ": " + e.getMessage());
            }
            List<String> hotWords = stringList(input.get("hotWords"));
            QwenAsrClient.AsrTranscript asrTranscript = qwenAsrClient.transcribe(fileUrl, requestedLanguage,
                    hotWords, progress -> transcriptionMapper.markProcessing(transcriptionId, tenantId,
                            Math.max(0, Math.min(100, progress))));
            if (asrTranscript == null || asrTranscript.sentences() == null
                    || asrTranscript.sentences().isEmpty()) {
                throw new BizException(ErrorCode.ASR_FAILED, "asr transcript is empty");
            }
            drafts = draftsFromAsr(asrTranscript.sentences());
            durationMs = Math.max(durationMs, asrTranscript.durationMs());
            if (drafts.isEmpty()) {
                throw new BizException(ErrorCode.ASR_FAILED, "transcript is empty");
            }

            // 幂等重试：清理可能残留的旧片段后再写入
            segmentMapper.delete(Wrappers.<TranscriptSegment>lambdaQuery()
                    .eq(TranscriptSegment::getTenantId, tenantId)
                    .eq(TranscriptSegment::getTranscriptionId, transcriptionId));

            Set<String> speakers = new LinkedHashSet<>();
            List<Map<String, String>> speakerList = new ArrayList<>();
            int seq = 1;
            long computedDuration = 0L;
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
                computedDuration = Math.max(computedDuration, endMs);
                if (speakers.add(draft.speakerId())) {
                    Map<String, String> speaker = new LinkedHashMap<>();
                    speaker.put("speakerId", draft.speakerId());
                    speaker.put("speakerName", draft.speakerName());
                    speakerList.add(speaker);
                }
                seq++;
            }
            durationMs = Math.max(durationMs, computedDuration);

            transcriptionMapper.markCompleted(transcriptionId, tenantId, language, durationMs,
                    objectMapper.writeValueAsString(speakerList));
            meetingMapper.updateStatus(meetingId, tenantId, "TRANSCRIBED", "{}");
            log.info("meeting transcription task completed, meetingId={}, transcriptionId={}, source={}, segments={}",
                    meetingId, transcriptionId, source, drafts.size());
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
        String summary = "语音转写完成，共 " + segmentCount + " 段（来源：录音上传）。";
        return new Result(summary, refs);
    }

    /** 百炼 ASR 句子 → 片段草稿：按说话人标识生成 speaker_N / 说话人 N，保留起止毫秒。 */
    private List<SegmentDraft> draftsFromAsr(List<QwenAsrClient.AsrSentence> sentences) {
        List<SegmentDraft> drafts = new ArrayList<>();
        if (sentences == null) {
            return drafts;
        }
        Map<String, String> speakerIds = new LinkedHashMap<>();
        for (QwenAsrClient.AsrSentence sentence : sentences) {
            if (sentence == null || !StringUtils.hasText(sentence.text())) {
                continue;
            }
            String rawSpeaker = StringUtils.hasText(sentence.speakerId()) ? sentence.speakerId().trim() : "default";
            String speakerId = speakerIds.get(rawSpeaker);
            if (speakerId == null) {
                int index = speakerIds.size() + 1;
                speakerId = "speaker_" + index;
                speakerIds.put(rawSpeaker, speakerId);
            }
            // 复用已有编号对应的名称：speaker_1 -> 说话人 1
            String speakerName = "说话人 " + speakerId.substring(speakerId.lastIndexOf('_') + 1);
            drafts.add(new SegmentDraft(speakerId, speakerName, sentence.text().trim(),
                    sentence.beginMs(), sentence.endMs()));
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

    private static List<String> stringList(Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    result.add(String.valueOf(item).trim());
                }
            }
        }
        return result;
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
