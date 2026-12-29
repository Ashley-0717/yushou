package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.DocumentSummary;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 8.6 文档 AI 摘要：每个文档保留最新一份（tenant_id + document_id 唯一）。
 */
@Mapper
@Component("documentSummaryMapper")
public interface DocumentSummaryMapper extends BaseMapper<DocumentSummary> {

    /** 查询文档最新摘要 */
    @Select("""
            SELECT * FROM document_summary
            WHERE tenant_id = #{tenantId} AND document_id = #{documentId}
            """)
    DocumentSummary selectByDocument(@Param("tenantId") long tenantId, @Param("documentId") long documentId);

    /** 列表页标记哪些文档已有摘要（避免 N+1） */
    @Select("""
            <script>
            SELECT document_id FROM document_summary
            WHERE tenant_id = #{tenantId}
              AND document_id IN
              <foreach collection="documentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Long> selectDocumentIdsWithSummary(@Param("tenantId") long tenantId,
                                            @Param("documentIds") List<Long> documentIds);

    /** 生成完成后写入/覆盖该文档的最新摘要 */
    @Insert("""
            INSERT INTO document_summary
              (id, tenant_id, document_id, summary, citations, focus, template_id, task_id, created_by,
               created_at, updated_at)
            VALUES
              (#{s.id}, #{s.tenantId}, #{s.documentId}, #{s.summary}, CAST(#{s.citations} AS jsonb),
               #{s.focus}, #{s.templateId}, #{s.taskId}, #{s.createdBy}, now(), now())
            ON CONFLICT (tenant_id, document_id) DO UPDATE
               SET summary = EXCLUDED.summary,
                   citations = EXCLUDED.citations,
                   focus = EXCLUDED.focus,
                   template_id = EXCLUDED.template_id,
                   task_id = EXCLUDED.task_id,
                   created_by = EXCLUDED.created_by,
                   updated_at = now()
            """)
    int upsert(@Param("s") DocumentSummary summary);

    /** 文档删除后清理派生摘要 */
    @Delete("""
            DELETE FROM document_summary
            WHERE tenant_id = #{tenantId} AND document_id = #{documentId}
            """)
    int deleteByDocument(@Param("tenantId") long tenantId, @Param("documentId") long documentId);
}
