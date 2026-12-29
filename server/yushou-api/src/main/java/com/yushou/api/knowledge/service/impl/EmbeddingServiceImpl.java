package com.yushou.api.knowledge.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.config.QwenProperties;
import com.yushou.api.knowledge.config.EmbeddingProperties;
import com.yushou.api.knowledge.service.EmbeddingService;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 知识库向量嵌入实现（B1）：单类内路由哈希/真实两路，不做策略接口/工厂过度封装。
 *
 * <p>哈希路（{@link EmbeddingService#LOCAL_HASH_MODEL}）：V1.0 确定性算法原样保留——
 * 中文按连续汉字的 2-gram、英文/数字按词切分，带符号特征哈希累加到 1024 维，再 L2 归一化。
 * 真实路（{@code text-embedding-} 前缀）：DashScope OpenAI 兼容模式 /embeddings（Task 2 接入）。</p>
 *
 * <p>模型一致性：真实路失败抛 BizException(C0101)，绝不静默回落哈希；
 * 无密钥时 activeModelId()=local-hash-1.0，全链路哈希与 V1.0 逐字一致。</p>
 */
@Service
public class EmbeddingServiceImpl implements EmbeddingService {

    private static final int DIM = 1024;
    private static final String REAL_MODEL_PREFIX = "text-embedding-";

    private final QwenProperties qwenProperties;
    private final EmbeddingProperties embeddingProperties;
    private final ObjectMapper objectMapper;

    public EmbeddingServiceImpl(QwenProperties qwenProperties,
                                EmbeddingProperties embeddingProperties,
                                ObjectMapper objectMapper) {
        this.qwenProperties = qwenProperties;
        this.embeddingProperties = embeddingProperties;
        this.objectMapper = objectMapper;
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

    /** 真实模型批量嵌入（Task 2 替换为批量 HTTP 实现）。 */
    private List<float[]> realEmbed(List<String> texts, String modelId) {
        throw new BizException(ErrorCode.MODEL_UNAVAILABLE, "embedding model not wired");
    }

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