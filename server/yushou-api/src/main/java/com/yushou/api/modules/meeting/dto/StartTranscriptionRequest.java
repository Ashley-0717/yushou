package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 10.4 发起语音转写请求体：POST /api/meetings/{meetingId}/transcriptions。
 *
 * <p>source 仅支持 UPLOAD，fileId 必填（业务层校验，缺失抛 A0401）。</p>
 */
@Data
public class StartTranscriptionRequest {

    /** UPLOAD（上传录音） */
    @NotBlank
    @Pattern(regexp = "UPLOAD", message = "source must be UPLOAD")
    private String source;

    /** 必填：平台文件 ID（AVAILABLE 且为 MEETING_AUDIO，≤200MB） */
    private String fileId;

    /** 识别语言：auto（默认）/ zh / en */
    @Pattern(regexp = "auto|zh|en", message = "language must be auto, zh or en")
    private String language;

    /** 热词/专有名词，最多 50 个、每个 ≤20 字 */
    @Size(max = 50)
    private List<@NotBlank @Size(max = 20) String> hotWords;
}
