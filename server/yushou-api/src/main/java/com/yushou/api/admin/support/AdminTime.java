package com.yushou.api.admin.support;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** 接口文档 2.7：时间统一按 UTC 输出 yyyy-MM-dd HH:mm:ss 字符串。 */
public final class AdminTime {

    public static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private AdminTime() {
    }

    public static String format(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime().format(FORMATTER);
    }

    public static String now() {
        return format(OffsetDateTime.now(ZoneOffset.UTC));
    }
}
