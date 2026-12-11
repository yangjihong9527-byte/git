package com.yunchi.rc.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

/**
 * 统一解析用于安全判断的请求路径。
 * 必须与 Spring MVC 路由使用的解码规则保持一致，避免原始 URI 绕过入口或权限检查。
 */
public final class RequestPaths {
    private static final UrlPathHelper HELPER = new UrlPathHelper();

    static {
        HELPER.setRemoveSemicolonContent(true);
    }

    private RequestPaths() {
    }

    public static String path(HttpServletRequest request) {
        return HELPER.getPathWithinApplication(request);
    }
}
