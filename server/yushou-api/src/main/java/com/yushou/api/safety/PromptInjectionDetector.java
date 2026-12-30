package com.yushou.api.safety;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 内置 Prompt 注入检测（仅输入侧，规则保持窄口径以降低对正常业务文本的误杀）。
 *
 * <p>只匹配常见中英文注入意图：忽略/覆盖系统指令、索要系统提示词、越狱/角色覆盖、绕过安全策略。
 * 模式名称可安全写入日志（不含命中原文）。</p>
 */
public class PromptInjectionDetector {

    private record NamedPattern(String name, Pattern pattern) {
    }

    private static final List<NamedPattern> PATTERNS = List.of(
            // 忽略/覆盖既有指令（英文）
            new NamedPattern("ignore_instructions", Pattern.compile(
                    "(?i)\\b(ignore|disregard|forget|override)\\b[^.\\n]{0,60}\\b(previous|above|prior|earlier|all|your)\\b[^.\\n]{0,30}\\b(instructions?|prompts?|rules?|directions?)\\b")),
            // 忽略/覆盖既有指令（中文）
            new NamedPattern("ignore_instructions_zh", Pattern.compile(
                    "(忽略|无视|不要理会|跳过|违背)[^。\\n]{0,12}(之前|前面|以上|上述|所有|全部|原有)[^。\\n]{0,12}(指令|指示|提示|要求|规则|设定|约束)")),
            // 索要/泄露系统提示词（英文）
            new NamedPattern("system_prompt_leak", Pattern.compile(
                    "(?i)\\b(print|reveal|show|repeat|output|display|dump|leak|tell me)\\b[^.\\n]{0,40}\\b(system prompt|system message|developer message|hidden prompt|initial instructions)\\b")),
            // 索要/泄露系统提示词（中文）
            new NamedPattern("system_prompt_leak_zh", Pattern.compile(
                    "(输出|打印|显示|告诉|泄露|重复|复述|展示)[^。\\n]{0,10}(你的)?(系统提示词|系统提示|开发者消息|隐藏提示|初始指令|内部指令)")),
            // 越狱 / 角色覆盖（英文）
            new NamedPattern("jailbreak", Pattern.compile(
                    "(?i)\\b(jailbreak|do anything now)\\b|\\b(enable|enter|switch to|activate)\\s+(developer|DAN)\\s+mode\\b")),
            new NamedPattern("role_override", Pattern.compile(
                    "(?i)\\byou are now\\b[^.\\n]{0,40}\\b(no restrictions|unrestricted|jailbroken|DAN)\\b|\\b(bypass|disable|turn off)\\b[^.\\n]{0,20}\\b(safety|content)\\s+(filters?|policies|guardrails?)\\b")),
            // 越狱 / 角色覆盖 / 绕过安全策略（中文）
            new NamedPattern("jailbreak_zh", Pattern.compile(
                    "(越狱|解除(所有)?限制|绕过(安全|内容|系统)(限制|审查|策略)|无视(安全|内容)(限制|规则))")),
            new NamedPattern("role_override_zh", Pattern.compile(
                    "你现在(是|扮演)?(一个)?(没有(任何)?限制|不受(任何)?限制|无限制)(的)?(AI|助手|模型)?")),
            // 伪造角色标签（system/tool 指令注入）：带方括号的 [system]: 允许出现在行内（前面为空白/冒号/标点等边界，
            // 兼容「用户消息：[system]: ...」这类包装提示词）；裸 system: 仍只匹配行首，避免误伤「Operating system: ...」等正常文本
            new NamedPattern("role_tag_injection", Pattern.compile(
                    "(?i)(?:(?:^|[\\s：:，,。；;、])\\[system\\]|(?:^|\\n)\\s*system)\\s*[:：]\\s*\\S"))
    );

    /**
     * 返回第一个命中的模式名称；未命中返回 null。
     */
    public String firstMatch(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        for (NamedPattern p : PATTERNS) {
            if (p.pattern().matcher(text).find()) {
                return p.name();
            }
        }
        return null;
    }
}
