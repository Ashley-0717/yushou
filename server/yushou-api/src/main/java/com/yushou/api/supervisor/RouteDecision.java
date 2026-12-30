package com.yushou.api.supervisor;

import java.util.List;

/**
 * 路由结果契约（A1）：会话入口一次判定后交给下游的结构。
 *
 * <p>五个核心字段：
 * <ul>
 *   <li>{@code scene}：命中的场景枚举；需要澄清时为空串（不落库、不硬路由）；</li>
 *   <li>{@code confidence}：0~1 的把握程度；</li>
 *   <li>{@code source}：EXPLICIT（页面指定）/ QWEN（模型结构化输出）/ RULE（关键词兜底）；</li>
 *   <li>{@code needClarify}：是否先向用户澄清；</li>
 *   <li>{@code clarifyQuestion}：澄清提示文案，仅 needClarify=true 时有值。</li>
 * </ul>
 * {@code candidates} 为澄清时给出的候选场景枚举（最多 3 个），前端选中后带 sceneHint 重发；
 * 已确定路由时为空列表。
 */
public record RouteDecision(
        String scene,
        double confidence,
        String source,
        boolean needClarify,
        String clarifyQuestion,
        List<String> candidates) {

    public static final String SOURCE_EXPLICIT = "EXPLICIT";
    public static final String SOURCE_QWEN = "QWEN";
    public static final String SOURCE_RULE = "RULE";

    public RouteDecision {
        scene = scene == null ? "" : scene;
        source = source == null ? "" : source;
        clarifyQuestion = clarifyQuestion == null ? "" : clarifyQuestion;
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    /** 已确定路由：不带澄清信息 */
    public static RouteDecision routed(String scene, double confidence, String source) {
        return new RouteDecision(scene, confidence, source, false, "", List.of());
    }

    /** 拿不准：不带场景、不落库，只给提示与候选 */
    public static RouteDecision clarification(String question, List<String> candidates) {
        return new RouteDecision("", 0.0, "", true, question, candidates);
    }
}
