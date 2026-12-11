package com.yunchi.rc.rbac;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.audit.AuditWriter;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.common.exception.BizException;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

@Component
public class SensitiveViewGuard {
    private final PermissionService permissions;
    private final AuditWriter audit;

    public SensitiveViewGuard(PermissionService permissions, AuditWriter audit) {
        this.permissions = permissions;
        this.audit = audit;
    }

    public <T> T read(long resourceId, String reason, Supplier<T> plaintext) {
        ActorContext actor = ActorContextHolder.get();
        if (actor == null || !permissions.hasPermission(actor, "SENSITIVE_VIEW")) {
            throw new BizException(40300, "无权限");
        }
        if (reason == null || reason.isBlank() || reason.trim().codePointCount(0, reason.trim().length()) > 200) {
            throw new BizException(40001, "参数校验失败");
        }
        T value = plaintext.get();
        audit.write(AuditAction.SENSITIVE_VIEW, resourceId, reason, null, null);
        return value;
    }
}
