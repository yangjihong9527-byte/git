package com.yunchi.rc.auth;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class M1SeedMigrationTest {

    @Test
    void seedsRolesPermissionsAndTheirAssignments() {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(3);
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            var jdbc = new JdbcTemplate(source);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_role")).isEqualTo(6);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_permission")).isEqualTo(36);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_role WHERE built_in=1 AND status='ENABLED'"))
                    .isEqualTo(6);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_role WHERE role_code='USER'"))
                    .isZero();
            Map<String, Integer> expectedGrants = Map.of(
                    "STORE_STAFF", 11, "STORE_MANAGER", 14, "OPERATOR", 16,
                    "RISK", 8, "FINANCE", 14, "ADMIN", 27);
            expectedGrants.forEach((role, expected) -> assertThat(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM sys_role_permission rp
                    JOIN sys_role r ON r.id=rp.role_id WHERE r.role_code=?
                    """, Integer.class, role)).as("%s grants", role).isEqualTo(expected));
            assertThat(hasPermission(jdbc, "ADMIN", "EMPLOYEE_MANAGE_EXECUTE")).isTrue();
            assertThat(hasPermission(jdbc, "ADMIN", "SENSITIVE_VIEW")).isTrue();
            assertThat(hasPermission(jdbc, "RISK", "SENSITIVE_VIEW")).isTrue();
            assertThat(hasPermission(jdbc, "OPERATOR", "REFUND_EXECUTE")).isFalse();
            assertThat(hasPermission(jdbc, "FINANCE", "SENSITIVE_VIEW")).isFalse();
            assertThat(hasPermission(jdbc, "ADMIN", "ORDER_PICKUP_EXECUTE")).isFalse();
        }
    }

    private static int count(JdbcTemplate jdbc, String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private static boolean hasPermission(JdbcTemplate jdbc, String role, String permission) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_role_permission rp
                JOIN sys_role r ON r.id=rp.role_id
                JOIN sys_permission p ON p.id=rp.permission_id
                WHERE r.role_code=? AND p.permission_code=?
                """, Integer.class, role, permission) == 1;
    }
}
