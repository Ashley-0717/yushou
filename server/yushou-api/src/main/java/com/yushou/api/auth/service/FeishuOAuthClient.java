package com.yushou.api.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.dto.FeishuIdentity;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import com.yushou.api.framework.auth.AuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 飞书 OAuth2 授权码换票。
 * 支持两种模式：
 *  - mock（yushou.auth.mock-enabled=true，默认）：不访问飞书，返回配置的演示身份，便于本地联调；
 *  - 真实模式：authen/v2/oauth/token（失败回退 authen/v1/oidc/access_token）换取 user_access_token，
 *    再调用 authen/v1/user_info 获取 open_id / union_id / tenant_key。
 * 密钥只从环境变量读取，日志不输出 code / token / secret。
 */
@Component
public class FeishuOAuthClient {

    private static final Logger log = LoggerFactory.getLogger(FeishuOAuthClient.class);
    private static final Set<Integer> INVALID_GRANT_CODES = Set.of(
            20003, 20008, 20029, 20030, 20031, 20050, 20051, 99991668, 99991663);

    private final AuthProperties props;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public FeishuOAuthClient(AuthProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public FeishuIdentity exchangeCode(String code, String redirectUri) {
        if (props.isMockEnabled()) {
            AuthProperties.Feishu m = props.getFeishu();
            return new FeishuIdentity(m.getMockOpenId(), m.getMockUnionId(), m.getMockName(),
                    m.getMockAvatarUrl(), m.getMockEmail(), m.getMockTenantKey());
        }
        AuthProperties.Feishu cfg = props.getFeishu();
        if (!StringUtils.hasText(cfg.getAppId()) || !StringUtils.hasText(cfg.getAppSecret())) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app credentials not configured");
        }
        String userAccessToken = exchangeForUserToken(cfg, code, redirectUri);
        return fetchUserInfo(cfg, userAccessToken);
    }

    private String exchangeForUserToken(AuthProperties.Feishu cfg, String code, String redirectUri) {
        String baseUrl = trimTrailingSlash(cfg.getBaseUrl());
        // 1) 优先使用 OAuth 2.0（v2）端点
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("grant_type", "authorization_code");
            body.put("client_id", cfg.getAppId());
            body.put("client_secret", cfg.getAppSecret());
            body.put("code", code);
            if (StringUtils.hasText(redirectUri)) {
                body.put("redirect_uri", redirectUri);
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/open-apis/authen/v2/oauth/token"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 404) {
                return exchangeWithV1(cfg, code, redirectUri);
            }
            JsonNode json = objectMapper.readTree(response.body());
            String token = extractAccessToken(json);
            if (token != null) {
                return token;
            }
            int codeValue = json.path("code").asInt(-1);
            if (INVALID_GRANT_CODES.contains(codeValue)) {
                throw new BizException(ErrorCode.FEISHU_AUTH_FAILED, "feishu authorization code invalid or expired");
            }
            log.warn("feishu v2 oauth token exchange failed, httpStatus={}, feishuCode={}", response.statusCode(), codeValue);
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu oauth interrupted");
        } catch (Exception e) {
            log.warn("feishu v2 oauth token exchange error: {}", e.getClass().getSimpleName());
        }
        // 2) 回退到 v1 OIDC 端点
        return exchangeWithV1(cfg, code, redirectUri);
    }

    private String exchangeWithV1(AuthProperties.Feishu cfg, String code, String redirectUri) {
        String baseUrl = trimTrailingSlash(cfg.getBaseUrl());
        String appToken = fetchTenantAccessToken(cfg, baseUrl);
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("grant_type", "authorization_code");
            body.put("code", code);
            if (StringUtils.hasText(redirectUri)) {
                body.put("redirect_uri", redirectUri);
            }
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/open-apis/authen/v1/oidc/access_token"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Authorization", "Bearer " + appToken)
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(response.body());
            String token = extractAccessToken(json);
            if (token != null) {
                return token;
            }
            int codeValue = json.path("code").asInt(-1);
            log.warn("feishu v1 oauth token exchange failed, feishuCode={}", codeValue);
            if (INVALID_GRANT_CODES.contains(codeValue) || json.path("data").isMissingNode()) {
                throw new BizException(ErrorCode.FEISHU_AUTH_FAILED, "feishu authorization code invalid or expired");
            }
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu token exchange failed");
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu oauth interrupted");
        } catch (Exception e) {
            log.warn("feishu v1 oauth token exchange error: {}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu token exchange error");
        }
    }

    private String fetchTenantAccessToken(AuthProperties.Feishu cfg, String baseUrl) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("app_id", cfg.getAppId());
            body.put("app_secret", cfg.getAppSecret());
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/open-apis/auth/v3/tenant_access_token/internal"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(response.body());
            if (json.path("code").asInt(-1) != 0) {
                log.warn("feishu tenant_access_token failed, code={}", json.path("code").asInt(-1));
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app authentication failed");
            }
            String token = json.path("tenant_access_token").asText("");
            if (!StringUtils.hasText(token)) {
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu tenant_access_token missing");
            }
            return token;
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu oauth interrupted");
        } catch (Exception e) {
            log.warn("feishu tenant token error: {}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app authentication error");
        }
    }

    private FeishuIdentity fetchUserInfo(AuthProperties.Feishu cfg, String userAccessToken) {
        String baseUrl = trimTrailingSlash(cfg.getBaseUrl());
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/open-apis/authen/v1/user_info"))
                    .timeout(Duration.ofSeconds(8))
                    .header("Authorization", "Bearer " + userAccessToken)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode json = objectMapper.readTree(response.body());
            JsonNode data = json.path("data");
            String openId = data.path("open_id").asText("");
            if (json.path("code").asInt(-1) != 0 || !StringUtils.hasText(openId)) {
                log.warn("feishu user_info failed, code={}", json.path("code").asInt(-1));
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu user info unavailable");
            }
            return new FeishuIdentity(
                    openId,
                    data.path("union_id").asText(""),
                    data.path("name").asText(""),
                    data.path("avatar_url").asText(""),
                    data.path("email").asText(""),
                    data.path("tenant_key").asText(""));
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu oauth interrupted");
        } catch (Exception e) {
            log.warn("feishu user_info error: {}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu user info request error");
        }
    }

    private String extractAccessToken(JsonNode json) {
        if (json == null) {
            return null;
        }
        String topLevel = json.path("access_token").asText("");
        if (StringUtils.hasText(topLevel)) {
            return topLevel;
        }
        String nested = json.path("data").path("access_token").asText("");
        return StringUtils.hasText(nested) ? nested : null;
    }

    private String trimTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
