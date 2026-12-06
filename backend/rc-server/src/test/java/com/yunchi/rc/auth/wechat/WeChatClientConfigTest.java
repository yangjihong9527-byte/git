package com.yunchi.rc.auth.wechat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class WeChatClientConfigTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(WeChatClientConfig.class, FakeWeChatAuthClient.class);

    @Test
    void productionRequiresCredentials() {
        context.run(app -> {
            assertThat(app).hasFailed();
            assertThat(app.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("RC_WECHAT_APPID");
        });
    }

    @Test
    void testProfileUsesFakeWithoutCredentials() {
        context.withInitializer(app -> app.getEnvironment().setActiveProfiles("test"))
                .run(app -> {
                    assertThat(app).hasNotFailed();
                    assertThat(app).hasSingleBean(WeChatAuthClient.class);
                    assertThat(app.getBean(WeChatAuthClient.class))
                            .isInstanceOf(FakeWeChatAuthClient.class);
                });
    }

    @Test
    void productionUsesRealClientWhenCredentialsExist() {
        context.withPropertyValues("RC_WECHAT_APPID=app", "RC_WECHAT_SECRET=secret")
                .run(app -> {
                    assertThat(app).hasNotFailed();
                    assertThat(app.getBean(WeChatAuthClient.class))
                            .isInstanceOf(RealWeChatAuthClient.class);
                });
    }
}
