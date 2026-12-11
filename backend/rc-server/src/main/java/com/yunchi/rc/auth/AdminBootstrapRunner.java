package com.yunchi.rc.auth;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Environment environment;
    private final AuditWriter audit;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(12);

    public AdminBootstrapRunner(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                Environment environment, AuditWriter audit) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.environment = environment;
        this.audit = audit;
    }

    @Override
    public void run(ApplicationArguments args) {
        transaction.executeWithoutResult(status -> bootstrap());
    }

    private void bootstrap() {
        Long adminRoleId = jdbc.queryForObject("""
                SELECT id FROM sys_role
                WHERE role_code='ADMIN' AND status='ENABLED' AND deleted_at IS NULL
                FOR UPDATE
                """, Long.class);
        Integer adminCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_employee e
                JOIN sys_employee_role er ON er.employee_id=e.id
                WHERE er.role_id=? AND e.status='ENABLED' AND e.deleted_at IS NULL
                """, Integer.class, adminRoleId);
        if (adminCount != null && adminCount > 0) {
            log.info("An enabled administrator already exists; bootstrap skipped");
            return;
        }

        String username = environment.getProperty("RC_BOOTSTRAP_ADMIN_USERNAME");
        String password = environment.getProperty("RC_BOOTSTRAP_ADMIN_PASSWORD");
        if (!StringUtils.hasText(username) && !StringUtils.hasText(password)) {
            log.warn("No enabled administrator exists; bootstrap variables are absent");
            return;
        }
        if (!StringUtils.hasText(username)) {
            throw new IllegalStateException("RC_BOOTSTRAP_ADMIN_USERNAME is required");
        }
        if (!StringUtils.hasText(password)) {
            throw new IllegalStateException("RC_BOOTSTRAP_ADMIN_PASSWORD is required");
        }
        if (password.codePointCount(0, password.length()) < 12) {
            throw new IllegalStateException("RC_BOOTSTRAP_ADMIN_PASSWORD must have at least 12 characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("RC_BOOTSTRAP_ADMIN_PASSWORD exceeds bcrypt's 72-byte limit");
        }

        String realName = environment.getProperty("RC_BOOTSTRAP_ADMIN_REAL_NAME", "管理员");
        if (!StringUtils.hasText(realName)) {
            realName = "管理员";
        }
        jdbc.update("""
                INSERT INTO sys_employee (username, password_hash, real_name, data_scope, status, must_change_password)
                VALUES (?, ?, ?, 'ALL', 'ENABLED', 1)
                """, username.trim(), passwords.encode(password), realName);
        Long employeeId = jdbc.queryForObject("SELECT id FROM sys_employee WHERE username=?", Long.class,
                username.trim());
        jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) VALUES (?, ?)", employeeId,
                adminRoleId);
        audit.write(AuditAction.BOOTSTRAP_ADMIN, employeeId, null, null,
                Map.of("mustChangePassword", true));
        log.info("First administrator created; password change required");
    }
}
