package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.KnowledgeBase;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：KnowledgeBase 表访问。 */
@Mapper
@Component("adminKnowledgeBaseMapper")
public interface KnowledgeBaseMapper extends BaseMapper<KnowledgeBase> {

    @Select("""
            SELECT * FROM knowledge_base
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    KnowledgeBase selectActive(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 7.9 重建索引：事务内对知识库行加锁，串行化同一知识库的并发重建请求（防重复创建任务）。 */
    @Select("""
            SELECT * FROM knowledge_base
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            FOR UPDATE
            """)
    KnowledgeBase lockActive(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT kb.*
            FROM knowledge_base kb
            WHERE kb.tenant_id = #{tenantId}
              AND kb.deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND kb.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND kb.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="enabled != null">
                AND kb.enabled = #{enabled}
              </if>
              AND (
                kb.owner_id = #{userId}
                OR kb.acl_scope = 'ALL'
                OR EXISTS (
                  SELECT 1 FROM knowledge_base_acl a
                  WHERE a.tenant_id = kb.tenant_id
                    AND a.kb_id = kb.id
                    AND (
                      (a.subject_type = 'USER' AND a.subject_key = #{userIdText})
                      <if test="deptId != null and deptId != ''">
                        OR (a.subject_type = 'DEPT' AND a.subject_key = #{deptId})
                      </if>
                      <if test="roles != null and roles.size() > 0">
                        OR (a.subject_type = 'ROLE' AND a.subject_key IN
                          <foreach collection="roles" item="role" open="(" separator="," close=")">#{role}</foreach>)
                      </if>
                    )
                )
              )
            ORDER BY
              <choose>
                <when test="sortBy == 'name'">
                  kb.name <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
                </when>
                <otherwise>
                  kb.updated_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
                </otherwise>
              </choose>
              , kb.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<KnowledgeBase> selectVisible(@Param("tenantId") long tenantId,
                                      @Param("userId") long userId,
                                      @Param("userIdText") String userIdText,
                                      @Param("deptId") String deptId,
                                      @Param("roles") List<String> roles,
                                      @Param("keyword") String keyword,
                                      @Param("sensitivityLevel") String sensitivityLevel,
                                      @Param("enabled") Boolean enabled,
                                      @Param("sortBy") String sortBy,
                                      @Param("sortOrder") String sortOrder,
                                      @Param("limit") int limit,
                                      @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM knowledge_base kb
            WHERE kb.tenant_id = #{tenantId}
              AND kb.deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND kb.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND kb.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="enabled != null">
                AND kb.enabled = #{enabled}
              </if>
              AND (
                kb.owner_id = #{userId}
                OR kb.acl_scope = 'ALL'
                OR EXISTS (
                  SELECT 1 FROM knowledge_base_acl a
                  WHERE a.tenant_id = kb.tenant_id
                    AND a.kb_id = kb.id
                    AND (
                      (a.subject_type = 'USER' AND a.subject_key = #{userIdText})
                      <if test="deptId != null and deptId != ''">
                        OR (a.subject_type = 'DEPT' AND a.subject_key = #{deptId})
                      </if>
                      <if test="roles != null and roles.size() > 0">
                        OR (a.subject_type = 'ROLE' AND a.subject_key IN
                          <foreach collection="roles" item="role" open="(" separator="," close=")">#{role}</foreach>)
                      </if>
                    )
                )
              )
            </script>
            """)
    long countVisible(@Param("tenantId") long tenantId,
                      @Param("userId") long userId,
                      @Param("userIdText") String userIdText,
                      @Param("deptId") String deptId,
                      @Param("roles") List<String> roles,
                      @Param("keyword") String keyword,
                      @Param("sensitivityLevel") String sensitivityLevel,
                      @Param("enabled") Boolean enabled);

    /**
     * 7.4 修改：完整覆盖可编辑字段并做乐观锁（version=expectedVersion 才能更新，成功后 version+1）。
     */
    @Update("""
            UPDATE knowledge_base
               SET name = #{kb.name},
                   description = #{kb.description},
                   acl_scope = #{kb.aclScope},
                   sensitivity_level = #{kb.sensitivityLevel},
                   enabled = #{kb.enabled},
                   embedding_model = #{kb.embeddingModel},
                   embedding_dim = #{kb.embeddingDim},
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{kb.id}
               AND tenant_id = #{kb.tenantId}
               AND deleted_at IS NULL
               AND version = #{expectedVersion}
            """)
    int updateWithVersion(@Param("kb") KnowledgeBase kb, @Param("expectedVersion") int expectedVersion);

    /** 7.5 逻辑删除知识库 */
    @Update("""
            UPDATE knowledge_base
               SET deleted_at = now(), updated_at = now(), version = version + 1
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int softDelete(@Param("id") long id, @Param("tenantId") long tenantId);

    /** 7.9 重建索引：仅更新索引状态（不改 version，避免影响用户编辑的乐观锁） */
    @Update("""
            UPDATE knowledge_base
               SET index_status = #{indexStatus}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateIndexStatus(@Param("id") long id, @Param("tenantId") long tenantId,
                          @Param("indexStatus") String indexStatus);

    /** 重建成功后切换索引版本与状态；失败时保留旧版本并记录 failed_reason */
    @Update("""
            UPDATE knowledge_base
               SET index_status = #{indexStatus},
                   index_version = #{indexVersion},
                   last_indexed_at = COALESCE(#{lastIndexedAt}, last_indexed_at),
                   failed_reason = #{failedReason},
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateIndexState(@Param("id") long id, @Param("tenantId") long tenantId,
                         @Param("indexStatus") String indexStatus,
                         @Param("indexVersion") int indexVersion,
                         @Param("lastIndexedAt") OffsetDateTime lastIndexedAt,
                         @Param("failedReason") String failedReason);

    /** B1：重建成功后回写活跃索引模型（与 updateIndexState 同事务原子切换；不改 version，避免影响用户编辑乐观锁） */
    @Update("""
            UPDATE knowledge_base
               SET embedding_model = #{model}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateEmbeddingModel(@Param("id") long id, @Param("tenantId") long tenantId,
                             @Param("model") String model);

    @Update("""
            UPDATE knowledge_base
               SET document_count = #{documentCount}, chunk_count = #{chunkCount}, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    int updateCounters(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("documentCount") int documentCount, @Param("chunkCount") int chunkCount);

    /**
     * 租户级知识库管理员（知识库管理员/管理者/平台管理员）列表查询：所属租户内全部未删除知识库（不做 ACL 过滤）。
     */
    @Select("""
            <script>
            SELECT kb.*
            FROM knowledge_base kb
            WHERE kb.tenant_id = #{tenantId}
              AND kb.deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND kb.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND kb.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="enabled != null">
                AND kb.enabled = #{enabled}
              </if>
            ORDER BY
              <choose>
                <when test="sortBy == 'name'">
                  kb.name <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
                </when>
                <otherwise>
                  kb.updated_at <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
                </otherwise>
              </choose>
              , kb.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<KnowledgeBase> selectTenantAll(@Param("tenantId") long tenantId,
                                        @Param("keyword") String keyword,
                                        @Param("sensitivityLevel") String sensitivityLevel,
                                        @Param("enabled") Boolean enabled,
                                        @Param("sortBy") String sortBy,
                                        @Param("sortOrder") String sortOrder,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    /** 租户级知识库管理员列表总数：所属租户内全部未删除知识库（不做 ACL 过滤） */
    @Select("""
            <script>
            SELECT COUNT(*)
            FROM knowledge_base kb
            WHERE kb.tenant_id = #{tenantId}
              AND kb.deleted_at IS NULL
              <if test="keyword != null and keyword != ''">
                AND kb.name ILIKE CONCAT('%', #{keyword}, '%')
              </if>
              <if test="sensitivityLevel != null and sensitivityLevel != ''">
                AND kb.sensitivity_level = #{sensitivityLevel}
              </if>
              <if test="enabled != null">
                AND kb.enabled = #{enabled}
              </if>
            </script>
            """)
    long countTenantAll(@Param("tenantId") long tenantId,
                        @Param("keyword") String keyword,
                        @Param("sensitivityLevel") String sensitivityLevel,
                        @Param("enabled") Boolean enabled);
}
