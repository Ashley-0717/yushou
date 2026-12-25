package com.yushou.api.knowledge.service.impl;

import com.yushou.api.knowledge.service.KbAccessService;
import com.yushou.api.knowledge.service.KbSearchService;
import com.yushou.api.knowledge.service.LocalEmbeddingService;
import com.yushou.api.knowledge.support.KbIds;

import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.dto.ChunkHit;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.knowledge.dto.SearchRequest;
import com.yushou.api.knowledge.dto.SearchResponse;
import com.yushou.model.entity.KnowledgeBase;
import com.yushou.mapper.DocumentChunkMapper;
import com.yushou.mapper.KnowledgeBaseMapper;
import com.yushou.api.util.TimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 7.10 检索测试：租户 + 知识库 + ACL 过滤后，按 HYBRID / VECTOR / KEYWORD 召回切片（不生成答案、不调用大语言模型）。
 *  - VECTOR：pgvector 余弦距离（HNSW 索引）+ hnsw.iterative_scan=relaxed_order（过滤条件先于召回，避免后过滤召回不足）；
 *  - KEYWORD：pg_trgm 相似度 + 子串命中；
 *  - HYBRID：两路召回后加权融合（向量 0.65 / 关键词 0.35）。
 * L3 敏感切片的内容按 2.x 约定做手机号/邮箱/身份证脱敏后返回。
 */
@Service
public class KbSearchServiceImpl implements KbSearchService {

    private static final Set<String> MODES = Set.of("HYBRID", "VECTOR", "KEYWORD");
    private static final int DEFAULT_TOP_K = 8;
    private static final int MAX_TOP_K = 20;
    private static final int MAX_QUERY_LENGTH = 500;
    private static final double VECTOR_WEIGHT = 0.65;
    private static final double KEYWORD_WEIGHT = 0.35;

    private static final Pattern ID_CARD = Pattern.compile("(?<![0-9A-Za-z])(\\d{3})\\d{11}(\\d{2}[0-9Xx])(?![0-9A-Za-z])");
    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    private static final Pattern EMAIL = Pattern.compile("([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private final KbAccessService access;
    private final KnowledgeBaseMapper kbMapper;
    private final DocumentChunkMapper chunkMapper;
    private final LocalEmbeddingService embeddingService;
    private final JdbcTemplate jdbcTemplate;

    public KbSearchServiceImpl(KbAccessService access,
                           KnowledgeBaseMapper kbMapper,
                           DocumentChunkMapper chunkMapper,
                           LocalEmbeddingService embeddingService,
                           JdbcTemplate jdbcTemplate) {
        this.access = access;
        this.kbMapper = kbMapper;
        this.chunkMapper = chunkMapper;
        this.embeddingService = embeddingService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional(readOnly = true)
    public SearchResponse search(String kbIdRaw, SearchRequest request) {
        long startNanos = System.nanoTime();
        UserPrincipal user = access.requireUser();
        long tenantId = KbIds.parseId(user.tenantId(), "tenantId");
        long kbId = parseId(kbIdRaw, "kbId");
        KnowledgeBase kb = access.requireKb(tenantId, kbId);
        access.requireReadable(kb, user);

        String query = validateQuery(request);
        int topK = validateTopK(request == null ? null : request.topK());
        String mode = validateMode(request == null ? null : request.mode());

        if (!Boolean.TRUE.equals(kb.getEnabled())) {
            return new SearchResponse(List.of(), elapsedMs(startNanos));
        }
        int indexVersion = kb.getIndexVersion() == null ? 0 : kb.getIndexVersion();

        List<ChunkHit> hits;
        switch (mode) {
            case "VECTOR" -> hits = chunkMapper.searchVector(tenantId, kbId, indexVersion,
                    embeddingService.toLiteral(embeddingService.embed(query)), topK);
            case "KEYWORD" -> hits = chunkMapper.searchKeyword(tenantId, kbId, indexVersion, query, topK);
            default -> hits = hybridSearch(tenantId, kbId, indexVersion, query, topK);
        }

        List<SearchChunk> chunks = new ArrayList<>(hits.size());
        for (ChunkHit hit : hits) {
            chunks.add(toChunk(hit));
        }
        return new SearchResponse(chunks, elapsedMs(startNanos));
    }

    /**
     * 供第九章对话/知识问答在异步线程中调用（无 HTTP 上下文，显式传入 UserPrincipal）：
     * 按同一套 ACL/权限判定与 HYBRID 融合策略召回，返回已脱敏的切片。
     */
    @Override
    @Transactional(readOnly = true)
    public List<SearchChunk> searchForUser(UserPrincipal user, KnowledgeBase kb, String query, int topK) {
        if (user == null || kb == null || !StringUtils.hasText(query) || !Boolean.TRUE.equals(kb.getEnabled())) {
            return List.of();
        }
        if (!access.hasPermission(user, KbAccessService.PERM_READ) || !access.canRead(kb, user)) {
            return List.of();
        }
        int safeTopK = Math.max(1, Math.min(topK, MAX_TOP_K));
        int indexVersion = kb.getIndexVersion() == null ? 0 : kb.getIndexVersion();
        List<ChunkHit> hits = hybridSearch(kb.getTenantId(), kb.getId(), indexVersion, query.trim(), safeTopK);
        List<SearchChunk> chunks = new ArrayList<>(hits.size());
        for (ChunkHit hit : hits) {
            chunks.add(toChunk(hit));
        }
        return chunks;
    }

    private List<ChunkHit> hybridSearch(long tenantId, long kbId, int indexVersion, String query, int topK) {
        // 过滤条件（租户/知识库/未删除/当前索引版本）下 HNSW 默认后过滤可能召回不足：
        // READ_ONLY 事务内与 MyBatis 共享同一连接，SET LOCAL 对本次召回生效。
        try {
            jdbcTemplate.execute("SET LOCAL hnsw.iterative_scan = relaxed_order");
        } catch (Exception ignored) {
            // 非事务环境或 pgvector 版本不支持时退化为默认扫描，不影响查询正确性
        }
        int candidateLimit = Math.min(Math.max(topK * 3, 10), 60);
        String queryVector = embeddingService.toLiteral(embeddingService.embed(query));
        List<ChunkHit> vectorHits = chunkMapper.searchVector(tenantId, kbId, indexVersion, queryVector, candidateLimit);
        List<ChunkHit> keywordHits = chunkMapper.searchKeyword(tenantId, kbId, indexVersion, query, candidateLimit);

        Map<Long, MergedHit> merged = new LinkedHashMap<>();
        for (ChunkHit hit : vectorHits) {
            MergedHit m = merged.computeIfAbsent(hit.getChunkId(), id -> new MergedHit(hit));
            m.hasVector = true;
            m.vectorScore = clamp01(hit.getScore());
        }
        for (ChunkHit hit : keywordHits) {
            MergedHit m = merged.computeIfAbsent(hit.getChunkId(), id -> new MergedHit(hit));
            if (m.hit == null) {
                m.hit = hit;
            }
            m.hasKeyword = true;
            m.keywordScore = clamp01(hit.getScore());
        }
        List<MergedHit> ranked = new ArrayList<>(merged.values());
        for (MergedHit m : ranked) {
            double weight = (m.hasVector ? VECTOR_WEIGHT : 0d) + (m.hasKeyword ? KEYWORD_WEIGHT : 0d);
            double fused = weight <= 0
                    ? 0d
                    : ((m.hasVector ? VECTOR_WEIGHT * m.vectorScore : 0d)
                    + (m.hasKeyword ? KEYWORD_WEIGHT * m.keywordScore : 0d)) / weight;
            m.score = clamp01(fused);
            if (m.hit != null) {
                m.hit.setScore(m.score);
            }
        }
        ranked.sort(Comparator.comparingDouble((MergedHit m) -> m.score).reversed()
                .thenComparingLong(m -> m.hit == null || m.hit.getChunkId() == null ? Long.MAX_VALUE : m.hit.getChunkId()));
        List<ChunkHit> result = new ArrayList<>();
        for (MergedHit m : ranked) {
            if (m.hit != null) {
                result.add(m.hit);
            }
            if (result.size() >= topK) {
                break;
            }
        }
        return result;
    }

    private SearchChunk toChunk(ChunkHit hit) {
        double score = clamp01(hit.getScore());
        String scoreText = BigDecimal.valueOf(score).setScale(4, RoundingMode.HALF_UP).toPlainString();
        LocalDate effectiveDate = hit.getEffectiveDate();
        String sensitivity = hit.getSensitivityLevel() == null ? "L2" : hit.getSensitivityLevel();
        String content = maskIfSensitive(hit.getContent(), sensitivity);
        return new SearchChunk(
                String.valueOf(hit.getChunkId()),
                String.valueOf(hit.getDocumentId()),
                hit.getDocumentName() == null ? "" : hit.getDocumentName(),
                hit.getPageNo() == null ? 0 : hit.getPageNo(),
                hit.getSectionPath() == null ? "" : hit.getSectionPath(),
                content == null ? "" : content,
                scoreText,
                effectiveDate == null ? "" : effectiveDate.toString(),
                sensitivity,
                TimeFormat.gmt(hit.getCreatedAt()));
    }

    private String maskIfSensitive(String content, String sensitivityLevel) {
        if (content == null || !"L3".equals(sensitivityLevel)) {
            return content;
        }
        String masked = ID_CARD.matcher(content).replaceAll("$1***********$2");
        masked = MOBILE.matcher(masked).replaceAll("$1****$2");
        masked = EMAIL.matcher(masked).replaceAll("$1***$2");
        return masked;
    }

    private String validateQuery(SearchRequest request) {
        if (request == null) {
            throw new BizException(ErrorCode.PARAM_MISSING, "request body is required");
        }
        if (!StringUtils.hasText(request.query())) {
            throw new BizException(ErrorCode.PARAM_MISSING, "query is required");
        }
        String query = request.query().trim();
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "query must be at most 500 characters");
        }
        return query;
    }

    private int validateTopK(Integer topK) {
        if (topK == null) {
            return DEFAULT_TOP_K;
        }
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "topK must be between 1 and 20");
        }
        return topK;
    }

    private String validateMode(String mode) {
        if (!StringUtils.hasText(mode)) {
            return "HYBRID";
        }
        String normalized = mode.trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(normalized)) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid mode: " + mode);
        }
        return normalized;
    }

    private long parseId(String raw, String field) {
        if (!StringUtils.hasText(raw)) {
            throw new BizException(ErrorCode.PARAM_MISSING, field + " is required");
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new BizException(ErrorCode.PARAM_INVALID, "invalid " + field + ": " + raw);
        }
    }

    private static double clamp01(Double value) {
        if (value == null || value.isNaN() || value.isInfinite()) {
            return 0d;
        }
        return Math.max(0d, Math.min(1d, value));
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static final class MergedHit {
        private ChunkHit hit;
        private boolean hasVector;
        private boolean hasKeyword;
        private double vectorScore;
        private double keywordScore;
        private double score;

        private MergedHit(ChunkHit hit) {
            this.hit = hit;
        }
    }
}
