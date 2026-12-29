package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Document;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：Document 表访问。 */
@Mapper
@Component("adminDocumentMapper")
public interface DocumentMapper extends BaseMapper<Document> {

    /** 8.1 上传文档：创建文档记录（parse_error/parse_blocks/parse_warnings 为 JSONB，显式 CAST） */
    @Insert("""
            INSERT INTO document
              (id, tenant_id, file_id, name, file_type, size_bytes, sensitivity_level,
               parse_status, parse_error, parse_task_id, parser_version, ocr_used, page_count,
               parse_blocks, parse_warnings, parse_elapsed_ms, parsed_at,
               index_status, chunk_count, effective_date, owner_id, owner_name, version,
               created_at, updated_at)
            VALUES
              (#{d.id}, #{d.tenantId}, #{d.fileId}, #{d.name}, #{d.fileType}, #{d.sizeBytes}, #{d.sensitivityLevel},
               #{d.parseStatus}, CAST(#{d.parseError} AS jsonb), #{d.parseTaskId}, #{d.parserVersion},
               #{d.ocrUsed}, #{d.pageCount}, CAST(#{d.parseBlocks} AS jsonb), CAST(#{d.parseWarnings} AS jsonb),
               #{d.parseElapsedMs}, #{d.parsedAt}, #{d.indexStatus}, #{d.chunkCount}, #{d.effectiveDate},
               #{d.ownerId}, #{d.ownerName}, #{d.version}, now(), now())
            """)
    int insertDocument(@Param("d") Document doc);

    /** 含已删除记录（8.4 重复删除已删除文档返回成功） */
    @Select("SELECT * FROM document WHERE id = #{id} AND tenant_id = #{tenantId}")
    Document selectAny(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 按 file_object 反查未删除文档（文件下载鉴权/脱敏下载使用） */
    @Select("""
            SELECT * FROM document
            WHERE tenant_id = #{tenantId} AND file_id = #{fileId} AND deleted_at IS NULL
            ORDER BY id DESC
            LIMIT 1
            """)
    Document selectByFileId(@Param("tenantId") long tenantId, @Param("fileId") long fileId);

    @Update("""
            UPDATE document
               SET parse_status = 'PARSED',
                   parse_error = '{}'::jsonb,
                   parse_blocks = CAST(#{blocks} AS jsonb),
                   parse_warnings = CAST(#{warnings} AS jsonb),
                   parser_version = #{parserVersion},
                   ocr_used = #{ocrUsed},
                   page_count = #{pageCount},
                   parse_elapsed_ms = #{elapsedMs},
                   parsed_at = #{parsedAt},
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateParseSuccess(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("blocks") String blocks, @Param("warnings") String warnings,
                           @Param("parserVersion") String parserVersion, @Param("ocrUsed") boolean ocrUsed,
                           @Param("pageCount") int pageCount, @Param("elapsedMs") long elapsedMs,
                           @Param("parsedAt") OffsetDateTime parsedAt);

    @Update("""
            UPDATE document
               SET parse_status = 'FAILED',
                   parse_error = CAST(#{parseError} AS jsonb),
                   parse_blocks = '[]'::jsonb,
                   parse_warnings = '[]'::jsonb,
                   parser_version = #{parserVersion},
                   ocr_used = FALSE,
                   page_count = 0,
                   parse_elapsed_ms = #{elapsedMs},
                   parsed_at = NULL,
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateParseFailed(@Param("id") long id, @Param("tenantId") long tenantId,
                          @Param("parseError") String parseError, @Param("parserVersion") String parserVersion,
                          @Param("elapsedMs") long elapsedMs);

    @Select("""
            <script>
            SELECT d.* FROM document d
            WHERE d.tenant_id = #{tenantId} AND d.deleted_at IS NULL
              <if test="ownerId != null"> AND d.owner_id = #{ownerId} </if>
              <if test="keyword != null and keyword != ''">
                AND d.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="fileType != null and fileType != ''"> AND d.file_type = #{fileType} </if>
              <if test="parseStatus != null and parseStatus != ''"> AND d.parse_status = #{parseStatus} </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND d.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="kbId != null">
                AND EXISTS (
                  SELECT 1 FROM knowledge_base_document kbd
                  JOIN knowledge_base kb ON kb.id = kbd.kb_id AND kb.tenant_id = kbd.tenant_id AND kb.deleted_at IS NULL
                  WHERE kbd.tenant_id = d.tenant_id AND kbd.document_id = d.id AND kbd.kb_id = #{kbId}
                )
              </if>
            ORDER BY
              <choose>
                <when test="sortBy == 'name'">d.name</when>
                <when test="sortBy == 'updatedAt'">d.updated_at</when>
                <otherwise>d.created_at</otherwise>
              </choose>
              <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
              , d.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Document> selectDocumentList(@Param("tenantId") long tenantId,
                                      @Param("ownerId") Long ownerId,
                                      @Param("keyword") String keyword,
                                      @Param("fileType") String fileType,
                                      @Param("parseStatus") String parseStatus,
                                      @Param("sensitivityLevel") String sensitivityLevel,
                                      @Param("kbId") Long kbId,
                                      @Param("sortBy") String sortBy,
                                      @Param("sortOrder") String sortOrder,
                                      @Param("limit") int limit,
                                      @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM document d
            WHERE d.tenant_id = #{tenantId} AND d.deleted_at IS NULL
              <if test="ownerId != null"> AND d.owner_id = #{ownerId} </if>
              <if test="keyword != null and keyword != ''">
                AND d.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="fileType != null and fileType != ''"> AND d.file_type = #{fileType} </if>
              <if test="parseStatus != null and parseStatus != ''"> AND d.parse_status = #{parseStatus} </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND d.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="kbId != null">
                AND EXISTS (
                  SELECT 1 FROM knowledge_base_document kbd
                  JOIN knowledge_base kb ON kb.id = kbd.kb_id AND kb.tenant_id = kbd.tenant_id AND kb.deleted_at IS NULL
                  WHERE kbd.tenant_id = d.tenant_id AND kbd.document_id = d.id AND kbd.kb_id = #{kbId}
                )
              </if>
            </script>
            """)
    long countDocumentList(@Param("tenantId") long tenantId,
                           @Param("ownerId") Long ownerId,
                           @Param("keyword") String keyword,
                           @Param("fileType") String fileType,
                           @Param("parseStatus") String parseStatus,
                           @Param("sensitivityLevel") String sensitivityLevel,
                           @Param("kbId") Long kbId);

    @Select("""
            SELECT * FROM document
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    Document selectActive(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT * FROM document
            WHERE tenant_id = #{tenantId} AND deleted_at IS NULL
              AND id IN
              <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<Document> selectActiveByIds(@Param("tenantId") long tenantId, @Param("ids") List<Long> ids);

    @Update("""
            UPDATE document
               SET index_status = #{indexStatus}, chunk_count = #{chunkCount}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateIndexSummary(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("indexStatus") String indexStatus, @Param("chunkCount") int chunkCount);

    /** 8.3.1 修改文档名称/密级：按 version 乐观锁更新，冲突时返回 0（调用方回查后抛 A0430） */
    @Update("""
            UPDATE document
               SET name = #{name}, sensitivity_level = #{sensitivityLevel},
                   version = version + 1, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL AND version = #{version}
            """)
    int updateMetaWithVersion(@Param("id") long id, @Param("tenantId") long tenantId,
                              @Param("name") String name, @Param("sensitivityLevel") String sensitivityLevel,
                              @Param("version") int version);

    @Update("""
            UPDATE document
               SET deleted_at = now(), index_status = 'NOT_INDEXED', chunk_count = 0,
                   version = version + 1, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") long id, @Param("tenantId") long tenantId);
}
