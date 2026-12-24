package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.math.BigDecimal;

/**
 * 表 model_call_log 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("model_call_log")
public class ModelCallLog {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String traceId;

    private Long taskId;

    private Long userId;

    private String scene;

    private Long modelId;

    private String modelName;

    private String callType;

    private Integer promptTokens;

    private Integer completionTokens;

    private Integer totalTokens;

    private Integer elapsedMs;

    private Boolean success;

    private String errorCode;

    private BigDecimal costCent;

    private OffsetDateTime createdAt;

}