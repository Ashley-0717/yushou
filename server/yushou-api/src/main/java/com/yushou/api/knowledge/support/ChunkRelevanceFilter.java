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
 *  - 同一文档最多保留 {@link #MAX_PER_DOCUMENT} 条，最终按分数降序取前 N 条。
 */
public final class ChunkRelevanceFilter {

    /** 绝对相关度下限：低于该分数的切片不再进入引用。 */
    public static final double MIN_SCORE = 0.28d;

    /** 相对相关度下限：低于最高分该比例的切片视为弱相关。 */
    public static final double RELATIVE_RATIO = 0.55d;

    /** 同一文档最多保留的引用条数，避免单篇文档占满引用列表。 */
    public static final int MAX_PER_DOCUMENT = 3;

    private ChunkRelevanceFilter() {
    }

    /**
     * 合并多知识库结果后的过滤、排序、限流与截断。
     */
    public static List<SearchChunk> filterAndRank(Collection<SearchChunk> chunks, int maxCitations) {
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
