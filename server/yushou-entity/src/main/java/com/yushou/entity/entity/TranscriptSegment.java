package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.OffsetDateTime;

/**
 * 表 transcript_segment 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("transcript_segment")
public class TranscriptSegment {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long transcriptionId;

    private Integer seq;

    private String speakerName;

    private String content;

    private Integer startMs;

    private Integer endMs;

    private String sourceSegmentId;

    private OffsetDateTime createdAt;

}