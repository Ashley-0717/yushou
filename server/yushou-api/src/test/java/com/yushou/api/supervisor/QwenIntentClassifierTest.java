package com.yushou.api.supervisor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;
import com.yushou.api.safety.ContentSafetyBlockedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 模型分类器：结构化 JSON 解析、非法输出降级、提示词口径。 */
class QwenIntentClassifierTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private QwenService qwen;
    private QwenIntentClassifier classifier;

    @BeforeEach
    void setUp() {
        qwen = mock(QwenService.class);
        classifier = new QwenIntentClassifier(qwen, mapper, new SupervisorProperties());
    }

    private void reply(String text) {
        when(qwen.chat(anyList())).thenReturn(new QwenChatResult(
                text, "qwen-plus", "stop", QwenChatResult.TokenUsage.ZERO, 10L, false));
    }

    @Test
    void parsesFencedJson() {
        reply("```json\n{\"scene\":\"TASK_COLLABORATION\",\"confidence\":0.87}\n```");
        RouteDecision decision = classifier.classify("把项目拆成几条待办", false);
        assertThat(decision).isNotNull();
        assertThat(decision.scene()).isEqualTo("TASK_COLLABORATION");
        assertThat(decision.confidence()).isEqualTo(0.87);
        assertThat(decision.source()).isEqualTo(RouteDecision.SOURCE_QWEN);
    }

    @Test
    void parsesJsonWithSurroundingText() {
        reply("好的，结果如下：{\"scene\":\"GENERAL\",\"confidence\":0.9}，请查收");
        RouteDecision decision = classifier.classify("你好", false);
        assertThat(decision).isNotNull();
        assertThat(decision.scene()).isEqualTo("GENERAL");
    }

    @Test
    void invalidSceneReturnsNull() {
        reply("{\"scene\":\"SOMETHING_ELSE\",\"confidence\":0.9}");
        assertThat(classifier.classify("随便", false)).isNull();
    }

    @Test
    void invalidConfidenceReturnsNull() {
        reply("{\"scene\":\"KNOWLEDGE_QA\",\"confidence\":1.8}");
        assertThat(classifier.classify("查一下制度", false)).isNull();
    }

    @Test
    void modelExceptionReturnsNull() {
        when(qwen.chat(anyList())).thenThrow(new RuntimeException("timeout"));
        assertThat(classifier.classify("查一下制度", false)).isNull();
    }

    @Test
    void contentSafetyBlockPropagatesInsteadOfDegrading() {
        when(qwen.chat(anyList())).thenThrow(
                new ContentSafetyBlockedException("input blocked by content safety policy"));

        assertThatThrownBy(() -> classifier.classify("能帮我代开发票吗？", false))
                .isInstanceOfSatisfying(ContentSafetyBlockedException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo("A0402");
                    assertThat(e.getUserTip()).isEqualTo("内容包含不合规信息，请修改后重试。");
                });
    }

    @Test
    void disabledModelDoesNotCallGateway() {
        SupervisorProperties props = new SupervisorProperties();
        props.setModelEnabled(false);
        QwenIntentClassifier offline = new QwenIntentClassifier(qwen, mapper, props);
        assertThat(offline.classify("查一下制度", false)).isNull();
        verify(qwen, org.mockito.Mockito.never()).chat(anyList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void promptContainsSixScenesAndNoExtraRoles() {
        reply("{\"scene\":\"GENERAL\",\"confidence\":0.9}");
        classifier.classify("你好", true);
        ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);
        verify(qwen).chat(captor.capture());
        List<Map<String, Object>> messages = captor.getValue();
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).get("role")).isEqualTo("system");
        String system = String.valueOf(messages.get(0).get("content"));
        for (String scene : SupervisorScenes.ORDER) {
            assertThat(system).contains(scene);
        }
        assertThat(String.valueOf(messages.get(1).get("content"))).contains("有附件");
    }
}
