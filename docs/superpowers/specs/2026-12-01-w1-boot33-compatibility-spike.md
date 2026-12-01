# W1 技术兼容性 Spike 设计

## 状态

待负责人复核。本文落实 [ADR-0001](../../adr/0001-stack.md) 与 SRS V2.1 D6 的 W1 spike 门禁；通过前不冻结 M1 技术基线。

## 目标

在当前 `rc-server` 实际应用上下文中验证 Spring Boot 3.3.13、JDK 17、MySQL 8、Redis 7、ShedLock 与 Testcontainers 的兼容路径。验证结果用于决定是否按 D6 技术栈进入 M1，不扩展 M0 业务功能。

## 方案

- 在现有 `rc-server` 测试范围加入 Testcontainers 集成测试，启动真实 MySQL 8 和 Redis 7 容器，并通过动态属性把应用连接到这两个容器。
- 保留现有冻结的 `V1__baseline.sql`。用测试专属 ShedLock 表结构验证 JDBC 锁，不修改基线 DDL，也不连接或写入开发者本机数据库。
- 加入 ShedLock Spring/JDBC provider 依赖，在 Spring 上下文中验证调度代理与 JDBC 锁竞争：同一任务的两个并发执行者共享 MySQL 锁时，临界区最多只能有一个执行者进入。
- 启动实际 Spring Boot 应用上下文，并验证 Flyway V1、MyBatis mapper、Redis 客户端与 Jakarta Servlet API 可用。
- Testcontainers 与测试代码留在测试作用域；ShedLock 生产依赖是否保留，须由 spike 结论与依赖评审决定。具体版本、许可证及与 Boot 3.3.13 的兼容说明在实施计划中依据官方资料核实后固定。

## 验收标准

1. 使用 IntelliJ JBR 17.0.8 和 Boot 3.3.13 编译、启动当前 `rc-server` 测试上下文成功。
2. Testcontainers 成功启动 `mysql:8.0` 与 `redis:7`，健康检查就绪；测试环境无须开发者本机 MySQL/Redis 端口或凭据。
3. Flyway 在容器 MySQL 上应用冻结的 V1；MyBatis 查询可执行；Redis 客户端可完成写入、读取和删除。
4. ShedLock 基于容器 MySQL 的测试锁表拒绝并发重复执行；Spring `@SchedulerLock` 代理和 Jakarta API 在当前 Boot/JDK 组合下启动、运行无兼容错误。
5. spike 命令明确启用全部容器测试，结果为 0 失败、0 错误、0 跳过；记录精确依赖版本、镜像版本、JDK/Maven 版本、命令、结果和局限。
6. 由技术负责人复核并在 ADR-0001 记录继续采用 Boot 3.3 或评估回退的结论；未复核前 M1 技术基线保持未冻结。

## 边界与回滚

- 不新增业务 Controller、DTO、业务接口或生产数据表；不修改已执行的 Flyway V1 与冻结 DDL。
- 新增依赖遵守 VIBE-CODING §6.2：在修改 POM 前确认版本、许可证、用途、影响和替代方案，并由技术负责人批准。
- 若容器启动、Jakarta 兼容或锁竞争验证失败，停止 M1 技术基线冻结，保留失败日志和复现命令，按 ADR-0001 评估回退；不得仅删除失败测试或把跳过记作通过。
- 若结论不通过，移除本 spike 专属测试与 Testcontainers 依赖；ShedLock 依赖按评审后的技术决策处理。测试数据、容器卷和本机数据库均不保留。

## 官方资料入口

- [Testcontainers Java 文档](https://java.testcontainers.org/)
- [Testcontainers 数据库模块文档](https://java.testcontainers.org/modules/databases/)
- [Testcontainers Java 发布记录](https://github.com/testcontainers/testcontainers-java/releases)
- [ShedLock 官方仓库与 JDBC provider 说明](https://github.com/lukas-krecan/ShedLock)
