package com.yushou.api.safety;

import java.util.List;

/**
 * 一次内容安全检查的判定结果。
 *
 * @param verdict    判定结果（PASS / MASK / BLOCK）
 * @param text       处理后的文本：MASK/BLOCK 时敏感词替换为掩码字符（等长），PASS 时为原文
 * @param categories 命中的规则分类列表（去重、仅用于日志/指标/审计，不含敏感词原文）
 * @param matchCount 命中规则次数（含 ALERT）
 */
public record ContentSafetyDecision(
        ContentSafetyVerdict verdict,
        String text,
        List<String> categories,
        int matchCount) {

    public ContentSafetyDecision {
        text = text == null ? "" : text;
        categories = categories == null ? List.of() : List.copyOf(categories);
    }

    public static ContentSafetyDecision pass(String text) {
        return new ContentSafetyDecision(ContentSafetyVerdict.PASS, text == null ? "" : text, List.of(), 0);
    }

    public boolean blocked() {
        return verdict == ContentSafetyVerdict.BLOCK;
    }
}
