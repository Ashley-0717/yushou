package com.yushou.api.conversation.support;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationQuerySupportTest {

    @Test
    void followUpWithReferentialCueIsDetected() {
        assertThat(ConversationQuerySupport.isFollowUpQuery("那审批流程呢")).isTrue();
        assertThat(ConversationQuerySupport.isFollowUpQuery("它的有效期多久")).isTrue();
        assertThat(ConversationQuerySupport.isFollowUpQuery("继续")).isTrue();
        assertThat(ConversationQuerySupport.isFollowUpQuery("上述要求适用于哪些人")).isTrue();
    }

    @Test
    void standaloneQuestionIsNotFollowUp() {
        assertThat(ConversationQuerySupport.isFollowUpQuery("报销流程是什么")).isFalse();
        assertThat(ConversationQuerySupport.isFollowUpQuery("年假怎么算")).isFalse();
        assertThat(ConversationQuerySupport.isFollowUpQuery("应该找谁审批")).isFalse();
        // “其他/其它”是普通限定词，不应被单字“它”误判为追问
        assertThat(ConversationQuerySupport.isFollowUpQuery("其他部门的报销流程")).isFalse();
        assertThat(ConversationQuerySupport.isFollowUpQuery("")).isFalse();
        assertThat(ConversationQuerySupport.isFollowUpQuery(null)).isFalse();
    }

    @Test
    void noPreviousContentOnlySearchesCurrentQuestion() {
        assertThat(ConversationQuerySupport.searchCandidates("报销流程是什么", ""))
                .containsExactly("报销流程是什么");
        assertThat(ConversationQuerySupport.searchCandidates("报销流程是什么", null))
                .containsExactly("报销流程是什么");
    }

    @Test
    void followUpPrefersCombinedQueryThenFallsBackToCurrent() {
        assertThat(ConversationQuerySupport.searchCandidates("那审批流程呢", "报销制度是什么"))
                .containsExactly("报销制度是什么 那审批流程呢", "那审批流程呢");
    }

    @Test
    void normalQuestionPrefersCurrentThenCombinedFallback() {
        assertThat(ConversationQuerySupport.searchCandidates("审批需要多久", "报销制度是什么"))
                .containsExactly("审批需要多久", "报销制度是什么 审批需要多久");
    }

    @Test
    void blankCurrentQuestionYieldsNoCandidates() {
        assertThat(ConversationQuerySupport.searchCandidates("   ", "报销制度是什么")).isEmpty();
        assertThat(ConversationQuerySupport.searchCandidates(null, "报销制度是什么")).isEmpty();
    }

    @Test
    void candidatesTrimWhitespaceAroundInputs() {
        List<String> candidates = ConversationQuerySupport.searchCandidates("  那审批流程呢 ", " 报销制度是什么  ");
        assertThat(candidates).containsExactly("报销制度是什么 那审批流程呢", "那审批流程呢");
    }
}
