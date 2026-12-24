package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 model_config 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("model_config")
public class ModelConfig {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String provider;

    private String name;

    private String modelName;

    private String baseUrl;

    private String apiKeyCipher;

    private String capabilities;

    private Integer embeddingDim;

    private Integer contextWindow;

    private Integer maxOutputTokens;

    private Boolean enabled;

    @Version
    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}