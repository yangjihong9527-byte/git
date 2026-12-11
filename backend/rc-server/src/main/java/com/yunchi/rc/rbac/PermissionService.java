package com.yunchi.rc.rbac;

import com.yunchi.rc.auth.ActorContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Set;

@Service
public class PermissionService {
    private final JdbcTemplate jdbc;
    private final PermissionCache cache;

    public PermissionService(JdbcTemplate jdbc, PermissionCache cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    public boolean hasPermission(ActorContext actor, String permissionCode) {
        return permissions(actor).contains(permissionCode);
    }

    private Set<String> permissions(ActorContext actor) {
        var roleVersions = jdbc.query("""
                SELECT r.id, r.version
                FROM sys_employee_role er
                JOIN sys_role r ON r.id=er.role_id
                WHERE er.employee_id=? AND r.status='ENABLED' AND r.deleted_at IS NULL
                  AND ((?='STORE' AND r.role_code IN ('STORE_STAFF','STORE_MANAGER'))
                    OR (?='ADMIN' AND (r.role_code IN ('OPERATOR','RISK','FINANCE','ADMIN') OR r.built_in=0)))
                ORDER BY r.id
                """, (rs, row) -> rs.getLong("id") + "-" + rs.getInt("version"),
                actor.uid(), actor.entryType(), actor.entryType());
        String roleSignature = roleSignature(roleVersions);
        Set<String> cached = cache.get(actor, roleSignature);
        if (cached != null) {
            return cached;
        }
        var codes = jdbc.query("""
                SELECT DISTINCT p.permission_code
                FROM sys_employee_role er
                JOIN sys_role r ON r.id=er.role_id
                JOIN sys_role_permission rp ON rp.role_id=r.id
                JOIN sys_permission p ON p.id=rp.permission_id
                WHERE er.employee_id=? AND r.status='ENABLED' AND r.deleted_at IS NULL
                  AND p.status='ENABLED'
                  AND ((?='STORE' AND r.role_code IN ('STORE_STAFF','STORE_MANAGER'))
                    OR (?='ADMIN' AND (r.role_code IN ('OPERATOR','RISK','FINANCE','ADMIN') OR r.built_in=0)))
                """, (rs, row) -> rs.getString(1), actor.uid(), actor.entryType(), actor.entryType());
        Set<String> result = Set.copyOf(codes);
        cache.put(actor, roleSignature, result);
        return result;
    }

    private static String roleSignature(java.util.List<String> versions) {
        if (versions.isEmpty()) {
            return "none";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("_", versions).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new com.yunchi.rc.common.exception.BizException(50000, "系统异常");
        }
    }
}
