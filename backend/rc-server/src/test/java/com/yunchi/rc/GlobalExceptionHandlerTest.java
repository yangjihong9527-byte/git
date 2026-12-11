package com.yunchi.rc;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.ConstraintViolationException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.GlobalExceptionHandler;
import com.yunchi.rc.web.TraceIdFilter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.core.MethodParameter;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.beans.TypeMismatchException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GlobalExceptionHandlerTest {

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-11-30T04:34:56Z"),
            ZoneId.of("Asia/Shanghai"));
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(clock);

    private MockHttpServletRequest requestWithTraceId(String traceId) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE, traceId);
        return request;
    }

    @ParameterizedTest
    @CsvSource({
            "40001, 400", "40100, 401", "40300, 403", "40400, 404",
            "40900, 409", "40901, 409", "40902, 409", "40903, 409",
            "40904, 409", "40905, 409", "40906, 409", "40907, 409", "40908, 409",
            "42900, 429", "50000, 500", "50020, 403"
    })
    void confirmedBusinessCodeUsesConfirmedHttpStatus(int code, int expectedStatus) {
        String traceId = "trace-code-" + code;

        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BizException(code, "业务错误"), requestWithTraceId(traceId));

        assertEquals(expectedStatus, response.getStatusCode().value());
        assertEquals(code, response.getBody().code());
        assertEquals(traceId, response.getBody().traceId());
        if (code == 50000) {
            assertEquals("系统异常", response.getBody().msg());
        } else {
            assertEquals("业务错误", response.getBody().msg());
        }
    }

    @Test
    void unexpectedExceptionUsesGenericHttp500Response() throws Exception {
        ResponseEntity<Result<Void>> response = handler.handleUnexpectedException(
                new RuntimeException("secret detail"), requestWithTraceId("trace-system"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(50000, response.getBody().code());
        assertEquals("系统异常", response.getBody().msg());
        assertEquals("trace-system", response.getBody().traceId());
        assertFalse(new ObjectMapper().writeValueAsString(response.getBody()).contains("secret detail"));
    }

    @ParameterizedTest
    @CsvSource({"50010", "50030"})
    void unconfirmedBusinessCodesFallBackToSystemErrorAndAreLogged(int code) {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        String traceId = "trace-pending-" + code;

        ResponseEntity<Result<Void>> response;
        try {
            response = handler.handleBusinessException(
                    new BizException(code, "detail"), requestWithTraceId(traceId));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(50000, response.getBody().code());
        assertEquals("系统异常", response.getBody().msg());
        assertFalse(appender.list.isEmpty());
        assertEquals("Unmapped business code " + code + " traceId=" + traceId,
                appender.list.get(0).getFormattedMessage());
    }

    @Test
    void businessSystemExceptionIsLoggedWithTraceIdAndRedactedFromResponse() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        ResponseEntity<Result<Void>> response;
        try {
            response = handler.handleBusinessException(
                    new BizException(50000, "secret server detail"),
                    requestWithTraceId("trace-business-system"));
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

    @Test
    void malformedJsonBodyBecomesParameterErrorInsteadOfSystemError() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
                .setControllerAdvice(handler)
                .addFilters(new TraceIdFilter())
                .build();

        mvc.perform(post("/api/probe")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.msg").value("参数校验失败"))
                .andExpect(jsonPath("$.traceId").isNotEmpty());
    }

    @Test
    void parameterBindingAndValidationExceptionsMapToBadRequest40001() throws Exception {
        MethodParameter methodParameter = new MethodParameter(
                ProbeController.class.getDeclaredMethod("echo", Map.class), 0);
        MethodArgumentNotValidException invalidBody = new MethodArgumentNotValidException(
                methodParameter, new BeanPropertyBindingResult(Map.of(), "body"));
        Exception[] exceptions = {
                invalidBody,
                new ConstraintViolationException("invalid parameter", java.util.Set.of()),
                new MissingServletRequestParameterException("storeId", "Long"),
                new TypeMismatchException("invalid", Long.class)
        };

        for (int i = 0; i < exceptions.length; i++) {
            ResponseEntity<Result<Void>> response = handler.handleInvalidParameter(
                    exceptions[i], requestWithTraceId("trace-parameter-" + i));

            assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
            assertEquals(40001, response.getBody().code());
            assertEquals("参数校验失败", response.getBody().msg());
            assertEquals("trace-parameter-" + i, response.getBody().traceId());
        }
    }

    @RestController
    static class ProbeController {

        @PostMapping("/api/probe")
        Map<String, String> echo(@RequestBody Map<String, String> body) {
            return body;
        }
    }
}
