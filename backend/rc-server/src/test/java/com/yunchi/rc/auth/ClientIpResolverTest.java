package com.yunchi.rc.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientIpResolverTest {

    @Test
    void ignoresForwardedHeaderFromUntrustedPeer() {
        var resolver = resolver("");
        var request = request("203.0.113.9", "198.51.100.4");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.9");
    }

    @Test
    void selectsRightmostNonTrustedAddressFromTrustedProxyChain() {
        var resolver = resolver("10.0.0.0/8,192.0.2.0/24");
        var request = request("10.1.2.3", "203.0.113.7, 192.0.2.10");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.7");
    }

    @Test
    void fallsBackToPeerAddressWhenForwardedChainIsMalformed() {
        var resolver = resolver("10.0.0.0/8");
        var request = request("10.1.2.3", "203.0.113.7,not-an-ip");

        assertThat(resolver.resolve(request)).isEqualTo("10.1.2.3");
    }

    @Test
    void rejectsInvalidTrustedProxyNetworkConfiguration() {
        assertThatThrownBy(() -> resolver("10.0.0.0/99"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prefix");
    }

    private static ClientIpResolver resolver(String trustedProxies) {
        return new ClientIpResolver(new MockEnvironment()
                .withProperty("RC_TRUSTED_PROXIES", trustedProxies));
    }

    private static MockHttpServletRequest request(String remoteAddress, String forwardedFor) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddress);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }
}
