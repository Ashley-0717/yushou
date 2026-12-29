package com.yushou.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 表 content_safety_rule 对应的实体（B5 内容安全）：全局敏感词规则。
 *
 * <p>规则由 {@code DefaultContentSafetyGuard} 按 {@code yushou.content-safety.rule-refresh-interval-ms}
 * 周期刷新加载；仅 {@code enabled = true} 且未删除的规则参与匹配。</p>
 */
@Data
@TableName("content_safety_rule")
public class ContentSafetyRule {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 关键词（大小写不敏感子串匹配） */
    private String keyword;

    /** 命中动作：BLOCK / MASK / ALERT */
    private String action;

    /** 规则分类（日志与指标区分用） */
    private String category;

    private Boolean enabled;

    private String remark;

    private Long createdBy;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    @TableLogic
    private OffsetDateTime deletedAt;
}
