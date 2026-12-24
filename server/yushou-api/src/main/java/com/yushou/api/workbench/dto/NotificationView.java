package com.yushou.api.workbench.dto;

import java.util.List;

/**
 * 通知消息视图（接口文档 3.5 Notification）。
 */
public record NotificationView(
        String notificationId,
        String messageType,
        String title,
        String content,
        String bizType,
        String bizId,
        String readStatus,
        List<String> channels,
        String createdAt,
        String readAt) {
}
