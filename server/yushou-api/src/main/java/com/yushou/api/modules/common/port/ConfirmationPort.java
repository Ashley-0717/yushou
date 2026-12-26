package com.yushou.api.modules.common.port;

import com.yushou.model.enums.ConfirmationConfirmationType;
import com.yushou.model.enums.ConfirmationRiskLevel;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 确认服务（M2，13.9~13.11）端口：10.11 分发纪要、11.3/11.6/11.7 日程变更、12.11 待办同步
 * 均通过它创建待确认单，接口返回 202，不直接执行外部写操作。
 */
public interface ConfirmationPort {

    /** 创建待确认项（初始 status=PENDING，version=0）。 */
    CreatedConfirmation create(CreateConfirmationCommand command);

    /**
     * 查找同一业务对象尚未结束（PENDING/EXECUTING 且未过期）的待确认项，用于重复提交时复用，
     * 避免不同幂等键对同一业务对象重复创建确认单。
     *
     * @param payloadField payload 中的业务键字段名（如 {@code draftId}）
     * @param payloadValue 业务键值（按文本比较）
     * @return 命中的既有确认单；无则 {@link Optional#empty()}
     */
    default Optional<ExistingConfirmation> findActive(String tenantId, ConfirmationConfirmationType confirmationType,
                                                      String requestedBy, String payloadField, String payloadValue) {
        return Optional.empty();
    }

    /**
     * @param requestedBy    发起人 userId
     * @param editableFields 确认单中允许用户 MODIFY 的字段路径集合（越权修改只读字段须返回 A0402）
     * @param payload        待执行的结构化内容（JSONB）
     * @param expiresAt      过期时间（默认 24h，具体由调用方按类型计算）
     */
    record CreateConfirmationCommand(String tenantId, String requestedBy,
                                     ConfirmationConfirmationType confirmationType,
                                     String title, String summary, ConfirmationRiskLevel riskLevel,
                                     Map<String, Object> payload, Set<String> editableFields,
                                     OffsetDateTime expiresAt, String taskId, String stepId) {
    }

    record CreatedConfirmation(String confirmationId, String status, OffsetDateTime expiresAt) {
    }

    /** 既有待确认项摘要（复用时直接作为 202 响应返回）。 */
    record ExistingConfirmation(String confirmationId, String status, OffsetDateTime expiresAt) {
    }
}
