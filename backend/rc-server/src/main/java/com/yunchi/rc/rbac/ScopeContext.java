package com.yunchi.rc.rbac;

public record ScopeContext(ScopeType type, Long userId, Long storeId) {
    public ScopeContext {
        boolean valid = type == ScopeType.SELF && userId != null && storeId == null
                || type == ScopeType.STORE && userId == null && storeId != null
                || type == ScopeType.ALL && userId == null && storeId == null;
        if (!valid) {
            throw new IllegalArgumentException("Scope context does not match its type");
        }
    }

    public static ScopeContext self(long userId) {
        return new ScopeContext(ScopeType.SELF, userId, null);
    }

    public static ScopeContext store(long storeId) {
        return new ScopeContext(ScopeType.STORE, null, storeId);
    }

    public static ScopeContext all() {
        return new ScopeContext(ScopeType.ALL, null, null);
    }
}
