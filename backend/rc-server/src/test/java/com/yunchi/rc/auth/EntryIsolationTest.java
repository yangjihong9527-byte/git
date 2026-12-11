package com.yunchi.rc.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.web.TraceIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class EntryIsolationTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "entry-isolation-test-key-012345678901234567890".getBytes(StandardCharsets.UTF_8));

    @AfterEach
    void clearActor() {
        ActorContextHolder.clear();
    }

    @ParameterizedTest
    @CsvSource({
            "/api/user/profile,USER,200",
            "/api/store/orders,STORE,200",
            "/api/admin/employees,ADMIN,200",
            "/api/%75ser/profile,USER,200",
            "/api/%73tore/orders,STORE,200",
            "/api/%61dmin/employees,ADMIN,200"
    })
    void acceptsTokenAtItsMatchingEntry(String path, String entryType, int expectedStatus) throws Exception {
        var jwt = issuer();
        var identity = new JwtIssuer.Identity(9, entryType, "STORE".equals(entryType) ? 5L : null,
                null, 0);
        var revocations = mock(TokenRevocationService.class);
        org.mockito.Mockito.when(revocations.actor(identity)).thenReturn(ActorContext.from(identity, false));
        var filter = new JwtAuthFilter(jwt, revocations, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
        var request = request("GET", path, jwt.issue(identity));
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) ->
                assertThat(ActorContextHolder.get().entryType()).isEqualTo(entryType));

        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        assertThat(ActorContextHolder.get()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
            "/api/user/profile,STORE", "/api/user/profile,ADMIN",
            "/api/store/orders,USER", "/api/store/orders,ADMIN",
            "/api/admin/employees,USER", "/api/admin/employees,STORE",
            "/api/%61dmin/employees,USER", "/api/%61dmin/employees,STORE"
    })
    void rejectsTokenAtDifferentEntry(String path, String tokenEntry) throws Exception {
        var jwt = issuer();
        var identity = new JwtIssuer.Identity(9, tokenEntry, "STORE".equals(tokenEntry) ? 5L : null,
                null, 0);
        var revocations = mock(TokenRevocationService.class);
        var filter = new JwtAuthFilter(jwt, revocations, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
        var request = request("GET", path, jwt.issue(identity));
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            throw new AssertionError("Cross-entry token reached the handler");
        });

        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(new ObjectMapper().readTree(response.getContentAsString()).get("code").asInt())
                .isEqualTo(40100);
    }

    @ParameterizedTest
    @CsvSource({
            "ADMIN,GET,/api/admin/employees,403",
            "STORE,GET,/api/store/orders,403",
            "ADMIN,POST,/api/admin/auth/logout,200",
            "STORE,POST,/api/store/auth/logout,200",
            "ADMIN,PUT,/api/admin/auth/password,200",
            "STORE,PUT,/api/store/auth/password,200"
    })
    void requiresFirstLoginPasswordChangeBeforeOtherRequests(String entryType, String method, String path,
                                                              int expectedStatus) throws Exception {
        var jwt = issuer();
        var identity = new JwtIssuer.Identity(11, entryType, "STORE".equals(entryType) ? 5L : null,
                null, 0);
        var revocations = mock(TokenRevocationService.class);
        org.mockito.Mockito.when(revocations.actor(identity)).thenReturn(ActorContext.from(identity, true));
        var filter = new JwtAuthFilter(jwt, revocations, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
        var request = request(method, path, jwt.issue(identity));
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) ->
                assertThat(ActorContextHolder.get().mustChangePassword()).isTrue());

        assertThat(response.getStatus()).isEqualTo(expectedStatus);
        if (expectedStatus == HttpStatus.FORBIDDEN.value()) {
            assertThat(new ObjectMapper().readTree(response.getContentAsString()).get("code").asInt())
                    .isEqualTo(40300);
        }
        assertThat(ActorContextHolder.get()).isNull();
    }

    private static JwtIssuer issuer() {
        return new JwtIssuer("test:" + KEY, "test", Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static MockHttpServletRequest request(String method, String path, String token) {
        var request = new MockHttpServletRequest(method, path);
        request.addHeader("Authorization", "Bearer " + token);
        request.setAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE, "trace-entry-test");
        return request;
    }
}
