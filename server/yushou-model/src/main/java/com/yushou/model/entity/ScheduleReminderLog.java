package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 表 schedule_reminder_log 对应的实体：日程提醒发送去重记录。
 */
@Data
@TableName("schedule_reminder_log")
public class ScheduleReminderLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long scheduleId;

    private Long userId;

    private Integer minutesBefore;

    private OffsetDateTime remindAt;

    private OffsetDateTime createdAt;
}
