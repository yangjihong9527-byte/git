package com.yunchi.rc.auth;

/**
 * JWT 免认证路径的唯一来源。
 * 必须与 OpenAPI 中显式 security: [] 的操作保持一致。
 */
public final class PublicPaths {
    private PublicPaths() {
    }

    public static boolean isPublic(String method, String path) {
        if ("POST".equals(method) && (path.equals("/api/user/auth/login")
                || path.equals("/api/store/auth/login") || path.equals("/api/admin/auth/login")
                || path.equals("/api/user/auth/refresh") || path.equals("/api/store/auth/refresh")
                || path.equals("/api/admin/auth/refresh") || path.equals("/api/common/pay/callback"))) {
            return true;
        }
        return "GET".equals(method) && (path.equals("/api/user/stores")
                || path.equals("/api/user/models") || path.matches("/api/user/models/[^/]+")
                || path.equals("/api/common/health"));
    }
}
