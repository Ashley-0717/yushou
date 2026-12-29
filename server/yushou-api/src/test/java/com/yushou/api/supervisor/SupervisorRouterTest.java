package com.yushou.api.supervisor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A1 总调度路由：显式场景、模型结构化输出、规则兜底、低置信度澄清。 */
class SupervisorRouterTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private QwenService qwen;
    private SupervisorProperties props;
    private SupervisorRouter router;

    @BeforeEach
    void setUp() {
        qwen = mock(QwenService.class);
        props = new SupervisorProperties();
        router = new SupervisorRouter(new QwenIntentClassifier(qwen, mapper, props),
                new RuleIntentClassifier(), props);
    }

    private void modelReplies(String reply) {
        when(qwen.chat(anyList())).thenReturn(new QwenChatResult(
                reply, "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));
    }

    @Test
    void explicitSceneHintSkipsModel() {
        RouteDecision decision = router.route("随便说点什么", false, "KNOWLEDGE_QA");
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.KNOWLEDGE_QA);
        assertThat(decision.confidence()).isEqualTo(1.0);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_EXPLICIT);
        assertThat(decision.needClarify()).isFalse();
        verify(qwen, never()).chat(anyList());
    }

    @Test
    void autoHintUsesQwenStructuredOutput() {
        modelReplies("```json\n{\"scene\":\"SCHEDULE_MANAGEMENT\",\"confidence\":0.93}\n```");
        RouteDecision decision = router.route("明天下午三点开个会", false, "AUTO");
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.SCHEDULE_MANAGEMENT);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_QWEN);
        assertThat(decision.confidence()).isEqualTo(0.93);
        assertThat(decision.needClarify()).isFalse();
        assertThat(decision.candidates()).isEmpty();
        assertThat(decision.clarifyQuestion()).isEmpty();
    }

    @Test
    void modelFailureFallsBackToRules() {
        when(qwen.chat(anyList())).thenThrow(new RuntimeException("model unavailable"));
        RouteDecision decision = router.route("帮我给这份合同做一份摘要", false, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.DOCUMENT_PROCESSING);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_RULE);
        assertThat(decision.needClarify()).isFalse();
    }

    @Test
    void invalidModelSceneFallsBackToRules() {
        modelReplies("{\"scene\":\"NOT_A_SCENE\",\"confidence\":0.99}");
        RouteDecision decision = router.route("把纪要整理一下", false, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.MEETING_MINUTES);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_RULE);
    }

    @Test
    void lowConfidenceModelIsReplacedByRules() {
        modelReplies("{\"scene\":\"GENERAL\",\"confidence\":0.2}");
        RouteDecision decision = router.route("看下我今天的日程", false, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.SCHEDULE_MANAGEMENT);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_RULE);
    }

    @Test
    void ambiguousTextMustClarifyWithoutScene() {
        modelReplies("{\"scene\":\"MEETING_MINUTES\",\"confidence\":0.3}");
        RouteDecision decision = router.route("纪要里提到的待办", false, null);
        assertThat(decision.needClarify()).isTrue();
        assertThat(decision.scene()).isEmpty();
        assertThat(decision.clarifyQuestion()).contains("选一个");
        assertThat(decision.candidates()).isNotEmpty().hasSizeLessThanOrEqualTo(3);
        assertThat(SupervisorScenes.SCENES).containsAll(decision.candidates());
    }

    @Test
    void modelDisabledUsesRulesOnly() {
        props.setModelEnabled(false);
        RouteDecision decision = router.route("公司的报销制度在哪里查", false, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.KNOWLEDGE_QA);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_RULE);
        verify(qwen, never()).chat(anyList());
    }

    @Test
    void everydayChatRoutesToGeneral() {
        props.setModelEnabled(false);
        RouteDecision decision = router.route("你好", false, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.GENERAL);
        assertThat(decision.needClarify()).isFalse();
    }

    @Test
    void attachmentIsStrongDocumentSignal() {
        props.setModelEnabled(false);
        RouteDecision decision = router.route("麻烦看一下", true, null);
        assertThat(decision.scene()).isEqualTo(SupervisorScenes.DOCUMENT_PROCESSING);
        assertThat(decision.confidence()).isGreaterThanOrEqualTo(0.9);
    }

    @Test
    void contractHasFiveCoreFieldsAndCandidateList() {
        RouteDecision decision = RouteDecision.clarification("选一个", List.of("KNOWLEDGE_QA", "GENERAL"));
        assertThat(decision.scene()).isEmpty();
        assertThat(decision.confidence()).isEqualTo(0.0);
        assertThat(decision.source()).isEmpty();
        assertThat(decision.needClarify()).isTrue();
        assertThat(decision.clarifyQuestion()).isEqualTo("选一个");
        assertThat(decision.candidates()).containsExactly("KNOWLEDGE_QA", "GENERAL");
    }
}
