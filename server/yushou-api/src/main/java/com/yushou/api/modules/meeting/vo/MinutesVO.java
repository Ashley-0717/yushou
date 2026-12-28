package com.yushou.api.modules.meeting.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 10.8/10.9 纪要对象。
 *
 * <p>未生成纪要时返回 {@link #none(String)}：status=NONE、version=0、列表为 []、其余字符串为 ""。</p>
 */
@Data
public class MinutesVO {
    private String minutesId = "";
    private String meetingId = "";
    /** NONE（未生成）/ GENERATING / DRAFT / CONFIRMED */
    private String status = "";
    private Integer version = 0;
    /** 生成进度 0~100（仅 GENERATING 状态有意义） */
    private Integer progress = 0;
    private String templateId = "";
    private String summary = "";
    private List<String> keyPoints = new ArrayList<>();
    private List<MinuteResolutionVO> resolutions = new ArrayList<>();
    private List<MinuteActionItemVO> actionItems = new ArrayList<>();
    private String confirmedBy = "";
    private String confirmedByName = "";
    /** 未确认时 "" */
    private String confirmedAt = "";
    /** 最近一次生成时间，未生成时 "" */
    private String lastGeneratedAt = "";
    private String createdAt = "";
    private String updatedAt = "";

    /** 未生成纪要时的占位结构（10.8 约定）。 */
    public static MinutesVO none(String meetingId) {
        MinutesVO vo = new MinutesVO();
        vo.setMeetingId(meetingId == null ? "" : meetingId);
        vo.setStatus("NONE");
        vo.setVersion(0);
        return vo;
    }
}
