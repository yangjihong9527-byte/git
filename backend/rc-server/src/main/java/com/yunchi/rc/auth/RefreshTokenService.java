package com.yunchi.rc.auth;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

@Service
public class RefreshTokenService {
    private static final Duration REFRESH_TTL = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DefaultRedisScript<String> CONSUME = new DefaultRedisScript<>(
            "local value=redis.call('GET', KEYS[1]); if not value then return nil end; " +
                    "local session=cjson.decode(value); if session.entryType ~= ARGV[1] then return nil end; " +
                    "redis.call('DEL', KEYS[1]); return value",
            String.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final JwtIssuer jwt;
    private final JdbcTemplate jdbc;
    private final TokenRevocationService revocations;

    public RefreshTokenService(StringRedisTemplate redis, ObjectMapper json, JwtIssuer jwt,
                               JdbcTemplate jdbc, TokenRevocationService revocations) {
        this.redis = redis;
        this.json = json;
        this.jwt = jwt;
        this.jdbc = jdbc;
        this.revocations = revocations;
    }

    public SessionTokens issue(JwtIssuer.Identity identity, boolean mustChangePassword) {
        String refreshToken = randomToken();
        RefreshSession session = new RefreshSession(identity.uid(), identity.entryType(),
                identity.storeId(), identity.cityCode(), identity.tokenVersion(), mustChangePassword);
        redis.opsForValue().set(key(refreshToken), encode(session), REFRESH_TTL);
        return new SessionTokens(jwt.issue(identity), refreshToken, 7200, mustChangePassword);
    }

    public SessionTokens refresh(String token, String expectedEntryType) {
        if (token == null || token.isBlank()) {
            throw invalid();
        }
        String serialized = redis.execute(CONSUME, List.of(key(token)), expectedEntryType);
        if (serialized == null) {
            throw invalid();
        }
        RefreshSession previous = decode(serialized);
        if (!expectedEntryType.equals(previous.entryType())) {
            throw invalid();
        }
        JwtIssuer.Identity oldIdentity = previous.identity();
        revocations.requireCurrent(oldIdentity);
        CurrentIdentity current = loadCurrent(oldIdentity);
        if (current.identity().tokenVersion() != oldIdentity.tokenVersion()) {
            throw invalid();
        }
        return issue(current.identity(), current.mustChangePassword());
    }

    public void logout(ActorContext actor) {
        if (actor == null) {
            throw invalid();
        }
        revocations.revoke(actor.entryType(), actor.uid(), actor.tokenVersion());
        if (!"USER".equals(actor.entryType())) {
            revocations.evictEmployee(actor.uid());
        }
    }

    private CurrentIdentity loadCurrent(JwtIssuer.Identity identity) {
        if ("USER".equals(identity.entryType())) {
            var users = jdbc.query("""
                    SELECT status, token_version FROM `user` WHERE id=?
                    """, (rs, row) -> new UserState(rs.getString(1), rs.getInt(2)), identity.uid());
            if (users.size() != 1 || !"ENABLED".equals(users.get(0).status())) {
                throw invalid();
            }
            UserState user = users.get(0);
            return new CurrentIdentity(new JwtIssuer.Identity(identity.uid(), "USER", null, null,
                    user.tokenVersion()), false);
        }

        var employees = jdbc.query("""
                SELECT status, deleted_at, data_scope, store_id, city_code,
                       token_version, must_change_password
                FROM sys_employee WHERE id=?
                """, (rs, row) -> new EmployeeState(rs.getString("status"),
                rs.getTimestamp("deleted_at") != null, rs.getString("data_scope"),
                rs.getObject("store_id", Long.class), rs.getString("city_code"),
                rs.getInt("token_version"), rs.getBoolean("must_change_password")), identity.uid());
        if (employees.size() != 1) {
            throw invalid();
        }
        EmployeeState employee = employees.get(0);
        if (!"ENABLED".equals(employee.status()) || employee.deleted()
                || !hasEntryRole(identity.uid(), identity.entryType())
                || ("STORE".equals(identity.entryType())
                    && (!"STORE".equals(employee.scope()) && !"ALL".equals(employee.scope())
                    || employee.storeId() == null))
                || ("ADMIN".equals(identity.entryType()) && !"ALL".equals(employee.scope()))) {
            throw invalid();
        }
        var updated = new JwtIssuer.Identity(identity.uid(), identity.entryType(), employee.storeId(),
                employee.cityCode(), employee.tokenVersion());
        return new CurrentIdentity(updated, employee.mustChangePassword());
    }

    private boolean hasEntryRole(long employeeId, String entryType) {
        String roles = "STORE".equals(entryType) ? "'STORE_STAFF','STORE_MANAGER'"
                : "'OPERATOR','RISK','FINANCE','ADMIN'";
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM sys_employee_role er
                JOIN sys_role r ON r.id=er.role_id
                WHERE er.employee_id=? AND r.status='ENABLED' AND r.deleted_at IS NULL
                  AND r.role_code IN (
                """ + roles + ")", Integer.class, employeeId);
        return count != null && count > 0;
    }

    private String encode(RefreshSession session) {
        try {
            return json.writeValueAsString(session);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to encode refresh session", ex);
        }
    }

    private RefreshSession decode(String value) {
        try {
            return json.readValue(value, RefreshSession.class);
        } catch (JsonProcessingException ex) {
            throw invalid();
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String key(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "auth:refresh:" + HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static JwtIssuer.InvalidTokenException invalid() {
        return new JwtIssuer.InvalidTokenException();
    }

    public record SessionTokens(String accessToken, String refreshToken, int expiresIn,
                                boolean mustChangePassword) {
    }

    public record RefreshSession(long uid, String entryType, Long storeId, String cityCode,
                                 int tokenVersion, boolean mustChangePassword) {
        JwtIssuer.Identity identity() {
            return new JwtIssuer.Identity(uid, entryType, storeId, cityCode, tokenVersion);
        }
    }

    private record CurrentIdentity(JwtIssuer.Identity identity, boolean mustChangePassword) {
    }

    private record UserState(String status, int tokenVersion) {
    }

    private record EmployeeState(String status, boolean deleted, String scope, Long storeId,
                                 String cityCode, int tokenVersion, boolean mustChangePassword) {
    }
}
