package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 meeting_minute_version 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("meeting_minute_version")
public class MeetingMinuteVersion {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long meetingId;

    private Long minuteId;

    @Version
    private Integer version;

    private String content;

    private String actionItems;

    private Long createdBy;

    private OffsetDateTime createdAt;

}