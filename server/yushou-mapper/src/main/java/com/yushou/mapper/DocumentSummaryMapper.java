package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.DocumentSummary;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 8.6 文档 AI 摘要：每个文档保留最新一份（tenant_id + document_id 唯一）。
 * 摘要按原文落库，读取时再按查看者权限脱敏；generating_task_id 用于同文档并发去重。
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

    /** 列表页批量查询摘要状态（是否已有摘要、是否正在生成），避免 N+1 */
    @Select("""
            <script>
            SELECT document_id, summary, generating_task_id, generating_started_at FROM document_summary
            WHERE tenant_id = #{tenantId}
              AND document_id IN
              <foreach collection="documentIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<DocumentSummary> selectStatesByDocumentIds(@Param("tenantId") long tenantId,
                                                    @Param("documentIds") List<Long> documentIds);

    /**
     * 占用该文档的摘要生成位：已有进行中的任务时不覆盖，返回 null 表示占用失败。
     * 返回占用成功的 generating_task_id。
     */
    @Select("""
            INSERT INTO document_summary
              (id, tenant_id, document_id, summary, citations, focus, template_id, task_id, created_by,
               created_at, updated_at, generating_task_id, generating_started_at)
            VALUES
              (#{rowId}, #{tenantId}, #{documentId}, '', '[]'::jsonb, '', '', #{taskId}, #{userId},
               now(), now(), #{taskId}, now())
            ON CONFLICT (tenant_id, document_id) DO UPDATE
               SET generating_task_id = EXCLUDED.generating_task_id,
                   generating_started_at = now(),
                   updated_at = now()
             WHERE document_summary.generating_task_id IS NULL
                OR document_summary.generating_started_at IS NULL
                OR document_summary.generating_started_at < #{staleBefore}
            RETURNING generating_task_id
            """)
    Long claimGenerating(@Param("rowId") long rowId, @Param("tenantId") long tenantId,
                         @Param("documentId") long documentId, @Param("taskId") long taskId,
                         @Param("userId") long userId, @Param("staleBefore") OffsetDateTime staleBefore);

    /** 生成结束（成功/失败）后释放生成位；仅释放自己占用的任务 */
    @Update("""
            UPDATE document_summary
               SET generating_task_id = NULL,
                   generating_started_at = NULL
             WHERE tenant_id = #{tenantId}
               AND document_id = #{documentId}
               AND generating_task_id = #{taskId}
            """)
    int clearGenerating(@Param("tenantId") long tenantId, @Param("documentId") long documentId,
                        @Param("taskId") long taskId);

    /** 生成完成后写入/覆盖该文档的最新摘要（同时释放生成位） */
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
                   generating_task_id = NULL,
                   generating_started_at = NULL,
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
