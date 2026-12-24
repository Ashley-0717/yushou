package com.yushou.api.task.controller;

import com.yushou.common.api.PageResult;
import com.yushou.common.api.ApiResponse;
import com.yushou.api.task.dto.CreateTaskRequest;
import com.yushou.api.task.dto.StatusTransitionRequest;
import com.yushou.api.task.dto.TaskAcceptedResponse;
import com.yushou.api.task.dto.TaskDetailView;
import com.yushou.api.task.dto.TaskEventsResponse;
import com.yushou.api.task.dto.TaskStepView;
import com.yushou.api.task.dto.TaskSummaryView;
import com.yushou.api.task.dto.TaskTakeoverRequest;
import com.yushou.api.task.dto.TaskTakeoverResponse;
import com.yushou.api.task.dto.TaskTransitionResponse;
import com.yushou.api.task.service.TaskCenterService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.yushou.api.framework.idempotency.Idempotent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 第十三章任务中心与编排（13.1~13.8）。
 */
@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskCenterService taskCenterService;

    public TaskController(TaskCenterService taskCenterService) {
        this.taskCenterService = taskCenterService;
    }

    /** 13.1 手工创建任务 POST /api/tasks（HTTP 202） */
    @Idempotent
    @PostMapping
    public ResponseEntity<ApiResponse<TaskAcceptedResponse>> create(@RequestBody(required = false) CreateTaskRequest request) {
        TaskAcceptedResponse data = taskCenterService.create(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /** 13.2 任务列表 GET /api/tasks */
    @GetMapping
    public ApiResponse<PageResult<TaskSummaryView>> list(
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String scene,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String conversationId,
            @RequestParam(required = false) String createdFrom,
            @RequestParam(required = false) String createdTo,
            @RequestParam(required = false) Integer pageNum,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String sortBy,
            @RequestParam(required = false) String sortOrder,
            @RequestParam(required = false) String view) {
        return ApiResponse.ok(taskCenterService.list(status, scene, keyword, conversationId, createdFrom, createdTo,
                pageNum, pageSize, sortBy, sortOrder, view));
    }

    /** 13.3 任务详情 GET /api/tasks/{taskId} */
    @GetMapping("/{taskId}")
    public ApiResponse<TaskDetailView> detail(@PathVariable String taskId) {
        return ApiResponse.ok(taskCenterService.detail(taskId));
    }

    /** 13.4 任务步骤 GET /api/tasks/{taskId}/steps */
    @GetMapping("/{taskId}/steps")
    public ApiResponse<List<TaskStepView>> steps(@PathVariable String taskId) {
        return ApiResponse.ok(taskCenterService.steps(taskId));
    }

    /** 13.5 任务事件时间线 GET /api/tasks/{taskId}/events */
    @GetMapping("/{taskId}/events")
    public ApiResponse<TaskEventsResponse> events(@PathVariable String taskId,
                                             @RequestParam(required = false) String afterSeq,
                                             @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(taskCenterService.events(taskId, afterSeq, limit));
    }

    /** 13.6 任务 SSE 流 GET /api/tasks/{taskId}/stream */
    @GetMapping(value = "/{taskId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable String taskId,
                             @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        return taskCenterService.stream(taskId, lastEventId);
    }

    /** 13.7 任务状态流转 POST /api/tasks/{taskId}/status_transitions */
    @Idempotent
    @PostMapping("/{taskId}/status_transitions")
    public ApiResponse<TaskTransitionResponse> transition(@PathVariable String taskId,
                                                     @RequestBody(required = false) StatusTransitionRequest request) {
        return ApiResponse.ok(taskCenterService.transition(taskId, request));
    }

    /** 13.8 人工接管 POST /api/tasks/{taskId}/takeovers */
    @Idempotent
    @PostMapping("/{taskId}/takeovers")
    public ApiResponse<TaskTakeoverResponse> takeover(@PathVariable String taskId,
                                                 @RequestBody(required = false) TaskTakeoverRequest request) {
        return ApiResponse.ok(taskCenterService.takeover(taskId, request));
    }
}
