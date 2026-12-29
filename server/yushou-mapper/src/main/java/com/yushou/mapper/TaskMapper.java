package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.dto.TaskCompletionStats;
import com.yushou.model.entity.Task;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：Task 表访问。 */
@Mapper
@Component("adminTaskMapper")
public interface TaskMapper extends BaseMapper<Task> {

    /**
     * 部门（deptId 为空时整个租户）范围内进行中的任务数，用于 deptMetrics.activeTaskCount。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FROM task t
            <if test="deptId != null">
            JOIN app_user u ON u.id = t.user_id AND u.tenant_id = t.tenant_id AND u.deleted_at IS NULL
            </if>
            WHERE t.tenant_id = #{tenantId}
              AND t.conversation_id IS NULL
              AND t.status IN ('CREATED', 'PLANNING', 'RUNNING', 'WAITING_CONFIRM', 'PAUSED')
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    long countActive(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);

    /**
     * 部门（deptId 为空时整个租户）范围内已结束任务的成功/总数，用于计算 deptMetrics.deptTaskCompletionRate。
     */
    @Select("""
            <script>
            SELECT COUNT(*) FILTER (WHERE t.status = 'SUCCEEDED') AS succeeded,
                   COUNT(*) AS total
            FROM task t
            <if test="deptId != null">
            JOIN app_user u ON u.id = t.user_id AND u.tenant_id = t.tenant_id AND u.deleted_at IS NULL
            </if>
            WHERE t.tenant_id = #{tenantId}
              AND t.conversation_id IS NULL
              AND t.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED')
            <if test="deptId != null"> AND u.dept_id = #{deptId}</if>
            </script>
            """)
    TaskCompletionStats completionStats(@Param("tenantId") long tenantId, @Param("deptId") Long deptId);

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
    Task selectTaskById(@Param("id") long id, @Param("tenantId") long tenantId);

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
              <choose>
                <when test="conversationId != null"> AND t.conversation_id = #{conversationId} </when>
                <otherwise> AND t.conversation_id IS NULL </otherwise>
              </choose>
              <if test="createdFrom != null"> AND t.created_at &gt;= #{createdFrom} </if>
              <if test="createdTo != null"> AND t.created_at &lt;= #{createdTo} </if>
            ORDER BY
              CASE WHEN t.status IN ('SUCCEEDED', 'FAILED', 'CANCELLED') THEN 1 ELSE 0 END,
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
    List<Task> selectTaskList(@Param("tenantId") long tenantId,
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
              <choose>
                <when test="conversationId != null"> AND t.conversation_id = #{conversationId} </when>
                <otherwise> AND t.conversation_id IS NULL </otherwise>
              </choose>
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

    /** 任务等待确认期间先写回阶段性结果与产物引用，便于详情页预览 */
    @Update("""
            UPDATE task
               SET result_summary = #{resultSummary},
                   output_refs = CAST(#{outputRefs} AS jsonb),
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
            """)
    int updateResult(@Param("id") long id, @Param("tenantId") long tenantId,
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

    @Insert("""
            INSERT INTO task
              (id, tenant_id, user_id, scene, title, status, input, result_summary, output_refs,
               progress, elapsed_ms, created_at, updated_at, finished_at)
            VALUES
              (#{id}, #{tenantId}, #{userId}, #{scene}, #{title}, #{status},
               CAST(#{input} AS jsonb), #{resultSummary}, CAST(#{outputRefs} AS jsonb),
               #{progress}, #{elapsedMs}, now(), now(), now())
            """)
    int insertTaskRecord(@Param("id") long id, @Param("tenantId") long tenantId, @Param("userId") long userId,
                   @Param("scene") String scene, @Param("title") String title,
                   @Param("status") String status, @Param("input") String input,
                   @Param("resultSummary") String resultSummary, @Param("outputRefs") String outputRefs,
                   @Param("progress") int progress, @Param("elapsedMs") long elapsedMs);
}
