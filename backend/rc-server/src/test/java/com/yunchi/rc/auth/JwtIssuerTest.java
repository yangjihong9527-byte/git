package com.yunchi.rc.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtIssuerTest {
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static final String OLD = base64("old-secret-for-m1-tests-012345678901234567890123456789");
    private static final String NEW = base64("new-secret-for-m1-tests-0123456789012345678901");

    @Test
    void issuesTwoHourTokenWithIdentityAndCurrentKid() {
        var jwt = issuer("old:" + OLD + ",new:" + NEW, "new", NOW);
        var identity = new JwtIssuer.Identity(17, "STORE", 3L, "310000", 4);

        String token = jwt.issue(identity);
        var parsed = Jwts.parser()
                .verifyWith(new SecretKeySpec(Base64.getDecoder().decode(NEW), "HmacSHA256"))
                .clock(() -> java.util.Date.from(NOW))
                .build().parseSignedClaims(token);
        Claims claims = parsed.getPayload();
        assertThat(parsed.getHeader().get("kid")).isEqualTo("new");
        assertThat(parsed.getHeader().getAlgorithm()).isEqualTo("HS256");
        assertThat(claims.get("uid", Long.class)).isEqualTo(17L);
        assertThat(claims.get("entryType", String.class)).isEqualTo("STORE");
        assertThat(claims.get("storeId", Long.class)).isEqualTo(3L);
        assertThat(claims.get("cityCode", String.class)).isEqualTo("310000");
        assertThat(claims.get("tokenVersion", Integer.class)).isEqualTo(4);
        assertThat(claims.getExpiration().toInstant()).isEqualTo(NOW.plus(Duration.ofHours(2)));
        assertThat(claims).doesNotContainKey("roles");
        assertThat(jwt.verify(token)).isEqualTo(identity);
    }

    @Test
    void rotationAcceptsOldKeyWhilePresentAndRejectsItWhenRemoved() {
        String oldToken = issuer("old:" + OLD, "old", NOW)
                .issue(new JwtIssuer.Identity(7, "USER", null, null, 0));
        assertThat(issuer("old:" + OLD + ",new:" + NEW, "new", NOW).verify(oldToken).uid()).isEqualTo(7);
        assertThatThrownBy(() -> issuer("new:" + NEW, "new", NOW).verify(oldToken))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    @Test
    void rejectsExpiredWrongAlgorithmAndBadSignature() {
        var jwt = issuer("old:" + OLD, "old", NOW);
        String valid = jwt.issue(new JwtIssuer.Identity(7, "ADMIN", null, null, 0));
        assertThatThrownBy(() -> issuer("old:" + OLD, "old", NOW.plus(Duration.ofHours(2))).verify(valid))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);

        String hs384 = Jwts.builder().header().keyId("old").and()
                .claim("uid", 7).claim("entryType", "ADMIN").claim("tokenVersion", 0)
                .expiration(java.util.Date.from(NOW.plus(Duration.ofHours(1))))
                .signWith(new SecretKeySpec(Base64.getDecoder().decode(OLD), "HmacSHA384"), Jwts.SIG.HS384)
                .compact();
        assertThatThrownBy(() -> jwt.verify(hs384)).isInstanceOf(JwtIssuer.InvalidTokenException.class);
        assertThatThrownBy(() -> issuer("old:" + NEW, "old", NOW).verify(valid))
                .isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    @Test
    void rejectsInvalidKeyConfiguration() {
        assertThatThrownBy(() -> issuer("old:" + OLD, "missing", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer("old:" + OLD + ",old:" + NEW, "old", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer("old:" + base64("short"), "old", NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer("old:not-base64!", "old", NOW)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingIdentityClaimsAndUnknownKid() {
        var jwt = issuer("old:" + OLD, "old", NOW);
        var key = new SecretKeySpec(Base64.getDecoder().decode(OLD), "HmacSHA256");
        for (String missing : new String[]{"uid", "entryType", "tokenVersion"}) {
            var claims = new java.util.HashMap<String, Object>();
            claims.put("uid", 7);
            claims.put("entryType", "ADMIN");
            claims.put("tokenVersion", 0);
            claims.remove(missing);
            String token = Jwts.builder().header().keyId("old").and()
                    .claims(claims).expiration(java.util.Date.from(NOW.plusSeconds(3600)))
                    .signWith(key, Jwts.SIG.HS256).compact();
            assertThatThrownBy(() -> jwt.verify(token)).isInstanceOf(JwtIssuer.InvalidTokenException.class);
        }
        String unknownKid = Jwts.builder().header().keyId("unknown").and()
                .claim("uid", 7).claim("entryType", "ADMIN").claim("tokenVersion", 0)
                .expiration(java.util.Date.from(NOW.plusSeconds(3600)))
                .signWith(key, Jwts.SIG.HS256).compact();
        assertThatThrownBy(() -> jwt.verify(unknownKid)).isInstanceOf(JwtIssuer.InvalidTokenException.class);
    }

    private static JwtIssuer issuer(String keys, String activeKid, Instant now) {
        return new JwtIssuer(keys, activeKid, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
