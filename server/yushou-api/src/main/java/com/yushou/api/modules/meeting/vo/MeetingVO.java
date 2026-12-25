package com.yushou.api.modules.meeting.vo;

import com.yushou.api.modules.common.vo.FailedReasonVO;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * Meeting 对象（10.1/10.2/10.3 响应）。
 *
 * <p>列表场景省略 participants（返回 []）并以 participantCount 表示人数；详情场景两者都返回。
 * 时间字段统一为 GMT 字符串（yyyy-MM-dd HH:mm:ss），无值返回 ""。</p>
 */
@Data
public class MeetingVO {
    private String meetingId = "";
    private String title = "";
    private String startTime = "";
    /** 可为空字符串 */
    private String endTime = "";
    private String location = "";
    private String agenda = "";
    /** 详情返回完整列表；列表接口为 [] */
    private List<ParticipantVO> participants = new ArrayList<>();
    /** 参会人总数（列表与详情均返回） */
    private Integer participantCount = 0;
    private String hostId = "";
    private String hostName = "";
    private String templateId = "";
    private String relatedScheduleId = "";
    private String calendarEventId = "";
    /** CREATED/TRANSCRIBING/TRANSCRIBED/MINUTES_GENERATING/MINUTES_READY/FAILED */
    private String status = "";
    /** 未发起转写时为 {} */
    private TranscriptionBriefVO transcription = new TranscriptionBriefVO();
    /** 未生成纪要时为 {} */
    private MinutesBriefVO minutes = new MinutesBriefVO();
    /** 无失败时为 {} */
    private FailedReasonVO failedReason = new FailedReasonVO();
    private String createdAt = "";
    private String updatedAt = "";
}
