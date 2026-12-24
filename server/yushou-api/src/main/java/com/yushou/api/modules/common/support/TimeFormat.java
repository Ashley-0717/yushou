package com.yushou.api.modules.common.support;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 接口时间格式化（接口设计文档 2.7）：统一按 GMT（UTC+0）输出 {@code yyyy-MM-dd HH:mm:ss}。
 *
 * <p>出参 VO 的时间字段使用 String：无值按 2.6 空值约定返回 {@code ""}，有值统一走本工具，
 * 避免 Jackson 对 null 输出 {@code null} 或受服务器本地时区影响。</p>
 */
public final class TimeFormat {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private TimeFormat() {
    }

    /** OffsetDateTime → UTC 字符串；null 返回 ""。 */
    public static String format(OffsetDateTime time) {
        if (time == null) {
            return "";
        }
        return time.withOffsetSameInstant(ZoneOffset.UTC).format(FORMATTER);
    }

    /** LocalDateTime（已按 UTC 理解）→ 字符串；null 返回 ""。 */
    public static String format(LocalDateTime time) {
        return time == null ? "" : time.format(FORMATTER);
    }
}
