package com.yunchi.rc.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.rbac.PermissionCache;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class RefreshTokenServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "refresh-session-test-key-012345678901234567890123".getBytes(StandardCharsets.UTF_8));

    @Test
    void rotatesRefreshTokensAndLogoutRevokesEverySession() throws Exception {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
             GenericContainer<?> redisServer = new GenericContainer<>(DockerImageName.parse("redis:7"))
                     .withExposedPorts(6379)) {
            mysql.start();
            redisServer.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO `user` (openid) VALUES (?)", "openid-refresh-session-test");
            long userId = jdbc.queryForObject(
                    "SELECT id FROM `user` WHERE openid=?", Long.class, "openid-refresh-session-test");

            var redisFactory = new LettuceConnectionFactory(redisServer.getHost(),
                    redisServer.getMappedPort(6379));
            redisFactory.afterPropertiesSet();
            redisFactory.start();
            try {
                var redis = new StringRedisTemplate(redisFactory);
                redis.afterPropertiesSet();
                var json = new ObjectMapper();
                var permissions = new PermissionCache(redis, json);
                var revocations = new TokenRevocationService(jdbc, redis, permissions);
                var jwt = new JwtIssuer("test:" + KEY, "test", Clock.fixed(NOW, ZoneOffset.UTC));
                var sessions = new RefreshTokenService(redis, json, jwt, jdbc, revocations);
                var identity = new JwtIssuer.Identity(userId, "USER", null, null, 0);

                var first = sessions.issue(identity, false);
                var second = sessions.issue(identity, false);
                assertThat(first.refreshToken()).hasSize(43).isNotEqualTo(second.refreshToken());
                assertThat(first.expiresIn()).isEqualTo(7200);

                String firstKey = refreshKey(first.refreshToken());
                assertThat(redis.hasKey(firstKey)).isTrue();
                assertThat(redis.getExpire(firstKey, TimeUnit.SECONDS)).isBetween(6 * 24 * 60 * 60L,
                        7 * 24 * 60 * 60L);
                assertThat(firstKey).doesNotContain(first.refreshToken());
                assertThat(redis.opsForValue().get(firstKey)).doesNotContain(first.refreshToken());

                assertThatThrownBy(() -> sessions.refresh(second.refreshToken(), "ADMIN"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                var secondRotated = sessions.refresh(second.refreshToken(), "USER");
                assertThat(secondRotated.refreshToken()).isNotEqualTo(second.refreshToken());
                assertThat(jwt.verify(secondRotated.accessToken())).isEqualTo(identity);
                assertThatThrownBy(() -> sessions.refresh(second.refreshToken(), "USER"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);

                var firstRotated = sessions.refresh(first.refreshToken(), "USER");
                sessions.logout(ActorContext.from(identity, false));
                assertThat(jdbc.queryForObject(
                        "SELECT token_version FROM `user` WHERE id=?", Integer.class, userId)).isEqualTo(1);
                assertThatThrownBy(() -> revocations.requireCurrent(identity))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> sessions.refresh(firstRotated.refreshToken(), "USER"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> sessions.refresh(secondRotated.refreshToken(), "USER"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);

                jdbc.update("INSERT INTO `user` (openid) VALUES (?)", "openid-disabled-session-test");
                long disabledUserId = jdbc.queryForObject("SELECT id FROM `user` WHERE openid=?",
                        Long.class, "openid-disabled-session-test");
                var disabledIdentity = new JwtIssuer.Identity(disabledUserId, "USER", null, null, 0);
                var disabledSession = sessions.issue(disabledIdentity, false);
                jdbc.update("UPDATE `user` SET status='DISABLED', token_version=token_version+1 WHERE id=?",
                        disabledUserId);
                assertThatThrownBy(() -> revocations.requireCurrent(disabledIdentity))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> sessions.refresh(disabledSession.refreshToken(), "USER"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);

                jdbc.update("""
                        INSERT INTO sys_employee (username, password_hash, real_name, data_scope, store_id)
                        VALUES ('session-dual-entry', 'unused-test-hash', '测试员工', 'ALL', 42)
                        """);
                long employeeId = jdbc.queryForObject(
                        "SELECT id FROM sys_employee WHERE username='session-dual-entry'", Long.class);
                jdbc.update("""
                        INSERT INTO sys_employee_role (employee_id, role_id)
                        SELECT ?, id FROM sys_role WHERE role_code IN ('ADMIN', 'STORE_STAFF')
                        """, employeeId);
                var adminIdentity = new JwtIssuer.Identity(employeeId, "ADMIN", 42L, null, 0);
                var storeIdentity = new JwtIssuer.Identity(employeeId, "STORE", 42L, null, 0);
                var adminSession = sessions.issue(adminIdentity, false);
                var storeSession = sessions.issue(storeIdentity, false);
                sessions.logout(ActorContext.from(adminIdentity, false));
                assertThat(jdbc.queryForObject("SELECT token_version FROM sys_employee WHERE id=?",
                        Integer.class, employeeId)).isEqualTo(1);
                assertThatThrownBy(() -> revocations.requireCurrent(adminIdentity))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> revocations.requireCurrent(storeIdentity))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> sessions.refresh(adminSession.refreshToken(), "ADMIN"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
                assertThatThrownBy(() -> sessions.refresh(storeSession.refreshToken(), "STORE"))
                        .isInstanceOf(JwtIssuer.InvalidTokenException.class);
            } finally {
                redisFactory.destroy();
            }
        }
    }

    private static String refreshKey(String token) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        return "auth:refresh:" + HexFormat.of().formatHex(hash);
    }
}
