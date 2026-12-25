package com.yushou.api.auth.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.service.FeishuAuthService;
import com.yushou.api.config.FeishuProperties;
import com.yushou.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * 飞书 OIDC：授权码换 user_access_token，再取用户信息。
 * 端点见 https://open.feishu.cn/document/uAjLw4CM/ukTMukTMukTM/reference/authen-v1/oidc-access_token
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeishuAuthServiceImpl implements FeishuAuthService {

    private final FeishuProperties props;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final RestClient restClient = RestClient.create();

    private volatile String cachedAppAccessToken;
    private volatile long appAccessTokenExpireAt;

    /** app_id/app_secret -> app_access_token（带缓存，约 2h 有效，提前 5 分钟刷新） */
    private synchronized String getAppAccessToken() {
        long now = System.currentTimeMillis();
        if (cachedAppAccessToken != null && now < appAccessTokenExpireAt) {
            return cachedAppAccessToken;
        }
        String body = restClient.post()
                .uri(props.getAppAccessTokenUrl())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("app_id", props.getAppId(), "app_secret", props.getAppSecret()))
                .retrieve()
                .body(String.class);
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root.path("code").asInt(-1) != 0) {
                throw BizException.thirdParty("C0201",
                        "feishu app_access_token failed: " + root.path("msg").asText());
            }
            String token = root.path("app_access_token").asText();
            long expire = root.path("expire").asLong(7200);
            cachedAppAccessToken = token;
            appAccessTokenExpireAt = now + Math.max(60, expire - 300) * 1000L;
            return token;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.thirdParty("C0001", "feishu app_access_token parse failed");
        }
    }

    /** 授权码 -> user_access_token（OIDC 换 token 接口要求 Authorization: Bearer app_access_token） */
    @Override
    public String exchangeCode(String code) {
        String body = restClient.post()
                .uri(props.getTokenUrl())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + getAppAccessToken())
                .body(Map.of("grant_type", "authorization_code", "code", code))
                .retrieve()
                .body(String.class);
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root.path("code").asInt(-1) != 0) {
                throw BizException.thirdParty("C0201",
                        "feishu token exchange failed: " + root.path("msg").asText());
            }
            return root.path("data").path("access_token").asText();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.thirdParty("C0001", "feishu oidc response parse failed");
        }
    }

    /** user_access_token -> 用户信息（open_id/union_id/name/email/mobile） */
    @Override
    public JsonNode getUserInfo(String userAccessToken) {
        String body = restClient.get()
                // 不能用 UriBuilder.path(完整 URL)：会把 https:// 压成 https:/，导致请求路径非法
                .uri(props.getUserInfoUrl() + "?user_id_type=open_id")
                .header("Authorization", "Bearer " + userAccessToken)
                .retrieve()
                .body(String.class);
        try {
            JsonNode root = objectMapper.readTree(body);
            if (root.path("code").asInt(-1) != 0) {
                throw BizException.thirdParty("C0201",
                        "feishu userinfo failed: " + root.path("msg").asText());
            }
            return root.path("data");
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw BizException.thirdParty("C0001", "feishu userinfo parse failed");
        }
    }

    @Override
    public String buildAuthorizeUrl(String state) {
        return props.getAuthorizeUrl()
                + "?client_id=" + props.getAppId()
                + "&redirect_uri=" + java.net.URLEncoder.encode(props.getRedirectUri(), java.nio.charset.StandardCharsets.UTF_8)
                + "&response_type=code"
                + "&scope=contact:user.base:readonly%20contact:user.email:readonly"
                + "&state=" + state;
    }
}
