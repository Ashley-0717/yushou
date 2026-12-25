package com.yushou.api.modules.workitem.service;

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
import com.yushou.api.modules.workitem.vo.WorkItemBoardVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentCreatedVO;
import com.yushou.api.modules.workitem.vo.WorkItemCommentVO;
import com.yushou.api.modules.workitem.vo.WorkItemDeleteVO;
import com.yushou.api.modules.workitem.vo.WorkItemVO;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;

/**
 * 第十二章 任务协同（业务待办，12.1~12.11）业务接口。
 */
public interface WorkItemService {

    /** 12.1 待办列表（view 数据范围 + 重复 status 过滤 + 排序白名单） */
    PageResult<WorkItemVO> list(WorkItemListQuery query);

    /** 12.2 创建待办 */
    WorkItemVO create(CreateWorkItemRequest request);

    /** 12.3 待办看板 */
    WorkItemBoardVO board(WorkItemBoardQuery query);

    /** 12.4 从内容提取待办（异步任务，202；走 TaskPort，不直接落库） */
    TaskAcceptedVO extract(ExtractWorkItemsRequest request);

    /** 12.5 待办详情（含 commentCount） */
    WorkItemVO detail(String workItemId);

    /** 12.6 修改待办（version 乐观锁；已同步飞书置 PENDING_SYNC） */
    WorkItemVO update(String workItemId, UpdateWorkItemRequest request);

    /** 12.7 变更待办状态（流转校验；完成时写 completedAt） */
    WorkItemVO updateStatus(String workItemId, UpdateWorkItemStatusRequest request);

    /** 12.8 删除待办（逻辑删除，不自动删飞书任务） */
    WorkItemDeleteVO delete(String workItemId);

    /** 12.9 评论列表 */
    PageResult<WorkItemCommentVO> comments(String workItemId, PageQuery pageQuery);

    /** 12.10 添加评论 */
    WorkItemCommentCreatedVO addComment(String workItemId, AddCommentRequest request);

    /** 12.11 提交待办同步（两步确认 202；ConfirmationPort 创建 WORK_ITEM_SYNC） */
    ConfirmationRefVO sync(WorkItemSyncRequest request);
}
