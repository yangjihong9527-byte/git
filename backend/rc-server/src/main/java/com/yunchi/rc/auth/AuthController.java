package com.yunchi.rc.auth;

import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

@RestController
public class AuthController {
    private final UserAuthService users;
    private final EmployeeAuthService employees;
    private final RefreshTokenService sessions;
    private final LoginAttemptService attempts;
    private final ClientIpResolver clientIps;
    private final EmployeePasswordService employeePasswords;
    private final JwtIssuer jwt;
    private final Clock clock;

    public AuthController(UserAuthService users, EmployeeAuthService employees,
                          RefreshTokenService sessions, LoginAttemptService attempts,
                          ClientIpResolver clientIps, EmployeePasswordService employeePasswords,
                          JwtIssuer jwt, Clock clock) {
        this.users = users;
        this.employees = employees;
        this.sessions = sessions;
        this.attempts = attempts;
        this.clientIps = clientIps;
        this.employeePasswords = employeePasswords;
        this.jwt = jwt;
        this.clock = clock;
    }

    @PostMapping("/api/user/auth/login")
    public Result<UserSession> loginUser(@RequestBody UserLoginRequest body,
                                         @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                         HttpServletRequest request) {
        requireRequestId(requestId);
        if (body == null || body.code() == null || body.code().isBlank() || body.code().length() > 512) {
            throw new BizException(40001, "参数校验失败");
        }
        String ip = clientIps.resolve(request);
        LoginAttemptService.Reservation attempt = attempts.reserve("USER", null, ip);
        UserAuthService.UserIdentity identity;
        try {
            identity = users.login(body.code());
        } catch (BizException ex) {
            if (ex.getCode() == 40100 || ex.getCode() == 50020) {
                attempts.failed(attempt);
            } else {
                attempts.cancelled(attempt);
            }
            throw ex;
        } catch (RuntimeException ex) {
            attempts.cancelled(attempt);
            throw ex;
        }
        attempts.succeeded(attempt);
        var pair = sessions.issue(new JwtIssuer.Identity(identity.id(), "USER", null, null,
                identity.tokenVersion()), false);
        return Result.success(new UserSession(pair.accessToken(), pair.refreshToken(), pair.expiresIn()),
                traceId(request), clock);
    }

    @PostMapping("/api/store/auth/login")
    public Result<EmployeeSession> loginStore(@RequestBody EmployeeLoginRequest body,
                                              @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                              HttpServletRequest request) {
        return loginEmployee(body, requestId, request, "STORE");
    }

    @PostMapping("/api/admin/auth/login")
    public Result<EmployeeSession> loginAdmin(@RequestBody EmployeeLoginRequest body,
                                              @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                              HttpServletRequest request) {
        return loginEmployee(body, requestId, request, "ADMIN");
    }

    @PostMapping("/api/user/auth/refresh")
    public Result<UserSession> refreshUser(@RequestBody RefreshRequest body,
                                           @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                           HttpServletRequest request) {
        requireRequestId(requestId);
        if (body == null || body.refreshToken() == null || body.refreshToken().isBlank()
                || body.refreshToken().length() < 32 || body.refreshToken().length() > 128) {
            throw new BizException(40001, "参数校验失败");
        }
        var pair = sessions.refresh(body.refreshToken(), "USER");
        return Result.success(new UserSession(pair.accessToken(), pair.refreshToken(), pair.expiresIn()),
                traceId(request), clock);
    }

    @PostMapping("/api/store/auth/refresh")
    public Result<EmployeeSession> refreshStore(@RequestBody RefreshRequest body,
                                                 @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                                 HttpServletRequest request) {
        return refreshEmployee(body, requestId, request, "STORE");
    }

    @PostMapping("/api/admin/auth/refresh")
    public Result<EmployeeSession> refreshAdmin(@RequestBody RefreshRequest body,
                                                 @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                                 HttpServletRequest request) {
        return refreshEmployee(body, requestId, request, "ADMIN");
    }

    @PostMapping("/api/user/auth/logout")
    public Result<Void> logoutUser(@RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                   HttpServletRequest request) {
        return logout(requestId, request);
    }

    @PostMapping("/api/store/auth/logout")
    public Result<Void> logoutStore(@RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                    HttpServletRequest request) {
        return logout(requestId, request);
    }

    @PostMapping("/api/admin/auth/logout")
    public Result<Void> logoutAdmin(@RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                    HttpServletRequest request) {
        return logout(requestId, request);
    }

    @PutMapping("/api/store/auth/password")
    public Result<Void> changeStorePassword(@RequestBody PasswordChangeRequest body,
                                            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                            HttpServletRequest request) {
        return changePassword(body, requestId, request, "STORE");
    }

    @PutMapping("/api/admin/auth/password")
    public Result<Void> changeAdminPassword(@RequestBody PasswordChangeRequest body,
                                            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
                                            HttpServletRequest request) {
        return changePassword(body, requestId, request, "ADMIN");
    }

    private Result<EmployeeSession> loginEmployee(EmployeeLoginRequest body, String requestId,
                                                   HttpServletRequest request, String entryType) {
        requireRequestId(requestId);
        if (body == null || body.username() == null || body.username().isBlank()
                || body.username().length() > 64 || body.password() == null
                || body.password().isEmpty() || body.password().length() > 256) {
            throw new BizException(40001, "参数校验失败");
        }
        String ip = clientIps.resolve(request);
        LoginAttemptService.Reservation attempt = attempts.reserve(entryType, body.username(), ip);
        EmployeeAuthService.LoginIdentity login;
        try {
            login = employees.login(body.username(), body.password(), entryType);
        } catch (BizException ex) {
            if (ex.getCode() == 40100) {
                attempts.failed(attempt);
            } else {
                attempts.cancelled(attempt);
            }
            throw ex;
        } catch (RuntimeException ex) {
            attempts.cancelled(attempt);
            throw ex;
        }
        attempts.succeeded(attempt);
        JwtIssuer.Identity identity = jwt.verify(login.accessToken());
        var pair = sessions.issue(identity, login.mustChangePassword());
        return Result.success(new EmployeeSession(pair.accessToken(), pair.refreshToken(),
                pair.expiresIn(), pair.mustChangePassword()), traceId(request), clock);
    }

    private Result<EmployeeSession> refreshEmployee(RefreshRequest body, String requestId,
                                                     HttpServletRequest request, String entryType) {
        requireRequestId(requestId);
        if (body == null || body.refreshToken() == null || body.refreshToken().isBlank()
                || body.refreshToken().length() < 32 || body.refreshToken().length() > 128) {
            throw new BizException(40001, "参数校验失败");
        }
        var pair = sessions.refresh(body.refreshToken(), entryType);
        return Result.success(new EmployeeSession(pair.accessToken(), pair.refreshToken(),
                pair.expiresIn(), pair.mustChangePassword()), traceId(request), clock);
    }

    private Result<Void> logout(String requestId, HttpServletRequest request) {
        requireRequestId(requestId);
        try {
            sessions.logout(ActorContextHolder.get());
        } catch (JwtIssuer.InvalidTokenException ex) {
            throw new BizException(40100, "登录已失效");
        }
        return Result.success(null, traceId(request), clock);
    }

    private Result<Void> changePassword(PasswordChangeRequest body, String requestId,
                                        HttpServletRequest request, String entryType) {
        requireRequestId(requestId);
        if (body == null || body.oldPassword() == null || body.oldPassword().isEmpty()
                || body.oldPassword().length() > 256 || body.newPassword() == null
                || body.newPassword().codePointCount(0, body.newPassword().length()) < 12
                || body.newPassword().length() > 72) {
            throw new BizException(40001, "参数校验失败");
        }
        employeePasswords.change(ActorContextHolder.get(), entryType,
                body.oldPassword(), body.newPassword());
        return Result.success(null, traceId(request), clock);
    }

    private static void requireRequestId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BizException(40001, "参数校验失败");
        }
    }

    private static String traceId(HttpServletRequest request) {
        Object value = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        return value instanceof String id ? id : "";
    }

    public record UserLoginRequest(String code) {
    }

    public record EmployeeLoginRequest(String username, String password) {
    }

    public record RefreshRequest(String refreshToken) {
    }

    public record PasswordChangeRequest(String oldPassword, String newPassword) {
    }

    public record UserSession(String accessToken, String refreshToken, int expiresIn) {
    }

    public record EmployeeSession(String accessToken, String refreshToken, int expiresIn,
                                  boolean mustChangePassword) {
    }
}
