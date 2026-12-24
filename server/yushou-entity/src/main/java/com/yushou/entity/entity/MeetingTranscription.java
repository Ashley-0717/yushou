package com.yushou.entity.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.TableLogic;
import java.time.OffsetDateTime;

/**
 * 表 meeting_transcription 对应的实体。
 * 由脚本从 V1__init_schema.sql 生成，字段与表结构一致。
 */
@TableName("meeting_transcription")
public class MeetingTranscription {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long meetingId;

    private String sourceType;

    private String speakers;

    private String status;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;

}