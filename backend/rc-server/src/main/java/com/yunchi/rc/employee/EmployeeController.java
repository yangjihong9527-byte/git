package com.yunchi.rc.employee;

import com.yunchi.rc.audit.AuditAction;
import com.yunchi.rc.auth.ActorContext;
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
@RequestMapping("/api/admin/employees")
@RequirePermission("EMPLOYEE_MANAGE_EXECUTE")
public class EmployeeController {
    private final EmployeeService employees;
    private final IdempotencyService idempotency;
    private final Clock clock;

    public EmployeeController(EmployeeService employees, IdempotencyService idempotency, Clock clock) {
        this.employees = employees;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    @GetMapping
    public Result<EmployeeService.EmployeePage> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long storeId,
            @RequestParam(required = false) String roleCode,
            HttpServletRequest request) {
        return Result.success(employees.list(page, pageSize, keyword, status, storeId, roleCode),
                traceId(request), clock);
    }

    @GetMapping("/{id}")
    public Result<EmployeeService.EmployeeView> get(@PathVariable long id, HttpServletRequest request) {
        return Result.success(employees.get(id), traceId(request), clock);
    }

    @PostMapping
    public ResponseEntity<String> create(
            @RequestBody(required = false) CreateEmployeeRequest body,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        ActorContext actor = ActorContextHolder.get();
        String path = path(request);
        return idempotency.execute(AuditAction.EMPLOYEE_MANAGE_EXECUTE, null,
                "POST", path, requestId, body, () -> {
            EmployeeService.CreateRequest input = body == null ? null : new EmployeeService.CreateRequest(
                    body.username(), body.password(), body.realName(), body.phone(), body.dataScope(),
                    body.storeId(), body.cityCode(), body.roleCodes(), body.status());
            return Result.success(employees.create(input, actor), traceId(request), clock);
        });
    }

    @PutMapping("/{id}")
    public ResponseEntity<String> update(
            @PathVariable long id,
            @RequestBody(required = false) UpdateEmployeeRequest body,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        ActorContext actor = ActorContextHolder.get();
        String path = path(request);
        return idempotency.execute(AuditAction.EMPLOYEE_MANAGE_EXECUTE, id,
                "PUT", path, requestId, body, () -> {
            EmployeeService.UpdateRequest input = body == null ? null : new EmployeeService.UpdateRequest(
                    body.realName(), body.phone(), body.dataScope(), body.storeId(), body.cityCode(),
                    body.roleCodes(), body.status(), body.version());
            return Result.success(employees.update(id, input, actor), traceId(request), clock);
        });
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<String> delete(
            @PathVariable long id,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            HttpServletRequest request) {
        ActorContext actor = ActorContextHolder.get();
        String path = path(request);
        return idempotency.execute(AuditAction.EMPLOYEE_MANAGE_EXECUTE, id,
                "DELETE", path, requestId, null, () -> {
            employees.delete(id, actor);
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

    public record CreateEmployeeRequest(String username, String password, String realName,
                                        String phone, String dataScope, Long storeId,
                                        String cityCode, java.util.List<String> roleCodes,
                                        String status) {
    }

    public record UpdateEmployeeRequest(String realName, String phone, String dataScope,
                                        Long storeId, String cityCode, java.util.List<String> roleCodes,
                                        String status, Integer version) {
    }
}
