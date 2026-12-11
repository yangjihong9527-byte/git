package com.yunchi.rc.auth;

import com.yunchi.rc.rbac.PermissionCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class TokenRevocationService {
    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);

    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final PermissionCache permissions;

    public TokenRevocationService(JdbcTemplate jdbc, StringRedisTemplate redis,
                                  PermissionCache permissions) {
        this.jdbc = jdbc;
        this.redis = redis;
        this.permissions = permissions;
    }

    public void requireCurrent(JwtIssuer.Identity identity) {
        // token_version 以数据库为唯一权威，保证禁用/改密/改角色即时生效。
        // Redis 只用于撤销后的缓存清理，读取路径不依赖 Redis 可用性。
        int version = loadEnabledVersion(identity);
        if (version != identity.tokenVersion()) {
            throw new JwtIssuer.InvalidTokenException();
        }
    }

    public ActorContext actor(JwtIssuer.Identity identity) {
        requireCurrent(identity);
        if ("USER".equals(identity.entryType())) {
            return ActorContext.from(identity, false);
        }
        Boolean mustChange = jdbc.queryForObject("""
                SELECT must_change_password FROM sys_employee
                WHERE id=? AND status='ENABLED' AND deleted_at IS NULL
                """, Boolean.class, identity.uid());
        return ActorContext.from(identity, Boolean.TRUE.equals(mustChange));
    }

    public void revoke(String entryType, long uid, int expectedVersion) {
        int updated;
        if ("USER".equals(entryType)) {
            updated = jdbc.update("UPDATE `user` SET token_version=token_version+1 WHERE id=? AND token_version=?", uid, expectedVersion);
        } else {
            updated = jdbc.update("UPDATE sys_employee SET token_version=token_version+1 WHERE id=? AND token_version=?", uid, expectedVersion);
        }
        if (updated != 1) {
            throw new JwtIssuer.InvalidTokenException();
        }
        evictAfterCommitOrNow(key(entryType, uid));
    }

    public void revokeEmployee(long employeeId) {
        int updated = jdbc.update("UPDATE sys_employee SET token_version=token_version+1 WHERE id=?", employeeId);
        if (updated != 1) {
            throw new JwtIssuer.InvalidTokenException();
        }
        evictAfterCommitOrNow(key("STORE", employeeId));
        evictAfterCommitOrNow(key("ADMIN", employeeId));
        evictPermissionsAfterCommitOrNow(employeeId);
    }

    public void revokeUser(long userId) {
        int updated = jdbc.update("UPDATE `user` SET token_version=token_version+1 WHERE id=?", userId);
        if (updated != 1) {
            throw new JwtIssuer.InvalidTokenException();
        }
        evictAfterCommitOrNow(key("USER", userId));
    }

    public void evictEmployee(long employeeId) {
        evictAfterCommitOrNow(key("STORE", employeeId));
        evictAfterCommitOrNow(key("ADMIN", employeeId));
        evictPermissionsAfterCommitOrNow(employeeId);
    }

    private int loadEnabledVersion(JwtIssuer.Identity identity) {
        if ("USER".equals(identity.entryType())) {
            var rows = jdbc.query("SELECT token_version FROM `user` WHERE id=? AND status='ENABLED'",
                    (rs, row) -> rs.getInt(1), identity.uid());
            if (rows.size() != 1) {
                throw new JwtIssuer.InvalidTokenException();
            }
            return rows.get(0);
        }
        var rows = jdbc.query("""
                SELECT token_version FROM sys_employee
                WHERE id=? AND status='ENABLED' AND deleted_at IS NULL
                """, (rs, row) -> rs.getInt(1), identity.uid());
        if (rows.size() != 1) {
            throw new JwtIssuer.InvalidTokenException();
        }
        return rows.get(0);
    }

    private void evictAfterCommitOrNow(String key) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        redis.delete(key);
                    } catch (RuntimeException ex) {
                        log.warn("Token cache eviction failed; database version remains authoritative");
                    }
                }
            });
        } else {
            try {
                redis.delete(key);
            } catch (RuntimeException ex) {
                log.warn("Token cache eviction failed; database version remains authoritative");
            }
        }
    }

    private void evictPermissionsAfterCommitOrNow(long employeeId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        permissions.evictEmployee(employeeId);
                    } catch (RuntimeException ex) {
                        log.warn("Permission cache eviction failed; role version remains authoritative");
                    }
                }
            });
        } else {
            try {
                permissions.evictEmployee(employeeId);
            } catch (RuntimeException ex) {
                log.warn("Permission cache eviction failed; role version remains authoritative");
            }
        }
    }

    private static String key(String entryType, long uid) {
        return "auth:token-version:" + entryType + ":" + uid;
    }
}
