package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.Confirmation;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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

    /**
     * 同一业务对象（payload 指定字段等于指定值）尚未结束的待确认项：PENDING/EXECUTING 且未过期。
     * 用于 11.3 等提交接口在幂等键不同时复用既有确认单，避免重复创建。
     */
    @Select("""
            SELECT id, status, expires_at
            FROM confirmation
            WHERE tenant_id = #{tenantId}
              AND confirmation_type = #{confirmationType}
              AND requested_by = #{requestedBy}
              AND status IN ('PENDING', 'EXECUTING')
              AND expires_at > #{now}
              AND payload ->> CAST(#{payloadField} AS text) = CAST(#{payloadValue} AS text)
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """)
    Confirmation selectActiveByPayloadField(@Param("tenantId") long tenantId,
                                            @Param("confirmationType") String confirmationType,
                                            @Param("requestedBy") long requestedBy,
                                            @Param("payloadField") String payloadField,
                                            @Param("payloadValue") String payloadValue,
                                            @Param("now") OffsetDateTime now);
}
