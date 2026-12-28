package com.yushou.api.modules.schedule.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 11.1 创建日程草稿请求体：POST /api/schedule_drafts。
 *
 * <p>text 与结构化字段至少提供一组（业务校验，均空抛 A0401）；同时提供时结构化字段覆盖解析结果。
 * 自然语言时间按 timeZone（IANA，默认 Asia/Shanghai）解析，返回字段仍为 GMT。</p>
 */
@Data
public class CreateScheduleDraftRequest {

    /** 自然语言，≤500 字，如“下周三下午两点和产品部评审，会议室 A，提前 15 分钟提醒” */
    @Size(max = 500)
    private String text;

    /** 标题，≤100 字 */
    @Size(max = 100)
    private String title;

    /** 优先级：LOW / MEDIUM / HIGH / URGENT；缺省或空按 MEDIUM，非法枚举 A0402 */
    private String priority;

    /** 描述/备注，≤1000 字 */
    @Size(max = 1000)
    private String description;

    /** 明确开始时间（GMT，yyyy-MM-dd HH:mm:ss） */
    private LocalDateTime startTime;

    /** 明确结束时间（GMT）；自然语言缺省时按 60 分钟补全 */
    private LocalDateTime endTime;

    /** 参会人 userId，最多 50 人 */
    @Size(max = 50)
    private List<@NotBlank String> attendeeUserIds;

    /** 地点，≤200 字 */
    @Size(max = 200)
    private String location;

    /** 会议室 ID */
    private String roomId;

    /** 提前提醒分钟列表，如 [5, 15] */
    private List<Integer> reminderMinutes;

    /** 解析时区（IANA），默认 Asia/Shanghai */
    @Size(max = 64)
    private String timeZone;
}
