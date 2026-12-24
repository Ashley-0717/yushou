package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 meeting_transcription 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "meeting_transcription", autoResultMap = true)
public class MeetingTranscription {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long meetingId;

    private String source;

    private Long fileId;

    private String minutesToken;

    private String language;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String hotWords;

    private String status;

    private Integer progress;

    private Long durationMs;

    private String speakers;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String failedReason;

    private Long taskId;

    private Long createdBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}