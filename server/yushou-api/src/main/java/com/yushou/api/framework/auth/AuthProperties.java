package com.yushou.api.framework.auth;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 鉴权开关与免登录白名单（yushou.auth.*）。
 *
 * <p>enforce=false（过渡期默认）：有合法 JWT 就写入 AuthContext，不强制所有接口登录，保证现有联调端点兼容；
 * B1 完成认证章节并迁移前端后改为 true，所有非白名单 /api 接口强制 Bearer。</p>
 */
@Component
@ConfigurationProperties(prefix = "yushou.auth")
@Getter
@Setter
public class AuthProperties {

    private boolean enforce = false;

    private List<String> publicPaths = new ArrayList<>(List.of(
            "/api/auth/feishu/**",
            "/api/auth/feishu_login",
            "/api/auth/refresh",
            "/api/auth/refreshs",
            "/api/webhooks/**",
            "/api/health",
            "/api/health/**"
    ));
}
