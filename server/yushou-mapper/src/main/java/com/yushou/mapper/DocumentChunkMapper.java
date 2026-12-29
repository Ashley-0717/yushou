package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.dto.ChunkHit;
import com.yushou.model.dto.ChunkInsert;
import com.yushou.model.entity.DocumentChunk;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：DocumentChunk 表访问。 */
@Mapper
@Component("adminDocumentChunkMapper")
public interface DocumentChunkMapper extends BaseMapper<DocumentChunk> {

    @Insert("""
            INSERT INTO document_chunk
              (id, tenant_id, kb_id, document_id, index_version, chunk_index, content, content_hash,
               page_no, section_path, block_type, token_count, sensitivity_level, effective_date, embedding)
            VALUES
              (#{c.id}, #{c.tenantId}, #{c.kbId}, #{c.documentId}, #{c.indexVersion}, #{c.chunkIndex},
               #{c.content}, #{c.contentHash}, #{c.pageNo}, #{c.sectionPath}, #{c.blockType},
               #{c.tokenCount}, #{c.sensitivityLevel}, #{c.effectiveDate}, CAST(#{c.embedding} AS vector))
            """)
    int insertChunk(@Param("c") ChunkInsert chunk);

    @Delete("""
            DELETE FROM document_chunk
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND document_id = #{documentId}
            """)
    int deleteByKbDocument(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                           @Param("documentId") long documentId);

    @Delete("DELETE FROM document_chunk WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    /**
     * 知识库密级变更后同步已有切片密级：按 max(文档密级, 知识库密级) 重算，
     * 避免库从 L2 上调到 L3 后旧切片仍按低密级返回（检索脱敏失效）。
     */
    @Update("""
            UPDATE document_chunk dc
               SET sensitivity_level = COALESCE((
                     SELECT CASE
                              WHEN d.sensitivity_level = 'L3' OR #{kbLevel} = 'L3' THEN 'L3'
                              WHEN d.sensitivity_level = 'L2' OR #{kbLevel} = 'L2' THEN 'L2'
                              ELSE 'L1'
                            END
                     FROM document d
                     WHERE d.id = dc.document_id AND d.tenant_id = dc.tenant_id
                   ), 'L2')
             WHERE dc.tenant_id = #{tenantId} AND dc.kb_id = #{kbId} AND dc.deleted_at IS NULL
            """)
    int updateSensitivityByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                              @Param("kbLevel") String kbLevel);

    /**
     * 文档密级变更后同步该文档已有切片密级：按 max(文档密级, 所属知识库密级) 重算，
     * 保证上调 L3 后旧切片脱敏立即生效、下调后不再过度脱敏。
     */
    @Update("""
            UPDATE document_chunk dc
               SET sensitivity_level = COALESCE((
                     SELECT CASE
                              WHEN d.sensitivity_level = 'L3' OR kb.sensitivity_level = 'L3' THEN 'L3'
                              WHEN d.sensitivity_level = 'L2' OR kb.sensitivity_level = 'L2' THEN 'L2'
                              ELSE 'L1'
                            END
                     FROM document d
                     JOIN knowledge_base kb ON kb.id = dc.kb_id AND kb.tenant_id = dc.tenant_id
                     WHERE d.id = dc.document_id AND d.tenant_id = dc.tenant_id
                   ), 'L2')
             WHERE dc.tenant_id = #{tenantId} AND dc.document_id = #{documentId} AND dc.deleted_at IS NULL
            """)
    int updateSensitivityByDocument(@Param("tenantId") long tenantId, @Param("documentId") long documentId);

    /** 重建执行前清理目标版本的残留切片（上一次失败回滚/重试留下的残渣），保证重建可重入 */
    @Delete("""
            DELETE FROM document_chunk
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version = #{indexVersion}
            """)
    int deleteByKbVersion(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                          @Param("indexVersion") int indexVersion);

    /** 重建索引切换后清理旧版本切片，避免 HNSW 索引容量持续膨胀 */
    @Delete("""
            DELETE FROM document_chunk
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND index_version <> #{keepVersion}
            """)
    int deleteByKbExceptVersion(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                                @Param("keepVersion") int keepVersion);

    @Select("""
            SELECT COUNT(*) FROM document_chunk
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}
              AND index_version = #{indexVersion} AND deleted_at IS NULL
            """)
    long countByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                   @Param("indexVersion") int indexVersion);

    @Select("""
            SELECT COUNT(*) FROM document_chunk
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND document_id = #{documentId}
              AND index_version = #{indexVersion} AND deleted_at IS NULL
            """)
    long countByKbDocument(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                           @Param("documentId") long documentId, @Param("indexVersion") int indexVersion);

    @Select("""
            SELECT COUNT(*) FROM document_chunk
            WHERE tenant_id = #{tenantId} AND document_id = #{documentId} AND deleted_at IS NULL
            """)
    long countByDocument(@Param("tenantId") long tenantId, @Param("documentId") long documentId);

    /**
     * VECTOR 模式：pgvector 余弦距离召回（ORDER BY 距离表达式直接命中 HNSW 索引）。
     * 仅取当前 index_version 的切片，租户、知识库与文档未删除条件先于召回生效。
     */
    @Select("""
            SELECT dc.id AS chunk_id, dc.document_id AS document_id, d.name AS document_name,
                   dc.page_no AS page_no, dc.section_path AS section_path, dc.content AS content,
                   dc.effective_date AS effective_date, dc.sensitivity_level AS sensitivity_level,
                   dc.created_at AS created_at,
                   1 - (dc.embedding <=> CAST(#{queryVector} AS vector)) AS score
            FROM document_chunk dc
            JOIN document d ON d.id = dc.document_id AND d.tenant_id = dc.tenant_id AND d.deleted_at IS NULL
            WHERE dc.tenant_id = #{tenantId}
              AND dc.kb_id = #{kbId}
              AND dc.index_version = #{indexVersion}
              AND dc.deleted_at IS NULL
            ORDER BY dc.embedding <=> CAST(#{queryVector} AS vector)
            LIMIT #{limit}
            """)
    List<ChunkHit> searchVector(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                                @Param("indexVersion") int indexVersion,
                                @Param("queryVector") String queryVector, @Param("limit") int limit);

    /**
     * KEYWORD 模式：pg_trgm 相似度（整串 + 词级）+ 子串命中加权。
     * 中文短查询在默认 similarity 阈值下容易为 0，故不过滤阈值、按分数排序取 topN，仅保留分数 > 0 的切片。
     */
    @Select("""
            SELECT dc.id AS chunk_id, dc.document_id AS document_id, d.name AS document_name,
                   dc.page_no AS page_no, dc.section_path AS section_path, dc.content AS content,
                   dc.effective_date AS effective_date, dc.sensitivity_level AS sensitivity_level,
                   dc.created_at AS created_at,
                   GREATEST(
                     CASE WHEN strpos(lower(dc.content), lower(#{query})) > 0 THEN 1.0 ELSE 0.0 END,
                     similarity(dc.content, #{query}),
                     word_similarity(#{query}, dc.content)
                   ) AS score
            FROM document_chunk dc
            JOIN document d ON d.id = dc.document_id AND d.tenant_id = dc.tenant_id AND d.deleted_at IS NULL
            WHERE dc.tenant_id = #{tenantId}
              AND dc.kb_id = #{kbId}
              AND dc.index_version = #{indexVersion}
              AND dc.deleted_at IS NULL
              AND (
                strpos(lower(dc.content), lower(#{query})) > 0
                OR similarity(dc.content, #{query}) > 0.02
                OR word_similarity(#{query}, dc.content) > 0.05
              )
            ORDER BY score DESC, dc.id ASC
            LIMIT #{limit}
            """)
    List<ChunkHit> searchKeyword(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                                 @Param("indexVersion") int indexVersion,
                                 @Param("query") String query, @Param("limit") int limit);
}
