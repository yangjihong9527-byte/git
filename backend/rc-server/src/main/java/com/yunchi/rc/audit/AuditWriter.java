package com.yunchi.rc.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.auth.ClientIpResolver;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class AuditWriter {
    private static final int MAX_JSON_BYTES = 8 * 1024;

    private final OperationLogMapper mapper;
    private final SensitiveMasker masker;
    private final ObjectMapper json;
    private final ClientIpResolver clientIps;
    private final TransactionTemplate failureTransaction;

    public AuditWriter(OperationLogMapper mapper, SensitiveMasker masker,
                       ObjectMapper json, ClientIpResolver clientIps,
                       PlatformTransactionManager transactionManager) {
        this.mapper = mapper;
        this.masker = masker;
        this.json = json;
        this.clientIps = clientIps;
        this.failureTransaction = new TransactionTemplate(transactionManager);
        this.failureTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void write(AuditAction action, Long resourceId, String reason,
                      Map<String, ?> before, Map<String, ?> after) {
        write(action, resourceId, reason, before, after, "SUCCESS", null);
    }

    public void writeFailure(AuditAction action, Long resourceId, String reason,
                             Map<String, ?> before, Map<String, ?> after, int errorCode) {
        failureTransaction.executeWithoutResult(status ->
                write(action, resourceId, reason, before, after, "FAILED", Integer.toString(errorCode)));
    }

    private void write(AuditAction action, Long resourceId, String reason,
                       Map<String, ?> before, Map<String, ?> after,
                       String result, String errorCode) {
        if (action == null) {
            throw new IllegalArgumentException("Audit action is required");
        }
        if (action.transactionRequired() && !TransactionSynchronizationManager.isActualTransactionActive()) {
            throw unavailable();
        }
        Changes changes = changes(before, after);
        String safeReason = validateReason(action, reason);
        ActorContext actor = ActorContextHolder.get();
        HttpServletRequest request = currentRequest();
        String traceId = MDC.get(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
        }
        String operatorType = actor == null ? "SYSTEM" : actor.entryType();
        Long operatorId = actor == null ? null : actor.uid();
        String ip = request == null ? null : clientIps.resolve(request);
        String userAgent = request == null ? null : truncate(request.getHeader("User-Agent"), 255);
        AuditRecord record = new AuditRecord(traceId, operatorType, operatorId,
                action.actionCode(), action.resourceType(), resourceId,
                toJson(changes.before()), toJson(changes.after()), safeReason, ip, userAgent, result, errorCode);
        if (mapper.insert(record) != 1) {
            throw unavailable();
        }
    }

    private Changes changes(Map<String, ?> before, Map<String, ?> after) {
        Set<String> keys = new LinkedHashSet<>();
        if (before != null) {
            keys.addAll(before.keySet());
        }
        if (after != null) {
            keys.addAll(after.keySet());
        }
        Map<String, Object> oldValues = new LinkedHashMap<>();
        Map<String, Object> newValues = new LinkedHashMap<>();
        for (String key : keys) {
            boolean hadOld = before != null && before.containsKey(key);
            boolean hasNew = after != null && after.containsKey(key);
            Object oldValue = hadOld ? before.get(key) : null;
            Object newValue = hasNew ? after.get(key) : null;
            if (hadOld != hasNew || !Objects.deepEquals(oldValue, newValue)) {
                if (hadOld) {
                    oldValues.put(key, oldValue);
                }
                if (hasNew) {
                    newValues.put(key, newValue);
                }
            }
        }
        return new Changes(oldValues, newValues);
    }

    private String toJson(Map<String, ?> fields) {
        Map<String, Object> safe = masker.auditFields(fields);
        if (safe.isEmpty()) {
            return null;
        }
        try {
            byte[] full = json.writeValueAsBytes(safe);
            if (full.length <= MAX_JSON_BYTES) {
                return new String(full, StandardCharsets.UTF_8);
            }
            Map<String, Object> bounded = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : safe.entrySet()) {
                if ("_truncated".equals(entry.getKey())) {
                    continue;
                }
                bounded.put(entry.getKey(), entry.getValue());
                Map<String, Object> candidate = new LinkedHashMap<>(bounded);
                candidate.put("_truncated", true);
                byte[] bytes = json.writeValueAsBytes(candidate);
                if (bytes.length > MAX_JSON_BYTES) {
                    bounded.remove(entry.getKey());
                    break;
                }
            }
            bounded.put("_truncated", true);
            byte[] bytes = json.writeValueAsBytes(bounded);
            while (bytes.length > MAX_JSON_BYTES && !bounded.isEmpty()) {
                String last = bounded.keySet().stream()
                        .filter(key -> !"_truncated".equals(key)).reduce((first, second) -> second)
                        .orElse(null);
                if (last == null) {
                    break;
                }
                bounded.remove(last);
                bytes = json.writeValueAsBytes(bounded);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (JsonProcessingException ex) {
            throw unavailable();
        }
    }

    private String validateReason(AuditAction action, String reason) {
        if (reason == null || reason.isBlank()) {
            if (action.reasonRequired()) {
                throw new BizException(40001, "参数校验失败");
            }
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > 200) {
            throw new BizException(40001, "参数校验失败");
        }
        return trimmed;
    }

    private HttpServletRequest currentRequest() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet ? servlet.getRequest() : null;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        int length = value.codePointCount(0, value.length());
        return length <= maxLength ? value : value.substring(0, value.offsetByCodePoints(0, maxLength));
    }

    private static BizException unavailable() {
        return new BizException(50000, "系统异常");
    }

    private record Changes(Map<String, Object> before, Map<String, Object> after) {
    }
}
