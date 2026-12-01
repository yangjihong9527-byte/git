package com.yunchi.rc;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.data.redis.DataRedisTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataRedisTest
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class RedisIntegrationTest {

    @Autowired
    private StringRedisTemplate redis;

    @Test
    void writesReadsAndDeletesARealRedisValue() {
        String key = "m0:t5:" + UUID.randomUUID();
        try {
            redis.opsForValue().set(key, "ok", Duration.ofSeconds(30));

            assertThat(redis.opsForValue().get(key)).isEqualTo("ok");
        } finally {
            redis.delete(key);
        }
    }
}
