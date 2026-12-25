package com.yushou.api.modules.meeting.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 10.6 校正发言人请求体：PUT /api/meetings/{meetingId}/transcript/speakers。
 * speakers 与 segments 至少提供一项（业务层校验，均空抛 A0401）；仅改转写展示，不改写已生成纪要。
 */
@Data
public class UpdateSpeakersRequest {

    /** 按说话人整体改名 */
    @Valid
    private List<SpeakerRename> speakers;

    /** 对个别片段纠正说话人归属 */
    @Valid
    private List<SegmentSpeaker> segments;

    @Data
    public static class SpeakerRename {
        @NotBlank
        private String speakerId;
        @NotBlank
        private String speakerName;
    }

    @Data
    public static class SegmentSpeaker {
        @NotBlank
        private String segmentId;
        @NotBlank
        private String speakerName;
    }
}
