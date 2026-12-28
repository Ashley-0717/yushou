package com.yushou.api.modules.meeting.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 会议待办项：{actionItemId, title, description, ownerId, ownerName, ownerPending, dueTime,
 * duePending, priority, sourceSegmentId, confirmed}。
 *
 * <p>ownerPending/duePending=true 表示未明确责任人/截止时间，前端必须提示待确认；
 * 此时不可将 confirmed 置 true（业务校验 A0402）。同时作为 10.9 编辑纪要 actionItems 元素。</p>
 */
@Data
public class MinuteActionItemVO {
    private String actionItemId = "";
    private String title = "";
    private String description = "";
    private String ownerId = "";
    private String ownerName = "";
    /** 多责任人：与 ownerNames 一一对应的系统用户 ID 列表（兼容旧单责任人数据） */
    private List<String> ownerIds = new ArrayList<>();
    /** 多责任人：与 ownerIds 一一对应的责任人姓名列表（兼容旧单责任人数据） */
    private List<String> ownerNames = new ArrayList<>();
    private Boolean ownerPending = false;
    /** 截止时间（GMT yyyy-MM-dd HH:mm:ss），可空字符串 */
    private String dueTime = "";
    private Boolean duePending = false;
    /** LOW / MEDIUM / HIGH / URGENT */
    private String priority = "MEDIUM";
    private String sourceSegmentId = "";
    private Boolean confirmed = false;
}
