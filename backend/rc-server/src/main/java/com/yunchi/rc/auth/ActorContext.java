package com.yunchi.rc.auth;

public record ActorContext(long uid, String entryType, Long storeId, String cityCode,
                           int tokenVersion, boolean mustChangePassword) {
    public static ActorContext from(JwtIssuer.Identity identity, boolean mustChangePassword) {
        return new ActorContext(identity.uid(), identity.entryType(), identity.storeId(),
                identity.cityCode(), identity.tokenVersion(), mustChangePassword);
    }
}
