package com.yushou.api.task.service.impl;

import com.yushou.api.task.service.TaskExecutionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.model.entity.TaskEvent;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskStep;
import com.yushou.mapper.TaskEventMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务与事件流统一写入（第十三章任务中心的前置实现）：
 *  - 创建任务/步骤、维护状态机（CREATED→PLANNING→RUNNING→SUCCEEDED/FAILED）；
 *  - 每个状态变化写入 task_event，事件类型与载荷字段严格对齐接口文档 2.10（SSE 协议），
 *    后续 13.6 SSE 与 13.3 任务详情可直接读取 task / task_step / task_event；
 *  - 事件载荷只含摘要与引用，不写模型原文/敏感内容。
 */
@Service
public class TaskExecutionServiceImpl implements TaskExecutionService {

    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final TaskEventMapper eventMapper;
    private final ObjectMapper objectMapper;

    public TaskExecutionServiceImpl(TaskMapper taskMapper, TaskStepMapper stepMapper,
                                TaskEventMapper eventMapper, ObjectMapper objectMapper) {
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.eventMapper = eventMapper;
        this.objectMapper = objectMapper;
    }

    /** 创建任务（状态 CREATED）并记录 task.status 事件 */
    @Override
    public long createTask(long tenantId, long userId, String scene, String title,
                           Long conversationId, Long sourceMessageId,
                           Map<String, Object> input, List<String> agentCodes) {
        return createTask(SnowflakeIdGenerator.nextId(), tenantId, userId, scene, title,
                conversationId, sourceMessageId, input, agentCodes);
    }

    /**
     * 使用调用方预生成的 taskId 创建任务。
     * 适用于需要在同一事务内提前把 taskId 写入其他记录（如 document.parse_task_id / conversation_message.task_id）的场景。
     */
    @Override
    public long createTask(long taskId, long tenantId, long userId, String scene, String title,
                           Long conversationId, Long sourceMessageId,
                           Map<String, Object> input, List<String> agentCodes) {
        taskMapper.insertTask(taskId, tenantId, userId, scene, truncate(title, 128),
                conversationId, sourceMessageId,
                toJson(input == null ? Map.of() : input),
                toJson(agentCodes == null ? List.of() : agentCodes));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", String.valueOf(taskId));
        event.put("status", "CREATED");
        event.put("previousStatus", "");
        event.put("occurredAt", nowGmt());
        appendEvent(tenantId, taskId, "task.status", event);
        return taskId;
    }

    @Override
    public void markPlanning(long taskId, long tenantId, int progress) {
        transition(taskId, tenantId, "PLANNING", progress, "");
    }

    @Override
    public void markRunning(long taskId, long tenantId, int progress, String currentStepCode) {
        transition(taskId, tenantId, "RUNNING", progress, currentStepCode);
    }

    /** 供任务中心状态流转（13.7）复用：写入目标状态并追加 task.status 事件 */
    @Override
    public void transitionTo(long taskId, long tenantId, String status, int progress, String currentStepCode) {
        transition(taskId, tenantId, status, progress, currentStepCode);
    }

    private void transition(long taskId, long tenantId, String status, int progress, String currentStepCode) {
        Task before = taskMapper.selectTaskById(taskId, tenantId);
        String previous = before == null || before.getStatus() == null ? "" : before.getStatus();
        taskMapper.updateStatus(taskId, tenantId, status, progress, currentStepCode == null ? "" : currentStepCode);
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", String.valueOf(taskId));
        event.put("status", status);
        event.put("previousStatus", previous);
        event.put("occurredAt", nowGmt());
        appendEvent(tenantId, taskId, "task.status", event);
    }

    /** 新建一步骤（PENDING），返回 stepId */
    @Override
    public long addStep(long tenantId, long taskId, int seq, String stepCode, String stepName,
                        String agentCode, String inputSummary) {
        long stepId = SnowflakeIdGenerator.nextId();
        stepMapper.insertStep(stepId, tenantId, taskId, stepCode, stepName, seq,
                agentCode == null ? "" : agentCode, truncate(inputSummary, 500));
        return stepId;
    }

    @Override
    public void startStep(long tenantId, long taskId, long stepId, String stepCode, String agentCode) {
        stepMapper.startStep(stepId, tenantId);
        emitStepEvent(tenantId, taskId, stepId, stepCode, "RUNNING", agentCode, 0L);
    }

    @Override
    public void completeStep(long tenantId, long taskId, long stepId, String stepCode,
                             String agentCode, String outputSummary) {
        stepMapper.finishStep(stepId, tenantId, "SUCCEEDED", truncate(outputSummary, 500), "", "");
        TaskStep step = stepMapper.selectById(stepId, tenantId);
        emitStepEvent(tenantId, taskId, stepId, stepCode, "SUCCEEDED", agentCode,
                step == null || step.getElapsedMs() == null ? 0L : step.getElapsedMs());
    }

    @Override
    public void failStep(long tenantId, long taskId, long stepId, String stepCode, String agentCode,
                         String outputSummary, String errorCode, String errorMessage) {
        stepMapper.finishStep(stepId, tenantId, "FAILED", truncate(outputSummary, 500),
                truncate(errorCode, 16), truncate(errorMessage, 500));
        TaskStep step = stepMapper.selectById(stepId, tenantId);
        emitStepEvent(tenantId, taskId, stepId, stepCode, "FAILED", agentCode,
                step == null || step.getElapsedMs() == null ? 0L : step.getElapsedMs());
    }

    private void emitStepEvent(long tenantId, long taskId, long stepId, String stepCode,
                               String status, String agentCode, long elapsedMs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("taskId", String.valueOf(taskId));
        event.put("stepId", String.valueOf(stepId));
        event.put("stepCode", stepCode == null ? "" : stepCode);
        event.put("status", status);
        event.put("agentCode", agentCode == null ? "" : agentCode);
        event.put("elapsedMs", elapsedMs);
        appendEvent(tenantId, taskId, "step.status", event);
    }

    @Override
    public void completeTask(long taskId, long tenantId, String resultSummary, Map<String, Object> outputRefs) {
        Task before = taskMapper.selectTaskById(taskId, tenantId);
        String previousStatus = before == null || before.getStatus() == null ? "" : before.getStatus();
        Map<String, Object> refs = outputRefs == null ? Map.of() : outputRefs;
        taskMapper.completeTask(taskId, tenantId, truncate(resultSummary, 5000), toJson(refs));
        Task after = taskMapper.selectTaskById(taskId, tenantId);
        long elapsed = after == null || after.getElapsedMs() == null ? 0L : after.getElapsedMs();
        Map<String, Object> statusEvent = new LinkedHashMap<>();
        statusEvent.put("taskId", String.valueOf(taskId));
        statusEvent.put("status", "SUCCEEDED");
        statusEvent.put("previousStatus", previousStatus);
        statusEvent.put("occurredAt", nowGmt());
        appendEvent(tenantId, taskId, "task.status", statusEvent);

        Map<String, Object> completed = new LinkedHashMap<>();
        completed.put("taskId", String.valueOf(taskId));
        completed.put("outputRefs", refs);
        completed.put("elapsedMs", elapsed);
        appendEvent(tenantId, taskId, "task.completed", completed);
    }

    @Override
    public void failTask(long taskId, long tenantId, String errorCode, String errorMessage,
                         String userTip, boolean retryable) {
        Task before = taskMapper.selectTaskById(taskId, tenantId);
        String previousStatus = before == null || before.getStatus() == null ? "" : before.getStatus();
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("errorCode", errorCode == null ? "B0001" : errorCode);
        error.put("errorMessage", errorMessage == null ? "" : errorMessage);
        error.put("userTip", userTip == null ? "" : userTip);
        error.put("retryable", retryable);
        taskMapper.failTask(taskId, tenantId, toJson(error));
        Task after = taskMapper.selectTaskById(taskId, tenantId);
        long elapsed = after == null || after.getElapsedMs() == null ? 0L : after.getElapsedMs();

        Map<String, Object> statusEvent = new LinkedHashMap<>();
        statusEvent.put("taskId", String.valueOf(taskId));
        statusEvent.put("status", "FAILED");
        statusEvent.put("previousStatus", previousStatus);
        statusEvent.put("occurredAt", nowGmt());
        appendEvent(tenantId, taskId, "task.status", statusEvent);

        Map<String, Object> failed = new LinkedHashMap<>();
        failed.put("taskId", String.valueOf(taskId));
        failed.put("errorCode", error.get("errorCode"));
        failed.put("errorMessage", error.get("errorMessage"));
        failed.put("userTip", error.get("userTip"));
        failed.put("retryable", retryable);
        appendEvent(tenantId, taskId, "task.failed", failed);
    }

    /** 追加任务事件（SSE 可重放），返回事件 id */
    @Override
    public long appendEvent(long tenantId, long taskId, String eventType, Map<String, Object> data) {
        TaskEvent record = new TaskEvent();
        record.setTenantId(tenantId);
        record.setTaskId(taskId);
        record.setEventType(eventType);
        record.setPayload(toJson(data == null ? Map.of() : data));
        eventMapper.insertEvent(record);
        return record.getId() == null ? 0L : record.getId();
    }

    @Override
    public Task findTask(long taskId, long tenantId) {
        return taskMapper.selectTaskById(taskId, tenantId);
    }

    @Override
    public List<TaskStep> findSteps(long taskId, long tenantId) {
        return stepMapper.selectByTask(taskId, tenantId);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    private static String nowGmt() {
        return TimeFormat.gmt(OffsetDateTime.now(ZoneOffset.UTC));
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
