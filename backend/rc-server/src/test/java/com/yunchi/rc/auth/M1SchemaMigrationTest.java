package com.yunchi.rc.auth;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class M1SchemaMigrationTest {

    @Test
    void migratesM1SchemaAndAllowsPhoneReuse() {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())
                    .locations("classpath:db/migration")
                    .target(MigrationVersion.fromVersion("2"))
                    .load();

            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var connection = mysql.createConnection("")) {
                var metadata = connection.getMetaData();
                for (String table : new String[]{"user", "sys_employee", "sys_role", "sys_permission",
                        "sys_role_permission", "sys_employee_role", "operation_log"}) {
                    try (var tables = metadata.getTables(null, null, table, null)) {
                        assertThat(tables.next()).as("table %s exists", table).isTrue();
                    }
                }

                assertIndex(connection, "user", "uk_openid", false, "openid");
                assertIndex(connection, "user", "idx_phone", true, "phone");
                assertIndex(connection, "user", "idx_status", true, "status");
                assertIndex(connection, "sys_employee", "uk_username", false, "username");
                assertIndex(connection, "sys_employee", "idx_store_status", true, "store_id", "status");
                assertIndex(connection, "sys_employee", "idx_city_status", true, "city_code", "status");
                assertIndex(connection, "sys_role", "uk_role_code", false, "role_code");
                assertIndex(connection, "sys_permission", "uk_permission_code", false, "permission_code");
                assertIndex(connection, "sys_permission", "idx_resource_action", true, "resource", "action");
                assertIndex(connection, "sys_role_permission", "uk_role_permission", false, "role_id", "permission_id");
                assertIndex(connection, "sys_role_permission", "idx_permission", true, "permission_id");
                assertIndex(connection, "sys_employee_role", "uk_employee_role", false, "employee_id", "role_id");
                assertIndex(connection, "sys_employee_role", "idx_role", true, "role_id");
                assertIndex(connection, "operation_log", "idx_operator", true, "operator_type", "operator_id", "created_at");
                assertIndex(connection, "operation_log", "idx_resource", true, "resource_type", "resource_id", "created_at");
                assertIndex(connection, "operation_log", "idx_created", true, "created_at");

                Map<String, String> columns = new java.util.HashMap<>();
                try (var result = metadata.getColumns(null, null, "user", "phone")) {
                    assertThat(result.next()).isTrue();
                    columns.put("type", result.getString("TYPE_NAME"));
                    columns.put("nullable", result.getString("IS_NULLABLE"));
                    columns.put("size", result.getString("COLUMN_SIZE"));
                }
                assertThat(columns).containsEntry("type", "VARCHAR")
                        .containsEntry("nullable", "YES").containsEntry("size", "20");

                try (var statement = connection.createStatement();
                     var openid = statement.executeQuery("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user' AND column_name='openid'")) {
                    assertThat(openid.next()).isTrue();
                    assertThat(openid.getString(1)).isEqualTo("utf8mb4_bin");
                }

                try (var statement = connection.createStatement()) {
                    statement.executeUpdate("INSERT INTO `user` (openid, phone) VALUES ('OpenIdA', '13800000000'), ('OpenIdB', '13800000000')");
                    try (var rows = statement.executeQuery("SELECT COUNT(*) FROM `user` WHERE phone='13800000000'")) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getInt(1)).isEqualTo(2);
                    }
                }
            }
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static void assertIndex(Connection connection, String table, String index,
                                    boolean nonUnique, String... columns)
            throws SQLException {
        Map<Integer, String> actualColumns = new TreeMap<>();
        try (var indexes = connection.getMetaData().getIndexInfo(null, null, table, false, false)) {
            while (indexes.next()) {
                if (index.equals(indexes.getString("INDEX_NAME"))) {
                    assertThat(indexes.getBoolean("NON_UNIQUE"))
                            .as("%s.%s non-unique", table, index)
                            .isEqualTo(nonUnique);
                    actualColumns.put(indexes.getInt("ORDINAL_POSITION"), indexes.getString("COLUMN_NAME"));
                }
            }
        }
        assertThat(actualColumns.values()).as("%s.%s columns", table, index)
                .containsExactly(columns);
    }
}
