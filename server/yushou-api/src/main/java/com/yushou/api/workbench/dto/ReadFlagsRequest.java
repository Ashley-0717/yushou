package com.yushou.api.workbench.dto;

import java.util.List;

/**
 * 6.4 更新通知阅读状态请求体。
 */
public record ReadFlagsRequest(
        String readStatus,
        List<String> notificationIds,
        Boolean markAll) {
}
