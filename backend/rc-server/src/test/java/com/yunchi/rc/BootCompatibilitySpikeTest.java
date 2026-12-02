package com.yunchi.rc;

import com.yunchi.rc.config.ShedLockSpikeConfig;
import com.yunchi.rc.config.ShedLockSpikeJob;
import com.yunchi.rc.store.StoreMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.jdbc.Sql;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@Import(ShedLockSpikeConfig.class)
@EnabledIfEnvironmentVariable(named = "RC_W1_SPIKE_ENABLED", matches = "true")
class BootCompatibilitySpikeTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
            .withDatabaseName("rc")
            .withUsername("rc")
            .withPassword("rc");

    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void containerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
    }

    @Autowired
    private Flyway flyway;

    @Autowired
    private StoreMapper storeMapper;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private ShedLockSpikeJob lockJob;

    @Test
    @Sql(scripts = "/shedlock-spike.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    void bootsWithJakartaMysqlRedisMyBatisAndExclusiveJdbcLock() throws Exception {
        assertThat(SpringBootVersion.getVersion()).isEqualTo("3.3.13");
        assertThat(jakarta.servlet.Servlet.class).isNotNull();
        assertThat(flyway.info().all()).anyMatch(info -> info.getVersion() != null && info.getVersion().getVersion().equals("1"));
        assertThat(storeMapper.findEnabledByCityCode("NO_SPIKE_FIXTURE")).isEmpty();

        String key = "w1:spike:" + UUID.randomUUID();
        try {
            redis.opsForValue().set(key, "ok", Duration.ofSeconds(30));
            assertThat(redis.opsForValue().get(key)).isEqualTo("ok");
        } finally {
            redis.delete(key);
        }

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> firstCall = executor.submit(lockJob::run);
            assertThat(lockJob.awaitFirstEntry(Duration.ofSeconds(10))).isTrue();
            lockJob.run();
            lockJob.releaseFirstCall();
            firstCall.get(10, TimeUnit.SECONDS);
            assertThat(lockJob.executionCount()).isEqualTo(1);
        } finally {
            lockJob.releaseFirstCall();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }
}
