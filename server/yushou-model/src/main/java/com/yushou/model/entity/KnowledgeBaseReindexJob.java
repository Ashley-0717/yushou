package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 knowledge_base_reindex_job 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("knowledge_base_reindex_job")
public class KnowledgeBaseReindexJob {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long kbId;

    private String reason;

    private String status;

    private Integer fromIndexVersion;

    private Integer toIndexVersion;

    /** B1：本次重建的目标嵌入模型（local-hash-1.0 或 text-embedding-*）；空串 = 沿用 kb 当前活跃模型 */
    private String targetEmbeddingModel;

    private Integer totalDocs;

    private Integer processedDocs;

    private String errorMessage;

    private Long createdBy;

    private OffsetDateTime startedAt;

    private OffsetDateTime finishedAt;

    private OffsetDateTime createdAt;

}