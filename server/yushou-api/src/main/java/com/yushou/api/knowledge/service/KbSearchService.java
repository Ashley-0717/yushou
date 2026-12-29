package com.yushou.api.knowledge.service;

import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.api.knowledge.dto.SearchChunk;
import com.yushou.api.knowledge.dto.SearchRequest;
import com.yushou.api.knowledge.dto.SearchResponse;
import com.yushou.model.entity.KnowledgeBase;

import java.util.List;

/**
 * 7.10 检索测试：租户 + 知识库 + ACL 过滤后，按 HYBRID / VECTOR / KEYWORD 召回切片（不生成答案、不调用大语言模型）。
 *  - VECTOR：pgvector 余弦距离（HNSW 索引）+ hnsw.iterative_scan=relaxed_order（过滤条件先于召回，避免后过滤召回不足）；
 *  - KEYWORD：pg_trgm 相似度 + 子串命中；
 *  - HYBRID：两路召回后加权融合（向量 0.65 / 关键词 0.35）。
 * L3 敏感切片的内容按 2.x 约定做手机号/邮箱/身份证脱敏后返回。
 */
public interface KbSearchService {

    SearchResponse search(String kbIdRaw, SearchRequest request);

    /**
     * 供第九章对话/知识问答在异步线程中调用（无 HTTP 上下文，显式传入 UserPrincipal）：
     * 按同一套 ACL/权限判定与 HYBRID 融合策略召回，返回已脱敏的切片；
     * 结果按查询核心词命中与 {@link com.yushou.api.knowledge.support.ChunkRelevanceFilter#MIN_SCORE}
     * 做单库内过滤（绝对阈值 + 相对最高分阈值），避免小知识库的弱相关切片被凑数带入引用。
     */
    List<SearchChunk> searchForUser(UserPrincipal user, KnowledgeBase kb, String query, int topK);
}
