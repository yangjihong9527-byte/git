package com.yunchi.rc.auth.wechat;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
public class WeChatClientConfig {

    @Bean
    @Profile("!test")
    public WeChatAuthClient realWeChatAuthClient(Environment environment) {
        return new RealWeChatAuthClient(
                environment.getProperty("RC_WECHAT_APPID"),
                environment.getProperty("RC_WECHAT_SECRET"));
    }
}
