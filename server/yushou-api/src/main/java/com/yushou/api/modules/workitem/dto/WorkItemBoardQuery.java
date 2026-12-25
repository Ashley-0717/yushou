package com.yushou.api.modules.workitem.dto;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 12.3 待办看板查询参数：GET /api/work_items/board。
 * view 默认 mine；dept 需主管/管理者，越权 A0302。
 */
@Data
public class WorkItemBoardQuery {

    @Pattern(regexp = "mine|dept", message = "view must be mine or dept")
    private String view;

    private String deptId;
}
