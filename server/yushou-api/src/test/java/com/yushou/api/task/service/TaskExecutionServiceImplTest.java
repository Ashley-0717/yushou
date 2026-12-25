package com.yushou.api.task.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.task.service.impl.TaskExecutionServiceImpl;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskEvent;
import com.yushou.model.entity.TaskStep;
import com.yushou.mapper.TaskEventMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskExecutionServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long TASK_ID = 9001L;

    private TaskMapper taskMapper;
    private TaskStepMapper stepMapper;
    private TaskEventMapper eventMapper;
    private ObjectMapper objectMapper;
    private TaskExecutionServiceImpl service;

    @BeforeEach
    void setUp() {
        taskMapper = mock(TaskMapper.class);
        stepMapper = mock(TaskStepMapper.class);
        eventMapper = mock(TaskEventMapper.class);
        objectMapper = new ObjectMapper();
        service = new TaskExecutionServiceImpl(taskMapper, stepMapper, eventMapper, objectMapper);
        when(eventMapper.insertEvent(any(TaskEvent.class))).thenAnswer(inv -> {
            TaskEvent record = inv.getArgument(0);
            record.setId(77L);
            return 1;
        });
    }

    private Task task(String status) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTenantId(TENANT_ID);
        t.setStatus(status);
        return t;
    }

    private TaskStep step(Long elapsedMs) {
        TaskStep s = new TaskStep();
        s.setElapsedMs(elapsedMs);
        return s;
    }

    /** 提取最近一次插入的事件（参数顺序：tenantId, taskId, eventType, data）。 */
    private TaskEvent lastEvent() {
        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper, org.mockito.Mockito.atLeastOnce()).insertEvent(captor.capture());
        List<TaskEvent> all = captor.getAllValues();
        return all.get(all.size() - 1);
    }

    private void verifyEvent(TaskEvent event, String type, String payloadFragment) {
        assertThat(event.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(event.getTaskId()).isEqualTo(TASK_ID);
        assertThat(event.getEventType()).isEqualTo(type);
        assertThat(event.getPayload()).contains(payloadFragment);
    }

    // ------------------------------------------------------------------ createTask

    @Test
    void createTaskGeneratesIdAndWritesStatusEvent() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", "hello");

        long id = service.createTask(TENANT_ID, 200L, "KNOWLEDGE_QA", "  标题  ",
                null, null, input, List.of("SUPERVISOR"));

        assertThat(id).isPositive();
        ArgumentCaptor<Long> idCaptor = ArgumentCaptor.forClass(Long.class);
        verify(taskMapper).insertTask(idCaptor.capture(), eq(TENANT_ID), eq(200L), eq("KNOWLEDGE_QA"),
                eq("  标题  "), isNull(), isNull(), eq("{\"text\":\"hello\"}"), eq("[\"SUPERVISOR\"]"));
        assertThat(idCaptor.getValue()).isEqualTo(id);

        TaskEvent created = lastEvent();
        assertThat(created.getTenantId()).isEqualTo(TENANT_ID);
        assertThat(created.getTaskId()).isEqualTo(id);
        assertThat(created.getEventType()).isEqualTo("task.status");
        assertThat(created.getPayload())
                .contains("\"status\":\"CREATED\"")
                .contains("\"previousStatus\":\"\"")
                .contains("\"occurredAt\":\"");
    }

    @Test
    void createTaskWithExplicitIdHandlesNullInputAndNullAgents() {
        long returned = service.createTask(TASK_ID, TENANT_ID, 200L, "TASK_COLLABORATION", null,
                900L, 800L, null, null);

        assertThat(returned).isEqualTo(TASK_ID);
        verify(taskMapper).insertTask(TASK_ID, TENANT_ID, 200L, "TASK_COLLABORATION", "",
                900L, 800L, "{}", "[]");
        verifyEvent(lastEvent(), "task.status", "\"taskId\":\"9001\"");
    }

    @Test
    void createTaskTruncatesLongTitle() {
        String longTitle = "标".repeat(200);
        service.createTask(TASK_ID, TENANT_ID, 200L, "KNOWLEDGE_QA", longTitle,
                null, null, Map.of(), List.of());

        verify(taskMapper).insertTask(eq(TASK_ID), eq(TENANT_ID), eq(200L), eq("KNOWLEDGE_QA"),
                eq("标".repeat(128)), isNull(), isNull(), anyString(), anyString());
    }

    // ------------------------------------------------------------------ transition 系列

    @Test
    void markPlanningRecordsPreviousStatusAndUsesEmptyStepCode() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(task("CREATED"));

        service.markPlanning(TASK_ID, TENANT_ID, 5);

        verify(taskMapper).updateStatus(TASK_ID, TENANT_ID, "PLANNING", 5, "");
        TaskEvent event = lastEvent();
        verifyEvent(event, "task.status", "\"status\":\"PLANNING\"");
        assertThat(event.getPayload()).contains("\"previousStatus\":\"CREATED\"");
    }

    @Test
    void markPlanningHandlesMissingTaskOrNullStatus() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);

        service.markPlanning(TASK_ID, TENANT_ID, 5);

        verify(taskMapper).updateStatus(TASK_ID, TENANT_ID, "PLANNING", 5, "");
        assertThat(lastEvent().getPayload()).contains("\"previousStatus\":\"\"");
    }

    @Test
    void markRunningPassesCurrentStepCode() {
        Task before = task("PLANNING");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before);

        service.markRunning(TASK_ID, TENANT_ID, 20, "COLLECT_DOC");

        verify(taskMapper).updateStatus(TASK_ID, TENANT_ID, "RUNNING", 20, "COLLECT_DOC");
        verifyEvent(lastEvent(), "task.status", "\"status\":\"RUNNING\"");
    }

    @Test
    void transitionToHandlesNullCurrentStepCode() {
        Task before = task("RUNNING");
        before.setStatus(null);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(before);

        service.transitionTo(TASK_ID, TENANT_ID, "PAUSED", 40, null);

        verify(taskMapper).updateStatus(TASK_ID, TENANT_ID, "PAUSED", 40, "");
        assertThat(lastEvent().getPayload()).contains("\"previousStatus\":\"\"");
    }

    // ------------------------------------------------------------------ 步骤相关

    @Test
    void addStepInsertsTruncatedSummaryAndDefaultsAgentCode() {
        long stepId = service.addStep(TENANT_ID, TASK_ID, 1, "PLAN_TASK", "解析任务",
                null, "x".repeat(600));

        assertThat(stepId).isPositive();
        verify(stepMapper).insertStep(stepId, TENANT_ID, TASK_ID, "PLAN_TASK", "解析任务", 1,
                "", "x".repeat(500));
    }

    @Test
    void addStepHandlesNullInputSummary() {
        long stepId = service.addStep(TENANT_ID, TASK_ID, 1, "S", "N", "A", null);

        verify(stepMapper).insertStep(stepId, TENANT_ID, TASK_ID, "S", "N", 1, "A", "");
    }

    @Test
    void startStepMarksRunningAndEmitsStepEvent() {
        service.startStep(TENANT_ID, TASK_ID, 501L, null, null);

        verify(stepMapper).startStep(501L, TENANT_ID);
        TaskEvent event = lastEvent();
        verifyEvent(event, "step.status", "\"status\":\"RUNNING\"");
        assertThat(event.getPayload())
                .contains("\"stepId\":\"501\"")
                .contains("\"stepCode\":\"\"")
                .contains("\"agentCode\":\"\"")
                .contains("\"elapsedMs\":0");
    }

    @Test
    void completeStepUsesElapsedFromSavedStep() {
        when(stepMapper.selectById(501L, TENANT_ID)).thenReturn(step(1234L));

        service.completeStep(TENANT_ID, TASK_ID, 501L, "PLAN_TASK", "SUPERVISOR", "完成");

        verify(stepMapper).finishStep(501L, TENANT_ID, "SUCCEEDED", "完成", "", "");
        TaskEvent event = lastEvent();
        verifyEvent(event, "step.status", "\"status\":\"SUCCEEDED\"");
        assertThat(event.getPayload()).contains("\"elapsedMs\":1234");
    }

    @Test
    void completeStepFallsBackToZeroElapsedWhenStepMissing() {
        when(stepMapper.selectById(501L, TENANT_ID)).thenReturn(null);

        service.completeStep(TENANT_ID, TASK_ID, 501L, "PLAN_TASK", "SUPERVISOR", "完成");

        assertThat(lastEvent().getPayload()).contains("\"elapsedMs\":0");
    }

    @Test
    void completeStepFallsBackToZeroElapsedWhenElapsedNull() {
        when(stepMapper.selectById(501L, TENANT_ID)).thenReturn(step(null));

        service.completeStep(TENANT_ID, TASK_ID, 501L, "PLAN_TASK", "SUPERVISOR", "完成");

        assertThat(lastEvent().getPayload()).contains("\"elapsedMs\":0");
    }

    @Test
    void failStepTruncatesErrorFieldsAndEmitsFailedEvent() {
        when(stepMapper.selectById(501L, TENANT_ID)).thenReturn(step(99L));

        service.failStep(TENANT_ID, TASK_ID, 501L, "PLAN_TASK", "SUPERVISOR",
                "y".repeat(600), "E".repeat(30), "m".repeat(600));

        verify(stepMapper).finishStep(501L, TENANT_ID, "FAILED", "y".repeat(500),
                "E".repeat(16), "m".repeat(500));
        verifyEvent(lastEvent(), "step.status", "\"status\":\"FAILED\"");
        assertThat(lastEvent().getPayload()).contains("\"elapsedMs\":99");
    }

    @Test
    void failStepHandlesNullStepAndNullArguments() {
        when(stepMapper.selectById(501L, TENANT_ID)).thenReturn(null);

        service.failStep(TENANT_ID, TASK_ID, 501L, "PLAN_TASK", null, null, null, null);

        verify(stepMapper).finishStep(501L, TENANT_ID, "FAILED", "", "", "");
        assertThat(lastEvent().getPayload()).contains("\"elapsedMs\":0");
    }

    // ------------------------------------------------------------------ completeTask / failTask

    @Test
    void completeTaskWritesTwoEventsAndTruncatesSummary() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID))
                .thenReturn(task("RUNNING"))
                .thenReturn(task("SUCCEEDED"));
        Task done = task("SUCCEEDED");
        done.setElapsedMs(4567L);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID))
                .thenReturn(task("RUNNING"))
                .thenReturn(done);

        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("answer", "ok");
        service.completeTask(TASK_ID, TENANT_ID, "r".repeat(5100), refs);

        verify(taskMapper).completeTask(TASK_ID, TENANT_ID, "r".repeat(5000), "{\"answer\":\"ok\"}");
        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        TaskEvent statusEvent = captor.getAllValues().get(0);
        TaskEvent completedEvent = captor.getAllValues().get(1);
        verifyEvent(statusEvent, "task.status", "\"status\":\"SUCCEEDED\"");
        assertThat(statusEvent.getPayload()).contains("\"previousStatus\":\"RUNNING\"");
        verifyEvent(completedEvent, "task.completed", "\"outputRefs\":{\"answer\":\"ok\"}");
        assertThat(completedEvent.getPayload()).contains("\"elapsedMs\":4567");
    }

    @Test
    void completeTaskHandlesNullRefsAndMissingBeforeAndAfter() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);

        service.completeTask(TASK_ID, TENANT_ID, null, null);

        verify(taskMapper).completeTask(TASK_ID, TENANT_ID, "", "{}");
        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        assertThat(captor.getAllValues().get(0).getPayload()).contains("\"previousStatus\":\"\"");
        assertThat(captor.getAllValues().get(1).getPayload()).contains("\"elapsedMs\":0");
    }

    @Test
    void failTaskWritesErrorAndTwoEvents() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID))
                .thenReturn(task("RUNNING"))
                .thenReturn(null);

        service.failTask(TASK_ID, TENANT_ID, null, null, null, true);

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).failTask(eq(TASK_ID), eq(TENANT_ID), errorCaptor.capture());
        assertThat(errorCaptor.getValue())
                .contains("\"errorCode\":\"B0001\"")
                .contains("\"errorMessage\":\"\"")
                .contains("\"userTip\":\"\"")
                .contains("\"retryable\":true");

        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        TaskEvent statusEvent = captor.getAllValues().get(0);
        TaskEvent failedEvent = captor.getAllValues().get(1);
        verifyEvent(statusEvent, "task.status", "\"status\":\"FAILED\"");
        assertThat(statusEvent.getPayload()).contains("\"previousStatus\":\"RUNNING\"");
        verifyEvent(failedEvent, "task.failed", "\"errorCode\":\"B0001\"");
        assertThat(failedEvent.getPayload()).contains("\"retryable\":true");
    }

    @Test
    void failTaskPreservesProvidedErrorFieldsAndElapsed() {
        Task after = task("FAILED");
        after.setElapsedMs(321L);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID))
                .thenReturn(task("RUNNING"))
                .thenReturn(after);

        service.failTask(TASK_ID, TENANT_ID, "A0402", "bad", "请检查输入", false);

        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskMapper).failTask(eq(TASK_ID), eq(TENANT_ID), errorCaptor.capture());
        assertThat(errorCaptor.getValue())
                .contains("\"errorCode\":\"A0402\"")
                .contains("\"errorMessage\":\"bad\"")
                .contains("\"userTip\":\"请检查输入\"")
                .contains("\"retryable\":false");

        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        assertThat(captor.getAllValues().get(0).getPayload()).contains("\"status\":\"FAILED\"");
        assertThat(captor.getAllValues().get(1).getPayload()).contains("\"retryable\":false");
    }

    // ------------------------------------------------------------------ appendEvent / 查询 / 异常

    @Test
    void appendEventReturnsGeneratedId() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("k", "v");

        long id = service.appendEvent(TENANT_ID, TASK_ID, "custom.event", data);

        assertThat(id).isEqualTo(77L);
        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper).insertEvent(captor.capture());
        assertThat(captor.getValue().getTenantId()).isEqualTo(TENANT_ID);
        assertThat(captor.getValue().getTaskId()).isEqualTo(TASK_ID);
        assertThat(captor.getValue().getEventType()).isEqualTo("custom.event");
        assertThat(captor.getValue().getPayload()).isEqualTo("{\"k\":\"v\"}");
    }

    @Test
    void appendEventHandlesNullDataAndMissingGeneratedId() {
        when(eventMapper.insertEvent(any(TaskEvent.class))).thenReturn(1);

        long id = service.appendEvent(TENANT_ID, TASK_ID, "custom.event", null);

        assertThat(id).isZero();
        ArgumentCaptor<TaskEvent> captor = ArgumentCaptor.forClass(TaskEvent.class);
        verify(eventMapper).insertEvent(captor.capture());
        assertThat(captor.getValue().getPayload()).isEqualTo("{}");
        assertThat(captor.getValue().getId()).isNull();
    }

    @Test
    void findTaskAndFindStepsDelegateToMappers() {
        Task t = task("RUNNING");
        List<TaskStep> steps = List.of(step(1L));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(t);
        when(stepMapper.selectByTask(TASK_ID, TENANT_ID)).thenReturn(steps);

        assertThat(service.findTask(TASK_ID, TENANT_ID)).isSameAs(t);
        assertThat(service.findSteps(TASK_ID, TENANT_ID)).isEqualTo(steps);
    }

    @Test
    void jsonSerializationFailureThrowsIllegalStateException() throws Exception {
        ObjectMapper failing = mock(ObjectMapper.class);
        when(failing.writeValueAsString(any())).thenThrow(new RuntimeException("boom"));
        TaskExecutionServiceImpl broken = new TaskExecutionServiceImpl(taskMapper, stepMapper, eventMapper, failing);

        assertThatThrownBy(() -> broken.appendEvent(TENANT_ID, TASK_ID, "x", Map.of("a", 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("json serialize failed");
    }

    @Test
    void transitionDoesNotEmitWhenMapperThrows() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> service.markPlanning(TASK_ID, TENANT_ID, 5))
                .isInstanceOf(RuntimeException.class);
        verify(taskMapper, never()).updateStatus(anyLong(), anyLong(), anyString(), anyInt(), anyString());
    }
}
