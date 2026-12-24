package com.yushou.api.modules.meeting.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 10.1 创建会议请求体：POST /api/meetings。
 */
@Data
public class CreateMeetingRequest {

    /** 会议主题，1~100 字 */
    @NotBlank
    @Size(max = 100)
    private String title;

    /** 计划开始时间（GMT，yyyy-MM-dd HH:mm:ss） */
    @NotNull
    private LocalDateTime startTime;

    /** 计划结束时间（可空；非空时必须晚于 startTime，由业务校验） */
    private LocalDateTime endTime;

    /** 地点/会议链接，≤200 字 */
    @Size(max = 200)
    private String location;

    /** 议程，≤1000 字 */
    @Size(max = 1000)
    private String agenda;

    /** 内部参会人 userId 列表（同租户用户），最多 100 人 */
    @Size(max = 100)
    private List<@NotBlank String> participantUserIds;

    /** 外部参会人邮箱列表，最多 50 个 */
    @Size(max = 50)
    private List<@NotBlank @Email String> participantEmails;

    /** 纪要模板 ID（可空，默认模板） */
    private String templateId;

    /** 关联的平台日程 ID（可空） */
    private String relatedScheduleId;
}
