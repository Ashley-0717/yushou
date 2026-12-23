package com.yushou.api.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 跨域来源白名单（yushou.cors.allowed-origins）。
 *
 * <p>本地开发默认允许 localhost/127.0.0.1 任意端口；生产域名通过配置显式列出，
 * 不使用 "*" 以免带凭证请求被任意站点跨域调用。</p>
 */
@Component
@ConfigurationProperties(prefix = "yushou.cors")
@Getter
@Setter
public class CorsProperties {

    private List<String> allowedOrigins = new ArrayList<>(List.of(
            "http://localhost:*",
            "http://127.0.0.1:*",
            "https://yushou.yanlei.fun",
            "https://yushou.lingsan.top"
    ));
}
