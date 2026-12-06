package com.yunchi.rc.auth.wechat;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("test")
public final class FakeWeChatAuthClient implements WeChatAuthClient {
    @Override
    public WeChatSession exchangeCode(String jsCode) {
        if (jsCode != null && jsCode.startsWith("ok:") && jsCode.length() > 3) {
            String openid = jsCode.substring(3);
            return new WeChatSession(openid, "union-" + openid, "test-session");
        }
        if (jsCode != null && jsCode.startsWith("ok-nounionid:") && jsCode.length() > 13) {
            return new WeChatSession(jsCode.substring(13), null, "test-session");
        }
        if ("invalid".equals(jsCode) || "expired".equals(jsCode)) {
            throw new WeChatCodeInvalidException();
        }
        if ("blocked".equals(jsCode)) {
            throw new WeChatUserBlockedException();
        }
        throw new WeChatUpstreamException();
    }
}
