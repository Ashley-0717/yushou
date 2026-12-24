package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 knowledge_base 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("knowledge_base")
public class KnowledgeBase {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private String name;

    private String description;

    private String aclScope;

    private String sensitivityLevel;

    private Boolean enabled;

    private Long ownerId;

    private String ownerName;

    private String embeddingModel;

    private Integer embeddingDim;

    private String indexStatus;

    private Integer indexVersion;

    private Integer documentCount;

    private Integer chunkCount;

    private OffsetDateTime lastIndexedAt;

    private String failedReason;

    @Version
    private Integer version;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}