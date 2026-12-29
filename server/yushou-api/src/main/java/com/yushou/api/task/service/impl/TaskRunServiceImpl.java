package com.yushou.api.task.service.impl;

import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskRunService;
import com.yushou.api.task.service.TaskSceneHandler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.common.exception.BizException;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.util.SnowflakeIdGenerator;
import com.yushou.api.util.TimeFormat;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.model.entity.Task;
import com.yushou.model.entity.TaskStep;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 13.1 手工创建任务的执行器（异步）。
 *
 * <p>各场景优先调用 {@link QwenService}（配置了 {@code yushou.qwen.api-key} 时）：
 * 知识问答做 RAG 回答、文档处理生成摘要、会议纪要整理要点与待办、日程管理生成日程建议、
 * 任务协作抽取建议待办；未配置密钥或模型调用失败时回退到本地检索/摘录/场景引导。
 * 涉及对外动作的场景（日程管理、任务协作）进入 {@code WAITING_CONFIRM} 并生成
 * {@code APPROVAL_SUBMIT} 确认单，确认通过后由确认执行器完成任务。</p>
 *
 * <p>执行期间登记线程，暂停/取消/接管时由 {@link #interrupt(long)} 触发中断，
 * 在步骤边界与耗时操作前后检查中断状态，协作退出并跳过未完成步骤。</p>
 */
@Service
public class TaskRunServiceImpl implements TaskRunService {

    private static final Logger log = LoggerFactory.getLogger(TaskRunServiceImpl.class);

    private static final int MAX_CITATIONS = 8;
    private static final int SEARCH_TOP_K = 5;
    private static final int MAX_KBS = 50;
    private static final int QUOTE_CHARS = 200;
    private static final long PAUSE_WAIT_TIMEOUT_MS = 120_000L;
    private static final int MODEL_INPUT_CHARS = 12_000;
    private static final int CONFIRMATION_TTL_HOURS = 24;
    private static final String CONFIRMATION_TYPE_APPROVAL = "APPROVAL_SUBMIT";

    private final TaskExecutionService taskExecution;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KbSearchService kbSearchService;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;
    private final List<TaskSceneHandler> sceneHandlers;
    private final QwenService qwenService;
    private final QwenProperties qwenProperties;
    private final ConfirmationMapper confirmationMapper;
    private final Set<Long> activeTasks = ConcurrentHashMap.newKeySet();
    private final Map<Long, Thread> runningThreads = new ConcurrentHashMap<>();

    public TaskRunServiceImpl(TaskExecutionService taskExecution,
                          TaskMapper taskMapper,
                          TaskStepMapper stepMapper,
                          DocumentMapper documentMapper,
                          KnowledgeBaseMapper kbMapper,
                          KbSearchService kbSearchService,
                          ObjectMapper objectMapper,
                          @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor,
                          List<TaskSceneHandler> sceneHandlers,
                          QwenService qwenService,
                          QwenProperties qwenProperties,
                          ConfirmationMapper confirmationMapper) {
        this.taskExecution = taskExecution;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.documentMapper = documentMapper;
        this.kbMapper = kbMapper;
        this.kbSearchService = kbSearchService;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
        this.sceneHandlers = sceneHandlers == null ? List.of() : List.copyOf(sceneHandlers);
        this.qwenService = qwenService;
        this.qwenProperties = qwenProperties;
        this.confirmationMapper = confirmationMapper;
    }

    /** 提交任务执行；同一任务已有活跃线程时跳过，避免重复执行 */
    @Override
    public void submit(long taskId, long tenantId, long userId, UserPrincipal actor, String scene, String traceId) {
        if (!activeTasks.add(taskId)) {
            return;
        }
        try {
            taskExecutor.execute(() -> {
                if (StringUtils.hasText(traceId)) {
                    MDC.put("traceId", traceId);
                }
                runningThreads.put(taskId, Thread.currentThread());
                try {
                    run(taskId, tenantId, userId, actor, scene);
                } catch (Exception e) {
                    log.error("generic task run unexpected error, taskId={}", taskId, e);
                } finally {
                    runningThreads.remove(taskId, Thread.currentThread());
                    activeTasks.remove(taskId);
                    Thread.interrupted();
                    MDC.remove("traceId");
                }
            });
        } catch (Exception e) {
            activeTasks.remove(taskId);
            log.error("submit generic task failed, taskId={}", taskId, e);
        }
    }

    @Override
    public boolean isActive(long taskId) {
        return activeTasks.contains(taskId);
    }

    @Override
    public void interrupt(long taskId) {
        Thread worker = runningThreads.get(taskId);
        if (worker != null && worker != Thread.currentThread()) {
            worker.interrupt();
        }
    }

    private void run(long taskId, long tenantId, long userId, UserPrincipal actor, String scene) {
        String mainCode = stepCodeOf(scene);
        String mainName = stepNameOf(scene);
        String agentCode = agentCodeOf(scene);
        long planStepId = -1L;
        long mainStepId = -1L;
        try {
            if (!waitRunnable(taskId, tenantId)) {
                return;
            }
            checkRunnable(taskId, tenantId);
            Task current = taskMapper.selectTaskById(taskId, tenantId);
            if (current == null) {
                return;
            }
            if ("CREATED".equals(current.getStatus())) {
                taskExecution.markPlanning(taskId, tenantId, 5);
            }
            Map<String, Object> input = parseMap(current.getInput());
            int seq = stepMapper.maxSeq(taskId, tenantId);

            planStepId = taskExecution.addStep(tenantId, taskId, seq + 1, "PLAN_TASK",
                    "解析任务输入与场景要求", "SUPERVISOR", truncate("场景：" + scene + "；" + inputPreview(input), 500));
            taskExecution.startStep(tenantId, taskId, planStepId, "PLAN_TASK", "SUPERVISOR");
            checkRunnable(taskId, tenantId);
            taskExecution.completeStep(tenantId, taskId, planStepId, "PLAN_TASK", "SUPERVISOR",
                    "已识别场景 " + scene + " 并准备执行");

            if (!waitRunnable(taskId, tenantId)) {
                return;
            }
            checkRunnable(taskId, tenantId);
            taskExecution.markRunning(taskId, tenantId, 20, mainCode);
            mainStepId = taskExecution.addStep(tenantId, taskId, seq + 2, mainCode, mainName, agentCode,
                    truncate(inputPreview(input), 500));
            taskExecution.startStep(tenantId, taskId, mainStepId, mainCode, agentCode);

            RunResult result = buildResult(taskId, scene, input, tenantId, userId, actor);
            checkRunnable(taskId, tenantId);

            if (result.awaitConfirmation()) {
                awaitConfirmation(taskId, tenantId, userId, current, mainStepId, mainCode, agentCode, scene, result);
                return;
            }

            taskExecution.completeStep(tenantId, taskId, mainStepId, mainCode, agentCode,
                    truncate(result.summary(), 500));
            checkRunnable(taskId, tenantId);
            Map<String, Object> outputRefs = new LinkedHashMap<>();
            if (input.get("conversationId") != null) {
                outputRefs.put("conversationId", String.valueOf(input.get("conversationId")));
            }
            outputRefs.putAll(result.outputRefs());
            taskExecution.completeTask(taskId, tenantId, truncate(result.summary(), 5000), outputRefs);
        } catch (TaskAbortedException e) {
            abortRun(taskId, tenantId, planStepId, mainStepId, mainCode, agentCode);
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted() || isAbortState(taskId, tenantId)) {
                abortRun(taskId, tenantId, planStepId, mainStepId, mainCode, agentCode);
                return;
            }
            log.warn("generic task failed, taskId={}, scene={}", taskId, scene, e);
            String errorCode = "B0001";
            String errorMessage = truncate(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), 500);
            String userTip = "任务执行失败，请稍后重试。";
            boolean retryable = true;
            if (e instanceof BizException be) {
                errorCode = be.getErrorCode();
                errorMessage = truncate(be.getMessage(), 500);
                userTip = be.getUserTip();
                retryable = !"A0402".equals(errorCode) && !"A0301".equals(errorCode) && !"A0302".equals(errorCode);
            }
            try {
                Task latest = taskMapper.selectTaskById(taskId, tenantId);
                if (latest != null && isTerminal(latest.getStatus())) {
                    return;
                }
                if (mainStepId > 0) {
                    taskExecution.failStep(tenantId, taskId, mainStepId, mainCode, agentCode,
                            errorMessage, errorCode, errorMessage);
                } else if (planStepId > 0) {
                    taskExecution.failStep(tenantId, taskId, planStepId, "PLAN_TASK", "SUPERVISOR",
                            errorMessage, errorCode, errorMessage);
                }
                stepMapper.skipPendingSteps(taskId, tenantId);
                taskExecution.failTask(taskId, tenantId, errorCode, errorMessage, userTip, retryable);
            } catch (Exception ex) {
                log.warn("mark generic task failed error, taskId={}", taskId, ex);
            }
        }
    }

    /** 任务被暂停/取消/接管：中断当前执行线程后协作退出，不把任务标记为失败 */
    private void abortRun(long taskId, long tenantId, long planStepId, long mainStepId,
                          String mainCode, String agentCode) {
        Thread.interrupted();
        Task latest = taskMapper.selectTaskById(taskId, tenantId);
        String status = latest == null ? "" : latest.getStatus();
        String reason;
        if ("CANCELLED".equals(status)) {
            reason = "任务已取消";
        } else if ("PAUSED".equals(status)) {
            reason = Boolean.TRUE.equals(latest.getTakenOverFlag()) ? "任务已被人工接管" : "任务已暂停";
        } else if (latest == null || isTerminal(status)) {
            return;
        } else {
            reason = "任务已中止";
        }
        long stepId = 0L;
        String stepCode = mainCode;
        String stepAgent = agentCode;
        if (mainStepId > 0) {
            stepId = mainStepId;
        } else if (planStepId > 0) {
            stepId = planStepId;
            stepCode = "PLAN_TASK";
            stepAgent = "SUPERVISOR";
        }
        if (stepId > 0) {
            try {
                TaskStep step = stepMapper.selectById(stepId, tenantId);
                if (step != null && "RUNNING".equals(step.getStatus())) {
                    stepMapper.finishStep(stepId, tenantId, "SKIPPED", "", "", reason);
                    Map<String, Object> event = new LinkedHashMap<>();
                    event.put("taskId", String.valueOf(taskId));
                    event.put("stepId", String.valueOf(stepId));
                    event.put("stepCode", stepCode);
                    event.put("status", "SKIPPED");
                    event.put("agentCode", stepAgent);
                    event.put("elapsedMs", step.getElapsedMs() == null ? 0L : step.getElapsedMs());
                    taskExecution.appendEvent(tenantId, taskId, "step.status", event);
                }
            } catch (Exception e) {
                log.warn("mark aborted step skipped failed, taskId={}, stepId={}", taskId, stepId, e);
            }
        }
    }

    /** 生成 APPROVAL_SUBMIT 确认单，任务与步骤进入 WAITING_CONFIRM，等待用户在确认中心审批 */
    private void awaitConfirmation(long taskId, long tenantId, long userId, Task current, long mainStepId,
                                   String mainCode, String agentCode, String scene, RunResult result) {
        long confirmationId = SnowflakeIdGenerator.nextId();
        OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusHours(CONFIRMATION_TTL_HOURS);
        String title = truncate("确认任务结果：" + sceneDisplayName(scene) + " - " + nullToEmpty(current.getTitle()), 128);
        String summary = truncate(result.summary(), 300);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scene", scene);
        payload.put("taskId", String.valueOf(taskId));
        payload.put("stepId", String.valueOf(mainStepId));
        payload.put("taskTitle", nullToEmpty(current.getTitle()));
        payload.put("summary", summary);
        payload.put("outputRefs", result.outputRefs());
        if (confirmationMapper == null) {
            throw new IllegalStateException("confirmation mapper is not available");
        }
        confirmationMapper.insertTaskConfirmation(confirmationId, tenantId, CONFIRMATION_TYPE_APPROVAL,
                taskId, mainStepId, userId, title, summary, toJson(payload), "LOW", expiresAt);
        taskMapper.updateResult(taskId, tenantId, truncate(result.summary(), 5000), toJson(result.outputRefs()));
        stepMapper.markWaitingConfirm(mainStepId, tenantId, confirmationId);

        Map<String, Object> stepEvent = new LinkedHashMap<>();
        stepEvent.put("taskId", String.valueOf(taskId));
        stepEvent.put("stepId", String.valueOf(mainStepId));
        stepEvent.put("stepCode", mainCode);
        stepEvent.put("status", "WAITING_CONFIRM");
        stepEvent.put("agentCode", agentCode);
        stepEvent.put("elapsedMs", 0L);
        taskExecution.appendEvent(tenantId, taskId, "step.status", stepEvent);

        taskExecution.transitionTo(taskId, tenantId, "WAITING_CONFIRM", 80, mainCode);

        Map<String, Object> confirmEvent = new LinkedHashMap<>();
        confirmEvent.put("taskId", String.valueOf(taskId));
        confirmEvent.put("confirmationId", String.valueOf(confirmationId));
        confirmEvent.put("confirmationType", CONFIRMATION_TYPE_APPROVAL);
        confirmEvent.put("title", title);
        confirmEvent.put("summary", summary);
        confirmEvent.put("expiresAt", TimeFormat.gmt(expiresAt));
        taskExecution.appendEvent(tenantId, taskId, "confirmation.required", confirmEvent);
    }

    /** 检查任务是否被中断/暂停/取消/接管，若是则抛 TaskAbortedException 让执行线程退出 */
    private void checkRunnable(long taskId, long tenantId) {
        if (Thread.currentThread().isInterrupted()) {
            throw new TaskAbortedException("interrupted");
        }
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        if (task == null) {
            throw new TaskAbortedException("task missing");
        }
        String status = task.getStatus();
        if (isTerminal(status) || "PAUSED".equals(status) || Boolean.TRUE.equals(task.getTakenOverFlag())) {
            throw new TaskAbortedException("task state=" + status);
        }
    }

    private boolean isAbortState(long taskId, long tenantId) {
        Task task = taskMapper.selectTaskById(taskId, tenantId);
        if (task == null) {
            return true;
        }
        String status = task.getStatus();
        return isTerminal(status) || "PAUSED".equals(status) || Boolean.TRUE.equals(task.getTakenOverFlag());
    }

    /** 若任务被暂停（非人工接管）则等待恢复；取消/终态/接管/中断返回 false */
    private boolean waitRunnable(long taskId, long tenantId) {
        long deadline = System.currentTimeMillis() + PAUSE_WAIT_TIMEOUT_MS;
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                return false;
            }
            Task task = taskMapper.selectTaskById(taskId, tenantId);
            if (task == null) {
                return false;
            }
            String status = task.getStatus();
            if (isTerminal(status)) {
                return false;
            }
            if ("PAUSED".equals(status)) {
                if (Boolean.TRUE.equals(task.getTakenOverFlag())) {
                    return false;
                }
                if (System.currentTimeMillis() > deadline) {
                    return false;
                }
                try {
                    Thread.sleep(200L);
                } catch (InterruptedException ie) {
                    Thread.interrupted();
                    return false;
                }
                continue;
            }
            return true;
        }
    }

    private static boolean isTerminal(String status) {
        return "SUCCEEDED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status);
    }

    // ------------------------------------------------------------------ 场景结果生成（大模型优先，本地降级）

    private RunResult buildResult(long taskId, String scene, Map<String, Object> input,
                                  long tenantId, long userId, UserPrincipal actor) {
        for (TaskSceneHandler handler : sceneHandlers) {
            if (handler != null && handler.supports(scene, input)) {
                TaskSceneHandler.Result handled = handler.handle(new TaskSceneHandler.Context(
                        taskId, tenantId, userId, actor, scene, input));
                String summary = handled == null ? "" : nullToEmpty(handled.summary());
                Map<String, Object> refs = handled == null || handled.outputRefs() == null
                        ? Map.of() : handled.outputRefs();
                return new RunResult(summary, refs, false);
            }
        }
        return switch (scene) {
            case "KNOWLEDGE_QA" -> buildKnowledgeResult(taskId, input, tenantId, userId, actor);
            case "DOCUMENT_PROCESSING" -> buildDocumentResult(taskId, input, tenantId);
            case "MEETING_MINUTES" -> buildMeetingResult(taskId, input, tenantId);
            case "SCHEDULE_MANAGEMENT" -> buildScheduleResult(taskId, input, tenantId);
            case "TASK_COLLABORATION" -> buildCollaborationResult(taskId, input, tenantId);
            default -> buildSceneGuidance(scene, input);
        };
    }

    private RunResult buildKnowledgeResult(long taskId, Map<String, Object> input, long tenantId,
                                           long userId, UserPrincipal actor) {
        String query = stringValue(input.get("text"));
        if (!StringUtils.hasText(query)) {
            String answer = "任务输入未包含具体问题，请提供需要检索的知识问答内容。";
            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("answer", answer);
            refs.put("citations", List.of());
            return new RunResult(answer, refs);
        }
        List<KnowledgeBase> kbs = resolveSearchKbs(input, tenantId, userId, actor);
        Map<String, SearchChunk> merged = new LinkedHashMap<>();
        for (KnowledgeBase kb : kbs) {
            checkRunnable(taskId, tenantId);
            List<SearchChunk> chunks;
            try {
                chunks = kbSearchService.searchForUser(actor, kb, query, SEARCH_TOP_K);
            } catch (Exception e) {
                log.warn("kb search failed in task, kbId={}", kb.getId(), e);
                continue;
            }
            for (SearchChunk chunk : chunks) {
                if (chunk == null || !StringUtils.hasText(chunk.content()) || chunk.chunkId() == null) {
                    continue;
                }
                merged.putIfAbsent(chunk.chunkId(), chunk);
            }
        }
        List<SearchChunk> ranked = new ArrayList<>(merged.values());
        ranked.sort(Comparator.comparingDouble((SearchChunk c) -> parseScore(c.score())).reversed()
                .thenComparing(c -> c.chunkId() == null ? "" : c.chunkId()));
        if (ranked.size() > MAX_CITATIONS) {
            ranked = ranked.subList(0, MAX_CITATIONS);
        }
        if (ranked.isEmpty()) {
            String answer = "未在可检索的知识库范围内找到与该问题直接相关的内容。"
                    + "建议补充关键词、确认相关文档已解析入索引，或检查知识库访问权限。";
            Map<String, Object> refs = new LinkedHashMap<>();
            refs.put("answer", answer);
            refs.put("citations", List.of());
            refs.put("answerMode", "LOCAL");
            return new RunResult(answer, refs);
        }
        List<Map<String, Object>> citations = new ArrayList<>();
        StringBuilder sb = new StringBuilder("根据知识库检索结果，整理如下：\n");
        int index = 1;
        for (SearchChunk chunk : ranked) {
            String quote = truncate(normalizeSpace(chunk.content()), QUOTE_CHARS);
            Map<String, Object> citation = new LinkedHashMap<>();
            citation.put("index", index);
            citation.put("documentId", nullToEmpty(chunk.documentId()));
            citation.put("documentName", nullToEmpty(chunk.documentName()));
            citation.put("chunkId", nullToEmpty(chunk.chunkId()));
            citation.put("pageNo", chunk.pageNo());
            citation.put("sectionPath", nullToEmpty(chunk.sectionPath()));
            citation.put("quote", quote);
            citation.put("effectiveDate", nullToEmpty(chunk.effectiveDate()));
            citations.add(citation);
            String section = normalizeSpace(chunk.sectionPath());
            sb.append(index).append(". ").append(quote)
                    .append("（来源：《").append(nullToEmpty(chunk.documentName())).append("》第 ")
                    .append(chunk.pageNo()).append(" 页")
                    .append(section.isEmpty() ? "" : " " + section)
                    .append(" [").append(index).append("]）\n");
            index++;
        }
        sb.append("\n以上内容均来自你可访问的知识库文档，请以原文为准。");
        String answer = sb.toString();
        String answerMode = "LOCAL";
        if (modelAvailable()) {
            StringBuilder context = new StringBuilder();
            for (Map<String, Object> citation : citations) {
                context.append("[").append(citation.get("index")).append("] 《")
                        .append(stringValue(citation.get("documentName"))).append("》")
                        .append("第 ").append(citation.get("pageNo")).append(" 页：")
                        .append(stringValue(citation.get("quote"))).append("\n");
            }
            String reply = callModel(taskId, tenantId, List.of(
                    Map.of("role", "system", "content",
                            "你是企业知识库问答助手。只能依据给定资料回答，不得编造；"
                                    + "引用资料时在相应句末用 [序号] 标注；资料不足时明确说明。请用中文简洁回答。"),
                    Map.of("role", "user", "content",
                            "问题：" + query + "\n\n资料：\n" + truncate(context.toString(), MODEL_INPUT_CHARS))));
            if (StringUtils.hasText(reply)) {
                StringBuilder modelAnswer = new StringBuilder(reply.trim());
                modelAnswer.append("\n\n参考来源：\n");
                for (Map<String, Object> citation : citations) {
                    modelAnswer.append("[").append(citation.get("index")).append("] 《")
                            .append(stringValue(citation.get("documentName"))).append("》");
                    String page = stringValue(citation.get("pageNo"));
                    if (StringUtils.hasText(page) && !"0".equals(page)) {
                        modelAnswer.append(" 第 ").append(page).append(" 页");
                    }
                    String section = stringValue(citation.get("sectionPath"));
                    if (StringUtils.hasText(section)) {
                        modelAnswer.append(" ").append(section);
                    }
                    modelAnswer.append("\n");
                }
                answer = modelAnswer.toString();
                answerMode = "QWEN";
            }
        }
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("answer", answer);
        refs.put("citations", citations);
        refs.put("scene", "KNOWLEDGE_QA");
        refs.put("answerMode", answerMode);
        return new RunResult(answer, refs);
    }

    private List<KnowledgeBase> resolveSearchKbs(Map<String, Object> input, long tenantId, long userId, UserPrincipal actor) {
        List<KnowledgeBase> result = new ArrayList<>();
        Map<String, Object> params = mapValue(input.get("parameters"));
        List<Long> explicit = longList(params.get("knowledgeBaseIds"));
        if (!explicit.isEmpty()) {
            for (Long kbId : explicit) {
                if (result.size() >= MAX_KBS) {
                    break;
                }
                KnowledgeBase kb = kbMapper.selectActive(kbId, tenantId);
                if (kb != null && Boolean.TRUE.equals(kb.getEnabled())) {
                    result.add(kb);
                }
            }
            return result;
        }
        List<KnowledgeBase> visible = kbMapper.selectVisible(tenantId, userId, String.valueOf(userId),
                actor == null ? "" : actor.deptId(), actor == null ? List.of() : List.copyOf(actor.roles()),
                null, null, true, "updatedAt", "DESC", MAX_KBS, 0);
        if (visible != null) {
            for (KnowledgeBase kb : visible) {
                if (kb != null && Boolean.TRUE.equals(kb.getEnabled())) {
                    result.add(kb);
                }
            }
        }
        return result;
    }

    private RunResult buildDocumentResult(long taskId, Map<String, Object> input, long tenantId) {
        Map<String, Object> params = mapValue(input.get("parameters"));
        List<Long> docIds = longList(params.get("documentIds"));
        List<Map<String, Object>> citations = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        List<String> docIdTexts = new ArrayList<>();
        int index = 1;
        if (docIds.isEmpty()) {
            sb.append("任务输入未在 parameters.documentIds 中提供文档，无法生成结构化摘要。");
        } else {
            sb.append("文档处理结果：\n");
            for (int i = 0; i < docIds.size() && i < 20; i++) {
                checkRunnable(taskId, tenantId);
                long docId = docIds.get(i);
                docIdTexts.add(String.valueOf(docId));
                Document doc = documentMapper.selectActive(docId, tenantId);
                if (doc == null) {
                    sb.append("- 文档 ").append(docId).append(" 不存在或已删除。\n");
                    continue;
                }
                if (!"PARSED".equals(doc.getParseStatus())) {
                    sb.append("- 《").append(doc.getName()).append("》尚未完成解析（状态：")
                            .append(doc.getParseStatus()).append("）。\n");
                    continue;
                }
                List<Map<String, Object>> blocks = extractBlocks(doc.getParseBlocks(), 4);
                if (blocks.isEmpty()) {
                    sb.append("- 《").append(doc.getName()).append("》没有可用的解析文本。\n");
                    continue;
                }
                sb.append("《").append(doc.getName()).append("》：\n");
                for (Map<String, Object> block : blocks) {
                    String quote = truncate(normalizeSpace(stringValue(block.get("text"))), QUOTE_CHARS);
                    if (quote.isEmpty()) {
                        continue;
                    }
                    Integer pageNo = intValue(block.get("pageNo"));
                    String sectionPath = nullToEmpty(stringValue(block.get("sectionPath")));
                    Map<String, Object> citation = new LinkedHashMap<>();
                    citation.put("index", index);
                    citation.put("documentId", String.valueOf(doc.getId()));
                    citation.put("documentName", nullToEmpty(doc.getName()));
                    citation.put("pageNo", pageNo);
                    citation.put("sectionPath", sectionPath);
                    citation.put("quote", quote);
                    citation.put("effectiveDate", doc.getEffectiveDate() == null ? "" : doc.getEffectiveDate().toString());
                    citations.add(citation);
                    sb.append("- ").append(quote).append("（第 ").append(pageNo).append(" 页")
                            .append(sectionPath.isEmpty() ? "" : " " + sectionPath)
                            .append(" [").append(index).append("]）\n");
                    index++;
                }
            }
        }
        String answer = sb.toString().trim();
        String answerMode = "LOCAL";
        if (!citations.isEmpty() && modelAvailable()) {
            String reply = callModel(taskId, tenantId, List.of(
                    Map.of("role", "system", "content",
                            "你是企业文档处理助手。请基于给定文档摘录，用中文分文档提炼核心要点与结论，"
                                    + "保留关键数字与截止时间；引用时用 [序号] 标注。使用简洁的 Markdown。"),
                    Map.of("role", "user", "content", truncate(sb.toString(), MODEL_INPUT_CHARS))));
            if (StringUtils.hasText(reply)) {
                answer = reply.trim();
                answerMode = "QWEN";
            }
        }
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("documentIds", docIdTexts);
        refs.put("answer", answer);
        refs.put("summary", answer);
        refs.put("citations", citations);
        refs.put("scene", "DOCUMENT_PROCESSING");
        refs.put("answerMode", answerMode);
        return new RunResult(answer, refs);
    }

    /** 会议纪要场景（手工任务）：有大模型时整理摘要/要点/决议/待办，否则给出引导说明 */
    private RunResult buildMeetingResult(long taskId, Map<String, Object> input, long tenantId) {
        String text = stringValue(input.get("text")).trim();
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", "MEETING_MINUTES");
        String answer = null;
        String answerMode = "LOCAL";
        if (StringUtils.hasText(text) && modelAvailable()) {
            String reply = callModel(taskId, tenantId, List.of(
                    Map.of("role", "system", "content",
                            "你是会议纪要助手。请把用户提供的会议内容整理为：会议摘要、关键要点、决议、"
                                    + "待办事项（明确负责人与截止时间，无法确定时标注待确认）。使用 Markdown。"),
                    Map.of("role", "user", "content", truncate(text, MODEL_INPUT_CHARS))));
            if (StringUtils.hasText(reply)) {
                answer = reply.trim();
                answerMode = "QWEN";
                refs.put("minutes", answer);
            }
        }
        if (answer == null) {
            answer = sceneGuidanceText("MEETING_MINUTES", text);
        }
        refs.put("answer", answer);
        refs.put("note", answer);
        refs.put("answerMode", answerMode);
        return new RunResult(answer, refs, false);
    }

    /** 日程管理场景（手工任务）：生成日程建议并进入待确认，确认单通过后任务完成 */
    private RunResult buildScheduleResult(long taskId, Map<String, Object> input, long tenantId) {
        String text = stringValue(input.get("text")).trim();
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", "SCHEDULE_MANAGEMENT");
        String answer = null;
        String answerMode = "LOCAL";
        Map<String, Object> draft = null;
        if (StringUtils.hasText(text) && modelAvailable()) {
            String reply = callModel(taskId, tenantId, List.of(
                    Map.of("role", "system", "content",
                            "你是日程助理。当前北京时间：" + currentChinaTimeText()
                                    + "。若用户使用“明天/后天/本周”等相对时间，请基于当前时间换算为具体日期。"
                                    + "请把用户的自然语言需求整理为日程建议，只输出一个 JSON 对象，"
                                    + "字段：title（字符串）、startTime（yyyy-MM-dd HH:mm，可空）、"
                                    + "endTime（yyyy-MM-dd HH:mm，可空）、location（字符串）、"
                                    + "attendees（字符串数组）、notes（字符串）。无法确定的字段留空字符串。"),
                    Map.of("role", "user", "content", truncate(text, MODEL_INPUT_CHARS))));
            if (StringUtils.hasText(reply)) {
                JsonNode node = readJsonValue(reply);
                if (node != null && node.isObject()) {
                    draft = objectMapper.convertValue(node,
                            objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
                    answer = formatScheduleDraft(draft);
                    answerMode = "QWEN";
                } else if (StringUtils.hasText(reply)) {
                    answer = reply.trim();
                    answerMode = "QWEN";
                }
            }
        }
        if (answer == null) {
            answer = sceneGuidanceText("SCHEDULE_MANAGEMENT", text);
        }
        refs.put("answer", answer);
        refs.put("note", answer);
        if (draft != null) {
            refs.put("scheduleDraft", draft);
        }
        refs.put("answerMode", answerMode);
        // 模型生成了具体日程建议才需要人工确认；未配置模型时仅为场景引导，直接完成
        return new RunResult(answer, refs, "QWEN".equals(answerMode));
    }

    /** 任务协作场景（手工任务）：用大模型提取建议待办并进入待确认 */
    private RunResult buildCollaborationResult(long taskId, Map<String, Object> input, long tenantId) {
        String text = stringValue(input.get("text")).trim();
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", "TASK_COLLABORATION");
        String answer = null;
        String answerMode = "LOCAL";
        List<Map<String, Object>> items = new ArrayList<>();
        if (StringUtils.hasText(text) && modelAvailable()) {
            String reply = callModel(taskId, tenantId, List.of(
                    Map.of("role", "system", "content",
                            "你是任务协作助手。当前北京时间：" + currentChinaTimeText()
                                    + "。若内容包含“明天/本周”等相对时间，请基于当前时间换算为具体日期。"
                                    + "请从用户提供的内容中提取可执行的待办事项，只输出 JSON 数组，"
                                    + "最多 8 条，每条包含 title、description、ownerName、dueTime（yyyy-MM-dd HH:mm，可空）、"
                                    + "priority（LOW/MEDIUM/HIGH/URGENT）；无法确定负责人或时间时留空字符串。"),
                    Map.of("role", "user", "content", truncate(text, MODEL_INPUT_CHARS))));
            if (StringUtils.hasText(reply)) {
                JsonNode node = readJsonValue(reply);
                if (node != null && node.isArray()) {
                    for (JsonNode item : node) {
                        if (!item.isObject() || items.size() >= 8) {
                            continue;
                        }
                        Map<String, Object> row = objectMapper.convertValue(item,
                                objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
                        items.add(row);
                    }
                    if (!items.isEmpty()) {
                        StringBuilder sb = new StringBuilder("已从内容中提取以下建议待办（待确认）：\n");
                        int i = 1;
                        for (Map<String, Object> item : items) {
                            sb.append(i++).append(". ").append(stringValue(item.get("title")));
                            String owner = stringValue(item.get("ownerName"));
                            if (StringUtils.hasText(owner)) {
                                sb.append("（负责人：").append(owner).append("）");
                            }
                            String due = stringValue(item.get("dueTime"));
                            if (StringUtils.hasText(due)) {
                                sb.append("，截止：").append(due);
                            }
                            sb.append("\n");
                        }
                        answer = sb.toString().trim();
                        answerMode = "QWEN";
                    }
                }
            }
        }
        if (answer == null) {
            answer = sceneGuidanceText("TASK_COLLABORATION", text);
        }
        refs.put("answer", answer);
        refs.put("note", answer);
        refs.put("suggestedWorkItems", items);
        refs.put("answerMode", answerMode);
        // 模型提取出建议待办才进入待确认；未配置模型时仅为场景引导，直接完成
        return new RunResult(answer, refs, !items.isEmpty());
    }

    /** 当前北京时间文本，供模型换算“明天/本周”等相对日期 */
    private String currentChinaTimeText() {
        return OffsetDateTime.now(ZoneOffset.ofHours(8))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE", Locale.CHINA));
    }

    private List<Map<String, Object>> extractBlocks(String parseBlocksJson, int max) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!StringUtils.hasText(parseBlocksJson)) {
            return result;
        }
        try {
            JsonNode root = objectMapper.readTree(parseBlocksJson);
            if (root == null || !root.isArray()) {
                return result;
            }
            for (JsonNode node : root) {
                if (result.size() >= max) {
                    break;
                }
                if (node == null || !node.isObject()) {
                    continue;
                }
                String text = node.hasNonNull("text") ? node.get("text").asText("") : "";
                if (!StringUtils.hasText(text)) {
                    continue;
                }
                Map<String, Object> block = new LinkedHashMap<>();
                block.put("text", text);
                block.put("pageNo", node.has("pageNo") && node.get("pageNo").isNumber() ? node.get("pageNo").asInt() : 0);
                block.put("sectionPath", node.hasNonNull("sectionPath") ? node.get("sectionPath").asText("") : "");
                result.add(block);
            }
        } catch (Exception e) {
            log.warn("parse document blocks failed in task", e);
        }
        return result;
    }

    private RunResult buildSceneGuidance(String scene, Map<String, Object> input) {
        String text = stringValue(input.get("text"));
        String answer = sceneGuidanceText(scene, text);
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", scene);
        refs.put("note", answer);
        refs.put("answerMode", "LOCAL");
        return new RunResult(answer, refs, false);
    }

    private static String sceneGuidanceText(String scene, String text) {
        String answer;
        switch (scene) {
            case "MEETING_MINUTES" -> answer = "已创建会议纪要场景任务。纪要生成需关联会议与录音/转写，"
                    + "后续由会议纪要模块完成转写、结构化纪要与分发确认。";
            case "SCHEDULE_MANAGEMENT" -> answer = "已创建日程管理场景任务。涉及写入飞书的日程操作会先生成确认单，"
                    + "由你在确认卡片中批准后再执行。";
            case "TASK_COLLABORATION" -> answer = "已创建任务协作场景任务。待办分派与飞书任务同步会在确认后执行。";
            default -> answer = "任务已受理。";
        }
        if (StringUtils.hasText(text)) {
            answer += "\n需求描述：" + truncate(text, 300);
        }
        return answer;
    }

    // ------------------------------------------------------------------ 大模型调用与 JSON 解析

    private boolean modelAvailable() {
        return qwenService != null && qwenProperties != null
                && StringUtils.hasText(qwenProperties.getApiKey());
    }

    /**
     * 调用大模型；未配置密钥或调用失败返回 null（由调用方降级到本地结果）。
     * 线程被中断或任务已进入暂停/取消/接管状态时抛出 TaskAbortedException。
     */
    private String callModel(long taskId, long tenantId, List<Map<String, Object>> messages) {
        if (!modelAvailable()) {
            return null;
        }
        checkRunnable(taskId, tenantId);
        try {
            QwenChatResult result = qwenService.chat(messages);
            if (Thread.currentThread().isInterrupted()) {
                throw new TaskAbortedException("interrupted");
            }
            return result == null ? null : nullToEmpty(result.reply());
        } catch (TaskAbortedException e) {
            throw e;
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted() || isAbortState(taskId, tenantId)) {
                throw new TaskAbortedException("aborted during model call");
            }
            log.warn("task model call failed, taskId={}, error={}", taskId, e.getMessage());
            return null;
        }
    }

    /** 从模型回复中提取 JSON（兼容 ```json 代码块与前后解释文字） */
    private JsonNode readJsonValue(String reply) {
        if (!StringUtils.hasText(reply)) {
            return null;
        }
        String text = reply.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            int fenceEnd = text.lastIndexOf("```");
            if (firstLineEnd > 0 && fenceEnd > firstLineEnd) {
                text = text.substring(firstLineEnd + 1, fenceEnd).trim();
            }
        }
        try {
            return objectMapper.readTree(text);
        } catch (Exception ignored) {
            // 继续尝试截取首个 JSON 对象/数组
        }
        int objStart = text.indexOf('{');
        int arrStart = text.indexOf('[');
        int start;
        if (objStart < 0) {
            start = arrStart;
        } else if (arrStart < 0) {
            start = objStart;
        } else {
            start = Math.min(objStart, arrStart);
        }
        if (start < 0) {
            return null;
        }
        int end = Math.max(text.lastIndexOf('}'), text.lastIndexOf(']'));
        if (end <= start) {
            return null;
        }
        try {
            return objectMapper.readTree(text.substring(start, end + 1));
        } catch (Exception e) {
            log.warn("task model reply is not valid json: {}", truncate(reply, 120));
            return null;
        }
    }

    private static String formatScheduleDraft(Map<String, Object> draft) {
        StringBuilder sb = new StringBuilder("日程建议（待确认）：\n");
        String title = stringValue(draft.get("title"));
        sb.append("- 主题：").append(StringUtils.hasText(title) ? title : "待补充").append("\n");
        String start = stringValue(draft.get("startTime"));
        String end = stringValue(draft.get("endTime"));
        if (StringUtils.hasText(start)) {
            sb.append("- 开始时间：").append(start).append("\n");
        }
        if (StringUtils.hasText(end)) {
            sb.append("- 结束时间：").append(end).append("\n");
        }
        String location = stringValue(draft.get("location"));
        if (StringUtils.hasText(location)) {
            sb.append("- 地点：").append(location).append("\n");
        }
        Object attendees = draft.get("attendees");
        if (attendees instanceof List<?> list && !list.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Object item : list) {
                if (item != null && StringUtils.hasText(String.valueOf(item))) {
                    names.add(String.valueOf(item));
                }
            }
            if (!names.isEmpty()) {
                sb.append("- 参会人：").append(String.join("、", names)).append("\n");
            }
        }
        String notes = stringValue(draft.get("notes"));
        if (StringUtils.hasText(notes)) {
            sb.append("- 备注：").append(notes).append("\n");
        }
        return sb.toString().trim();
    }

    private static String sceneDisplayName(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "会议纪要";
            case "DOCUMENT_PROCESSING" -> "文档处理";
            case "SCHEDULE_MANAGEMENT" -> "日程管理";
            case "KNOWLEDGE_QA" -> "知识问答";
            case "TASK_COLLABORATION" -> "任务协作";
            default -> "任务";
        };
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialize failed", e);
        }
    }

    // ------------------------------------------------------------------ 静态映射与解析辅助

    private static String agentCodeOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "MEETING_AGENT";
            case "SCHEDULE_MANAGEMENT" -> "SCHEDULE_AGENT";
            case "TASK_COLLABORATION" -> "TASK_AGENT";
            case "DOCUMENT_PROCESSING" -> "DOCUMENT_AGENT";
            default -> "KNOWLEDGE_QA_AGENT";
        };
    }

    private static String stepCodeOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "PREPARE_MEETING_MINUTES";
            case "SCHEDULE_MANAGEMENT" -> "PREPARE_SCHEDULE_ACTION";
            case "TASK_COLLABORATION" -> "PREPARE_TASK_COLLABORATION";
            case "DOCUMENT_PROCESSING" -> "SUMMARIZE_DOCUMENTS";
            default -> "RETRIEVE_AND_ANSWER";
        };
    }

    private static String stepNameOf(String scene) {
        return switch (scene) {
            case "MEETING_MINUTES" -> "准备会议纪要处理";
            case "SCHEDULE_MANAGEMENT" -> "准备日程处理建议";
            case "TASK_COLLABORATION" -> "准备任务协作建议";
            case "DOCUMENT_PROCESSING" -> "提取文档要点并生成摘要";
            default -> "检索知识库并生成回答";
        };
    }

    private String inputPreview(Map<String, Object> input) {
        String text = stringValue(input.get("text"));
        List<?> attachments = listValue(input.get("attachments"));
        if (StringUtils.hasText(text)) {
            return "输入：" + truncate(text, 80);
        }
        if (!attachments.isEmpty()) {
            return "附件 " + attachments.size() + " 个";
        }
        return "空输入";
    }

    private Map<String, Object> parseMap(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
            return map == null ? Map.of() : map;
        } catch (Exception e) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapValue(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static List<?> listValue(Object value) {
        return value instanceof List<?> list ? list : List.of();
    }

    private static List<Long> longList(Object value) {
        List<Long> result = new ArrayList<>();
        if (!(value instanceof List<?> list)) {
            return result;
        }
        for (Object item : list) {
            if (item == null) {
                continue;
            }
            try {
                long id = Long.parseLong(String.valueOf(item).trim());
                if (id > 0) {
                    result.add(id);
                }
            } catch (NumberFormatException ignored) {
                // 非法参数在任务创建阶段已校验，此处忽略
            }
        }
        return result;
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int intValue(Object value) {
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return 0;
        }
    }

    private static double parseScore(String score) {
        try {
            return score == null ? 0D : Double.parseDouble(score);
        } catch (NumberFormatException e) {
            return 0D;
        }
    }

    private static String normalizeSpace(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("\\s+", " ").trim();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private record RunResult(String summary, Map<String, Object> outputRefs, boolean awaitConfirmation) {
        private RunResult(String summary, Map<String, Object> outputRefs) {
            this(summary, outputRefs, false);
        }
    }

    /** 任务被暂停/取消/接管或线程被中断时用于中止当前执行流程 */
    private static final class TaskAbortedException extends RuntimeException {
        private TaskAbortedException(String message) {
            super(message);
        }
    }
}
