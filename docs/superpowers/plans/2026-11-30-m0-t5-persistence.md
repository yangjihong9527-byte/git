# M0-T5 持久层、缓存与 JSON 配置实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 `rc-server` 接入 MyBatis 与 Redis，提供一个按城市查询启用门店的 mapper，并明确 Jackson 日期序列化行为。

**Architecture:** Spring Boot 自动配置 MyBatis、`StringRedisTemplate` 与 `ObjectMapper`。只读 `StoreMapper` 查询冻结基线的 `store` 表；真实 MySQL/Redis 集成测试通过 `RC_M0_IT_ENABLED=true` 显式启用。

**Tech Stack:** Java 17、Spring Boot 3.3.13、MyBatis Spring Boot Starter 3.0.4、Spring Data Redis、MySQL 8、Redis 7、JUnit 5。

**Spec:** `docs/superpowers/specs/2026-11-30-m0-t5-persistence-design.md`

## Global Constraints

- 使用 Spring Boot 3.3.13 与 JDK 17。
- 不改冻结的 `V1__baseline.sql`、`ddl-v1-baseline.md`、状态契约或错误码契约。
- 不新增 Controller、路由、业务 Service、缓存策略或第四个 Maven 子模块。
- 不将真实密码写入仓库；Redis 参数从环境变量读取。
- 新增 MyBatis 与 Spring Data Redis 依赖必须记入新 ADR；MyBatis Starter 3.0.4 的发布 POM、Boot BOM 解析结果及真实 mapper 集成核验记录在 ADR-0007。
- 普通测试不依赖本地服务；MySQL/Redis 集成测试只有显式启用且真实服务可达时才执行。
- 保留开始任务时工作区的全部未提交改动，不提交或清理现有改动。

---

### Task 1: 接入依赖并定义 Jackson 日期行为

**Files:**
- Modify: `backend/rc-server/pom.xml`
- Modify: `backend/rc-server/src/main/resources/application.yml`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/JacksonSettingsTest.java`

**Interfaces:**
- 使用 Spring Boot 管理 Redis Starter 版本；MyBatis Starter 固定为 `3.0.4`。
- Jackson 继续由 Spring Boot 自动配置，不声明自定义全局 `ObjectMapper`。

- [ ] **Step 1: 添加依赖配置**

在 `rc-server/pom.xml` 增加 `org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.4` 与 `org.springframework.boot:spring-boot-starter-data-redis`。检查发布 POM 与项目有效依赖版本；确认项目 BOM 仍解析 Boot 3.3.13，并用后续真实 mapper 集成测试核验应用上下文和查询。若解析版本与计划不符，停止并修订规格。

- [ ] **Step 2: 编写 Jackson 行为测试**

创建 `JacksonSettingsTest`，序列化固定时刻，验证时区为 `Asia/Shanghai` 且日期输出为字符串：

```java
@JsonTest
class JacksonSettingsTest {
    @Autowired ObjectMapper objectMapper;

    @Test
    void serializesDateAsShanghaiIsoString() throws Exception {
        DatePayload value = new DatePayload(
                Date.from(Instant.parse("2026-11-30T00:00:00Z")));

        assertThat(objectMapper.writeValueAsString(value))
                .isEqualTo("{\"value\":\"2026-11-30T08:00:00.000+08:00\"}");
    }

    @Test
    void keepsUnifiedResultFiveFieldsAndShanghaiTimestamp() throws Exception {
        Result<String> result = Result.success("ok", "trace-1",
                Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC));
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(result));

        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "code", "msg", "data", "traceId", "timestamp");
        assertThat(json.get("timestamp").asText()).isEqualTo("2026-11-30 08:00:00");
    }

    private record DatePayload(Date value) {}
}
```

- [ ] **Step 3: 运行测试确认失败原因**

运行 `mvn -f backend/pom.xml -Duser.timezone=UTC -Dtest=JacksonSettingsTest test`，将 JVM 默认时区固定为 UTC，避免本机时区掩盖缺少配置的问题。预期日期 JSON 的 offset 与固定 JSON 不同；统一响应断言必须同时保持五个字段和 `Asia/Shanghai` 时间字符串。若因依赖或测试配置错误而失败，先修正测试环境，不继续实现。

- [ ] **Step 4: 配置 Jackson 并验证**

在 `application.yml` 设置 `spring.jackson.time-zone: Asia/Shanghai` 和 `spring.jackson.serialization.write-dates-as-timestamps: false`。重跑 `JacksonSettingsTest`，确认固定 JSON 完全匹配。

### Task 2: 实现门店查询并用真实 MySQL 集成验证

**Files:**
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/store/StoreRecord.java`
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/store/StoreMapper.java`
- Create: `backend/rc-server/src/main/resources/mapper/StoreMapper.xml`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/store/StoreMapperIntegrationTest.java`
- Modify: `backend/rc-server/src/main/resources/application.yml`

**Interfaces:**
- `List<StoreRecord> StoreMapper.findEnabledByCityCode(String cityCode)`。
- 仅查询 `id`、`store_no`、`name`、`city_code`、`address`、`status`；结果按 `id` 升序。

- [ ] **Step 1: 编写真实 MySQL 集成测试**

创建 `StoreMapperIntegrationTest`，使用 `@SpringBootTest`、`@Transactional` 和 JUnit 5 的 `@EnabledIfEnvironmentVariable(named = "RC_M0_IT_ENABLED", matches = "true")`。测试为城市编码和门店编号生成唯一的合成值，通过 `JdbcTemplate` 插入目标城市的 ENABLED/DISABLED 记录与另一城市的 ENABLED 记录，然后通过 `SqlSession.selectList("com.yunchi.rc.store.StoreMapper.findEnabledByCityCode", cityCode)` 调用真实映射语句，断言只返回目标城市 ENABLED 门店且按 `id` 升序。查询结果用反射调用 record 的 `storeNo()` 访问器，测试不依赖尚未创建的生产 DTO 类型。

- [ ] **Step 2: 启动服务并确认测试能捕获查询缺失**

确保本机 MySQL 8 可达且 `rc` schema 已执行 V1 迁移，然后在 PowerShell 设置 `$env:RC_M0_IT_ENABLED='true'` 并运行 `mvn -f backend/pom.xml '-Dtest=StoreMapperIntegrationTest' test`。预期缺少 SQL 映射语句时，MyBatis 抛出未绑定 statement 错误；若失败原因是连接不可达，先修复测试环境。测试核心行为如下：

```java
String statement = "com.yunchi.rc.store.StoreMapper.findEnabledByCityCode";
List<?> rows = sqlSession.selectList(statement, cityCode);

assertThat(rows).hasSize(2);
assertThat(rows.stream()
        .map(row -> {
            try {
                return row.getClass().getMethod("storeNo").invoke(row);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }))
        .containsExactly(firstEnabledStoreNo, secondEnabledStoreNo);
```

- [ ] **Step 3: 编写最小查询实现**

在失败测试确认缺少映射语句后，增加只读 `StoreRecord`、带 `@Mapper` 的 `StoreMapper` 与 mapper XML。SQL 使用 `#{cityCode}` 参数，不拼接用户输入；条件固定为 `city_code = #{cityCode}` 与 `status = 'ENABLED'`，`ORDER BY id ASC`。配置 `mybatis.mapper-locations: classpath*:mapper/**/*.xml` 与 `map-underscore-to-camel-case: true`。

```java
public record StoreRecord(
        Long id, String storeNo, String name,
        String cityCode, String address, String status) {}

@Mapper
public interface StoreMapper {
    List<StoreRecord> findEnabledByCityCode(String cityCode);
}
```

```xml
<mapper namespace="com.yunchi.rc.store.StoreMapper">
    <select id="findEnabledByCityCode" parameterType="string"
            resultType="com.yunchi.rc.store.StoreRecord">
        SELECT id, store_no, name, city_code, address, status
        FROM store
        WHERE city_code = #{cityCode} AND status = 'ENABLED'
        ORDER BY id ASC
    </select>
</mapper>
```

- [ ] **Step 4: 重跑集成测试**

用同一 PowerShell 命令重跑 `StoreMapperIntegrationTest`，确认测试真实连接 MySQL 并通过；查看报告中的执行数，不能把全部跳过当成通过。

### Task 3: 配置 Redis 并验证真实读写

**Files:**
- Modify: `backend/rc-server/src/main/resources/application.yml`
- Modify: `.env.example`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/RedisIntegrationTest.java`

**Interfaces:**
- Spring 注入 `StringRedisTemplate`；连接属性来自 `RC_REDIS_HOST`、`RC_REDIS_PORT`、`RC_REDIS_PASSWORD`。

- [ ] **Step 1: 编写真实 Redis 集成测试**

创建 `RedisIntegrationTest`，仅当 `RC_M0_IT_ENABLED=true` 时执行。注入 `StringRedisTemplate`，用 UUID 构造临时键，写入固定值并断言读回相同值；使用 `try/finally` 删除临时键。

```java
String key = "m0:t5:" + UUID.randomUUID();
try {
    redis.opsForValue().set(key, "ok", Duration.ofSeconds(30));
    assertThat(redis.opsForValue().get(key)).isEqualTo("ok");
} finally {
    redis.delete(key);
}
```

- [ ] **Step 2: 运行测试确认环境前置条件**

保持 `RC_M0_IT_ENABLED=true`，运行 `mvn -f backend/pom.xml '-Dtest=RedisIntegrationTest' test`。预期在 Redis 服务可达时，测试因生产配置尚未接入或连接配置错误而失败；若错误为 Redis 不可达，先启动或配置本地 Redis。

- [ ] **Step 3: 添加 Redis 环境配置**

在 `application.yml` 增加 `spring.data.redis.host`、`port`、`password` 环境变量占位符，默认地址为 `127.0.0.1`、默认端口 `6379`、默认密码为空；在 `.env.example` 保留已有 `RC_REDIS_PORT` 并补充 `RC_REDIS_HOST`、空密码示例 `RC_REDIS_PASSWORD=`。

- [ ] **Step 4: 重跑 Redis 集成测试**

重跑 `RedisIntegrationTest`，确认实际 Redis 写入、读回和删除均成功。

### Task 4: 记录依赖决策与 M0-T5 验收

**Files:**
- Create: `docs/adr/0007-m0-persistence-cache.md`
- Modify: `docs/adr/README.md`
- Modify: `docs/modules/M0.md`

**Interfaces:**
- ADR 记录 MyBatis/Redis 依赖、选型原因、许可证、兼容证据、环境变量及回滚方式。
- M0 卡记录普通测试和真实集成测试命令、执行结果与未覆盖项。

- [ ] **Step 1: 新增 ADR-0007**

记录 MyBatis Starter 3.0.4 的兼容核验依据与许可证，记录 Boot BOM 管理 Redis Starter 版本、连接配置及移除依赖的回滚步骤。不得改写 ADR-0006。

- [ ] **Step 2: 更新 ADR 索引和 M0 任务记录**

在 ADR 索引登记 ADR-0007；将 M0-T5 状态改为“已完成”仅限于实际通过的测试范围。若本地 MySQL/Redis 不可用，保持“进行中”，记录阻塞原因，不得填写未执行的通过结果。

- [ ] **Step 3: 执行最终验证**

运行普通测试 `mvn -f backend/pom.xml test`；在 MySQL 与 Redis 都可达时设置 `RC_M0_IT_ENABLED=true` 并运行集成测试；运行 `git diff --check`。若 Maven 因沙箱内 `.m2` 不可写或网络下载被阻断，按环境流程请求完整权限重跑，不修改项目配置规避权限限制。

---

## 自检

- 规格中的门店查询行为对应 Task 2；Redis 读写对应 Task 3；Jackson 日期与统一响应兼容对应 Task 1；依赖与验收文档对应 Task 4。
- 测试都检查可观察结果，不断言 mock 调用；集成测试需真实服务且显式启用。
- MyBatis Starter 的发布 POM、项目 BOM 解析与真实 mapper 查询结果均记入 ADR-0007；官方兼容文档检索受 HTTP 403 限制。
