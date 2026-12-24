package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;
import java.time.LocalDate;

/**
 * 表 document_chunk 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("document_chunk")
public class DocumentChunk {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long kbId;

    private Long documentId;

    private Integer indexVersion;

    private Integer chunkIndex;

    private String content;

    private String contentHash;

    private Integer pageNo;

    private String sectionPath;

    private String blockType;

    private Integer tokenCount;

    private String sensitivityLevel;

    private LocalDate effectiveDate;

    private String embedding;

    private OffsetDateTime createdAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}