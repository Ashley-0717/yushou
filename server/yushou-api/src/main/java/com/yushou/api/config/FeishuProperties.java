package com.yushou.api.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 飞书开放平台配置（前缀 {@code yushou.feishu}）。
 *
 * <p>App ID/Secret 用于 OIDC 登录与调用开放平台 API；{@code verificationToken}/{@code encryptKey}
 * 仅用于 16.1 事件订阅/卡片回调的验签与 AES 解密，全部通过环境变量注入，不写入代码或仓库。</p>
 */
@Data
@Component
@ConfigurationProperties(prefix = "yushou.feishu")
public class FeishuProperties {

    /** 飞书应用 App ID（cli_xxx） */
    private String appId;

    /** 飞书应用 App Secret */
    private String appSecret;

    /** 事件订阅回调验签 token（飞书开放平台「事件与回调」配置，环境变量注入，不硬编码） */
    private String verificationToken;

    /** 事件订阅加密密钥 Encrypt Key（配置后事件体为 AES 加密，环境变量注入，不硬编码） */
    private String encryptKey;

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

    /**
     * 飞书业务端口 Mock 开关：true 时由 MockFeishuPortConfiguration 注册 6 个内存适配器
     * （不访问飞书开放平台，返回可预测的假 ID），用于本地联调与单测；生产保持 false。
     */
    private boolean mockEnabled;

    /**
     * 16.1 群聊消息授权群 ID 白名单（逗号分隔的 chat_id，oc_xxx）；为空表示不处理任何群聊消息。
     */
    private String authorizedGroupIds = "";

    /**
     * 16.1 机器人 open_id（ou_xxx）：群聊消息判定是否 @ 机器人用；为空时授权群内消息带 mentions 即视为 @ 机器人。
     */
    private String botOpenId = "";

    /**
     * 6.1 飞书开放平台 API 根地址（默认 https://open.feishu.cn；本地 HTTP 桩测试时通过配置覆盖）。
     */
    private String apiBaseUrl = "https://open.feishu.cn";

    /**
     * 6.1 真实日历适配器创建/更新/取消日程所用日历 ID（应用需为该日历协作者）；
     * 为空时真实日历写操作直接失败 C0201，不猜测用户主日历。
     */
    private String calendarId = "";
}
