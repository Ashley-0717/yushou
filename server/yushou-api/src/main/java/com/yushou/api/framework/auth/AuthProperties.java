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
 *
 * <p>同时承载第五章认证与用户会话配置：accessToken / refreshToken / 二次验证令牌有效期、
 * 本地联调 mock 登录开关与飞书应用配置。</p>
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
            "/api/health/**",
            // 5.9 头像读取：<img> 无法携带 Authorization，以签名 URL 作为凭证（签名校验在接口内完成）
            "/api/users/*/avatar",
            // 14.3 文件签名下载：外部系统（如百炼语音识别）及浏览器新标签页拉取文件无法带 JWT，由过期时间 + HMAC 签名校验
            "/api/files/*/content",
            // 14.3 L3 敏感文档脱敏副本：同样由短时 HMAC 签名鉴权，浏览器直接打开无需 JWT
            "/api/files/*/masked_content"
    ));

    /** accessToken 有效期（秒），接口文档 2.8：2 小时 */
    private long accessTokenTtlSeconds = 7200;

    /** refreshToken 有效期（秒），接口文档 2.8：7 天 */
    private long refreshTokenTtlSeconds = 604800;

    /** 二次验证令牌有效期（秒），接口文档 5.5：5 分钟 */
    private long reauthTokenTtlSeconds = 300;

    /**
     * 本地/联调 mock 开关：为 true 时不调用飞书开放平台，登录直接映射到配置的演示身份。
     * 生产环境必须设为 false（AUTH_MOCK_ENABLED=false）。
     */
    private boolean mockEnabled = false;

    private final Feishu feishu = new Feishu();

    @Getter
    @Setter
    public static class Feishu {

        private String appId = "";
        private String appSecret = "";
        private String baseUrl = "https://open.feishu.cn";
        /** 登录回调地址；二次验证（5.5 无 redirectUri 入参）时使用 */
        private String redirectUri = "";
        /** mock 模式下的飞书身份（需与 user_identity 中已绑定的 open_id 一致） */
        private String mockOpenId = "ou_mock_linxiaotong";
        private String mockUnionId = "on_mock_linxiaotong";
        private String mockName = "林晓彤";
        private String mockEmail = "linxiaotong@example.com";
        private String mockAvatarUrl = "";
        private String mockTenantKey = "feishu_demo_tenant";
    }
}
