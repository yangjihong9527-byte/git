# ADR-0001 技术栈：Boot 3.3 + JDK17 + 无 MQ

- 日期：2026-11-30
- 状态：已冻结（技术负责人 2026-12-02 复核通过；M1 技术基线）
- 决策人：技术负责人（SRS D6 已确认，姓名未记录）

## 背景

原 PRD 的技术方案与 V1 收敛后的部署、运维范围不完全一致。SRS V2.1 的 D6 已确认 Spring Boot 3.3 + JDK 17、MySQL 8、Redis 7、Spring Task + ShedLock、Flyway + Testcontainers；不引入 RocketMQ/XXL-Job。M0-T1 需要先确定可重复构建的 Maven 工程基线。

## 决策

- 后端采用 Java 17、Spring Boot 3.3.13、Maven 多模块结构。
- `rc-parent` 为父/聚合工程；子模块为 `rc-common`、`rc-pojo`、`rc-server`。
- `rc-server` 作为单体应用启动入口；业务域按 `com.yunchi.rc` 下的包划分。
- V1 使用 MySQL 8、Redis 7、Spring Task + ShedLock、Flyway、Testcontainers。
- 不引入消息中间件、XXL-Job、K8s、Nacos、SkyWalking 或 Spring Security 全家桶。
- Boot 3.3 spike 由技术负责人负责，在 M1 开工前、最迟 W1 末完成复核。验收覆盖 ShedLock 调度、Testcontainers 下 MySQL 8/Redis 7 的测试启动及 Jakarta 依赖兼容，并记录实际版本、命令、结果和回退结论；若不通过，按 SRS 评估回退路径，并先解决回退版本与 `javax.*` 禁用要求的冲突。

## Boot 3.3 兼容性验证记录

- 日期：2026-12-02
- 环境：Spring Boot 3.3.13、IntelliJ JBR 17.0.8、IntelliJ Maven 3.9.2、Docker Desktop 29.10.1；`-Duser.timezone=UTC`。依赖版本：ShedLock 6.10.0、Testcontainers 1.21.4。
- 容器：Testcontainers 实际启动 `mysql:8.0`（镜像摘要 `sha256:7dcddc01f13bab2f15cde676d44d01f61fc9f99fe7785e86196dfc07d358ae2b`）与 `redis:7`（解析为 `redis:7.4-alpine`）。
- 前置：Docker Compose 的 MySQL/Redis 服务须为 healthy；仓库根目录存在本地 `.env`（从 `.env.example` 复制并设置本地密码），且其变量已加载到当前 PowerShell 进程（`.env` 不提交）；`$idea` 指向安装 IntelliJ IDEA 的目录；设置 `RC_M0_IT_ENABLED=true` 和 `RC_W1_SPIKE_ENABLED=true`。
- 复现命令（PowerShell）：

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

- 结果：37 项通过，0 失败、0 错误、0 跳过。覆盖 Boot/Jakarta 启动、Flyway V1、MyBatis、Compose Redis/MySQL 集成、Testcontainers MySQL 8/Redis 7，以及 ShedLock JDBC 锁在并发调用时的互斥行为。
- 结论：本次覆盖的 Spring Boot 3.3.13/JDK 17、ShedLock 6.10.0、Testcontainers 1.21.4 与 MySQL 8/Redis 7 组合通过本地 spike；未发现 Jakarta、应用上下文或锁互斥阻塞。技术负责人已于 2026-12-02 复核通过，复核结论见下节。
- CI：最终提交 `0bc8f5ea293dab5ccf8f574dc2f911b9a4e0c5be` 的 [GitHub Actions Maven CI](https://github.com/yangjihong9527-byte/git/actions/runs/46862237520) 成功。
- 限制：本记录包含完整 spike 验收场景，但没有覆盖生产调度负载、长期运行或真实嵌入式 Tomcat 启动（spike 使用 MOCK web 环境）。以上限制列为观察项，不构成本次冻结的阻塞项。

## 技术负责人复核（2026-12-02）

- 结论：有条件通过。继续采用 Boot 3.3.13 组合作为 M1 技术基线并冻结；不启用回退到 2.7.18 的路径。
- 复核依据：核对 spike 测试源码，确认互斥断言在“锁失效”和“锁永远跳过”两个失败方向下都会变红，不存在假绿；依赖版本、CI 开关、提交状态与验证记录一致。
- 条件 1（生命周期）：Boot 3.3 已过 OSS 支持期，MySQL 8.0 已过 Oracle 支持窗口。接受暂不升级并冻结 M1，但进入生产前必须完成升级评估（受支持的 Boot 版本、MySQL 8.4 LTS），届时更新本 ADR。
- 条件 2（生产接线）：当前仅引入 ShedLock 生产依赖，主代码尚无 `LockProvider`、`@EnableSchedulerLock`、`@EnableScheduling`。第一个引入定时任务的模块必须补齐生产锁配置，并由启动测试断言 `LockProvider` Bean 存在；在此之前不得直接使用 `@SchedulerLock`，否则锁会静默失效。
- 非阻塞改进项：固定容器镜像精确版本或 digest；CI 与复现命令统一 `-Duser.timezone=UTC`；将 spike 测试任务 Bean 改为 `@TestConfiguration` 内注册，减少对其他测试上下文的污染。
- 复核人：技术负责人（姓名未记录）。

## 备选方案

- 直接使用 Spring Boot 2.7.18：仅作为 SRS 所述 spike 失败后的备选；当前选择 Boot 3.3。
- 引入 MQ/分布式调度：增加部署和运维复杂度，不符合 D6 与 V1 范围。
- 每个业务域拆独立 Maven 子模块：当前目标结构与 PRD 的单体 `rc-server` 不符，暂不采用。

## 影响

- 使用 `jakarta.*` API；模块间通过服务接口协作，交易域不得跨模块直接写表。
- Spring Boot 版本由父 POM 统一管理；新增依赖仍需说明理由并通过技术评审。
- M0 与 W1 兼容性证据记录于本 ADR；W1 spike 已由技术负责人于 2026-12-02 复核通过，M1 技术基线已冻结。

## 回滚方式

若 spike 证明 Boot 3.3 不满足项目要求，先更新 ADR 并由技术负责人复核回退方案，再统一调整父 POM 和受影响模块。回退到 2.7.18 前必须明确 `javax.*` 禁用要求如何处理，不得静默违反项目红线。
