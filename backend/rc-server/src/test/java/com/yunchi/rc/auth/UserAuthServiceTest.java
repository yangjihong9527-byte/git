package com.yunchi.rc.auth;

import com.yunchi.rc.auth.wechat.FakeWeChatAuthClient;
import com.yunchi.rc.auth.wechat.WeChatCodeInvalidException;
import com.yunchi.rc.auth.wechat.WeChatUpstreamException;
import com.yunchi.rc.auth.wechat.WeChatUserBlockedException;
import com.yunchi.rc.common.exception.BizException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class UserAuthServiceTest {

    @Test
    void logsInByOpenidAndRejectsInvalidOrBlockedCodes() throws Exception {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            var service = new UserAuthService(new FakeWeChatAuthClient(), jdbc,
                    new DataSourceTransactionManager(source));

            UserAuthService.UserIdentity first = service.login("ok:openid-A");
            assertThat(first.id()).isPositive();
            assertThat(first.tokenVersion()).isZero();
            assertThat(service.login("ok-nounionid:openid-A")).isEqualTo(first);
            assertThat(count(jdbc)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT phone FROM `user` WHERE id=?", String.class, first.id()))
                    .isNull();

            assertThatThrownBy(() -> service.login("invalid"))
                    .isInstanceOf(WeChatCodeInvalidException.class);
            assertThatThrownBy(() -> service.login("blocked"))
                    .isInstanceOf(WeChatUserBlockedException.class);
            assertThatThrownBy(() -> service.login("upstream-error"))
                    .isInstanceOf(WeChatUpstreamException.class);
            assertThatThrownBy(() -> service.login(" "))
                    .isInstanceOf(BizException.class).satisfies(error ->
                            assertThat(((BizException) error).getCode()).isEqualTo(40001));
            assertThat(count(jdbc)).isEqualTo(1);

            jdbc.update("UPDATE `user` SET status='DISABLED' WHERE id=?", first.id());
            assertThatThrownBy(() -> service.login("ok:openid-A"))
                    .isInstanceOf(BizException.class).satisfies(error ->
                            assertThat(((BizException) error).getCode()).isEqualTo(40100));
        }
    }

    @Test
    void concurrentFirstLoginCreatesOneUser() throws Exception {
        try (MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
            Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
            var jdbc = new JdbcTemplate(source);
            var service = new UserAuthService(new FakeWeChatAuthClient(), jdbc,
                    new DataSourceTransactionManager(source));
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var first = pool.submit(() -> { start.await(); return service.login("ok:same-openid"); });
                var second = pool.submit(() -> { start.await(); return service.login("ok:same-openid"); });
                start.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(second.get(10, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }
            assertThat(count(jdbc)).isEqualTo(1);
        }
    }

    private static int count(JdbcTemplate jdbc) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM `user`", Integer.class);
    }
}
