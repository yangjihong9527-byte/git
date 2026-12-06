package com.yunchi.rc.auth.wechat;

import com.fasterxml.jackson.databind.JsonNode;
import com.yunchi.rc.common.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

public final class RealWeChatAuthClient implements WeChatAuthClient {

    private static final Logger log = LoggerFactory.getLogger(RealWeChatAuthClient.class);
    private static final String ENDPOINT = "https://api.weixin.qq.com/sns/jscode2session";
    private static final long BUDGET_NANOS = Duration.ofSeconds(3).toNanos();
    private static final ExecutorService REQUESTS = new ThreadPoolExecutor(
            0, 16, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), task -> {
                Thread thread = new Thread(task, "wechat-auth");
                thread.setDaemon(true);
                return thread;
            });

    private final String appId;
    private final String secret;
    private final Function<Duration, RestClient> clients;

    public RealWeChatAuthClient(String appId, String secret) {
        this(appId, secret, RealWeChatAuthClient::clientFor);
    }

    RealWeChatAuthClient(String appId, String secret, Function<Duration, RestClient> clients) {
        if (!StringUtils.hasText(appId) || !StringUtils.hasText(secret)) {
            throw new IllegalArgumentException("RC_WECHAT_APPID and RC_WECHAT_SECRET are required");
        }
        this.appId = appId;
        this.secret = secret;
        this.clients = clients;
    }

    @Override
    public WeChatSession exchangeCode(String jsCode) {
        if (!StringUtils.hasText(jsCode)) {
            throw new BizException(40001, "参数校验失败");
        }
        URI uri = UriComponentsBuilder.fromUriString(ENDPOINT)
                .queryParam("appid", appId)
                .queryParam("secret", secret)
                .queryParam("js_code", jsCode)
                .queryParam("grant_type", "authorization_code")
                .build().encode().toUri();
        long started = System.nanoTime();
        long deadline = started + BUDGET_NANOS;
        for (int attempt = 0; attempt < 2; attempt++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new WeChatUpstreamException();
            }
            Future<JsonNode> pending;
            try {
                pending = REQUESTS.submit(() -> clients.apply(Duration.ofNanos(remaining))
                        .get().uri(uri).retrieve().body(JsonNode.class));
            } catch (RejectedExecutionException e) {
                throw new WeChatUpstreamException();
            }
            try {
                JsonNode response = pending.get(remaining, TimeUnit.NANOSECONDS);
                if (System.nanoTime() >= deadline) {
                    throw new WeChatUpstreamException();
                }
                return classify(response, Duration.ofNanos(System.nanoTime() - started));
            } catch (TimeoutException e) {
                pending.cancel(true);
                log.warn("WeChat code exchange exceeded 3-second budget");
                throw new WeChatUpstreamException();
            } catch (InterruptedException e) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new WeChatUpstreamException();
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof ResourceAccessException access && attempt == 0
                        && isConnectFailure(access)) {
                    continue;
                }
                if (cause instanceof RestClientException) {
                    log.warn("WeChat code exchange transport or response failure after {} ms",
                            Duration.ofNanos(System.nanoTime() - started).toMillis());
                }
                throw new WeChatUpstreamException();
            }
        }
        throw new WeChatUpstreamException();
    }

    private static WeChatSession classify(JsonNode response, Duration elapsed) {
        if (response == null || !response.isObject()) {
            throw new WeChatUpstreamException();
        }
        JsonNode error = response.get("errcode");
        int code = error == null ? 0 : error.isIntegralNumber() ? error.intValue() : Integer.MIN_VALUE;
        if (code == 40029 || code == 40163) {
            log.info("WeChat code rejected, errcode={} elapsedMs={}", code, elapsed.toMillis());
            throw new WeChatCodeInvalidException();
        }
        if (code == 40226) {
            log.warn("WeChat risk block, errcode={} elapsedMs={}", code, elapsed.toMillis());
            throw new WeChatUserBlockedException();
        }
        if (code != 0) {
            log.warn("WeChat upstream error, errcode={} elapsedMs={}", code, elapsed.toMillis());
            throw new WeChatUpstreamException();
        }
        String openid = text(response, "openid");
        if (!StringUtils.hasText(openid)) {
            throw new WeChatUpstreamException();
        }
        return new WeChatSession(openid, text(response, "unionid"), text(response, "session_key"));
    }

    private static String text(JsonNode response, String field) {
        JsonNode value = response.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private static boolean isConnectFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException) {
                return true;
            }
        }
        return false;
    }

    private static RestClient clientFor(Duration remaining) {
        int budgetMs = (int) Math.max(1, remaining.toMillis());
        int connectMs = Math.min(1_000, budgetMs);
        int readMs = Math.max(1, budgetMs - connectMs);
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(connectMs);
        requests.setReadTimeout(readMs);
        return RestClient.builder().requestFactory(requests).build();
    }
}
