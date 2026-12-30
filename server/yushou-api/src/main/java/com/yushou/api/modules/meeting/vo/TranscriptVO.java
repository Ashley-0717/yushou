package com.yushou.api.modules.meeting.vo;

import com.yushou.api.modules.common.vo.FailedReasonVO;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 10.5 查询转写结果响应：GET /api/meetings/{meetingId}/transcript。
 * 未完成时 segments=[]，通过 status/progress 告知进度；失败时 failedReason 有值，否则 {}。
 */
@Data
public class TranscriptVO {
    private String transcriptionId = "";
    /** UPLOAD（录音上传；数据库 CHECK 兼容保留历史值） */
    private String source = "";
    /** PENDING / PROCESSING / COMPLETED / FAILED */
    private String status = "";
    private String language = "";
    private Long durationMs = 0L;
    /** 转写进度 0~100（未完成时前端据此展示进度） */
    private Integer progress = 0;
    private List<TranscriptSpeakerVO> speakers = new ArrayList<>();
    private List<TranscriptSegmentVO> segments = new ArrayList<>();
    private FailedReasonVO failedReason = new FailedReasonVO();
    private String updatedAt = "";
}
