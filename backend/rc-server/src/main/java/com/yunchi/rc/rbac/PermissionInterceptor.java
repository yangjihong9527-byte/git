package com.yunchi.rc.rbac;

import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.RequestPaths;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

@Component
public class PermissionInterceptor implements HandlerInterceptor {
    private final PermissionService permissions;

    public PermissionInterceptor(PermissionService permissions) {
        this.permissions = permissions;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        String path = matchedPath(request);
        if (!isProtectedPath(path) || isAuthOperation(request.getMethod(), path)) {
            return true;
        }
        RequirePermission required = AnnotatedElementUtils.findMergedAnnotation(
                method.getMethod(), RequirePermission.class);
        if (required == null) {
            required = AnnotatedElementUtils.findMergedAnnotation(
                    method.getBeanType(), RequirePermission.class);
        }
        ActorContext actor = ActorContextHolder.get();
        if (required == null || actor == null || !permissions.hasPermission(actor, required.value())) {
            throw new BizException(40300, "无权限");
        }
        return true;
    }

    private static boolean isProtectedPath(String path) {
        return path.equals("/api/store") || path.startsWith("/api/store/")
                || path.equals("/api/admin") || path.startsWith("/api/admin/");
    }

    private static boolean isAuthOperation(String method, String path) {
        return ("POST".equals(method) && (path.equals("/api/store/auth/login")
                || path.equals("/api/store/auth/refresh") || path.equals("/api/store/auth/logout")
                || path.equals("/api/admin/auth/login") || path.equals("/api/admin/auth/refresh")
                || path.equals("/api/admin/auth/logout")))
                || ("PUT".equals(method) && (path.equals("/api/store/auth/password")
                || path.equals("/api/admin/auth/password")));
    }

    private static String matchedPath(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (pattern instanceof String value && !value.isBlank()) {
            return value;
        }
        return RequestPaths.path(request);
    }
}
