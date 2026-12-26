package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 6.1 飞书开放平台客户端单测：令牌获取/缓存/失效重试、错误码映射 C0201/C0202、鉴权头与查询串。
 */
class FeishuOpenApiClientTest {

    private HttpServer server;
    private String baseUrl;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<String> authHeaders = new CopyOnWriteArrayList<>();
    private final AtomicInteger tokenHits = new AtomicInteger();
    private volatile String tokenValue = "t-initial";
    /** 第 2 次及以后向令牌端点返回的令牌（模拟重新签发）；为 null 时沿用 tokenValue。 */
    private volatile String nextTokenValue;
    private volatile int tokenExpire = 7200;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/open-apis/auth/v3/tenant_access_token/internal", exchange -> {
            int hit = tokenHits.incrementAndGet();
            String body = readBody(exchange);
            assertThat(body).contains("app_id").contains("app_secret");
            String issued = (hit == 1 || nextTokenValue == null) ? tokenValue : nextTokenValue;
            respond(exchange, 200, "{\"code\":0,\"msg\":\"ok\",\"tenant_access_token\":\""
                    + issued + "\",\"expire\":" + tokenExpire + "}");
        });
        server.createContext("/open-apis/ping", exchange -> {
            authHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
            String path = exchange.getRequestURI().toString();
            if (path.contains("rate=%2B1")) {
                respond(exchange, 429, "{\"code\":99991400,\"msg\":\"too many request\"}");
            } else if (path.contains("limit=1")) {
                respond(exchange, 200, "{\"code\":99991400,\"msg\":\"too many request\"}");
            } else if (path.contains("token=bad")) {
                if ("Bearer t-refreshed".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    respond(exchange, 200, "{\"code\":0,\"msg\":\"ok\",\"data\":{\"value\":\"after-refresh\"}}");
                } else {
                    respond(exchange, 200, "{\"code\":99991663,\"msg\":\"invalid token\"}");
                }
            } else if (path.contains("fail=1")) {
                respond(exchange, 500, "boom");
            } else if (path.contains("err=1")) {
                respond(exchange, 400, "{\"code\":99992402,\"msg\":\"field validation failed\"}");
            } else if (path.contains("text429=1")) {
                respond(exchange, 429, "{\"code\":99991400,\"msg\":\"too many request\"}");
            } else if (path.contains("textbad=1")) {
                respond(exchange, 200, "{\"code\":99991679,\"msg\":\"permission denied\"}");
            } else if (path.contains("text=1")) {
                respondText(exchange, 200, "说话人 1 00:00:01.5\nhello");
            } else {
                respond(exchange, 200, "{\"code\":0,\"msg\":\"ok\",\"data\":{\"value\":\"pong\",\"path\":\""
                        + exchange.getRequestURI().getPath() + "\"}}");
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private void respondText(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private FeishuOpenApiClient newClient(String token) {
        FeishuTenantTokenProvider provider = new FeishuTenantTokenProvider(baseUrl, "cli_test", "secret_test",
                objectMapper, HttpClient.newHttpClient(), Clock.systemUTC(), Duration.ofSeconds(3));
        return new FeishuOpenApiClient(baseUrl, provider, objectMapper, HttpClient.newHttpClient(),
                Duration.ofSeconds(3), Duration.ofSeconds(3));
    }

    @Test
    void attachesBearerTokenAndQueryParamsAndCachesToken() {
        FeishuOpenApiClient client = newClient("unused");
        JsonNode first = client.get("/open-apis/ping", Map.of("a", "1", "b", "+2"));
        JsonNode second = client.get("/open-apis/ping", Map.of("a", "1"));

        assertThat(first.path("data").path("value").asText()).isEqualTo("pong");
        assertThat(second.path("data").path("value").asText()).isEqualTo("pong");
        assertThat(tokenHits.get()).isEqualTo(1);
        assertThat(authHeaders).hasSize(2).allMatch(h -> h.equals("Bearer t-initial"));
    }

    @Test
    void refreshesTokenOnceWhenFeishuReportsInvalidToken() {
        nextTokenValue = "t-refreshed";
        FeishuOpenApiClient client = newClient("unused");
        // 第一次令牌为 t-initial，接口返回 99991663 → 失效重取；第二次请求带 t-refreshed 成功
        JsonNode json = client.get("/open-apis/ping", Map.of("token", "bad"));

        assertThat(json.path("data").path("value").asText()).isEqualTo("after-refresh");
        assertThat(tokenHits.get()).isEqualTo(2);
        assertThat(authHeaders).containsExactly("Bearer t-initial", "Bearer t-refreshed");
    }

    @Test
    void mapsHttp429AndFeishuRateLimitCodeToC0202() {
        FeishuOpenApiClient client = newClient("unused");

        assertThatThrownBy(() -> client.get("/open-apis/ping", Map.of("rate", "+1")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_RATE_LIMITED.getCode());
        assertThatThrownBy(() -> client.get("/open-apis/ping", Map.of("limit", "1")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_RATE_LIMITED.getCode());
    }

    @Test
    void mapsServerErrorAndFeishuErrorCodeToC0201() {
        FeishuOpenApiClient client = newClient("unused");

        assertThatThrownBy(() -> client.get("/open-apis/ping", Map.of("fail", "1")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
        assertThatThrownBy(() -> client.post("/open-apis/ping", Map.of("err", "1"), Map.of("k", "v")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("code=99992402")
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
    }

    @Test
    void getTextReturnsPlainBodyAndStillMapsJsonEnvelopeErrors() {
        FeishuOpenApiClient client = newClient("unused");

        assertThat(client.getText("/open-apis/ping", Map.of("text", "1")))
                .isEqualTo("说话人 1 00:00:01.5\nhello");
        assertThatThrownBy(() -> client.getText("/open-apis/ping", Map.of("textbad", "1")))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("code=99991679")
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
        assertThatThrownBy(() -> client.getText("/open-apis/ping", Map.of("text429", "1")))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_RATE_LIMITED.getCode());
    }

    @Test
    void missingCredentialsFailFastWithC0201() {
        FeishuTenantTokenProvider provider = new FeishuTenantTokenProvider(baseUrl, "", "",
                objectMapper, HttpClient.newHttpClient(), Clock.systemUTC(), Duration.ofSeconds(3));
        FeishuOpenApiClient client = new FeishuOpenApiClient(baseUrl, provider, objectMapper,
                HttpClient.newHttpClient(), Duration.ofSeconds(3), Duration.ofSeconds(3));

        assertThatThrownBy(() -> client.get("/open-apis/ping", Map.of()))
                .isInstanceOf(BizException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.FEISHU_API_ERROR.getCode());
        assertThat(tokenHits.get()).isZero();
    }

    @Test
    void tokenIsRefreshedAfterExpireWindow() {
        tokenExpire = 400; // 400 - 300 = 100s TTL
        FeishuTenantTokenProvider provider = new FeishuTenantTokenProvider(baseUrl, "cli_test", "secret_test",
                objectMapper, HttpClient.newHttpClient(), Clock.systemUTC(), Duration.ofSeconds(3));
        assertThat(provider.getTenantAccessToken()).isEqualTo("t-initial");
        assertThat(provider.getTenantAccessToken()).isEqualTo("t-initial");
        assertThat(tokenHits.get()).isEqualTo(1);

        tokenExpire = 400;
        nextTokenValue = "t-second";
        provider.invalidate();
        assertThat(provider.getTenantAccessToken()).isEqualTo("t-second");
        assertThat(tokenHits.get()).isEqualTo(2);
    }
}
