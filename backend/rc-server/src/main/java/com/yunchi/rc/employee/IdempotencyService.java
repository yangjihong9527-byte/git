package com.yunchi.rc.employee;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

@Service
public class IdempotencyService {
    private static final Duration TTL = Duration.ofHours(24);
    private static final Duration RESERVATION_TTL = Duration.ofMinutes(2);
    private static final DefaultRedisScript<Long> STAGE = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then "
                    + "redis.call('SET', KEYS[2], ARGV[2], 'EX', ARGV[3]); "
                    + "redis.call('EXPIRE', KEYS[1], ARGV[3]); return 1; end; return 0",
            Long.class);
    private static final DefaultRedisScript<Long> FINALIZE = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] "
                    + "and redis.call('GET', KEYS[2]) == ARGV[2] then "
                    + "redis.call('SET', KEYS[1], ARGV[3], 'EX', ARGV[4]); "
                    + "redis.call('DEL', KEYS[2]); return 1; end; return 0",
            Long.class);
    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>(
            "local removed = 0; "
                    + "if redis.call('GET', KEYS[1]) == ARGV[1] then removed = removed + redis.call('DEL', KEYS[1]); end; "
                    + "if ARGV[2] ~= '' and redis.call('GET', KEYS[2]) == ARGV[2] then "
                    + "removed = removed + redis.call('DEL', KEYS[2]); end; return removed",
            Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Clock clock;
    private final AuditWriter audit;
    private final TransactionTemplate transaction;

    public IdempotencyService(StringRedisTemplate redis, ObjectMapper json, Clock clock,
                              AuditWriter audit, PlatformTransactionManager transactionManager) {
        this.redis = redis;
        this.json = json;
        this.clock = clock;
        this.audit = audit;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setTimeout(60);
    }

    public ResponseEntity<String> execute(AuditAction action, Long resourceId,
                                          String method, String path, String requestId,
                                          Object requestBody, Supplier<?> operation) {
        requireRequestId(requestId);
        ActorContext actor = ActorContextHolder.get();
        if (actor == null || !"ADMIN".equals(actor.entryType())) {
            throw new BizException(40100, "登录已失效");
        }
        String fingerprint = fingerprint(requestBody);
        String key = "idem:" + actor.entryType() + ":" + actor.uid() + ":"
                + method.toUpperCase(java.util.Locale.ROOT) + ":" + path + ":" + requestId;
        String stageKey = key + ":stage";
        String token = "P:" + UUID.randomUUID();
        Boolean reserved = redis.opsForValue().setIfAbsent(key, token, RESERVATION_TTL);
        if (!Boolean.TRUE.equals(reserved)) {
            return replayOrConflict(key, fingerprint);
        }
        java.util.concurrent.atomic.AtomicReference<String> stagedValue =
                new java.util.concurrent.atomic.AtomicReference<>();
        try {
            ResponseEntity<String> result = transaction.execute(status -> {
                Object operationResult;
                try {
                    operationResult = operation.get();
                } catch (RuntimeException ex) {
                    recordFailure(action, resourceId, ex);
                    throw ex;
                }
                String body = writeJson(operationResult);
                String storedValue = writeJson(new StoredResponse("DONE", token, fingerprint, 200, body));
                String staged = "S:" + token + ":" + storedValue;
                stagedValue.set(staged);
                Long reservedStage = redis.execute(STAGE, java.util.List.of(key, stageKey), token,
                        staged, Long.toString(TTL.toSeconds()));
                if (reservedStage == null || reservedStage != 1L) {
                    throw unavailable();
                }
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        finalizeResponse(key, stageKey, token, staged, storedValue);
                    }

                    @Override
                    public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) {
                            release(key, stageKey, token, staged);
                        }
                    }
                });
                return response(200, body, false, false);
            });
            if (result == null) {
                throw unavailable();
            }
            return result;
        } catch (RuntimeException ex) {
            release(key, stageKey, token, stagedValue.get());
            throw ex;
        }
    }

    private void finalizeResponse(String key, String stageKey, String token,
                                  String staged, String storedValue) {
        try {
            Long completed = redis.execute(FINALIZE, java.util.List.of(key, stageKey), token,
                    staged, storedValue, Long.toString(TTL.toSeconds()));
            if (completed == null || completed != 1L) {
                org.slf4j.LoggerFactory.getLogger(IdempotencyService.class)
                        .warn("Idempotency response finalization is pending");
            }
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(IdempotencyService.class)
                    .warn("Idempotency response finalization is pending", ex);
        }
    }

    private void recordFailure(AuditAction action, Long resourceId, RuntimeException ex) {
        if (!(ex instanceof BizException business)) {
            return;
        }
        int code = business.getCode();
        if (code == 40001 || code == 40100 || code == 40300) {
            return;
        }
        audit.writeFailure(action, resourceId, null, null, null, code);
    }

    private void release(String key, String stageKey, String token, String stagedValue) {
        try {
            redis.execute(RELEASE, java.util.List.of(key, stageKey), token,
                    stagedValue == null ? "" : stagedValue);
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger(IdempotencyService.class)
                    .warn("Failed to release idempotency reservation", ex);
        }
    }

    private ResponseEntity<String> replayOrConflict(String key, String fingerprint) {
        String value = redis.opsForValue().get(key);
        if (value == null) {
            throw unavailable();
        }
        if (value.startsWith("P:")) {
            return conflict(true);
        }
        StoredResponse stored;
        try {
            stored = json.readValue(value, StoredResponse.class);
        } catch (JsonProcessingException ex) {
            throw unavailable();
        }
        if (!"DONE".equals(stored.state()) || !fingerprint.equals(stored.fingerprint())) {
            return conflict(false);
        }
        return response(stored.status(), stored.body(), true, false);
    }

    private ResponseEntity<String> conflict(boolean inProgress) {
        String traceId = org.slf4j.MDC.get("traceId");
        String body = writeJson(Result.failure(40902, "幂等请求冲突", traceId == null ? "" : traceId, clock));
        return response(409, body, false, inProgress);
    }

    private ResponseEntity<String> response(int status, String body,
                                            boolean replay, boolean inProgress) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (replay) {
            headers.set("Idempotent-Replay", "true");
        }
        if (inProgress) {
            headers.set("Retry-After", "1");
        }
        return new ResponseEntity<>(body, headers, HttpStatus.valueOf(status));
    }

    String fingerprint(Object body) {
        try {
            JsonNode canonical = canonical(json.valueToTree(body));
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsBytes(canonical));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException | IllegalArgumentException ex) {
            throw unavailable();
        }
    }

    private JsonNode canonical(JsonNode node) {
        if (node instanceof ObjectNode object) {
            ObjectNode sorted = json.createObjectNode();
            Map<String, JsonNode> fields = new TreeMap<>();
            object.fields().forEachRemaining(entry -> {
                if (!isSensitiveFingerprintField(entry.getKey())) {
                    fields.put(entry.getKey(), entry.getValue());
                }
            });
            fields.forEach((key, value) -> sorted.set(key, canonical(value)));
            return sorted;
        }
        if (node instanceof ArrayNode array) {
            ArrayNode values = json.createArrayNode();
            array.forEach(value -> values.add(canonical(value)));
            return values;
        }
        return node;
    }

    private static boolean isSensitiveFingerprintField(String key) {
        String normalized = key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        return normalized.contains("password")
                || normalized.contains("token")
                || normalized.contains("secret")
                || normalized.contains("credential")
                || normalized.contains("sessionkey")
                || normalized.equals("code")
                || normalized.contains("authcode")
                || normalized.contains("wechatcode")
                || normalized.contains("authorizationcode");
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw unavailable();
        }
    }

    private void requireRequestId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BizException(40001, "参数校验失败");
        }
    }

    private BizException unavailable() {
        return new BizException(50000, "系统异常");
    }

    private record StoredResponse(String state, String ownerToken,
                                  String fingerprint, int status, String body) {
    }
}
