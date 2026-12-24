package com.yushou.api.document.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;

/**
 * 8.8 生成文档初稿后落一条已成功的导出单（export_task，source_type=DOCUMENT_DRAFT），
 * 使 Task.outputRefs.exportId 可被第十四章导出查询/下载复用。
 */
public interface DocumentExportMapper {

    @Insert("""
            INSERT INTO export_task
              (id, tenant_id, user_id, source_type, source_id, format, template_id, options, status,
               file_id, file_name, size_bytes, error, started_at, finished_at, created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, 'DOCUMENT_DRAFT', #{sourceId}, #{format}, NULL,
               '{}'::jsonb, 'SUCCEEDED', #{fileId}, #{fileName}, #{sizeBytes}, '{}'::jsonb,
               #{finishedAt}, #{finishedAt}, now(), now())
            """)
    int insertDraftExport(@Param("id") long id, @Param("tenantId") long tenantId,
                          @Param("userId") long userId, @Param("sourceId") long sourceId,
                          @Param("format") String format, @Param("fileId") long fileId,
                          @Param("fileName") String fileName, @Param("sizeBytes") long sizeBytes,
                          @Param("finishedAt") OffsetDateTime finishedAt);
}
