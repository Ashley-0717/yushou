package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/**
 * WorkItem 对象（12.1/12.2/12.5/12.6/12.7 响应）。
 *
 * <p>syncStatus：NOT_SYNCED/PENDING_CONFIRM/PENDING_SYNC/SYNCING/SYNCED/SYNC_FAILED，
 * 其中 PENDING_SYNC 表示平台侧有变更待 12.11 推送到飞书。12.5 详情附带 commentCount。</p>
 */
@Data
public class WorkItemVO {
    private String workItemId = "";
    private String title = "";
    private String description = "";
    /** TODO / DOING / DONE / CANCELLED */
    private String status = "";
    /** LOW / MEDIUM / HIGH / URGENT */
    private String priority = "";
    private String ownerId = "";
    private String ownerName = "";
    private String creatorId = "";
    private String creatorName = "";
    /** 截止时间（GMT），可空字符串 */
    private String dueTime = "";
    /** MANUAL / MEETING_MINUTES / CONVERSATION / DOCUMENT / MESSAGE */
    private String sourceType = "";
    private String sourceId = "";
    /** 飞书任务 ID，未同步为空字符串 */
    private String externalTaskId = "";
    private String syncStatus = "";
    private Integer version = 0;
    /** 完成时间，未完成空字符串 */
    private String completedAt = "";
    private String createdAt = "";
    private String updatedAt = "";
    /** 评论数（12.5 详情返回；列表场景为 0 或省略语义） */
    private Integer commentCount = 0;
}
