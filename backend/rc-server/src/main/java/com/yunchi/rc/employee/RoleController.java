package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.common.api.Result;
import com.yunchi.rc.rbac.RequirePermission;
import com.yunchi.rc.web.RequestPaths;
import com.yunchi.rc.web.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;

@RestController
@RequestMapping("/api/admin/roles")
@RequirePermission("ROLE_MANAGE_EXECUTE")
public class RoleController {
    private final RoleService roles;
    private final IdempotencyService idempotency;
    private final Clock clock;

    public RoleController(RoleService roles, IdempotencyService idempotency, Clock clock) {
        this.roles = roles;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    @GetMapping
    public Result<RoleService.RolePage> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            HttpServletRequest request) {
        return Result.success(roles.list(page, pageSize, keyword, status), traceId(request), clock);
    }

    @GetMapping("/{id}")
    public Result<RoleService.RoleView> get(@PathVariable long id, HttpServletRequest request) {
        return Result.success(roles.get(id), traceId(request), clock);
    }

    @PostMapping
    public ResponseEntity<String> create(
            @RequestBody(required = false) CreateRoleRequest body,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        String path = path(request);
        return idempotency.execute(AuditAction.ROLE_MANAGE_EXECUTE, null,
                "POST", path, requestId, body, () -> {
            RoleService.CreateRequest input = body == null ? null : new RoleService.CreateRequest(
                    body.roleCode(), body.roleName(), body.description(), body.permissionCodes());
            return Result.success(roles.create(input), traceId(request), clock);
        });
    }

    @PutMapping("/{id}")
    public ResponseEntity<String> update(
            @PathVariable long id,
            @RequestBody(required = false) UpdateRoleRequest body,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        String path = path(request);
        return idempotency.execute(AuditAction.ROLE_MANAGE_EXECUTE, id,
                "PUT", path, requestId, body, () -> {
            RoleService.UpdateRequest input = body == null ? null : new RoleService.UpdateRequest(
                    body.roleName(), body.description(), body.permissionCodes(), body.version());
            return Result.success(roles.update(id, input), traceId(request), clock);
        });
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<String> delete(
            @PathVariable long id,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        String path = path(request);
        return idempotency.execute(AuditAction.ROLE_MANAGE_EXECUTE, id,
                "DELETE", path, requestId, null, () -> {
            roles.delete(id);
            return Result.success(null, traceId(request), clock);
        });
    }

    private static String traceId(HttpServletRequest request) {
        Object value = request.getAttribute(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        return value instanceof String id ? id : "";
    }

    private static String path(HttpServletRequest request) {
        return RequestPaths.path(request);
    }

    public record CreateRoleRequest(String roleCode, String roleName,
                                    String description, java.util.List<String> permissionCodes) {
    }

    public record UpdateRoleRequest(String roleName, String description,
                                    java.util.List<String> permissionCodes, Integer version) {
    }
}
