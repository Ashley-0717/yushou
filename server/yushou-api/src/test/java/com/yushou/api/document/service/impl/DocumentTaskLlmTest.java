package com.yushou.api.document.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.document.dto.ComparisonRequest;
import com.yushou.api.document.dto.DraftRequest;
import com.yushou.api.document.dto.SummaryRequest;
import com.yushou.api.document.dto.TaskAcceptedResponse;
import com.yushou.api.document.model.ParseModels.ParseBlock;
import com.yushou.api.document.render.DraftFileRenderer;
import com.yushou.api.document.service.DocAccessService;
import com.yushou.api.document.support.DocAuditSupport;
import com.yushou.api.document.support.DocumentLlmGenerator;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.storage.config.StorageProperties;
import com.yushou.api.storage.service.FileStorageService;
import com.yushou.api.task.service.TaskExecutionService;
import com.yushou.mapper.DocumentMapper;
import com.yushou.mapper.DocumentSummaryMapper;
import com.yushou.mapper.ExportTaskMapper;
import com.yushou.mapper.FileObjectMapper;
import com.yushou.model.entity.Document;
import com.yushou.model.entity.DocumentSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B2 文档 AI 任务（8.6 摘要 / 8.7 比对 / 8.8 初稿）LLM 生成与本地降级契约：
 * - 模型可用：outputRefs 标注 answerMode=QWEN、modelName，并使用模型结果写入任务结果/摘要落库；
 * - 模型不可用或返回 null：回落本地抽取式（answerMode=LOCAL、modelName=local-extractive-1.0），任务不失败。
 */
class DocumentTaskLlmTest {

    private DocAccessService docAccess;
    private DocumentMapper documentMapper;
    private DocumentSummaryMapper documentSummaryMapper;
    private FileObjectMapper fileObjectMapper;
    private FileStorageService fileStorage;
    private TaskExecutionService taskExecution;
    private ExportTaskMapper exportMapper;
    private DocAuditSupport audit;
    private DraftFileRenderer renderer;
    private DocumentLlmGenerator llm;
    private ThreadPoolTaskExecutor executor;
    private DocumentTaskServiceImpl service;
    private Document doc1;
    private Document doc2;

    @BeforeEach
    void setUp() throws Exception {
        docAccess = mock(DocAccessService.class);
        documentMapper = mock(DocumentMapper.class);
        documentSummaryMapper = mock(DocumentSummaryMapper.class);
        fileObjectMapper = mock(FileObjectMapper.class);
        fileStorage = mock(FileStorageService.class);
        taskExecution = mock(TaskExecutionService.class);
        exportMapper = mock(ExportTaskMapper.class);
        audit = mock(DocAuditSupport.class);
        renderer = mock(DraftFileRenderer.class);
        llm = mock(DocumentLlmGenerator.class);
        executor = mock(ThreadPoolTaskExecutor.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        service = new DocumentTaskServiceImpl(docAccess, mock(KbAccessService.class), documentMapper,
                documentSummaryMapper, fileObjectMapper, fileStorage, new StorageProperties(), taskExecution,
                exportMapper, audit, renderer, llm, new ObjectMapper(), executor);

        UserPrincipal user = new UserPrincipal("200", "100", "300", "林晓彤", "a@example.com",
                Set.of("EMPLOYEE"), Set.of("document:process", "document:read"), 1);
        when(docAccess.requireUser()).thenReturn(user);
        when(docAccess.parseId(anyString(), anyString()))
                .thenAnswer(inv -> Long.parseLong(inv.getArgument(0)));
        when(docAccess.requiresSensitivityMask(any(), any())).thenReturn(false);

        doc1 = doc(123L, "差旅管理办法", blocksJson());
        doc2 = doc(124L, "差旅管理办法（修订版）", blocksJson());
        when(documentMapper.selectActive(anyLong(), eq(100L))).thenAnswer(inv -> {
            long id = inv.getArgument(0);
            if (id == 123L) {
                return doc1;
            }
            return id == 124L ? doc2 : null;
        });
        when(documentSummaryMapper.claimGenerating(anyLong(), eq(100L), eq(123L), anyLong(), eq(200L), any()))
                .thenReturn(1L);
        when(taskExecution.addStep(anyLong(), anyLong(), anyInt(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(901L);
        when(taskExecution.createTask(anyLong(), anyLong(), anyString(), anyString(), any(), any(),
                anyMap(), anyList())).thenReturn(700L);
        when(renderer.render(anyString(), anyList())).thenAnswer(inv ->
                new DraftFileRenderer.RenderedFile("docx-bytes".getBytes(), "DOCX", "docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", false));
    }

    private static Document doc(long id, String name, String blocksJson) {
        Document d = new Document();
        d.setId(id);
        d.setTenantId(100L);
        d.setName(name);
        d.setParseStatus("PARSED");
        d.setPageCount(2);
        d.setOcrUsed(false);
        d.setParseBlocks(blocksJson);
        return d;
    }

    private static String blocksJson() throws Exception {
        List<ParseBlock> blocks = List.of(
                new ParseBlock("b1", "TITLE", 1, "", "差旅管理办法", null, null),
                new ParseBlock("b2", "PARAGRAPH", 1, "第一章 总则",
                        "本制度适用于公司全体员工出差活动，员工应遵守本制度。", null, null),
                new ParseBlock("b3", "PARAGRAPH", 2, "第二章 住宿",
                        "一线城市住宿标准每晚不超过 600 元，其他城市不超过 450 元。", null, null));
        return new ObjectMapper().writeValueAsString(blocks);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> captureRefs() {
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(taskExecution).completeTask(anyLong(), anyLong(), anyString(), captor.capture());
        return captor.getValue();
    }

    @Test
    void summarizeUsesLlmSummaryAndReportsQwenMode() {
        when(llm.available()).thenReturn(true);
        when(llm.summarize(eq("差旅管理办法"), anyInt(), anyBoolean(), eq("住宿标准"), anyList()))
                .thenReturn(new DocumentLlmGenerator.LlmText(
                        "一、文档概况\n《差旅管理办法》共 2 页。\n二、主要内容\n一线城市住宿标准 600 元[1]。",
                        "qwen-plus"));

        TaskAcceptedResponse accepted = service.summarize("123", new SummaryRequest("住宿标准", null));
        assertThat(accepted.status()).isEqualTo("CREATED");

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("QWEN");
        assertThat(refs.get("modelName")).isEqualTo("qwen-plus");
        assertThat(String.valueOf(refs.get("summary"))).contains("一线城市住宿标准 600 元[1]")
                .doesNotContain("文档摘要\n一、文档概况");
        assertThat((List<?>) refs.get("citations")).isNotEmpty();

        ArgumentCaptor<DocumentSummary> summaryCap = ArgumentCaptor.forClass(DocumentSummary.class);
        verify(documentSummaryMapper).upsert(summaryCap.capture());
        assertThat(summaryCap.getValue().getSummary()).contains("一线城市住宿标准 600 元[1]");
    }

    @Test
    void summarizeFallsBackToLocalWhenLlmUnavailable() {
        when(llm.available()).thenReturn(false);

        service.summarize("123", new SummaryRequest("", null));

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("LOCAL");
        assertThat(refs.get("modelName")).isEqualTo(DocumentLlmGenerator.LOCAL_MODEL);
        assertThat(String.valueOf(refs.get("summary"))).contains("《差旅管理办法》文档摘要").contains("二、主要内容");
    }

    @Test
    void summarizeFallsBackToLocalWhenLlmReturnsNull() {
        when(llm.available()).thenReturn(true);
        when(llm.summarize(anyString(), anyInt(), anyBoolean(), anyString(), anyList())).thenReturn(null);

        service.summarize("123", new SummaryRequest("", null));

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("LOCAL");
        assertThat(refs.get("modelName")).isEqualTo(DocumentLlmGenerator.LOCAL_MODEL);
        assertThat(String.valueOf(refs.get("summary"))).contains("文档摘要");
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareUsesLlmDimensionsAndDifferenceSummary() {
        when(llm.available()).thenReturn(true);
        when(llm.suggestDimensions(anyList()))
                .thenReturn(new DocumentLlmGenerator.LlmDimensions(List.of("住宿标准"), "qwen-plus"));
        when(llm.differenceSummary(eq("住宿标准"), anyList()))
                .thenReturn(new DocumentLlmGenerator.LlmText("两份文档均规定住宿标准，具体金额需对照原文。", "qwen-plus"));

        service.compare(new ComparisonRequest(List.of("123", "124"), null, null));

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("QWEN");
        assertThat(refs.get("modelName")).isEqualTo("qwen-plus");
        Map<String, Object> comparison = (Map<String, Object>) refs.get("comparison");
        assertThat((List<String>) comparison.get("dimensions")).containsExactly("住宿标准");
        List<Map<String, Object>> items = (List<Map<String, Object>>) comparison.get("items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("dimension")).isEqualTo("住宿标准");
        assertThat(items.get(0).get("differenceSummary")).isEqualTo("两份文档均规定住宿标准，具体金额需对照原文。");
        assertThat((List<?>) items.get(0).get("findings")).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareFallsBackToLocalWhenLlmUnavailable() {
        when(llm.available()).thenReturn(false);

        service.compare(new ComparisonRequest(List.of("123", "124"), null, null));

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("LOCAL");
        assertThat(refs.get("modelName")).isEqualTo(DocumentLlmGenerator.LOCAL_MODEL);
        Map<String, Object> comparison = (Map<String, Object>) refs.get("comparison");
        // 本地兜底：标题维度（TITLE 块「差旅管理办法」）
        assertThat((List<String>) comparison.get("dimensions")).contains("差旅管理办法");
    }

    @Test
    @SuppressWarnings("unchecked")
    void draftUsesLlmParagraphsAndReportsQwenMode() throws Exception {
        when(llm.available()).thenReturn(true);
        when(llm.generateDraft(eq("按差旅制度起草一份出差申请说明"), anyList(), eq("MEDIUM"), eq("")))
                .thenReturn(new DocumentLlmGenerator.LlmDraft(
                        List.of("出差申请说明", "一、出差事由", "按公司差旅管理办法执行[1]。"), "qwen-plus"));

        service.draft(new DraftRequest("按差旅制度起草一份出差申请说明", List.of("123"), null, "DOCX", "MEDIUM"));

        ArgumentCaptor<List<String>> paragraphsCap = ArgumentCaptor.forClass(List.class);
        verify(renderer).render(eq("DOCX"), paragraphsCap.capture());
        assertThat(paragraphsCap.getValue()).containsExactly("出差申请说明", "一、出差事由", "按公司差旅管理办法执行[1]。");

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("QWEN");
        assertThat(refs.get("modelName")).isEqualTo("qwen-plus");
        assertThat(refs.get("documentId")).isNotNull();
        assertThat((List<?>) refs.get("citations")).isNotEmpty();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<InputStream> inCap = ArgumentCaptor.forClass(InputStream.class);
        verify(fileStorage).put(anyString(), inCap.capture(), anyLong(), anyString());
        assertThat(inCap.getValue()).isInstanceOf(ByteArrayInputStream.class);
    }

    @Test
    @SuppressWarnings("unchecked")
    void draftFallsBackToLocalTemplateWhenLlmUnavailable() {
        when(llm.available()).thenReturn(false);

        service.draft(new DraftRequest("按差旅制度起草一份出差申请说明", List.of("123"), null, "DOCX", "MEDIUM"));

        ArgumentCaptor<List<String>> paragraphsCap = ArgumentCaptor.forClass(List.class);
        verify(renderer).render(eq("DOCX"), paragraphsCap.capture());
        assertThat(paragraphsCap.getValue()).anyMatch(p -> p.startsWith("初稿："))
                .contains("一、背景与目的", "二、主要内容");

        Map<String, Object> refs = captureRefs();
        assertThat(refs.get("answerMode")).isEqualTo("LOCAL");
        assertThat(refs.get("modelName")).isEqualTo(DocumentLlmGenerator.LOCAL_MODEL);
    }

    /** 确保测试不依赖真实 Qwen 配置：构造 QwenProperties 但不注入密钥时生成器不可用。 */
    @Test
    void generatorWithBlankKeyIsUnavailable() {
        DocumentLlmGenerator real = new DocumentLlmGenerator(mock(com.yushou.api.llm.service.QwenService.class),
                new QwenProperties());
        assertThat(real.available()).isFalse();
    }
}
