package com.yushou.api.modules.feishu.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/**
 * 飞书开放平台 HTTP 客户端（6.1 真实适配器共用）。
 *
 * <p>职责：拼接 {@code {apiBaseUrl}{path}?{query}}、附加 {@code Authorization: Bearer <tenant_access_token>}、
 * 统一解析飞书响应信封 {@code {code, msg, data}} 与错误映射：</p>
 * <ul>
 *   <li>HTTP 429 或飞书限流码 {@code 99991400} → {@code C0202 FEISHU_RATE_LIMITED}；</li>
 *   <li>{@code code=0} → 返回完整响应 JSON（调用方读 {@code data}）；</li>
 *   <li>令牌无效码（99991661 / 99991663 / 99991668）→ 清空令牌缓存并重试一次；</li>
 *   <li>其余非 0 / 网络异常 / 5xx → {@code C0201 FEISHU_API_ERROR}（不记录请求体与令牌）。</li>
 * </ul>
 *
 * <p>超时：读请求 5s、写请求 10s（与 6.5 工具超时口径一致）。</p>
 */
public class FeishuOpenApiClient {

    private static final Logger log = LoggerFactory.getLogger(FeishuOpenApiClient.class);
    private static final int RATE_LIMIT_CODE = 99991400;
    private static final Set<Integer> TOKEN_INVALID_CODES = Set.of(99991661, 99991663, 99991668);

    private final String baseUrl;
    private final FeishuTenantTokenProvider tokenProvider;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Duration readTimeout;
    private final Duration writeTimeout;

    public FeishuOpenApiClient(String apiBaseUrl, FeishuTenantTokenProvider tokenProvider,
                               ObjectMapper objectMapper, HttpClient httpClient,
                               Duration readTimeout, Duration writeTimeout) {
        String v = apiBaseUrl == null ? "" : apiBaseUrl.trim();
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        this.baseUrl = v;
        this.tokenProvider = tokenProvider;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.readTimeout = readTimeout == null ? Duration.ofSeconds(5) : readTimeout;
        this.writeTimeout = writeTimeout == null ? Duration.ofSeconds(10) : writeTimeout;
    }

    public JsonNode get(String path, Map<String, String> query) {
        return execute("GET", path, query, null);
    }

    /**
     * 读取飞书以文本/二进制流返回的 GET 接口（如妙记转写导出 {@code transcript?file_format=txt}，响应为
     * {@code text/plain} 而非 JSON 信封）：成功返回 UTF-8 响应体原文；失败响应仍是 {@code {code,msg}} 信封，
     * 限流、令牌失效重试与错误码映射口径与 {@link #get} 一致。
     */
    public String getText(String path, Map<String, String> query) {
        URI uri = buildUri(path, query);
        for (int attempt = 0; ; attempt++) {
            String token = tokenProvider.getTenantAccessToken();
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(readTimeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "text/plain, application/json; charset=utf-8")
                    .GET()
                    .build();
            HttpResponse<String> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api interrupted: GET");
            } catch (Exception e) {
                log.warn("feishu api request error, method=GET, path={}, error={}",
                        path, e.getClass().getSimpleName());
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api request failed: GET");
            }
            int httpStatus = response.statusCode();
            String body = response.body() == null ? "" : response.body();
            JsonNode envelope = parseBody(body);
            boolean jsonEnvelope = envelope != null && envelope.has("code");
            int code = jsonEnvelope ? envelope.path("code").asInt(-1)
                    : (httpStatus >= 200 && httpStatus < 300 ? 0 : -1);
            if (httpStatus == 429 || code == RATE_LIMIT_CODE) {
                throw new BizException(ErrorCode.FEISHU_RATE_LIMITED, "feishu api rate limited: GET " + path);
            }
            if (attempt == 0 && (TOKEN_INVALID_CODES.contains(code) || httpStatus == 401)) {
                tokenProvider.invalidate();
                continue;
            }
            if (httpStatus >= 400 || (jsonEnvelope && code != 0)) {
                String msg = jsonEnvelope ? envelope.path("msg").asText("") : "";
                if (msg.length() > 120) {
                    msg = msg.substring(0, 120);
                }
                log.warn("feishu api failed, method=GET, path={}, httpStatus={}, feishuCode={}",
                        path, httpStatus, code);
                throw new BizException(ErrorCode.FEISHU_API_ERROR,
                        "feishu api error: GET " + path
                                + " (http=" + httpStatus + ", code=" + code + ", msg=" + msg + ")");
            }
            return body;
        }
    }

    public JsonNode post(String path, Map<String, String> query, Object body) {
        return execute("POST", path, query, body);
    }

    public JsonNode put(String path, Map<String, String> query, Object body) {
        return execute("PUT", path, query, body);
    }

    public JsonNode patch(String path, Map<String, String> query, Object body) {
        return execute("PATCH", path, query, body);
    }

    public JsonNode delete(String path, Map<String, String> query, Object body) {
        return execute("DELETE", path, query, body);
    }

    /**
     * multipart/form-data 上传（云文档 upload_all 等）：{@code fields} 为普通表单字段，文件字段名
     * {@code fileFieldName}、文件名 {@code fileName}、内容 {@code fileBytes}；鉴权、错误映射与 JSON 接口一致。
     */
    public JsonNode postMultipart(String path, Map<String, String> fields, String fileFieldName,
                                  String fileName, byte[] fileBytes) {
        String boundary = "----YushouFeishuBoundary" + java.util.UUID.randomUUID().toString().replace("-", "");
        byte[] payload = buildMultipart(boundary, fields, fileFieldName, fileName, fileBytes);
        for (int attempt = 0; ; attempt++) {
            String token = tokenProvider.getTenantAccessToken();
            HttpRequest request = HttpRequest.newBuilder(buildUri(path, null))
                    .timeout(writeTimeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json; charset=utf-8")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                    .build();
            HttpResponse<String> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api interrupted: POST");
            } catch (Exception e) {
                log.warn("feishu multipart request error, path={}, error={}", path, e.getClass().getSimpleName());
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api request failed: POST");
            }
            int httpStatus = response.statusCode();
            JsonNode json = parseBody(response.body());
            int code = json == null ? -1 : json.path("code").asInt(-1);
            if (httpStatus == 429 || code == RATE_LIMIT_CODE) {
                throw new BizException(ErrorCode.FEISHU_RATE_LIMITED, "feishu api rate limited: POST " + path);
            }
            if (attempt == 0 && (TOKEN_INVALID_CODES.contains(code) || httpStatus == 401)) {
                tokenProvider.invalidate();
                continue;
            }
            if (httpStatus >= 400 || json == null || code != 0) {
                String msg = json == null ? "" : json.path("msg").asText("");
                if (msg.length() > 120) {
                    msg = msg.substring(0, 120);
                }
                log.warn("feishu multipart failed, path={}, httpStatus={}, feishuCode={}", path, httpStatus, code);
                throw new BizException(ErrorCode.FEISHU_API_ERROR,
                        "feishu api error: POST " + path
                                + " (http=" + httpStatus + ", code=" + code + ", msg=" + msg + ")");
            }
            return json;
        }
    }

    private byte[] buildMultipart(String boundary, Map<String, String> fields, String fileFieldName,
                                  String fileName, byte[] fileBytes) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try {
            if (fields != null) {
                for (Map.Entry<String, String> entry : fields.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) {
                        continue;
                    }
                    out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(("Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
                    out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                    out.write("\r\n".getBytes(StandardCharsets.UTF_8));
                }
            }
            String safeName = fileName == null ? "file" : fileName.replace("\"", "_").replace("\r", "_").replace("\n", "_");
            out.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(("Content-Disposition: form-data; name=\"" + fileFieldName + "\"; filename=\"" + safeName
                    + "\"\r\n").getBytes(StandardCharsets.UTF_8));
            out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            if (fileBytes != null) {
                out.write(fileBytes);
            }
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu multipart build failed");
        }
    }

    private JsonNode execute(String method, String path, Map<String, String> query, Object body) {
        String requestBody = serialize(body);
        URI uri = buildUri(path, query);
        boolean readOnly = "GET".equals(method);
        for (int attempt = 0; ; attempt++) {
            String token = tokenProvider.getTenantAccessToken();
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(readOnly ? readTimeout : writeTimeout)
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json; charset=utf-8");
            if (requestBody == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                builder.header("Content-Type", "application/json; charset=utf-8");
                builder.method(method, HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8));
            }
            HttpResponse<String> response;
            try {
                response = httpClient.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api interrupted: " + method);
            } catch (Exception e) {
                log.warn("feishu api request error, method={}, path={}, error={}",
                        method, path, e.getClass().getSimpleName());
                throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api request failed: " + method);
            }
            int httpStatus = response.statusCode();
            JsonNode json = parseBody(response.body());
            int code = json == null ? -1 : json.path("code").asInt(-1);
            if (httpStatus == 429 || code == RATE_LIMIT_CODE) {
                throw new BizException(ErrorCode.FEISHU_RATE_LIMITED,
                        "feishu api rate limited: " + method + " " + path);
            }
            if (attempt == 0 && (TOKEN_INVALID_CODES.contains(code) || httpStatus == 401)) {
                tokenProvider.invalidate();
                continue;
            }
            if (httpStatus >= 400 || json == null || code != 0) {
                String msg = json == null ? "" : json.path("msg").asText("");
                if (msg.length() > 120) {
                    msg = msg.substring(0, 120);
                }
                log.warn("feishu api failed, method={}, path={}, httpStatus={}, feishuCode={}",
                        method, path, httpStatus, code);
                throw new BizException(ErrorCode.FEISHU_API_ERROR,
                        "feishu api error: " + method + " " + path
                                + " (http=" + httpStatus + ", code=" + code + ", msg=" + msg + ")");
            }
            return json;
        }
    }

    private String serialize(Object body) {
        if (body == null) {
            return null;
        }
        if (body instanceof String s) {
            return s;
        }
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new BizException(ErrorCode.FEISHU_API_ERROR, "feishu api request serialize failed");
        }
    }

    private JsonNode parseBody(String body) {
        if (!StringUtils.hasText(body)) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private URI buildUri(String path, Map<String, String> query) {
        StringBuilder sb = new StringBuilder(baseUrl).append(path.startsWith("/") ? path : "/" + path);
        if (query != null && !query.isEmpty()) {
            char sep = '?';
            for (Map.Entry<String, String> entry : query.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                sb.append(sep)
                        .append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                        .append('=')
                        .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
                sep = '&';
            }
        }
        return URI.create(sb.toString());
    }
}
