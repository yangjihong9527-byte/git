# M1 身份、权限与审计 Implementation Plan

> **状态：执行中。** 项目负责人已确认 M1 开工；按任务逐项实现和验证。

> 2026-12-05 已单独批准并执行[微信决策与错误映射方案](2026-12-05-wechat-decisions.md)。该授权覆盖契约同步及全局 `50020` → HTTP 403；M1 业务实现仍按本计划开工条件执行。

**Goal:** 在 `rc-server` 中实现三类入口登录、JWT 身份校验、RBAC、数据范围、敏感脱敏、审计、员工/角色管理与登录锁定，并以 `V2`、`V3` 迁移落地七张表和权限种子。

**Architecture:** 轻量 JWT Filter 建立 `ActorContext`；`@RequirePermission` 做动作/资源授权；Service/Mapper 层显式接收 `ScopeContext` 做数据范围；`AuditWriter` 与业务同事务写 `operation_log`；员工/角色写接口用 Redis 做 `X-Request-Id` 幂等。不引入 Spring Security 全家桶。

**Tech Stack:** Spring Boot 3.3.13、JDK 17、MyBatis、Redis 7、Flyway、Testcontainers、jjwt 0.13.0、`spring-security-crypto` 6.3.10。

**Spec:** [`docs/superpowers/specs/2026-12-02-m1-auth-rbac-audit.md`](../specs/2026-12-02-m1-auth-rbac-audit.md)

**契约:** [`ddl-m1.md`](../../contracts/ddl-m1.md)、[`m1-rbac.md`](../../contracts/m1-rbac.md)、[`wechat-login.md`](../../contracts/wechat-login.md)、[`audit.md`](../../contracts/audit.md)、[`m1-admin-api.md`](../../contracts/m1-admin-api.md)、[`m1-auth-runtime.md`](../../contracts/m1-auth-runtime.md)

## 全局约束

- 项目负责人已确认开工；按已批准的模块计划逐项实施。
- ADR-0008—ADR-0019 已批准；依赖只限 jjwt 0.13.0、`spring-security-crypto` 6.3.10，其他新增须新 ADR。
- 不修改 `V1__baseline.sql`、`ddl-v1-baseline.md` 或已冻结的 M1 契约字段。
- `V2` 只建表，`V3` 只种角色/权限；不得插入默认密码、真实密钥或 PII。
- D1 的 W-1/W-2/W-4/W-6 已到位，W-10 已确认；按 ADR-0015 可实现 fake、真实客户端和本地测试。W-3 默认 unionid 可空且不建列，W-5/W-7 在真机联调前补齐，W-8/W-9 在对应授权、网络验证和上线阶段补齐。认证 API 已按 ADR-0017 冻结，其他 API schema 须在对应接口实现前评审冻结。
- `user.phone` 为可空列及普通索引，允许多账号复用；V2 已按当前 DDL 生成。不建 unionid/昵称/头像列，不自动合并账号。
- 绑定/改绑须验证号码控制权，手机号相同不授予跨账号权限；微信风控拦截返回 `50020` / HTTP 403，不签发令牌，客服不可绕过。
- 员工/角色 OpenAPI 已冻结；不得改路径、字段或错误语义，变更须 ADR。
- 每个任务单独提交、单独测试；不允许跨模块顺手改文件。
- Redis 故障时登录与员工/角色写接口按契约 fail-closed。

## 文件与包结构

- `auth/`：登录编排、JWT 签发/校验、Filter、`ActorContext`、微信客户端与 fake、改密。
- `rbac/`：权限解析、`@RequirePermission`、默认拒绝扫描、权限缓存。
- `audit/`：`AuditWriter`、`operation_log` Mapper、IP 解析、脱敏。
- `employee/`：员工/角色 Controller、Service、Mapper、幂等。
- `resources/mapper/`：M1 新增 Mapper XML。
- `resources/db/migration/`：`V2__m1_auth_rbac_audit.sql`、`V3__m1_rbac_seed.sql`。
- 测试：`src/test/java/com/yunchi/rc/{auth,rbac,audit,employee}/**`，集成测试启用 Testcontainers。

---

### Task 1a: V2 七表迁移

**Files:**
- Create: `backend/rc-server/src/main/resources/db/migration/V2__m1_auth_rbac_audit.sql`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/auth/M1SchemaMigrationTest.java`

**接口：** 七张表逐字照抄 `ddl-m1.md`；不写 `IF NOT EXISTS`、不插数据。

- [ ] 用 Testcontainers MySQL 8 执行 V1→V2。
- [ ] 断言七表、唯一键、索引存在；`user` 使用反引号；`openid` 为 `utf8mb4_bin`。
- [ ] `user.phone` 为可空 `VARCHAR(20)`，`idx_phone` 为普通索引；同一手机号可用于不同 openid 的用户，账号仍由 openid 唯一键区分。
- [ ] 二次启动不重复执行；迁移失败时测试变红。

### Task 1b: V3 种子与首个管理员

**Files:**
- Create: `backend/rc-server/src/main/resources/db/migration/V3__m1_rbac_seed.sql`
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/auth/AdminBootstrapRunner.java`
- Create: `backend/rc-server/src/test/java/com/yunchi/rc/auth/AdminBootstrapTest.java`

**接口：** 6 角色、36 权限、角色权限关联；`RC_BOOTSTRAP_ADMIN_USERNAME/PASSWORD/REAL_NAME`。

- [ ] 空库执行 V3，断言角色 6、权限 36、关键映射（如 ADMIN 有 `EMPLOYEE_MANAGE_EXECUTE`，OPERATOR 无 `REFUND_EXECUTE`）。
- [ ] 无管理员且变量齐全：创建 bcrypt 管理员、`must_change_password=1`、写 `BOOTSTRAP_ADMIN` 审计。
- [ ] 已有管理员：忽略变量；变量只填一半：启动失败。
- [ ] 测试日志不含密码。

### Task 1c: 认证依赖接入

**Files:**
- Modify: `backend/rc-server/pom.xml`
- Test: 依赖树检查（命令，不需要代码）

- [ ] 加入 jjwt-api/impl/jackson 0.13.0 与 `spring-security-crypto`。
- [ ] `mvn -f backend/pom.xml -pl rc-server dependency:tree` 确认无 `spring-security-web/config/core`。
- [ ] 记录依赖树到 ADR-0009 验证记录。

### Task 1d: 微信 fake、真实客户端与登录编排

**Files:**
- Create: `backend/rc-server/src/main/java/com/yunchi/rc/auth/wechat/WeChatAuthClient.java`
- Create: `.../wechat/WeChatSession.java`、`WeChatCodeInvalidException.java`、`WeChatUserBlockedException.java`、`WeChatUpstreamException.java`
- Create: `.../wechat/FakeWeChatAuthClient.java`（测试 profile）
- Create: `.../wechat/RealWeChatAuthClient.java`（Boot 自带 RestClient）
- Create: `.../UserAuthService.java`
- Test: `.../UserAuthServiceTest.java`
- Test: `.../wechat/RealWeChatAuthClientTest.java`（本地模拟响应，不调用微信）

**接口：** fake 支持 `ok:<openid>`、`ok-nounionid:<openid>`、`invalid`、`expired`、`blocked`、`upstream-error`；按 openid 建号；不自动合并，不以手机号匹配或接管其他账号。

- [ ] 成功登录建号；重复登录不重复建号；并发首次登录只建一条。
- [ ] 无效/过期 → `40100`；上游故障 → `50000`；禁用用户 → `40100`；风控拦截 → `50020` / HTTP 403，且不签发令牌。
- [ ] 真实客户端按 ADR-0015 实现：errcode 缺失或为 0 且 openid 非空为成功；unionid 缺失可正常登录；40226 独立分类，40163/45009 仅作兜底；超时与重试遵守 3 秒总预算。
- [ ] 本地模拟响应覆盖上述分支；真机联调待 W-5/W-7、重置后的凭据及网络条件齐备。登录 API schema 评审通过后再实现对外接口。

### Task 2a: 员工登录与令牌签发

**Files:**
- Create: `.../auth/EmployeeAuthService.java`、`JwtIssuer.java`、`PasswordConfig.java`
- Test: `.../auth/EmployeeAuthServiceTest.java`、`JwtIssuerTest.java`

- [ ] bcrypt cost=12 校验；失败统一 `40100`；禁用 `40100`。
- [ ] 令牌 claim：`uid`、`entryType`、`storeId`、`cityCode`；有效期 2 小时。
- [ ] 按 ADR-0016 使用 HS256 与带 kid 的环境密钥表；旧密钥轮换后至少保留 2 小时。
- [ ] 不把角色写入令牌作为授权依据。

### Task 2b: JWT Filter 与入口隔离

**Files:**
- Create: `.../auth/JwtAuthFilter.java`、`ActorContext.java`、`ActorContextHolder.java`、`EntryType.java`
- Modify: `.../config/` 注册 Filter 顺序（TraceId → JWT）
- Test: `.../auth/JwtAuthFilterTest.java`、`EntryIsolationTest.java`

- [ ] 免认证集合严格等于 OpenAPI `security: []`。
- [ ] `/api/user/**` 只接受 USER，`/api/store/**` 只接受 STORE，`/api/admin/**` 只接受 ADMIN；不匹配 `40100`。
- [ ] 请求结束清理 `ActorContext`；401/403 带 traceId。

### Task 2c: 刷新/登出/撤销

**Files:**
- Create: `.../auth/RefreshTokenService.java`、`.../auth/TokenRevocationService.java`
- Test: `.../auth/RefreshTokenServiceTest.java`

- [ ] 刷新令牌 256 位随机，Redis 只存哈希与 7 天 TTL；每次刷新旋转。
- [ ] 登出、禁用、改密递增 `token_version` 并撤销 refresh token。
- [ ] 每请求比对 `token_version`；旧令牌立即 `40100`。
- [ ] 实现前按 D2/D3 固化 OpenAPI refresh/logout schema。

### Task 3: RBAC 与缓存失效

**Files:**
- Create: `.../rbac/RequirePermission.java`、`PermissionService.java`、`PermissionCache.java`、`PermissionInterceptor.java`
- Create: `.../rbac/DefaultDenyScanner.java`（启动/CI 扫描）
- Test: `.../rbac/PermissionServiceTest.java`、`DefaultDenyScanTest.java`

- [ ] 权限由 `sys_employee_role` → `sys_role_permission` → `sys_permission` 解析；多角色并集。
- [ ] `/api/admin/**`、`/api/store/**` 每个 Handler 必须有权限注解；缺失即扫描失败。
- [ ] 角色/员工变更后缓存失效；缓存键含员工 ID 与版本。
- [ ] 无权限 `40300`；前端隐藏不作为授权。

### Task 4: 数据范围

**Files:**
- Create: `.../rbac/ScopeContext.java`、`ScopeType.java`、`ScopeResolver.java`
- Modify/Create: M1 Mapper XML，方法显式接收 scope 参数
- Test: `.../rbac/ScopeResolverTest.java`、跨范围集成测试

- [ ] `STORE` 只查 `store_id=当前门店`；`ALL` 不加范围条件；`CITY` 未启用直接拒绝。
- [ ] 不信任请求体/查询参数中的范围。
- [ ] 跨店/跨范围 403，不回显受限字段。
- [ ] 不使用 MyBatis 拦截器自动拼范围。

### Task 5a: 敏感字段脱敏

**Files:**
- Create: `.../audit/SensitiveMasker.java`、`.../rbac/SensitiveViewGuard.java`
- Test: `.../audit/SensitiveMaskerTest.java`、`SensitiveViewGuardTest.java`

- [ ] 身份证/驾驶证/手机号/姓名默认掩码。
- [ ] 明文需 `SENSITIVE_VIEW` + `X-Sensitive-Reason` 非空且 ≤200；否则 `40300`/`40001`。
- [ ] 明文读取写审计；审计失败不返回明文。

### Task 5b: 审计写入

**Files:**
- Create: `.../audit/AuditWriter.java`、`OperationLogMapper.java`、`ClientIpResolver.java`、`AuditAction.java`
- Test: `.../audit/AuditWriterTest.java`、`ClientIpResolverTest.java`

- [ ] 必审计动作按 `audit.md` 清单；字段齐全。
- [ ] 业务与审计同事务；审计失败回滚；敏感读失败不返回数据。
- [ ] 密码/token/session_key/code 永不写；JSON 只存变化字段，超 8 KB 截断。
- [ ] 仅可信代理解析 `X-Forwarded-For`；伪造不生效。

### Task 6a: 员工 CRUD

**Files:**
- Create: `.../employee/EmployeeController.java`、`EmployeeService.java`、`EmployeeMapper.java`
- Test: `.../employee/EmployeeControllerTest.java`、`EmployeeServiceTest.java`

- [ ] 分页、关键字、状态、门店、角色筛选；只返回未删员工。
- [ ] 创建 bcrypt、`must_change_password=1`；响应无密码哈希。
- [ ] 自删/自禁用、最后管理员保护；软删递增 `token_version`。
- [ ] 更新带 `version` 乐观锁；角色变更重算 `data_scope` 并失效缓存。

### Task 6b: 角色 CRUD 与幂等

**Files:**
- Create: `.../employee/RoleController.java`、`RoleService.java`、`RoleMapper.java`
- Create: `.../employee/IdempotencyService.java`
- Test: `.../employee/RoleServiceTest.java`、`IdempotencyServiceTest.java`

- [ ] 自建角色 CRUD；内置角色不可删、不可改权限；在用角色不可删。
- [ ] 权限码必须存在且启用；变更后失效缓存。
- [ ] `X-Request-Id` 缺失 `40001`；同 body 重放首次结果；不同 body/处理中 `40902`；TTL 24h。
- [ ] Redis 故障 fail-closed `50000`，不执行写。

### Task 7: 登录锁定与 metrics 边界

**Files:**
- Create: `.../auth/LoginAttemptService.java`、`.../auth/LoginLockException.java`
- Create: `.../config/MetricsBoundaryConfig.java`（或仅配置与测试）
- Test: `.../auth/LoginAttemptServiceTest.java`、`MetricsBoundaryTest.java`

- [ ] 账号 5 次/IP 20 次/15 分钟；第 6/21 次 `42900` + `Retry-After`。
- [ ] 不存在的用户名同样计数；成功清账号计数，不清 IP。
- [ ] Redis 故障登录 `50000`，不校验密码、不签发令牌。
- [ ] metrics `security: []` 仅在内网/ACL 成立时保留；关闭开关或内部令牌方案按部署评审。
- [ ] CI 增加默认拒绝扫描、入口隔离、跨范围、审计失败、幂等冲突用例。

## 验证

```bash
# 单元与契约测试
mvn -B -f backend/pom.xml test

# 迁移与集成测试（需 Docker）
RC_M0_IT_ENABLED=true mvn -B -f backend/pom.xml verify

# 依赖树（ADR-0009）
mvn -B -f backend/pom.xml -pl rc-server dependency:tree
```

- 空库执行 V1→V2→V3；二次启动无变更。
- 三类入口负向用例、跨范围、敏感明文、审计失败、幂等重放全部通过。
- OpenAPI 冻结部分与实现一致；`pending-schema` 接口仍未实现。

## 回滚

- 代码回滚按任务提交逐条 revert。
- `V2`/`V3` 一旦进入环境不得修改；修正走 `V4+`。
- 首个管理员引导失败时人工清理账号与角色绑定，不修改已执行迁移。
- Redis 故障策略不得通过放行绕过；应修复 Redis 可用性。
