package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 document_chunk 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("document_chunk")
public class DocumentChunk {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long kbId;

    private Long documentId;

    private Integer chunkIndex;

    private Integer indexVersion;

    private String content;

    private String contentHash;

    private String embedding;

    private Integer pageNo;

    private String sectionPath;

    private String sensitivityLevel;

    private OffsetDateTime createdAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}