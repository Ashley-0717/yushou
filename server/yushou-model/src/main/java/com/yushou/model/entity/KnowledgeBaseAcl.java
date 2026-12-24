package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 knowledge_base_acl 对应的实体（按新 V1 基线生成）。
 */
@TableName("knowledge_base_acl")
public class KnowledgeBaseAcl {

    private Long tenantId;

    private Long kbId;

    private String subjectType;

    private String subjectKey;

    private OffsetDateTime createdAt;

}