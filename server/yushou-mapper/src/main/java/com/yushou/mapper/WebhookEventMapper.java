package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.WebhookEvent;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.springframework.stereotype.Component;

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
}
