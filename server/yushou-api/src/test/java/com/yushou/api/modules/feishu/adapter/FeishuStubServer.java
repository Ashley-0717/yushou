package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * 6.1 适配器单测共用的本地飞书开放平台 HTTP 桩：
 * 自动响应 {@code tenant_access_token/internal}（返回 {@code stub-tenant-token}），
 * 其余请求交给测试提供的 handler，并记录方法/路径/查询串/请求体/鉴权头。
 */
final class FeishuStubServer implements AutoCloseable {

    record Request(String method, String path, String query, String body, String authorization) {
    }

    record Response(int status, String body) {
        static Response ok(String body) {
            return new Response(200, body);
        }
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private FeishuStubServer(HttpServer server) {
        this.server = server;
    }

    static FeishuStubServer start(Function<Request, Response> handler) throws IOException {
        FeishuStubServer stub = new FeishuStubServer(
                HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0));
        stub.server.createContext("/", exchange -> stub.handle(exchange, handler));
        stub.server.start();
        return stub;
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<Request> requests() {
        return requests;
    }

    Request lastRequest() {
        return requests.get(requests.size() - 1);
    }

    FeishuOpenApiClient newClient() {
        FeishuTenantTokenProvider provider = new FeishuTenantTokenProvider(baseUrl(), "cli_stub", "secret_stub",
                new ObjectMapper(), HttpClient.newHttpClient(), Clock.systemUTC(), Duration.ofSeconds(3));
        return new FeishuOpenApiClient(baseUrl(), provider, new ObjectMapper(), HttpClient.newHttpClient(),
                Duration.ofSeconds(3), Duration.ofSeconds(3));
    }

    private void handle(HttpExchange exchange, Function<Request, Response> handler) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if ("/open-apis/auth/v3/tenant_access_token/internal".equals(path)) {
            write(exchange, 200, "{\"code\":0,\"msg\":\"ok\",\"tenant_access_token\":\"stub-tenant-token\","
                    + "\"expire\":7200}");
            return;
        }
        Request request = new Request(exchange.getRequestMethod(), path, query == null ? "" : query, body,
                exchange.getRequestHeaders().getFirst("Authorization"));
        requests.add(request);
        Response response;
        try {
            response = handler.apply(request);
        } catch (Exception e) {
            response = new Response(500, "stub handler error: " + e.getClass().getSimpleName());
        }
        if (response == null) {
            response = new Response(404, "{\"code\":404,\"msg\":\"no stub for " + path + "\"}");
        }
        write(exchange, response.status(), response.body());
    }

    private void write(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
