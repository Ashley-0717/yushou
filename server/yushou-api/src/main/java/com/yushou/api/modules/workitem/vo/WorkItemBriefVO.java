package com.yushou.api.modules.workitem.vo;

import lombok.Data;

/** 看板/列表摘要：{workItemId, title, status, priority, ownerId, ownerName, dueTime, syncStatus}。 */
@Data
public class WorkItemBriefVO {
    private String workItemId = "";
    private String title = "";
    private String status = "";
    private String priority = "";
    private String ownerId = "";
    private String ownerName = "";
    private String dueTime = "";
    private String syncStatus = "";
}
