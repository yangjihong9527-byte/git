package com.yunchi.rc.employee;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.auth.JwtAuthFilter;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class IdempotencyServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "idempotency-test-key-0123456789-extra".getBytes(StandardCharsets.UTF_8));
    private static final String PATH = "/api/admin/roles";

    private final GenericContainer<?> redisServer = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AuditWriter audit = mock(AuditWriter.class);
    private final TestTransactionManager transactions = new TestTransactionManager();
    private LettuceConnectionFactory redisFactory;
    private StringRedisTemplate redis;
    private IdempotencyService idempotency;

    @BeforeAll
    void startRedis() {
        redisServer.start();
        redisFactory = new LettuceConnectionFactory(redisServer.getHost(), redisServer.getMappedPort(6379));
        redisFactory.afterPropertiesSet();
        redisFactory.start();
        redis = new StringRedisTemplate(redisFactory);
        redis.afterPropertiesSet();
        idempotency = new IdempotencyService(redis, new ObjectMapper(), clock, audit, transactions);
    }

    @BeforeEach
    void clearRedis() {
        try (RedisConnection connection = redis.getConnectionFactory().getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @AfterAll
    void stopRedis() {
        redisFactory.destroy();
        redisServer.stop();
    }

    @Test
    void fingerprintIgnoresSensitiveFieldsButTracksBusinessFields() {
        var first = idempotency.fingerprint(Map.of(
                "username", "alice",
                "password", "one",
                "accessToken", "token-one"));
        var second = idempotency.fingerprint(Map.of(
                "username", "alice",
                "password", "two",
                "accessToken", "token-two"));
        var changed = idempotency.fingerprint(Map.of(
                "username", "bob",
                "password", "one",
                "accessToken", "token-one"));

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(changed);
    }

    @Test
    void replaysWhenOnlyPasswordDiffersForSameRequestId() throws Exception {
        var calls = new AtomicInteger();
        var first = asAdmin(idempotency, "req-password", Map.of(
                "username", "alice", "password", "one"),
                () -> Map.of("created", calls.incrementAndGet()));
        var replay = asAdmin(idempotency, "req-password", Map.of(
                "username", "alice", "password", "two"),
                () -> Map.of("created", calls.incrementAndGet()));

        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getHeaders().getFirst("Idempotent-Replay")).isEqualTo("true");
        assertThat(calls).hasValue(1);
    }

    @Test
    void rejectsMissingRequestIdWithoutRunningOperation() {
        var calls = new AtomicInteger();

        assertThatThrownBy(() -> idempotency.execute(AuditAction.ROLE_MANAGE_EXECUTE,
                null, "POST", PATH, null, Map.of("roleCode", "CUSTOM_A"), calls::incrementAndGet))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40001));

        assertThat(calls).hasValue(0);
    }

    @Test
    void replaysSameBodyOnceAndRetainsTwentyFourHourRecord() throws Exception {
        var calls = new AtomicInteger();
        var body = Map.of("roleCode", "CUSTOM_REPLAY");

        var first = asAdmin(idempotency, "req-replay", body,
                () -> Map.of("created", calls.incrementAndGet()));
        var replay = asAdmin(idempotency, "req-replay", body,
                () -> Map.of("created", calls.incrementAndGet()));
        var key = "idem:ADMIN:7:POST:" + PATH + ":req-replay";

        assertThat(first.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getStatusCode().value()).isEqualTo(200);
        assertThat(replay.getHeaders().getFirst("Idempotent-Replay")).isEqualTo("true");
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(calls).hasValue(1);
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).isBetween(86300L, 86400L);
    }

    @Test
    void rejectsDifferentBodyForPreviouslyUsedRequestId() throws Exception {
        var calls = new AtomicInteger();
        asAdmin(idempotency, "req-conflict", Map.of("roleCode", "CUSTOM_A"),
                () -> Map.of("created", calls.incrementAndGet()));

        var response = asAdmin(idempotency, "req-conflict", Map.of("roleCode", "CUSTOM_B"),
                () -> Map.of("created", calls.incrementAndGet()));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(new ObjectMapper().readTree(response.getBody()).path("code").asInt()).isEqualTo(40902);
        assertThat(calls).hasValue(1);
    }

    @Test
    void returnsRetryableConflictWhileRequestIsInProgress() throws Exception {
        var key = "idem:ADMIN:7:POST:" + PATH + ":req-active";
        redis.opsForValue().set(key, "P:already-running", java.time.Duration.ofMinutes(2));
        var calls = new AtomicInteger();

        var response = asAdmin(idempotency, "req-active", Map.of("roleCode", "CUSTOM_A"),
                calls::incrementAndGet);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(new ObjectMapper().readTree(response.getBody()).path("code").asInt()).isEqualTo(40902);
        assertThat(calls).hasValue(0);
    }

    @Test
    void mapsRedisFailureToSystemErrorWithoutRunningOperation() throws Exception {
        var failingRedis = mock(StringRedisTemplate.class);
        when(failingRedis.opsForValue()).thenThrow(new RedisConnectionFailureException("redis offline"));
        var failingService = new IdempotencyService(failingRedis, new ObjectMapper(), clock,
                audit, transactions);
        var request = adminRequest();
        var calls = new AtomicInteger();
        var handler = new GlobalExceptionHandler(clock);

        assertThatThrownBy(() -> asAdmin(failingService, request, "req-redis-error",
                Map.of("roleCode", "CUSTOM_A"), calls::incrementAndGet))
                .satisfies(error -> {
                    var mapped = handler.handleUnexpectedException((Exception) error, request);
                    assertThat(mapped.getStatusCode().value()).isEqualTo(500);
                    assertThat(mapped.getBody().code()).isEqualTo(50000);
                });
        assertThat(calls).hasValue(0);
    }

    private ResponseEntity<String> asAdmin(IdempotencyService service, String requestId,
                                           Object body, Supplier<?> operation) throws Exception {
        return asAdmin(service, adminRequest(), requestId, body, operation);
    }

    private ResponseEntity<String> asAdmin(IdempotencyService service, MockHttpServletRequest request,
                                           String requestId, Object body,
                                           Supplier<?> operation) throws Exception {
        var actor = new ActorContext(7, "ADMIN", null, null, 0, false);
        var jwt = new JwtIssuer("test:" + KEY, "test", clock);
        var identity = new JwtIssuer.Identity(actor.uid(), actor.entryType(), actor.storeId(),
                actor.cityCode(), actor.tokenVersion());
        var revocations = mock(TokenRevocationService.class);
        when(revocations.actor(identity)).thenReturn(actor);
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));
        var result = new AtomicReference<ResponseEntity<String>>();

        new JwtAuthFilter(jwt, revocations, new ObjectMapper(), clock).doFilter(
                request, new MockHttpServletResponse(), (req, res) -> result.set(service.execute(
                        AuditAction.ROLE_MANAGE_EXECUTE, null, "POST", PATH,
                        requestId, body, operation)));

        assertThat(ActorContextHolder.get()).isNull();
        return result.get();
    }

    private static MockHttpServletRequest adminRequest() {
        return new MockHttpServletRequest("POST", PATH);
    }

    private static final class TestTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) { }

        @Override
        protected void doCommit(DefaultTransactionStatus status) { }

        @Override
        protected void doRollback(DefaultTransactionStatus status) { }
    }
}
