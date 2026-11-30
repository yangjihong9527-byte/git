package com.yunchi.rc;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.GlobalExceptionHandler;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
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

    @ParameterizedTest
    @CsvSource({
            "40001, 400", "40100, 401", "40300, 403",
            "40900, 409", "40901, 409", "40902, 409", "40903, 409",
            "40904, 409", "40905, 409", "40906, 409", "40907, 409", "40908, 409",
            "50000, 500"
    })
    void confirmedBusinessCodeUsesConfirmedHttpStatus(int code, int expectedStatus) {
        MDC.put("traceId", "trace-code-" + code);

        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BizException(code, "业务错误"));

        assertEquals(expectedStatus, response.getStatusCode().value());
        assertEquals(code, response.getBody().code());
        assertEquals("trace-code-" + code, response.getBody().traceId());
        if (code == 50000) {
            assertEquals("系统异常", response.getBody().msg());
        } else {
            assertEquals("业务错误", response.getBody().msg());
        }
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

    @ParameterizedTest
    @CsvSource({"40400", "42900", "50010", "50020", "50030"})
    void unconfirmedBusinessCodesFallBackToSystemErrorAndAreLogged(int code) {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        MDC.put("traceId", "trace-pending-" + code);

        ResponseEntity<Result<Void>> response;
        try {
            response = handler.handleBusinessException(new BizException(code, "detail"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(50000, response.getBody().code());
        assertEquals("系统异常", response.getBody().msg());
        assertFalse(appender.list.isEmpty());
        assertEquals("Unmapped business code " + code + " traceId=trace-pending-" + code,
                appender.list.get(0).getFormattedMessage());
    }

    @Test
    void businessSystemExceptionIsLoggedWithTraceIdAndRedactedFromResponse() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        MDC.put("traceId", "trace-business-system");

        ResponseEntity<Result<Void>> response;
        try {
            response = handler.handleBusinessException(new BizException(50000, "secret server detail"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("系统异常", response.getBody().msg());
        assertFalse(new ObjectMapper().writeValueAsString(response.getBody()).contains("secret server detail"));
        assertEquals(1, appender.list.size());
        assertEquals("System business exception traceId=trace-business-system",
                appender.list.get(0).getFormattedMessage());
        assertEquals("secret server detail", appender.list.get(0).getThrowableProxy().getMessage());
    }
}
