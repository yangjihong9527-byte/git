package com.yunchi.rc.rbac;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.auth.JwtAuthFilter;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.common.exception.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SensitiveViewGuardTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "sensitive-view-test-key-0123456789".getBytes(StandardCharsets.UTF_8));

    private final PermissionService permissions = mock(PermissionService.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final SensitiveViewGuard guard = new SensitiveViewGuard(permissions, audit);

    @AfterEach
    void clearActor() {
        ActorContextHolder.clear();
    }

    @Test
    void rejectsActorWithoutSensitivePermissionBeforeReadingPlaintext() {
        var actor = actor();
        var reads = new AtomicInteger();
        when(permissions.hasPermission(actor, "SENSITIVE_VIEW")).thenReturn(false);

        assertThatThrownBy(() -> withActor(actor, () -> guard.read(31, "核验资料", () -> {
            reads.incrementAndGet();
            return "plain data";
        })))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40300));

        assertThat(reads).hasValue(0);
        verifyNoInteractions(audit);
    }

    @Test
    void rejectsBlankOrOverlongReasonBeforeReadingPlaintext() {
        var actor = actor();
        var reads = new AtomicInteger();
        when(permissions.hasPermission(actor, "SENSITIVE_VIEW")).thenReturn(true);

        for (String reason : new String[] {"   ", "原".repeat(201)}) {
            assertThatThrownBy(() -> withActor(actor, () -> guard.read(31, reason, () -> {
                reads.incrementAndGet();
                return "plain data";
            })))
                    .isInstanceOf(BizException.class)
                    .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40001));
        }

        assertThat(reads).hasValue(0);
        verifyNoInteractions(audit);
    }

    @Test
    void auditsAuthorizedPlaintextReadAndDoesNotReturnItWhenAuditFails() throws Exception {
        var actor = actor();
        var reads = new AtomicInteger();
        when(permissions.hasPermission(actor, "SENSITIVE_VIEW")).thenReturn(true);

        String value = withActor(actor, () -> guard.read(31, "客户资料核验", () -> {
            reads.incrementAndGet();
            return "plain data";
        }));

        assertThat(value).isEqualTo("plain data");
        verify(audit).write(AuditAction.SENSITIVE_VIEW, 31L, "客户资料核验", null, null);

        var auditFailure = new BizException(50000, "系统异常");
        org.mockito.Mockito.doThrow(auditFailure).when(audit)
                .write(AuditAction.SENSITIVE_VIEW, 31L, "客户资料核验", null, null);
        assertThatThrownBy(() -> withActor(actor, () -> guard.read(31, "客户资料核验", () -> {
            reads.incrementAndGet();
            return "plain data";
        }))).isSameAs(auditFailure);
        assertThat(reads).hasValue(2);
    }

    private <T> T withActor(ActorContext actor, CheckedSupplier<T> action) throws Exception {
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var jwt = new JwtIssuer("test:" + KEY, "test", clock);
        var identity = new JwtIssuer.Identity(actor.uid(), actor.entryType(), actor.storeId(),
                actor.cityCode(), actor.tokenVersion());
        var revocations = mock(TokenRevocationService.class);
        when(revocations.actor(identity)).thenReturn(actor);
        var request = new MockHttpServletRequest("GET", "/api/admin/customers/31/sensitive");
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));
        var filter = new JwtAuthFilter(jwt, revocations, new ObjectMapper(), clock);
        var response = new MockHttpServletResponse();
        var result = new AtomicReference<T>();

        filter.doFilter(request, response, (req, res) -> result.set(action.get()));

        assertThat(ActorContextHolder.get()).isNull();
        return result.get();
    }

    private static ActorContext actor() {
        return new ActorContext(7, "ADMIN", null, null, 0, false);
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get();
    }
}
