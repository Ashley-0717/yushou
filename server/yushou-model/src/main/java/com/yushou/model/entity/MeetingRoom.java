package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 表 meeting_room 对应的实体：会议位置（会议室）字典。
 * 仅保留最小字段集：id / tenant_id / name / status / created_at / updated_at。
 */
@Data
@TableName(value = "meeting_room")
public class MeetingRoom {

    private Long id;

    private Long tenantId;

    private String name;

    /** ACTIVE / DISABLED */
    private String status;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;
}
