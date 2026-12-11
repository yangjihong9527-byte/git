package com.yunchi.rc.rbac;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.beans.factory.SmartInitializingSingleton;

import java.util.ArrayList;
import java.util.List;

@Component
public class DefaultDenyScanner implements SmartInitializingSingleton {
    private final RequestMappingHandlerMapping mappings;

    public DefaultDenyScanner(RequestMappingHandlerMapping mappings) {
        this.mappings = mappings;
    }

    @Override
    public void afterSingletonsInstantiated() {
        List<String> missing = new ArrayList<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            for (String path : mapping.getPatternValues()) {
                if (!isProtectedPath(path) || isAuthOperation(mapping, path)
                        || hasPermission(handler)) {
                    continue;
                }
                missing.add(path + " -> " + handler.getBeanType().getSimpleName()
                        + "." + handler.getMethod().getName());
            }
        });
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Protected API handlers need @RequirePermission: "
                    + String.join(", ", missing));
        }
    }

    private static boolean hasPermission(HandlerMethod handler) {
        return AnnotatedElementUtils.findMergedAnnotation(
                handler.getMethod(), RequirePermission.class) != null
                || AnnotatedElementUtils.findMergedAnnotation(
                handler.getBeanType(), RequirePermission.class) != null;
    }

    private static boolean isProtectedPath(String path) {
        return path.equals("/api/store") || path.startsWith("/api/store/")
                || path.equals("/api/admin") || path.startsWith("/api/admin/");
    }

    private static boolean isAuthOperation(RequestMappingInfo mapping, String path) {
        var methods = mapping.getMethodsCondition().getMethods();
        return ("/api/store/auth/login".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/store/auth/refresh".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/store/auth/logout".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/store/auth/password".equals(path) && methods.contains(RequestMethod.PUT))
                || ("/api/admin/auth/login".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/admin/auth/refresh".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/admin/auth/logout".equals(path) && methods.contains(RequestMethod.POST))
                || ("/api/admin/auth/password".equals(path) && methods.contains(RequestMethod.PUT));
    }
}
