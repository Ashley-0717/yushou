package com.yushou.api.llm.service.impl;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 按模型维度的轻量熔断器。
 * 连续失败达到阈值后，在冷却期内直接跳过该模型；冷却期结束后的首次失败会立即重新打开，成功则清零。
 */
final class QwenCircuitBreaker {

    private final int failureThreshold;
    private final long openMillis;
    private final ConcurrentHashMap<String, State> states = new ConcurrentHashMap<>();

    QwenCircuitBreaker(int failureThreshold, long openMillis) {
        this.failureThreshold = failureThreshold;
        this.openMillis = openMillis;
    }

    boolean isEnabled() {
        return failureThreshold > 0 && openMillis > 0;
    }

    boolean isOpen(String model) {
        if (!isEnabled()) {
            return false;
        }
        State state = states.get(model);
        if (state == null) {
            return false;
        }
        synchronized (state) {
            return state.openUntilMs > System.currentTimeMillis();
        }
    }

    void recordSuccess(String model) {
        if (isEnabled()) {
            states.remove(model);
        }
    }

    /**
     * 记录一次失败，返回本次是否触发（或继续保持）熔断打开。
     */
    boolean recordFailure(String model) {
        if (!isEnabled()) {
            return false;
        }
        State state = states.computeIfAbsent(model, key -> new State());
        synchronized (state) {
            long now = System.currentTimeMillis();
            if (state.openUntilMs > 0 && now >= state.openUntilMs) {
                // 冷却期结束后的试探请求失败：立即重新打开，避免半开状态反复打满下游
                state.openUntilMs = now + openMillis;
                state.failures = 0;
                return true;
            }
            state.failures++;
            if (state.failures >= failureThreshold) {
                state.failures = 0;
                state.openUntilMs = now + openMillis;
                return true;
            }
            return false;
        }
    }

    private static final class State {
        private int failures;
        private long openUntilMs;
    }
}
