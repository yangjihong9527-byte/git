package com.yunchi.rc.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.JwtAuthFilter;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.rbac.PermissionInterceptor;
import com.yunchi.rc.rbac.PermissionService;
import com.yunchi.rc.rbac.RequirePermission;
import com.yunchi.rc.web.GlobalExceptionHandler;
import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.ServletContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PathSecurityRegressionTest {
    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String KEY = Base64.getEncoder().encodeToString(
            "path-security-regression-key-0123456789012345".getBytes(StandardCharsets.UTF_8));

    private final PermissionService permissions = mock(PermissionService.class);
    private final TokenRevocationService revocations = mock(TokenRevocationService.class);
    private final JwtIssuer jwt = new JwtIssuer("test:" + KEY, "test", CLOCK);
    private final ProbeController probe = new ProbeController();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(probe)
                .addFilters(new TraceIdFilter(),
                        new JwtAuthFilter(jwt, revocations, new ObjectMapper(), CLOCK))
                .addInterceptors(new MappedInterceptor(
                        new String[]{"/api/admin/**", "/api/store/**"},
                        new PermissionInterceptor(permissions)))
                .setControllerAdvice(new GlobalExceptionHandler(CLOCK))
                .build();
    }

    @Test
    void userTokenCannotReachEncodedAdminPath() throws Exception {
        mvc.perform(encodedGet("/api/%61dmin/probe", token("USER", 7)))
                .andExpect(status().isUnauthorized());

        assertThat(probe.adminCalls).hasValue(0);
    }

    @Test
    void adminWithoutPermissionCannotReachEncodedAdminPath() throws Exception {
        mvc.perform(encodedGet("/api/%61dmin/probe", token("ADMIN", 8)))
                .andExpect(status().isForbidden());

        assertThat(probe.adminCalls).hasValue(0);
    }

    @Test
    void adminWithPermissionReachesDecodedAdminPath() throws Exception {
        when(permissions.hasPermission(any(ActorContext.class), eq("EMPLOYEE_MANAGE_EXECUTE")))
                .thenReturn(true);

        mvc.perform(encodedGet("/api/%61dmin/probe", token("ADMIN", 9)))
                .andExpect(status().isOk());

        assertThat(probe.adminCalls).hasValue(1);
    }

    @Test
    void encodedPublicPathRemainsPublic() throws Exception {
        mvc.perform(encodedPost("/api/user/%61uth/login"))
                .andExpect(status().isOk());

        assertThat(probe.loginCalls).hasValue(1);
    }

    private String token(String entryType, long uid) {
        var identity = new JwtIssuer.Identity(uid, entryType,
                "STORE".equals(entryType) ? 5L : null, null, 0);
        when(revocations.actor(identity)).thenReturn(ActorContext.from(identity, false));
        return jwt.issue(identity);
    }

    private static RequestBuilder encodedGet(String rawPath, String token) {
        return servletContext -> request(servletContext, "GET", rawPath, token);
    }

    private static RequestBuilder encodedPost(String rawPath) {
        return servletContext -> request(servletContext, "POST", rawPath, null);
    }

    private static MockHttpServletRequest request(ServletContext servletContext, String method,
                                                  String rawPath, String token) {
        var request = new MockHttpServletRequest(servletContext, method, rawPath);
        request.setRequestURI(rawPath);
        if (token != null) {
            request.addHeader("Authorization", "Bearer " + token);
        }
        return request;
    }

    @RestController
    static class ProbeController {
        private final AtomicInteger adminCalls = new AtomicInteger();
        private final AtomicInteger loginCalls = new AtomicInteger();

        @GetMapping("/api/admin/probe")
        @RequirePermission("EMPLOYEE_MANAGE_EXECUTE")
        String admin() {
            adminCalls.incrementAndGet();
            return "admin";
        }

        @PostMapping("/api/user/auth/login")
        String login() {
            loginCalls.incrementAndGet();
            return "login";
        }
    }
}
