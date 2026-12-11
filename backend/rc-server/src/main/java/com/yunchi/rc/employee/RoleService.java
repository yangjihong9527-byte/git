package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

@Service
public class RoleService {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final AuditWriter audit;
    private final TransactionTemplate transaction;

    public RoleService(JdbcTemplate jdbc, AuditWriter audit,
                      PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public RolePage list(int page, int pageSize, String keyword, String status) {
        if (page < 1 || pageSize < 1 || pageSize > 100 || !validStatus(status)) {
            throw invalid();
        }
        StringBuilder where = new StringBuilder(" WHERE deleted_at IS NULL");
        List<Object> args = new ArrayList<>();
        if (StringUtils.hasText(keyword)) {
            where.append(" AND (role_code LIKE ? OR role_name LIKE ?)");
            String value = "%" + keyword.trim() + "%";
            args.add(value);
            args.add(value);
        }
        if (StringUtils.hasText(status)) {
            where.append(" AND status=?");
            args.add(status);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM sys_role" + where,
                Long.class, args.toArray());
        long offset = (long) (page - 1) * pageSize;
        List<RoleRow> rows = jdbc.query("""
                SELECT id, role_code, role_name, description, built_in, status,
                       created_at, updated_at, version, deleted_at
                FROM sys_role
                """ + where + " ORDER BY built_in DESC, created_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, row) -> mapRole(rs), append(args, pageSize, offset).toArray());
        Map<Long, List<String>> permissions = permissionsFor(rows.stream().map(RoleRow::id).toList());
        List<RoleView> values = rows.stream()
                .map(row -> toView(row, permissions.getOrDefault(row.id(), List.of())))
                .toList();
        return new RolePage(values, total == null ? 0 : total, page, pageSize);
    }

    public RoleView get(long id) {
        RoleRow row = find(id, false);
        if (row.deletedAt() != null) {
            throw notFound();
        }
        return toView(row, permissionCodes(id));
    }

    public RoleView create(CreateRequest request) {
        validateCreate(request);
        try {
            return transaction.execute(status -> createLocked(request));
        } catch (DuplicateKeyException ex) {
            throw conflict();
        }
    }

    public RoleView update(long id, UpdateRequest request) {
        validateUpdate(id, request);
        try {
            return transaction.execute(status -> updateLocked(id, request));
        } catch (DuplicateKeyException ex) {
            throw conflict();
        }
    }

    public void delete(long id) {
        if (id < 1) {
            throw invalid();
        }
        transaction.executeWithoutResult(status -> deleteLocked(id));
    }

    private RoleView createLocked(CreateRequest request) {
        lockRoles();
        TreeSet<String> permissionCodes = normalizePermissionCodes(request.permissionCodes());
        List<PermissionRef> permissions = loadActivePermissions(permissionCodes);
        ensureNameAvailable(request.roleName().trim(), null);
        jdbc.update("""
                INSERT INTO sys_role (role_code, role_name, description, built_in, status, version)
                VALUES (?, ?, ?, 0, 'ENABLED', 0)
                """, request.roleCode(), request.roleName().trim(), normalizeDescription(request.description()));
        Long id = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        if (id == null) {
            throw unavailable();
        }
        bindPermissions(id, permissions);
        RoleView result = get(id);
        audit.write(AuditAction.ROLE_MANAGE_EXECUTE, id, null, null, auditView(result));
        return result;
    }

    private RoleView updateLocked(long id, UpdateRequest request) {
        lockRoles();
        RoleRow current = find(id, true);
        if (current.deletedAt() != null) {
            throw notFound();
        }
        if (current.version() != request.version()) {
            throw conflict();
        }
        TreeSet<String> permissionCodes = normalizePermissionCodes(request.permissionCodes());
        List<String> oldPermissions = permissionCodes(id);
        boolean permissionsChanged = !new TreeSet<>(oldPermissions).equals(permissionCodes);
        if (current.builtIn() && permissionsChanged) {
            throw conflict();
        }
        List<PermissionRef> permissions = current.builtIn()
                ? List.of() : loadActivePermissions(permissionCodes);
        String roleName = request.roleName().trim();
        ensureNameAvailable(roleName, id);
        String description = normalizeDescription(request.description());
        int updated = jdbc.update("""
                UPDATE sys_role SET role_name=?, description=?, version=version+1
                WHERE id=? AND version=? AND deleted_at IS NULL
                """, roleName, description, id, request.version());
        if (updated != 1) {
            throw conflict();
        }
        if (permissionsChanged) {
            jdbc.update("DELETE FROM sys_role_permission WHERE role_id=?", id);
            bindPermissions(id, permissions);
        }
        RoleView result = get(id);
        audit.write(AuditAction.ROLE_MANAGE_EXECUTE, id, null,
                auditView(toView(current, oldPermissions)), auditView(result));
        return result;
    }

    private void deleteLocked(long id) {
        lockRoles();
        RoleRow current = find(id, true);
        if (current.deletedAt() != null) {
            throw notFound();
        }
        Integer employeeCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_employee_role er
                JOIN sys_employee e ON e.id = er.employee_id
                WHERE er.role_id = ? AND e.deleted_at IS NULL
                """, Integer.class, id);
        if (current.builtIn() || employeeCount != null && employeeCount > 0) {
            throw conflict();
        }
        int updated = jdbc.update("""
                UPDATE sys_role SET deleted_at=CURRENT_TIMESTAMP, version=version+1
                WHERE id=? AND version=? AND deleted_at IS NULL
                """, id, current.version());
        if (updated != 1) {
            throw conflict();
        }
        audit.write(AuditAction.ROLE_MANAGE_EXECUTE, id, null,
                auditView(toView(current, permissionCodes(id))), Map.of("deleted", true));
    }

    private void lockRoles() {
        jdbc.query("SELECT id FROM sys_role ORDER BY id FOR UPDATE", (rs, row) -> rs.getLong(1));
    }

    private void ensureNameAvailable(String name, Long excludeId) {
        String sql = "SELECT COUNT(*) FROM sys_role WHERE role_name=?" + (excludeId == null ? "" : " AND id<>?");
        Integer count = excludeId == null
                ? jdbc.queryForObject(sql, Integer.class, name)
                : jdbc.queryForObject(sql, Integer.class, name, excludeId);
        if (count != null && count > 0) {
            throw conflict();
        }
    }

    private List<PermissionRef> loadActivePermissions(Set<String> codes) {
        String marks = String.join(",", java.util.Collections.nCopies(codes.size(), "?"));
        List<PermissionRef> values = jdbc.query("""
                SELECT id, permission_code FROM sys_permission
                WHERE permission_code IN (
                """ + marks + ") AND status='ENABLED' FOR UPDATE",
                (rs, row) -> new PermissionRef(rs.getLong("id"), rs.getString("permission_code")),
                codes.toArray());
        if (values.size() != codes.size()) {
            throw invalid();
        }
        return values;
    }

    private void bindPermissions(long roleId, List<PermissionRef> permissions) {
        for (PermissionRef permission : permissions) {
            jdbc.update("INSERT INTO sys_role_permission (role_id, permission_id) VALUES (?, ?)",
                    roleId, permission.id());
        }
    }

    private List<String> permissionCodes(long roleId) {
        return jdbc.queryForList("""
                SELECT p.permission_code
                FROM sys_role_permission rp JOIN sys_permission p ON p.id=rp.permission_id
                WHERE rp.role_id=? ORDER BY p.permission_code
                """, String.class, roleId);
    }

    private Map<Long, List<String>> permissionsFor(List<Long> roleIds) {
        Map<Long, List<String>> result = new HashMap<>();
        if (roleIds.isEmpty()) {
            return result;
        }
        String marks = String.join(",", java.util.Collections.nCopies(roleIds.size(), "?"));
        List<RolePermission> values = jdbc.query("""
                SELECT rp.role_id, p.permission_code
                FROM sys_role_permission rp JOIN sys_permission p ON p.id=rp.permission_id
                WHERE rp.role_id IN (
                """ + marks + ") ORDER BY rp.role_id, p.permission_code",
                (rs, row) -> new RolePermission(rs.getLong("role_id"), rs.getString("permission_code")),
                roleIds.toArray());
        for (RolePermission value : values) {
            result.computeIfAbsent(value.roleId(), ignored -> new ArrayList<>()).add(value.code());
        }
        return result;
    }

    private RoleRow find(long id, boolean lock) {
        if (id < 1) {
            throw invalid();
        }
        String sql = """
                SELECT id, role_code, role_name, description, built_in, status,
                       created_at, updated_at, version, deleted_at
                FROM sys_role WHERE id=?
                """ + (lock ? " FOR UPDATE" : "");
        List<RoleRow> rows = jdbc.query(sql, (rs, row) -> mapRole(rs), id);
        if (rows.size() != 1) {
            throw notFound();
        }
        return rows.get(0);
    }

    private TreeSet<String> normalizePermissionCodes(List<String> values) {
        if (values == null || values.isEmpty()) {
            throw invalid();
        }
        TreeSet<String> codes = new TreeSet<>();
        for (String code : values) {
            if (!StringUtils.hasText(code) || !code.matches("[A-Z][A-Z0-9_]{2,63}")
                    || !codes.add(code)) {
                throw invalid();
            }
        }
        return codes;
    }

    private void validateCreate(CreateRequest request) {
        if (request == null || request.roleCode() == null || request.roleName() == null
                || !request.roleCode().matches("[A-Z][A-Z0-9_]{2,31}")
                || !validName(request.roleName().trim()) || !validDescription(request.description())) {
            throw invalid();
        }
        normalizePermissionCodes(request.permissionCodes());
    }

    private void validateUpdate(long id, UpdateRequest request) {
        if (id < 1 || request == null || request.roleName() == null || request.version() == null
                || request.version() < 0 || !validName(request.roleName().trim())
                || !validDescription(request.description())) {
            throw invalid();
        }
        normalizePermissionCodes(request.permissionCodes());
    }

    private static RoleRow mapRole(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new RoleRow(rs.getLong("id"), rs.getString("role_code"), rs.getString("role_name"),
                rs.getString("description"), rs.getBoolean("built_in"), rs.getString("status"),
                localTime(rs.getTimestamp("created_at")), localTime(rs.getTimestamp("updated_at")),
                rs.getInt("version"), localTime(rs.getTimestamp("deleted_at")));
    }

    private RoleView toView(RoleRow row, List<String> permissions) {
        return new RoleView(row.id(), row.roleCode(), row.roleName(), row.description(), row.builtIn(),
                List.copyOf(permissions), row.status(), format(row.createdAt()), format(row.updatedAt()), row.version());
    }

    private Map<String, Object> auditView(RoleView value) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("roleCode", value.roleCode());
        fields.put("roleName", value.roleName());
        fields.put("description", value.description());
        fields.put("builtIn", value.builtIn());
        fields.put("permissionCodes", value.permissionCodes());
        fields.put("status", value.status());
        return fields;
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

    private static String normalizeDescription(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static boolean validName(String value) {
        int length = value.codePointCount(0, value.length());
        return length >= 1 && length <= 64;
    }

    private static boolean validDescription(String value) {
        return value == null || value.codePointCount(0, value.length()) <= 255;
    }

    private static boolean validStatus(String status) {
        return status == null || status.isBlank() || "ENABLED".equals(status) || "DISABLED".equals(status);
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

    public record CreateRequest(String roleCode, String roleName, String description,
                                List<String> permissionCodes) {
    }

    public record UpdateRequest(String roleName, String description,
                                List<String> permissionCodes, Integer version) {
    }

    public record RoleView(long id, String roleCode, String roleName, String description,
                           boolean builtIn, List<String> permissionCodes, String status,
                           String createdAt, String updatedAt, int version) {
    }

    public record RolePage(List<RoleView> list, long total, int page, int pageSize) {
    }

    private record RoleRow(long id, String roleCode, String roleName, String description,
                           boolean builtIn, String status, LocalDateTime createdAt,
                           LocalDateTime updatedAt, int version, LocalDateTime deletedAt) {
    }

    private record PermissionRef(long id, String code) {
    }

    private record RolePermission(long roleId, String code) {
    }
}
