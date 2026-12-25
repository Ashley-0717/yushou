package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 飞书开放平台 tenant_access_token 获取与缓存（6.1 真实适配器共用）。
 *
 * <p>契约：{@code POST /open-apis/auth/v3/tenant_access_token/internal}，body 为
 * {@code {"app_id": "...", "app_secret": "..."}}；返回 {@code code=0} 时取
 * {@code tenant_access_token} 与 {@code expire}（秒，默认 7200）。缓存有效期 = expire - 300s
 * （至少 60s），提前刷新；并发下仅一个线程回源。token / secret 不写入日志。</p>
 */
public class FeishuTenantTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(FeishuTenantTokenProvider.class);
    private static final int DEFAULT_EXPIRE_SECONDS = 7200;
    private static final long REFRESH_AHEAD_SECONDS = 300L;
    private static final long MIN_TTL_SECONDS = 60L;
    private static final int RATE_LIMIT_CODE = 99991400;

    private final String baseUrl;
    private final String appId;
    private final String appSecret;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Clock clock;
    private final Duration timeout;

    private final Object lock = new Object();
    private volatile String cachedToken;
    private volatile long expireAtMillis;

    public FeishuTenantTokenProvider(String baseUrl, String appId, String appSecret,
                                     ObjectMapper objectMapper, HttpClient httpClient, Clock clock,
                                     Duration timeout) {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.appId = appId;
        this.appSecret = appSecret;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.clock = clock;
        this.timeout = timeout;
    }

    /** 返回可用的 tenant_access_token；缓存未过期直接返回，否则回源刷新。 */
    public String getTenantAccessToken() {
        long now = clock.millis();
        String token = cachedToken;
        if (token != null && now < expireAtMillis) {
            return token;
        }
        synchronized (lock) {
            now = clock.millis();
            if (cachedToken != null && now < expireAtMillis) {
                return cachedToken;
            }
            return fetchAndCache(now);
        }
    }

    /** 令牌失效（接口返回 token 无效错误码）时清空缓存，下次调用重新获取。 */
    public void invalidate() {
        synchronized (lock) {
            cachedToken = null;
            expireAtMillis = 0L;
        }
    }

    private String fetchAndCache(long nowMillis) {
        if (!StringUtils.hasText(appId) || !StringUtils.hasText(appSecret)) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app credentials not configured");
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("app_id", appId);
            body.put("app_secret", appSecret);
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(baseUrl + "/open-apis/auth/v3/tenant_access_token/internal"))
                    .timeout(timeout)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int httpStatus = response.statusCode();
            if (httpStatus == 429) {
                throw new BizException(ErrorCode.FEISHU_RATE_LIMITED, "feishu tenant token rate limited");
            }
            JsonNode json = objectMapper.readTree(response.body() == null ? "{}" : response.body());
            int code = json.path("code").asInt(-1);
            if (code == RATE_LIMIT_CODE) {
                throw new BizException(ErrorCode.FEISHU_RATE_LIMITED, "feishu tenant token rate limited");
            }
            if (httpStatus >= 400 || code != 0) {
                log.warn("feishu tenant_access_token failed, httpStatus={}, feishuCode={}", httpStatus, code);
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app authentication failed");
            }
            String token = json.path("tenant_access_token").asText("");
            if (!StringUtils.hasText(token)) {
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu tenant_access_token missing");
            }
            int expire = json.path("expire").asInt(DEFAULT_EXPIRE_SECONDS);
            long ttlSeconds = Math.max(MIN_TTL_SECONDS, expire - REFRESH_AHEAD_SECONDS);
            cachedToken = token;
            expireAtMillis = nowMillis + ttlSeconds * 1000L;
            return token;
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu tenant token interrupted");
        } catch (Exception e) {
            log.warn("feishu tenant token error: {}", e.getClass().getSimpleName());
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu app authentication error");
        }
    }

    private static String trimTrailingSlash(String value) {
        String v = value == null ? "" : value.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }
}
