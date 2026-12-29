package com.yushou.api.supervisor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;

/**
 * A1 总调度路由器：会话入口唯一接线点。
 *
 * <p>判定顺序：页面显式指定（sceneHint）→ Qwen 结构化输出 → 关键词规则兜底 → 低把握澄清。
 * 需要澄清时返回空场景，调用方据此不建任务、不写消息，只把候选与提示交给人选。
 */
@Service
public class SupervisorRouter {

    private final QwenIntentClassifier modelClassifier;
    private final RuleIntentClassifier ruleClassifier;
    private final SupervisorProperties props;

    @Autowired
    public SupervisorRouter(QwenIntentClassifier modelClassifier, SupervisorProperties props) {
        this(modelClassifier, new RuleIntentClassifier(), props);
    }

    public SupervisorRouter(QwenIntentClassifier modelClassifier, RuleIntentClassifier ruleClassifier,
                            SupervisorProperties props) {
        this.modelClassifier = modelClassifier;
        this.ruleClassifier = ruleClassifier;
        this.props = props;
    }

    /**
     * @param content        用户文本
     * @param hasAttachments 是否带附件
     * @param sceneHint      页面传入的场景提示，AUTO 或空表示交给意图识别
     */
    public RouteDecision route(String content, boolean hasAttachments, String sceneHint) {
        String hint = sceneHint == null ? "" : sceneHint.trim().toUpperCase(Locale.ROOT);
        if (StringUtils.hasText(hint) && !"AUTO".equals(hint) && SupervisorScenes.isValid(hint)) {
            return RouteDecision.routed(hint, 1.0, RouteDecision.SOURCE_EXPLICIT);
        }

        // 顺序：模型优先（能懂口语）→ 规则兜底 → 两者都拿不准才澄清。
        // 「要么送对、要么问清」：只有模型与规则都低置信时问一句，而不是规则 0 分就拦下模型能答对的话。
        RouteDecision model = modelClassifier.classify(content, hasAttachments);
        RouteDecision rule = ruleClassifier.classify(content, hasAttachments);

        // 模型给出高置信且场景合法，优先采信模型
        if (model != null && model.confidence() >= props.getConfidenceThreshold()
                && SupervisorScenes.isValid(model.scene())) {
            return RouteDecision.routed(model.scene(), model.confidence(), model.source());
        }

        // 模型拿不准或不可用，回退规则：规则高置信则用规则
        if (rule.confidence() >= props.getConfidenceThreshold() && SupervisorScenes.isValid(rule.scene())) {
            return RouteDecision.routed(rule.scene(), rule.confidence(), rule.source());
        }

        // 模型与规则都拿不准（空泛输入、跨场景、并列拿不准）→ 澄清
        return clarificationFrom(rule);
    }

    /** 把「拿不准」的判定统一转成澄清结果，候选直接取判定里已带出的前几个 */
    private RouteDecision clarificationFrom(RouteDecision decision) {
        List<String> candidates = decision.candidates();
        int max = Math.max(1, props.getMaxCandidates());
        if (candidates.size() > max) {
            candidates = candidates.subList(0, max);
        }
        return RouteDecision.clarification(questionOf(candidates), List.copyOf(candidates));
    }

    /** 澄清文案：候选给中文名，候选值本身仍是场景枚举，方便前端带 sceneHint 重发 */
    private static String questionOf(List<String> candidates) {
        if (candidates.isEmpty()) {
            return "我没太确定你想办哪类事，能把话说得更具体一点吗？";
        }
        StringBuilder sb = new StringBuilder("我没太确定你想办哪类事，选一个我好接着办：");
        for (int i = 0; i < candidates.size(); i++) {
            if (i > 0) {
                sb.append("；");
            }
            sb.append(i + 1).append(". ").append(SupervisorScenes.displayName(candidates.get(i)));
        }
        return sb.append("；也可以直接把话说具体点。").toString();
    }
}
