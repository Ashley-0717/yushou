package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Confirmation;
import java.time.OffsetDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;



/** 第十五章管理后台：Confirmation 表访问。 */
@Mapper
@Component("adminConfirmationMapper")
public interface ConfirmationMapper extends BaseMapper<Confirmation> {

    String COLUMNS = "id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary, "
            + "payload::text AS payload, risk_level, status, version, expires_at, "
            + "decision::text AS decision, execution_result::text AS execution_result, created_at, updated_at";

    @Select("SELECT " + COLUMNS + " FROM confirmation WHERE id = #{id} AND tenant_id = #{tenantId}")
    Confirmation selectCenterById(@Param("id") long id, @Param("tenantId") long tenantId);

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
    List<Confirmation> selectCenterList(@Param("tenantId") long tenantId,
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

    @Insert("""
            INSERT INTO confirmation
              (id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
               payload, risk_level, status, version, expires_at, decision, execution_result,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, 'DOCUMENT_DELETE', NULL, NULL, #{requestedBy}, #{title}, #{summary},
               CAST(#{payload} AS jsonb), #{riskLevel}, 'PENDING', 0, #{expiresAt}, '{}'::jsonb, '{}'::jsonb,
               now(), now())
            """)
    int insertConfirmation(@Param("id") long id, @Param("tenantId") long tenantId,
                           @Param("requestedBy") long requestedBy, @Param("title") String title,
                           @Param("summary") String summary, @Param("payload") String payload,
                           @Param("riskLevel") String riskLevel, @Param("expiresAt") OffsetDateTime expiresAt);

    /** 日程邀请：同一日程同一参会人已有邀请记录（任意状态）时不再重复创建 */
    @Select("""
            SELECT COUNT(*) FROM confirmation
            WHERE tenant_id = #{tenantId}
              AND confirmation_type = 'CALENDAR_INVITE'
              AND requested_by = #{requestedBy}
              AND payload->>'scheduleId' = #{scheduleId}
            """)
    long countCalendarInvite(@Param("tenantId") long tenantId, @Param("requestedBy") long requestedBy,
                             @Param("scheduleId") String scheduleId);

    /** 创建日程邀请确认单（PENDING，LOW 风险，无任务关联） */
    @Insert("""
            INSERT INTO confirmation
              (id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
               payload, risk_level, status, version, expires_at, decision, execution_result,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, 'CALENDAR_INVITE', NULL, NULL, #{requestedBy}, #{title}, #{summary},
               CAST(#{payload} AS jsonb), 'LOW', 'PENDING', 0, #{expiresAt}, '{}'::jsonb, '{}'::jsonb,
               now(), now())
            """)
    int insertCalendarInvite(@Param("id") long id, @Param("tenantId") long tenantId,
                             @Param("requestedBy") long requestedBy, @Param("title") String title,
                             @Param("summary") String summary, @Param("payload") String payload,
                             @Param("expiresAt") OffsetDateTime expiresAt);

    /** 日程取消：关闭该日程所有待回复邀请 */
    @Update("""
            UPDATE confirmation
               SET status = 'CANCELLED', version = version + 1, updated_at = now()
             WHERE tenant_id = #{tenantId}
               AND confirmation_type = 'CALENDAR_INVITE'
               AND status = 'PENDING'
               AND payload->>'scheduleId' = #{scheduleId}
            """)
    int cancelPendingCalendarInvites(@Param("tenantId") long tenantId, @Param("scheduleId") String scheduleId);

    /** 日程改期/移除参会人：关闭不再在参会人列表中的待回复邀请 */
    @Update("""
            <script>
            UPDATE confirmation
               SET status = 'CANCELLED', version = version + 1, updated_at = now()
             WHERE tenant_id = #{tenantId}
               AND confirmation_type = 'CALENDAR_INVITE'
               AND status = 'PENDING'
               AND payload->>'scheduleId' = #{scheduleId}
               <if test="keepUserIds != null and keepUserIds.size() > 0">
                 AND requested_by NOT IN
                 <foreach collection="keepUserIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
               </if>
            </script>
            """)
    int cancelPendingCalendarInvitesExcept(@Param("tenantId") long tenantId,
                                           @Param("scheduleId") String scheduleId,
                                           @Param("keepUserIds") List<Long> keepUserIds);

    /** 同一文档已有待确认的删除单时复用（含批量删除单），避免重复创建 */
    @Select("""
            SELECT id, expires_at FROM confirmation
            WHERE tenant_id = #{tenantId}
              AND confirmation_type = 'DOCUMENT_DELETE'
              AND status = 'PENDING'
              AND requested_by = #{requestedBy}
              AND expires_at > now()
              AND (
                payload->>'documentId' = #{documentId}
                OR EXISTS (
                  SELECT 1 FROM jsonb_array_elements_text(COALESCE(payload->'documentIds', '[]'::jsonb)) AS doc(id)
                  WHERE doc.id = #{documentId}
                )
              )
            ORDER BY created_at DESC
            LIMIT 1
            """)
    PendingConfirmation selectPending(@Param("tenantId") long tenantId,
                                      @Param("requestedBy") long requestedBy,
                                      @Param("documentId") String documentId);

    /** 当前用户所有待确认的删除单（用于我的文档列表回显「删除确认中」标记） */
    @Select("""
            SELECT id, payload::text AS payload FROM confirmation
            WHERE tenant_id = #{tenantId}
              AND confirmation_type = 'DOCUMENT_DELETE'
              AND status = 'PENDING'
              AND requested_by = #{requestedBy}
              AND expires_at > now()
            """)
    List<PendingDocumentDelete> selectPendingDocumentDeletes(@Param("tenantId") long tenantId,
                                                             @Param("requestedBy") long requestedBy);

    class PendingDocumentDelete {
        private Long id;
        private String payload;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getPayload() { return payload; }
        public void setPayload(String payload) { this.payload = payload; }
    }

    class PendingConfirmation {
        private Long id;
        private OffsetDateTime expiresAt;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public OffsetDateTime getExpiresAt() { return expiresAt; }
        public void setExpiresAt(OffsetDateTime expiresAt) { this.expiresAt = expiresAt; }
    }

    /** 任务中心手工任务生成的人工确认单（关联任务/步骤，审核通过后完成对应任务） */
    @Insert("""
            INSERT INTO confirmation
              (id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
               payload, risk_level, status, version, expires_at, decision, execution_result,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{confirmationType}, #{taskId}, #{stepId}, #{requestedBy}, #{title}, #{summary},
               CAST(#{payload} AS jsonb), #{riskLevel}, 'PENDING', 0, #{expiresAt}, '{}'::jsonb, '{}'::jsonb,
               now(), now())
            """)
    int insertTaskConfirmation(@Param("id") long id, @Param("tenantId") long tenantId,
                               @Param("confirmationType") String confirmationType,
                               @Param("taskId") long taskId, @Param("stepId") Long stepId,
                               @Param("requestedBy") long requestedBy, @Param("title") String title,
                               @Param("summary") String summary, @Param("payload") String payload,
                               @Param("riskLevel") String riskLevel, @Param("expiresAt") OffsetDateTime expiresAt);
}
