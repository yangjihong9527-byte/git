package com.yunchi.rc.auth;

import com.yunchi.rc.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

@Service
public final class EmployeeAuthService {
    private static final Set<String> STORE_ROLES = Set.of("STORE_STAFF", "STORE_MANAGER");
    private static final Set<String> ADMIN_ROLES = Set.of("OPERATOR", "RISK", "FINANCE", "ADMIN");
    private static final String DUMMY_HASH = new BCryptPasswordEncoder(12)
            .encode("no-such-employee-password");

    private final JdbcTemplate jdbc;
    private final JwtIssuer jwt;
    private final BCryptPasswordEncoder passwords;

    public EmployeeAuthService(JdbcTemplate jdbc, JwtIssuer jwt, BCryptPasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.jwt = jwt;
        this.passwords = passwords;
    }

    public LoginIdentity login(String username, String password, String entryType) {
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)
                || !("STORE".equals(entryType) || "ADMIN".equals(entryType))) {
            throw unauthorized();
        }
        String normalized = username.trim().toLowerCase(java.util.Locale.ROOT);
        List<Employee> rows = jdbc.query("""
                SELECT id, password_hash, status, deleted_at, data_scope, store_id, city_code,
                       token_version, must_change_password
                FROM sys_employee WHERE username=?
                """, (rs, rowNum) -> new Employee(rs.getLong("id"), rs.getString("password_hash"),
                        rs.getString("status"), rs.getTimestamp("deleted_at") != null,
                        rs.getString("data_scope"), rs.getObject("store_id", Long.class),
                        rs.getString("city_code"), rs.getInt("token_version"),
                        rs.getBoolean("must_change_password")), normalized);
        if (rows.size() != 1) {
            passwords.matches(password, DUMMY_HASH);
            throw unauthorized();
        }
        Employee employee = rows.get(0);
        boolean passwordMatches = passwords.matches(password, employee.passwordHash());
        if (!passwordMatches || !"ENABLED".equals(employee.status()) || employee.deleted()) {
            throw unauthorized();
        }
        Set<String> permitted = "STORE".equals(entryType) ? STORE_ROLES : ADMIN_ROLES;
        List<String> roles = jdbc.queryForList("""
                SELECT r.role_code FROM sys_employee_role er
                JOIN sys_role r ON r.id=er.role_id
                WHERE er.employee_id=? AND r.status='ENABLED' AND r.deleted_at IS NULL
                """, String.class, employee.id());
        if (roles.stream().noneMatch(permitted::contains)) {
            throw unauthorized();
        }
        if (("STORE".equals(entryType) && (!("STORE".equals(employee.scope())
                || "ALL".equals(employee.scope())) || employee.storeId() == null))
                || ("ADMIN".equals(entryType) && !"ALL".equals(employee.scope()))) {
            throw unauthorized();
        }
        var identity = new JwtIssuer.Identity(employee.id(), entryType, employee.storeId(),
                employee.cityCode(), employee.tokenVersion());
        String accessToken = jwt.issue(identity);
        jdbc.update("UPDATE sys_employee SET last_login_at=CURRENT_TIMESTAMP WHERE id=?", employee.id());
        return new LoginIdentity(employee.id(), accessToken, employee.mustChangePassword());
    }

    private static BizException unauthorized() {
        return new BizException(40100, "用户名或密码错误");
    }

    public record LoginIdentity(long employeeId, String accessToken, boolean mustChangePassword) {
    }

    private record Employee(long id, String passwordHash, String status, boolean deleted,
                            String scope, Long storeId, String cityCode, int tokenVersion,
                            boolean mustChangePassword) {
    }
}
