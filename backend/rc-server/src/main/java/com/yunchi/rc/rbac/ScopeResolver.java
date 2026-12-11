package com.yunchi.rc.rbac;

import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;

@Service
public class ScopeResolver {
    private static final Set<String> STORE_ROLES = Set.of("STORE_STAFF", "STORE_MANAGER");
    private static final Set<String> ADMIN_ROLES = Set.of("OPERATOR", "RISK", "FINANCE", "ADMIN");

    private final JdbcTemplate jdbc;

    public ScopeResolver(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ScopeContext resolve(ActorContext actor) {
        if (actor == null) {
            throw new BizException(40100, "登录已失效");
        }
        if ("USER".equals(actor.entryType())) {
            return ScopeContext.self(actor.uid());
        }
        if (!"STORE".equals(actor.entryType()) && !"ADMIN".equals(actor.entryType())) {
            throw new BizException(40300, "无权限");
        }

        List<EmployeeScope> rows = jdbc.query("""
                SELECT e.data_scope, e.store_id, r.role_code
                FROM sys_employee e
                LEFT JOIN sys_employee_role er ON er.employee_id=e.id
                LEFT JOIN sys_role r ON r.id=er.role_id
                  AND r.status='ENABLED' AND r.deleted_at IS NULL
                WHERE e.id=? AND e.status='ENABLED' AND e.deleted_at IS NULL
                """, (rs, row) -> new EmployeeScope(rs.getString("data_scope"),
                rs.getObject("store_id", Long.class), rs.getString("role_code")), actor.uid());
        if (rows.isEmpty()) {
            throw new JwtIssuer.InvalidTokenException();
        }

        EmployeeScope employee = rows.get(0);
        ScopeType aggregate = null;
        boolean hasStoreRole = false;
        boolean hasAdminRole = false;
        for (EmployeeScope row : rows) {
            if (!employee.dataScope().equals(row.dataScope())
                    || !java.util.Objects.equals(employee.storeId(), row.storeId())) {
                throw unavailable();
            }
            ScopeType roleScope = scopeForRole(row.roleCode());
            if (roleScope == null) {
                continue;
            }
            if (aggregate == null || roleScope.ordinal() > aggregate.ordinal()) {
                aggregate = roleScope;
            }
            hasStoreRole |= STORE_ROLES.contains(row.roleCode());
            hasAdminRole |= ADMIN_ROLES.contains(row.roleCode());
        }
        if (aggregate == null || !aggregate.name().equals(employee.dataScope())) {
            throw unavailable();
        }

        if ("STORE".equals(actor.entryType())) {
            if (!hasStoreRole || employee.storeId() == null
                    || !employee.storeId().equals(actor.storeId())) {
                throw new JwtIssuer.InvalidTokenException();
            }
            return ScopeContext.store(employee.storeId());
        }
        if (!hasAdminRole) {
            throw new JwtIssuer.InvalidTokenException();
        }
        return ScopeContext.all();
    }

    private static ScopeType scopeForRole(String roleCode) {
        if (roleCode == null) {
            return null;
        }
        if (STORE_ROLES.contains(roleCode)) {
            return ScopeType.STORE;
        }
        if (ADMIN_ROLES.contains(roleCode)) {
            return ScopeType.ALL;
        }
        return null;
    }

    private static BizException unavailable() {
        return new BizException(50000, "系统异常");
    }

    private record EmployeeScope(String dataScope, Long storeId, String roleCode) {
    }
}
