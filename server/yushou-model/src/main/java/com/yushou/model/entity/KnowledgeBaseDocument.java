package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 knowledge_base_document 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("knowledge_base_document")
public class KnowledgeBaseDocument {

    private Long tenantId;

    private Long kbId;

    private Long documentId;

    private String indexStatus;

    private Integer chunkCount;

    private Long addedBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}