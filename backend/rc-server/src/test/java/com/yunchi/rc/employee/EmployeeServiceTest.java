package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.audit.SensitiveMasker;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.TokenRevocationService;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class EmployeeServiceTest {
    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);
    private final TokenRevocationService revocations = mock(TokenRevocationService.class);
    private final AuditWriter audit = mock(AuditWriter.class);
    private JdbcTemplate jdbc;
    private EmployeeService employees;
    private long storeId;

    @BeforeAll
    void migrateDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
    }

    @BeforeEach
    void resetFixtures() {
        reset(revocations, audit);
        jdbc.update("DELETE FROM sys_employee_role");
        jdbc.update("DELETE FROM sys_employee");
        jdbc.update("DELETE FROM store");
        jdbc.update("INSERT INTO store (store_no, name, city_code, address, status) "
                + "VALUES ('T6A-STORE', '验收门店', '310000', '验收地址', 'ENABLED')");
        storeId = jdbc.queryForObject("SELECT id FROM store WHERE store_no='T6A-STORE'", Long.class);
        employees = new EmployeeService(jdbc, passwords, revocations, audit, new SensitiveMasker(),
                new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void createsBcryptEmployeeWithFirstLoginChangeAndMaskedPhone() throws Exception {
        var result = create("new.staff", List.of("STORE_STAFF"), "STORE", storeId, null);
        var row = jdbc.queryForMap("SELECT password_hash, must_change_password, data_scope, store_id "
                + "FROM sys_employee WHERE id=?", result.id());
        String hash = (String) row.get("password_hash");

        assertThat(passwords.matches("initial-pass-123", hash)).isTrue();
        assertThat(row.get("must_change_password")).isEqualTo(1);
        assertThat(row.get("data_scope")).isEqualTo("STORE");
        assertThat(row.get("store_id")).isEqualTo(storeId);
        assertThat(result.phone()).isEqualTo("138****8000");
        assertThat(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(result))
                .doesNotContain("passwordHash").doesNotContain(hash);
    }

    @Test
    void filtersEmployeesAndExcludesSoftDeletedRows() {
        var alice = create("alice.staff", List.of("STORE_STAFF"), "STORE", storeId, null);
        create("bob.staff", List.of("STORE_STAFF"), "STORE", storeId, null);
        var deleted = create("old.staff", List.of("STORE_STAFF"), "STORE", storeId, null);
        employees.delete(deleted.id(), actor(900));

        var page = employees.list(1, 20, null, "ENABLED", storeId, "STORE_STAFF");
        var filtered = employees.list(1, 20, "alice", "ENABLED", storeId, "STORE_STAFF");

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.list()).extracting(EmployeeService.EmployeeView::username)
                .containsExactlyInAnyOrder("alice.staff", "bob.staff");
        assertThat(filtered.total()).isEqualTo(1);
        assertThat(filtered.list()).extracting(EmployeeService.EmployeeView::id)
                .containsExactly(alice.id());
    }

    @Test
    void recomputesScopeAndRevokesTokensWhenRolesChangeWithVersionCheck() {
        var staff = create("role.change", List.of("STORE_STAFF"), "STORE", storeId, null);
        var update = new EmployeeService.UpdateRequest("角色变更", "13800138001", "ALL",
                null, null, List.of("ADMIN"), "ENABLED", staff.version());

        var result = employees.update(staff.id(), update, actor(900));
        var row = jdbc.queryForMap("SELECT data_scope, token_version, version FROM sys_employee WHERE id=?",
                staff.id());

        assertThat(result.dataScope()).isEqualTo("ALL");
        assertThat(result.roleCodes()).containsExactly("ADMIN");
        assertThat(row.get("data_scope")).isEqualTo("ALL");
        assertThat(row.get("token_version")).isEqualTo(1);
        assertThat(row.get("version")).isEqualTo(1);
        verify(revocations).evictEmployee(staff.id());

        var stale = new EmployeeService.UpdateRequest("角色变更", "13800138001", "ALL",
                null, null, List.of("ADMIN"), "ENABLED", 0);
        assertThatThrownBy(() -> employees.update(staff.id(), stale, actor(900)))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40900));
    }

    @Test
    void preventsSelfChangesAndRemovalOfLastEnabledAdmin() {
        var admin = create("sole.admin", List.of("ADMIN"), "ALL", null, null);
        var self = actor(admin.id());
        var disableSelf = new EmployeeService.UpdateRequest("系统管理员", null, "ALL",
                null, null, List.of("ADMIN"), "DISABLED", admin.version());
        var removeAdminRole = new EmployeeService.UpdateRequest("系统管理员", null, "ALL",
                null, null, List.of("OPERATOR"), "ENABLED", admin.version());

        assertConflict(() -> employees.update(admin.id(), disableSelf, self));
        assertConflict(() -> employees.delete(admin.id(), self));
        assertConflict(() -> employees.update(admin.id(), removeAdminRole, actor(900)));
        assertConflict(() -> employees.delete(admin.id(), actor(900)));
    }

    @Test
    void softDeleteDisablesEmployeeIncrementsTokenAndEvictsSessions() {
        var staff = create("soft.delete", List.of("STORE_STAFF"), "STORE", storeId, null);

        employees.delete(staff.id(), actor(900));
        var row = jdbc.queryForMap("SELECT status, deleted_at, token_version, version "
                + "FROM sys_employee WHERE id=?", staff.id());

        assertThat(row.get("status")).isEqualTo("DISABLED");
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row.get("token_version")).isEqualTo(1);
        assertThat(row.get("version")).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_employee_role WHERE employee_id=?",
                Integer.class, staff.id())).isZero();
        verify(revocations).evictEmployee(staff.id());
    }

    private EmployeeService.EmployeeView create(String username, List<String> roles,
                                                 String scope, Long employeeStoreId, String status) {
        var request = new EmployeeService.CreateRequest(username, "initial-pass-123", "测试员工",
                "13800138000", scope, employeeStoreId, null, roles, status);
        return employees.create(request, actor(900));
    }

    private static ActorContext actor(long id) {
        return new ActorContext(id, "ADMIN", null, null, 0, false);
    }

    private static void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40900));
    }
}
