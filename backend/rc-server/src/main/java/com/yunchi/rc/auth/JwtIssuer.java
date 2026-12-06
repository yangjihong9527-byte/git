package com.yunchi.rc.auth;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.UnsupportedJwtException;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Date;

public final class JwtIssuer {
    private static final Duration ACCESS_TTL = Duration.ofHours(2);

    private final Map<String, SecretKey> keys;
    private final String activeKid;
    private final Clock clock;

    public JwtIssuer(String keyTable, String activeKid, Clock clock) {
        if (keyTable == null || keyTable.isBlank() || activeKid == null || activeKid.isBlank()) {
            throw new IllegalArgumentException("JWT key configuration is required");
        }
        this.keys = parseKeys(keyTable);
        if (!keys.containsKey(activeKid)) {
            throw new IllegalArgumentException("Active JWT key ID is not in key table");
        }
        this.activeKid = activeKid;
        this.clock = java.util.Objects.requireNonNull(clock);
    }

    public String issue(Identity identity) {
        if (identity == null || identity.uid() <= 0 || identity.tokenVersion() < 0
                || !validEntry(identity.entryType())) {
            throw new IllegalArgumentException("Invalid JWT identity");
        }
        var now = clock.instant();
        var builder = Jwts.builder().header().keyId(activeKid).and()
                .claim("uid", identity.uid())
                .claim("entryType", identity.entryType())
                .claim("tokenVersion", identity.tokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ACCESS_TTL)));
        if (identity.storeId() != null) {
            builder.claim("storeId", identity.storeId());
        }
        if (identity.cityCode() != null) {
            builder.claim("cityCode", identity.cityCode());
        }
        return builder.signWith(keys.get(activeKid), Jwts.SIG.HS256).compact();
    }

    public Identity verify(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException();
        }
        try {
            var claims = Jwts.parser()
                    .keyLocator(header -> {
                        if (!"HS256".equals(header.getAlgorithm())) {
                            throw new UnsupportedJwtException("Unsupported JWT algorithm");
                        }
                        SecretKey key = keys.get(header.get("kid"));
                        if (key == null) {
                            throw new UnsupportedJwtException("Unknown JWT key ID");
                        }
                        return key;
                    })
                    .clock(() -> Date.from(clock.instant()))
                    .build().parseSignedClaims(token).getPayload();
            Object uid = claims.get("uid");
            Object entry = claims.get("entryType");
            Object version = claims.get("tokenVersion");
            Object storeId = claims.get("storeId");
            Object cityCode = claims.get("cityCode");
            if (!(uid instanceof Number id) || id.longValue() <= 0
                    || !(entry instanceof String type) || !validEntry(type)
                    || !(version instanceof Number tokenVersion) || tokenVersion.intValue() < 0
                    || (storeId != null && !(storeId instanceof Number))
                    || (cityCode != null && !(cityCode instanceof String))
                    || claims.getExpiration() == null
                    || !claims.getExpiration().toInstant().isAfter(clock.instant())) {
                throw new InvalidTokenException();
            }
            return new Identity(id.longValue(), type,
                    storeId == null ? null : ((Number) storeId).longValue(),
                    (String) cityCode, tokenVersion.intValue());
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException();
        }
    }

    private static boolean validEntry(String entry) {
        return "USER".equals(entry) || "STORE".equals(entry) || "ADMIN".equals(entry);
    }

    private static Map<String, SecretKey> parseKeys(String table) {
        var parsed = new HashMap<String, SecretKey>();
        for (String item : table.split(",", -1)) {
            String[] parts = item.split(":", -1);
            if (parts.length != 2 || !parts[0].matches("[A-Za-z0-9_-]{1,32}")) {
                throw new IllegalArgumentException("Invalid JWT key table entry");
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(parts[1]);
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Invalid Base64 JWT key", ex);
            }
            if (bytes.length < 32 || parsed.putIfAbsent(parts[0],
                    new SecretKeySpec(bytes, "HmacSHA256")) != null) {
                throw new IllegalArgumentException("JWT keys must be unique and at least 32 bytes");
            }
        }
        return Collections.unmodifiableMap(parsed);
    }

    public record Identity(long uid, String entryType, Long storeId, String cityCode,
                           int tokenVersion) {
    }

    public static final class InvalidTokenException extends RuntimeException {
        public InvalidTokenException() {
            super("Invalid access token");
        }
    }
}
