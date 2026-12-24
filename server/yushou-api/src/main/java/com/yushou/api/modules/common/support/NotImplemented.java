package com.yushou.api.modules.common.support;

import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;

/**
 * Step 1 契约骨架专用：尚未落库实现的接口统一抛出“未实现”业务异常（B0201，HTTP 503）。
 *
 * <p>严禁用返回假数据/假成功代替；Step 3~5 逐步替换为真实实现后，调用点应全部删除。</p>
 */
public final class NotImplemented {

    private NotImplemented() {
    }

    /**
     * @param endpoint 形如 "10.1 POST /api/meetings" 的接口标识，便于测试与日志定位
     */
    public static BizException of(String endpoint) {
        return BizException.of(ErrorCode.DEGRADED, "not implemented yet: " + endpoint);
    }
}
