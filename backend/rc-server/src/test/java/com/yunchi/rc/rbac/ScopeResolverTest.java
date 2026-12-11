package com.yunchi.rc.rbac;

import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.common.exception.BizException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class ScopeResolverTest {
    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private JdbcTemplate jdbc;
    private ScopeResolver resolver;

    @BeforeAll
    void migrateDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
        resolver = new ScopeResolver(jdbc);
    }

    @BeforeEach
    void resetFixtures() {
        jdbc.update("DELETE FROM sys_employee_role");
        jdbc.update("DELETE FROM sys_employee");
        jdbc.update("DELETE FROM sys_role WHERE built_in=0");
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void resolvesSelfStoreAllAndDualEntry() {
        assertScope(resolver.resolve(actor(42, "USER", null)), ScopeType.SELF, 42L, null);

        long staff = employee("scope-staff", "STORE", 5L, "STORE_STAFF");
        assertScope(resolver.resolve(actor(staff, "STORE", 5L)), ScopeType.STORE, null, 5L);

        long manager = employee("scope-manager", "STORE", 5L, "STORE_MANAGER");
        assertScope(resolver.resolve(actor(manager, "STORE", 5L)), ScopeType.STORE, null, 5L);

        long admin = employee("scope-admin", "ALL", null, "OPERATOR");
        assertScope(resolver.resolve(actor(admin, "ADMIN", null)), ScopeType.ALL, null, null);

        long dual = employee("scope-dual", "ALL", 5L, "ADMIN", "STORE_STAFF");
        assertScope(resolver.resolve(actor(dual, "ADMIN", null)), ScopeType.ALL, null, null);
        assertScope(resolver.resolve(actor(dual, "STORE", 5L)), ScopeType.STORE, null, 5L);
    }

    @Test
    void rejectsInconsistentOrInvalidScope() {
        long mismatch = employee("scope-mismatch", "ALL", 5L, "STORE_STAFF");
        assertUnavailable(() -> resolver.resolve(actor(mismatch, "STORE", 5L)));

        long city = employee("scope-city", "CITY", null, "ADMIN");
        assertUnavailable(() -> resolver.resolve(actor(city, "ADMIN", null)));

        long noRole = employee("scope-no-role", "ALL", null);
        assertUnavailable(() -> resolver.resolve(actor(noRole, "ADMIN", null)));

        long customOnly = employee("scope-custom-only", "ALL", null);
        jdbc.update("INSERT INTO sys_role (role_code, role_name, built_in) VALUES ('CUSTOM_SCOPE_TEST', '测试自建', 0)");
        jdbc.update("""
                INSERT INTO sys_employee_role (employee_id, role_id)
                SELECT ?, id FROM sys_role WHERE role_code='CUSTOM_SCOPE_TEST'
                """, customOnly);
        assertUnavailable(() -> resolver.resolve(actor(customOnly, "ADMIN", null)));

        long storeMismatch = employee("scope-store-mismatch", "STORE", 5L, "STORE_STAFF");
        assertInvalidToken(() -> resolver.resolve(actor(storeMismatch, "STORE", 6L)));

        long disabled = employee("scope-disabled", "ALL", null, "ADMIN");
        jdbc.update("UPDATE sys_employee SET status='DISABLED' WHERE id=?", disabled);
        assertInvalidToken(() -> resolver.resolve(actor(disabled, "ADMIN", null)));

        long deleted = employee("scope-deleted", "ALL", null, "ADMIN");
        jdbc.update("UPDATE sys_employee SET deleted_at=CURRENT_TIMESTAMP WHERE id=?", deleted);
        assertInvalidToken(() -> resolver.resolve(actor(deleted, "ADMIN", null)));
    }

    @Test
    void goldenSampleQueryFiltersByScope() {
        long first = employee("scope-sample-1", "STORE", 1L, "STORE_STAFF");
        long second = employee("scope-sample-2", "STORE", 2L, "STORE_STAFF");
        var query = new ScopeSampleQuery(jdbc);

        assertThat(query.employeeIds(ScopeContext.all())).contains(first, second);
        assertThat(query.employeeIds(ScopeContext.store(1L))).containsExactly(first);
        assertThat(query.employeeIds(ScopeContext.self(second))).containsExactly(second);
    }

    private long employee(String username, String scope, Long storeId, String... roles) {
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope,
                                          store_id, status, must_change_password)
                VALUES (?, 'unused-test-hash', '测试员工', ?, ?, 'ENABLED', 0)
                """, username, scope, storeId);
        long id = jdbc.queryForObject("SELECT id FROM sys_employee WHERE username=?", Long.class, username);
        for (String role : roles) {
            jdbc.update("""
                    INSERT INTO sys_employee_role (employee_id, role_id)
                    SELECT ?, id FROM sys_role WHERE role_code=?
                    """, id, role);
        }
        return id;
    }

    private static ActorContext actor(long uid, String entryType, Long storeId) {
        return new ActorContext(uid, entryType, storeId, null, 0, false);
    }

    private static void assertScope(ScopeContext scope, ScopeType type, Long userId, Long storeId) {
        assertThat(scope.type()).isEqualTo(type);
        assertThat(scope.userId()).isEqualTo(userId);
        assertThat(scope.storeId()).isEqualTo(storeId);
    }

    private static void assertUnavailable(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(50000));
    }

    private static void assertInvalidToken(ThrowingCall call) {
        assertThatThrownBy(call::run).isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    @FunctionalInterface
    private interface ThrowingCall {
        void run();
    }
}
