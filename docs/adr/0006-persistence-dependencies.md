# ADR-0006 持久层与数据库迁移依赖

- 日期：2026-11-30
- 状态：已接受
- 决策人：项目负责人（2026-11-30 批准）

## 背景

M0-T3 要求 Flyway 从空库迁移出基线表，M0-T5 需要持久层配置。项目此前只有 Web 与测试依赖，没有任何数据库连接与迁移能力。

VIBE 6.2 规定新增依赖需满足：现有依赖无法满足、版本明确、许可证合规、负责人批准、更新依赖清单。M0 卡同时禁止未经批准的新增依赖。

## 决策

在 `rc-server` 增加四个依赖，版本全部由 Spring Boot 3.3.13 BOM 托管，不手写版本号：

| 依赖 | 作用 |
| --- | --- |
| `spring-boot-starter-jdbc` | 提供 DataSource 与 Hikari 连接池，Flyway 自动配置的前提 |
| `org.flywaydb:flyway-core` | 迁移执行器 |
| `org.flywaydb:flyway-mysql` | MySQL 方言支持；Flyway 10 起数据库支持已拆分为独立模块 |
| `com.mysql:mysql-connector-j`（runtime） | MySQL 8 驱动 |

配套约定：

- 迁移脚本位置 `classpath:db/migration`，命名 `V{版本}__{说明}.sql`，只允许追加 `V2`、`V3`，已执行的版本不得修改。
- 应用启动即执行迁移（`spring.flyway.enabled=true`，`baseline-on-migrate=false`）。
- 连接参数走环境变量 `RC_DB_URL`、`RC_DB_USER`、`RC_DB_PASSWORD`，默认指向本机 3306。

## 备选方案

- **只用 `flyway-maven-plugin`（构建期迁移）**：CI 与本地要各跑一次，部署时仍需执行，容易出现“构建过了但库没更新”。被否。
- **手写 DDL 手工执行**：违反“不得手写 DDL”，也无法在 CI 复现。被否。
- **引入 Liquibase**：功能重叠，团队已按 Flyway 约定编写文档。被否。

## 影响

- 应用启动强依赖数据库可达；DB 不可用时启动失败，这符合“配置错误早失败”的意图，但本地开发需先起库。
- 迁移成为 schema 变更的唯一入口：契约（`docs/contracts/ddl-v1-baseline.md`）→ `V1__baseline.sql` → 数据库，三者不一致即为缺陷。
- 后续写需要 Spring 上下文的测试时，必须提供数据库（Testcontainers 或本地库），不能再靠纯单测覆盖。
- 依赖清单记录在本 ADR；新增其他依赖仍须单独 ADR。

## 验证记录

2026-11-30 用临时 MySQL 8.0 实例（独立 datadir、端口 13306，不触碰本机 3306 服务）实跑：

- 首次启动：`Successfully applied 1 migration to schema rc, now at version v1`，建出 `store`、`sys_config`。
- 二次启动：`Schema rc is up to date. No migration necessary.`，`flyway_schema_history` 仍为 1 条。

## 回滚方式

移除四个依赖并关闭 `spring.flyway.enabled`；`V1__baseline.sql` 保留为普通 SQL，改由 DBA 或构建脚本执行。已执行过迁移的数据库不回滚，只允许新增 `V2__` 变更。
