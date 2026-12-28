package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.dto.DocumentKbRow;
import com.yushou.model.dto.DocumentSummaryRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 知识库-文档关联（knowledge_base_document）。
 */
@Mapper
public interface KnowledgeBaseDocumentMapper {

    @Select("""
            SELECT document_id FROM knowledge_base_document
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}
            ORDER BY created_at, document_id
            """)
    List<Long> selectDocumentIds(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    @Select("""
            SELECT COUNT(*) FROM knowledge_base_document
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND document_id = #{documentId}
            """)
    long countLink(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                   @Param("documentId") long documentId);

    @Insert("""
            INSERT INTO knowledge_base_document
              (tenant_id, kb_id, document_id, index_status, chunk_count, added_by, created_at, updated_at)
            VALUES (#{tenantId}, #{kbId}, #{documentId}, 'INDEXING', 0, #{addedBy}, now(), now())
            ON CONFLICT (kb_id, document_id) DO NOTHING
            """)
    int insertLink(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                   @Param("documentId") long documentId, @Param("addedBy") long addedBy);

    @Update("""
            UPDATE knowledge_base_document
               SET index_status = #{indexStatus}, chunk_count = #{chunkCount}, updated_at = now()
             WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND document_id = #{documentId}
            """)
    int updateIndexState(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                         @Param("documentId") long documentId,
                         @Param("indexStatus") String indexStatus, @Param("chunkCount") int chunkCount);

    @Delete("""
            DELETE FROM knowledge_base_document
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId} AND document_id = #{documentId}
            """)
    int deleteLink(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                   @Param("documentId") long documentId);

    @Delete("DELETE FROM knowledge_base_document WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    /** 文档当前仍被多少个未删除的知识库引用 */
    @Select("""
            SELECT COUNT(*)
            FROM knowledge_base_document kbd
            JOIN knowledge_base kb ON kb.id = kbd.kb_id AND kb.tenant_id = kbd.tenant_id AND kb.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId} AND kbd.document_id = #{documentId}
            """)
    long countActiveRefs(@Param("tenantId") long tenantId, @Param("documentId") long documentId);

    /** 有效关联文档数（排除已删除文档） */
    @Select("""
            SELECT COUNT(*)
            FROM knowledge_base_document kbd
            JOIN document d ON d.id = kbd.document_id AND d.tenant_id = kbd.tenant_id AND d.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId} AND kbd.kb_id = #{kbId}
            """)
    long countActiveDocuments(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    @Select("""
            <script>
            SELECT d.id AS documentId, d.name, d.file_id AS fileId, d.file_type AS fileType, d.size_bytes AS sizeBytes,
                   d.sensitivity_level AS sensitivityLevel, d.parse_status AS parseStatus,
                   kbd.index_status AS indexStatus, kbd.chunk_count AS chunkCount,
                   d.updated_at AS updatedAt, d.created_at AS createdAt
            FROM knowledge_base_document kbd
            JOIN document d ON d.id = kbd.document_id AND d.tenant_id = kbd.tenant_id AND d.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId} AND kbd.kb_id = #{kbId}
              <if test="parseStatus != null and parseStatus != ''">
                AND d.parse_status = #{parseStatus}
              </if>
              <if test="indexStatus != null and indexStatus != ''">
                AND kbd.index_status = #{indexStatus}
              </if>
              <if test="keyword != null and keyword != ''">
                AND d.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
            ORDER BY kbd.created_at DESC, d.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<DocumentSummaryRow> selectDocuments(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                                             @Param("parseStatus") String parseStatus,
                                             @Param("indexStatus") String indexStatus,
                                             @Param("keyword") String keyword,
                                             @Param("limit") int limit, @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM knowledge_base_document kbd
            JOIN document d ON d.id = kbd.document_id AND d.tenant_id = kbd.tenant_id AND d.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId} AND kbd.kb_id = #{kbId}
              <if test="parseStatus != null and parseStatus != ''">
                AND d.parse_status = #{parseStatus}
              </if>
              <if test="indexStatus != null and indexStatus != ''">
                AND kbd.index_status = #{indexStatus}
              </if>
              <if test="keyword != null and keyword != ''">
                AND d.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
            </script>
            """)
    long countDocuments(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                        @Param("parseStatus") String parseStatus,
                        @Param("indexStatus") String indexStatus,
                        @Param("keyword") String keyword);

    /** 文档当前关联的、未删除的知识库 ID（第八章解析完成后自动切片入库用） */
    @Select("""
            SELECT kbd.kb_id
            FROM knowledge_base_document kbd
            JOIN knowledge_base kb ON kb.id = kbd.kb_id AND kb.tenant_id = kbd.tenant_id AND kb.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId} AND kbd.document_id = #{documentId}
            ORDER BY kbd.kb_id
            """)
    List<Long> selectActiveKbIdsByDocument(@Param("tenantId") long tenantId, @Param("documentId") long documentId);

    /** 批量查询文档关联的知识库（8.2/8.3 返回 kbIds 字段） */
    @Select("""
            <script>
            SELECT kbd.document_id AS documentId, kbd.kb_id AS kbId
            FROM knowledge_base_document kbd
            JOIN knowledge_base kb ON kb.id = kbd.kb_id AND kb.tenant_id = kbd.tenant_id AND kb.deleted_at IS NULL
            WHERE kbd.tenant_id = #{tenantId}
              AND kbd.document_id IN
              <foreach collection="documentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY kbd.document_id, kbd.kb_id
            </script>
            """)
    List<DocumentKbRow> selectKbIdsForDocuments(@Param("tenantId") long tenantId,
                                                @Param("documentIds") List<Long> documentIds);

    /** 重建索引成功后，按新 index_version 刷新每个关联文档的切片计数与状态 */
    @Update("""
            UPDATE knowledge_base_document kbd
               SET chunk_count = (
                     SELECT COUNT(*) FROM document_chunk dc
                     WHERE dc.kb_id = kbd.kb_id AND dc.document_id = kbd.document_id
                       AND dc.tenant_id = kbd.tenant_id AND dc.index_version = #{indexVersion}
                       AND dc.deleted_at IS NULL
                   ),
                   index_status = 'INDEXED',
                   updated_at = now()
             WHERE kbd.tenant_id = #{tenantId} AND kbd.kb_id = #{kbId}
            """)
    int refreshIndexedCounts(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
                             @Param("indexVersion") int indexVersion);
}
