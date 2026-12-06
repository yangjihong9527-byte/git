package com.yunchi.rc.auth.wechat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class RealWeChatAuthClientTest {

    @Test
    void acceptsSuccessWithOrWithoutUnionidAndErrcode() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new RealWeChatAuthClient("test-app", "test-secret", timeout -> builder.build());
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=test-app&secret=test-secret&js_code=first&grant_type=authorization_code"))
                .andRespond(withSuccess("{\"openid\":\"user-A\",\"unionid\":\"union-A\",\"session_key\":\"key-A\",\"errcode\":0}", MediaType.APPLICATION_JSON));
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=test-app&secret=test-secret&js_code=second&grant_type=authorization_code"))
                .andRespond(withSuccess("{\"openid\":\"user-B\",\"session_key\":\"key-B\"}", MediaType.APPLICATION_JSON));

        assertThat(client.exchangeCode("first"))
                .isEqualTo(new WeChatSession("user-A", "union-A", "key-A"));
        assertThat(client.exchangeCode("second"))
                .isEqualTo(new WeChatSession("user-B", null, "key-B"));
        server.verify();
    }

    @Test
    void classifiesInvalidBlockedAndUpstreamResponses() {
        assertCode("{\"errcode\":40029,\"errmsg\":\"invalid\"}", WeChatCodeInvalidException.class);
        assertCode("{\"errcode\":40163}", WeChatCodeInvalidException.class);
        assertCode("{\"errcode\":40226}", WeChatUserBlockedException.class);
        assertCode("{\"errcode\":45011}", WeChatUpstreamException.class);
        assertCode("{\"errcode\":-1}", WeChatUpstreamException.class);
        assertCode("{\"errcode\":45009}", WeChatUpstreamException.class);
        assertCode("{\"errcode\":12345}", WeChatUpstreamException.class);
        assertCode("{\"errcode\":\"unknown\"}", WeChatUpstreamException.class);
        assertCode("{\"errcode\":0}", WeChatUpstreamException.class);
        assertCode("not-json", WeChatUpstreamException.class);
    }

    @Test
    void nonSuccessHttpStatusIsUpstreamFailure() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new RealWeChatAuthClient("app", "secret", timeout -> builder.build());
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=app&secret=secret&js_code=code&grant_type=authorization_code"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> client.exchangeCode("code"))
                .isInstanceOf(WeChatUpstreamException.class);
        server.verify();
    }

    @Test
    void retriesConnectionFailureOnceButNotTimeout() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=app&secret=secret&js_code=code&grant_type=authorization_code"))
                .andRespond(withSuccess("{\"openid\":\"retry-user\"}", MediaType.APPLICATION_JSON));
        var attempts = new AtomicInteger();
        var client = new RealWeChatAuthClient("app", "secret", timeout -> {
            if (attempts.getAndIncrement() == 0) {
                return RestClient.builder().requestFactory((uri, method) -> {
                    throw new ConnectException("simulated connect failure");
                }).build();
            }
            return builder.build();
        });
        assertThat(client.exchangeCode("code").openid()).isEqualTo("retry-user");
        assertThat(attempts).hasValue(2);
        server.verify();

        var timeouts = new AtomicInteger();
        var timeoutClient = new RealWeChatAuthClient("app", "secret", timeout -> {
            timeouts.incrementAndGet();
            return RestClient.builder().requestFactory((uri, method) -> {
                throw new SocketTimeoutException("simulated timeout");
            }).build();
        });
        assertThatThrownBy(() -> timeoutClient.exchangeCode("code"))
                .isInstanceOf(WeChatUpstreamException.class);
        assertThat(timeouts).hasValue(1);
    }

    @Test
    void rejectsResponseAfterThreeSecondBudget() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=app&secret=secret&js_code=code&grant_type=authorization_code"))
                .andRespond(withSuccess("{\"openid\":\"late-user\"}", MediaType.APPLICATION_JSON));
        var client = new RealWeChatAuthClient("app", "secret", timeout -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new WeChatUpstreamException();
            }
            return builder.build();
        });

        long started = System.nanoTime();
        assertThatThrownBy(() -> client.exchangeCode("code"))
                .isInstanceOf(WeChatUpstreamException.class);
        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(4_000L);
    }

    private static void assertCode(String body, Class<? extends Throwable> expected) {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new RealWeChatAuthClient("app", "secret", timeout -> builder.build());
        server.expect(once(), requestTo("https://api.weixin.qq.com/sns/jscode2session?appid=app&secret=secret&js_code=code&grant_type=authorization_code"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.exchangeCode("code")).isInstanceOf(expected);
        server.verify();
    }
}
