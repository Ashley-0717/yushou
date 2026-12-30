package com.yushou.api.document.support;

import com.yushou.api.config.QwenProperties;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B2 文档 LLM 生成器行为契约：
 * 摘要/初稿/比对维度/差异概括的成功路径、[n] 引用校验、无密钥/异常/空回复降级（返回 null）。
 */
class DocumentLlmGeneratorTest {

    private static QwenProperties propsWithKey() {
        QwenProperties props = new QwenProperties();
        props.setApiKey("test-key");
        props.setModel("qwen-plus");
        return props;
    }

    private static QwenChatResult chatResult(String reply, String model) {
        return new QwenChatResult(reply, model, "stop", QwenChatResult.TokenUsage.ZERO, 12L, false);
    }

    private static List<DocumentLlmGenerator.Source> sources(int n) {
        List<DocumentLlmGenerator.Source> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(new DocumentLlmGenerator.Source(i, "差旅管理办法", i, "第二章 住宿",
                    "住宿标准条款内容 " + i));
        }
        return list;
    }

    @Test
    void unavailableWithoutApiKeyReturnsNullAndNeverCallsModel() {
        QwenService qwen = mock(QwenService.class);
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, new QwenProperties());

        assertThat(generator.available()).isFalse();
        assertThat(generator.summarize("差旅管理办法", 2, false, "", sources(1))).isNull();
        assertThat(generator.generateDraft("起草通知", sources(1), "MEDIUM", "")).isNull();
        assertThat(generator.suggestDimensions(List.of(
                new DocumentLlmGenerator.DocOutline("A", "- 总则")))).isNull();
        assertThat(generator.differenceSummary("住宿标准", List.of(
                new DocumentLlmGenerator.Finding("A", "quote", true)))).isNull();
        verify(qwen, never()).chat(any());
    }

    @Test
    void summarizeKeepsValidMarkersStripsInvalidAndReportsModelName() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult(
                "**一、文档概况**\n差旅住宿按城市分级。\n二、主要内容\n一线城市 600 元[1]，其他城市 450 元[9]。",
                "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        DocumentLlmGenerator.LlmText result = generator.summarize("差旅管理办法", 3, true, "住宿标准", sources(2));

        assertThat(result).isNotNull();
        assertThat(result.modelName()).isEqualTo("qwen-plus");
        assertThat(result.text()).contains("一、文档概况", "[1]").doesNotContain("[9]", "**");
        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        verify(qwen).chat(captor.capture());
        String prompt = String.valueOf(captor.getValue().get(1).get("content"));
        assertThat(prompt).contains("关注点：住宿标准").contains("[1] 《差旅管理办法》第 1 页")
                .contains("扫描件/图片页");
    }

    @Test
    void summarizeReturnsNullOnModelFailureOrBlankReply() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenThrow(new RuntimeException("boom"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());
        assertThat(generator.summarize("差旅管理办法", 2, false, "", sources(1))).isNull();

        QwenService blank = mock(QwenService.class);
        when(blank.chat(any())).thenReturn(chatResult("   ", "qwen-plus"));
        DocumentLlmGenerator blankGen = new DocumentLlmGenerator(blank, propsWithKey());
        assertThat(blankGen.summarize("差旅管理办法", 2, false, "", sources(1))).isNull();
    }

    @Test
    void generateDraftSplitsParagraphsStripsMarkdownAndInvalidMarkers() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult(
                "出差申请说明\n\n## 一、出差事由\n根据差旅管理办法，住宿标准为 600 元[1]，餐补按标准执行[7]。\n- 二、审批流程\n按流程审批。",
                "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        DocumentLlmGenerator.LlmDraft draft = generator.generateDraft("起草出差申请说明", sources(1), "MEDIUM", "");

        assertThat(draft).isNotNull();
        assertThat(draft.modelName()).isEqualTo("qwen-plus");
        assertThat(draft.paragraphs()).containsExactly(
                "出差申请说明", "一、出差事由", "根据差旅管理办法，住宿标准为 600 元[1]，餐补按标准执行。", "二、审批流程", "按流程审批。");
    }

    @Test
    void generateDraftWithoutSourcesStillCallsModelWithInstructionOnlyPrompt() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("初稿标题\n正文[1]。", "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        DocumentLlmGenerator.LlmDraft draft = generator.generateDraft("起草通知", List.of(), "SHORT", "通知模板");

        assertThat(draft).isNotNull();
        // 无参考资料时任何 [n] 都是越界标记，应被剥离
        assertThat(draft.paragraphs()).containsExactly("初稿标题", "正文。");
        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        verify(qwen).chat(captor.capture());
        String prompt = String.valueOf(captor.getValue().get(1).get("content"));
        assertThat(prompt).contains("未提供参考资料").contains("模板：通知模板").contains("简短");
    }

    @Test
    void suggestDimensionsParsesFencedJsonAndDedupesCapped() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult(
                "```json\n[\"付款条件\",\"付款条件\",\" \",\"违约责任\",\"争议解决\",\"生效条件\",\"保密\",\"其他\"]\n```",
                "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        DocumentLlmGenerator.LlmDimensions dims = generator.suggestDimensions(List.of(
                new DocumentLlmGenerator.DocOutline("A", "- 付款条件：30 天")));

        assertThat(dims).isNotNull();
        assertThat(dims.modelName()).isEqualTo("qwen-plus");
        assertThat(dims.dimensions()).containsExactly("付款条件", "违约责任", "争议解决", "生效条件", "保密");
    }

    @Test
    void suggestDimensionsReturnsNullOnUnparseableReply() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("无法提取维度", "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        assertThat(generator.suggestDimensions(List.of(
                new DocumentLlmGenerator.DocOutline("A", "- 总则")))).isNull();
    }

    @Test
    void differenceSummaryReturnsFirstLineAndNullOnFailure() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("\n  A 文档付款期 30 天，B 文档为 60 天。\n补充说明", "qwen-plus"));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());

        DocumentLlmGenerator.LlmText summary = generator.differenceSummary("付款条件", List.of(
                new DocumentLlmGenerator.Finding("A", "付款期 30 天", true),
                new DocumentLlmGenerator.Finding("B", "", false)));

        assertThat(summary).isNotNull();
        assertThat(summary.text()).isEqualTo("A 文档付款期 30 天，B 文档为 60 天。");
        assertThat(summary.modelName()).isEqualTo("qwen-plus");
        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        verify(qwen).chat(captor.capture());
        String prompt = String.valueOf(captor.getValue().get(1).get("content"));
        assertThat(prompt).contains("《A》：付款期 30 天").contains("《B》：（未提及该维度）");

        QwenService failing = mock(QwenService.class);
        when(failing.chat(any())).thenThrow(new IllegalStateException("down"));
        DocumentLlmGenerator failingGen = new DocumentLlmGenerator(failing, propsWithKey());
        assertThat(failingGen.differenceSummary("付款条件", List.of(
                new DocumentLlmGenerator.Finding("A", "x", true)))).isNull();
    }

    @Test
    void modelNameBlankFallsBackToConfiguredModelAndTruncates() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("摘要[1]。", ""));
        DocumentLlmGenerator generator = new DocumentLlmGenerator(qwen, propsWithKey());
        assertThat(generator.summarize("文档", 1, false, "", sources(1)).modelName()).isEqualTo("qwen-plus");

        QwenService longName = mock(QwenService.class);
        when(longName.chat(any())).thenReturn(chatResult("摘要[1]。", "x".repeat(100)));
        DocumentLlmGenerator longGen = new DocumentLlmGenerator(longName, propsWithKey());
        assertThat(longGen.summarize("文档", 1, false, "", sources(1)).modelName()).hasSize(64);
    }
}
