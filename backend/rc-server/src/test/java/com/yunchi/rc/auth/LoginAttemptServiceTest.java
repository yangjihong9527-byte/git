package com.yunchi.rc.auth;

import com.yunchi.rc.web.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class LoginAttemptServiceTest {
    private static final String IP = "203.0.113.17";
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);

    private final GenericContainer<?> redisServer = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);
    private LettuceConnectionFactory redisFactory;
    private StringRedisTemplate redis;
    private LoginAttemptService attempts;

    @BeforeAll
    void startRedis() {
        redisServer.start();
        redisFactory = new LettuceConnectionFactory(redisServer.getHost(), redisServer.getMappedPort(6379));
        redisFactory.afterPropertiesSet();
        redisFactory.start();
        redis = new StringRedisTemplate(redisFactory);
        redis.afterPropertiesSet();
        attempts = new LoginAttemptService(redis);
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
    void locksNormalizedAccountOnTheSixthFailedAttempt() {
        for (int attempt = 1; attempt <= 5; attempt++) {
            var reservation = attempts.reserve("ADMIN", "  Alice.Admin  ", IP);
            attempts.failed(reservation);
        }

        assertThatThrownBy(() -> attempts.reserve("ADMIN", "alice.admin", "198.51.100.8"))
                .isInstanceOf(LoginLockedException.class)
                .satisfies(error -> assertThat(((LoginLockedException) error).retryAfterSeconds())
                        .isGreaterThanOrEqualTo(1));
    }

    @Test
    void locksIpOnTheTwentyFirstFailureAcrossDifferentAccounts() {
        for (int attempt = 1; attempt <= 20; attempt++) {
            var reservation = attempts.reserve("ADMIN", "staff." + attempt, IP);
            attempts.failed(reservation);
        }

        assertThatThrownBy(() -> attempts.reserve("ADMIN", "another.staff", IP))
                .isInstanceOf(LoginLockedException.class)
                .satisfies(error -> assertThat(((LoginLockedException) error).retryAfterSeconds())
                        .isGreaterThanOrEqualTo(1));
    }

    @Test
    void successfulLoginClearsAccountCounterButKeepsIpCounter() {
        for (int attempt = 1; attempt <= 4; attempt++) {
            attempts.failed(attempts.reserve("STORE", "success.user", IP));
        }
        var reservation = attempts.reserve("STORE", "success.user", IP);

        attempts.succeeded(reservation);

        assertThat(redis.opsForValue().get("login:fail:acct:STORE:success.user")).isNull();
        assertThat(redis.opsForValue().get("login:fail:ip:" + IP)).isEqualTo("4");
    }

    @Test
    void redisFailureMapsTo50000BeforePasswordCheckOrTokenIssuance() {
        var redisFailure = new RedisConnectionFailureException("redis offline");
        var unavailableRedis = new StringRedisTemplate() {
            @Override
            public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
                throw redisFailure;
            }
        };
        var unavailableAttempts = new LoginAttemptService(unavailableRedis);
        var employees = mock(EmployeeAuthService.class);
        var sessions = mock(RefreshTokenService.class);
        var clientIps = mock(ClientIpResolver.class);
        var request = new MockHttpServletRequest("POST", "/api/admin/auth/login");
        request.setRemoteAddr(IP);
        when(clientIps.resolve(request)).thenReturn(IP);
        var controller = new AuthController(mock(UserAuthService.class), employees, sessions,
                unavailableAttempts, clientIps, mock(EmployeePasswordService.class),
                mock(JwtIssuer.class), CLOCK);

        assertThatThrownBy(() -> controller.loginAdmin(
                new AuthController.EmployeeLoginRequest("alice.admin", "password"), "req-redis", request))
                .isSameAs(redisFailure)
                .satisfies(error -> {
                    var response = new GlobalExceptionHandler(CLOCK)
                            .handleUnexpectedException((Exception) error, request);
                    assertThat(response.getStatusCode().value()).isEqualTo(500);
                    assertThat(response.getBody().code()).isEqualTo(50000);
                });

        verify(employees, never()).login("alice.admin", "password", "ADMIN");
        verifyNoInteractions(sessions);
    }
}
