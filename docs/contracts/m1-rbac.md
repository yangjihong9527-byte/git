# M1 RBAC 权限码与种子契约（草案）

**状态**：已冻结（2026-12-02，ADR-0010 按提议批准；自建角色入口范围按 ADR-0019 修订）。`V3` 迁移和权限种子已生成并验证。
**依据**：SRS V2.1 §2.1—2.4、§3.3、§9.1、§10.3；M1 规格 D5、D9、D12、D16；[`ddl-m1.md`](ddl-m1.md)、[ADR-0010](../adr/0010-m1-rbac-seed.md)。
**用途**：`V3__m1_rbac_seed.sql`、`@RequirePermission`、权限解析与角色管理的唯一授权来源。

## 角色与数据范围

V1 只有员工身份进入 `sys_role`；小程序用户不建员工角色，入口类型 `USER` 直接映射 `SELF`。

| 角色编码 | 名称 | 入口 | 数据范围 | 字段范围 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `STORE_STAFF` | 店员 | STORE | `STORE` | 普通 | 本店履约 |
| `STORE_MANAGER` | 店长 | STORE | `STORE` | 普通 | 本店全量、可发起取消/退款/扣款申请 |
| `OPERATOR` | 运营 | ADMIN | `ALL` | 脱敏 | 不得执行退款/解冻/扣款 |
| `RISK` | 风控 | ADMIN | `ALL` | 明文（`SENSITIVE_VIEW`） | 实名审核、敏感查看 |
| `FINANCE` | 财务 | ADMIN | `ALL` | 脱敏 | 资金审批/执行、对账 |
| `ADMIN` | 管理员 | ADMIN | `ALL` | 明文（`SENSITIVE_VIEW`） | 账号、角色、参数、审计、价格终审 |

- `USER`（小程序用户）不落 `sys_role`，令牌 `entryType=USER`，数据范围固定 `SELF`。
- `CITY` 预留：V1 不给任何角色分配；启用前须新增城市负责人角色与 ADR。
- 多角色：权限取并集；数据范围取最大（`SELF < STORE < CITY < ALL`）；字段范围只要任一角色具备 `SENSITIVE_VIEW` 即可查看明文。
- 自建角色只补充 ADMIN 入口权限，不声明数据范围；只能分配给至少含一个 ADMIN 内置角色的员工。STORE 入口只解析 `STORE_STAFF`/`STORE_MANAGER`，不读取自建角色。
- 员工可同时持有 STORE 和 ADMIN 入口角色。登录时只要求当前入口至少有一个有效内置角色；后续请求的权限解析须只计算当前入口角色，防止另一入口权限跨入。STORE 入口仍绑定 `storeId`；聚合 `data_scope=ALL` 不使 STORE 入口自动获得跨店访问权。
- `sys_employee.data_scope` 存该员工当前生效范围；角色变更时同事务重算。运行时以角色并集重算为准，若与存储值不一致，按 `50000` 失败并告警，不放宽授权。

## 权限码规则

- 格式：`<RESOURCE>_<ACTION>`，全大写、下划线分隔。
- `ACTION` 只取 SRS §2.2 的 `VIEW`、`APPLY`、`APPROVE`、`EXECUTE`。
- `RESOURCE` 用业务资源名；同一资源的动作合并到同一前缀下。
- 权限码一旦进入种子即视为契约，改名须新增 ADR 并写迁移，不得直接改 `V3`。

## 权限码清单（V1 全量）

| 权限码 | resource | action | 归属模块 | SRS 矩阵行 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `STORE_VIEW` | `STORE` | `VIEW` | M2 | 浏览车型/价格 | 查看门店 |
| `MODEL_VIEW` | `MODEL` | `VIEW` | M2 | 浏览车型/价格 | 查看车型 |
| `PRICE_VIEW` | `PRICE` | `VIEW` | M2 | 浏览车型/价格、价格维护 | 查看价格 |
| `CAR_VIEW` | `CAR` | `VIEW` | M2 | 车型/车辆/门店维护 | 查看车辆 |
| `ORDER_PLACE_EXECUTE` | `ORDER_PLACE` | `EXECUTE` | M4 | 下单/支付 | 下单与支付 |
| `ORDER_VIEW` | `ORDER` | `VIEW` | M4 | 订单查看 | 查看订单，范围由数据范围决定 |
| `ORDER_ACCEPT_EXECUTE` | `ORDER_ACCEPT` | `EXECUTE` | M5 | 接单/交车/还车 | 接单 |
| `ORDER_PICKUP_EXECUTE` | `ORDER_PICKUP` | `EXECUTE` | M5 | 接单/交车/还车 | 交车 |
| `ORDER_RETURN_EXECUTE` | `ORDER_RETURN` | `EXECUTE` | M5 | 接单/交车/还车 | 还车 |
| `ORDER_SWAP_EXECUTE` | `ORDER_SWAP` | `EXECUTE` | M5 | 换车 | 换车 |
| `ORDER_REJECT_EXECUTE` | `ORDER_REJECT` | `EXECUTE` | M5 | 拒单 | 拒单 |
| `ORDER_CANCEL_APPLY` | `ORDER_CANCEL` | `APPLY` | M4 | 取消申请 | 发起取消申请 |
| `ORDER_CANCEL_APPROVE` | `ORDER_CANCEL` | `APPROVE` | M4 | 取消审批 | 审批取消申请 |
| `ORDER_FORCE_CANCEL_APPLY` | `ORDER_FORCE_CANCEL` | `APPLY` | M4 | 强制取消 | 发起强制取消 |
| `ORDER_FORCE_CANCEL_EXECUTE` | `ORDER_FORCE_CANCEL` | `EXECUTE` | M4 | 强制取消 | 执行强制取消 |
| `REFUND_APPLY` | `REFUND` | `APPLY` | M6 | 退款申请 | 发起退款申请 |
| `REFUND_APPROVE` | `REFUND` | `APPROVE` | M6 | 退款审批 | 审批退款 |
| `REFUND_EXECUTE` | `REFUND` | `EXECUTE` | M6 | 退款执行 | 执行退款 |
| `DEPOSIT_VIEW` | `DEPOSIT` | `VIEW` | M6 | 押金查看 | 查看押金 |
| `DEPOSIT_DEDUCT_APPLY` | `DEPOSIT_DEDUCT` | `APPLY` | M6 | 押金扣款申请 | 发起扣款申请 |
| `DEPOSIT_DEDUCT_APPROVE` | `DEPOSIT_DEDUCT` | `APPROVE` | M6 | 押金扣款审批 | 审批扣款 |
| `DEPOSIT_DEDUCT_EXECUTE` | `DEPOSIT_DEDUCT` | `EXECUTE` | M6 | 押金扣款执行 | 执行扣款 |
| `REALNAME_REVIEW_APPROVE` | `REALNAME_REVIEW` | `APPROVE` | M7 | 实名审核 | 实名/驾照审核 |
| `SENSITIVE_VIEW` | `SENSITIVE` | `VIEW` | M1 | 敏感字段明文 | 查看身份证/驾驶证/手机号明文 |
| `MODEL_MANAGE_EXECUTE` | `MODEL_MANAGE` | `EXECUTE` | M2 | 车型/车辆/门店维护 | 车型维护 |
| `CAR_MANAGE_EXECUTE` | `CAR_MANAGE` | `EXECUTE` | M2 | 车型/车辆/门店维护 | 车辆维护 |
| `STORE_MANAGE_EXECUTE` | `STORE_MANAGE` | `EXECUTE` | M2 | 车型/车辆/门店维护 | 门店维护 |
| `PRICE_MANAGE_EXECUTE` | `PRICE_MANAGE` | `EXECUTE` | M2 | 价格维护 | 价格维护 |
| `PRICE_ADJUST_APPLY` | `PRICE_ADJUST` | `APPLY` | M2 | 价格超 20% 调整 | 发起超幅调价 |
| `PRICE_ADJUST_APPROVE` | `PRICE_ADJUST` | `APPROVE` | M2 | 价格超 20% 调整 | 审批超幅调价 |
| `EMPLOYEE_MANAGE_EXECUTE` | `EMPLOYEE_MANAGE` | `EXECUTE` | M1 | 员工/角色 | 员工管理 |
| `ROLE_MANAGE_EXECUTE` | `ROLE_MANAGE` | `EXECUTE` | M1 | 员工/角色 | 角色管理 |
| `CONFIG_VIEW` | `CONFIG` | `VIEW` | M7 | 参数配置 | 查看参数 |
| `CONFIG_MANAGE_EXECUTE` | `CONFIG_MANAGE` | `EXECUTE` | M7 | 参数配置 | 修改参数 |
| `AUDIT_LOG_VIEW` | `AUDIT_LOG` | `VIEW` | M7 | 审计日志 | 查询审计日志 |
| `RECON_EXECUTE` | `RECON` | `EXECUTE` | M6 | 日结/对账 | 日结对账 |

## 角色 → 权限映射

符号含义按 SRS §2.3：● 执行、○ 申请、△ 审批、V 查看。

### `USER`（入口类型，不落角色表）

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`
- 操作：`ORDER_PLACE_EXECUTE`、`ORDER_CANCEL_APPLY`、`REFUND_APPLY`
- 本人数据：`ORDER_VIEW`、`DEPOSIT_VIEW`

### `STORE_STAFF`

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`、`CAR_VIEW`、`ORDER_VIEW`、`DEPOSIT_VIEW`
- 操作：`ORDER_ACCEPT_EXECUTE`、`ORDER_PICKUP_EXECUTE`、`ORDER_RETURN_EXECUTE`、`ORDER_SWAP_EXECUTE`、`ORDER_REJECT_EXECUTE`

### `STORE_MANAGER`

- 继承 `STORE_STAFF` 的全部权限
- 申请：`ORDER_CANCEL_APPLY`、`REFUND_APPLY`、`DEPOSIT_DEDUCT_APPLY`

### `OPERATOR`

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`、`CAR_VIEW`、`ORDER_VIEW`、`DEPOSIT_VIEW`、`CONFIG_VIEW`
- 申请：`ORDER_FORCE_CANCEL_APPLY`、`ORDER_CANCEL_APPLY`、`REFUND_APPLY`、`DEPOSIT_DEDUCT_APPLY`、`PRICE_ADJUST_APPLY`
- 维护：`MODEL_MANAGE_EXECUTE`、`CAR_MANAGE_EXECUTE`、`STORE_MANAGE_EXECUTE`、`PRICE_MANAGE_EXECUTE`
- 明确没有：`REFUND_EXECUTE`、`DEPOSIT_DEDUCT_EXECUTE`、`SENSITIVE_VIEW`

### `RISK`

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`、`ORDER_VIEW`、`DEPOSIT_VIEW`、`AUDIT_LOG_VIEW`
- 操作：`REALNAME_REVIEW_APPROVE`、`SENSITIVE_VIEW`

### `FINANCE`

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`、`ORDER_VIEW`、`DEPOSIT_VIEW`、`CONFIG_VIEW`、`AUDIT_LOG_VIEW`
- 资金：`REFUND_APPLY`、`REFUND_APPROVE`、`REFUND_EXECUTE`、`DEPOSIT_DEDUCT_APPLY`、`DEPOSIT_DEDUCT_APPROVE`、`DEPOSIT_DEDUCT_EXECUTE`、`RECON_EXECUTE`
- 明确没有：`SENSITIVE_VIEW`

### `ADMIN`

- 查看：`STORE_VIEW`、`MODEL_VIEW`、`PRICE_VIEW`、`ORDER_VIEW`、`DEPOSIT_VIEW`、`CONFIG_VIEW`、`AUDIT_LOG_VIEW`
- 订单：`ORDER_CANCEL_APPLY`、`ORDER_CANCEL_APPROVE`、`ORDER_FORCE_CANCEL_EXECUTE`
- 资金：`REFUND_APPLY`、`REFUND_APPROVE`、`REFUND_EXECUTE`、`DEPOSIT_DEDUCT_APPLY`、`DEPOSIT_DEDUCT_APPROVE`、`DEPOSIT_DEDUCT_EXECUTE`、`RECON_EXECUTE`
- 审核与敏感：`REALNAME_REVIEW_APPROVE`、`SENSITIVE_VIEW`
- 资产与价格：`MODEL_MANAGE_EXECUTE`、`CAR_MANAGE_EXECUTE`、`STORE_MANAGE_EXECUTE`、`PRICE_MANAGE_EXECUTE`、`PRICE_ADJUST_APPROVE`
- 系统：`EMPLOYEE_MANAGE_EXECUTE`、`ROLE_MANAGE_EXECUTE`、`CONFIG_MANAGE_EXECUTE`
- 明确没有：`ORDER_ACCEPT_EXECUTE`、`ORDER_PICKUP_EXECUTE`、`ORDER_RETURN_EXECUTE`、`ORDER_SWAP_EXECUTE`、`ORDER_REJECT_EXECUTE`（SRS §2.3 未授权管理员履约操作）

## 数据范围执行约定（D5）

- 请求入口只从已验证身份取 `entryType`、`employeeId`/`userId`、`storeId`、`cityCode`，不读请求体或查询参数里的范围。
- 权限解析：`sys_employee_role` → `sys_role_permission` → `sys_permission`，每次请求或带显式失效的缓存解析。
- Mapper 方法必须显式接收 `ScopeContext`（范围类型 + 范围 ID），SQL 带范围条件；禁止用 MyBatis 拦截器自动拼接。
- 每个受保护查询至少一组跨范围拒绝用例：跨店 403、跨城市 403、`SELF` 访问他人 403。
- 审计与日志不得回显越权资源的存在性；统一 `40300`。

### 双人复核原语（M1）

- `SameOperatorGuard.requireDifferent(applicantId, approverId)`：申请人与审批人相同 → `40908` / HTTP 409；不同 → 放行。
- M1 只提供该最小原语，不接入具体业务；M6 的申请/审批/执行流程复用，金额门槛与角色要求按 SRS §2.4。
- 该原语不写 `operation_log`；业务动作与审计由 M6 在各自流程中完成。
- 若后续需要“申请≠审批≠执行”三方校验，在 M6 基于该原语扩展，不得修改原语语义。

### Mapper 接入模板（M2 起强制执行）

```java
List<OrderRow> findPage(@Param("scope") ScopeContext scope, @Param("query") OrderQuery query);
```

```xml
SELECT ... FROM orders
WHERE deleted_at IS NULL
<if test="scope.type.name() == 'STORE'"> AND store_id = #{scope.storeId} </if>
<if test="scope.type.name() == 'SELF'"> AND user_id = #{scope.userId} </if>
```

- `ScopeContext` 只能由 `ScopeResolver.resolve(ActorContextHolder.get())` 生成；禁止从请求体、查询参数或客户端自报范围构造。
- `ALL` 不加范围条件；`STORE` 必须带 `store_id`；`SELF` 必须带本人 ID。
- 每个受保护查询至少有一组跨店/跨城市/本人负向测试；测试必须断言受限资源不被返回，而不只是权限码判断。
- 不使用 MyBatis 拦截器自动拼接范围；范围条件必须出现在业务 SQL 中。
- 测试用黄金样板见 `backend/rc-server/src/test/java/com/yunchi/rc/rbac/ScopeSampleQuery.java`；生产 Mapper 不得复制测试类。

## 种子计划（D9）

### 迁移文件

- `V2__m1_auth_rbac_audit.sql`：建表，按 `ddl-m1.md`。
- `V3__m1_rbac_seed.sql`：只插角色、权限、角色权限关联；不插员工、不插密码哈希。

### 种子内容

1. 六个内置角色：`STORE_STAFF`、`STORE_MANAGER`、`OPERATOR`、`RISK`、`FINANCE`、`ADMIN`，`built_in=1`、`status='ENABLED'`。
2. 上表 36 个权限码，`status='ENABLED'`。
3. 按「角色 → 权限映射」插入 `sys_role_permission`，用 `role_code`/`permission_code` 关联查询，不硬编码自增 ID。
4. 不建 `USER` 角色行；用户权限由入口类型和数据范围固定推导。

### 迁移约束

- 不写 `INSERT IGNORE` 掩盖错误；唯一键冲突应让迁移失败。
- 种子一旦进入环境不得修改；新增权限用 `V4+` 追加。
- 测试库每次从空库执行 `V2`、`V3`，断言角色数 = 6、权限数 = 36、关键映射存在。

## 首个管理员引导（D9）

### 配置

| 环境变量 | 必填 | 说明 |
| --- | --- | --- |
| `RC_BOOTSTRAP_ADMIN_USERNAME` | 条件必填 | 首个管理员账号 |
| `RC_BOOTSTRAP_ADMIN_PASSWORD` | 条件必填 | 首个管理员初始密码，仅在创建时读取 |
| `RC_BOOTSTRAP_ADMIN_REAL_NAME` | 否 | 默认「管理员」 |

### 行为

1. 启动时查询是否存在未删除、状态为 `ENABLED` 且拥有 `ADMIN` 角色的员工。
2. 已存在：忽略引导变量，记 INFO，不修改任何账号。
3. 不存在且两个必填变量都为空：记 WARN，应用继续启动。
4. 不存在且变量齐全：单事务创建员工：
   - `password_hash` 用 bcrypt（cost=12）现算，不落明文；
   - `data_scope='ALL'`、`status='ENABLED'`、`must_change_password=1`；
   - 绑定 `ADMIN` 角色；
   - 写 `operation_log`：`operator_type='SYSTEM'`、`action_code='BOOTSTRAP_ADMIN'`、`result='SUCCESS'`。
5. 变量只填一半：启动失败并提示缺项，不创建半成品账号。
6. 密码不写日志、不回显；创建成功后建议从部署环境移除变量。
7. 首次登录返回 `mustChangePassword=true`；在改密前，除登录、刷新、登出、改密外的接口返回 `40300`。改密成功后清 `must_change_password` 并递增 `token_version`。

### 密码策略与接口

- 改密接口采用 `PUT /api/store/auth/password`、`PUT /api/admin/auth/password`，请求/响应 schema 已在 `docs/contracts/openapi.yaml` 冻结，决策见 ADR-0018。
- 新密码至少 12 个 Unicode 码点且不超过 72 个 UTF-8 字节；M1 不增加复杂度规则，完整策略归 M9（D16）。

## 评审结论（2026-12-02 按提议批准）

1. 权限码命名按本清单执行，包括 `ORDER_PLACE_EXECUTE` 与 `*_MANAGE_EXECUTE`。
2. 管理员不拥有接单/交车/还车/换车/拒单权限，按 SRS §2.3 执行。
3. V1 一次种入全量 36 个权限码，不从 M1 自有 4 个开始增量。
4. 改密接口采用 `PUT /api/{store,admin}/auth/password`；首登未改密时除登录/刷新/登出/改密外返回 `40300`；OpenAPI 已冻结，见 ADR-0018。
5. 引导密码保留至少 12 个 Unicode 码点的最低限制并限制为至多 72 个 UTF-8 字节；完整密码策略仍归 M9。
