package com.yunchi.rc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GlobalExceptionHandlerTest {

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-11-30T04:34:56Z"),
            ZoneId.of("Asia/Shanghai"));
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(clock);

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void conflictBusinessExceptionKeepsCodeAndUsesHttp409() {
        MDC.put("traceId", "trace-conflict");

        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BizException(40900, "状态冲突"));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(40900, response.getBody().code());
        assertEquals("状态冲突", response.getBody().msg());
        assertEquals("trace-conflict", response.getBody().traceId());
    }

    @Test
    void unexpectedExceptionUsesGenericHttp500Response() throws Exception {
        MDC.put("traceId", "trace-system");

        ResponseEntity<Result<Void>> response = handler.handleUnexpectedException(
                new RuntimeException("secret detail"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(50000, response.getBody().code());
        assertEquals("系统异常", response.getBody().msg());
        assertEquals("trace-system", response.getBody().traceId());
        assertFalse(new ObjectMapper().writeValueAsString(response.getBody()).contains("secret detail"));
    }

    @Test
    void unmappedBusinessCodeFallsBackToGenericSystemError() {
        MDC.put("traceId", "trace-unmapped");

        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BizException(40400, "资源不存在"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(50000, response.getBody().code());
        assertEquals("系统异常", response.getBody().msg());
    }
}
