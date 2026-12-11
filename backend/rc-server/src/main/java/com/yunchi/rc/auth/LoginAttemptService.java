package com.yunchi.rc.auth;

import com.yunchi.rc.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class LoginAttemptService {
    private static final Logger log = LoggerFactory.getLogger(LoginAttemptService.class);
    private static final Duration WINDOW = Duration.ofMinutes(15);
    private static final Duration RESERVATION_TTL = Duration.ofMinutes(2);
    private static final int ACCOUNT_LIMIT = 5;
    private static final int IP_LIMIT = 20;
    private static final String UNUSED_KEY = "login:unused";

    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
            local now = redis.call('TIME')
            local nowMs = now[1] * 1000 + math.floor(now[2] / 1000)
            local expires = nowMs + tonumber(ARGV[4])
            redis.call('ZREMRANGEBYSCORE', KEYS[3], '-inf', nowMs)
            redis.call('ZREMRANGEBYSCORE', KEYS[4], '-inf', nowMs)
            local accountFailures = tonumber(redis.call('GET', KEYS[1]) or '0')
            local ipFailures = tonumber(redis.call('GET', KEYS[2]) or '0')
            local accountPending = redis.call('ZCARD', KEYS[3])
            local ipPending = redis.call('ZCARD', KEYS[4])
            if ARGV[3] == '1' and accountFailures + accountPending >= tonumber(ARGV[1]) then
              return -1
            end
            if ipFailures + ipPending >= tonumber(ARGV[2]) then
              return -2
            end
            if ARGV[3] == '1' then
              redis.call('ZADD', KEYS[3], expires, ARGV[5])
              redis.call('PEXPIRE', KEYS[3], ARGV[4])
            end
            redis.call('ZADD', KEYS[4], expires, ARGV[5])
            redis.call('PEXPIRE', KEYS[4], ARGV[4])
            return 1
            """, Long.class);

    private static final DefaultRedisScript<Long> COMPLETE = new DefaultRedisScript<>("""
            redis.call('ZREM', KEYS[3], ARGV[2])
            redis.call('ZREM', KEYS[4], ARGV[2])
            if redis.call('ZCARD', KEYS[3]) == 0 then redis.call('DEL', KEYS[3]) end
            if redis.call('ZCARD', KEYS[4]) == 0 then redis.call('DEL', KEYS[4]) end
            if ARGV[3] == 'failure' then
              if ARGV[4] == '1' then
                local accountCount = redis.call('INCR', KEYS[1])
                if accountCount == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
              end
              local ipCount = redis.call('INCR', KEYS[2])
              if ipCount == 1 then redis.call('EXPIRE', KEYS[2], ARGV[1]) end
              return ipCount
            end
            if ARGV[3] == 'success' and ARGV[4] == '1' then
              redis.call('DEL', KEYS[1])
            end
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;

    public LoginAttemptService(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public Reservation reserve(String entryType, String username, String ip) {
        boolean accountLimited = !"USER".equals(entryType);
        String account = accountLimited ? accountKey(entryType, username) : UNUSED_KEY;
        String accountPending = accountLimited ? accountPendingKey(entryType, username) : UNUSED_KEY;
        String ipFailures = ipKey(ip);
        String ipPending = ipPendingKey(ip);
        String token = UUID.randomUUID().toString();
        Long result = redis.execute(RESERVE, List.of(account, ipFailures, accountPending, ipPending),
                Integer.toString(ACCOUNT_LIMIT), Integer.toString(IP_LIMIT),
                accountLimited ? "1" : "0", Long.toString(RESERVATION_TTL.toMillis()), token);
        if (result == null) {
            throw unavailable();
        }
        if (result == -1) {
            throw locked(account, accountPending, entryType, ip);
        }
        if (result == -2) {
            throw locked(ipFailures, ipPending, entryType, ip);
        }
        return new Reservation(account, ipFailures, accountPending, ipPending,
                accountLimited, token, entryType, ip);
    }

    public void failed(Reservation reservation) {
        long ipCount = complete(reservation, "failure");
        log.warn("Login failed traceId={} requestId={} entryType={} ip={} count={}",
                MDC.get("traceId"), MDC.get("requestId"), reservation.entryType(),
                reservation.ip(), ipCount);
    }

    public void succeeded(Reservation reservation) {
        complete(reservation, "success");
    }

    public void cancelled(Reservation reservation) {
        complete(reservation, "cancel");
    }

    private long complete(Reservation reservation, String result) {
        Long count = redis.execute(COMPLETE,
                List.of(reservation.accountFailures(), reservation.ipFailures(),
                        reservation.accountPending(), reservation.ipPending()),
                Long.toString(WINDOW.toSeconds()), reservation.token(), result,
                reservation.accountLimited() ? "1" : "0");
        if (count == null) {
            throw unavailable();
        }
        return count;
    }

    private LoginLockedException locked(String failureKey, String pendingKey,
                                        String entryType, String ip) {
        Long pending = redis.opsForZSet().zCard(pendingKey);
        if (pending == null) {
            throw unavailable();
        }
        long count = count(failureKey) + pending;
        long failureTtl = ttl(failureKey);
        long pendingTtl = ttl(pendingKey);
        long retry = Math.max(failureTtl, pendingTtl);
        log.warn("Login locked traceId={} requestId={} entryType={} ip={} count={} retryAfter={}",
                MDC.get("traceId"), MDC.get("requestId"), entryType, ip, count, retry);
        return new LoginLockedException(retry);
    }

    private long count(String key) {
        String value = redis.opsForValue().get(key);
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw unavailable();
        }
    }

    private long ttl(String key) {
        Long value = redis.getExpire(key);
        return value == null || value < 1 ? 1 : value;
    }

    private BizException unavailable() {
        log.error("Login throttling state unavailable traceId={} requestId={}",
                MDC.get("traceId"), MDC.get("requestId"));
        return new BizException(50000, "系统异常");
    }

    private static String accountKey(String entryType, String username) {
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        return "login:fail:acct:" + entryType + ":" + normalized;
    }

    private static String accountPendingKey(String entryType, String username) {
        String normalized = username.trim().toLowerCase(Locale.ROOT);
        return "login:pending:acct:" + entryType + ":" + normalized;
    }

    private static String ipKey(String ip) {
        return "login:fail:ip:" + (ip == null || ip.isBlank() ? "unknown" : ip);
    }

    private static String ipPendingKey(String ip) {
        return "login:pending:ip:" + (ip == null || ip.isBlank() ? "unknown" : ip);
    }

    public record Reservation(String accountFailures, String ipFailures,
                              String accountPending, String ipPending,
                              boolean accountLimited, String token,
                              String entryType, String ip) {
    }
}
