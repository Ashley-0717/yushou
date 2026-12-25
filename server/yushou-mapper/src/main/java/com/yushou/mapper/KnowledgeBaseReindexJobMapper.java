package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.KnowledgeBaseReindexJob;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
}
