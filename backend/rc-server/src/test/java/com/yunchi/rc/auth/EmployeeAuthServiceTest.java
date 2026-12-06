package com.yunchi.rc.auth;

import com.yunchi.rc.common.exception.BizException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class EmployeeAuthServiceTest {
    @Test
    void acceptsOnlyEnabledEmployeeInMatchingEntryAndIssuesIdentityToken() {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            var jwt = new JwtIssuer("test:" + Base64.getEncoder().encodeToString(
                    "employee-auth-test-secret-0123456789012345".getBytes(StandardCharsets.UTF_8)),
                    "test", Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC));
            var service = new EmployeeAuthService(jdbc, jwt, new BCryptPasswordEncoder(12));

            long storeId = addEmployee(jdbc, "store-clerk", "STORE_STAFF", "STORE", 5L, null, false);
            var storeLogin = service.login(" store-clerk ", "strong-test-password", "STORE");
            assertThat(storeLogin.employeeId()).isEqualTo(storeId);
            assertThat(storeLogin.mustChangePassword()).isFalse();
            assertThat(jwt.verify(storeLogin.accessToken()))
                    .isEqualTo(new JwtIssuer.Identity(storeId, "STORE", 5L, null, 0));
            assertThat(jdbc.queryForObject("SELECT last_login_at FROM sys_employee WHERE id=?", Object.class, storeId))
                    .isNotNull();

            long adminId = addEmployee(jdbc, "first-admin", "ADMIN", "ALL", null, null, true);
            var adminLogin = service.login("first-admin", "strong-test-password", "ADMIN");
            assertThat(adminLogin.employeeId()).isEqualTo(adminId);
            assertThat(adminLogin.mustChangePassword()).isTrue();
            assertThat(jwt.verify(adminLogin.accessToken()).entryType()).isEqualTo("ADMIN");

            assertUnauthorized(() -> service.login("store-clerk", "wrong", "STORE"));
            assertUnauthorized(() -> service.login("missing", "strong-test-password", "STORE"));
            assertUnauthorized(() -> service.login("store-clerk", "strong-test-password", "ADMIN"));
            assertUnauthorized(() -> service.login("first-admin", "strong-test-password", "STORE"));
            jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) SELECT ?, id FROM sys_role WHERE role_code='OPERATOR'", storeId);
            jdbc.update("UPDATE sys_employee SET data_scope='ALL' WHERE id=?", storeId);
            assertThat(jwt.verify(service.login("store-clerk", "strong-test-password", "STORE")
                    .accessToken()).entryType()).isEqualTo("STORE");
            assertThat(jwt.verify(service.login("store-clerk", "strong-test-password", "ADMIN")
                    .accessToken()).entryType()).isEqualTo("ADMIN");
            jdbc.update("UPDATE sys_employee SET status='DISABLED' WHERE id=?", storeId);
            assertUnauthorized(() -> service.login("store-clerk", "strong-test-password", "STORE"));
            jdbc.update("UPDATE sys_employee SET status='ENABLED', deleted_at=CURRENT_TIMESTAMP WHERE id=?", storeId);
            assertUnauthorized(() -> service.login("store-clerk", "strong-test-password", "STORE"));
        }
    }

    private static long addEmployee(JdbcTemplate jdbc, String username, String role, String scope,
                                    Long storeId, String cityCode, boolean mustChangePassword) {
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope, store_id,
                                          city_code, must_change_password)
                VALUES (?, ?, '测试员工', ?, ?, ?, ?)
                """, username, new BCryptPasswordEncoder(12).encode("strong-test-password"), scope,
                storeId, cityCode, mustChangePassword);
        long id = jdbc.queryForObject("SELECT id FROM sys_employee WHERE username=?", Long.class, username);
        jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) SELECT ?, id FROM sys_role WHERE role_code=?",
                id, role);
        return id;
    }

    private static void assertUnauthorized(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .hasMessage("用户名或密码错误")
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40100));
    }
}
