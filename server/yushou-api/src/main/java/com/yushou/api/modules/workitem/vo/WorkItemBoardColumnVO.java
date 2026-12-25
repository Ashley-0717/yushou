package com.yushou.api.modules.workitem.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 看板列：{status, count, items}；列按状态 TODO/DOING/DONE 排列。 */
@Data
public class WorkItemBoardColumnVO {
    private String status = "";
    private Integer count = 0;
    private List<WorkItemBriefVO> items = new ArrayList<>();
}
