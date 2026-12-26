package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 知识库重建索引任务（knowledge_base_reindex_job）。
 */
@Mapper
public interface KnowledgeBaseReindexJobMapper extends BaseMapper<KnowledgeBaseReindexJob> {

    @Select("""
            SELECT COUNT(*) FROM knowledge_base_reindex_job
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}
              AND status IN ('PENDING', 'RUNNING')
            """)
    long countActive(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    /** 异步 worker 轮询待执行任务（按创建时间先后） */
    @Select("""
            SELECT * FROM knowledge_base_reindex_job
            WHERE status = 'PENDING'
            ORDER BY created_at ASC
            LIMIT #{limit}
            """)
    List<KnowledgeBaseReindexJob> selectPending(@Param("limit") int limit);

    /** 原子认领：仅当任务仍为 PENDING 时置 RUNNING，避免多实例/重复轮询重复执行同一任务 */
    @Update("""
            UPDATE knowledge_base_reindex_job
               SET status = 'RUNNING', started_at = #{startedAt}
             WHERE id = #{id} AND status = 'PENDING'
            """)
    int claim(@Param("id") long id, @Param("startedAt") OffsetDateTime startedAt);

    /** 任务终态回写（SUCCEEDED / FAILED / CANCELLED） */
    @Update("""
            UPDATE knowledge_base_reindex_job
               SET status = #{status},
                   processed_docs = #{processedDocs},
                   error_message = #{errorMessage},
                   finished_at = #{finishedAt}
             WHERE id = #{id}
            """)
    int finish(@Param("id") long id,
               @Param("status") String status,
               @Param("processedDocs") int processedDocs,
               @Param("errorMessage") String errorMessage,
               @Param("finishedAt") OffsetDateTime finishedAt);
}
