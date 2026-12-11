package com.yunchi.rc.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.web.RequestPaths;
import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class JwtAuthFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);
    private final JwtIssuer jwt;
    private final TokenRevocationService revocations;
    private final ObjectMapper json;
    private final Clock clock;

    public JwtAuthFilter(JwtIssuer jwt, TokenRevocationService revocations,
                         ObjectMapper json, Clock clock) {
        this.jwt = jwt;
        this.revocations = revocations;
        this.json = json;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        ActorContextHolder.clear();
        try {
            if (!isApi(request) || isPublic(request)) {
                chain.doFilter(request, response);
                return;
            }
            String authorization = request.getHeader("Authorization");
            if (authorization == null || !authorization.startsWith("Bearer ")
                    || authorization.length() <= 7) {
                writeError(response, request, 40100, "登录已失效", HttpStatus.UNAUTHORIZED);
                return;
            }
            JwtIssuer.Identity identity;
            try {
                identity = jwt.verify(authorization.substring(7).trim());
                if (!matchesEntry(request, identity.entryType())) {
                    throw new JwtIssuer.InvalidTokenException();
                }
                ActorContext actor = revocations.actor(identity);
                ActorContextHolder.set(actor);
                if (actor.mustChangePassword() && !isAllowedBeforePasswordChange(request)) {
                    writeError(response, request, 40300, "首次登录需修改密码", HttpStatus.FORBIDDEN);
                    return;
                }
            } catch (JwtIssuer.InvalidTokenException ex) {
                log.warn("JWT authentication rejected traceId={} requestId={} path={}",
                        MDC.get("traceId"), MDC.get("requestId"), path(request));
                writeError(response, request, 40100, "登录已失效", HttpStatus.UNAUTHORIZED);
                return;
            } catch (RuntimeException ex) {
                log.error("JWT state check failed traceId={} requestId={} path={}",
                        MDC.get("traceId"), MDC.get("requestId"), path(request));
                writeError(response, request, 50000, "系统异常", HttpStatus.INTERNAL_SERVER_ERROR);
                return;
            }
            chain.doFilter(request, response);
        } finally {
            ActorContextHolder.clear();
        }
    }

    private void writeError(HttpServletResponse response, HttpServletRequest request, int code,
                            String message, HttpStatus status) throws IOException {
        Object trace = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        response.setStatus(status.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), Result.failure(code, message,
                trace instanceof String value ? value : "", clock));
    }

    private static boolean isApi(HttpServletRequest request) {
        return path(request).startsWith("/api/");
    }

    private static boolean isPublic(HttpServletRequest request) {
        return PublicPaths.isPublic(request.getMethod(), path(request));
    }

    private static boolean matchesEntry(HttpServletRequest request, String entryType) {
        String path = path(request);
        if (path.equals("/api/user") || path.startsWith("/api/user/")) return "USER".equals(entryType);
        if (path.equals("/api/store") || path.startsWith("/api/store/")) return "STORE".equals(entryType);
        if (path.equals("/api/admin") || path.startsWith("/api/admin/")) return "ADMIN".equals(entryType);
        return true;
    }

    private static boolean isAllowedBeforePasswordChange(HttpServletRequest request) {
        String path = path(request);
        String method = request.getMethod();
        return ("POST".equals(method) && (path.equals("/api/store/auth/logout")
                || path.equals("/api/admin/auth/logout")))
                || ("PUT".equals(method) && (path.equals("/api/store/auth/password")
                || path.equals("/api/admin/auth/password")));
    }

    private static String path(HttpServletRequest request) {
        return RequestPaths.path(request);
    }
}
