package com.yushou.api.modules.feishu.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.api.ErrorCode;
import com.yushou.common.exception.BizException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 16.2 工具入参 JSON Schema 校验：格式/类型/必填/枚举 → A0402；范围/长度/数量 → A0403。
 *
 * <p>支持子集：type(object/string/integer/number/boolean/array)、required、properties、
 * additionalProperties=false、enum、minLength/maxLength、minItems/maxItems、items、minProperties/maxProperties、
 * minimum/maximum。写工具 {@code idempotencyKey} 由 required 保证，空串按缺失处理。</p>
 */
@Component
public class FeishuToolSchemaValidator {

    private final ObjectMapper objectMapper;

    public FeishuToolSchemaValidator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public void validate(FeishuToolDefinition definition, Map<String, Object> arguments) {
        Map<String, Object> values = arguments == null ? Map.of() : arguments;
        JsonNode schema;
        try {
            schema = objectMapper.readTree(definition.inputSchema());
        } catch (Exception e) {
            throw BizException.of(ErrorCode.INTERNAL_ERROR, "invalid tool input schema: " + definition.name());
        }
        JsonNode required = schema.path("required");
        if (required.isArray()) {
            for (JsonNode field : required) {
                Object value = values.get(field.asText());
                if (value == null || (value instanceof String s && !StringUtils.hasText(s))) {
                    throw BizException.of(ErrorCode.PARAM_INVALID,
                            "parameter " + field.asText() + " is required");
                }
            }
        }
        int minProperties = schema.path("minProperties").asInt(0);
        int maxProperties = schema.path("maxProperties").asInt(Integer.MAX_VALUE);
        if (values.size() < minProperties || values.size() > maxProperties) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "parameter count out of range for " + definition.name());
        }
        JsonNode properties = schema.path("properties");
        boolean rejectUnknown = !schema.path("additionalProperties").asBoolean(true);
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            JsonNode rule = properties.path(key);
            if (rule.isMissingNode()) {
                if (rejectUnknown) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "unknown parameter: " + key);
                }
                continue;
            }
            checkType(key, value, rule.path("type").asText(""));
            JsonNode enumNode = rule.path("enum");
            if (enumNode.isArray()) {
                boolean matched = false;
                for (JsonNode allowed : enumNode) {
                    if (allowed.asText().equals(String.valueOf(value))) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " has invalid value");
                }
            }
            if (value instanceof String s) {
                checkBounds(key, s.length(),
                        rule.path("minLength").asDouble(Double.NaN),
                        rule.path("maxLength").asDouble(Double.NaN), "length");
            } else if (value instanceof Number n) {
                checkBounds(key, n.doubleValue(), rule.path("minimum").asDouble(Double.NaN),
                        rule.path("maximum").asDouble(Double.NaN), "value");
            } else if (value instanceof java.util.Collection<?> c) {
                checkBounds(key, c.size(),
                        rule.path("minItems").asDouble(Double.NaN),
                        rule.path("maxItems").asDouble(Double.NaN), "items");
                JsonNode itemRule = rule.path("items");
                if (itemRule.isObject()) {
                    String itemType = itemRule.path("type").asText("");
                    int index = 0;
                    for (Object item : c) {
                        checkType(key + "[" + index++ + "]", item, itemType);
                    }
                }
            }
        }
    }

    private void checkType(String key, Object value, String type) {
        if (type.isEmpty()) {
            return;
        }
        boolean ok = switch (type) {
            case "string" -> value instanceof String;
            case "integer" -> value instanceof Integer || value instanceof Long
                    || value instanceof Short || value instanceof java.math.BigInteger;
            case "number" -> value instanceof Number;
            case "boolean" -> value instanceof Boolean;
            case "array" -> value instanceof java.util.Collection<?>;
            case "object" -> value instanceof Map<?, ?>;
            default -> true;
        };
        if (!ok) {
            throw BizException.of(ErrorCode.PARAM_INVALID, "parameter " + key + " must be " + type);
        }
    }

    private void checkBounds(String key, double actual, double min, double max, String label) {
        if (!Double.isNaN(min) && actual < min) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "parameter " + key + " " + label + " below minimum");
        }
        if (!Double.isNaN(max) && actual > max) {
            throw BizException.of(ErrorCode.PARAM_OUT_OF_RANGE,
                    "parameter " + key + " " + label + " above maximum");
        }
    }
}
