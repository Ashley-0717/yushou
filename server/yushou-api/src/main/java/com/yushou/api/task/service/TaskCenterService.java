package com.yushou.api.task.service;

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
import com.yushou.common.api.PageResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 第十三章任务中心：13.1 创建任务、13.2 列表、13.3 详情、13.4 步骤、13.5 事件时间线、
 * 13.6 SSE 流、13.7 状态流转、13.8 人工接管。
 */
public interface TaskCenterService {

    TaskAcceptedResponse create(CreateTaskRequest request);

    PageResult<TaskSummaryView> list(List<String> statusRaw, String sceneRaw, String keyword,
                                     String conversationIdRaw, String createdFromRaw, String createdToRaw,
                                     Integer pageNum, Integer pageSize, String sortByRaw,
                                     String sortOrderRaw, String viewRaw);

    TaskDetailView detail(String taskIdRaw);

    List<TaskStepView> steps(String taskIdRaw);

    TaskEventsResponse events(String taskIdRaw, String afterSeqRaw, Integer limitRaw);

    SseEmitter stream(String taskIdRaw, String lastEventIdRaw);

    TaskTransitionResponse transition(String taskIdRaw, StatusTransitionRequest request);

    TaskTakeoverResponse takeover(String taskIdRaw, TaskTakeoverRequest request);
}
