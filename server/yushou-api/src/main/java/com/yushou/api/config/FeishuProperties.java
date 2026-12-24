package com.yushou.api.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "yushou.feishu")
public class FeishuProperties {

    /** 飞书应用 App ID（cli_xxx） */
    private String appId;

    /** 飞书应用 App Secret */
    private String appSecret;

    /** OIDC 回调地址，须与飞书后台配置一致 */
    private String redirectUri;

    /** OIDC 授权页 */
    private String authorizeUrl = "https://accounts.feishu.cn/open-apis/authen/v1/authorize";

    /** OIDC 换 token */
    private String tokenUrl = "https://open.feishu.cn/open-apis/authen/v1/oidc/access_token";

    /** 获取 app_access_token（OIDC 换 token 接口的 Authorization 头需要） */
    private String appAccessTokenUrl = "https://open.feishu.cn/open-apis/auth/v3/app_access_token/internal";

    /** OIDC 用户信息 */
    private String userInfoUrl = "https://open.feishu.cn/open-apis/authen/v1/user_info";

    /** 登录成功后跳回的前端地址 */
    private String webBaseUrl = "http://localhost:5173";
}
