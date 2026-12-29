package com.yushou.api.knowledge.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.config.EmbeddingProperties;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 知识库向量嵌入实现（B1）：单类内路由哈希/真实两路，不做策略接口/工厂过度封装。
 *
 * <p>哈希路（{@link EmbeddingService#LOCAL_HASH_MODEL}）：V1.0 确定性算法原样保留——
 * 中文按连续汉字的 2-gram、英文/数字按词切分，带符号特征哈希累加到 1024 维，再 L2 归一化。
 * 真实路（{@code text-embedding-} 前缀）：DashScope OpenAI 兼容模式 POST /embeddings，
 * 单批 ≤batchSize（默认 10）自动分批，响应按 data[].index 归位，维度强校验 1024。</p>
 *
 * <p>模型一致性：真实路失败（429/5xx/网络异常重试耗尽）抛 BizException(C0101)，
 * 响应异常（缺项/乱序越界/维度不符）抛 C0102，绝不静默回落哈希；
 * 无密钥时 activeModelId()=local-hash-1.0，全链路哈希与 V1.0 逐字一致。
 * API Key 只进请求头；上游错误消息回显密钥时一律脱敏，日志/异常/响应不外泄。</p>
 */
@Slf4j
@Service
public class EmbeddingServiceImpl implements EmbeddingService {

    private static final int DIM = 1024;
    private static final String REAL_MODEL_PREFIX = "text-embedding-";

    private final QwenProperties qwenProperties;
    private final EmbeddingProperties embeddingProperties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @org.springframework.beans.factory.annotation.Autowired
    public EmbeddingServiceImpl(QwenProperties qwenProperties,
                                EmbeddingProperties embeddingProperties,
                                ObjectMapper objectMapper) {
        this(qwenProperties, embeddingProperties, objectMapper,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(qwenProperties.getConnectTimeoutSeconds()))
                        .build());
    }

    /** 测试注入 mock HttpClient 用。 */
    EmbeddingServiceImpl(QwenProperties qwenProperties,
                         EmbeddingProperties embeddingProperties,
                         ObjectMapper objectMapper,
                         HttpClient httpClient) {
        this.qwenProperties = qwenProperties;
        this.embeddingProperties = embeddingProperties;
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    @Override
    public String activeModelId() {
        return StringUtils.hasText(qwenProperties.getApiKey())
                ? embeddingProperties.getModel() : LOCAL_HASH_MODEL;
    }

    @Override
    public float[] embed(String text, String modelId) {
        if (LOCAL_HASH_MODEL.equals(modelId)) {
            return hashEmbed(text);
        }
        if (modelId != null && modelId.startsWith(REAL_MODEL_PREFIX)) {
            return realEmbed(List.of(text == null ? "" : text), modelId).get(0);
        }
        throw BizException.paramInvalid("unknown embedding model: " + modelId);
    }

    @Override
    public List<float[]> embedBatch(List<String> texts, String modelId) {
        if (LOCAL_HASH_MODEL.equals(modelId)) {
            List<float[]> result = new ArrayList<>(texts.size());
            for (String text : texts) {
                result.add(hashEmbed(text));
            }
            return result;
        }
        if (modelId != null && modelId.startsWith(REAL_MODEL_PREFIX)) {
            return realEmbed(texts, modelId);
        }
        throw BizException.paramInvalid("unknown embedding model: " + modelId);
    }

    // ===================== 真实模型：DashScope /embeddings =====================

    private List<float[]> realEmbed(List<String> texts, String modelId) {
        if (texts.isEmpty()) {
            return List.of();
        }
        String apiKey = requireApiKey();
        String url = buildEmbeddingsUrl(qwenProperties.getBaseUrl());
        int batchSize = Math.max(1, embeddingProperties.getBatchSize());
        List<float[]> result = new ArrayList<>(texts.size());
        for (int from = 0; from < texts.size(); from += batchSize) {
            List<String> batch = texts.subList(from, Math.min(from + batchSize, texts.size()));
            result.addAll(postBatch(url, apiKey, modelId, batch));
        }
        return result;
    }

    private String requireApiKey() {
        String apiKey = qwenProperties.getApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            log.error("embedding api key is not configured; check QWEN_API_KEY");
            throw new BizException(ErrorCode.MODEL_UNAVAILABLE, "embedding api key is not configured");
        }
        return apiKey.trim();
    }

    private List<float[]> postBatch(String url, String apiKey, String modelId, List<String> batch) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(embeddingProperties.getTimeoutSeconds()))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(buildRequestBody(modelId, batch), StandardCharsets.UTF_8))
                .build();
        int maxRetries = Math.max(0, embeddingProperties.getMaxRetries());
        BizException last = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status == 200) {
                    return parseEmbeddings(response.body(), batch.size(), apiKey);
                }
                String detail = redact(extractErrorMessage(response.body()), apiKey);
                if (status == 401 || status == 403) {
                    // 凭证/权限属服务端配置问题，不向用户暴露上游鉴权细节
                    throw new BizException(ErrorCode.MODEL_UNAVAILABLE,
                            "embedding upstream auth/config error HTTP " + status + ": " + detail);
                }
                boolean retryable = status == 408 || status == 425 || status == 429 || status >= 500;
                if (!retryable) {
                    throw new BizException(ErrorCode.MODEL_ABNORMAL,
                            "embedding upstream rejected request HTTP " + status + ": " + detail);
                }
                last = new BizException(ErrorCode.MODEL_UNAVAILABLE,
                        "embedding upstream error HTTP " + status + ": " + detail);
                log.warn("embedding retryable failure HTTP {} (attempt {}/{})", status, attempt + 1, maxRetries + 1);
            } catch (IOException e) {
                last = new BizException(ErrorCode.MODEL_UNAVAILABLE,
                        "embedding request network failure: " + e.getClass().getSimpleName());
                log.warn("embedding network failure {} (attempt {}/{})",
                        e.getClass().getSimpleName(), attempt + 1, maxRetries + 1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCode.MODEL_UNAVAILABLE, "embedding request interrupted");
            }
            if (attempt < maxRetries) {
                sleepBackoff(attempt);
            }
        }
        throw last;
    }

    private String buildRequestBody(String modelId, List<String> batch) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", modelId);
        ArrayNode input = root.putArray("input");
        for (String text : batch) {
            input.add(text == null ? "" : text);
        }
        root.put("dimensions", DIM);
        root.put("encoding_format", "float");
        try {
            return objectMapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new BizException(ErrorCode.MODEL_ABNORMAL, "embedding request body serialize failed");
        }
    }

    /** 解析校验：条数==入参、index 全覆盖不重复、每向量维度==1024；任一不满足响亮失败（C0102）。 */
    private List<float[]> parseEmbeddings(String body, int expectedCount, String apiKey) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body == null ? "" : body);
        } catch (IOException e) {
            throw new BizException(ErrorCode.MODEL_ABNORMAL, "embedding response is not valid JSON");
        }
        JsonNode data = root.path("data");
        if (!data.isArray() || data.size() != expectedCount) {
            throw new BizException(ErrorCode.MODEL_ABNORMAL,
                    "embedding response size mismatch: expected " + expectedCount + ", got " + data.size());
        }
        float[][] placed = new float[expectedCount][];
        for (JsonNode item : data) {
            int index = item.path("index").asInt(-1);
            if (index < 0 || index >= expectedCount || placed[index] != null) {
                throw new BizException(ErrorCode.MODEL_ABNORMAL,
                        "embedding response index invalid or duplicated: " + index);
            }
            JsonNode embedding = item.path("embedding");
            if (!embedding.isArray() || embedding.size() != DIM) {
                throw new BizException(ErrorCode.MODEL_ABNORMAL,
                        "embedding dimension mismatch: expected " + DIM + ", got " + embedding.size());
            }
            float[] vector = new float[DIM];
            for (int d = 0; d < DIM; d++) {
                JsonNode value = embedding.get(d);
                if (!value.isNumber()) {
                    throw new BizException(ErrorCode.MODEL_ABNORMAL, "embedding value is not numeric");
                }
                vector[d] = (float) value.asDouble();
            }
            placed[index] = vector;
        }
        List<float[]> result = new ArrayList<>(expectedCount);
        for (float[] vector : placed) {
            if (vector == null) {
                throw new BizException(ErrorCode.MODEL_ABNORMAL, "embedding response missing index");
            }
            result.add(vector);
        }
        return result;
    }

    private void sleepBackoff(int attempt) {
        long millis = embeddingProperties.getRetryBackoffMillis() << attempt;
        try {
            Thread.sleep(Math.max(1, millis));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.MODEL_UNAVAILABLE, "embedding retry interrupted");
        }
    }

    private static String buildEmbeddingsUrl(String baseUrl) {
        String base = baseUrl == null || baseUrl.isBlank()
                ? "https://dashscope.aliyuncs.com/compatible-mode/v1" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.endsWith("/embeddings") ? base : base + "/embeddings";
    }

    /** 上游错误消息摘要（口径参照 QwenServiceImpl），密钥回显一律脱敏。 */
    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) {
            return "empty response";
        }
        try {
            JsonNode root = objectMapper.readTree(body.trim());
            String message = root.path("error").path("message").asText("");
            if (message.isBlank()) {
                message = root.path("message").asText("");
            }
            if (!message.isBlank()) {
                return message.length() > 200 ? message.substring(0, 200) : message;
            }
        } catch (IOException ignored) {
            // 非 JSON 错误体，退回纯文本摘要
        }
        String trimmed = body.trim();
        return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
    }

    private static String redact(String detail, String apiKey) {
        if (detail == null) {
            return "";
        }
        return StringUtils.hasText(apiKey) ? detail.replace(apiKey, "[redacted]") : detail;
    }

    // ===================== 哈希路：V1.0 算法原样保留 =====================

    /** V1.0 本地确定性哈希向量（算法原样保留，禁止改动以免存量哈希索引口径漂移）。 */
    private float[] hashEmbed(String text) {
        float[] vector = new float[DIM];
        List<String> tokens = tokenize(text);
        if (tokens.isEmpty()) {
            tokens = List.of("空");
        }
        for (String token : tokens) {
            int mixed = mix(token.hashCode());
            int index = Math.floorMod(mixed, DIM);
            vector[index] += ((mixed >>> 30) & 1) == 0 ? 1f : -1f;
        }
        double norm = 0d;
        for (float v : vector) {
            norm += (double) v * v;
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < DIM; i++) {
                vector[i] = (float) (vector[i] / norm);
            }
        }
        return vector;
    }

    /** 转为 pgvector 字面量：[0.012345,-0.067890,...] */
    @Override
    public String toLiteral(float[] vector) {
        DecimalFormat fmt = new DecimalFormat("0.000000", DecimalFormatSymbols.getInstance(Locale.ROOT));
        StringBuilder sb = new StringBuilder(vector.length * 10);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(fmt.format(vector[i]));
        }
        sb.append(']');
        return sb.toString();
    }

    private List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        StringBuilder cjk = new StringBuilder();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (isCjk(ch)) {
                flushWord(word, tokens);
                cjk.append(ch);
            } else if (Character.isLetterOrDigit(ch)) {
                flushCjk(cjk, tokens);
                word.append(Character.toLowerCase(ch));
            } else {
                flushCjk(cjk, tokens);
                flushWord(word, tokens);
            }
        }
        flushCjk(cjk, tokens);
        flushWord(word, tokens);
        return tokens;
    }

    private static boolean isCjk(char ch) {
        return Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN;
    }

    private static void flushCjk(StringBuilder cjk, List<String> tokens) {
        int len = cjk.length();
        if (len == 1) {
            tokens.add(cjk.toString());
        } else if (len > 1) {
            for (int i = 0; i + 1 < len; i++) {
                tokens.add(cjk.substring(i, i + 2));
            }
        }
        cjk.setLength(0);
    }

    private static void flushWord(StringBuilder word, List<String> tokens) {
        if (word.length() > 0) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }

    private static int mix(int h) {
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        h *= 0xc2b2ae35;
        h ^= (h >>> 16);
        return h;
    }
}