package com.yushou.api.framework.idempotency;

import java.time.Duration;

/**
 * 幂等存储 SPI（默认实现为 Redis；单测可替换内存实现）。
 */
public interface IdempotencyStore {

    String get(String key);

    void put(String key, String value, Duration ttl);

    /** 尝试获取互斥锁；成功返回 true。 */
    boolean tryLock(String lockKey, Duration ttl);

    void unlock(String lockKey);
}
