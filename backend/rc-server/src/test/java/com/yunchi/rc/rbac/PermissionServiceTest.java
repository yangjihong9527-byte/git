package com.yunchi.rc.rbac;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class PermissionServiceTest {

    @Test
    void unionsRolesByEntryAndRefreshesCacheWhenRoleVersionChanges() throws Exception {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
             GenericContainer<?> redisServer = new GenericContainer<>(DockerImageName.parse("redis:7"))
                     .withExposedPorts(6379)) {
            mysql.start();
            redisServer.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO sys_employee (username, password_hash, real_name, data_scope, store_id)
                    VALUES ('rbac-test', 'unused-test-hash', '测试员工', 'ALL', 5)
                    """);
            long employeeId = jdbc.queryForObject(
                    "SELECT id FROM sys_employee WHERE username='rbac-test'", Long.class);
            jdbc.update("""
                    INSERT INTO sys_employee_role (employee_id, role_id)
                    SELECT ?, id FROM sys_role WHERE role_code IN ('OPERATOR', 'RISK', 'STORE_STAFF')
                    """, employeeId);

            var redisFactory = new LettuceConnectionFactory(redisServer.getHost(),
                    redisServer.getMappedPort(6379));
            redisFactory.afterPropertiesSet();
            redisFactory.start();
            try {
                var redis = new StringRedisTemplate(redisFactory);
                redis.afterPropertiesSet();
                var cache = new PermissionCache(redis, new ObjectMapper());
                var permissions = new PermissionService(jdbc, cache);
                var admin = new ActorContext(employeeId, "ADMIN", 5L, null, 0, false);
                var store = new ActorContext(employeeId, "STORE", 5L, null, 0, false);

                assertThat(permissions.hasPermission(admin, "REALNAME_REVIEW_APPROVE")).isTrue();
                assertThat(permissions.hasPermission(admin, "ORDER_ACCEPT_EXECUTE")).isFalse();
                assertThat(permissions.hasPermission(admin, "REFUND_EXECUTE")).isFalse();
                assertThat(permissions.hasPermission(store, "ORDER_ACCEPT_EXECUTE")).isTrue();
                assertThat(permissions.hasPermission(store, "REALNAME_REVIEW_APPROVE")).isFalse();

                jdbc.update("""
                        INSERT INTO sys_role (role_code, role_name, built_in)
                        VALUES ('CUSTOM_RBAC_TEST', '测试自建角色', 0)
                        """);
                long customRoleId = jdbc.queryForObject(
                        "SELECT id FROM sys_role WHERE role_code='CUSTOM_RBAC_TEST'", Long.class);
                jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) VALUES (?, ?)",
                        employeeId, customRoleId);
                jdbc.update("""
                        INSERT INTO sys_role_permission (role_id, permission_id)
                        SELECT ?, id FROM sys_permission WHERE permission_code='CONFIG_MANAGE_EXECUTE'
                        """, customRoleId);
                assertThat(permissions.hasPermission(admin, "CONFIG_MANAGE_EXECUTE")).isTrue();

                jdbc.update("""
                        DELETE rp FROM sys_role_permission rp
                        JOIN sys_permission p ON p.id=rp.permission_id
                        WHERE rp.role_id=? AND p.permission_code='CONFIG_MANAGE_EXECUTE'
                        """, customRoleId);
                jdbc.update("UPDATE sys_role SET version=version+1 WHERE id=?", customRoleId);

                assertThat(permissions.hasPermission(admin, "CONFIG_MANAGE_EXECUTE")).isFalse();
            } finally {
                redisFactory.destroy();
            }
        }
    }

    @Test
    void fallsBackToDatabaseWhenPermissionCacheIsUnavailable() {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO sys_employee (username, password_hash, real_name, data_scope, store_id)
                    VALUES ('rbac-cache-down', 'unused-test-hash', '测试员工', 'ALL', 5)
                    """);
            long employeeId = jdbc.queryForObject(
                    "SELECT id FROM sys_employee WHERE username='rbac-cache-down'", Long.class);
            jdbc.update("""
                    INSERT INTO sys_employee_role (employee_id, role_id)
                    SELECT ?, id FROM sys_role WHERE role_code='RISK'
                    """, employeeId);

            var redis = mock(StringRedisTemplate.class);
            when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("redis down"));
            var permissions = new PermissionService(jdbc, new PermissionCache(redis, new ObjectMapper()));
            var actor = new ActorContext(employeeId, "ADMIN", 5L, null, 0, false);

            assertThat(permissions.hasPermission(actor, "REALNAME_REVIEW_APPROVE")).isTrue();
            assertThat(permissions.hasPermission(actor, "REFUND_EXECUTE")).isFalse();
        }
    }
}
