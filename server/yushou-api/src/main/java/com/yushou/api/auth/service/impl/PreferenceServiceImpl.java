package com.yushou.api.auth.service.impl;
import com.yushou.api.auth.service.PreferenceService;

import com.yushou.api.framework.auth.AuthContext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.api.auth.dto.PreferencesResponse;
import com.yushou.api.auth.dto.UpdatePreferencesRequest;
import com.yushou.common.api.ErrorCode;
import com.yushou.api.framework.auth.UserPrincipal;
import com.yushou.common.exception.BizException;
import com.yushou.model.entity.AppUser;
import com.yushou.mapper.AppUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 第五章 5.6/5.7 个人偏好：数据落在 app_user 的 language / time_zone /
 * notification_channels / quiet_hours / default_template_ids 列。
 */
@Service
public class PreferenceServiceImpl implements PreferenceService {

    private static final Set<String> LANGUAGES = Set.of("zh-CN", "en-US");
    private static final Set<String> CHANNEL_KEYS = Set.of("inApp", "feishuIm", "email");
    private static final Set<String> QUIET_KEYS = Set.of("enabled", "start", "end");
    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");
    private static final int MAX_TEMPLATE_KEYS = 20;

    private final AppUserMapper appUserMapper;
    private final ObjectMapper objectMapper;

    public PreferenceServiceImpl(AppUserMapper appUserMapper, ObjectMapper objectMapper) {
        this.appUserMapper = appUserMapper;
        this.objectMapper = objectMapper;
    }

    /** 5.6 查询个人偏好 */
    @Override
    public PreferencesResponse get() {
        long[] ids = currentIds();
        AppUser user = loadUser(ids[0], ids[1]);
        return toResponse(user);
    }

    /** 5.7 更新个人偏好：未传字段保持原值，返回更新后的完整偏好 */
    @Override
    public PreferencesResponse update(UpdatePreferencesRequest request) {
        long[] ids = currentIds();
        AppUser user = loadUser(ids[0], ids[1]);
        PreferencesResponse current = toResponse(user);

        String language = current.language();
        if (request.isLanguagePresent()) {
            String value = request.getLanguage();
            if (!StringUtils.hasText(value) || !LANGUAGES.contains(value.trim())) {
                throw new BizException(ErrorCode.PARAM_INVALID, "language must be zh-CN or en-US");
            }
            language = value.trim();
        }

        String timeZone = current.timeZone();
        if (request.isTimeZonePresent()) {
            String value = request.getTimeZone();
            if (!StringUtils.hasText(value)) {
                throw new BizException(ErrorCode.PARAM_INVALID, "timeZone must not be blank");
            }
            try {
                ZoneId.of(value.trim());
            } catch (DateTimeException e) {
                throw new BizException(ErrorCode.PARAM_INVALID, "timeZone must be a valid IANA zone");
            }
            timeZone = value.trim();
        }

        boolean inApp = current.notificationChannels().inApp();
        boolean feishuIm = current.notificationChannels().feishuIm();
        boolean email = current.notificationChannels().email();
        if (request.isNotificationChannelsPresent()) {
            JsonNode node = request.getNotificationChannels();
            if (node == null || !node.isObject()) {
                throw new BizException(ErrorCode.PARAM_INVALID, "notificationChannels must be an object");
            }
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (!CHANNEL_KEYS.contains(name)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "unknown notificationChannels field: " + name);
                }
                JsonNode value = node.get(name);
                if (value == null || !value.isBoolean()) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "notificationChannels." + name + " must be boolean");
                }
            }
            if (node.has("inApp")) {
                inApp = node.get("inApp").asBoolean();
            }
            if (node.has("feishuIm")) {
                feishuIm = node.get("feishuIm").asBoolean();
            }
            if (node.has("email")) {
                email = node.get("email").asBoolean();
            }
        }

        boolean quietEnabled = current.quietHours().enabled();
        String quietStart = current.quietHours().start();
        String quietEnd = current.quietHours().end();
        if (request.isQuietHoursPresent()) {
            JsonNode node = request.getQuietHours();
            if (node == null || !node.isObject()) {
                throw new BizException(ErrorCode.PARAM_INVALID, "quietHours must be an object");
            }
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (!QUIET_KEYS.contains(name)) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "unknown quietHours field: " + name);
                }
            }
            if (node.has("enabled")) {
                JsonNode value = node.get("enabled");
                if (!value.isBoolean()) {
                    throw new BizException(ErrorCode.PARAM_INVALID, "quietHours.enabled must be boolean");
                }
                quietEnabled = value.asBoolean();
            }
            if (node.has("start")) {
                quietStart = requireHhMm(node.get("start"), "quietHours.start");
            }
            if (node.has("end")) {
                quietEnd = requireHhMm(node.get("end"), "quietHours.end");
            }
        }

        Map<String, String> templates = current.defaultTemplateIds();
        if (request.isDefaultTemplateIdsPresent()) {
            JsonNode node = request.getDefaultTemplateIds();
            if (node == null || node.isNull()) {
                templates = Map.of();
            } else if (!node.isObject()) {
                throw new BizException(ErrorCode.PARAM_INVALID, "defaultTemplateIds must be an object");
            } else {
                if (node.size() > MAX_TEMPLATE_KEYS) {
                    throw new BizException(ErrorCode.PARAM_OUT_OF_RANGE, "defaultTemplateIds supports at most 20 keys");
                }
                Map<String, String> parsed = new LinkedHashMap<>();
                Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> e = fields.next();
                    if (!StringUtils.hasText(e.getKey())) {
                        throw new BizException(ErrorCode.PARAM_INVALID, "defaultTemplateIds key must not be blank");
                    }
                    JsonNode v = e.getValue();
                    if (v == null || !v.isTextual() || !StringUtils.hasText(v.asText())) {
                        throw new BizException(ErrorCode.PARAM_INVALID, "defaultTemplateIds values must be non-empty strings");
                    }
                    parsed.put(e.getKey().trim(), v.asText().trim());
                }
                templates = parsed;
            }
        }

        try {
            Map<String, Object> channelsMap = new LinkedHashMap<>();
            channelsMap.put("inApp", inApp);
            channelsMap.put("feishuIm", feishuIm);
            channelsMap.put("email", email);
            Map<String, Object> quietMap = new LinkedHashMap<>();
            quietMap.put("enabled", quietEnabled);
            quietMap.put("start", quietStart);
            quietMap.put("end", quietEnd);
            int updated = appUserMapper.updatePreferences(ids[0], ids[1], language, timeZone,
                    objectMapper.writeValueAsString(channelsMap),
                    objectMapper.writeValueAsString(quietMap),
                    objectMapper.writeValueAsString(templates));
            if (updated == 0) {
                throw new BizException(ErrorCode.NOT_FOUND, "user not found");
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "failed to persist preferences");
        }
        return new PreferencesResponse(language, timeZone,
                new PreferencesResponse.NotificationChannels(inApp, feishuIm, email),
                new PreferencesResponse.QuietHours(quietEnabled, quietStart, quietEnd),
                templates);
    }

    private String requireHhMm(JsonNode node, String field) {
        if (node == null || !node.isTextual() || !HH_MM.matcher(node.asText()).matches()) {
            throw new BizException(ErrorCode.PARAM_INVALID, field + " must be HH:mm");
        }
        return node.asText();
    }

    private PreferencesResponse toResponse(AppUser user) {
        JsonNode channels = readJson(user.getNotificationChannels());
        boolean inApp = booleanValue(channels, "inApp", true);
        boolean feishuIm = booleanValue(channels, "feishuIm", true);
        boolean email = booleanValue(channels, "email", false);

        JsonNode quiet = readJson(user.getQuietHours());
        boolean quietEnabled = booleanValue(quiet, "enabled", false);
        String quietStart = textValue(quiet, "start", "22:00");
        String quietEnd = textValue(quiet, "end", "08:00");

        Map<String, String> templates = new LinkedHashMap<>();
        JsonNode tpl = readJson(user.getDefaultTemplateIds());
        if (tpl != null && tpl.isObject()) {
            tpl.fields().forEachRemaining(e -> {
                if (e.getValue().isTextual()) {
                    templates.put(e.getKey(), e.getValue().asText());
                }
            });
        }
        String language = StringUtils.hasText(user.getLanguage()) ? user.getLanguage() : "zh-CN";
        String timeZone = StringUtils.hasText(user.getTimeZone()) ? user.getTimeZone() : "Asia/Shanghai";
        return new PreferencesResponse(language, timeZone,
                new PreferencesResponse.NotificationChannels(inApp, feishuIm, email),
                new PreferencesResponse.QuietHours(quietEnabled, quietStart, quietEnd),
                templates);
    }

    private AppUser loadUser(long tenantId, long userId) {
        AppUser user = appUserMapper.selectOne(new LambdaQueryWrapper<AppUser>()
                .eq(AppUser::getId, userId)
                .eq(AppUser::getTenantId, tenantId)
                .isNull(AppUser::getDeletedAt)
                .last("LIMIT 1"));
        if (user == null) {
            throw new BizException(ErrorCode.SESSION_EXPIRED, "current user not found");
        }
        return user;
    }

    private long[] currentIds() {
        UserPrincipal user = AuthContext.get();
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHENTICATED);
        }
        try {
            return new long[]{Long.parseLong(user.tenantId()), Long.parseLong(user.userId())};
        } catch (Exception e) {
            throw new BizException(ErrorCode.INVALID_TOKEN, "invalid principal");
        }
    }

    private JsonNode readJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean booleanValue(JsonNode node, String field, boolean defaultValue) {
        if (node == null || !node.isObject() || !node.has(field)) {
            return defaultValue;
        }
        JsonNode value = node.get(field);
        return value.isBoolean() ? value.asBoolean() : defaultValue;
    }

    private String textValue(JsonNode node, String field, String defaultValue) {
        if (node == null || !node.isObject() || !node.has(field)) {
            return defaultValue;
        }
        JsonNode value = node.get(field);
        return value.isTextual() ? value.asText() : defaultValue;
    }
}
