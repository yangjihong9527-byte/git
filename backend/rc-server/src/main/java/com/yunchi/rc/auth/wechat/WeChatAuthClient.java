package com.yunchi.rc.auth.wechat;

public interface WeChatAuthClient {
    WeChatSession exchangeCode(String jsCode);
}
