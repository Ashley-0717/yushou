package com.yushou.api.admin.support;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 实体中 jsonb / 逗号分隔数组字段与接口对象之间的轻量转换。 */
@Slf4j
public final class AdminJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AdminJson() {
    }

    public static List<String> stringList(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<String> v = MAPPER.readValue(json, new TypeReference<List<String>>() {
            });
            return v == null ? new ArrayList<>() : v;
        } catch (Exception e) {
            log.debug("invalid string json array: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    public static List<Map<String, Object>> objectList(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<Map<String, Object>> v = MAPPER.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
            return v == null ? new ArrayList<>() : v;
        } catch (Exception e) {
            log.debug("invalid object json array: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    public static Map<String, String> stringMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, String> v = MAPPER.readValue(json, new TypeReference<Map<String, String>>() {
            });
            return v == null ? new LinkedHashMap<>() : v;
        } catch (Exception e) {
            log.debug("invalid string json object: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    public static Map<String, Object> objectMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> v = MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
            });
            return v == null ? new LinkedHashMap<>() : v;
        } catch (Exception e) {
            log.debug("invalid json object: {}", e.getMessage());
            return new LinkedHashMap<>();
        }
    }

    public static String stringify(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            log.debug("json serialize failed: {}", e.getMessage());
            return null;
        }
    }
}
