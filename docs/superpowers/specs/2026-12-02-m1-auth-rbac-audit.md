# M1 身份、权限与审计设计规格

## 目标

定义 M1 的认证、RBAC、数据范围、敏感字段授权和操作审计边界，作为 M1 开工卡与后续实现计划的依据。本规格只冻结架构方向和 SRS 已定义的规则；请求字段、表 DDL 等未定义契约须先完成决策与评审，再进入实现。

## 依据

- `docs/云驰租车-开发需求规格说明书-v2.1.md`：§2.1—2.4 角色/权限/数据范围，§3.3 M1 表清单，§8.4 敏感数据，§9.1—9.2 API 约定，§10.3 安全要求，§11 AC-22—25。
- `docs/云驰租车-开发PRD-模块化-v1.0.md`：§3.3 权限与审计、M1 范围和 M1-T1—T6。
- `docs/VIBE-CODING.md`：§6 依赖和禁用项；M1 不使用 Spring Security 全家桶、不使用 `javax.*`、不手改数据库。
- `docs/adr/0001-stack.md`：Boot 3.3.13/JDK 17 技术基线及 ShedLock 生产接线门槛。
- `docs/contracts/openapi.yaml`、`docs/contracts/errors.md`、`docs/contracts/ddl-v1-baseline.md`：现有接口占位、错误语义和冻结的 V1 DDL。

## 已确认的架构方向

- 使用轻量 JWT Filter 建立当前请求的身份上下文；使用 `@RequirePermission` 表达受保护操作的权限要求。不得引入 Spring Security 全家桶。
- 按用户、门店员工、后台员工三个入口隔离登录场景，沿用 SRS 的接口路径；员工密码使用 bcrypt，JWT 有效期为 2 小时并支持刷新，员工离职后须即时禁用。
- 权限决策遵循“动作 + 资源 + 数据范围 + 字段范围”。角色和权限以 SRS §2.1—2.4 矩阵为准；前端隐藏入口不构成后端授权。
- 令牌只承载身份与入口类型（`USER`/`STORE`/`ADMIN`），不把令牌中的角色作为最终授权依据；权限由服务端依据 `sys_employee_role` + `sys_role_permission` 解析，角色/权限或员工状态变更须有缓存失效或每次校验机制。
- 公开接口以 OpenAPI 中显式 `security: []` 的操作集合为唯一白名单：三个登录、`/api/user/stores`、`/api/user/models`、`/api/user/models/{id}`、`/api/common/pay/callback`、`/api/common/health`、`/api/common/metrics`。JWT Filter 只放行该集合；支付回调走签名校验，不走 JWT。
- 认证过滤、权限判断、数据范围策略、字段脱敏与审计分别承担单一职责；业务 Mapper 查询必须落实当前身份的数据范围。
- 新增 M1 表使用新的 Flyway 迁移；不修改 `V1__baseline.sql`、冻结的 DDL 契约或既有迁移。
- 不新增依赖。若后续确定 JWT 签名库或密码哈希库，须先按 VIBE-CODING §6.2 完成版本、许可证、替代方案评审。
- M0 未交付 `@RequirePermission`、默认拒绝扫描和审计 AOP（PRD M0 范围曾列出，但 M0 卡与实际代码均无）；M1 需从零实现，不假设可复用。

## 请求处理边界

```mermaid
flowchart LR
    A[HTTP 请求] --> B[JWT Filter]
    B -->|有效身份| C[Actor Context]
    B -->|无效或过期| E[401]
    C --> D[权限与数据范围检查]
    D -->|缺少权限或越界| F[403]
    D --> G[Controller / Service]
    G --> H[Mapper 查询与变更]
    G --> I[字段脱敏与审计]
```

- 公开接口严格等于 OpenAPI 中 `security: []` 的集合（见上）；其余需要身份的 API 必须经过 JWT 校验。
- JWT Filter 负责令牌格式、签名、过期、入口类型（`entryType`）和身份类型解析，不负责角色授权或业务数据过滤。
- Filter 顺序为 TraceId → JWT；`ActorContext` 必须在请求结束时清理；401/403 统一返回 `40100`/`40300` 并携带 `traceId`。
- `@RequirePermission` 负责动作/资源授权。`/api/admin/**`、`/api/store/**` 默认拒绝：每个 Handler 必须有权限注解，白名单显式列出；启动或 CI 扫描缺标注即失败，不得依赖“未标注即放行”。
- 数据范围在服务/查询层强制应用：`STORE` 只能访问当前 `storeId`，`CITY` 只能访问当前 `cityCode`；范围不匹配按 SRS 返回 403，不回显受限字段。PRD M1-T4 表述为“SQL 拦截”，实现须在“MyBatis 拦截器”与“强制 scope 参数”中二选一并记录，不得两种并存。
- 敏感字段默认脱敏。明文查看必须同时具备 `SENSITIVE_VIEW` 权限和非空原因，并写入审计记录；原因的传输位置（Header/Query/Body）见 M1-D11。
- 退款、扣款、解冻等资金操作的申请/审批/执行角色不得由同一人承担；M1 只提供“操作人相同即拒绝”的复用守卫，完整流程归 M6。同人校验统一返回 `40908` / HTTP 409（以 SRS 9.4、AC-23、PRD §3.3 与 `errors.md` 为准；SRS §2.4.1 的“403”措辞按此覆盖）。金额门槛与角色要求以 SRS §2.4 为准。

## 认证与授权流程

### 用户登录

- API 路径：`POST /api/user/auth/login`，通过微信 code 登录。
- SRS 和 OpenAPI 将请求/响应 schema 标记为待补；在微信 code 兑换接口、字段和失败语义评审前，不实现外部调用，也不扩写 OpenAPI。
- 用户身份映射使用 SRS `user.openid` 唯一约束；具体注册、重复绑定和禁用语义需在数据/接口契约评审中定稿。
- 用户令牌固定 `entryType=USER`，不携带员工角色、门店或城市范围；不得用于 `/api/store/**`、`/api/admin/**`。

### 员工登录与令牌

- 门店和后台入口分别为 `POST /api/store/auth/login`、`POST /api/admin/auth/login`。
- 员工密码按 SRS 使用 bcrypt；哈希库、版本、许可证与 cost 因子见 M1-D8。
- 令牌只承载身份与入口类型：`uid`、`entryType`（`STORE`/`ADMIN`）、`storeId`、`cityCode`，有效期 2 小时；不以令牌中的角色作为最终授权依据。权限每次由服务端从 `sys_employee_role` + `sys_role_permission` 解析，并定义缓存失效策略；V1 是否允许多角色见 M1-D5。
- Filter 按路径前缀校验 `entryType`：`/api/user/**` 只接受 `USER`，`/api/store/**` 只接受 `STORE`，`/api/admin/**` 只接受 `ADMIN`；类型不匹配按 401 处理并记录安全日志。三类入口的负向用例必须进 CI。
- 登录接口须有防爆破、限流与防重放措施；是否在 M1 落地见 M1-D12。
- JWT 的签名算法、密钥注入/轮换、刷新令牌形态与撤销策略，以及员工即时禁用的检查机制，均须在实现前形成安全决策（M1-D11）。不得把“JWT 尚未过期”当成员工仍启用的证明。

### RBAC、数据范围与审计

- 角色/权限关联以 SRS 权限矩阵为唯一授权来源；禁止把角色判断散落在 Controller 或前端。
- 权限矩阵须落成“权限编码清单 + 角色→数据范围映射”（`SELF`/`STORE`/`CITY`/`ALL`）；V1 矩阵未给任何角色分配 `CITY`，M1-D5 须明确 CITY 预留还是启用。
- 员工的门店/城市范围来自经过验证的员工身份数据，不信任请求体、查询参数或客户端自报范围。
- 审计至少包含操作人、前后值、来源 IP 和原因；SRS 规定的高风险动作与敏感明文访问必须记录。日志保留期按 SRS 为 6 个月，删除任务不在 M1。
- M1 负责写 `operation_log`；`/api/admin/audit-logs` 的查询归 M7-T4，M1 不实现该读接口。
- `operation_log` 的字段、敏感值处理、读/写一致性、失败时是否阻断业务操作等未由 SRS 完整定义，须先完成 DDL 与行为契约评审（M1-D6）。

## 数据与迁移边界

PRD/SRS 列出 M1 所有者表：`user`、`sys_employee`、`sys_role`、`sys_permission`、`sys_role_permission`、`sys_employee_role`、`operation_log`。目前冻结的 V1 DDL 契约只覆盖 `store`、`sys_config`，上述 M1 表没有可直接照抄的完整字段定义。

`user_realname`、`user_license` 在 PRD 3.4 模块归属表中未分配；M1-D14 须确定归属（建议 M7）。M1 只提供脱敏、明文授权与审计原语，不实现实名或驾照业务本身。

因此，M1 实现前必须形成并评审新的表设计和 Flyway 版本，至少覆盖：身份主键/唯一约束、员工密码哈希与状态、员工门店/城市范围、角色权限关联、审计字段/索引、乐观锁和创建更新时间。不得凭本规格中的表名自行补字段或修改 V1 基线。

## M1 范围

- 包含：微信用户登录契约、员工密码登录、JWT 身份校验、入口类型隔离、角色权限判定、门店/城市数据范围、敏感字段脱敏与授权、员工/角色管理、关键操作审计。
- AC 验证边界：M1 用代表性受保护资源和合成数据验证“权限、数据范围、脱敏、审计”原语，并覆盖登录成功/失败/禁用、令牌过期/刷新、无权限 403、入口类型越权和员工禁用生效。AC-22（退款执行）、AC-23（同人申请并审批）、AC-24（跨店订单）、AC-25（实名/驾照明文）的完整端到端验收分别归 M6/M4/M7，M1 只保证原语可用，并在各模块出口复验。
- 不包含：实名/驾照业务审核本身、资金审批工作流实现、生产调度任务、前端页面实现、生产密钥落地和第三方微信凭据配置。
- 现有接口 `/api/user/auth/login`、`/api/store/auth/login`、`/api/admin/auth/login`、`/api/admin/employees`、`/api/admin/roles` 继续按 OpenAPI 状态管理。schema 未评审前，不实现占位接口（M1-D10）；`/api/admin/audit-logs` 查询归 M7。

## 决策清单

| 编号 | 待决事项 | 必须完成的阶段 |
| --- | --- | --- |
| M1-D1 | 微信 code 兑换服务、超时/错误映射、账号创建和 openid 关联规则 | 用户登录契约评审前 |
| M1-D2 | 登录接口请求/响应 schema；刷新令牌存储与撤销策略 | OpenAPI 冻结前 |
| M1-D3 | 员工离职/禁用以及角色权限变更的即时生效机制；需兼顾 2 小时 JWT 与无状态请求校验 | 认证实现前 |
| M1-D4 | M1 七张表的字段、索引、唯一约束、审计敏感值处理及 Flyway 版本 | 编写迁移前 |
| M1-D5 | 角色/权限初始数据、权限编码清单、角色→数据范围映射（含 CITY 是否启用）、是否允许多角色，以及数据范围在 Mapper 查询中的统一落点 | RBAC/Mapper 实现前 |
| M1-D6 | `operation_log` 写失败的事务行为、前后值格式、IP 信任代理边界与原因校验 | 审计实现前 |
| M1-D7 | 新增 JWT 库是否必要；如必要，版本/许可证/替代方案审批 | 修改 POM 前 |
| M1-D8 | 密码哈希库（bcrypt）选型——`spring-security-crypto` 是否属于禁用的“全家桶”、或第三方 bcrypt 库——及版本/许可证/cost 因子 | 修改 POM 前 |
| M1-D9 | 初始管理员与 `sys_role`/`sys_permission` 种子数据：Flyway 种子 vs 启动引导、首登强制改密、禁止明文密码 | 编写迁移前 |
| M1-D10 | `/api/admin/employees`、`/api/admin/roles` 的请求/响应 schema | 实现 M1-T6 前 |
| M1-D11 | 刷新/登出接口契约（SRS 9.2 未列，需新增 OpenAPI）、敏感明文原因传输位置、员工禁用的 401/403 语义 | 认证实现前 |
| M1-D12 | 登录防爆破、限流、防重放的归属（M1 或 M9）与方案 | M1 开工卡确认前 |
| M1-D13 | `/api/common/metrics` 的内网边界及是否纳入 JWT 白名单 | 认证实现前 |
| M1-D14 | `user_realname`、`user_license` 的模块归属（建议 M7） | 编写迁移前 |

## 运行与项目护栏

- W1 spike 后 ADR-0001 有条件通过并冻结 M1 技术基线。进入生产前完成 Boot/MySQL 生命周期升级评估。
- 本模块当前没有定时任务；若后续任务首次引入定时任务，必须在使用 `@SchedulerLock` 前补齐生产 `LockProvider`、`@EnableSchedulerLock`、`@EnableScheduling` 和启动测试断言。
- M1 开工卡和实现计划须把每个任务拆到 0.5—2 天；每次只实施一个任务，逐任务测试与评审。
- 默认拒绝扫描、`ActorContext` 清理、Filter 顺序和 401/403 统一响应属于 M1 DoD，必须在 CI 中有可执行断言。
- 任何未定义字段/接口不得推断；冻结 V1 DDL 不改；新依赖按 VIBE-CODING §6.2 审批；不得修改 `settings.json`，不得提交真实密钥或 PII。

## 评审状态

- 2026-12-02 技术负责人复核：方向通过，规格暂不冻结；复核意见已并入本规格（公开白名单、入口类型校验、服务端权限解析、AC 验证边界、M1-D8—D14）。
- M1-D1—D14 完成评审并更新本规格后，再据此更新 M1 模块卡、实施计划、模块索引和交接文档；决策与复核完成前不创建 M1 业务实现代码或 Flyway 迁移。
