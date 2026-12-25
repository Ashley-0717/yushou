package com.yushou.api.modules.workitem.service.impl;

import com.yushou.api.modules.common.support.NotImplemented;
import com.yushou.api.modules.common.vo.ConfirmationRefVO;
import com.yushou.api.modules.common.vo.TaskAcceptedVO;
import com.yushou.api.modules.workitem.dto.AddCommentRequest;
import com.yushou.api.modules.workitem.dto.CreateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.ExtractWorkItemsRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemRequest;
import com.yushou.api.modules.workitem.dto.UpdateWorkItemStatusRequest;
import com.yushou.api.modules.workitem.dto.WorkItemBoardQuery;
import com.yushou.api.modules.workitem.dto.WorkItemListQuery;
import com.yushou.api.modules.workitem.dto.WorkItemSyncRequest;
import com.yushou.api.modules.workitem.service.WorkItemService;
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentCreatedVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentVO;
import com.yushou.api.modules.workitem.vo.WorkItemDeleteVO;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import org.springframework.stereotype.Service;

/**
 * Step 1 契约骨架：WorkItemService 占位实现，所有方法明确抛出“未实现”（B0201）。
 * Step 5 将按 12.1~12.11 替换为基于 work_item / work_item_comment 表的真实实现。
 */
@Service
public class WorkItemServiceImpl implements WorkItemService {

    @Override
    public PageResult<WorkItemVO> list(WorkItemListQuery query) {
        throw NotImplemented.of("12.1 GET /api/work_items");
    }

    @Override
    public WorkItemVO create(CreateWorkItemRequest request) {
        throw NotImplemented.of("12.2 POST /api/work_items");
    }

    @Override
    public WorkItemBoardVO board(WorkItemBoardQuery query) {
        throw NotImplemented.of("12.3 GET /api/work_items/board");
    }

    @Override
    public TaskAcceptedVO extract(ExtractWorkItemsRequest request) {
        throw NotImplemented.of("12.4 POST /api/work_item_extractions");
    }

    @Override
    public WorkItemVO detail(String workItemId) {
        throw NotImplemented.of("12.5 GET /api/work_items/{workItemId}");
    }

    @Override
    public WorkItemVO update(String workItemId, UpdateWorkItemRequest request) {
        throw NotImplemented.of("12.6 PUT /api/work_items/{workItemId}");
    }

    @Override
    public WorkItemVO updateStatus(String workItemId, UpdateWorkItemStatusRequest request) {
        throw NotImplemented.of("12.7 PUT /api/work_items/{workItemId}/status");
    }

    @Override
    public WorkItemDeleteVO delete(String workItemId) {
        throw NotImplemented.of("12.8 DELETE /api/work_items/{workItemId}");
    }

    @Override
    public PageResult<WorkItemCommentVO> comments(String workItemId, PageQuery pageQuery) {
        throw NotImplemented.of("12.9 GET /api/work_items/{workItemId}/comments");
    }

    @Override
    public WorkItemCommentCreatedVO addComment(String workItemId, AddCommentRequest request) {
        throw NotImplemented.of("12.10 POST /api/work_items/{workItemId}/comments");
    }

    @Override
    public ConfirmationRefVO sync(WorkItemSyncRequest request) {
        throw NotImplemented.of("12.11 POST /api/work_item_syncs");
    }
}
