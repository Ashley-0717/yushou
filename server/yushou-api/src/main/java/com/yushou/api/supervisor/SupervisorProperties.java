package com.yushou.api.supervisor;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 总调度路由的可调参数，支持环境变量注入（yushou.supervisor.*）。 */
@Data
@Component
@ConfigurationProperties(prefix = "yushou.supervisor")
public class SupervisorProperties {

    /** 是否调用 Qwen 做结构化分类；关掉则只用规则兜底（离线评测/无密钥环境） */
    private boolean modelEnabled = true;

    /** 把握程度低于这条线就先澄清，不硬路由 */
    private double confidenceThreshold = 0.62;

    /** 澄清时最多给几个候选场景 */
    private int maxCandidates = 3;

    /** 送进模型的用户文本最大长度，避免长文本浪费额度 */
    private int maxPromptChars = 1000;
}
