package com.yunchi.rc.rbac;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

/**
 * 测试用黄金样板：演示业务查询必须显式接收 ScopeContext 并把范围写进 SQL。
 * 生产业务 Mapper 请按 docs/contracts/m1-rbac.md 的模板实现，不要复制本测试类。
 */
final class ScopeSampleQuery {
    private final JdbcTemplate jdbc;

    ScopeSampleQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Long> employeeIds(ScopeContext scope) {
        return switch (scope.type()) {
            case ALL -> jdbc.queryForList("""
                    SELECT id FROM sys_employee
                    WHERE deleted_at IS NULL
                    ORDER BY id
                    """, Long.class);
            case STORE -> jdbc.queryForList("""
                    SELECT id FROM sys_employee
                    WHERE deleted_at IS NULL AND store_id=?
                    ORDER BY id
                    """, Long.class, scope.storeId());
            case SELF -> jdbc.queryForList("""
                    SELECT id FROM sys_employee
                    WHERE deleted_at IS NULL AND id=?
                    ORDER BY id
                    """, Long.class, scope.userId());
        };
    }
}
