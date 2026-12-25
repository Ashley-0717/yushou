package com.yushou.api.task.service.impl;

import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.api.task.service.TaskRunService;
import com.yushou.api.task.service.TaskSceneHandler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.api.config.AsyncConfig;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.model.entity.Task;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 13.1 手工创建任务的本地执行器（异步）。
 * 当前不接外部大模型/飞书：根据场景执行本地检索/文档摘录/场景引导，
 * 并将过程写入 task_step 与 task_event（task.status / step.status / task.completed / task.failed）。
 */
@Service
public class TaskRunServiceImpl implements TaskRunService {

    private static final Logger log = LoggerFactory.getLogger(TaskRunServiceImpl.class);

    private static final int MAX_CITATIONS = 8;
    private static final int SEARCH_TOP_K = 5;
    private static final int MAX_KBS = 50;
    private static final int QUOTE_CHARS = 200;
    private static final long PAUSE_WAIT_TIMEOUT_MS = 120_000L;

    private final TaskExecutionService taskExecution;
    private final TaskMapper taskMapper;
    private final TaskStepMapper stepMapper;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final KbSearchService kbSearchService;
    private final ObjectMapper objectMapper;
    private final ThreadPoolTaskExecutor taskExecutor;
    private final List<TaskSceneHandler> sceneHandlers;
    private final Set<Long> activeTasks = ConcurrentHashMap.newKeySet();

    public TaskRunServiceImpl(TaskExecutionService taskExecution,
                          TaskMapper taskMapper,
                          TaskStepMapper stepMapper,
                          DocumentMapper documentMapper,
                          KnowledgeBaseMapper kbMapper,
                          KbSearchService kbSearchService,
                          ObjectMapper objectMapper,
                          @Qualifier(AsyncConfig.TASK_EXECUTOR) ThreadPoolTaskExecutor taskExecutor,
                          List<TaskSceneHandler> sceneHandlers) {
        this.taskExecution = taskExecution;
        this.taskMapper = taskMapper;
        this.stepMapper = stepMapper;
        this.documentMapper = documentMapper;
        this.kbMapper = kbMapper;
        this.kbSearchService = kbSearchService;
        this.objectMapper = objectMapper;
        this.taskExecutor = taskExecutor;
        this.sceneHandlers = sceneHandlers == null ? List.of() : List.copyOf(sceneHandlers);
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
                try {
                    run(taskId, tenantId, userId, actor, scene);
                } catch (Exception e) {
                    log.error("generic task run unexpected error, taskId={}", taskId, e);
                } finally {
                    activeTasks.remove(taskId);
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
            taskExecution.completeStep(tenantId, taskId, planStepId, "PLAN_TASK", "SUPERVISOR",
                    "已识别场景 " + scene + " 并准备执行");

            if (!waitRunnable(taskId, tenantId)) {
                return;
            }
            taskExecution.markRunning(taskId, tenantId, 20, mainCode);
            mainStepId = taskExecution.addStep(tenantId, taskId, seq + 2, mainCode, mainName, agentCode,
                    truncate(inputPreview(input), 500));
            taskExecution.startStep(tenantId, taskId, mainStepId, mainCode, agentCode);

            RunResult result = buildResult(taskId, scene, input, tenantId, userId, actor);

            if (!waitRunnable(taskId, tenantId)) {
                return;
            }
            taskExecution.completeStep(tenantId, taskId, mainStepId, mainCode, agentCode,
                    truncate(result.summary(), 500));
            Map<String, Object> outputRefs = new LinkedHashMap<>();
            if (input.get("conversationId") != null) {
                outputRefs.put("conversationId", String.valueOf(input.get("conversationId")));
            }
            outputRefs.putAll(result.outputRefs());
            taskExecution.completeTask(taskId, tenantId, truncate(result.summary(), 5000), outputRefs);
        } catch (Exception e) {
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

    /** 若任务被暂停（非人工接管）则等待恢复；取消/终态/接管返回 false */
    private boolean waitRunnable(long taskId, long tenantId) {
        long deadline = System.currentTimeMillis() + PAUSE_WAIT_TIMEOUT_MS;
        while (true) {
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
                    Thread.currentThread().interrupt();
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

    // ------------------------------------------------------------------ 本地场景结果生成

    private RunResult buildResult(long taskId, String scene, Map<String, Object> input,
                                  long tenantId, long userId, UserPrincipal actor) {
        for (TaskSceneHandler handler : sceneHandlers) {
            if (handler != null && handler.supports(scene, input)) {
                TaskSceneHandler.Result handled = handler.handle(new TaskSceneHandler.Context(
                        taskId, tenantId, userId, actor, scene, input));
                String summary = handled == null ? "" : nullToEmpty(handled.summary());
                Map<String, Object> refs = handled == null || handled.outputRefs() == null
                        ? Map.of() : handled.outputRefs();
                return new RunResult(summary, refs);
            }
        }
        return switch (scene) {
            case "KNOWLEDGE_QA" -> buildKnowledgeResult(input, tenantId, userId, actor);
            case "DOCUMENT_PROCESSING" -> buildDocumentResult(input, tenantId);
            default -> buildSceneGuidance(scene, input);
        };
    }

    private RunResult buildKnowledgeResult(Map<String, Object> input, long tenantId, long userId, UserPrincipal actor) {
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
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("answer", answer);
        refs.put("citations", citations);
        refs.put("scene", "KNOWLEDGE_QA");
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

    private RunResult buildDocumentResult(Map<String, Object> input, long tenantId) {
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
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("documentIds", docIdTexts);
        refs.put("answer", answer);
        refs.put("citations", citations);
        refs.put("scene", "DOCUMENT_PROCESSING");
        return new RunResult(answer, refs);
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
        Map<String, Object> refs = new LinkedHashMap<>();
        refs.put("scene", scene);
        refs.put("note", answer);
        return new RunResult(answer, refs);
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

    private record RunResult(String summary, Map<String, Object> outputRefs) {
    }
}
