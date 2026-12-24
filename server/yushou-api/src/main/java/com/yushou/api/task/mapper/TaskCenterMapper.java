package com.yushou.api.task.mapper;

import com.yushou.model.entity.Task;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 任务（task）写入、查询与状态更新：状态机 CREATED→PLANNING→RUNNING→终态。
 */
public interface TaskCenterMapper {

    @Insert("""
            INSERT INTO task
              (id, tenant_id, user_id, scene, title, status, conversation_id, source_message_id,
               input, result_summary, output_refs, error, agent_codes, progress, current_step_code,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, #{scene}, #{title}, 'CREATED', #{conversationId}, #{sourceMessageId},
               CAST(#{input} AS jsonb), '', '{}'::jsonb, '{}'::jsonb, CAST(#{agentCodes} AS jsonb), 0, '',
               now(), now())
            """)
    int insertTask(@Param("id") long id, @Param("tenantId") long tenantId, @Param("userId") long userId,
                   @Param("scene") String scene, @Param("title") String title,
                   @Param("conversationId") Long conversationId, @Param("sourceMessageId") Long sourceMessageId,
                   @Param("input") String input, @Param("agentCodes") String agentCodes);

    @Select("SELECT * FROM task WHERE id = #{id} AND tenant_id = #{tenantId}")
    Task selectById(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT * FROM task t
            WHERE t.tenant_id = #{tenantId}
              <choose>
                <when test="scope == 'mine'"> AND t.user_id = #{userId} </when>
                <when test="scope == 'dept'">
                  AND t.user_id IN (
                    SELECT u.id FROM app_user u
                    WHERE u.tenant_id = #{tenantId} AND u.dept_id = #{deptId} AND u.deleted_at IS NULL
                  )
                </when>
                <otherwise></otherwise>
              </choose>
              <if test="statuses != null and statuses.size() > 0">
                AND t.status IN
                <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              </if>
              <if test="scene != null and scene != ''"> AND t.scene = #{scene} </if>
              <if test="keyword != null and keyword != ''">
                AND (t.title ILIKE CONCAT('%', #{keyword}, '%')
                     OR t.result_summary ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="conversationId != null"> AND t.conversation_id = #{conversationId} </if>
              <if test="createdFrom != null"> AND t.created_at &gt;= #{createdFrom} </if>
              <if test="createdTo != null"> AND t.created_at &lt;= #{createdTo} </if>
            ORDER BY
              <choose>
                <when test="sortBy == 'updatedAt'">t.updated_at</when>
                <when test="sortBy == 'elapsedMs'">t.elapsed_ms</when>
                <otherwise>t.created_at</otherwise>
              </choose>
              <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
              , t.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Task> selectList(@Param("tenantId") long tenantId,
                                @Param("scope") String scope,
                                @Param("userId") long userId,
                                @Param("deptId") Long deptId,
                                @Param("statuses") List<String> statuses,
                                @Param("scene") String scene,
                                @Param("keyword") String keyword,
                                @Param("conversationId") Long conversationId,
                                @Param("createdFrom") OffsetDateTime createdFrom,
                                @Param("createdTo") OffsetDateTime createdTo,
                                @Param("sortBy") String sortBy,
                                @Param("sortOrder") String sortOrder,
                                @Param("limit") int limit,
                                @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*) FROM task t
            WHERE t.tenant_id = #{tenantId}
              <choose>
                <when test="scope == 'mine'"> AND t.user_id = #{userId} </when>
                <when test="scope == 'dept'">
                  AND t.user_id IN (
                    SELECT u.id FROM app_user u
                    WHERE u.tenant_id = #{tenantId} AND u.dept_id = #{deptId} AND u.deleted_at IS NULL
                  )
                </when>
                <otherwise></otherwise>
              </choose>
              <if test="statuses != null and statuses.size() > 0">
                AND t.status IN
                <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              </if>
              <if test="scene != null and scene != ''"> AND t.scene = #{scene} </if>
              <if test="keyword != null and keyword != ''">
                AND (t.title ILIKE CONCAT('%', #{keyword}, '%')
                     OR t.result_summary ILIKE CONCAT('%', #{keyword}, '%'))
              </if>
              <if test="conversationId != null"> AND t.conversation_id = #{conversationId} </if>
              <if test="createdFrom != null"> AND t.created_at &gt;= #{createdFrom} </if>
              <if test="createdTo != null"> AND t.created_at &lt;= #{createdTo} </if>
            </script>
            """)
    long countList(@Param("tenantId") long tenantId,
                   @Param("scope") String scope,
                   @Param("userId") long userId,
                   @Param("deptId") Long deptId,
                   @Param("statuses") List<String> statuses,
                   @Param("scene") String scene,
                   @Param("keyword") String keyword,
                   @Param("conversationId") Long conversationId,
                   @Param("createdFrom") OffsetDateTime createdFrom,
                   @Param("createdTo") OffsetDateTime createdTo);

    @Select("SELECT dept_id FROM app_user WHERE id = #{userId} AND tenant_id = #{tenantId} AND deleted_at IS NULL")
    Long selectUserDept(@Param("tenantId") long tenantId, @Param("userId") long userId);

    @Update("""
            UPDATE task
               SET status = #{status},
                   progress = #{progress},
                   current_step_code = #{currentStepCode},
                   updated_at = now(),
                   finished_at = CASE WHEN #{status} IN ('SUCCEEDED', 'FAILED', 'CANCELLED') THEN now() ELSE NULL END,
                   elapsed_ms = CASE WHEN #{status} IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
                                     THEN GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - created_at)) * 1000 AS BIGINT))
                                     ELSE elapsed_ms END
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateStatus(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("status") String status, @Param("progress") int progress,
                     @Param("currentStepCode") String currentStepCode);

    @Update("""
            UPDATE task
               SET status = 'PLANNING',
                   progress = 5,
                   current_step_code = '',
                   error = '{}'::jsonb,
                   finished_at = NULL,
                   elapsed_ms = 0,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int resetForRetry(@Param("id") long id, @Param("tenantId") long tenantId);

    @Update("""
            UPDATE task
               SET status = 'PAUSED',
                   taken_over_flag = TRUE,
                   taken_over_by = #{userId},
                   taken_over_by_name = #{userName},
                   taken_over_at = now(),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateTakeover(@Param("id") long id, @Param("tenantId") long tenantId,
                       @Param("userId") long userId, @Param("userName") String userName);

    @Update("""
            UPDATE task
               SET status = 'SUCCEEDED',
                   progress = 100,
                   result_summary = #{resultSummary},
                   output_refs = CAST(#{outputRefs} AS jsonb),
                   error = '{}'::jsonb,
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - created_at)) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int completeTask(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("resultSummary") String resultSummary, @Param("outputRefs") String outputRefs);

    @Update("""
            UPDATE task
               SET status = 'FAILED',
                   error = CAST(#{error} AS jsonb),
                   finished_at = now(),
                   elapsed_ms = GREATEST(0, CAST(EXTRACT(EPOCH FROM (now() - created_at)) * 1000 AS BIGINT)),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int failTask(@Param("id") long id, @Param("tenantId") long tenantId, @Param("error") String error);
}
