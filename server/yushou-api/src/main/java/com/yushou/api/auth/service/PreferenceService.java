package com.yushou.api.auth.service;

import com.yushou.api.auth.dto.PreferencesResponse;
import com.yushou.api.auth.dto.UpdatePreferencesRequest;

/**
 * 第五章 5.6/5.7 个人偏好：数据落在 app_user 的 language / time_zone /
 * notification_channels / quiet_hours / default_template_ids 列。
 */
public interface PreferenceService {

    /** 5.6 查询个人偏好 */
    PreferencesResponse get();

    /** 5.7 更新个人偏好：未传字段保持原值，返回更新后的完整偏好 */
    PreferencesResponse update(UpdatePreferencesRequest request);
}
