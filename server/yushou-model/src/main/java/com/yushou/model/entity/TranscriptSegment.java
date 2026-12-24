package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;
import java.math.BigDecimal;

/**
 * 表 transcript_segment 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("transcript_segment")
public class TranscriptSegment {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long transcriptionId;

    private Integer seq;

    private Long startMs;

    private Long endMs;

    private String speakerId;

    private String speakerName;

    private String text;

    private BigDecimal confidence;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}