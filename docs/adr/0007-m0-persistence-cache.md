# ADR-0007 M0 持久层与缓存客户端

- 日期：2026-11-30
- 状态：已接受
- 决策人：项目负责人（确认 M0-T5 设计方案）

## 背景

M0-T5 要求为后端增加 MyBatis、Redis、Jackson 配置和一个真实数据库查询。现有工程已有 JDBC/Flyway 与 MySQL 驱动（ADR-0006），但尚无 ORM mapper 或 Redis 客户端。

## 决策

- 使用 `org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.4`；不使用 MyBatis-Plus。该版本 POM 声明 MyBatis 3.5.17、MyBatis-Spring 3.0.4，源码许可标头为 Apache License 2.0。
- 使用 `spring-boot-starter-data-redis`，不手写版本号，由项目的 Spring Boot 3.3.13 BOM 管理；解析结果为 Spring Data Redis 3.3.13。
- 保留 Spring Boot 自动配置的 `StringRedisTemplate` 与 `ObjectMapper`，不声明自定义全局 Bean。
- 数据访问只实现 `store` 的只读按城市查启用门店示例。SQL 与冻结 DDL 对齐，不新增表、字段或接口。
- Redis 地址、端口、密码分别使用 `RC_REDIS_HOST`、`RC_REDIS_PORT`、`RC_REDIS_PASSWORD`。本地 Compose 当前不设 Redis 密码，因此示例密码为空；生产凭据不得写入仓库。
- M0-T5 集成测试通过 `RC_M0_IT_ENABLED=true` 显式启用，直接连接开发者提供的实际 MySQL/Redis；M0-T5 不引入 Testcontainers 测试依赖。此决定仅限定 M0-T5 测试实现，不改变 ADR-0001 记录的 V1 Testcontainers 技术目标。

## 兼容性核验

MyBatis 3.0.4 的发布 POM 使用 Spring Boot 3.4.0 作为其自身构建 BOM。项目根 POM 的 Boot 3.3.13 依赖管理优先，实际解析结果为 Boot 3.3.13、Spring Framework 6.1.21、MyBatis 3.5.17 和 MyBatis-Spring 3.0.4。官方文档检索受 HTTP 403 限制；在当前项目上启动 Boot 3.3.13 应用并执行 MySQL 8 mapper 集成查询通过，覆盖了本任务使用的兼容路径。

## 备选方案

- **继续只用 `JdbcTemplate`**：能完成 SQL 查询，但不满足 M0-T5 明确的 MyBatis 配置产出；否决。
- **使用 MyBatis-Plus**：本任务只需一个查询，引入额外约定没有收益；否决。
- **Testcontainers**：M0-T5 选择开发者提供的本地 MySQL/Redis，避免在该任务中增加容器测试依赖；不代表否决 V1 目标中的 Testcontainers。
- **手写 Redis 客户端或 JSON mapper Bean**：Spring Boot Starter 已提供标准集成；否决。

## 影响

- MyBatis mapper XML 位于 `classpath*:mapper/**/*.xml`，开启下划线到驼峰映射。
- Jackson 日期采用字符串序列化，时区固定为 `Asia/Shanghai`，统一响应仍保留五个字段。
- `RC_M0_IT_ENABLED` 未设为 `true` 时，真实服务集成测试会跳过；跳过不能记为集成验收通过。
- MySQL 查询集成测试在独立 MySQL 8.0.44 实例（端口 13306、独立临时 datadir）执行通过；Redis 写入/读回测试在 Docker 中的 Redis 7.4-alpine（宿主端口 6379）执行通过。M0-T5 两类集成验收均已完成。

## 回滚方式

移除 MyBatis Starter 与 Redis Starter，删除 mapper 类型、XML、相关配置与集成测试；Jackson 时区和日期字符串配置按 API 时间契约保留。无需回滚数据库，未新增迁移或数据。

## 2026-12-11 补记：M0-T8 StoreMapper CRUD

- 本 ADR 原文“数据访问只实现 store 的只读按城市查启用门店示例”仅针对 M0-T5 的持久层接通任务。
- M0-T8 按模块卡要求增加 `StoreMapper` 的创建、更新、删除方法及 `StoreService.createStores/updateStore/deleteStore`，用于 CRUD、事务回滚和乐观锁黄金样板。
- 这些写方法未被暴露为 HTTP Controller/API，仅服务层与集成测试使用；不改变本 ADR 的 MyBatis/Redis/Jackson 决策。
- 验证：`StoreServiceIntegrationTest` 覆盖创建、查询、更新、删除、批量唯一键冲突回滚和过期版本拒绝。
- 若后续要将门店写接口开放为 API，须先完成对应 OpenAPI schema 与 ADR 评审，不得直接套用测试服务方法。
