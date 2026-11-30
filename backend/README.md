# backend

**状态**：待建（M0）。
**技术栈**：Spring Boot 3.3、JDK17、MyBatis + PageHelper、MySQL 8、Redis 7、Spring Task + ShedLock、Flyway、Testcontainers。
**明确不用**：RocketMQ、XXL-Job、Spring Security 全家桶、Spring Boot 2.x / `javax.*`。

## 目标结构

```text
backend/
├─ pom.xml                 # rc-parent
├─ rc-common/
├─ rc-pojo/
├─ rc-server/
│  └─ src/main/java/com/yunchi/rc/
│     ├─ auth/
│     ├─ asset/
│     ├─ inventory/
│     ├─ trade/
│     ├─ fulfillment/
│     ├─ fund/
│     ├─ admin/
│     └─ support/
└─ src/main/resources/db/migration/
```

## M0 顺序

1. 多模块骨架 + 启动类。
2. Result/异常/traceId。
3. Flyway 基线 + Docker Compose。
4. MyBatis/Redis/Jackson。
5. OpenAPI/错误码。
6. 黄金样板（CRUD + 事务 + 测试）。
7. CI。

## 命令（建好后）

```bash
docker compose up -d
mvn -q verify
```
