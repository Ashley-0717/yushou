package com.yushou.api.framework.web;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 接口协议层开关（yushou.api.*）。
 *
 * <p>过渡期默认：只校验显式传入的 X-API-Version，不强制要求携带；待前端统一带上后把
 * require-version 打开。</p>
 */
@Component
@ConfigurationProperties(prefix = "yushou.api")
@Getter
@Setter
public class ApiProperties {

    public static final String DEFAULT_VERSION = "1.0";

    private String version = DEFAULT_VERSION;
    private boolean requireVersion = false;
    private boolean versionCheckEnabled = true;
    /** 不校验版本号的路径（外部回调等非用户接口）。 */
    private List<String> excludedPaths = new ArrayList<>(List.of("/api/webhooks/**"));
}
