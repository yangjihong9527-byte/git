package com.yunchi.rc.auth;

import com.yunchi.rc.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;

@Service
public class EmployeePasswordService {
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwords;
    private final TokenRevocationService revocations;
    private final TransactionTemplate transaction;

    public EmployeePasswordService(JdbcTemplate jdbc, BCryptPasswordEncoder passwords,
                                   TokenRevocationService revocations,
                                   PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.revocations = revocations;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public void change(ActorContext actor, String expectedEntryType,
                       String oldPassword, String newPassword) {
        if (actor == null || !expectedEntryType.equals(actor.entryType())) {
            throw unauthorized();
        }
        if (oldPassword == null || oldPassword.isEmpty() || oldPassword.length() > 256
                || newPassword == null
                || newPassword.codePointCount(0, newPassword.length()) < 12 || newPassword.length() > 72
                || newPassword.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BizException(40001, "参数校验失败");
        }
        transaction.executeWithoutResult(status -> changeLocked(actor, oldPassword, newPassword));
    }

    private void changeLocked(ActorContext actor, String oldPassword, String newPassword) {
        var rows = jdbc.query("""
                SELECT password_hash, status, deleted_at, token_version
                FROM sys_employee WHERE id=? FOR UPDATE
                """, (rs, row) -> new EmployeePassword(rs.getString("password_hash"),
                rs.getString("status"), rs.getTimestamp("deleted_at") != null,
                rs.getInt("token_version")), actor.uid());
        if (rows.size() != 1) {
            throw unauthorized();
        }
        EmployeePassword employee = rows.get(0);
        if (!"ENABLED".equals(employee.status()) || employee.deleted()
                || employee.tokenVersion() != actor.tokenVersion()
                || !passwords.matches(oldPassword, employee.passwordHash())) {
            throw unauthorized();
        }
        if (oldPassword.equals(newPassword)
                || passwords.matches(newPassword, employee.passwordHash())) {
            throw new BizException(40001, "新密码不能与当前密码相同");
        }
        String encoded = passwords.encode(newPassword);
        int updated = jdbc.update("""
                UPDATE sys_employee
                SET password_hash=?, must_change_password=0, token_version=token_version+1
                WHERE id=? AND token_version=?
                """, encoded, actor.uid(), actor.tokenVersion());
        if (updated != 1) {
            throw unauthorized();
        }
        revocations.evictEmployee(actor.uid());
    }

    private static BizException unauthorized() {
        return new BizException(40100, "登录已失效");
    }

    private record EmployeePassword(String passwordHash, String status, boolean deleted,
                                    int tokenVersion) {
    }
}
