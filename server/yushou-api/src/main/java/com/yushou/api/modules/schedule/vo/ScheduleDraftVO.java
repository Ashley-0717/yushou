package com.yushou.api.modules.schedule.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * ScheduleDraft 对象（11.1/11.2 响应）。
 * status：缺必填字段=DRAFT、有冲突=CONFLICT、字段齐全且无冲突=READY；仅 READY 可提交创建（11.3）。
 */
@Data
public class ScheduleDraftVO {
    private String draftId = "";
    /** NATURAL_LANGUAGE / STRUCTURED */
    private String source = "";
    private String rawText = "";
    private String timeZone = "Asia/Shanghai";
    private String title = "";
    /** 优先级：LOW / MEDIUM / HIGH / URGENT，默认 MEDIUM */
    private String priority = "MEDIUM";
    /** 描述/备注 */
    private String description = "";
    private String startTime = "";
    private String endTime = "";
    private String location = "";
    private List<ScheduleDraftAttendeeVO> attendees = new ArrayList<>();
    private String roomId = "";
    private String roomName = "";
    private List<Integer> reminderMinutes = new ArrayList<>();
    private List<ScheduleConflictVO> conflicts = new ArrayList<>();
    private List<ScheduleAlternativeVO> alternatives = new ArrayList<>();
    private List<String> missingFields = new ArrayList<>();
    /** DRAFT / READY / CONFLICT */
    private String status = "DRAFT";
    private Integer version = 0;
    private String createdAt = "";
    private String updatedAt = "";
}
