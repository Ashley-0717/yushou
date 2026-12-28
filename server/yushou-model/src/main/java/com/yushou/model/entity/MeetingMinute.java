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
 * 表 meeting_minute 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "meeting_minute", autoResultMap = true)
public class MeetingMinute {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long meetingId;

    private String status;

    @Version
    private Integer version;

    /** 生成进度 0~100（仅 GENERATING 状态有效） */
    private Integer progress;

    private Long templateId;

    private String summary;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String keyPoints;

    private String resolutions;

    private String actionItems;

    private Long confirmedBy;

    private String confirmedByName;

    private OffsetDateTime confirmedAt;

    private OffsetDateTime lastGeneratedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}