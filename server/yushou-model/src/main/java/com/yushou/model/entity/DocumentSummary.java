package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.yushou.model.support.JsonbStringTypeHandler;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 表 document_summary 对应的实体：文档 AI 摘要（8.6），每个文档保留最新一份。
 */
@Data
@TableName(value = "document_summary", autoResultMap = true)
public class DocumentSummary {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long documentId;

    private String summary;

    @TableField(typeHandler = JsonbStringTypeHandler.class)
    private String citations;

    private String focus;

    private String templateId;

    private Long taskId;

    private Long createdBy;

    /** 进行中的摘要任务 ID（同文档并发去重；完成/失败后清空） */
    private Long generatingTaskId;

    /** 摘要任务开始时间，超过 10 分钟视为失效可重新占用 */
    private OffsetDateTime generatingStartedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;
}
