package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.ExportTask;
import java.time.OffsetDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Component;



@Mapper
@Component("storageExportTaskMapper")
public interface ExportTaskMapper extends BaseMapper<ExportTask> {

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
