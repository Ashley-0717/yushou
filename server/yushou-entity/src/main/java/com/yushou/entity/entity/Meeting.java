package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 meeting 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("meeting")
public class Meeting {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long hostId;

    private String subject;

    private OffsetDateTime startTime;

    private OffsetDateTime endTime;

    private String participants;

    private Integer participantCount;

    private Long relatedScheduleId;

    private String calendarEventId;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}