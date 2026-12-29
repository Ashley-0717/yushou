package com.yushou.api.knowledge.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QueryTermsTest {

    @Test
    void extractsCoreTermsFromQuestion() {
        assertThat(QueryTerms.extract("什么是刻意练习"))
                .containsExactly("刻意", "意练", "练习");
        assertThat(QueryTerms.extract("如何申请报销"))
                .containsExactly("申请", "请报", "报销");
        assertThat(QueryTerms.extract("报销标准是什么"))
                .containsExactly("报销", "销标", "标准");
    }

    @Test
    void dropsQuestionAndPolitenessWordsAnywhere() {
        assertThat(QueryTerms.extract("请问一下，制度里报销的流程怎么走？"))
                .contains("报销", "流程")
                .doesNotContain("请问", "怎么", "什么");
        assertThat(QueryTerms.extract("介绍一下费曼学习法"))
                .contains("费曼", "曼学", "学习", "习法");
    }

    @Test
    void keepsEnglishAndDigitTokensWithWordBoundaries() {
        List<String> terms = QueryTerms.extract("What is RAG？");
        assertThat(terms).containsExactly("rag");
        assertThat(QueryTerms.extract("How to configure B+ tree index")).contains("tree", "index");
        assertThat(QueryTerms.matches("基于 RAG 的企业问答", List.of("rag"))).isTrue();
        assertThat(QueryTerms.matches("storage engine 说明", List.of("rag"))).isFalse();
        assertThat(QueryTerms.matches("RAG技术实践", List.of("rag"))).isTrue();
    }

    @Test
    void returnsEmptyForPureStopWordQueriesAndSkipsFiltering() {
        assertThat(QueryTerms.extract("为什么")).isEmpty();
        assertThat(QueryTerms.extract("是什么")).isEmpty();
        assertThat(QueryTerms.extract("请问")).isEmpty();
        assertThat(QueryTerms.extract("  ")).isEmpty();
        assertThat(QueryTerms.matches("任意内容", List.of())).isTrue();
        assertThat(QueryTerms.matches("任意内容", null)).isTrue();
    }

    @Test
    void matchesChineseTermsBySubstring() {
        assertThat(QueryTerms.matches("一、什么是刻意练习？", List.of("刻意", "意练", "练习"))).isTrue();
        assertThat(QueryTerms.matches("**B+树为什么IO的次数会更少：**", List.of("刻意", "意练", "练习"))).isFalse();
        assertThat(QueryTerms.matches("", List.of("刻意"))).isFalse();
        assertThat(QueryTerms.matches(null, List.of("刻意"))).isFalse();
    }
}
