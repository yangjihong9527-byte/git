# ADR-0001 技术栈：Boot 3.3 + JDK17 + 无 MQ

- 日期：2026-11-30
- 状态：已接受（依据 SRS D6；Boot 3.3 spike 仍需在 W1 完成）
- 决策人：技术负责人（SRS D6 已确认，姓名未记录）

## 背景

原 PRD 的技术方案与 V1 收敛后的部署、运维范围不完全一致。SRS V2.1 的 D6 已确认 Spring Boot 3.3 + JDK 17、MySQL 8、Redis 7、Spring Task + ShedLock、Flyway + Testcontainers；不引入 RocketMQ/XXL-Job。M0-T1 需要先确定可重复构建的 Maven 工程基线。

## 决策

- 后端采用 Java 17、Spring Boot 3.3.13、Maven 多模块结构。
- `rc-parent` 为父/聚合工程；子模块为 `rc-common`、`rc-pojo`、`rc-server`。
- `rc-server` 作为单体应用启动入口；业务域按 `com.yunchi.rc` 下的包划分。
- V1 使用 MySQL 8、Redis 7、Spring Task + ShedLock、Flyway、Testcontainers。
- 不引入消息中间件、XXL-Job、K8s、Nacos、SkyWalking 或 Spring Security 全家桶。
- Boot 3.3 spike 在 W1 完成前执行；若不通过，按 SRS 评估回退路径，并先解决回退版本与 `javax.*` 禁用要求的冲突。

## 备选方案

- 直接使用 Spring Boot 2.7.18：仅作为 SRS 所述 spike 失败后的备选；当前选择 Boot 3.3。
- 引入 MQ/分布式调度：增加部署和运维复杂度，不符合 D6 与 V1 范围。
- 每个业务域拆独立 Maven 子模块：当前目标结构与 PRD 的单体 `rc-server` 不符，暂不采用。

## 影响

- 使用 `jakarta.*` API；模块间通过服务接口协作，交易域不得跨模块直接写表。
- Spring Boot 版本由父 POM 统一管理；新增依赖仍需说明理由并通过技术评审。
- Boot 3.3 的兼容性结论以 W1 spike 记录为准；本 ADR 不把 M1 的技术基线提前判定为 spike 已通过。

## 回滚方式

若 spike 证明 Boot 3.3 不满足项目要求，先更新 ADR 并由技术负责人复核回退方案，再统一调整父 POM 和受影响模块。回退到 2.7.18 前必须明确 `javax.*` 禁用要求如何处理，不得静默违反项目红线。
