package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 10.4 发起语音转写请求体：POST /api/meetings/{meetingId}/transcriptions。
 *
 * <p>source=UPLOAD 时 fileId 必填；source=FEISHU_MINUTES 时 minutesToken 必填（条件必填在业务层校验，缺失抛 A0401）。</p>
 */
@Data
public class StartTranscriptionRequest {

    /** UPLOAD（上传录音）/ FEISHU_MINUTES（飞书妙记转写产物） */
    @NotBlank
    @Pattern(regexp = "UPLOAD|FEISHU_MINUTES", message = "source must be UPLOAD or FEISHU_MINUTES")
    private String source;

    /** UPLOAD 必填：平台文件 ID（AVAILABLE 且为 MEETING_AUDIO，≤200MB） */
    private String fileId;

    /** FEISHU_MINUTES 必填：飞书妙记标识或链接 token */
    private String minutesToken;

    /** 识别语言：auto（默认）/ zh / en */
    @Pattern(regexp = "auto|zh|en", message = "language must be auto, zh or en")
    private String language;

    /** 热词/专有名词，最多 50 个、每个 ≤20 字 */
    @Size(max = 50)
    private List<@NotBlank @Size(max = 20) String> hotWords;
}
