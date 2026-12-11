package com.yunchi.rc.rbac;

import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.auth.JwtAuthFilter;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.common.exception.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionInterceptorTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "permission-interceptor-test-key-0123456789".getBytes(StandardCharsets.UTF_8));

    private final PermissionService permissions = mock(PermissionService.class);
    private final PermissionInterceptor interceptor = new PermissionInterceptor(permissions);
    private final ProbeController controller = new ProbeController();

    @AfterEach
    void clearActor() {
        ActorContextHolder.clear();
    }

    @Test
    void allowsHandlerWhenActorHasRequiredPermission() throws Exception {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        when(permissions.hasPermission(actor, "ORDER_VIEW")).thenReturn(true);

        assertThat(invokeWithActor(actor, request("GET", "/api/admin/orders"),
                handler("authorized"))).isTrue();
    }

    @Test
    void rejectsMissingPermissionOrAnnotationWith40300() {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        when(permissions.hasPermission(actor, "ORDER_VIEW")).thenReturn(false);

        assertDenied(() -> invokeWithActor(actor, request("GET", "/api/admin/orders"),
                handler("authorized")));
        assertDenied(() -> invokeWithActor(actor, request("GET", "/api/admin/orders"),
                handler("unannotated")));
    }

    @Test
    void skipsAuthenticationRoutesBeforePermissionCheck() throws Exception {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        assertThat(invokeWithActor(actor, request("POST", "/api/admin/auth/logout"),
                handler("unannotated"))).isTrue();
    }

    @Test
    void rejectsEncodedProtectedPathWithoutPermission() {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        when(permissions.hasPermission(actor, "ORDER_VIEW")).thenReturn(false);

        assertDenied(() -> invokeWithActor(actor, request("GET", "/api/%61dmin/orders"),
                handler("authorized")));
    }

    @Test
    void allowsEncodedProtectedPathWithPermission() throws Exception {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        when(permissions.hasPermission(actor, "ORDER_VIEW")).thenReturn(true);

        assertThat(invokeWithActor(actor, request("GET", "/api/%61dmin/orders"),
                handler("authorized"))).isTrue();
    }

    private boolean invokeWithActor(ActorContext actor, MockHttpServletRequest request,
                                    HandlerMethod handler) throws Exception {
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var jwt = new JwtIssuer("test:" + KEY, "test", clock);
        var identity = new JwtIssuer.Identity(actor.uid(), actor.entryType(), actor.storeId(),
                actor.cityCode(), actor.tokenVersion());
        var revocations = mock(TokenRevocationService.class);
        when(revocations.actor(identity)).thenReturn(actor);
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));
        var filter = new JwtAuthFilter(jwt, revocations, new ObjectMapper(), clock);
        var response = new MockHttpServletResponse();
        var allowed = new AtomicReference<Boolean>();

        filter.doFilter(request, response, (req, res) -> allowed.set(interceptor.preHandle(
                (HttpServletRequest) req, (HttpServletResponse) res, handler)));

        assertThat(ActorContextHolder.get()).isNull();
        return Boolean.TRUE.equals(allowed.get());
    }

    private HandlerMethod handler(String name) {
        try {
            return new HandlerMethod(controller,
                    ProbeController.class.getDeclaredMethod(name));
        } catch (NoSuchMethodException ex) {
            throw new AssertionError("Test handler method is missing", ex);
        }
    }

    private static MockHttpServletRequest request(String method, String path) {
        return new MockHttpServletRequest(method, path);
    }

    private static void assertDenied(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40300));
    }

    @FunctionalInterface
    private interface ThrowingCall {
        boolean run() throws Exception;
    }

    static class ProbeController {
        @RequirePermission("ORDER_VIEW")
        public void authorized() { }

        public void unannotated() { }
    }
}
