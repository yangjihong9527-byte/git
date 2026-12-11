package com.yunchi.rc.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.audit.OperationLogMapper;
import com.yunchi.rc.audit.SensitiveMasker;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
@ExtendWith(OutputCaptureExtension.class)
class AdminBootstrapTest {

    @Test
    void createsFirstAdminOnceAndAuditsWithoutPassword(CapturedOutput output) throws Exception {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            var env = new MockEnvironment();
            var transactionManager = new DataSourceTransactionManager(source);
            var sessionFactory = new SqlSessionFactoryBean();
            sessionFactory.setDataSource(source);
            sessionFactory.setMapperLocations(new ClassPathResource("mapper/OperationLogMapper.xml"));
            sessionFactory.afterPropertiesSet();
            var mapper = new SqlSessionTemplate(sessionFactory.getObject()).getMapper(OperationLogMapper.class);
            var audit = new AuditWriter(mapper, new SensitiveMasker(), new ObjectMapper(),
                    new ClientIpResolver(env), transactionManager);
            var runner = new AdminBootstrapRunner(jdbc, transactionManager, env, audit);

            runner.run(null);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isZero();

            env.setProperty("RC_BOOTSTRAP_ADMIN_USERNAME", "first-admin");
            assertThatThrownBy(() -> runner.run(null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("RC_BOOTSTRAP_ADMIN_PASSWORD");
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isZero();

            env.setProperty("RC_BOOTSTRAP_ADMIN_PASSWORD", "too-short");
            assertThatThrownBy(() -> runner.run(null))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("at least 12");
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isZero();

            env.setProperty("RC_BOOTSTRAP_ADMIN_PASSWORD", "very-long-secret-123");
            env.setProperty("RC_BOOTSTRAP_ADMIN_REAL_NAME", "首位管理员");
            jdbc.execute("RENAME TABLE operation_log TO operation_log_disabled");
            assertThatThrownBy(() -> runner.run(null)).isInstanceOf(DataAccessException.class);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isZero();
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee_role")).isZero();
            jdbc.execute("RENAME TABLE operation_log_disabled TO operation_log");
            runner.run(null);

            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isEqualTo(1);
            var employee = jdbc.queryForMap("SELECT id, username, password_hash, real_name, data_scope, must_change_password FROM sys_employee");
            assertThat(employee.get("username")).isEqualTo("first-admin");
            assertThat(employee.get("real_name")).isEqualTo("首位管理员");
            assertThat(employee.get("data_scope")).isEqualTo("ALL");
            assertThat(((Number) employee.get("must_change_password")).intValue()).isEqualTo(1);
            assertThat(new BCryptPasswordEncoder(12).matches("very-long-secret-123", (String) employee.get("password_hash")))
                    .isTrue();
            assertThat((String) employee.get("password_hash")).startsWith("$2a$12$");
            assertThat(count(jdbc, """
                    SELECT COUNT(*) FROM sys_employee_role er JOIN sys_role r ON r.id=er.role_id
                    WHERE er.employee_id=? AND r.role_code='ADMIN'
                    """, employee.get("id"))).isEqualTo(1);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM operation_log WHERE action_code='BOOTSTRAP_ADMIN' AND operator_type='SYSTEM' AND result='SUCCESS' AND resource_id=?", employee.get("id")))
                    .isEqualTo(1);
            String afterJson = jdbc.queryForObject("SELECT CAST(after_json AS CHAR) FROM operation_log", String.class);
            assertThat(new ObjectMapper().readTree(afterJson).get("mustChangePassword").asBoolean()).isTrue();
            assertThat(afterJson).doesNotContain("very-long-secret-123");

            env.setProperty("RC_BOOTSTRAP_ADMIN_USERNAME", "other-admin");
            env.setProperty("RC_BOOTSTRAP_ADMIN_PASSWORD", "another-long-secret");
            runner.run(null);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM sys_employee")).isEqualTo(1);
            assertThat(count(jdbc, "SELECT COUNT(*) FROM operation_log")).isEqualTo(1);
            assertThat(output.getAll()).doesNotContain("very-long-secret-123", "another-long-secret");
        }
    }

    private static int count(JdbcTemplate jdbc, String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }
}
