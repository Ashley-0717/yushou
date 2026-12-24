package com.yushou.api.auth.dto;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 5.7 更新个人偏好请求体（字段未传=不修改；显式传 null 由 presence 标记识别后按字段规则处理）。
 * 这里用 JsonNode 承载嵌套对象，便于对 notificationChannels / quietHours / defaultTemplateIds 做精细校验。
 */
public class UpdatePreferencesRequest {

    private String language;
    private boolean languagePresent;
    private String timeZone;
    private boolean timeZonePresent;
    private JsonNode notificationChannels;
    private boolean notificationChannelsPresent;
    private JsonNode quietHours;
    private boolean quietHoursPresent;
    private JsonNode defaultTemplateIds;
    private boolean defaultTemplateIdsPresent;

    public String getLanguage() { return language; }
    public void setLanguage(String language) { this.language = language; this.languagePresent = true; }
    public boolean isLanguagePresent() { return languagePresent; }
    public String getTimeZone() { return timeZone; }
    public void setTimeZone(String timeZone) { this.timeZone = timeZone; this.timeZonePresent = true; }
    public boolean isTimeZonePresent() { return timeZonePresent; }
    public JsonNode getNotificationChannels() { return notificationChannels; }
    public void setNotificationChannels(JsonNode notificationChannels) { this.notificationChannels = notificationChannels; this.notificationChannelsPresent = true; }
    public boolean isNotificationChannelsPresent() { return notificationChannelsPresent; }
    public JsonNode getQuietHours() { return quietHours; }
    public void setQuietHours(JsonNode quietHours) { this.quietHours = quietHours; this.quietHoursPresent = true; }
    public boolean isQuietHoursPresent() { return quietHoursPresent; }
    public JsonNode getDefaultTemplateIds() { return defaultTemplateIds; }
    public void setDefaultTemplateIds(JsonNode defaultTemplateIds) { this.defaultTemplateIds = defaultTemplateIds; this.defaultTemplateIdsPresent = true; }
    public boolean isDefaultTemplateIdsPresent() { return defaultTemplateIdsPresent; }
}
