package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.OffsetDateTime;

/**
 * 表 meeting_minute 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("meeting_minute")
public class MeetingMinute {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long tenantId;

    private Long meetingId;

    private String status;

    @Version
    private Integer version;

    private Long templateId;

    private String summary;

    private String keyPoints;

    private String resolutions;

    private String actionItems;

    private Long confirmedBy;

    private String confirmedByName;

    private OffsetDateTime confirmedAt;

    private OffsetDateTime lastGeneratedAt;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

}