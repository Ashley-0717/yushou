package com.yushou.api.config;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.TimeZone;

/**
 * 全局 Jackson 约定（接口设计文档 2.7）：
 * <ul>
 *   <li>日期时间统一 yyyy-MM-dd HH:mm:ss（按 UTC 理解与传输）；日期 yyyy-MM-dd；</li>
 *   <li>默认时区 GMT/UTC，禁止按服务器本地时区解析；</li>
 *   <li>反序列化忽略未知字段，便于接口向后兼容。</li>
 * </ul>
 *
 * <p>Long 型雪花 ID 请在字段上使用 {@code @JsonSerialize(using = ToStringSerializer.class)}
 * 或统一在实体转 VO 时转 String，避免前端 Number 精度丢失。</p>
 */
@Configuration
public class JacksonConfig {

    public static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** ISO 本地时间（T 分隔）；仅用于反序列化向后兼容，序列化仍输出契约格式。 */
    public static final DateTimeFormatter DATE_TIME_ISO_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    public static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final List<DateTimeFormatter> DATE_TIME_INPUT_FORMATTERS =
            List.of(DATE_TIME_FORMATTER, DATE_TIME_ISO_FORMATTER);

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer yushouJacksonCustomizer() {
        return builder -> {
            builder.timeZone(TimeZone.getTimeZone("UTC"));
            builder.simpleDateFormat("yyyy-MM-dd HH:mm:ss");
            builder.serializers(
                    new LocalDateTimeSerializer(DATE_TIME_FORMATTER),
                    new LocalDateSerializer(DATE_FORMATTER));
            builder.deserializers(
                    new FlexibleLocalDateTimeDeserializer(),
                    new LocalDateDeserializer(DATE_FORMATTER));
            builder.featuresToDisable(
                    SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        };
    }

    /**
     * 反序列化兼容 {@code yyyy-MM-dd HH:mm:ss}（接口契约）与 {@code yyyy-MM-dd'T'HH:mm:ss}（ISO 时间），
     * 避免浏览器 datetime-local 等 ISO 时间输入被误判为非法 JSON。
     */
    private static final class FlexibleLocalDateTimeDeserializer extends JsonDeserializer<LocalDateTime> {

        @Override
        public Class<?> handledType() {
            return LocalDateTime.class;
        }

        @Override
        public LocalDateTime deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            String raw = p.getValueAsString();
            if (raw == null) {
                return null;
            }
            String text = raw.trim();
            if (text.isEmpty()) {
                return null;
            }
            for (DateTimeFormatter formatter : DATE_TIME_INPUT_FORMATTERS) {
                try {
                    return LocalDateTime.parse(text, formatter);
                } catch (DateTimeParseException ignored) {
                    // try next formatter
                }
            }
            throw InvalidFormatException.from(p,
                    "expected date-time yyyy-MM-dd HH:mm:ss or yyyy-MM-dd'T'HH:mm:ss",
                    raw, LocalDateTime.class);
        }
    }
}
