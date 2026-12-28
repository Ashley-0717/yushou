package com.yushou.api.auth.support;

import java.time.Duration;
import java.util.UUID;

/**
 * 5.5 二次验证「飞书弹窗授权」流程的 Redis state 约定。
 *
 * <p>与登录流程的 {@code feishu:oauth:state:} 分开存放，避免两条流程的 state 互相串用；
 * state 一次性消费（回调里 getAndDelete），value 编码为 {@code tenantId:userId}。</p>
 */
public final class ReauthFlow {

    public static final String STATE_PREFIX = "feishu:reauth:state:";
    public static final Duration STATE_TTL = Duration.ofMinutes(5);
    /** 二次验证 state 标记前缀：与登录 state（纯 UUID）区分，回调里即使 state 已过期也能识别为二次验证流程 */
    public static final String STATE_MARK = "reauth-";

    private ReauthFlow() {
    }

    /** 生成带二次验证标记的一次性 state。 */
    public static String newState() {
        return STATE_MARK + UUID.randomUUID().toString().replace("-", "");
    }

    /** state 是否属于二次验证流程（按标记前缀判断，不依赖 Redis 记录是否仍在）。 */
    public static boolean isReauthState(String state) {
        return state != null && state.startsWith(STATE_MARK);
    }

    public static String encode(long tenantId, long userId) {
        return tenantId + ":" + userId;
    }

    /** 解析 {@code tenantId:userId}；格式非法返回 null。 */
    public static long[] decode(String value) {
        if (value == null) {
            return null;
        }
        String[] parts = value.trim().split(":");
        if (parts.length != 2) {
            return null;
        }
        try {
            return new long[]{Long.parseLong(parts[0]), Long.parseLong(parts[1])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
