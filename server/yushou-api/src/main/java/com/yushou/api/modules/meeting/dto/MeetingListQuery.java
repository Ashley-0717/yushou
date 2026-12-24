package com.yushou.api.modules.meeting.dto;

import com.yushou.common.api.PageQuery;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 10.2 会议列表查询参数：GET /api/meetings。
 * sortBy 白名单 startTime|createdAt 在 Controller 入口校验（非法 A0402）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class MeetingListQuery extends PageQuery {

    /** 标题关键词（模糊匹配） */
    private String keyword;

    /** 会议状态过滤 */
    @Pattern(regexp = "CREATED|TRANSCRIBING|TRANSCRIBED|MINUTES_GENERATING|MINUTES_READY|FAILED",
            message = "status must be a valid MeetingStatus")
    private String status;

    /** 开始时间下界（GMT，yyyy-MM-dd HH:mm:ss） */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTimeFrom;

    /** 开始时间上界（GMT，yyyy-MM-dd HH:mm:ss） */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime startTimeTo;
}
