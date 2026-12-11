package com.yunchi.rc.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yunchi.rc.auth.ActorContext;
import com.yunchi.rc.auth.ActorContextHolder;
import com.yunchi.rc.auth.ClientIpResolver;
import com.yunchi.rc.auth.JwtAuthFilter;
import com.yunchi.rc.auth.JwtIssuer;
import com.yunchi.rc.auth.TokenRevocationService;
import com.yunchi.rc.common.exception.BizException;
import com.yunchi.rc.web.TraceIdFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")
class AuditWriterTest {
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final String KEY = Base64.getEncoder().encodeToString(
            "audit-writer-test-key-0123456789".getBytes(StandardCharsets.UTF_8));

    private final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager transactions;

    @BeforeAll
    void startDatabase() {
        mysql.start();
        var source = new DriverManagerDataSource(mysql.getJdbcUrl(),
                mysql.getUsername(), mysql.getPassword());
        jdbc = new JdbcTemplate(source);
        transactions = new DataSourceTransactionManager(source);
    }

    @BeforeEach
    void resetProbeTable() {
        jdbc.execute("DROP TABLE IF EXISTS business_probe");
        jdbc.execute("CREATE TABLE business_probe (id BIGINT PRIMARY KEY, amount INT NOT NULL) ENGINE=InnoDB");
        jdbc.update("INSERT INTO business_probe (id, amount) VALUES (1, 100)");
    }

    @AfterAll
    void stopDatabase() {
        mysql.stop();
    }

    @Test
    void writesCompleteActorContextAndOnlyChangedMaskedFields() throws Exception {
        var saved = new AtomicReference<AuditRecord>();
        var mapper = mock(OperationLogMapper.class);
        when(mapper.insert(any(AuditRecord.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return 1;
        });
        var writer = writer(mapper);
        var request = request("203.0.113.7, 10.2.0.4");
        var before = Map.of("phone", "13800138000", "nickname", "unchanged", "passwordHash", "never-store");
        var after = Map.of("phone", "13800139999", "nickname", "unchanged", "accessToken", "never-store");

        withActorAndRequest(actor(), request, () -> new TransactionTemplate(transactions)
                .executeWithoutResult(status -> writer.write(AuditAction.SENSITIVE_VIEW,
                        31L, "  客户资料核验  ", before, after)));

        var record = saved.get();
        assertThat(record).isNotNull();
        assertThat(record.traceId()).isEqualTo("trace-audit-test");
        assertThat(record.operatorType()).isEqualTo("ADMIN");
        assertThat(record.operatorId()).isEqualTo(7L);
        assertThat(record.actionCode()).isEqualTo("SENSITIVE_VIEW");
        assertThat(record.resourceType()).isEqualTo("SENSITIVE");
        assertThat(record.resourceId()).isEqualTo(31L);
        assertThat(record.beforeJson()).isEqualTo("{\"phone\":\"138****8000\"}");
        assertThat(record.afterJson()).isEqualTo("{\"phone\":\"138****9999\"}");
        assertThat(record.reason()).isEqualTo("客户资料核验");
        assertThat(record.ip()).isEqualTo("203.0.113.7");
        assertThat(record.userAgent()).isEqualTo("audit-test-agent");
        assertThat(record.result()).isEqualTo("SUCCESS");
        assertThat(record.errorCode()).isNull();
    }

    @Test
    void rollsBackBusinessWriteWhenAuditInsertFails() throws Exception {
        var mapper = mock(OperationLogMapper.class);
        when(mapper.insert(any(AuditRecord.class))).thenReturn(0);
        var writer = writer(mapper);
        var request = request(null);

        assertThatThrownBy(() -> withActorAndRequest(actor(), request, () ->
                new TransactionTemplate(transactions).executeWithoutResult(status -> {
                    jdbc.update("UPDATE business_probe SET amount=200 WHERE id=1");
                    writer.write(AuditAction.REFUND_EXECUTE, 31L, "退款执行",
                            Map.of("amount", 100), Map.of("amount", 200));
                })))
                .isInstanceOf(BizException.class)
                .satisfies(error -> assertThat(((BizException) error).getCode()).isEqualTo(50000));

        assertThat(jdbc.queryForObject("SELECT amount FROM business_probe WHERE id=1", Integer.class))
                .isEqualTo(100);
    }

    @Test
    void marksServiceFailureWithItsBusinessCode() throws Exception {
        var saved = new AtomicReference<AuditRecord>();
        var mapper = mock(OperationLogMapper.class);
        when(mapper.insert(any(AuditRecord.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return 1;
        });
        var writer = writer(mapper);

        withActorAndRequest(actor(), request(null), () -> writer.writeFailure(
                AuditAction.EMPLOYEE_MANAGE_EXECUTE, 7L, null,
                Map.of("status", "ENABLED"), Map.of("status", "DISABLED"), 40901));

        assertThat(saved.get().result()).isEqualTo("FAILED");
        assertThat(saved.get().errorCode()).isEqualTo("40901");
        assertThat(saved.get().beforeJson()).isEqualTo("{\"status\":\"ENABLED\"}");
        assertThat(saved.get().afterJson()).isEqualTo("{\"status\":\"DISABLED\"}");
    }

    @Test
    void masksCollectionPiiInAuditJsonWithoutMaskingBusinessNames() throws Exception {
        var saved = new AtomicReference<AuditRecord>();
        var mapper = mock(OperationLogMapper.class);
        when(mapper.insert(any(AuditRecord.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return 1;
        });
        var writer = writer(mapper);
        var after = Map.of(
                "phones", List.of("13800138000"),
                "names", List.of("张三"),
                "roleName", "自定义审核员");

        withActorAndRequest(actor(), request(null), () -> new TransactionTemplate(transactions)
                .executeWithoutResult(status -> writer.write(AuditAction.EMPLOYEE_MANAGE_EXECUTE,
                        9L, null, null, after)));

        assertThat(saved.get().afterJson())
                .contains("138****8000")
                .contains("张*")
                .contains("自定义审核员")
                .doesNotContain("13800138000")
                .doesNotContain("张三");
    }

    @Test
    void marksJsonTruncatedWhenAChangeExceedsEightKilobytes() throws Exception {
        var saved = new AtomicReference<AuditRecord>();
        var mapper = mock(OperationLogMapper.class);
        when(mapper.insert(any(AuditRecord.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return 1;
        });
        var writer = writer(mapper);
        var after = new LinkedHashMap<String, Object>();
        after.put("memo", "x".repeat(9000));

        withActorAndRequest(actor(), request(null), () -> new TransactionTemplate(transactions)
                .executeWithoutResult(status -> writer.write(AuditAction.CONFIG_MANAGE_EXECUTE,
                        null, "参数更新", null, after)));

        var json = saved.get().afterJson();
        assertThat(json.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(8192);
        assertThat(new ObjectMapper().readTree(json).path("_truncated").asBoolean()).isTrue();
    }

    private AuditWriter writer(OperationLogMapper mapper) {
        var trustedProxies = new MockEnvironment().withProperty("RC_TRUSTED_PROXIES", "10.0.0.0/8");
        return new AuditWriter(mapper, new SensitiveMasker(), new ObjectMapper(),
                new ClientIpResolver(trustedProxies), transactions);
    }

    private void withActorAndRequest(ActorContext actor, MockHttpServletRequest request,
                                    Runnable action) throws Exception {
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var jwt = new JwtIssuer("test:" + KEY, "test", clock);
        var identity = new JwtIssuer.Identity(actor.uid(), actor.entryType(), actor.storeId(),
                actor.cityCode(), actor.tokenVersion());
        var revocations = mock(TokenRevocationService.class);
        when(revocations.actor(identity)).thenReturn(actor);
        request.addHeader("Authorization", "Bearer " + jwt.issue(identity));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        MDC.put(TraceIdFilter.TRACE_ID_ATTRIBUTE, "trace-audit-test");
        try {
            new JwtAuthFilter(jwt, revocations, new ObjectMapper(), clock).doFilter(
                    request, new MockHttpServletResponse(), (req, res) -> action.run());
        } finally {
            RequestContextHolder.resetRequestAttributes();
            MDC.remove(TraceIdFilter.TRACE_ID_ATTRIBUTE);
        }
        assertThat(ActorContextHolder.get()).isNull();
    }

    private static MockHttpServletRequest request(String forwardedFor) {
        var request = new MockHttpServletRequest("POST", "/api/admin/audit-test");
        request.setRemoteAddr("10.1.2.3");
        request.addHeader("User-Agent", "audit-test-agent");
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        return request;
    }

    private static ActorContext actor() {
        return new ActorContext(7, "ADMIN", null, null, 0, false);
    }
}
