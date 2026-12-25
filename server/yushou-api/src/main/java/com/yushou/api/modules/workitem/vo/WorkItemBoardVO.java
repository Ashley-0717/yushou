package com.yushou.api.modules.workitem.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 12.3 待办看板响应：{summary, columns}。 */
@Data
public class WorkItemBoardVO {
    private WorkItemBoardSummaryVO summary = new WorkItemBoardSummaryVO();
    private List<WorkItemBoardColumnVO> columns = new ArrayList<>();
}
