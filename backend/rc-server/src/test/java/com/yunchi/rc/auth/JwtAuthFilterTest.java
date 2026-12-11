package com.yunchi.rc.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.web.TraceIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
import static org.mockito.Mockito.when;

class JwtAuthFilterTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "jwt-filter-test-key-012345678901234567890123456".getBytes(StandardCharsets.UTF_8));

    @AfterEach
    void clearActor() {
        ActorContextHolder.clear();
    }

    @Test
    void rejectsRequestWithoutBearerToken() throws Exception {
        var revocations = mock(TokenRevocationService.class);
        var filter = filter(issuer(NOW), revocations, NOW);
        var request = request("GET", "/api/admin/employees");
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            throw new AssertionError("Unauthenticated request reached the handler");
        });

        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        var body = new ObjectMapper().readTree(response.getContentAsString());
        assertThat(body.get("code").asInt()).isEqualTo(40100);
        assertThat(body.get("traceId").asText()).isEqualTo("trace-filter-test");
    }

    @Test
    void rejectsMetricsRequestWithoutBearerToken() throws Exception {
        var filter = filter(issuer(NOW), mock(TokenRevocationService.class), NOW);
        var response = new MockHttpServletResponse();

        filter.doFilter(request("GET", "/api/common/metrics"), response, (req, res) -> {
            throw new AssertionError("Unauthenticated metrics request reached the handler");
        });

        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        assertThat(new ObjectMapper().readTree(response.getContentAsString()).get("code").asInt())
                .isEqualTo(40100);
    }

    @Test
    void rejectsExpiredBearerToken() throws Exception {
        var revocations = mock(TokenRevocationService.class);
        var issued = issuer(NOW);
        String token = issued.issue(new JwtIssuer.Identity(7, "ADMIN", null, null, 0));
        Instant later = NOW.plusSeconds(3 * 60 * 60);
        var filter = filter(issuer(later), revocations, later);
        var request = request("GET", "/api/admin/employees");
        request.addHeader("Authorization", "Bearer " + token);
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            throw new AssertionError("Expired token reached the handler");
        });

        assertThat(response.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
        var body = new ObjectMapper().readTree(response.getContentAsString());
        assertThat(body.get("code").asInt()).isEqualTo(40100);
        assertThat(body.get("traceId").asText()).isEqualTo("trace-filter-test");
    }

    @Test
    void clearsActorContextAfterHandlerReturns() throws Exception {
        var revocations = mock(TokenRevocationService.class);
        var jwt = issuer(NOW);
        var identity = new JwtIssuer.Identity(7, "ADMIN", null, null, 0);
        var actor = ActorContext.from(identity, false);
        when(revocations.actor(identity)).thenReturn(actor);
        var filter = filter(jwt, revocations, NOW);
        var request = request("GET", "/api/admin/employees");
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));
        var response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) ->
                assertThat(ActorContextHolder.get()).isEqualTo(actor));

        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(ActorContextHolder.get()).isNull();
    }

    @Test
    void clearsActorContextWhenHandlerThrows() {
        var revocations = mock(TokenRevocationService.class);
        var jwt = issuer(NOW);
        var identity = new JwtIssuer.Identity(7, "ADMIN", null, null, 0);
        when(revocations.actor(identity)).thenReturn(ActorContext.from(identity, false));
        var filter = filter(jwt, revocations, NOW);
        var request = request("GET", "/api/admin/employees");
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
                    assertThat(ActorContextHolder.get()).isNotNull();
                    throw new java.io.IOException("handler failed");
                })).isInstanceOf(java.io.IOException.class);

        assertThat(ActorContextHolder.get()).isNull();
    }

    private static JwtAuthFilter filter(JwtIssuer jwt, TokenRevocationService revocations, Instant now) {
        return new JwtAuthFilter(jwt, revocations, new ObjectMapper(), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static JwtIssuer issuer(Instant now) {
        return new JwtIssuer("test:" + KEY, "test", Clock.fixed(now, ZoneOffset.UTC));
    }

    private static MockHttpServletRequest request(String method, String path) {
        var request = new MockHttpServletRequest(method, path);
        request.setAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE, "trace-filter-test");
        return request;
    }
}
