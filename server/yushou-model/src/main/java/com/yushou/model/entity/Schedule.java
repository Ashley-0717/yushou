package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 schedule 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "schedule", autoResultMap = true)
public class Schedule {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long organizerId;

    private String organizerName;

    private String title;

    /** 优先级：LOW / MEDIUM / HIGH / URGENT，默认 MEDIUM */
    private String priority;

    /** 日程描述/备注，默认 "" */
    private String description;

    private OffsetDateTime startTime;

    private OffsetDateTime endTime;

    private String location;

    private String roomId;

    private String roomName;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String attendees;

    private String reminderMinutes;

    private String source;

    private String externalEventId;

    private String syncStatus;

    private String status;

    private Long sourceDraftId;

    @Version
    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}