package com.yushou.api.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * JacksonConfig 全局时间格式契约：输出固定 yyyy-MM-dd HH:mm:ss，输入兼容空格分隔与 ISO T 分隔。
 */
class JacksonConfigTest {

    private final ObjectMapper mapper = buildMapper();

    private static ObjectMapper buildMapper() {
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        new JacksonConfig().yushouJacksonCustomizer().customize(builder);
        return builder.build();
    }

    @Test
    void deserializesContractFormatAndIsoFormatToSameLocalDateTime() throws Exception {
        LocalDateTime expected = LocalDateTime.of(2026, 12, 28, 10, 0, 0);

        assertThat(mapper.readValue("\"2026-12-28 10:00:00\"", LocalDateTime.class)).isEqualTo(expected);
        assertThat(mapper.readValue("\"2026-12-28T10:00:00\"", LocalDateTime.class)).isEqualTo(expected);
    }

    @Test
    void serializesLocalDateTimeInContractFormat() throws Exception {
        String json = mapper.writeValueAsString(LocalDateTime.of(2026, 12, 28, 10, 0, 0));

        assertThat(json).isEqualTo("\"2026-12-28 10:00:00\"");
    }

    @Test
    void rejectsTextThatMatchesNeitherInputFormat() {
        assertThatThrownBy(() -> mapper.readValue("\"2026/12/28 10:00\"", LocalDateTime.class))
                .isInstanceOf(InvalidFormatException.class);
        assertThatThrownBy(() -> mapper.readValue("\"2026-12-28T10:00\"", LocalDateTime.class))
                .isInstanceOf(InvalidFormatException.class);
    }
}
