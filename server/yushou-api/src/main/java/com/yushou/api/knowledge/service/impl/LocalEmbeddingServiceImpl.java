package com.yushou.api.knowledge.service.impl;

import com.yushou.api.knowledge.service.LocalEmbeddingService;

import org.springframework.stereotype.Service;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 本地确定性向量生成（V1.0 默认实现）：
 *  - 维度 1024，与 document_chunk.embedding vector(1024) 对齐；
 *  - 中文按连续汉字的 2-gram、英文/数字按词切分，用带符号特征哈希累加到维度，再 L2 归一化；
 *  - 文本重叠越多余弦相似度越高，可在未接入真实向量模型（text-embedding-v4）时让 RAG 链路跑通。
 * 接入真实向量模型后，用同一维度的模型输出替换本实现即可（检索 SQL 无需改动）。
 */
@Service
public class LocalEmbeddingServiceImpl implements LocalEmbeddingService {

    private static final int DIM = 1024;

    /** 生成 L2 归一化后的 1024 维向量 */
    @Override
    public float[] embed(String text) {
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
