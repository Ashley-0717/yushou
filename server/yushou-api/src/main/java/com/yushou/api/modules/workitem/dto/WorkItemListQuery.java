package com.yushou.api.modules.workitem.dto;

import com.yushou.common.api.PageQuery;
import jakarta.validation.constraints.Pattern;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 12.1 查询待办列表参数：GET /api/work_items。
 * view=mine（默认，我负责或我创建）/dept（主管/管理者）/all（仅管理者与管理员）；越权 A0302。
 * 重复参数 status 形如 ?status=TODO&status=DOING；sortBy 白名单 dueTime|createdAt|updatedAt。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class WorkItemListQuery extends PageQuery {

    @Pattern(regexp = "mine|dept|all", message = "view must be mine, dept or all")
    private String view;

    private String deptId;

    private List<@Pattern(regexp = "TODO|DOING|DONE|CANCELLED",
            message = "status must be TODO, DOING, DONE or CANCELLED") String> status;

    @Pattern(regexp = "LOW|MEDIUM|HIGH|URGENT", message = "priority must be LOW, MEDIUM, HIGH or URGENT")
    private String priority;

    private String ownerId;

    /** 截止时间下界（GMT）；查询 dueTime >= dueAfter（仅对有 due_time 的待办生效） */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime dueAfter;

    /** 截止时间上界（GMT）；查询 dueTime < dueBefore */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime dueBefore;

    /** 标题/描述关键词 */
    private String keyword;
}
