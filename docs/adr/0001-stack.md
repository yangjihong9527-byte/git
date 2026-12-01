# ADR-0001 技术栈：Boot 3.3 + JDK17 + 无 MQ

- 日期：2026-11-30
- 状态：已接受（工程基线；M1 技术基线冻结待 W1 spike 评审）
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

- 日期：2026-12-01
- 环境：Spring Boot 3.3.13、IntelliJ JBR 17.0.8、IntelliJ Maven 3.9.2；`-Duser.timezone=UTC`。
- 前置：Docker Compose 的 MySQL/Redis 服务须为 healthy；仓库根目录存在本地 `.env`（从 `.env.example` 复制并设置本地密码），且其变量已加载到当前 PowerShell 进程（`.env` 不提交）；`$idea` 指向安装 IntelliJ IDEA 的目录；设置 `RC_M0_IT_ENABLED=true` 启用两项真实服务集成测试。
- 复现命令（PowerShell）：

```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
    }
}
$env:RC_M0_IT_ENABLED = 'true'
$idea = 'D:\code-p\java\IntelliJ IDEA Community Edition 2023.2.1'
$env:JAVA_HOME = "$idea\jbr"
$env:PATH = "$idea\jbr\bin;$env:PATH"
& "$idea\plugins\maven\lib\maven3\bin\mvn.cmd" -B -f backend/pom.xml '-Duser.timezone=UTC' test
```

- 结果：截至 M0-T8 前，31 项通过，0 失败、0 错误、0 跳过。覆盖 Spring 上下文启动、Flyway V1 迁移、MyBatis 查询、Redis 读写及 Web/OpenAPI 测试；M0-T8 后续验证以 M0 模块卡记录为准。
- 结论：当前 M0 工程及已接入依赖可在 Boot 3.3.13/JDK 17 下编译并运行测试；在本次已覆盖范围内没有发现 Jakarta 迁移阻塞。
- 限制：本记录是当前工程的兼容性证据，不等同于 SRS D6 要求的完整 W1 两天 spike。ShedLock、Testcontainers 等 M1 相关依赖与场景尚未在该验证中覆盖；M1 技术基线仍须待完整 spike 与负责人评审后冻结。

## 备选方案

- 直接使用 Spring Boot 2.7.18：仅作为 SRS 所述 spike 失败后的备选；当前选择 Boot 3.3。
- 引入 MQ/分布式调度：增加部署和运维复杂度，不符合 D6 与 V1 范围。
- 每个业务域拆独立 Maven 子模块：当前目标结构与 PRD 的单体 `rc-server` 不符，暂不采用。

## 影响

- 使用 `jakarta.*` API；模块间通过服务接口协作，交易域不得跨模块直接写表。
- Spring Boot 版本由父 POM 统一管理；新增依赖仍需说明理由并通过技术评审。
- 当前 M0 兼容性证据记录于本 ADR；完整 W1 spike 未完成前，不把 M1 技术基线判定为已冻结。

## 回滚方式

若 spike 证明 Boot 3.3 不满足项目要求，先更新 ADR 并由技术负责人复核回退方案，再统一调整父 POM 和受影响模块。回退到 2.7.18 前必须明确 `javax.*` 禁用要求如何处理，不得静默违反项目红线。
