# M1 员工与角色接口契约（草案，D10/D15）

**状态**：已冻结（2026-12-02，ADR-0013 按提议批准；自建角色入口范围按 ADR-0019 修订）。OpenAPI 员工/角色部分已同步冻结；M1-T6 已实现，2026-12-11 回归测试与 E2E 已通过。
**依据**：SRS V2.1 §2.3、§9.1、§9.4、§9.5；M1 规格 D5、D9、D10、D15；[`m1-rbac.md`](m1-rbac.md)、[`ddl-m1.md`](ddl-m1.md)、[ADR-0013](../adr/0013-m1-admin-api-idempotency.md)、[ADR-0019](../adr/0019-m1-custom-role-entry.md)。
**用途**：冻结 `/api/admin/employees`、`/api/admin/roles` 的请求/响应、错误、分页与幂等语义，供 M1-T6 实现。

## 一、通用约定

- 鉴权：`ADMIN` 入口 + `EMPLOYEE_MANAGE_EXECUTE` / `ROLE_MANAGE_EXECUTE`；无权限 `40300`。
- 路径：查询/创建用集合路径；更新/删除用 `/{id}`。当前 OpenAPI 把 `PUT`/`DELETE` 放在集合路径，**须在批准后修正为 `/{id}`**。
- 写操作（POST/PUT/DELETE）必须带 `X-Request-Id`，缺失或格式非法 → `40001`。
- 更新必须带 `version` 做乐观锁；不匹配 → `40900`。
- 所有写操作按 D6 写 `operation_log`；响应不得包含 `passwordHash`。
- 分页字段名暂定 `page`、`pageSize`、`list`、`total`；SRS 只写 `PageResult`，以 OpenAPI 冻结为准。
- 时间格式 `yyyy-MM-dd HH:mm:ss`；金额不涉及。

## 二、员工接口

| 方法 | 路径 | 说明 | 权限 |
| --- | --- | --- | --- |
| GET | `/api/admin/employees` | 分页查询 | `EMPLOYEE_MANAGE_EXECUTE` |
| POST | `/api/admin/employees` | 创建员工 | `EMPLOYEE_MANAGE_EXECUTE` |
| GET | `/api/admin/employees/{id}` | 员工详情 | `EMPLOYEE_MANAGE_EXECUTE` |
| PUT | `/api/admin/employees/{id}` | 更新员工 | `EMPLOYEE_MANAGE_EXECUTE` |
| DELETE | `/api/admin/employees/{id}` | 软删员工 | `EMPLOYEE_MANAGE_EXECUTE` |

### 创建请求

```json
{
  "username": "zhangsan",
  "password": "initial-pass-123",
  "realName": "张三",
  "phone": "13800000000",
  "dataScope": "STORE",
  "storeId": 1,
  "cityCode": null,
  "roleCodes": ["STORE_STAFF"],
  "status": "ENABLED"
}
```

校验：

| 字段 | 规则 |
| --- | --- |
| `username` | 4—64 字符，`[A-Za-z0-9_.-]`，唯一，创建后不可改 |
| `password` | 8—72 字节（bcrypt 上限），不得等于 username；完整策略归 M9 |
| `realName` | 1—64 字符 |
| `phone` | 可选；中国大陆手机号格式；响应默认脱敏 |
| `dataScope` | 请求只接受 `STORE`/`ALL`；实际值按角色并集计算并回写，`CITY`/`SELF` 在 V1 拒绝 |
| `storeId` | 分配了任一 STORE 入口内置角色时必填且门店存在；没有 STORE 角色时必须为空。兼具 STORE/ADMIN 角色的员工聚合范围为 `ALL`，仍保留 `storeId` 绑定门店入口 |
| `cityCode` | `dataScope=CITY` 必填；V1 不接受（CITY 预留） |
| `roleCodes` | 至少 1 个；角色必须存在、启用、未删除；自建角色仅用于 ADMIN 入口，且员工必须同时绑定 ADMIN 内置角色 |
| `status` | 可选，默认 `ENABLED` |

- 创建时密码用 bcrypt（cost=12）现算；`must_change_password=1`，首登强制改密。
- 角色至少包含一个 STORE 或 ADMIN 入口内置角色以允许对应入口登录；自建角色只补充 ADMIN 入口权限，不定义数据范围，且仅允许分配给含 ADMIN 内置角色的员工。
- 创建、角色绑定、审计同事务；失败全部回滚。

### 更新请求

```json
{
  "realName": "张三",
  "phone": "13800000000",
  "dataScope": "STORE",
  "storeId": 1,
  "cityCode": null,
  "roleCodes": ["STORE_STAFF", "STORE_MANAGER"],
  "status": "ENABLED",
  "version": 0
}
```

- `username`、`password` 不在更新范围；密码重置归 M9。
- `status` 改为 `DISABLED`、角色变化或数据范围变化时，同一事务递增 `token_version`。
- 角色变化后按 `m1-rbac.md` 重算 `data_scope`；与请求值不一致时以角色并集为准并回写（按评审结论）。
- `storeId` 按 STORE 入口内置角色判断：兼具 STORE/ADMIN 角色时即使聚合范围为 `ALL`，仍保留门店绑定。
- 不允许把自己改为 `DISABLED` 或删除自己。
- 不允许移除最后一个启用管理员的 `ADMIN` 角色或禁用/删除该账号；违反 → `40900`。

### 删除

- 软删：`deleted_at=now()`、`status='DISABLED'`、`token_version+1`；不物理删除。
- 同一事务删除该员工的 `sys_employee_role` 绑定；审计 `before` 保留原角色列表，`after` 记录 `roleCodes=[]`。
- 已删除员工再删：幂等成功（返回首次结果）或 `40400`；建议按幂等键返回首次结果。
- 不允许删除自己或最后一个启用管理员 → `40900`。

### 响应

```json
{
  "id": 1,
  "username": "zhangsan",
  "realName": "张三",
  "phone": "138****0000",
  "dataScope": "STORE",
  "storeId": 1,
  "cityCode": null,
  "roleCodes": ["STORE_STAFF"],
  "status": "ENABLED",
  "mustChangePassword": true,
  "lastLoginAt": "2026-12-02 10:00:00",
  "createdAt": "2026-12-02 09:00:00",
  "updatedAt": "2026-12-02 09:00:00",
  "version": 0
}
```

- `phone` 默认掩码；M1 不通过本接口返回明文，明文查看走 M7 的敏感授权通道。
- 不返回 `passwordHash`、`tokenVersion`、`deletedAt`。

### 列表查询

- 参数：`page`（默认 1）、`pageSize`（默认 20，最大 100）、`keyword`（匹配 username/realName）、`status`、`storeId`、`roleCode`。
- 只返回未删除员工；按 `createdAt` 倒序。
- 响应：`{ "list": [...], "total": 0, "page": 1, "pageSize": 20 }`。

## 三、角色接口

| 方法 | 路径 | 说明 | 权限 |
| --- | --- | --- | --- |
| GET | `/api/admin/roles` | 分页查询 | `ROLE_MANAGE_EXECUTE` |
| POST | `/api/admin/roles` | 创建角色 | `ROLE_MANAGE_EXECUTE` |
| GET | `/api/admin/roles/{id}` | 角色详情 | `ROLE_MANAGE_EXECUTE` |
| PUT | `/api/admin/roles/{id}` | 更新角色 | `ROLE_MANAGE_EXECUTE` |
| DELETE | `/api/admin/roles/{id}` | 软删角色 | `ROLE_MANAGE_EXECUTE` |

### 创建请求

```json
{
  "roleCode": "CUSTOM_AUDITOR",
  "roleName": "自定义审核员",
  "description": "只读订单",
  "permissionCodes": ["ORDER_VIEW", "AUDIT_LOG_VIEW"]
}
```

| 字段 | 规则 |
| --- | --- |
| `roleCode` | `[A-Z][A-Z0-9_]{2,31}`，唯一，创建后不可改；不得与内置角色冲突 |
| `roleName` | 1—64 字符，唯一 |
| `description` | 可选，≤255 |
| `permissionCodes` | 至少 1 个；必须存在于 `sys_permission` 且启用；未知码 `40001` |

- 自建角色 `built_in=0`；内置 6 个角色由 `V3` 种子创建。

### 更新请求

```json
{
  "roleName": "自定义审核员",
  "description": "只读订单",
  "permissionCodes": ["ORDER_VIEW"],
  "version": 0
}
```

- `roleCode` 不可改。
- **内置角色**：V1 不允许通过接口修改 `permissionCodes`（`40900`），避免权限矩阵漂移；`roleName`/`description` 可改。是否允许改内置角色名待评审。
- 自建角色可改权限；变更后相关员工权限缓存失效。
- 权限变更写审计；已登录员工的令牌不携带权限，无需重签，但缓存必须失效。

### 删除

- 仅自建角色可删；软删 `deleted_at=now()`。
- 内置角色、仍被未软删员工引用的角色 → `40900`；只被软删员工引用时允许删除。
- 已删除角色再删：按幂等键返回首次结果。

### 响应

```json
{
  "id": 6,
  "roleCode": "CUSTOM_AUDITOR",
  "roleName": "自定义审核员",
  "description": "只读订单",
  "builtIn": false,
  "permissionCodes": ["ORDER_VIEW", "AUDIT_LOG_VIEW"],
  "status": "ENABLED",
  "createdAt": "2026-12-02 09:00:00",
  "updatedAt": "2026-12-02 09:00:00",
  "version": 0
}
```

### 列表查询

- 参数：`page`、`pageSize`、`keyword`（roleCode/roleName）、`status`。
- 只返回未删除角色；按 `builtIn` 倒序、`createdAt` 倒序。

## 四、幂等语义（D15）

### 适用范围

- `POST`/`PUT`/`DELETE` `/api/admin/employees/**`、`/api/admin/roles/**`。
- 不适用于普通查询；订单等已有数据库唯一键的接口沿用各自契约。

### 请求头

- `X-Request-Id`：必填，`^[A-Za-z0-9_-]{1,64}$`；缺失或非法 → `40001`。
- 同一逻辑操作重试必须复用同一个 ID；新操作使用新 ID。

### 去重键与存储

- Key：`idem:{operatorType}:{operatorId}:{method}:{path}:{requestId}`。
- 使用 Redis；首次请求 `SET key P:<ownerToken> NX EX 120`。
- 业务成功后，在数据库事务内将响应暂存到 `key:stage` 并把占位、暂存记录延长至 24 小时；数据库提交后原子转为 `{state:DONE, status, body, fingerprint}`。
- `fingerprint` = 对规范化请求体递归剔除敏感字段（`password`、`passwordHash`、`token`、`refreshToken`、`accessToken`、`sessionKey`、`secret`、`credential`、微信 `code` 等）后的 SHA-256；`version` 保留。敏感字段值不参与指纹。
- 同一 `X-Request-Id`、相同业务字段但密码不同 → 重放首次结果；需要不同密码的新操作必须使用新的 `X-Request-Id`。

### 重复请求行为

| 状态 | 条件 | 返回 |
| --- | --- | --- |
| `DONE` | 同 key、同 fingerprint | 原 HTTP 状态与原响应体，附 `Idempotent-Replay: true` |
| `DONE` | 同 key、不同 fingerprint | `40902`，不执行 |
| `IN_PROGRESS` | 同 key | `40902`，`Retry-After: 1`，不执行 |
| 无 key | 首次 | 正常执行并占位 |

- 业务失败（4xx/5xx）后删除占位和暂存记录，允许客户端用同一 ID 重试；若 Redis 短断导致清理失败，未暂存响应的占位 2 分钟后过期。
- 幂等命中不重复写 `operation_log`。
- Redis 不可用：**fail-closed**，返回 `50000`，不执行写操作；记录告警。
- 数据库提交后若 Redis 完成态转存失败，首次请求仍返回成功并保留 24 小时防重占位；同 ID 重试在占位过期前返回 `40902`，该窗口内不保证响应重放。
- 若数据库提交在暂存后失败且 Redis 清理也失败，暂存占位会保留至 24 小时租期结束，同 ID 重试返回 `40902`，以避免重复执行。
- 完成态保留 24 小时；过期后同 ID 重试视为新请求，可能重复创建，客户端须使用新 ID 表示新操作。

## 五、错误码

| 场景 | HTTP | 业务码 |
| --- | --- | --- |
| 参数/请求头缺失或格式错 | 400 | `40001` |
| 未登录/令牌失效 | 401 | `40100` |
| 无权限 | 403 | `40300` |
| 员工/角色不存在 | 404 | `40400`（HTTP 映射待 errors.md 确认） |
| 用户名/角色编码/角色名冲突 | 409 | `40900` |
| `version` 不匹配、最后管理员、删除自己、删除内置/在用角色 | 409 | `40900` |
| 幂等重复且请求体不同、处理中 | 409 | `40902` |
| 限流 | 429 | `42900` |
| Redis/数据库等系统故障 | 500 | `50000` |

## 六、测试要求

- 创建/更新/删除各一条成功与失败用例；响应不含密码哈希。
- 缺 `X-Request-Id` → `40001`；同 ID 重放返回首次响应且不重复写审计；同 ID 改 body → `40902`。
- 最后管理员保护、自删保护、内置角色保护、在用角色删除拒绝。
- 角色变更后权限缓存失效；禁用/改角色递增 `token_version`。
- `dataScope=STORE` 缺 `storeId`、`CITY` 启用前请求 → `40001`。
- 分页边界：`pageSize>100` 被截断或 `40001`（须评审确认）。

## 七、评审结论（2026-12-02 按提议批准）

1. `PUT`/`DELETE` 统一改为 `/{id}` 路径，OpenAPI 已同步冻结。
2. 管理员创建的员工统一 `mustChangePassword=1`。
3. 内置角色的 `roleName`/`description` 允许修改，`permissionCodes` 不允许修改。
4. 角色变更后 `data_scope` 以角色并集为准并回写员工行。
5. 幂等 TTL 24 小时、Redis 故障 fail-closed 按本契约执行。
6. `40400` 固定映射 HTTP 404；`errors.md` 已同步。
7. V1 不新增 `GET /api/admin/permissions`；角色表单使用已冻结的权限码目录，后续如需查询接口另立 ADR。
