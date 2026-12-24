package com.yushou.api.modules.workitem.controller;

import com.yushou.api.framework.auth.RequirePermissions;
import com.yushou.api.framework.idempotency.Idempotent;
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
import com.yushou.common.api.ApiResponse;
import com.yushou.common.api.PageQuery;
import com.yushou.common.api.PageResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/**
 * 第十二章 任务协同（业务待办）接口（12.1~12.11）。
 *
 * <p>读接口需要 work_item:read，写接口需要 work_item:manage；写接口统一 {@link Idempotent}。
 * 12.4 提取与 12.11 同步分别返回 202（任务已受理 / 已进入待确认），不直接落库或调飞书。</p>
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Validated
public class WorkItemController {

    /** 12.1 允许的排序字段 */
    private static final Set<String> WORK_ITEM_SORT_FIELDS = PageQuery.allow("dueTime", "createdAt", "updatedAt");
    /** 12.9 允许的排序字段 */
    private static final Set<String> COMMENT_SORT_FIELDS = PageQuery.allow("createdAt");

    private final WorkItemService workItemService;

    /** 12.1 查询待办列表 */
    @GetMapping("/work_items")
    @RequirePermissions("work_item:read")
    public ApiResponse<PageResult<WorkItemVO>> list(@Valid WorkItemListQuery query) {
        query.validate();
        query.requireAllowedSortBy(WORK_ITEM_SORT_FIELDS);
        return ApiResponse.ok(workItemService.list(query));
    }

    /** 12.2 创建待办 */
    @PostMapping("/work_items")
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<WorkItemVO> create(@Valid @RequestBody CreateWorkItemRequest request) {
        return ApiResponse.ok(workItemService.create(request));
    }

    /** 12.3 待办看板 */
    @GetMapping("/work_items/board")
    @RequirePermissions("work_item:read")
    public ApiResponse<WorkItemBoardVO> board(@Valid WorkItemBoardQuery query) {
        return ApiResponse.ok(workItemService.board(query));
    }

    /** 12.4 从内容提取待办（异步任务，202） */
    @PostMapping("/work_item_extractions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<TaskAcceptedVO> extract(@Valid @RequestBody ExtractWorkItemsRequest request) {
        return ApiResponse.ok(workItemService.extract(request));
    }

    /** 12.5 待办详情 */
    @GetMapping("/work_items/{workItemId}")
    @RequirePermissions("work_item:read")
    public ApiResponse<WorkItemVO> detail(@PathVariable String workItemId) {
        return ApiResponse.ok(workItemService.detail(workItemId));
    }

    /** 12.6 修改待办 */
    @PutMapping("/work_items/{workItemId}")
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<WorkItemVO> update(
            @PathVariable String workItemId,
            @Valid @RequestBody UpdateWorkItemRequest request) {
        return ApiResponse.ok(workItemService.update(workItemId, request));
    }

    /** 12.7 变更待办状态 */
    @PutMapping("/work_items/{workItemId}/status")
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<WorkItemVO> updateStatus(
            @PathVariable String workItemId,
            @Valid @RequestBody UpdateWorkItemStatusRequest request) {
        return ApiResponse.ok(workItemService.updateStatus(workItemId, request));
    }

    /** 12.8 删除待办（逻辑删除，不自动删飞书任务） */
    @DeleteMapping("/work_items/{workItemId}")
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<WorkItemDeleteVO> delete(@PathVariable String workItemId) {
        return ApiResponse.ok(workItemService.delete(workItemId));
    }

    /** 12.9 评论列表 */
    @GetMapping("/work_items/{workItemId}/comments")
    @RequirePermissions("work_item:read")
    public ApiResponse<PageResult<WorkItemCommentVO>> comments(
            @PathVariable String workItemId, PageQuery pageQuery) {
        pageQuery.validate();
        pageQuery.requireAllowedSortBy(COMMENT_SORT_FIELDS);
        return ApiResponse.ok(workItemService.comments(workItemId, pageQuery));
    }

    /** 12.10 添加评论 */
    @PostMapping("/work_items/{workItemId}/comments")
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<WorkItemCommentCreatedVO> addComment(
            @PathVariable String workItemId,
            @Valid @RequestBody AddCommentRequest request) {
        return ApiResponse.ok(workItemService.addComment(workItemId, request));
    }

    /** 12.11 提交待办同步（两步确认，202） */
    @PostMapping("/work_item_syncs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Idempotent
    @RequirePermissions("work_item:manage")
    public ApiResponse<ConfirmationRefVO> sync(@Valid @RequestBody WorkItemSyncRequest request) {
        return ApiResponse.ok(workItemService.sync(request));
    }
}
