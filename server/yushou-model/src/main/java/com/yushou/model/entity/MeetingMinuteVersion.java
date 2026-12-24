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
 * 表 meeting_minute_version 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "meeting_minute_version", autoResultMap = true)
public class MeetingMinuteVersion {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long minuteId;

    private Long meetingId;

    @Version
    private Integer version;

    private String summary;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String keyPoints;

    private String resolutions;

    private String actionItems;

    private String changeType;

    private Long createdBy;

    private String createdByName;

    private OffsetDateTime createdAt;

}