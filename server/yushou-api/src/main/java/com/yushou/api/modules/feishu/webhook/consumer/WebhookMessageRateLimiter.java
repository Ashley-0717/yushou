package com.yushou.api.modules.feishu.webhook.consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * 16.1 机器人消息频控（按用户 + 会话，固定 1 分钟窗口，Redis 计数）。
 *
 * <p>键 {@code yushou:webhook:ratelimit:{tenantId}:{userId}:{chatId}:{epochMinute}}，首次计数设置 90 秒过期；
 * 超过阈值返回 false。Redis 不可用时放行（不阻断正常消息投递）。</p>
 */
@Component
public class WebhookMessageRateLimiter {

    private static final Logger log = LoggerFactory.getLogger(WebhookMessageRateLimiter.class);
    private static final String KEY_PREFIX = "yushou:webhook:ratelimit:";

    private final StringRedisTemplate redisTemplate;
    private final int limitPerMinute;

    public WebhookMessageRateLimiter(StringRedisTemplate redisTemplate,
                                     @Value("${yushou.feishu.message-rate-limit-per-minute:20}") int limitPerMinute) {
        this.redisTemplate = redisTemplate;
        this.limitPerMinute = limitPerMinute;
    }

    /**
     * 尝试占用一次配额。
     *
     * @return true=允许处理；false=超过每分钟阈值
     */
    public boolean tryAcquire(String tenantId, String userId, String chatId) {
        if (limitPerMinute <= 0) {
            return true;
        }
        long minute = Instant.now().getEpochSecond() / 60;
        String key = KEY_PREFIX + tenantId + ":" + userId + ":" + chatId + ":" + minute;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1L) {
                redisTemplate.expire(key, Duration.ofSeconds(90));
            }
            return count == null || count <= limitPerMinute;
        } catch (RuntimeException e) {
            log.warn("webhook rate limiter unavailable, allow message: {}", e.getClass().getSimpleName());
            return true;
        }
    }
}
