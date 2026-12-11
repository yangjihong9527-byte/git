package com.yunchi.rc.audit;

public record AuditRecord(String traceId, String operatorType, Long operatorId,
                          String actionCode, String resourceType, Long resourceId,
                          String beforeJson, String afterJson, String reason,
                          String ip, String userAgent, String result, String errorCode) {
}
