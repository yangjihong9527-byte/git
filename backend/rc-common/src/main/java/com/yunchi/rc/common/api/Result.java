package com.yunchi.rc.common.api;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

public record Result<T>(int code, String msg, T data, String traceId, String timestamp) {

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static <T> Result<T> success(T data, String traceId, Clock clock) {
        return new Result<>(200, "success", data, traceId, timestamp(clock));
    }

    public static <T> Result<T> failure(int code, String msg, String traceId, Clock clock) {
        return new Result<>(code, msg, null, traceId, timestamp(clock));
    }

    private static String timestamp(Clock clock) {
        return LocalDateTime.now(clock.withZone(ZoneId.of("Asia/Shanghai")))
                .format(TIMESTAMP_FORMAT);
    }
}
