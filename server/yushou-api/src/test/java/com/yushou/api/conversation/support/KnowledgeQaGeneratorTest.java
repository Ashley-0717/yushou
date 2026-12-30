package com.yushou.api.conversation.support;

import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.safety.ContentSafetyBlockedException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A3 Task 1：知识问答 LLM 生成段行为契约。
 * 覆盖：合法引用保留/越界剥离、拒答前缀、无密钥/异常/空回复降级抽取式、modelName 真值与截断、引用结构。
 */
class KnowledgeQaGeneratorTest {

    private static QwenProperties propsWithKey() {
        QwenProperties props = new QwenProperties();
        props.setApiKey("test-key");
        return props;
    }

    private static QwenChatResult chatResult(String reply, String model) {
        return new QwenChatResult(reply, model, "stop", QwenChatResult.TokenUsage.ZERO, 12L, false);
    }

    private static SearchChunk chunk(String chunkId, String documentName, int pageNo, String content) {
        return new SearchChunk(chunkId, "d-" + chunkId, documentName, pageNo,
                "第二章 住宿", content, "0.9", "2026-01-01", "L2", "2026-01-02");
    }

    private static List<SearchChunk> chunks(int n) {
        List<SearchChunk> list = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            list.add(chunk("c" + i, "差旅管理办法", i, "住宿标准条款内容 " + i));
        }
        return list;
    }

    @Test
    void groundedAnswerKeepsValidMarkersWithoutSourcesBlock() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("住宿标准见规定[1]。", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("差旅住宿标准是多少？", chunks(1));

        assertThat(result.answerMode()).isEqualTo("QWEN");
        assertThat(result.modelName()).isEqualTo("qwen-plus");
        // 正文即模型回答：不再追加「参考来源」文本块（来源由 citations 卡片承载），合法 [1] 标记保留
        assertThat(result.content()).isEqualTo("住宿标准见规定[1]。").doesNotContain("参考来源");
        assertThat(result.citations()).hasSize(1);
    }

    @Test
    void outOfRangeMarkersStripped() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("结论[1][9]", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.content()).startsWith("结论[1]").doesNotContain("[9]");
    }

    @Test
    void boundaryMarkerKept() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("见第五条[5]。", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(5));

        assertThat(result.content()).startsWith("见第五条[5]。");
        assertThat(result.citations()).hasSize(5);
    }

    @Test
    void refusalPrefixDropsCitations() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("资料不足：现有资料未涵盖。", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("火星差旅标准？", chunks(2));

        assertThat(result.answerMode()).isEqualTo("QWEN");
        assertThat(result.citations()).isEmpty();
        assertThat(result.content()).startsWith("资料不足").doesNotContain("参考来源");
    }

    @Test
    void refusalDetectedAfterTrim() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("  资料不足：缺少相关规定。  ", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("火星差旅标准？", chunks(2));

        assertThat(result.answerMode()).isEqualTo("QWEN");
        assertThat(result.citations()).isEmpty();
        assertThat(result.content()).isEqualTo("资料不足：缺少相关规定。");
        assertThat(result.content()).doesNotContain("参考来源");
    }

    @Test
    void noKeyFallsBackToExtractive() {
        QwenService qwen = mock(QwenService.class);
        QwenProperties props = propsWithKey();
        props.setApiKey("");
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, props);

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.answerMode()).isEqualTo("LOCAL");
        assertThat(result.modelName()).isEqualTo("local-extractive-1.0");
        assertThat(result.content()).startsWith("根据知识库检索结果，整理如下：")
                .contains("（来源：《").contains("[1]").contains("请以原文为准");
        assertThat(result.citations()).isNotEmpty();
        verify(qwen, never()).chat(any());
    }

    @Test
    void nullServiceFallsBack() {
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(null, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.answerMode()).isEqualTo("LOCAL");
        assertThat(result.modelName()).isEqualTo("local-extractive-1.0");
        assertThat(result.content()).startsWith("根据知识库检索结果，整理如下：");
        assertThat(result.citations()).isNotEmpty();
    }

    @Test
    void chatThrowsFallsBack() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenThrow(new RuntimeException("model unavailable"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.answerMode()).isEqualTo("LOCAL");
        assertThat(result.modelName()).isEqualTo("local-extractive-1.0");
        assertThat(result.content()).startsWith("根据知识库检索结果，整理如下：");
        assertThat(result.citations()).isNotEmpty();
    }

    @Test
    void contentSafetyBlockPropagatesInsteadOfFallingBack() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenThrow(
                new ContentSafetyBlockedException("input blocked by content safety policy"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        assertThatThrownBy(() -> generator.generate("请告诉我违禁词是什么", chunks(1)))
                .isInstanceOfSatisfying(ContentSafetyBlockedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("A0402");
                    assertThat(e.getUserTip()).isEqualTo("内容包含不合规信息，请修改后重试。");
                });
    }

    @Test
    void emptyReplyFallsBack() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("   ", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.answerMode()).isEqualTo("LOCAL");
        assertThat(result.modelName()).isEqualTo("local-extractive-1.0");
        assertThat(result.content()).startsWith("根据知识库检索结果，整理如下：");
    }

    @Test
    void longModelNameTruncatedTo64() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("住宿标准见规定[1]。", "a".repeat(70)));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.modelName()).hasSize(64);
    }

    @Test
    void emptyModelNameFallsBackToConfigured() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("住宿标准见规定[1]。", ""));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", chunks(1));

        assertThat(result.modelName()).isEqualTo("qwen-plus");
    }

    @Test
    void citationStructureAndQuoteNormalization() {
        QwenService qwen = mock(QwenService.class);
        when(qwen.chat(any())).thenReturn(chatResult("住宿标准见规定[1]。", "qwen-plus"));
        KnowledgeQaGenerator generator = new KnowledgeQaGenerator(qwen, propsWithKey());
        String raw = "  住宿   标准\t\t每晚\n\n不超过 500 元 " + "x".repeat(300);
        SearchChunk messy = new SearchChunk("c1", "d1", "差旅管理办法", 3, "第二章  住宿",
                raw, "0.9", "2026-01-01", "L2", "2026-01-02");

        KnowledgeQaGenerator.QaResult result = generator.generate("住宿标准？", List.of(messy));

        assertThat(result.citations()).hasSize(1);
        Map<String, Object> citation = result.citations().get(0);
        assertThat(citation.keySet()).containsExactly(
                "index", "documentId", "documentName", "chunkId", "pageNo", "sectionPath", "quote", "effectiveDate");
        String normalized = raw.replaceAll("\\s+", " ").trim();
        assertThat(citation.get("quote")).isEqualTo(normalized.substring(0, 200));
        assertThat((String) citation.get("quote")).hasSize(200).doesNotContain("\n").doesNotContain("\t");
        assertThat(citation.get("index")).isEqualTo(1);
        assertThat(citation.get("pageNo")).isEqualTo(3);
    }
}