package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 meeting 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "meeting", autoResultMap = true)
public class Meeting {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long creatorId;

    private String title;

    private OffsetDateTime startTime;

    private OffsetDateTime endTime;

    private String location;

    private String agenda;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String participants;

    private Integer participantCount;

    private Long hostId;

    private String hostName;

    private Long templateId;

    private Long relatedScheduleId;

    private String calendarEventId;

    private String status;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String failedReason;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}