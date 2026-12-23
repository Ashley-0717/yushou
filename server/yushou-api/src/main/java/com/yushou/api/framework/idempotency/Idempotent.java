package com.yushou.api.framework.idempotency;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 写接口幂等保护（接口设计文档 2.2 / 2.3 / 2.14）。
 *
 * <p>标注在返回 {@code ApiResponse} 的 Controller 方法上：</p>
 * <ul>
 *   <li>要求请求头 Idempotency-Key（16~64 位字母/数字/_/-），缺失 A0401，格式非法 A0402；</li>
 *   <li>同一用户 + 方法 + 路径 + key 的首次成功响应缓存到 Redis（默认 24 小时）；</li>
 *   <li>重复提交返回首次响应并带响应头 Idempotency-Replayed: true；同 key 不同请求体返回 A0429；</li>
 *   <li>首次请求处理中收到重复请求返回 A0429；业务异常不缓存，可修正后重试。</li>
 * </ul>
 *
 * <p>不适用于：GET、SSE、Webhook（外部回调按事件 ID 幂等由 B3 处理）。</p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    /** 成功响应快照保留时长（秒），默认 24 小时。 */
    int ttlSeconds() default 86400;

    /** 同一幂等键处理中互斥锁时长（秒），防止并发双写。 */
    int lockSeconds() default 60;
}
