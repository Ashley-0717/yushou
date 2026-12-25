package com.yushou.api.modules.feishu.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yushou.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 16.2 JSON Schema 入参校验：A0402（必填/类型/枚举/未知参数）、A0403（范围/长度/数量）。 */
class FeishuToolSchemaValidatorTest {

    private FeishuToolSchemaValidator validator;
    private Map<String, FeishuToolDefinition> definitions;

    @BeforeEach
    void setUp() {
        validator = new FeishuToolSchemaValidator(new ObjectMapper());
        definitions = new LinkedHashMap<>();
        FeishuToolSchemas.definitions().forEach(d -> definitions.put(d.name(), d));
    }

    private FeishuToolDefinition def(String name) {
        return definitions.get(name);
    }

    private Map<String, Object> args(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    @Test
    void validWriteToolArgumentsPass() {
        assertThatCode(() -> validator.validate(def("feishu_im_send_text"),
                args("receiveIdType", "open_id", "receiveId", "ou_1", "text", "hello",
                        "idempotencyKey", "idem-000001"))).doesNotThrowAnyException();
    }

    @Test
    void missingRequiredParameterMapsToA0402() {
        assertThatThrownBy(() -> validator.validate(def("feishu_im_send_text"),
                args("receiveIdType", "open_id")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void blankIdempotencyKeyIsRejectedAsA0402() {
        assertThatThrownBy(() -> validator.validate(def("feishu_im_send_text"),
                args("receiveIdType", "open_id", "receiveId", "ou_1", "text", "hi",
                        "idempotencyKey", "   ")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void wrongTypeAndInvalidEnumMapToA0402() {
        assertThatThrownBy(() -> validator.validate(def("feishu_im_send_text"),
                args("receiveIdType", "email", "receiveId", "ou_1", "text", "hi",
                        "idempotencyKey", "idem-000001")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
        assertThatThrownBy(() -> validator.validate(def("feishu_im_send_text"),
                args("receiveIdType", "open_id", "receiveId", 123, "text", "hi",
                        "idempotencyKey", "idem-000001")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void unknownParameterMapsToA0402() {
        assertThatThrownBy(() -> validator.validate(def("feishu_contact_search_user"),
                args("query", "张三", "tenantId", 100L)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0402"));
    }

    @Test
    void outOfRangeMapsToA0403() {
        assertThatThrownBy(() -> validator.validate(def("feishu_calendar_list_freebusy"),
                args("userIds", java.util.stream.IntStream.range(0, 21).mapToObj(String::valueOf).toList(),
                        "startTime", "2026-12-25T09:00:00+08:00", "endTime", "2026-12-25T10:00:00+08:00")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0403"));
        assertThatThrownBy(() -> validator.validate(def("feishu_contact_list_department_users"),
                args("deptId", "d1", "pageSize", 100)))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0403"));
    }

    @Test
    void tokenOrUrlToolsRequireExactlyOneProperty() {
        assertThatCode(() -> validator.validate(def("feishu_docs_get_content"),
                args("docUrl", "https://feishu.cn/docx/doc123"))).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(def("feishu_docs_get_content"), Map.of()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0403"));
        assertThatThrownBy(() -> validator.validate(def("feishu_docs_get_content"),
                args("docToken", "doc123", "docUrl", "https://feishu.cn/docx/doc123")))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode()).isEqualTo("A0403"));
    }

    @Test
    void allSchemasAreValidJson() {
        assertThat(FeishuToolSchemas.definitions()).hasSize(14);
        for (FeishuToolDefinition definition : FeishuToolSchemas.definitions()) {
            assertThatCode(() -> new ObjectMapper().readTree(definition.inputSchema()))
                    .as(definition.name()).doesNotThrowAnyException();
            if (definition.isWrite() && definition.enabled()) {
                assertThat(definition.inputSchema()).as(definition.name()).contains("idempotencyKey");
            }
        }
        assertThat(FeishuToolSchemas.definitions().stream().filter(FeishuToolDefinition::enabled).toList())
                .hasSize(11);
        assertThat(def("feishu_calendar_list_freebusy").retryable()).isTrue();
        assertThat(def("feishu_calendar_create_event").retryable()).isFalse();
        assertThat(def("feishu_calendar_create_event").defaultTimeoutMs()).isEqualTo(10_000L);
    }
}
