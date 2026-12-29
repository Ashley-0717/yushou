package com.yushou.api.safety;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * B5 内容安全守卫配置（前缀 yushou.content-safety）。
 *
 * <p>总开关默认关闭：灰度验收通过后通过环境变量 {@code CONTENT_SAFETY_ENABLED=true} 打开。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "yushou.content-safety")
public class ContentSafetyProperties {

    /** 总开关；false 时守卫直接放行（零额外开销） */
    private boolean enabled = false;

    /** 输入侧 Prompt 注入检测（内置中英文模式），仅在总开关打开时生效 */
    private boolean promptInjectionEnabled = true;

    /** 额外敏感词（逗号分隔），与 content_safety_rule 表规则合并；默认动作 BLOCK */
    private String sensitiveWords = "";

    /** 规则表刷新间隔（毫秒），最小按 1000ms 生效 */
    private long ruleRefreshIntervalMs = 60_000L;

    /** 脱敏替换字符 */
    private String maskChar = "*";
}
