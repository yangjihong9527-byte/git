package com.yunchi.rc.auth;

import com.yunchi.rc.rbac.PermissionCache;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class TokenRevocationServiceTest {
    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private JdbcTemplate jdbc;
    private final PermissionCache permissions = mock(PermissionCache.class);

    @BeforeAll
    void migrateDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
    }

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM sys_employee_role");
        jdbc.update("DELETE FROM sys_employee");
        jdbc.update("DELETE FROM `user`");
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void checksDatabaseVersionWithoutTouchingRedis() {
        long userId = insertUser("redis-free-user");
        var redis = mock(StringRedisTemplate.class);
        var service = new TokenRevocationService(jdbc, redis, permissions);

        assertThatCode(() -> service.requireCurrent(identity(userId, 0)))
                .doesNotThrowAnyException();
        verifyNoInteractions(redis);

        assertThatThrownBy(() -> service.requireCurrent(identity(userId, 1)))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    @Test
    void returnsActorStateFromDatabaseWithoutTouchingRedis() {
        long employeeId = insertEmployee("must-change-user", 1);
        var redis = mock(StringRedisTemplate.class);
        var service = new TokenRevocationService(jdbc, redis, permissions);

        var actor = service.actor(new JwtIssuer.Identity(employeeId, "ADMIN", null, null, 0));

        assertThat(actor.mustChangePassword()).isTrue();
        verifyNoInteractions(redis);
    }

    @Test
    void rejectsDisabledAndDeletedIdentities() {
        long userId = insertUser("disabled-user");
        jdbc.update("UPDATE `user` SET status='DISABLED' WHERE id=?", userId);
        var service = new TokenRevocationService(jdbc, mock(StringRedisTemplate.class), permissions);

        assertThatThrownBy(() -> service.requireCurrent(identity(userId, 0)))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);

        long employeeId = insertEmployee("deleted-user", 0);
        jdbc.update("UPDATE sys_employee SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", employeeId);
        assertThatThrownBy(() -> service.requireCurrent(
                new JwtIssuer.Identity(employeeId, "ADMIN", null, null, 0)))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    @Test
    void revocationStillSucceedsWhenRedisEvictionFails() {
        long userId = insertUser("revoke-user");
        var redis = mock(StringRedisTemplate.class);
        when(redis.delete(anyString())).thenThrow(new RedisConnectionFailureException("redis down"));
        var service = new TokenRevocationService(jdbc, redis, permissions);

        assertThatCode(() -> service.revoke("USER", userId, 0)).doesNotThrowAnyException();

        assertThat(jdbc.queryForObject(
                "SELECT token_version FROM `user` WHERE id=?", Integer.class, userId))
                .isEqualTo(1);
    }

    private long insertUser(String openid) {
        jdbc.update("INSERT INTO `user` (openid) VALUES (?)", openid);
        return jdbc.queryForObject("SELECT id FROM `user` WHERE openid=?", Long.class, openid);
    }

    private long insertEmployee(String username, int mustChangePassword) {
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope,
                                          status, must_change_password)
                VALUES (?, 'unused-test-hash', '测试员工', 'ALL', 'ENABLED', ?)
                """, username, mustChangePassword);
        return jdbc.queryForObject("SELECT id FROM sys_employee WHERE username=?", Long.class, username);
    }

    private static JwtIssuer.Identity identity(long userId, int tokenVersion) {
        return new JwtIssuer.Identity(userId, "USER", null, null, tokenVersion);
    }
}
