package com.yushou.api.task.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.mapper.ConfirmationMapper;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.task.service.impl.TaskRunServiceImpl;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.mapper.TaskMapper;
import com.yushou.mapper.TaskStepMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.model.entity.Task;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskRunServiceImplTest {

    private static final long TENANT_ID = 100L;
    private static final long USER_ID = 200L;
    private static final long TASK_ID = 9001L;
    private static final UserPrincipal ACTOR = new UserPrincipal("200", "100", "300", "林晓彤",
            "a@example.com", Set.of("EMPLOYEE"), Set.of(), 0);

    private TaskExecutionService taskExecution;
    private TaskMapper taskMapper;
    private TaskStepMapper stepMapper;
    private DocumentMapper documentMapper;
    private KnowledgeBaseMapper kbMapper;
    private KbSearchService kbSearchService;
    private ObjectMapper objectMapper;
    private ThreadPoolTaskExecutor taskExecutor;
    private TaskRunServiceImpl service;
    private final AtomicReference<Runnable> submitted = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        taskExecution = mock(TaskExecutionService.class);
        taskMapper = mock(TaskMapper.class);
        stepMapper = mock(TaskStepMapper.class);
        documentMapper = mock(DocumentMapper.class);
        kbMapper = mock(KnowledgeBaseMapper.class);
        kbSearchService = mock(KbSearchService.class);
        objectMapper = new ObjectMapper();
        taskExecutor = mock(ThreadPoolTaskExecutor.class);
        submitted.set(null);
        doAnswer(inv -> {
            submitted.set(inv.getArgument(0));
            return null;
        }).when(taskExecutor).execute(any(Runnable.class));
        service = new TaskRunServiceImpl(taskExecution, taskMapper, stepMapper, documentMapper,
                kbMapper, kbSearchService, objectMapper, taskExecutor, List.of(), null, null, null);

        when(stepMapper.maxSeq(TASK_ID, TENANT_ID)).thenReturn(1);
        when(taskExecution.addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(101L, 102L);
    }

    private Task task(String status, String input) {
        Task t = new Task();
        t.setId(TASK_ID);
        t.setTenantId(TENANT_ID);
        t.setUserId(USER_ID);
        t.setStatus(status);
        t.setScene("KNOWLEDGE_QA");
        t.setInput(input);
        return t;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Task stubRunningTask(String inputJson) {
        Task t = task("RUNNING", inputJson);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(t);
        return t;
    }

    private void runSubmitted() {
        assertThat(submitted.get()).isNotNull();
        submitted.get().run();
    }

    private Map<String, Object> captureOutputRefs() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).completeTask(eq(TASK_ID), eq(TENANT_ID), anyString(), captor.capture());
        return captor.getValue();
    }

    private List<Map<String, Object>> addStepInputSummaries() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<String> summaryCaptor = ArgumentCaptor.forClass(String.class);
        verify(taskExecution, org.mockito.Mockito.atLeastOnce()).addStep(anyLong(), anyLong(), anyInt(),
                anyString(), anyString(), anyString(), summaryCaptor.capture());
        List<Map<String, Object>> result = new ArrayList<>();
        for (String s : summaryCaptor.getAllValues()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("summary", s);
            result.add(m);
        }
        return result;
    }

    private KnowledgeBase kb(long id, boolean enabled) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setEnabled(enabled);
        return kb;
    }

    private SearchChunk chunk(String chunkId, String content, String score, String pageSection) {
        return new SearchChunk(chunkId, "d-" + chunkId, "制度手册", 5, pageSection, content, score,
                "2026-01-01", "L1", "2026-01-01 00:00:00");
    }

    // ------------------------------------------------------------------ submit / isActive

    @Test
    void submitExecutesGuidanceAndCompletesTask() throws Exception {
        stubRunningTask(json(Map.of("text", "帮我安排周会")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", "trace-1");
        assertThat(service.isActive(TASK_ID)).isTrue();
        assertThat(MDC.get("traceId")).isNull();

        runSubmitted();

        assertThat(service.isActive(TASK_ID)).isFalse();
        verify(taskExecution).addStep(TENANT_ID, TASK_ID, 2, "PLAN_TASK", "解析任务输入与场景要求",
                "SUPERVISOR", "场景：TASK_COLLABORATION；输入：帮我安排周会");
        verify(taskExecution).startStep(TENANT_ID, TASK_ID, 101L, "PLAN_TASK", "SUPERVISOR");
        verify(taskExecution).completeStep(TENANT_ID, TASK_ID, 101L, "PLAN_TASK", "SUPERVISOR",
                "已识别场景 TASK_COLLABORATION 并准备执行");
        verify(taskExecution).markRunning(TASK_ID, TENANT_ID, 20, "PREPARE_TASK_COLLABORATION");
        verify(taskExecution).addStep(TENANT_ID, TASK_ID, 3, "PREPARE_TASK_COLLABORATION",
                "准备任务协作建议", "TASK_AGENT", "输入：帮我安排周会");
        verify(taskExecution).startStep(TENANT_ID, TASK_ID, 102L, "PREPARE_TASK_COLLABORATION", "TASK_AGENT");
        verify(taskExecution).completeStep(eq(TENANT_ID), eq(TASK_ID), eq(102L), eq("PREPARE_TASK_COLLABORATION"),
                eq("TASK_AGENT"), anyString());
        Map<String, Object> refs = captureOutputRefs();
        assertThat(refs).containsEntry("scene", "TASK_COLLABORATION");
        assertThat(String.valueOf(refs.get("note"))).contains("已创建任务协作场景任务").contains("需求描述：帮我安排周会");
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void submitPropagatesTraceIdIntoRunnableMdc() {
        stubRunningTask(json(Map.of("text", "x")));
        AtomicReference<String> mdcSeen = new AtomicReference<>();
        when(stepMapper.maxSeq(TASK_ID, TENANT_ID)).thenAnswer(inv -> {
            mdcSeen.set(MDC.get("traceId"));
            return 1;
        });

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "UNKNOWN", "trace-abc");
        runSubmitted();

        assertThat(mdcSeen.get()).isEqualTo("trace-abc");
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    void submitSkipsWhenTaskAlreadyActive() {
        stubRunningTask(json(Map.of("text", "x")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);

        verify(taskExecutor, org.mockito.Mockito.times(1)).execute(any(Runnable.class));
        assertThat(service.isActive(TASK_ID)).isTrue();
        runSubmitted();
        assertThat(service.isActive(TASK_ID)).isFalse();
    }

    @Test
    void submitRemovesActiveFlagWhenExecutorRejects() {
        doAnswer(inv -> {
            throw new RuntimeException("rejected");
        }).when(taskExecutor).execute(any(Runnable.class));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);

        assertThat(service.isActive(TASK_ID)).isFalse();
        verify(taskExecution, never()).addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(),
                anyString(), anyString());
    }

    // ------------------------------------------------------------------ waitRunnable / 早退分支

    @Test
    void runReturnsWithoutStepsWhenTaskMissingOrTerminalOrPausedByTakeover() {
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(null);
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();
        assertThat(service.isActive(TASK_ID)).isFalse();
        verify(taskExecution, never()).markPlanning(anyLong(), anyLong(), anyInt());
        verify(taskExecution, never()).addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(),
                anyString(), anyString());

        Task terminal = task("SUCCEEDED", "{}");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(terminal);
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();
        verify(taskExecution, never()).markPlanning(anyLong(), anyLong(), anyInt());

        Task paused = task("PAUSED", "{}");
        paused.setTakenOverFlag(true);
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(paused);
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();
        verify(taskExecution, never()).markPlanning(anyLong(), anyLong(), anyInt());

        Task cancelled = task("CANCELLED", "{}");
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(cancelled);
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();
        verify(taskExecution, never()).markPlanning(anyLong(), anyLong(), anyInt());
    }

    @Test
    void runMarksPlanningWhenTaskCreated() {
        Task created = task("CREATED", json(Map.of("text", "x")));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID)).thenReturn(created);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(taskExecution).markPlanning(TASK_ID, TENANT_ID, 5);
        captureOutputRefs();
    }

    @Test
    void runDoesNotMarkPlanningWhenTaskNotCreated() {
        stubRunningTask(json(Map.of("text", "x")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(taskExecution, never()).markPlanning(anyLong(), anyLong(), anyInt());
        captureOutputRefs();
    }

    // ------------------------------------------------------------------ 场景分支

    @Test
    void knowledgeQaWithoutTextReturnsPromptAndEmptyCitations() {
        stubRunningTask(json(Map.of()));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("answer"))).contains("任务输入未包含具体问题");
        assertThat(refs.get("citations")).isEqualTo(List.of());
        verify(kbMapper, never()).selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong());
        verify(taskExecution).markRunning(TASK_ID, TENANT_ID, 20, "RETRIEVE_AND_ANSWER");
    }

    @Test
    void knowledgeQaWithExplicitKbIdsFiltersDisabledAndDedupes() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("knowledgeBaseIds", List.of("601", "602", "603", "bad"));
        stubRunningTask(json(Map.of("text", "报销标准", "parameters", params)));
        when(kbMapper.selectActive(601L, TENANT_ID)).thenReturn(kb(601L, true));
        when(kbMapper.selectActive(602L, TENANT_ID)).thenReturn(kb(602L, false));
        when(kbMapper.selectActive(603L, TENANT_ID)).thenReturn(null);
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("报销标准"), eq(5)))
                .thenReturn(List.of(chunk("c1", "报销标准为 500 元", "0.9", "")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        verify(kbMapper, never()).selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong());
        verify(kbSearchService).searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("报销标准"), eq(5));
        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("answer")))
                .contains("根据知识库检索结果，整理如下：")
                .contains("1. 报销标准为 500 元（来源：《制度手册》第 5 页 [1]）")
                .contains("以上内容均来自你可访问的知识库文档，请以原文为准。");
        assertThat(refs).containsEntry("scene", "KNOWLEDGE_QA");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) refs.get("citations");
        assertThat(citations).hasSize(1);
        assertThat(citations.get(0))
                .containsEntry("index", 1)
                .containsEntry("documentId", "d-c1")
                .containsEntry("documentName", "制度手册")
                .containsEntry("chunkId", "c1")
                .containsEntry("pageNo", 5)
                .containsEntry("sectionPath", "")
                .containsEntry("quote", "报销标准为 500 元")
                .containsEntry("effectiveDate", "2026-01-01");
    }

    @Test
    void knowledgeQaUsesVisibleKbsSkipsSearchFailuresAndRanksCitations() {
        stubRunningTask(json(Map.of("text", " 出差 住宿 ")));
        when(kbMapper.selectVisible(eq(TENANT_ID), eq(USER_ID), eq("200"), eq("300"),
                eq(List.of("EMPLOYEE")), any(), any(), eq(true), eq("updatedAt"), eq("DESC"), eq(50), eq(0L)))
                .thenReturn(Arrays.asList(kb(1L, true), kb(2L, true), kb(3L, false), null));
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq(" 出差 住宿 "), eq(5)))
                .thenAnswer(inv -> {
                    KnowledgeBase k = inv.getArgument(1);
                    if (k.getId() == 1L) {
                        return Arrays.asList(
                                chunk("c2", "  低  分\n内容 ", "0.5", " 第一章  总则 "),
                                chunk("c1", "高分内容", "0.9", "第二章"),
                                chunk("c1", "重复内容", "0.95", ""),
                                chunk(null, "无id", "0.9", ""),
                                chunk("c3", "   ", "0.9", ""),
                                null,
                                chunk("c4", "非法分数", "not-number", ""),
                                chunk("c5", "空分数", null, "")
                        );
                    }
                    if (k.getId() == 2L) {
                        throw new RuntimeException("search failed");
                    }
                    return List.of();
                });

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) refs.get("citations");
        assertThat(citations).extracting(c -> c.get("chunkId"))
                .containsExactly("c1", "c2");
        assertThat(citations.get(1))
                .containsEntry("quote", "低 分 内容")
                .containsEntry("sectionPath", " 第一章  总则 ");
        assertThat(String.valueOf(refs.get("answer"))).contains("（来源：《制度手册》第 5 页 第一章 总则 [2]）");
        // 非法分数（not-number）与空分数视为无效结果，不再进入引用
        assertThat(String.valueOf(refs.get("answer"))).doesNotContain("非法分数").doesNotContain("空分数");
    }

    @Test
    void knowledgeQaDropsLowRelevanceAndCapsPerDocument() {
        stubRunningTask(json(Map.of("text", "费曼学习法")));
        when(kbMapper.selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(List.of(kb(1L, true)));
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("费曼学习法"), eq(5)))
                .thenReturn(List.of(
                        chunk("top", "费曼学习法的定义", "0.9", ""),
                        chunk("weak", "B+树的主要优势", "0.4", ""),
                        chunk("noise", "完全无关的内容", "0.1", ""),
                        new SearchChunk("s1", "d-same", "费曼学习", 1, "", "费曼学习法要点一", "0.7",
                                "2026-01-01", "L1", "2026-01-01 00:00:00"),
                        new SearchChunk("s2", "d-same", "费曼学习", 1, "", "费曼学习法要点二", "0.68",
                                "2026-01-01", "L1", "2026-01-01 00:00:00"),
                        new SearchChunk("s3", "d-same", "费曼学习", 1, "", "费曼学习法要点三", "0.66",
                                "2026-01-01", "L1", "2026-01-01 00:00:00"),
                        new SearchChunk("s4", "d-same", "费曼学习", 1, "", "费曼学习法要点四", "0.64",
                                "2026-01-01", "L1", "2026-01-01 00:00:00")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) refs.get("citations");
        // 低于绝对阈值/相对阈值的无关切片被丢弃；同一文档最多保留 3 条
        assertThat(citations).extracting(c -> c.get("chunkId"))
                .containsExactly("top", "s1", "s2", "s3");
        assertThat(String.valueOf(refs.get("answer")))
                .doesNotContain("B+树").doesNotContain("完全无关").doesNotContain("要点四");
    }

    @Test
    void knowledgeQaCapsCitationsAtEight() {
        stubRunningTask(json(Map.of("text", "问题")));
        List<SearchChunk> chunks = new ArrayList<>();
        for (int i = 1; i <= 12; i++) {
            chunks.add(chunk("c" + i, "内容" + i, String.format("0.%02d", 50 + i), ""));
        }
        when(kbMapper.selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(List.of(kb(1L, true)));
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("问题"), eq(5)))
                .thenReturn(chunks);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) captureOutputRefs().get("citations");
        assertThat(citations).hasSize(8);
        assertThat(citations).extracting(c -> c.get("chunkId"))
                .containsExactly("c12", "c11", "c10", "c9", "c8", "c7", "c6", "c5");
        assertThat(citations.get(0)).containsEntry("index", 1);
        assertThat(citations.get(7)).containsEntry("index", 8);
    }

    @Test
    void knowledgeQaWithNoResultsReturnsFallbackAnswer() {
        stubRunningTask(json(Map.of("text", "问题")));
        when(kbMapper.selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(List.of(kb(1L, true)));
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("问题"), eq(5)))
                .thenReturn(List.of());

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("answer"))).contains("未在可检索的知识库范围内找到与该问题直接相关的内容");
        assertThat(refs.get("citations")).isEqualTo(List.of());
    }

    @Test
    void knowledgeQaHandlesNullVisibleKbsAndNullActor() {
        stubRunningTask(json(Map.of("text", "问题")));
        when(kbMapper.selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(null);

        service.submit(TASK_ID, TENANT_ID, USER_ID, null, "KNOWLEDGE_QA", null);
        runSubmitted();

        verify(kbMapper).selectVisible(TENANT_ID, USER_ID, "200", "", List.of(), null, null, true,
                "updatedAt", "DESC", 50, 0L);
        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("answer"))).contains("未在可检索的知识库范围内找到");
    }

    @Test
    void knowledgeQaLongContentIsNormalizedAndTruncatedTo200Chars() {
        stubRunningTask(json(Map.of("text", "问题")));
        when(kbMapper.selectVisible(anyLong(), anyLong(), anyString(), anyString(), any(),
                any(), any(), any(), anyString(), anyString(), anyInt(), anyLong()))
                .thenReturn(List.of(kb(1L, true)));
        String longContent = "段".repeat(250);
        when(kbSearchService.searchForUser(eq(ACTOR), any(KnowledgeBase.class), eq("问题"), eq(5)))
                .thenReturn(List.of(new SearchChunk("c1", null, null, 2, null, longContent + "   \n 尾巴",
                        "1.0", null, "L2", null)));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "KNOWLEDGE_QA", null);
        runSubmitted();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) captureOutputRefs().get("citations");
        String quote = (String) citations.get(0).get("quote");
        assertThat(quote).hasSize(200);
        assertThat(citations.get(0))
                .containsEntry("documentId", "")
                .containsEntry("documentName", "")
                .containsEntry("sectionPath", "")
                .containsEntry("effectiveDate", "");
    }

    @Test
    void documentProcessingBuildsCitationsFromParsedBlocksAndSkipsBadDocs() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", Arrays.asList("11", "12", "13", "14", "15", "bad", null, "0"));
        stubRunningTask(json(Map.of("text", "摘要", "parameters", params)));

        Document doc1 = new Document();
        doc1.setId(11L);
        doc1.setName("合同A");
        doc1.setParseStatus("PARSED");
        doc1.setEffectiveDate(LocalDate.of(2026, 1, 1));
        doc1.setParseBlocks("[{\"text\":\"第一段  内容\",\"pageNo\":3,\"sectionPath\":\"1.1\"},"
                + "{\"text\":\"   \"}, \"not-object\", {\"text\":\"第二段\",\"pageNo\":\"bad\",\"sectionPath\":null},"
                + "{\"text\":\"第三段\"}, {\"text\":\"第四段\"}, {\"text\":\"第五段\"}]");
        Document docParsing = new Document();
        docParsing.setId(12L);
        docParsing.setName("合同B");
        docParsing.setParseStatus("PARSING");
        Document docNoBlocks = new Document();
        docNoBlocks.setId(13L);
        docNoBlocks.setName("合同C");
        docNoBlocks.setParseStatus("PARSED");
        docNoBlocks.setParseBlocks("not-json");
        Document docEmptyBlocks = new Document();
        docEmptyBlocks.setId(14L);
        docEmptyBlocks.setName("合同D");
        docEmptyBlocks.setParseStatus("PARSED");
        docEmptyBlocks.setParseBlocks("[]");
        when(documentMapper.selectActive(11L, TENANT_ID)).thenReturn(doc1);
        when(documentMapper.selectActive(12L, TENANT_ID)).thenReturn(docParsing);
        when(documentMapper.selectActive(13L, TENANT_ID)).thenReturn(docNoBlocks);
        when(documentMapper.selectActive(14L, TENANT_ID)).thenReturn(docEmptyBlocks);
        when(documentMapper.selectActive(15L, TENANT_ID)).thenReturn(null);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        String answer = String.valueOf(refs.get("answer"));
        assertThat(answer)
                .contains("文档处理结果：")
                .contains("《合同A》：")
                .contains("- 第一段 内容（第 3 页 1.1 [1]）")
                .contains("- 第二段（第 0 页 [2]）")
                .contains("- 第三段（第 0 页 [3]）")
                .contains("- 第四段（第 0 页 [4]）")
                .doesNotContain("第五段")
                .contains("- 《合同B》尚未完成解析（状态：PARSING）。")
                .contains("- 《合同C》没有可用的解析文本。")
                .contains("- 《合同D》没有可用的解析文本。")
                .contains("- 文档 15 不存在或已删除。");
        assertThat(refs).containsEntry("scene", "DOCUMENT_PROCESSING");
        assertThat(refs.get("documentIds")).isEqualTo(List.of("11", "12", "13", "14", "15"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) refs.get("citations");
        assertThat(citations).hasSize(4);
        assertThat(citations.get(0))
                .containsEntry("index", 1)
                .containsEntry("documentId", "11")
                .containsEntry("documentName", "合同A")
                .containsEntry("pageNo", 3)
                .containsEntry("sectionPath", "1.1")
                .containsEntry("quote", "第一段 内容")
                .containsEntry("effectiveDate", "2026-01-01");
        assertThat(citations.get(1))
                .containsEntry("pageNo", 0)
                .containsEntry("sectionPath", "");
    }

    @Test
    void documentProcessingWithoutDocIdsReturnsMessage() {
        stubRunningTask(json(Map.of("text", "摘要")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("answer"))).contains("未在 parameters.documentIds 中提供文档");
        assertThat(refs.get("documentIds")).isEqualTo(List.of());
        assertThat(refs.get("citations")).isEqualTo(List.of());
        verify(documentMapper, never()).selectActive(anyLong(), anyLong());
    }

    @Test
    void documentProcessingCapsDocumentsAtTwenty() {
        List<Object> docIds = new ArrayList<>();
        for (int i = 1; i <= 25; i++) {
            docIds.add(String.valueOf(i));
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", docIds);
        stubRunningTask(json(Map.of("text", "摘要", "parameters", params)));
        when(documentMapper.selectActive(anyLong(), anyLong())).thenReturn(null);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        @SuppressWarnings("unchecked")
        List<String> ids = (List<String>) captureOutputRefs().get("documentIds");
        assertThat(ids).hasSize(20);
        assertThat(ids.get(0)).isEqualTo("1");
        assertThat(ids.get(19)).isEqualTo("20");
    }

    @Test
    void documentProcessingHandlesScalarParametersAsEmpty() {
        stubRunningTask(json(Map.of("text", "摘要", "parameters", "not-a-map")));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        assertThat(String.valueOf(captureOutputRefs().get("answer"))).contains("未在 parameters.documentIds");
    }

    @Test
    void documentProcessingInvalidBlockJsonHandledAsNoBlocks() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        Document doc = new Document();
        doc.setId(11L);
        doc.setName("合同A");
        doc.setParseStatus("PARSED");
        doc.setParseBlocks("{\"not\":\"array\"}");
        when(documentMapper.selectActive(11L, TENANT_ID)).thenReturn(doc);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        assertThat(String.valueOf(captureOutputRefs().get("answer"))).contains("- 《合同A》没有可用的解析文本。");
    }

    @Test
    void documentProcessingBlockWithNonNumericStringPageUsesZero() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        Document doc = new Document();
        doc.setId(11L);
        doc.setName("合同A");
        doc.setParseStatus("PARSED");
        doc.setParseBlocks("[{\"text\":\"文本\",\"pageNo\":\"2\"}]");
        when(documentMapper.selectActive(11L, TENANT_ID)).thenReturn(doc);

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> citations = (List<Map<String, Object>>) captureOutputRefs().get("citations");
        assertThat(citations.get(0)).containsEntry("pageNo", 0).containsEntry("effectiveDate", "");
    }

    @Test
    void meetingMinutesScheduleAndCollaborationGuidanceScenes() {
        stubRunningTask(json(Map.of("text", "x")));
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "MEETING_MINUTES", null);
        runSubmitted();

        verify(taskExecution).markRunning(TASK_ID, TENANT_ID, 20, "PREPARE_MEETING_MINUTES");
        verify(taskExecution).addStep(eq(TENANT_ID), eq(TASK_ID), anyInt(), eq("PREPARE_MEETING_MINUTES"),
                eq("准备会议纪要处理"), eq("MEETING_AGENT"), anyString());
        assertThat(String.valueOf(captureOutputRefs().get("note")))
                .contains("已创建会议纪要场景任务").contains("需求描述：x");
    }

    @Test
    void scheduleAndUnknownSceneGuidance() {
        stubRunningTask(json(Map.of()));
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "SCHEDULE_MANAGEMENT", null);
        runSubmitted();

        verify(taskExecution).markRunning(TASK_ID, TENANT_ID, 20, "PREPARE_SCHEDULE_ACTION");
        verify(taskExecution).addStep(eq(TENANT_ID), eq(TASK_ID), anyInt(), eq("PREPARE_SCHEDULE_ACTION"),
                eq("准备日程处理建议"), eq("SCHEDULE_AGENT"), eq("空输入"));
        Map<String, Object> refs = captureOutputRefs();
        assertThat(String.valueOf(refs.get("note"))).contains("已创建日程管理场景任务");
        assertThat(String.valueOf(refs.get("note"))).doesNotContain("需求描述");
        assertThat(refs).containsEntry("scene", "SCHEDULE_MANAGEMENT").containsKey("note");
    }

    @Test
    void unknownSceneUsesDefaultGuidanceAndDefaults() {
        stubRunningTask(json(Map.of()));
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "MYSTERY", null);
        runSubmitted();

        verify(taskExecution).markRunning(TASK_ID, TENANT_ID, 20, "RETRIEVE_AND_ANSWER");
        verify(taskExecution).addStep(eq(TENANT_ID), eq(TASK_ID), anyInt(), eq("RETRIEVE_AND_ANSWER"),
                eq("检索知识库并生成回答"), eq("KNOWLEDGE_QA_AGENT"), eq("空输入"));
        assertThat(String.valueOf(captureOutputRefs().get("note"))).isEqualTo("任务已受理。");
    }

    @Test
    void inputPreviewUsesAttachmentCountWhenTextMissing() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("attachments", List.of("a", "b"));
        stubRunningTask(json(input));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(taskExecution).addStep(TENANT_ID, TASK_ID, 2, "PLAN_TASK", "解析任务输入与场景要求",
                "SUPERVISOR", "场景：TASK_COLLABORATION；附件 2 个");
        verify(taskExecution).addStep(TENANT_ID, TASK_ID, 3, "PREPARE_TASK_COLLABORATION",
                "准备任务协作建议", "TASK_AGENT", "附件 2 个");
    }

    @Test
    void inputPreviewTruncatesLongTextAndInvalidInputJsonFallsBackToEmpty() {
        String longText = "字".repeat(120);
        stubRunningTask(json(Map.of("text", longText)));
        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();
        verify(taskExecution).addStep(eq(TENANT_ID), eq(TASK_ID), eq(3), eq("PREPARE_TASK_COLLABORATION"),
                anyString(), anyString(), eq("输入：" + "字".repeat(80)));

        when(taskExecution.addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(),
                anyString(), anyString())).thenReturn(101L, 102L);
        Task t2 = task("RUNNING", "{broken json");
        t2.setId(9002L);
        when(taskMapper.selectTaskById(9002L, TENANT_ID)).thenReturn(t2);
        service.submit(9002L, TENANT_ID, USER_ID, ACTOR, "UNKNOWN", null);
        runSubmitted();
        verify(taskExecution).completeTask(eq(9002L), eq(TENANT_ID), anyString(), any());
    }

    @Test
    void outputRefsIncludesConversationIdWhenProvided() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", "x");
        input.put("conversationId", 7001L);
        stubRunningTask(json(input));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "UNKNOWN", null);
        runSubmitted();

        assertThat(captureOutputRefs()).containsEntry("conversationId", "7001");
    }

    // ------------------------------------------------------------------ 失败分支

    @Test
    void failureDuringMainStepMarksStepAndTaskFailed() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        when(documentMapper.selectActive(11L, TENANT_ID)).thenThrow(new RuntimeException("boom"));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        verify(taskExecution).failStep(TENANT_ID, TASK_ID, 102L, "SUMMARIZE_DOCUMENTS", "DOCUMENT_AGENT",
                "boom", "B0001", "boom");
        verify(stepMapper).skipPendingSteps(TASK_ID, TENANT_ID);
        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "B0001", "boom", "任务执行失败，请稍后重试。", true);
        verify(taskExecution, never()).completeTask(anyLong(), anyLong(), anyString(), any());
        assertThat(service.isActive(TASK_ID)).isFalse();
    }

    @Test
    void failureWithBizExceptionCarriesErrorCodeAndRetryableRules() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        when(documentMapper.selectActive(11L, TENANT_ID))
                .thenThrow(new BizException(ErrorCode.PARAM_INVALID, "bad input"));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        verify(taskExecution).failStep(TENANT_ID, TASK_ID, 102L, "SUMMARIZE_DOCUMENTS", "DOCUMENT_AGENT",
                "bad input", "A0402", "bad input");
        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "A0402", "bad input",
                ErrorCode.PARAM_INVALID.getUserTip(), false);
    }

    @Test
    void failureWithNonRetryableBizExceptionUsesCustomUserTip() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        when(documentMapper.selectActive(11L, TENANT_ID))
                .thenThrow(new BizException("A0301", "forbidden", "自定义提示", org.springframework.http.HttpStatus.FORBIDDEN));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "A0301", "forbidden", "自定义提示", false);
    }

    @Test
    void failureWithA0302IsNotRetryable() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        stubRunningTask(json(Map.of("parameters", params)));
        when(documentMapper.selectActive(11L, TENANT_ID))
                .thenThrow(new BizException("A0302", "denied", "无权限", org.springframework.http.HttpStatus.FORBIDDEN));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "A0302", "denied", "无权限", false);
    }

    @Test
    void failureDuringPlanStepMarksPlanStepFailed() {
        stubRunningTask(json(Map.of("text", "x")));
        doThrow(new RuntimeException("plan failed")).when(taskExecution)
                .startStep(anyLong(), anyLong(), anyLong(), anyString(), anyString());

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(taskExecution).failStep(TENANT_ID, TASK_ID, 101L, "PLAN_TASK", "SUPERVISOR",
                "plan failed", "B0001", "plan failed");
        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "B0001", "plan failed", "任务执行失败，请稍后重试。", true);
        verify(stepMapper).skipPendingSteps(TASK_ID, TENANT_ID);
    }

    @Test
    void failureWithoutMessageUsesExceptionSimpleName() {
        stubRunningTask(json(Map.of("text", "x")));
        when(stepMapper.maxSeq(TASK_ID, TENANT_ID)).thenThrow(new IllegalStateException());

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(stepMapper).skipPendingSteps(TASK_ID, TENANT_ID);
        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "B0001", "IllegalStateException",
                "任务执行失败，请稍后重试。", true);
        verify(taskExecution, never()).failStep(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    void failureSkippedWhenTaskAlreadyTerminal() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("documentIds", List.of("11"));
        Task running = task("RUNNING", json(Map.of("parameters", params)));
        Task succeeded = task("SUCCEEDED", json(Map.of("parameters", params)));
        when(taskMapper.selectTaskById(TASK_ID, TENANT_ID))
                .thenReturn(running, running, running, succeeded);
        when(documentMapper.selectActive(11L, TENANT_ID)).thenThrow(new RuntimeException("boom"));

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "DOCUMENT_PROCESSING", null);
        runSubmitted();

        verify(taskExecution, never()).failStep(anyLong(), anyLong(), anyLong(), anyString(), anyString(),
                anyString(), anyString(), anyString());
        verify(stepMapper, never()).skipPendingSteps(anyLong(), anyLong());
        verify(taskExecution, never()).failTask(anyLong(), anyLong(), anyString(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void scheduleTaskWithModelAwaitsConfirmationInsteadOfCompleting() {
        stubRunningTask(json(Map.of("text", "明天下午三点开周会")));
        QwenService qwenService = mock(QwenService.class);
        QwenProperties qwenProperties = new QwenProperties();
        qwenProperties.setApiKey("test-key");
        when(qwenService.chat(any())).thenReturn(new QwenChatResult(
                "{\"title\":\"周会\",\"startTime\":\"2026-12-30 15:00\",\"endTime\":\"2026-12-30 15:30\","
                        + "\"location\":\"3楼会议室\",\"attendees\":[\"张三\"],\"notes\":\"\"}",
                "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));
        ConfirmationMapper confirmationMapper = mock(ConfirmationMapper.class);
        TaskRunServiceImpl svc = new TaskRunServiceImpl(taskExecution, taskMapper, stepMapper, documentMapper,
                kbMapper, kbSearchService, objectMapper, taskExecutor, List.of(), qwenService,
                qwenProperties, confirmationMapper);

        svc.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "SCHEDULE_MANAGEMENT", null);
        runSubmitted();

        verify(confirmationMapper).insertTaskConfirmation(anyLong(), eq(TENANT_ID), eq("APPROVAL_SUBMIT"),
                eq(TASK_ID), eq(102L), eq(USER_ID), anyString(), anyString(), anyString(), eq("LOW"), any());
        verify(stepMapper).markWaitingConfirm(eq(102L), eq(TENANT_ID), anyLong());
        verify(taskMapper).updateResult(eq(TASK_ID), eq(TENANT_ID), anyString(), anyString());
        verify(taskExecution).transitionTo(TASK_ID, TENANT_ID, "WAITING_CONFIRM", 80, "PREPARE_SCHEDULE_ACTION");
        verify(taskExecution, never()).completeTask(anyLong(), anyLong(), anyString(), any());
        assertThat(svc.isActive(TASK_ID)).isFalse();
    }

    @Test
    void failureHandlingSwallowsSecondaryErrors() {
        stubRunningTask(json(Map.of("text", "x")));
        when(stepMapper.maxSeq(TASK_ID, TENANT_ID)).thenThrow(new RuntimeException("primary"));
        doThrow(new RuntimeException("secondary")).when(taskExecution)
                .failTask(anyLong(), anyLong(), anyString(), anyString(), anyString(), anyBoolean());

        service.submit(TASK_ID, TENANT_ID, USER_ID, ACTOR, "TASK_COLLABORATION", null);
        runSubmitted();

        verify(taskExecution).failTask(TASK_ID, TENANT_ID, "B0001", "primary", "任务执行失败，请稍后重试。", true);
        assertThat(service.isActive(TASK_ID)).isFalse();
    }
}
