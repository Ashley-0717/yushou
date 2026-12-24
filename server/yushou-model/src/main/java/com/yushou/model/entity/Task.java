package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 task 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "task", autoResultMap = true)
public class Task {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long userId;

    private String scene;

    private String title;

    private String status;

    private Long conversationId;

    private Long sourceMessageId;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String input;

    private String resultSummary;

    private String outputRefs;

    private String error;

    private String agentCodes;

    private Integer progress;

    private String currentStepCode;

    private Boolean takenOverFlag;

    private Long takenOverBy;

    private String takenOverByName;

    private OffsetDateTime takenOverAt;

    private Long elapsedMs;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime finishedAt;

}