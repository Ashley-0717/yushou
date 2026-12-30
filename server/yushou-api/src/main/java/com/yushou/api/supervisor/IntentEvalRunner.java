package com.yushou.api.supervisor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.llm.listener.QwenStreamListener;
import com.yushou.api.llm.model.QwenChatResult;
import com.yushou.api.llm.service.QwenService;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A1 评测执行器：拿固定评测集逐条跑路由，算总体与分场景准确率。
 *
 * <p>评测数据随应用放在 classpath 的 {@code /supervisor/intent_eval_set.json}，
 * 不新建表、不写业务库；离线评测关掉模型调用，只验规则兜底口径，保证任何环境可复现。
 */
public class IntentEvalRunner {

    public static final String RESOURCE = "/supervisor/intent_eval_set.json";

    public record EvalCase(String text, String expectedScene, boolean hasAttachments) {
    }

    public record EvalReport(
            int total,
            int correct,
            double accuracy,
            Map<String, Integer> sceneTotals,
            Map<String, Integer> sceneCorrect,
            List<String> mistakes) {
    }

    private final ObjectMapper objectMapper;

    public IntentEvalRunner(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 读取评测集，逐字段校验场景合法性，脏数据直接报错而不是悄悄跳过 */
    public List<EvalCase> loadCases() {
        try (InputStream in = IntentEvalRunner.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("intent eval set is missing: " + RESOURCE);
            }
            JsonNode root = objectMapper.readTree(in);
            JsonNode array = root.path("cases");
            if (!array.isArray()) {
                throw new IllegalStateException("intent eval set has no cases array");
            }
            List<EvalCase> cases = new ArrayList<>();
            for (JsonNode node : array) {
                String text = node.path("text").asText("").trim();
                String scene = node.path("expectedScene").asText("").trim();
                if (text.isEmpty() || !SupervisorScenes.isValid(scene)) {
                    throw new IllegalStateException("invalid eval case: " + node);
                }
                cases.add(new EvalCase(text, scene, node.path("hasAttachments").asBoolean(false)));
            }
            return List.copyOf(cases);
        } catch (IOException e) {
            throw new IllegalStateException("failed to read intent eval set", e);
        }
    }

    /** 用给定路由器跑一遍评测集 */
    public EvalReport evaluate(SupervisorRouter router) {
        List<EvalCase> cases = loadCases();
        Map<String, Integer> totals = new LinkedHashMap<>();
        Map<String, Integer> corrects = new LinkedHashMap<>();
        for (String scene : SupervisorScenes.ORDER) {
            totals.put(scene, 0);
            corrects.put(scene, 0);
        }
        List<String> mistakes = new ArrayList<>();
        int correct = 0;
        for (EvalCase item : cases) {
            totals.merge(item.expectedScene(), 1, Integer::sum);
            RouteDecision decision = router.route(item.text(), item.hasAttachments(), null);
            boolean hit = !decision.needClarify() && item.expectedScene().equals(decision.scene());
            if (hit) {
                correct++;
                corrects.merge(item.expectedScene(), 1, Integer::sum);
            } else {
                mistakes.add("期望=" + item.expectedScene() + " 实际=" + (decision.needClarify()
                        ? "澄清" : decision.scene()) + " 文本=" + item.text());
            }
        }
        double accuracy = cases.isEmpty() ? 0 : (double) correct / cases.size();
        return new EvalReport(cases.size(), correct, accuracy, totals, corrects, List.copyOf(mistakes));
    }

    /** 离线口径：模型调用关闭，只验关键词规则兜底，不依赖密钥、不消耗额度 */
    public EvalReport evaluateOffline() {
        SupervisorProperties props = new SupervisorProperties();
        props.setModelEnabled(false);
        QwenService offline = new QwenService() {
            @Override
            public QwenChatResult chat(List<Map<String, Object>> messages) {
                throw new IllegalStateException("offline eval must not call the model");
            }

            @Override
            public void stream(List<Map<String, Object>> messages, QwenStreamListener listener) {
                throw new IllegalStateException("offline eval must not call the model");
            }
        };
        SupervisorRouter router = new SupervisorRouter(
                new QwenIntentClassifier(offline, objectMapper, props), new RuleIntentClassifier(), props);
        return evaluate(router);
    }
}
