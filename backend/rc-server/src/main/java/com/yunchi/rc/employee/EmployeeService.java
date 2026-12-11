package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.audit.SensitiveMasker;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

@Service
public class EmployeeService {
    private static final Set<String> STORE_ROLES = Set.of("STORE_STAFF", "STORE_MANAGER");
    private static final Set<String> ADMIN_ROLES = Set.of("OPERATOR", "RISK", "FINANCE", "ADMIN");
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_.-]{4,64}");
    private static final Pattern PHONE = Pattern.compile("1[3-9][0-9]{9}");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwords;
    private final TokenRevocationService revocations;
    private final AuditWriter audit;
    private final SensitiveMasker masker;
    private final TransactionTemplate transaction;

    public EmployeeService(JdbcTemplate jdbc, BCryptPasswordEncoder passwords,
                           TokenRevocationService revocations, AuditWriter audit,
                           SensitiveMasker masker, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.passwords = passwords;
        this.revocations = revocations;
        this.audit = audit;
        this.masker = masker;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public EmployeePage list(int page, int pageSize, String keyword, String status,
                             Long storeId, String roleCode) {
        if (page < 1 || pageSize < 1 || pageSize > 100 || !validStatusFilter(status)
                || (storeId != null && storeId < 1)) {
            throw invalid();
        }
        StringBuilder where = new StringBuilder(" WHERE e.deleted_at IS NULL");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(keyword)) {
            where.append(" AND (e.username LIKE ? OR e.real_name LIKE ?)");
            String pattern = "%" + keyword.trim() + "%";
            args.add(pattern);
            args.add(pattern);
        }
        if (StringUtils.hasText(status)) {
            where.append(" AND e.status=?");
            args.add(status);
        }
        if (storeId != null) {
            where.append(" AND e.store_id=?");
            args.add(storeId);
        }
        if (StringUtils.hasText(roleCode)) {
            where.append(" AND EXISTS (SELECT 1 FROM sys_employee_role er "
                    + "JOIN sys_role r ON r.id=er.role_id WHERE er.employee_id=e.id "
                    + "AND r.role_code=? AND r.deleted_at IS NULL)");
            args.add(roleCode);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_employee e" + where,
                Long.class, args.toArray());
        long offset = (long) (page - 1) * pageSize;
        List<EmployeeRow> rows = jdbc.query("""
                SELECT e.id, e.username, e.real_name, e.phone, e.data_scope, e.store_id,
                       e.city_code, e.status, e.must_change_password, e.last_login_at,
                       e.created_at, e.updated_at, e.version, e.deleted_at
                FROM sys_employee e
                """ + where + " ORDER BY e.created_at DESC, e.id DESC LIMIT ? OFFSET ?",
                (rs, row) -> mapEmployee(rs), append(args, pageSize, offset).toArray());
        Map<Long, List<String>> roles = rolesFor(rows.stream().map(EmployeeRow::id).toList());
        List<EmployeeView> values = rows.stream()
                .map(row -> toView(row, roles.getOrDefault(row.id(), List.of())))
                .toList();
        return new EmployeePage(values, total == null ? 0 : total, page, pageSize);
    }

    public EmployeeView get(long id) {
        EmployeeRow row = find(id, false);
        if (row.deletedAt() != null) {
            throw notFound();
        }
        return toView(row, roleCodes(id));
    }

    public EmployeeView create(CreateRequest request, ActorContext actor) {
        validateCreate(request);
        try {
            return transaction.execute(status -> createLocked(request, actor));
        } catch (DuplicateKeyException ex) {
            throw conflict();
        }
    }

    public EmployeeView update(long id, UpdateRequest request, ActorContext actor) {
        validateUpdate(id, request);
        try {
            return transaction.execute(status -> updateLocked(id, request, actor));
        } catch (DuplicateKeyException ex) {
            throw conflict();
        }
    }

    public void delete(long id, ActorContext actor) {
        if (id < 1) {
            throw invalid();
        }
        transaction.executeWithoutResult(status -> deleteLocked(id, actor));
    }

    private EmployeeView createLocked(CreateRequest request, ActorContext actor) {
        TreeSet<String> roleCodes = normalizeRoleCodes(request.roleCodes());
        List<RoleRef> roles = loadActiveRoles(roleCodes);
        ScopeValues scope = scopeValues(roleCodes);
        Long storeId = validateStore(scope.hasStoreRole(), request.storeId(), request.cityCode());
        String inputScope = validateInputScope(request.dataScope());
        String username = request.username().trim().toLowerCase(java.util.Locale.ROOT);
        String realName = request.realName().trim();
        String phone = normalizePhone(request.phone());
        String status = request.status() == null ? "ENABLED" : request.status();
        if (inputScope == null) {
            throw invalid();
        }
        jdbc.update("""
                INSERT INTO sys_employee
                    (username, password_hash, real_name, phone, data_scope, store_id, city_code,
                     status, must_change_password, token_version, version, created_by)
                VALUES (?, ?, ?, ?, ?, ?, NULL, ?, 1, 0, 0, ?)
                """, username, passwords.encode(request.password()), realName, phone,
                scope.dataScope(), storeId, status, actor.uid());
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        if (id == null) {
            throw unavailable();
        }
        bindRoles(id, roles);
        EmployeeView result = get(id);
        audit.write(AuditAction.EMPLOYEE_MANAGE_EXECUTE, id, null, null, auditView(result));
        return result;
    }

    private EmployeeView updateLocked(long id, UpdateRequest request, ActorContext actor) {
        List<Long> enabledAdmins = lockEnabledAdmins();
        EmployeeRow current = find(id, true);
        if (current.deletedAt() != null) {
            throw notFound();
        }
        List<String> oldRoles = roleCodes(id);
        TreeSet<String> newRoles = normalizeRoleCodes(request.roleCodes());
        List<RoleRef> roleRefs = loadActiveRoles(newRoles);
        ScopeValues scope = scopeValues(newRoles);
        Long storeId = validateStore(scope.hasStoreRole(), request.storeId(), request.cityCode());
        validateInputScope(request.dataScope());
        String status = request.status() == null ? current.status() : request.status();
        if (!"ENABLED".equals(status) && !"DISABLED".equals(status)) {
            throw invalid();
        }
        if (actor != null && actor.uid() == id && "DISABLED".equals(status)) {
            throw conflict();
        }
        String realName = request.realName().trim();
        String phone = normalizePhone(request.phone());
        boolean rolesChanged = !new TreeSet<>(oldRoles).equals(newRoles);
        boolean tokenChange = rolesChanged || !status.equals(current.status())
                || !scope.dataScope().equals(current.dataScope())
                || !Objects.equals(storeId, current.storeId());
        boolean currentAdmin = "ENABLED".equals(current.status()) && oldRoles.contains("ADMIN");
        boolean remainsAdmin = "ENABLED".equals(status) && newRoles.contains("ADMIN");
        if (currentAdmin && !remainsAdmin && enabledAdmins.size() <= 1) {
            throw conflict();
        }
        int updated = jdbc.update("""
                UPDATE sys_employee
                SET real_name=?, phone=?, data_scope=?, store_id=?, city_code=NULL, status=?,
                    token_version=token_version+?, version=version+1
                WHERE id=? AND version=? AND deleted_at IS NULL
                """, realName, phone, scope.dataScope(), storeId, status,
                tokenChange ? 1 : 0, id, request.version());
        if (updated != 1) {
            throw conflict();
        }
        if (rolesChanged) {
            jdbc.update("DELETE FROM sys_employee_role WHERE employee_id=?", id);
            bindRoles(id, roleRefs);
        }
        if (tokenChange) {
            revocations.evictEmployee(id);
        }
        EmployeeView result = get(id);
        audit.write(AuditAction.EMPLOYEE_MANAGE_EXECUTE, id, null,
                auditView(toView(current, oldRoles)), auditView(result));
        return result;
    }

    private void deleteLocked(long id, ActorContext actor) {
        List<Long> enabledAdmins = lockEnabledAdmins();
        EmployeeRow current = find(id, true);
        if (current.deletedAt() != null) {
            throw notFound();
        }
        if (actor != null && actor.uid() == id) {
            throw conflict();
        }
        List<String> roles = roleCodes(id);
        if ("ENABLED".equals(current.status()) && roles.contains("ADMIN") && enabledAdmins.size() <= 1) {
            throw conflict();
        }
        int updated = jdbc.update("""
                UPDATE sys_employee
                SET status='DISABLED', deleted_at=CURRENT_TIMESTAMP,
                    token_version=token_version+1, version=version+1
                WHERE id=? AND version=? AND deleted_at IS NULL
                """, id, current.version());
        if (updated != 1) {
            throw conflict();
        }
        jdbc.update("DELETE FROM sys_employee_role WHERE employee_id=?", id);
        revocations.evictEmployee(id);
        audit.write(AuditAction.EMPLOYEE_MANAGE_EXECUTE, id, null,
                auditView(toView(current, roles)),
                Map.of("status", "DISABLED", "deleted", true, "roleCodes", List.of()));
    }

    private EmployeeRow find(long id, boolean lock) {
        if (id < 1) {
            throw invalid();
        }
        String sql = """
                SELECT id, username, real_name, phone, data_scope, store_id, city_code,
                       status, must_change_password, last_login_at, created_at, updated_at,
                       version, deleted_at
                FROM sys_employee WHERE id=?
                """ + (lock ? " FOR UPDATE" : "");
        List<EmployeeRow> rows = jdbc.query(sql, (rs, row) -> mapEmployee(rs), id);
        if (rows.size() != 1) {
            throw notFound();
        }
        return rows.get(0);
    }

    private List<Long> lockEnabledAdmins() {
        return jdbc.query("""
                SELECT e.id
                FROM sys_employee e
                JOIN sys_employee_role er ON er.employee_id=e.id
                JOIN sys_role r ON r.id=er.role_id
                WHERE r.role_code='ADMIN' AND r.status='ENABLED' AND r.deleted_at IS NULL
                  AND e.status='ENABLED' AND e.deleted_at IS NULL
                ORDER BY e.id FOR UPDATE
                """, (rs, row) -> rs.getLong(1));
    }

    private TreeSet<String> normalizeRoleCodes(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw invalid();
        }
        TreeSet<String> codes = new TreeSet<>();
        for (String code : values) {
            if (code == null || !code.matches("[A-Z][A-Z0-9_]{2,31}") || !codes.add(code)) {
                throw invalid();
            }
        }
        return codes;
    }

    private List<RoleRef> loadActiveRoles(Set<String> roleCodes) {
        String marks = String.join(",", java.util.Collections.nCopies(roleCodes.size(), "?"));
        List<RoleRef> roles = jdbc.query("""
                SELECT id, role_code
                FROM sys_role
                WHERE role_code IN (
                """ + marks + ") AND status='ENABLED' AND deleted_at IS NULL FOR UPDATE",
                (rs, row) -> new RoleRef(rs.getLong("id"), rs.getString("role_code")), roleCodes.toArray());
        if (roles.size() != roleCodes.size()) {
            throw invalid();
        }
        return roles;
    }

    private ScopeValues scopeValues(Set<String> roleCodes) {
        boolean store = roleCodes.stream().anyMatch(STORE_ROLES::contains);
        boolean admin = roleCodes.stream().anyMatch(ADMIN_ROLES::contains);
        boolean custom = roleCodes.stream()
                .anyMatch(code -> !STORE_ROLES.contains(code) && !ADMIN_ROLES.contains(code));
        if ((!store && !admin) || (custom && !admin)) {
            throw invalid();
        }
        return new ScopeValues(admin ? "ALL" : "STORE", store);
    }

    private Long validateStore(boolean hasStoreRole, Long storeId, String cityCode) {
        if (StringUtils.hasText(cityCode)) {
            throw invalid();
        }
        if (!hasStoreRole) {
            if (storeId != null) {
                throw invalid();
            }
            return null;
        }
        if (storeId == null || storeId < 1) {
            throw invalid();
        }
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM store WHERE id=? AND status='ENABLED'", Integer.class, storeId);
        if (count == null || count != 1) {
            throw invalid();
        }
        return storeId;
    }

    private String validateInputScope(String value) {
        if (!"STORE".equals(value) && !"ALL".equals(value)) {
            throw invalid();
        }
        return value;
    }

    private void bindRoles(long employeeId, List<RoleRef> roles) {
        for (RoleRef role : roles) {
            jdbc.update("INSERT INTO sys_employee_role (employee_id, role_id) VALUES (?, ?)",
                    employeeId, role.id());
        }
    }

    private List<String> roleCodes(long employeeId) {
        return jdbc.queryForList("""
                SELECT r.role_code FROM sys_employee_role er
                JOIN sys_role r ON r.id=er.role_id
                WHERE er.employee_id=? ORDER BY r.role_code
                """, String.class, employeeId);
    }

    private Map<Long, List<String>> rolesFor(List<Long> employeeIds) {
        Map<Long, List<String>> result = new HashMap<>();
        if (employeeIds.isEmpty()) {
            return result;
        }
        String marks = String.join(",", java.util.Collections.nCopies(employeeIds.size(), "?"));
        List<EmployeeRole> values = jdbc.query("""
                SELECT er.employee_id, r.role_code
                FROM sys_employee_role er JOIN sys_role r ON r.id=er.role_id
                WHERE er.employee_id IN (
                """ + marks + ") ORDER BY er.employee_id, r.role_code",
                (rs, row) -> new EmployeeRole(rs.getLong("employee_id"), rs.getString("role_code")),
                employeeIds.toArray());
        for (EmployeeRole value : values) {
            result.computeIfAbsent(value.employeeId(), ignored -> new ArrayList<>()).add(value.roleCode());
        }
        return result;
    }

    private EmployeeView toView(EmployeeRow row, List<String> roles) {
        return new EmployeeView(row.id(), row.username(), row.realName(),
                masker.maskPhone(row.phone()), row.dataScope(), row.storeId(), row.cityCode(),
                List.copyOf(roles), row.status(), row.mustChangePassword(), format(row.lastLoginAt()),
                format(row.createdAt()), format(row.updatedAt()), row.version());
    }

    private Map<String, Object> auditView(EmployeeView value) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("username", value.username());
        fields.put("realName", value.realName());
        fields.put("phone", value.phone());
        fields.put("dataScope", value.dataScope());
        fields.put("storeId", value.storeId());
        fields.put("cityCode", value.cityCode());
        fields.put("roleCodes", value.roleCodes());
        fields.put("status", value.status());
        fields.put("mustChangePassword", value.mustChangePassword());
        return fields;
    }

    private EmployeeRow mapEmployee(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp deleted = rs.getTimestamp("deleted_at");
        return new EmployeeRow(rs.getLong("id"), rs.getString("username"), rs.getString("real_name"),
                rs.getString("phone"), rs.getString("data_scope"), rs.getObject("store_id", Long.class),
                rs.getString("city_code"), rs.getString("status"), rs.getBoolean("must_change_password"),
                localTime(rs.getTimestamp("last_login_at")), localTime(rs.getTimestamp("created_at")),
                localTime(rs.getTimestamp("updated_at")), rs.getInt("version"), localTime(deleted));
    }

    private static String normalizePhone(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String phone = value.trim();
        if (!PHONE.matcher(phone).matches()) {
            throw invalid();
        }
        return phone;
    }

    private static List<Object> append(List<Object> values, Object... additions) {
        List<Object> result = new ArrayList<>(values);
        result.addAll(List.of(additions));
        return result;
    }

    private static LocalDateTime localTime(Timestamp value) {
        return value == null ? null : value.toLocalDateTime();
    }

    private static String format(LocalDateTime value) {
        return value == null ? null : TIME.format(value);
    }

    private static boolean validStatusFilter(String status) {
        return status == null || status.isBlank() || "ENABLED".equals(status) || "DISABLED".equals(status);
    }

    private void validateCreate(CreateRequest request) {
        if (request == null || request.username() == null || request.password() == null
                || request.realName() == null || request.dataScope() == null) {
            throw invalid();
        }
        String username = request.username().trim();
        String password = request.password();
        String realName = request.realName().trim();
        int passwordBytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (!USERNAME.matcher(username).matches() || passwordBytes < 8 || passwordBytes > 72
                || password.equalsIgnoreCase(username) || !validName(realName)
                || !("ENABLED".equals(request.status())
                || "DISABLED".equals(request.status()) || request.status() == null)) {
            throw invalid();
        }
        normalizeRoleCodes(request.roleCodes());
        validateInputScope(request.dataScope());
        normalizePhone(request.phone());
        if (StringUtils.hasText(request.cityCode())) {
            throw invalid();
        }
    }

    private void validateUpdate(long id, UpdateRequest request) {
        if (id < 1 || request == null || request.realName() == null || request.dataScope() == null
                || request.version() == null || request.version() < 0 || !validName(request.realName().trim())
                || (request.status() != null && !"ENABLED".equals(request.status())
                && !"DISABLED".equals(request.status()))) {
            throw invalid();
        }
        normalizeRoleCodes(request.roleCodes());
        validateInputScope(request.dataScope());
        normalizePhone(request.phone());
        if (StringUtils.hasText(request.cityCode())) {
            throw invalid();
        }
    }

    private boolean validName(String value) {
        int length = value.codePointCount(0, value.length());
        return length >= 1 && length <= 64;
    }

    private static BizException invalid() {
        return new BizException(40001, "参数校验失败");
    }

    private static BizException conflict() {
        return new BizException(40900, "资源冲突");
    }

    private static BizException notFound() {
        return new BizException(40400, "资源不存在");
    }

    private static BizException unavailable() {
        return new BizException(50000, "系统异常");
    }

    public record CreateRequest(String username, String password, String realName, String phone,
                                String dataScope, Long storeId, String cityCode,
                                List<String> roleCodes, String status) {
    }

    public record UpdateRequest(String realName, String phone, String dataScope,
                                Long storeId, String cityCode, List<String> roleCodes,
                                String status, Integer version) {
    }

    public record EmployeeView(long id, String username, String realName, String phone,
                               String dataScope, Long storeId, String cityCode,
                               List<String> roleCodes, String status, boolean mustChangePassword,
                               String lastLoginAt, String createdAt, String updatedAt, int version) {
    }

    public record EmployeePage(List<EmployeeView> list, long total, int page, int pageSize) {
    }

    private record EmployeeRow(long id, String username, String realName, String phone,
                               String dataScope, Long storeId, String cityCode, String status,
                               boolean mustChangePassword, LocalDateTime lastLoginAt,
                               LocalDateTime createdAt, LocalDateTime updatedAt,
                               int version, LocalDateTime deletedAt) {
    }

    private record RoleRef(long id, String code) {
    }

    private record EmployeeRole(long employeeId, String roleCode) {
    }

    private record ScopeValues(String dataScope, boolean hasStoreRole) {
    }
}
