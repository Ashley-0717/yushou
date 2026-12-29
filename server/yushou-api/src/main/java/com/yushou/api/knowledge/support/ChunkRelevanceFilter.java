package com.yushou.api.knowledge.support;

import com.yushou.api.knowledge.dto.SearchChunk;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 知识问答引用切片的相关性过滤与排序：
 *  - 丢弃分数无法解析、为负、低于绝对阈值 {@link #MIN_SCORE} 的切片；
 *  - 以最高分为基准做相对阈值（{@link #RELATIVE_RATIO}）过滤，避免低分切片因“每库各取 topN”被凑进引用；
 *  - 同一文档最多保留 {@link #MAX_PER_DOCUMENT} 条，最终按分数降序取前 N 条；
 *  - 带查询词的重载还会要求切片命中查询核心词（见 {@link QueryTerms}），拦住“分数偏高但字面完全无关”的切片。
 */
public final class ChunkRelevanceFilter {

    /**
     * 绝对相关度下限：低于该分数的切片不再进入引用。
     * B1 评测取证（2026-12-29，text-embedding-v4，30 条语义改写查询）：
     * 相关命中余弦 p10=0.440；HYBRID 融合（向量 0.65/关键词 0.35）会把弱字面重叠的
     * 相关切片拉低到 ~0.32，故下限取 0.30 保住 ≥90% 相关召回。
     * 哈希回落模式分数 ≤0.16，本就低于旧阈值 0.28，行为不变。
     */
    public static final double MIN_SCORE = 0.30d;

    /**
     * 相对相关度下限：低于最高分该比例的切片视为弱相关。
     * B1 评测取证：非相关 Top-5 余弦 p25=0.463 / p50=0.511，相关 p50=0.599，
     * 头部相关分通常 ~0.68；0.70×0.68≈0.476 可滤掉约三成凑数弱相关，
     * 旧值 0.55（≈0.374）几乎放行全部非相关切片。
     */
    public static final double RELATIVE_RATIO = 0.70d;

    /** 同一文档最多保留的引用条数，避免单篇文档占满引用列表。 */
    public static final int MAX_PER_DOCUMENT = 3;

    private ChunkRelevanceFilter() {
    }

    /**
     * 带查询词的过滤排序：先要求切片命中查询核心词（{@link QueryTerms}），再按分数阈值、文档上限与条数截断。
     * query 无法提取核心词（纯疑问词/客套话）时不做词面过滤，仅按分数阈值处理。
     */
    public static List<SearchChunk> filterAndRank(String query, Collection<SearchChunk> chunks, int maxCitations) {
        return filterAndRank(chunks, maxCitations, QueryTerms.extract(query));
    }

    /**
     * 合并多知识库结果后的过滤、排序、限流与截断（不做词面过滤，兼容既有调用与单测）。
     */
    public static List<SearchChunk> filterAndRank(Collection<SearchChunk> chunks, int maxCitations) {
        return filterAndRank(chunks, maxCitations, List.of());
    }

    private static List<SearchChunk> filterAndRank(Collection<SearchChunk> chunks, int maxCitations,
                                                   List<String> terms) {
        if (chunks == null || chunks.isEmpty() || maxCitations <= 0) {
            return List.of();
        }
        List<SearchChunk> candidates = new ArrayList<>();
        double maxScore = -1d;
        for (SearchChunk chunk : chunks) {
            if (chunk == null) {
                continue;
            }
            double score = parseScore(chunk.score());
            if (Double.isNaN(score) || score < MIN_SCORE) {
                continue;
            }
            if (!terms.isEmpty() && !QueryTerms.matches(chunk.content(), terms)) {
                continue;
            }
            candidates.add(chunk);
            if (score > maxScore) {
                maxScore = score;
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }
        double threshold = Math.max(MIN_SCORE, maxScore * RELATIVE_RATIO);
        candidates.sort(Comparator.comparingDouble((SearchChunk c) -> parseScore(c.score())).reversed()
                .thenComparing(c -> c.chunkId() == null ? "" : c.chunkId()));

        List<SearchChunk> result = new ArrayList<>();
        Map<String, Integer> perDocument = new HashMap<>();
        for (SearchChunk chunk : candidates) {
            if (parseScore(chunk.score()) < threshold) {
                continue;
            }
            String docKey = Objects.toString(chunk.documentId(), "");
            int count = perDocument.getOrDefault(docKey, 0);
            if (count >= MAX_PER_DOCUMENT) {
                continue;
            }
            perDocument.put(docKey, count + 1);
            result.add(chunk);
            if (result.size() >= maxCitations) {
                break;
            }
        }
        return result;
    }

    /**
     * 单库检索结果的绝对阈值过滤（用于 {@code searchForUser}，跨库相对阈值在调用方合并后处理）。
     */
    public static List<SearchChunk> filterByMinScore(Collection<SearchChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }
        List<SearchChunk> result = new ArrayList<>();
        for (SearchChunk chunk : chunks) {
            if (chunk == null) {
                continue;
            }
            double score = parseScore(chunk.score());
            if (!Double.isNaN(score) && score >= MIN_SCORE) {
                result.add(chunk);
            }
        }
        return result;
    }

    /**
     * 解析检索分数；空值、非法数字、负数、非有限值返回 {@link Double#NaN}（视为无效，不进入引用）。
     */
    public static double parseScore(String score) {
        if (score == null || score.isBlank()) {
            return Double.NaN;
        }
        try {
            double value = Double.parseDouble(score.trim());
            return Double.isFinite(value) && value >= 0d ? value : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
