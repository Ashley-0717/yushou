package com.yushou.api.safety;

/**
 * B5 内容安全统一守卫（全系统唯一入口，挂在 Qwen 模型网关与业务调用之间）。
 *
 * <p>约定：
 * <ul>
 *   <li><b>输入侧</b>：{@link #checkInput(String, String)} 对用户输入（全部 user 消息拼接）做 Prompt 注入检测与敏感词匹配；
 *       命中 BLOCK → 调用方应阻断本次模型调用；MASK → 文本脱敏（调用方可选择是否改写入参）；ALERT → 仅告警放行。</li>
 *   <li><b>输出侧</b>：{@link #checkOutput(String, String)} 对模型输出做敏感词脱敏（无论规则动作是 BLOCK 还是 MASK，
 *       输出侧统一降级为等长掩码替换，不中断流式输出）；Prompt 注入检测仅在输入侧执行。</li>
 *   <li>总开关 {@code yushou.content-safety.enabled} 默认关闭；关闭时所有检查立即返回 PASS，无额外开销、不访问数据库。</li>
 *   <li>流式输出需要调用 {@link #maxMaskKeywordLength()} 做尾部缓冲（保留最长规则长度 - 1 个字符），避免敏感词跨增量片段漏检。</li>
 * </ul>
 * </p>
 */
public interface ContentSafetyGuard {

    /** 仅用于关闭态/单测的直通实现。 */
    ContentSafetyGuard NO_OP = new ContentSafetyGuard() {
        @Override
        public boolean isEnabled() {
            return false;
        }

        @Override
        public ContentSafetyDecision checkInput(String scene, String text) {
            return ContentSafetyDecision.pass(text);
        }

        @Override
        public ContentSafetyDecision checkOutput(String scene, String text) {
            return ContentSafetyDecision.pass(text);
        }

        @Override
        public int maxMaskKeywordLength() {
            return 0;
        }
    };

    /** 总开关是否打开。 */
    boolean isEnabled();

    /**
     * 输入侧检查（Prompt 注入 + 敏感词规则）。
     *
     * @param scene 场景标识（如 llm / chat），仅用于日志与指标
     * @param text  待检查文本
     */
    ContentSafetyDecision checkInput(String scene, String text);

    /**
     * 输出侧检查（仅敏感词规则，命中统一做等长掩码替换）。
     */
    ContentSafetyDecision checkOutput(String scene, String text);

    /** 当前生效规则中最长关键词长度（字符数）；0 表示无需流式缓冲。 */
    int maxMaskKeywordLength();
}
