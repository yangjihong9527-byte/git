package com.yunchi.rc.auth;

import com.yunchi.rc.common.exception.BizException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class EmployeePasswordServiceTest {
    private static final String OLD_PASSWORD = "old-password-123";

    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final TokenRevocationService revocations = mock(TokenRevocationService.class);
    private JdbcTemplate jdbc;
    private EmployeePasswordService service;

    @BeforeAll
    void migrateDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        service = new EmployeePasswordService(jdbc, passwords, revocations,
                new DataSourceTransactionManager(source));
    }

    @BeforeEach
    void resetFixtures() {
        reset(revocations);
        jdbc.update("DELETE FROM sys_employee");
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void changesPasswordClearsFirstLoginFlagAndRevokesSessions() {
        long id = employee("password-change", 0, 1);

        service.change(actor(id, "ADMIN", 0), "ADMIN", OLD_PASSWORD, "new-password-456");

        var row = jdbc.queryForMap(
                "SELECT password_hash, must_change_password, token_version FROM sys_employee WHERE id=?", id);
        assertThat(passwords.matches("new-password-456", (String) row.get("password_hash"))).isTrue();
        assertThat(row.get("must_change_password")).isEqualTo(0);
        assertThat(row.get("token_version")).isEqualTo(1);
        verify(revocations).evictEmployee(id);
    }

    @Test
    void rejectsWrongOldPasswordStaleVersionWrongEntryAndDisabledAccount() {
        long id = employee("password-reject", 0, 0);

        assertUnauthorized(() -> service.change(actor(id, "ADMIN", 0), "ADMIN",
                "wrong-password", "new-password-456"));
        assertUnauthorized(() -> service.change(actor(id, "ADMIN", 1), "ADMIN",
                OLD_PASSWORD, "new-password-456"));
        assertUnauthorized(() -> service.change(actor(id, "STORE", 0), "ADMIN",
                OLD_PASSWORD, "new-password-456"));

        jdbc.update("UPDATE sys_employee SET status='DISABLED' WHERE id=?", id);
        assertUnauthorized(() -> service.change(actor(id, "ADMIN", 0), "ADMIN",
                OLD_PASSWORD, "new-password-456"));
    }

    @Test
    void rejectsInvalidNewPasswords() {
        long id = employee("password-invalid", 0, 0);
        var actor = actor(id, "ADMIN", 0);

        assertInvalid(() -> service.change(actor, "ADMIN", OLD_PASSWORD, "short"));
        assertInvalid(() -> service.change(actor, "ADMIN", OLD_PASSWORD, "x".repeat(73)));
        assertInvalid(() -> service.change(actor, "ADMIN", OLD_PASSWORD, OLD_PASSWORD));
        assertInvalid(() -> service.change(actor, "ADMIN", OLD_PASSWORD, "中文密码中文"));
    }

    private long employee(String username, int tokenVersion, int mustChangePassword) {
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope,
                                          status, token_version, must_change_password)
                VALUES (?, ?, '测试员工', 'ALL', 'ENABLED', ?, ?)
                """, username, passwords.encode(OLD_PASSWORD), tokenVersion, mustChangePassword);
        return jdbc.queryForObject("SELECT id FROM sys_employee WHERE username=?", Long.class, username);
    }

    private static ActorContext actor(long id, String entryType, int tokenVersion) {
        return new ActorContext(id, entryType, "STORE".equals(entryType) ? 5L : null,
                null, tokenVersion, false);
    }

    private static void assertUnauthorized(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40100));
    }

    private static void assertInvalid(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40001));
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run();
    }
}
