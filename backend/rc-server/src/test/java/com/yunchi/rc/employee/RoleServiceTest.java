package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditWriter;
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
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class RoleServiceTest {
    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private final AuditWriter audit = mock(AuditWriter.class);
    private JdbcTemplate jdbc;
    private RoleService roles;

    @BeforeAll
    void migrateDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(source);
    }

    @BeforeEach
    void resetFixtures() {
        reset(audit);
        jdbc.update("DELETE FROM sys_employee_role");
        jdbc.update("DELETE FROM sys_employee");
        jdbc.update("DELETE FROM sys_role_permission WHERE role_id IN "
                + "(SELECT id FROM sys_role WHERE built_in=0)");
        jdbc.update("DELETE FROM sys_role WHERE built_in=0");
        jdbc.update("UPDATE sys_permission SET status='ENABLED'");
        roles = new RoleService(jdbc, audit, new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void createsAndUpdatesCustomRoleWithEnabledPermissions() {
        var created = create("CUSTOM_AUDIT", "自定义审计", List.of("ORDER_VIEW"));
        var updated = roles.update(created.id(), new RoleService.UpdateRequest(
                "自定义订单审计", "只读订单", List.of("CONFIG_VIEW"), created.version()));

        assertThat(created.builtIn()).isFalse();
        assertThat(created.permissionCodes()).containsExactly("ORDER_VIEW");
        assertThat(updated.permissionCodes()).containsExactly("CONFIG_VIEW");
        assertThat(updated.version()).isEqualTo(1);
    }

    @Test
    void rejectsUnknownAndDisabledPermissionCodes() {
        assertInvalid(() -> create("CUSTOM_UNKNOWN", "未知权限", List.of("NO_SUCH_PERMISSION")));
        jdbc.update("UPDATE sys_permission SET status='DISABLED' WHERE permission_code='ORDER_VIEW'");
        assertInvalid(() -> create("CUSTOM_DISABLED", "停用权限", List.of("ORDER_VIEW")));
    }

    @Test
    void protectsBuiltInRolePermissionsAndDeletion() {
        long id = roleId("STORE_STAFF");
        var builtIn = roles.get(id);
        var changedPermissions = new RoleService.UpdateRequest(builtIn.roleName(), builtIn.description(),
                List.of("CONFIG_MANAGE_EXECUTE"), builtIn.version());

        assertConflict(() -> roles.update(id, changedPermissions));
        assertConflict(() -> roles.delete(id));
    }

    @Test
    void refusesToDeleteRoleAssignedToEmployee() {
        var role = create("CUSTOM_IN_USE", "正在使用", List.of("ORDER_VIEW"));
        jdbc.update("INSERT INTO sys_employee (username, password_hash, real_name, data_scope) "
                + "VALUES ('role-user', 'unused-test-hash', '测试员工', 'ALL')");
        long employeeId = jdbc.queryForObject(
                "SELECT id FROM sys_employee WHERE username='role-user'", Long.class);
        jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) VALUES (?, ?)",
                employeeId, role.id());

        assertConflict(() -> roles.delete(role.id()));
    }

    @Test
    void deletesRoleWhenOnlySoftDeletedEmployeesReferenceIt() {
        var role = create("CUSTOM_AFTER_LEAVE", "离职后清理", List.of("ORDER_VIEW"));
        jdbc.update("INSERT INTO sys_employee (username, password_hash, real_name, data_scope) "
                + "VALUES ('left-user', 'unused-test-hash', '离职员工', 'ALL')");
        long employeeId = jdbc.queryForObject(
                "SELECT id FROM sys_employee WHERE username='left-user'", Long.class);
        jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) VALUES (?, ?)",
                employeeId, role.id());
        jdbc.update("UPDATE sys_employee SET status='DISABLED', deleted_at=CURRENT_TIMESTAMP WHERE id=?",
                employeeId);

        roles.delete(role.id());

        assertThatThrownBy(() -> roles.get(role.id()))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40400));
    }

    @Test
    void filtersRoleListByKeywordAndStatus() {
        create("CUSTOM_FILTER", "关键词目标", List.of("ORDER_VIEW"));

        var page = roles.list(1, 10, "CUSTOM_FILTER", "ENABLED");

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.list()).extracting(RoleService.RoleView::roleCode)
                .containsExactly("CUSTOM_FILTER");
    }

    private RoleService.RoleView create(String code, String name, List<String> permissions) {
        return roles.create(new RoleService.CreateRequest(code, name, "T6b 验收角色", permissions));
    }

    private long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM sys_role WHERE role_code=?", Long.class, code);
    }

    private static void assertInvalid(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40001));
    }

    private static void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(40900));
    }
}
