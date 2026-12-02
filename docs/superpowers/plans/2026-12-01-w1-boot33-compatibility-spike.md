# W1 Boot 3.3 Compatibility Spike Implementation Plan

> **For agentic workers:** Implement inline in this session after the owner approves this plan and dependency choices. Do not change source files before that approval.

**Goal:** 在当前 `rc-server` 中验证 Boot 3.3.13/JDK 17 与 ShedLock、Testcontainers MySQL 8/Redis 7 的兼容性，并形成可复现、零跳过的结果记录。

**Architecture:** 在 `rc-server` 现有 Maven 测试范围加入 Testcontainers 测试，动态连接容器服务并启动真实应用上下文。ShedLock 使用 JDBC provider 和测试专属 SQL 表结构，测试 Spring 锁代理在两个并发调用下只允许一个执行。CI 显式启用 spike 测试；不改冻结的 V1 DDL。

**Tech Stack:** Spring Boot 3.3.13、JDK 17、ShedLock 6.10.0、Testcontainers 1.21.4、MySQL 8.0、Redis 7。

**Spec:** [`docs/superpowers/specs/2026-12-01-w1-boot33-compatibility-spike.md`](../specs/2026-12-01-w1-boot33-compatibility-spike.md)

## 全局约束

- ShedLock 6.10.0：官方兼容矩阵将 6.x 列为使用 JDK 17、Spring 6.1、Spring Boot 3.3 的已测试组合；7.x 矩阵不列 Boot 3.3，因此 spike 固定 6.10.0。
- Testcontainers 固定 1.21.4：沿用 1.x API，避免 2.0 的坐标和包名迁移；官方 1.21.4 发布记录说明对近期 Docker Engine 变更的兼容修复。
- ShedLock 官方仓库许可证为 Apache-2.0；Testcontainers 官方仓库许可证为 MIT。新增依赖仅在技术负责人按 VIBE-CODING §6.2 批准后写入 POM。
- `spring-boot-starter-test`、Testcontainers 及 Docker 测试不得添加生产数据；测试库仅由容器提供。
- 不修改 `V1__baseline.sql` 或 `docs/contracts/ddl-v1-baseline.md`；ShedLock 表只放在测试资源中。
- 默认测试不启动 spike 容器；本地验收命令和 GitHub Actions 必须设置 `RC_W1_SPIKE_ENABLED=true`，不能把跳过的测试记为通过。
- 新增测试容器镜像固定为 `mysql:8.0` 和 `redis:7`，运行记录保留解析到的具体镜像版本。

## 文件清单

- 修改 `backend/rc-server/pom.xml`：新增 ShedLock Spring/JDBC provider 生产依赖，以及 Testcontainers JUnit Jupiter、MySQL、core 测试依赖和固定版本属性。
- 新增 `backend/rc-server/src/test/java/com/yunchi/rc/BootCompatibilitySpikeTest.java`：启动容器和真实应用上下文，验证 Boot/Jakarta、Flyway、MyBatis、Redis 与锁互斥。
- 新增 `backend/rc-server/src/test/java/com/yunchi/rc/config/ShedLockSpikeConfig.java`：仅供测试导入，配置 JDBC `LockProvider`、`@EnableScheduling`、`@EnableSchedulerLock` 与锁任务 Bean。
- 新增 `backend/rc-server/src/test/java/com/yunchi/rc/config/ShedLockSpikeJob.java`：提供可并发调用、带 `@Scheduled` 和 `@SchedulerLock` 的测试任务；调度 cron 设为远期，测试显式调用代理方法。
- 新增 `backend/rc-server/src/test/resources/shedlock-spike.sql`：建立测试专用 ShedLock 表。
- 修改 `.github/workflows/maven-ci.yml`：CI 显式设置 `RC_W1_SPIKE_ENABLED: 'true'`。
- 修改 `docs/adr/0001-stack.md`：Spike 通过后记录依赖版本、环境、命令、结果和限制；技术负责人复核前状态仍保留“待 W1 spike 评审”。
- 修改 `docs/交接文档-新会话继续开发.md`：Spike 与 CI 复核完成后记录结果及下一步 M1 开工条件。

---

### Task 1: 通过依赖审批并加入依赖

**Files:**
- Modify: `backend/rc-server/pom.xml`

**接口：**
- 生产依赖：`net.javacrumbs.shedlock:shedlock-spring:6.10.0`、`net.javacrumbs.shedlock:shedlock-provider-jdbc-template:6.10.0`。
- 测试依赖：`org.testcontainers:junit-jupiter:1.21.4`、`org.testcontainers:mysql:1.21.4`、`org.testcontainers:testcontainers:1.21.4`。
- 版本分别由 `shedlock.version` 与 `testcontainers.version` 属性固定；除这两项外不引入新库。

- [x] **Step 1：向负责人确认依赖批准。** 已确认 ShedLock 6.10.0 与 Testcontainers 1.21.4 版本选择及审批方案。
- [x] **Step 2：在 POM 添加版本属性与依赖。** ShedLock 依赖保持默认 compile/runtime classpath；Testcontainers 三项均设为 `test` scope。
- [x] **Step 3：解析依赖树。** 仅解析到 ShedLock 6.10.0 和 Testcontainers 1.21.4，无重复或 2.x 冲突。

Run: `mvn -B -f backend/pom.xml -pl rc-server dependency:tree '-Dincludes=net.javacrumbs.shedlock,org.testcontainers'`

Expected: 只出现 ShedLock 6.10.0 和 Testcontainers 1.21.4；无 Testcontainers 2.x 冲突或重复版本。

### Task 2: 先写容器和锁行为测试

**Files:**
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/BootCompatibilitySpikeTest.java`
- Create: `backend/rc-server/src/test/resources/shedlock-spike.sql`

**接口：**
- `BootCompatibilitySpikeTest` 使用 `@SpringBootTest`、`@Testcontainers`、`@EnabledIfEnvironmentVariable(named = "RC_W1_SPIKE_ENABLED", matches = "true")`。
- 容器：`MySQLContainer<?>` 使用 `mysql:8.0`；`GenericContainer<?>` 使用 `redis:7` 并暴露 6379。`@DynamicPropertySource` 覆盖 Spring datasource 与 Redis host/port/password。
- 锁断言通过 `ShedLockSpikeJob` 代理：第一个线程进入锁任务后等待释放 latch；第二次并发调用返回且不得进入任务体；最后断言任务执行计数为 1。
- SQL fixture 使用 ShedLock 官方 JDBC provider 文档中的 MySQL 表结构，表名 `shedlock`、主键 `name`、列 `lock_until`、`locked_at`、`locked_by`；不写 Flyway migration。

- [x] **Step 1：创建 SQL fixture。** 内容：

```sql
CREATE TABLE IF NOT EXISTS shedlock (
  name VARCHAR(64) NOT NULL,
  lock_until TIMESTAMP(3) NOT NULL,
  locked_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  locked_by VARCHAR(255) NOT NULL,
  PRIMARY KEY (name)
);
```

- [x] **Step 2：创建测试类。** 断言覆盖 Boot 3.3.13/Jakarta、Flyway、MyBatis、Redis 读写与锁互斥；使用 `try/finally` 释放 latch、关闭 executor 和删除 Redis key。
- [ ] **Step 3：运行 RED。** 本次未独立执行有效 RED 阶段；首次运行受本机 Docker 权限阻断，后续完成测试配置后执行 GREEN。该偏差不作为测试通过证据，最终结论仅依据全量 GREEN 与 CI 结果。

Run: `mvn -B -f backend/pom.xml '-Dtest=BootCompatibilitySpikeTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`

Expected: 容器启动、Flyway 和基础连接通过；失败点明确是缺少 `LockProvider`/锁任务配置。

### Task 3: 配置 Spring ShedLock 测试集成

**Files:**
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/config/ShedLockSpikeConfig.java`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/config/ShedLockSpikeJob.java`
- Modify: `backend/rc-server/src/test/java/com/yunchi/rc/BootCompatibilitySpikeTest.java`

**接口：**
- `ShedLockSpikeConfig` 是 `@TestConfiguration(proxyBeanMethods = false)`，由测试类 `@Import`，不会进入生产启动路径。
- 配置 `LockProvider lockProvider(DataSource dataSource)`，使用 `JdbcTemplateLockProvider.Configuration.builder().withJdbcTemplate(new JdbcTemplate(dataSource)).usingDbTime().build()`。
- `ShedLockSpikeJob` 提供禁用定时触发的 `@Scheduled(cron = "-")` 与 `@SchedulerLock(name = "w1-compatibility-spike", lockAtMostFor = "PT30S")` 方法；测试显式调用代理方法，方法体计数、signal entered latch、等待 release latch。

- [x] **Step 1：实现测试专用配置。** 启用 Spring Scheduling 与 ShedLock 注解代理，注册 JDBC provider；测试任务由组件扫描注册。
- [x] **Step 2：实现任务 Bean。** 为等待操作设置 10 秒上限；超时抛出测试失败，保证 executor 不会永久挂起。任务计数使用 `AtomicInteger`。
- [x] **Step 3：将配置与 SQL fixture 导入测试。** 使用 `@Sql(scripts = "/shedlock-spike.sql", executionPhase = BEFORE_TEST_METHOD)` 保证互斥测试开始前锁表存在。
- [x] **Step 4：运行 GREEN。** Testcontainers 启动 MySQL/Redis，应用上下文、Flyway、MyBatis、Redis 与互斥断言均通过，0 skips。

Run: `mvn -B -f backend/pom.xml '-Dtest=BootCompatibilitySpikeTest' '-Dsurefire.failIfNoSpecifiedTests=false' test`

Expected: Testcontainers MySQL/Redis 启动成功；容器应用上下文连接成功；锁互斥计数为 1；0 failures、0 errors、0 skips。

### Task 4: 将 spike 纳入 CI 并运行全量验证

**Files:**
- Modify: `.github/workflows/maven-ci.yml`
- Modify: `backend/rc-server/src/test/java/com/yunchi/rc/BootCompatibilitySpikeTest.java`

- [x] **Step 1：为 CI Job 设置 `RC_W1_SPIKE_ENABLED: 'true'`。** 保留已有 MySQL/Redis 服务和 `RC_M0_IT_ENABLED`，用于当前 M0 集成测试；Testcontainers 使用独立容器。
- [x] **Step 2：本机加载 `.env`，启用两个集成测试开关并运行全量验证。** 37 tests passed; failures/errors/skips are zero.

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
$env:RC_M0_IT_ENABLED = 'true'
$env:RC_W1_SPIKE_ENABLED = 'true'
$idea = 'D:\code-p\java\IntelliJ IDEA Community Edition 2023.2.1'
$env:JAVA_HOME = "$idea\jbr"
$env:PATH = "$idea\jbr\bin;$env:PATH"
& "$idea\plugins\maven\lib\maven3\bin\mvn.cmd" -B -f backend/pom.xml '-Duser.timezone=UTC' verify
```

Expected: 所有 M0 + W1 spike 测试均执行；0 failures、0 errors、0 skips；Testcontainers 真实启动 MySQL 8 与 Redis 7。

- [x] **Step 3：提交并推送验证版本，等待 GitHub Actions 完成。** 最终提交 `0bc8f5ea293dab5ccf8f574dc2f911b9a4e0c5be` 的 [Maven CI run 46862237520](https://github.com/yangjihong9527-byte/git/actions/runs/46862237520) 成功。

### Task 5: 记录 spike 结论并完成技术复核

**Files:**
- Modify: `docs/adr/0001-stack.md`
- Modify: `docs/交接文档-新会话继续开发.md`

- [x] **Step 1：在 ADR-0001 添加 spike 结果。** 记录 Testcontainers 1.21.4、ShedLock 6.10.0、MySQL/Redis 容器镜像实际版本、JBR/Maven 版本、本地命令、测试数、CI run URL、覆盖范围与限制。
- [x] **Step 2：记录结论与回滚。** 结果通过，ADR 记录“本次 spike 通过，待技术负责人复核”；负责人复核前保留原状态，不冻结 M1 技术基线。
- [x] **Step 3：更新交接文档。** 记录 spike 结果、CI 运行和 M1 开工门禁；M1 未标为已开始。
- [x] **Step 4：技术负责人复核（2026-12-02 有条件通过）。** 结论见 ADR-0001“技术负责人复核”一节；M1 技术基线已冻结，可创建 M1 开工卡与设计。

## 复核清单

- [x] Testcontainers 容器测试、ShedLock 互斥测试、Jakarta 兼容和真实应用上下文每项均有验收步骤。
- [x] 冻结 DDL、现有 CI 与默认测试跳过行为未被误改。
- [x] 所有新增依赖有已确认版本、许可证和官方兼容性依据。
- [x] 本地命令与 CI 都明确启用 spike，结果要求 0 skips。
- [x] 技术负责人复核前，M1 技术基线仍未冻结。

## 官方依据

- [ShedLock 兼容矩阵与 JDBC provider](https://github.com/lukas-krecan/ShedLock)：6.x 测试覆盖 Spring Boot 3.3；JDBC MySQL 表结构及 lock provider 配置据此编写。
- [ShedLock 6.10.0 发布](https://github.com/lukas-krecan/ShedLock/releases/tag/shedlock-parent-6.10.0)
- [Testcontainers 1.21.4 发布](https://github.com/testcontainers/testcontainers-java/releases/tag/1.21.4)：采用 1.x API，保留与当前项目测试方式相同的包和依赖坐标。
- [Testcontainers 数据库模块](https://java.testcontainers.org/modules/databases/)
- [ShedLock Apache-2.0 许可证](https://github.com/lukas-krecan/ShedLock/blob/master/LICENSE.txt)；[Testcontainers MIT 许可证](https://github.com/testcontainers/testcontainers-java/blob/main/LICENSE)
