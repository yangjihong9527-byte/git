package com.yunchi.rc.rbac;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionCacheTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ActorContext actor = new ActorContext(7, "ADMIN", null, null, 0, false);

    @Test
    void returnsCachedPermissionsWhenRedisIsAvailable() {
        var valueOps = valueOps();
        var redis = redis(valueOps, setOps());
        when(valueOps.get(anyString())).thenReturn("[\"ORDER_VIEW\",\"AUDIT_LOG_VIEW\"]");

        var cache = new PermissionCache(redis, json);

        assertThat(cache.get(actor, "signature"))
                .containsExactlyInAnyOrder("ORDER_VIEW", "AUDIT_LOG_VIEW");
    }

    @Test
    void returnsNullInsteadOfFailingWhenRedisReadFails() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("redis down"));

        var cache = new PermissionCache(redis, json);

        assertThat(cache.get(actor, "signature")).isNull();
    }

    @Test
    void cacheWriteAndEvictionFailuresDoNotThrow() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("redis down"));
        when(redis.opsForSet()).thenThrow(new RedisConnectionFailureException("redis down"));

        var cache = new PermissionCache(redis, json);

        assertThatCode(() -> cache.put(actor, "signature", Set.of("ORDER_VIEW")))
                .doesNotThrowAnyException();
        assertThatCode(() -> cache.evictEmployee(actor.uid()))
                .doesNotThrowAnyException();
    }

    @Test
    void writesPermissionsToRedis() {
        var valueOps = valueOps();
        var setOps = setOps();
        var redis = redis(valueOps, setOps);

        new PermissionCache(redis, json).put(actor, "signature", Set.of("ORDER_VIEW"));

        verify(valueOps).set(anyString(), anyString(), any(Duration.class));
        verify(setOps).add(anyString(), anyString());
        verify(redis).expire(anyString(), any(Duration.class));
    }

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, String> valueOps() {
        return (ValueOperations<String, String>) mock(ValueOperations.class);
    }

    @SuppressWarnings("unchecked")
    private static SetOperations<String, String> setOps() {
        return (SetOperations<String, String>) mock(SetOperations.class);
    }

    private static StringRedisTemplate redis(ValueOperations<String, String> valueOps,
                                             SetOperations<String, String> setOps) {
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.opsForSet()).thenReturn(setOps);
        return redis;
    }
}
