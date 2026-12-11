package com.yunchi.rc.web;

import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.LoginLockedException;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import jakarta.validation.ConstraintViolationException;

import java.time.Clock;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);
    private static final int SYSTEM_ERROR_CODE = 50000;
    private static final String SYSTEM_ERROR_MESSAGE = "系统异常";
    private static final int INVALID_PARAMETER_CODE = 40001;
    private static final String INVALID_PARAMETER_MESSAGE = "参数校验失败";

    private final Clock clock;

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BizException exception,
                                                               HttpServletRequest request) {
        String traceId = traceIdOf(request);
        HttpStatus status = statusFor(exception.getCode());
        if (status == null) {
            LOGGER.error("Unmapped business code {} traceId={}", exception.getCode(), traceId);
            return systemError(traceId);
        }
        if (exception.getCode() == SYSTEM_ERROR_CODE) {
            LOGGER.error("System business exception traceId={}", traceId, exception);
            return systemError(traceId);
        }

        Result<Void> result = Result.failure(
                exception.getCode(), exception.getMessage(), traceId, clock);
        return ResponseEntity.status(status).body(result);
    }

    @ExceptionHandler(JwtIssuer.InvalidTokenException.class)
    public ResponseEntity<Result<Void>> handleInvalidToken(JwtIssuer.InvalidTokenException exception,
                                                            HttpServletRequest request) {
        String traceId = traceIdOf(request);
        Result<Void> result = Result.failure(40100, "登录已失效", traceId, clock);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(result);
    }

    @ExceptionHandler(LoginLockedException.class)
    public ResponseEntity<Result<Void>> handleLoginLocked(LoginLockedException exception,
                                                           HttpServletRequest request) {
        String traceId = traceIdOf(request);
        Result<Void> result = Result.failure(42900, exception.getMessage(), traceId, clock);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", Long.toString(exception.retryAfterSeconds()))
                .body(result);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Result<Void>> handleUnreadableRequestBody(HttpMessageNotReadableException exception,
                                                                  HttpServletRequest request) {
        String traceId = traceIdOf(request);
        LOGGER.warn("Unreadable request body traceId={}", traceId);

        Result<Void> result = Result.failure(
                INVALID_PARAMETER_CODE, INVALID_PARAMETER_MESSAGE, traceId, clock);
        return ResponseEntity.badRequest().body(result);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            MissingServletRequestParameterException.class, TypeMismatchException.class})
    public ResponseEntity<Result<Void>> handleInvalidParameter(Exception exception,
                                                                HttpServletRequest request) {
        String traceId = traceIdOf(request);
        LOGGER.warn("Invalid request parameter traceId={}", traceId);
        Result<Void> result = Result.failure(
                INVALID_PARAMETER_CODE, INVALID_PARAMETER_MESSAGE, traceId, clock);
        return ResponseEntity.badRequest().body(result);
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public ResponseEntity<Result<Void>> handleResourceNotFound(Exception exception,
                                                               HttpServletRequest request) {
        String traceId = traceIdOf(request);
        Result<Void> result = Result.failure(40400, "资源不存在", traceId, clock);
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(result);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleUnexpectedException(Exception exception,
                                                                 HttpServletRequest request) {
        String traceId = traceIdOf(request);
        LOGGER.error("Unexpected request exception traceId={}", traceId, exception);
        return systemError(traceId);
    }

    private ResponseEntity<Result<Void>> systemError(String traceId) {
        Result<Void> result = Result.failure(
                SYSTEM_ERROR_CODE, SYSTEM_ERROR_MESSAGE, traceId, clock);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(result);
    }

    private String traceIdOf(HttpServletRequest request) {
        Object traceId = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        return traceId instanceof String value ? value : MDC.get(TraceIdFilter.TRACE_ID_ATTRIBUTE);
    }

    private HttpStatus statusFor(int code) {
        return switch (code) {
            case 40001 -> HttpStatus.BAD_REQUEST;
            case 40100 -> HttpStatus.UNAUTHORIZED;
            case 40300, 50020 -> HttpStatus.FORBIDDEN;
            case 40400 -> HttpStatus.NOT_FOUND;
            case 40900, 40901, 40902, 40903, 40904, 40905, 40906, 40907, 40908 -> HttpStatus.CONFLICT;
            case 42900 -> HttpStatus.TOO_MANY_REQUESTS;
            case SYSTEM_ERROR_CODE -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> null;
        };
    }
}
