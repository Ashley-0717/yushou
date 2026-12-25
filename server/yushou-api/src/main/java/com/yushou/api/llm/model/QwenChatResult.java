package com.yushou.api.llm.model;

/**
 * Qwen 模型网关一次调用的结果（同步返回或流式结束时汇总）。
 *
 * @param reply       模型回复原文
 * @param model       实际使用的模型名（可能是备用模型，由供应商返回或请求值回填）
 * @param finishReason 结束原因，如 stop / length / content_filter
 * @param usage       token 用量；供应商未返回时为零值
 * @param latencyMs   总耗时（毫秒）
 * @param fallback    是否由备用模型完成（发生了模型级降级）
 */
public record QwenChatResult(
        String reply,
        String model,
        String finishReason,
        TokenUsage usage,
        long latencyMs,
        boolean fallback) {

    /**
     * 模型 token 用量。
     */
    public record TokenUsage(int promptTokens, int completionTokens, int totalTokens) {
        public static final TokenUsage ZERO = new TokenUsage(0, 0, 0);
    }
}
