package com.yunchi.rc.auth;

public final class ActorContextHolder {
    private static final ThreadLocal<ActorContext> CURRENT = new ThreadLocal<>();

    private ActorContextHolder() {
    }

    public static ActorContext get() {
        return CURRENT.get();
    }

    static void set(ActorContext actor) {
        CURRENT.set(actor);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
