package com.yushou.api.util;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 接口时间格式：yyyy-MM-dd HH:mm:ss，统一按 GMT（UTC+0）传输（接口文档 2.7）。
 */
public final class TimeFormat {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private TimeFormat() {
    }

    public static String gmt(OffsetDateTime time) {
        if (time == null) {
            return "";
        }
        return time.withOffsetSameInstant(ZoneOffset.UTC).format(FMT);
    }
}
