package com.yushou.model.entity;

import lombok.Data;

import com.yushou.model.support.JsonbStringTypeHandler;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 task_step 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName(value = "task_step", autoResultMap = true)
public class TaskStep {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long taskId;

    private String stepCode;

    private String stepName;

    private Integer seq;

    private String status;

    private String agentCode;

    private Long confirmationId;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String toolNames;

    private String inputSummary;

    private String outputSummary;

    private String errorCode;

    private String errorMessage;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private Long elapsedMs;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}