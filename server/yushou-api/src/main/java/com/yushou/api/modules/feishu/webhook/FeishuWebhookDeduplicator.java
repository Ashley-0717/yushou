package com.yushou.api.modules.feishu.webhook;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Duration;

/**
 * 16.1 飞书回调事件去重缓存（Redis 24 小时，键前缀 {@code yushou:webhook:dedup:}）。
 *
 * <p>仅作加速层：事实来源是 {@code webhook_event.uk_webhook_event(event_id)}；
 * Redis 不可用时降级为不拦截，由数据库唯一约束兜底。写入成功后才标记（{@link #markHandled(String)}），
 * 避免落库失败时误把后续重试判为重复。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FeishuWebhookDeduplicator {

    /** Redis 去重键前缀。 */
    public static final String KEY_PREFIX = "yushou:webhook:dedup:";

    /** 去重窗口：24 小时（文档 2.12）。 */
    public static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;

    /** 是否已在 24 小时去重窗口内处理过该 event_id；Redis 异常时返回 false（交给表唯一索引判定）。 */
    public boolean isDuplicate(String eventId) {
        if (!StringUtils.hasText(eventId)) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + eventId));
        } catch (RuntimeException e) {
            log.warn("webhook redis dedup check failed, fallback to db: eventId={}, error={}",
                    eventId, e.getClass().getSimpleName());
            return false;
        }
    }

    /** 落库受理后写入 24 小时去重标记；Redis 异常只记 WARN，不影响主流程应答。 */
    public void markHandled(String eventId) {
        if (!StringUtils.hasText(eventId)) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + eventId, "1", DEDUP_TTL);
        } catch (RuntimeException e) {
            log.warn("webhook redis dedup mark failed: eventId={}, error={}",
                    eventId, e.getClass().getSimpleName());
        }
    }
}
