package com.yushou.api.document.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;

/**
 * 8.4 删除文档确认单读写（confirmation 表，confirmation_type=DOCUMENT_DELETE）。
 */
public interface DocumentConfirmationMapper {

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

    /** 同一文档已有待确认的删除单时复用，避免重复创建 */
    @Select("""
            SELECT id, expires_at FROM confirmation
            WHERE tenant_id = #{tenantId}
              AND confirmation_type = 'DOCUMENT_DELETE'
              AND status = 'PENDING'
              AND requested_by = #{requestedBy}
              AND payload->>'documentId' = #{documentId}
              AND expires_at > now()
            ORDER BY created_at DESC
            LIMIT 1
            """)
    PendingConfirmation selectPending(@Param("tenantId") long tenantId,
                                      @Param("requestedBy") long requestedBy,
                                      @Param("documentId") String documentId);

    class PendingConfirmation {
        private Long id;
        private OffsetDateTime expiresAt;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public OffsetDateTime getExpiresAt() { return expiresAt; }
        public void setExpiresAt(OffsetDateTime expiresAt) { this.expiresAt = expiresAt; }
    }
}
