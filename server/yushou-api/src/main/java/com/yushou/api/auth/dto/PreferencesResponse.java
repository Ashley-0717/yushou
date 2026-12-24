package com.yushou.api.auth.dto;

import java.util.Map;

/**
 * 5.6 / 5.7 个人偏好响应 data。
 */
public record PreferencesResponse(
        String language,
        String timeZone,
        NotificationChannels notificationChannels,
        QuietHours quietHours,
        Map<String, String> defaultTemplateIds) {

    public record NotificationChannels(boolean inApp, boolean feishuIm, boolean email) {
    }

    public record QuietHours(boolean enabled, String start, String end) {
    }
}
