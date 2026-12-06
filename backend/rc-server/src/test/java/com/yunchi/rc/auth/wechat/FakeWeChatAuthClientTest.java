package com.yunchi.rc.auth.wechat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakeWeChatAuthClientTest {

    private final FakeWeChatAuthClient client = new FakeWeChatAuthClient();

    @Test
    void returnsOpenidWithOptionalUnionid() {
        assertThat(client.exchangeCode("ok:open-A"))
                .isEqualTo(new WeChatSession("open-A", "union-open-A", "test-session"));
        assertThat(client.exchangeCode("ok-nounionid:open-B"))
                .isEqualTo(new WeChatSession("open-B", null, "test-session"));
    }

    @Test
    void classifiesInvalidRiskAndUpstreamCodes() {
        assertThatThrownBy(() -> client.exchangeCode("invalid"))
                .isInstanceOf(WeChatCodeInvalidException.class);
        assertThatThrownBy(() -> client.exchangeCode("expired"))
                .isInstanceOf(WeChatCodeInvalidException.class);
        assertThatThrownBy(() -> client.exchangeCode("blocked"))
                .isInstanceOf(WeChatUserBlockedException.class);
        assertThatThrownBy(() -> client.exchangeCode("upstream-error"))
                .isInstanceOf(WeChatUpstreamException.class);
        assertThatThrownBy(() -> client.exchangeCode("unexpected"))
                .isInstanceOf(WeChatUpstreamException.class);
    }
}
