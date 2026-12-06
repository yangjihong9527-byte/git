package com.yunchi.rc.auth.wechat;

public record WeChatSession(String openid, String unionid, String sessionKey) {
}
