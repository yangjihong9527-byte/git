# M0-T5 持久层、缓存与 JSON 配置设计

**状态：** 已批准
**任务：** M0-T5
**日期：** 2026-11-30

## 目标

为 `rc-server` 接入 MyBatis、Redis 字符串访问与 Jackson 日期序列化约定，并实现一个可由真实 MySQL 验证的只读门店查询。集成测试连到开发者提供的本地 MySQL 和 Redis；不增加 Testcontainers。

## 已确认边界

- 查询样例：按 `city_code` 查询 `status='ENABLED'` 的门店，按 `id` 升序返回。
- 持久层：MyBatis Spring Boot Starter；不使用 MyBatis-Plus。
- Redis：Spring Data Redis 提供 `StringRedisTemplate`，集成测试写入并读回临时键。
- Jackson：通过 Spring Boot 配置禁用日期时间的数字时间戳，保持 ISO 字符串序列化；不改变统一响应五字段和时区契约。
- 测试：使用 `RC_M0_IT_ENABLED=true` 显式启用真实服务集成测试。普通单元测试不要求本地服务在线。
- 不添加 Controller、HTTP 路由、业务 Service、缓存策略、缓存键、DDL 或种子数据。
- 不改已冻结的 `V1__baseline.sql` 与 `ddl-v1-baseline.md`。

## 结构与数据流

1. `StoreMapper` 接收城市编码并执行参数化 SELECT，只读取契约中的 `store` 列。
2. 查询条件为给定 `city_code` 且状态等于 `ENABLED`，结果映射到只读 `StoreRecord`。
3. Redis 集成测试通过 Spring 注入的 `StringRedisTemplate` 写入随机键、读取值，并在结束时删除该键。
4. Jackson 配置仍使用 Spring Boot 自动配置的 `ObjectMapper`，只明确日期时间输出不是数字数组或时间戳；不自行声明全局 `ObjectMapper` Bean。

## 依赖与版本

- `org.mybatis.spring.boot:mybatis-spring-boot-starter:3.0.4`：提供 MyBatis 与 Spring Boot 集成。下载的发布 POM 使用 Boot 3.4.0 构建 BOM；项目的 Boot 3.3.13 依赖管理优先，实际 MySQL mapper 集成测试在 Boot 3.3.13 下通过。官方文档检索返回 HTTP 403，版本解析与本项目集成测试结果记录在 ADR-0007。
- `org.springframework.boot:spring-boot-starter-data-redis`：版本由现有 Spring Boot 3.3.13 parent BOM 管理。
- Jackson 已由 `spring-boot-starter-web` 提供，不新增 Jackson 依赖。
- 更新 ADR 索引与依赖决策记录；不改既有 ADR-0006 的历史决策。

## 配置

- MyBatis 启用下划线列名到驼峰属性名映射，并限定 mapper XML 搜索目录。
- Redis 连接信息由 `RC_REDIS_HOST`、`RC_REDIS_PORT`、`RC_REDIS_PASSWORD` 提供；密码默认空值，不写入仓库中的真实凭据。
- Jackson 的日期时间序列化使用字符串形式；保留 `Asia/Shanghai` 时区设置，不省略统一响应中的空字段。
- 集成测试只在 `RC_M0_IT_ENABLED=true` 时运行；启用时需要 MySQL V1 schema 和可连接的 Redis。

## 验收行为

- MySQL 集成测试插入互不冲突的合成记录，证明查询只返回目标城市的启用门店，并排除停用门店及其他城市记录；测试结束回滚事务。
- Redis 集成测试用随机键执行真实写入、读回与清理，不断言 mock 调用。
- Jackson 测试验证 `LocalDateTime` 以 ISO 字符串序列化，且 `Result` 仍保留 `code`、`msg`、`data`、`traceId`、`timestamp` 五个字段。
- 默认测试命令可在没有 MySQL/Redis 的情况下运行；启用真实集成测试时，两个服务都必须可达，且测试报告不能将集成测试全部跳过后误报为验收通过。
- `docs/modules/M0.md` 记录依赖、测试命令、结果及当前服务可用性。

## 风险与约束

- 当前工作站没有 Docker 或 Redis 命令，受限会话也无法读取 Windows 服务状态；真实 MySQL/Redis 集成验收需要在服务就绪后执行。
- 官方兼容文档检索受 HTTP 403 限制；当前项目已通过 Boot 3.3.13 下的 MyBatis 真实查询集成测试，证据范围限于 M0-T5 使用路径。
- 查询仅为 M0 的持久层样例，不构成对外 API 或业务规则；不从数据库结构推导 OpenAPI schema。
- 工作区已有未提交改动必须保留；本任务不提交或清理用户改动。
