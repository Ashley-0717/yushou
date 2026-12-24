package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;
import java.math.BigDecimal;

/**
 * 表 model_route 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("model_route")
public class ModelRoute {

    private Long tenantId;

    private String scene;

    private Long primaryModelId;

    private Long fallbackModelId;

    private BigDecimal temperature;

    private Integer maxTokens;

    private Integer timeoutMs;

    private Long dailyTokenLimit;

    private Long monthlyBudgetCent;

    private String currency;

    private Boolean enabled;

    @Version
    private Integer version;

    private OffsetDateTime updatedAt;

}