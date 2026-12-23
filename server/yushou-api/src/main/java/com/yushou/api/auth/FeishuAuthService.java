package com.yushou.api.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
public class FeishuAuthService {

    private final FeishuProperties props;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final RestClient restClient = RestClient.create();

    /** 授权码 -> user_access_token */
    public String exchangeCode(String code) {
        String body = restClient.post()
                .uri(props.getTokenUrl())
                .contentType(MediaType.APPLICATION_JSON)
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
    public JsonNode getUserInfo(String userAccessToken) {
        String body = restClient.get()
                .uri(uriBuilder -> uriBuilder.path(props.getUserInfoUrl())
                        .queryParam("user_id_type", "open_id").build())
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

    public String buildAuthorizeUrl(String state) {
        return props.getAuthorizeUrl()
                + "?client_id=" + props.getAppId()
                + "&redirect_uri=" + java.net.URLEncoder.encode(props.getRedirectUri(), java.nio.charset.StandardCharsets.UTF_8)
                + "&response_type=code"
                + "&scope=contact:user.base:readonly%20contact:user.email:readonly"
                + "&state=" + state;
    }
}
