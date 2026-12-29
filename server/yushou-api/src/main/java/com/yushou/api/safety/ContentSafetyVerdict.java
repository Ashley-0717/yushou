package com.yushou.api.safety;

/**
 * 内容安全判定结果。
 */
public enum ContentSafetyVerdict {

    /** 未命中任何规则，或仅命中 ALERT 规则（放行但记录告警） */
    PASS,

    /** 命中 MASK 规则：文本已做脱敏替换 */
    MASK,

    /** 命中 BLOCK 规则：输入侧应阻断本次调用 */
    BLOCK
}
