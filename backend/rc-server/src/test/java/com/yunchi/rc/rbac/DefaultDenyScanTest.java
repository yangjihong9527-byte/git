package com.yunchi.rc.rbac;

import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultDenyScanTest {

    @Test
    void rejectsProtectedHandlerWithoutPermissionAnnotation() throws Exception {
        var mapping = mapping("/api/admin/probe", RequestMethod.POST);
        var handler = handler(new ProbeController(), "unannotated");
        var scanner = scanner(Map.of(mapping, handler));

        assertThatThrownBy(scanner::afterSingletonsInstantiated)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("/api/admin/probe")
                .hasMessageContaining("ProbeController.unannotated");
    }

    @Test
    void acceptsMethodAndClassPermissionAnnotations() throws Exception {
        var methodMapping = mapping("/api/admin/orders/approve", RequestMethod.POST);
        var storeMapping = mapping("/api/store/profile", RequestMethod.GET);
        var handlers = Map.of(
                methodMapping, handler(new ProbeController(), "annotated"),
                storeMapping, handler(new StoreController(), "unannotated"));

        assertThatCode(() -> scanner(handlers).afterSingletonsInstantiated())
                .doesNotThrowAnyException();
    }

    @Test
    void exemptsAuthRouteOnlyForDocumentedHttpMethod() throws Exception {
        var loginPost = mapping("/api/admin/auth/login", RequestMethod.POST);
        var loginGet = mapping("/api/admin/auth/login", RequestMethod.GET);
        var handlers = Map.of(
                loginPost, handler(new ProbeController(), "unannotated"),
                loginGet, handler(new ProbeController(), "unannotated"));

        assertThatThrownBy(() -> scanner(handlers).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("/api/admin/auth/login");
    }

    private static DefaultDenyScanner scanner(Map<RequestMappingInfo, HandlerMethod> handlers) {
        var mappings = mock(RequestMappingHandlerMapping.class);
        when(mappings.getHandlerMethods()).thenReturn(handlers);
        return new DefaultDenyScanner(mappings);
    }

    private static RequestMappingInfo mapping(String path, RequestMethod method) {
        return RequestMappingInfo.paths(path).methods(method).build();
    }

    private static HandlerMethod handler(Object controller, String methodName) throws Exception {
        return new HandlerMethod(controller,
                controller.getClass().getDeclaredMethod(methodName));
    }

    static class ProbeController {
        @RequirePermission("ORDER_APPROVE_EXECUTE")
        public void annotated() { }

        public void unannotated() { }
    }

    @RequirePermission("STORE_PROFILE_VIEW")
    static class StoreController {
        public void unannotated() { }
    }
}
