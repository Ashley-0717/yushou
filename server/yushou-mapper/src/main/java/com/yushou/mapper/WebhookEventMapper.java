package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.WebhookEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;

/**
 * 第十六章 16.1 飞书回调接入层：webhook_event 表访问。
 *
 * <p>事件幂等以表上的唯一约束 {@code uk_webhook_event(event_id)} 为事实来源，
 * 入队判重使用 {@link #insertIgnoreDuplicate(WebhookEvent)}（{@code ON CONFLICT DO NOTHING}，
 * 返回 1=首次写入，0=重复事件），不依赖 Redis 去重键。</p>
 */
@Mapper
@Component("b3WebhookEventMapper")
public interface WebhookEventMapper extends BaseMapper<WebhookEvent> {

    /**
     * 写入 RECEIVED 状态的 webhook_event；event_id 已存在时忽略并返回 0（不抛唯一键异常）。
     *
     * <p>id 由调用方按雪花算法预先生成（实体 {@code @TableId(ASSIGN_ID)}），
     * payload 以文本参数传入后由 PostgreSQL 转为 jsonb（避免 varchar→jsonb 的隐式转换失败）。</p>
     */
    @Insert("""
            INSERT INTO webhook_event
                (id, event_id, tenant_id, event_type, payload, status, retry_count, error_message, received_at)
            VALUES
                (#{id}, #{eventId}, #{tenantId}, #{eventType}, CAST(#{payload} AS jsonb), #{status},
                 #{retryCount}, #{errorMessage}, #{receivedAt})
            ON CONFLICT (event_id) DO NOTHING
            """)
    int insertIgnoreDuplicate(WebhookEvent event);

    /**
     * 6.4 消费开始：置 PROCESSING 并清空上次错误；仅允许 RECEIVED / FAILED（重试）/ PROCESSING（崩溃恢复）进入。
     */
    @Update("""
            UPDATE webhook_event
            SET status = 'PROCESSING',
                error_message = ''
            WHERE id = #{id}
              AND status IN ('RECEIVED', 'FAILED', 'PROCESSING')
            """)
    int markProcessing(@Param("id") long id);

    /**
     * 6.4 消费完成：写入终态 PROCESSED / IGNORED、解析出的租户（可空则保留原值）与处理时间。
     */
    @Update("""
            UPDATE webhook_event
            SET status = #{status},
                tenant_id = COALESCE(#{tenantId}, tenant_id),
                error_message = #{errorMessage},
                processed_at = #{processedAt}
            WHERE id = #{id}
            """)
    int markFinished(@Param("id") long id,
                     @Param("tenantId") Long tenantId,
                     @Param("status") String status,
                     @Param("errorMessage") String errorMessage,
                     @Param("processedAt") OffsetDateTime processedAt);

    /**
     * 6.4 消费失败：递增重试次数并记录错误摘要；processedAt 为空表示可重试（保留 processed_at），
     * 非空表示重试耗尽已进入死信终态。
     */
    @Update("""
            UPDATE webhook_event
            SET status = 'FAILED',
                retry_count = #{retryCount},
                error_message = #{errorMessage},
                processed_at = COALESCE(#{processedAt}, processed_at)
            WHERE id = #{id}
            """)
    int markFailed(@Param("id") long id,
                   @Param("retryCount") int retryCount,
                   @Param("errorMessage") String errorMessage,
                   @Param("processedAt") OffsetDateTime processedAt);
}
