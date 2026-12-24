package com.yushou.api.confirmation.mapper;

import com.yushou.model.entity.Confirmation;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 第十三章确认单（confirmation）读写。注意避免与工作台 dashboard 包已有 ConfirmationMapper 重名。
 */
public interface ConfirmationCenterMapper {

    String COLUMNS = "id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary, "
            + "payload::text AS payload, risk_level, status, version, expires_at, "
            + "decision::text AS decision, execution_result::text AS execution_result, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM confirmation WHERE id = #{id} AND tenant_id = #{tenantId}")
    Confirmation selectById(@Param("id") long id, @Param("tenantId") long tenantId);

    @Select("""
            <script>
            SELECT id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
                   payload::text AS payload, risk_level, status, version, expires_at,
                   decision::text AS decision, execution_result::text AS execution_result, created_at, updated_at
            FROM confirmation c
            WHERE c.tenant_id = #{tenantId}
              <choose>
                <when test="createdScope"> AND c.requested_by = #{userId} </when>
                <otherwise>
                  AND (
                    c.requested_by = #{userId}
                    OR EXISTS (
                      SELECT 1 FROM task t
                      WHERE t.id = c.task_id AND t.tenant_id = c.tenant_id AND t.user_id = #{userId}
                    )
                  )
                </otherwise>
              </choose>
              <if test="statuses != null and statuses.size() > 0">
                AND c.status IN
                <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              </if>
              <if test="confirmationType != null and confirmationType != ''">
                AND c.confirmation_type = #{confirmationType}
              </if>
            ORDER BY
              <choose>
                <when test="sortBy == 'createdAt'">c.created_at</when>
                <otherwise>c.expires_at</otherwise>
              </choose>
              <choose><when test="sortOrder == 'ASC'">ASC</when><otherwise>DESC</otherwise></choose>
              , c.id DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Confirmation> selectList(@Param("tenantId") long tenantId,
                                        @Param("userId") long userId,
                                        @Param("createdScope") boolean createdScope,
                                        @Param("statuses") List<String> statuses,
                                        @Param("confirmationType") String confirmationType,
                                        @Param("sortBy") String sortBy,
                                        @Param("sortOrder") String sortOrder,
                                        @Param("limit") int limit,
                                        @Param("offset") long offset);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM confirmation c
            WHERE c.tenant_id = #{tenantId}
              <choose>
                <when test="createdScope"> AND c.requested_by = #{userId} </when>
                <otherwise>
                  AND (
                    c.requested_by = #{userId}
                    OR EXISTS (
                      SELECT 1 FROM task t
                      WHERE t.id = c.task_id AND t.tenant_id = c.tenant_id AND t.user_id = #{userId}
                    )
                  )
                </otherwise>
              </choose>
              <if test="statuses != null and statuses.size() > 0">
                AND c.status IN
                <foreach collection="statuses" item="st" open="(" separator="," close=")">#{st}</foreach>
              </if>
              <if test="confirmationType != null and confirmationType != ''">
                AND c.confirmation_type = #{confirmationType}
              </if>
            </script>
            """)
    long countList(@Param("tenantId") long tenantId,
                   @Param("userId") long userId,
                   @Param("createdScope") boolean createdScope,
                   @Param("statuses") List<String> statuses,
                   @Param("confirmationType") String confirmationType);

    @Select("""
            SELECT id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
                   payload::text AS payload, risk_level, status, version, expires_at,
                   decision::text AS decision, execution_result::text AS execution_result, created_at, updated_at
            FROM confirmation
            WHERE tenant_id = #{tenantId} AND status = 'PENDING' AND expires_at <= now()
            ORDER BY expires_at ASC
            LIMIT 200
            """)
    List<Confirmation> selectExpiredPending(@Param("tenantId") long tenantId);

    @Update("""
            UPDATE confirmation
               SET status = 'EXPIRED', version = version + 1, updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status = 'PENDING' AND expires_at <= now()
            """)
    int markExpired(@Param("id") long id, @Param("tenantId") long tenantId);

    @Update("""
            UPDATE confirmation
               SET status = 'CANCELLED', version = version + 1, updated_at = now()
             WHERE tenant_id = #{tenantId} AND task_id = #{taskId} AND status = 'PENDING'
            """)
    int cancelPendingByTask(@Param("tenantId") long tenantId, @Param("taskId") long taskId);

    @Update("""
            UPDATE confirmation
               SET status = 'EXECUTING',
                   decision = CAST(#{decision} AS jsonb),
                   payload = CAST(#{payload} AS jsonb),
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status = 'PENDING' AND version = #{expectedVersion}
            """)
    int markExecuting(@Param("id") long id, @Param("tenantId") long tenantId,
                      @Param("decision") String decision, @Param("payload") String payload,
                      @Param("expectedVersion") int expectedVersion);

    @Update("""
            UPDATE confirmation
               SET status = 'REJECTED',
                   decision = CAST(#{decision} AS jsonb),
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId}
               AND status = 'PENDING' AND version = #{expectedVersion}
            """)
    int markRejected(@Param("id") long id, @Param("tenantId") long tenantId,
                     @Param("decision") String decision, @Param("expectedVersion") int expectedVersion);

    @Update("""
            UPDATE confirmation
               SET status = #{status},
                   execution_result = CAST(#{executionResult} AS jsonb),
                   version = version + 1,
                   updated_at = now()
             WHERE id = #{id} AND tenant_id = #{tenantId} AND status = 'EXECUTING'
            """)
    int finishExecution(@Param("id") long id, @Param("tenantId") long tenantId,
                        @Param("status") String status, @Param("executionResult") String executionResult);
}
