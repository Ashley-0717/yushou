package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Confirmation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;

/**
 * B3 模块创建待确认项（13.9 确认单）的写入入口：B3 仅通过 {@code ConfirmationPort} 创建 PENDING 确认单，
 * 决策/执行仍由 B2 的 ConfirmationService / ConfirmationExecutionService 负责。
 */
@Mapper
public interface ConfirmationCommandMapper extends BaseMapper<Confirmation> {

    @Insert("""
            INSERT INTO confirmation
              (id, tenant_id, confirmation_type, task_id, step_id, requested_by, title, summary,
               payload, risk_level, status, version, expires_at, decision, execution_result,
               created_at, updated_at)
            VALUES
              (#{id}, #{tenantId}, #{confirmationType}, #{taskId,jdbcType=BIGINT}, #{stepId,jdbcType=BIGINT},
               #{requestedBy}, #{title}, #{summary}, CAST(#{payload} AS jsonb), #{riskLevel}, 'PENDING', 0,
               #{expiresAt}, '{}'::jsonb, '{}'::jsonb, now(), now())
            """)
    int insertPending(@Param("id") long id,
                      @Param("tenantId") long tenantId,
                      @Param("confirmationType") String confirmationType,
                      @Param("taskId") Long taskId,
                      @Param("stepId") Long stepId,
                      @Param("requestedBy") long requestedBy,
                      @Param("title") String title,
                      @Param("summary") String summary,
                      @Param("payload") String payload,
                      @Param("riskLevel") String riskLevel,
                      @Param("expiresAt") OffsetDateTime expiresAt);
}
