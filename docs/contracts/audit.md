# M1 操作审计契约（草案）

**状态**：已冻结（2026-12-02，ADR-0012 按提议批准）。实现按 M1 任务卡逐项落地。
**依据**：SRS V2.1 §2.4、§8.4、§10.3；M1 规格 D6；[`ddl-m1.md`](ddl-m1.md)、[ADR-0012](../adr/0012-m1-audit.md)。
**用途**：定义 `operation_log` 的写入时机、字段、脱敏、失败语义与保留边界。审计查询接口归 M7，不在本契约。

## 一、必须审计的动作

| action_code | 资源 | 触发点 | 原因必填 | 前后值 |
| --- | --- | --- | --- | --- |
| `REFUND_APPLY` | `REFUND` | 退款申请 | 是 | 是 |
| `REFUND_APPROVE` | `REFUND` | 退款审批 | 是 | 是 |
| `REFUND_EXECUTE` | `REFUND` | 退款执行 | 是 | 是 |
| `DEPOSIT_DEDUCT_APPLY` | `DEPOSIT_DEDUCT` | 押金扣款申请 | 是 | 是 |
| `DEPOSIT_DEDUCT_APPROVE` | `DEPOSIT_DEDUCT` | 押金扣款审批 | 是 | 是 |
| `DEPOSIT_DEDUCT_EXECUTE` | `DEPOSIT_DEDUCT` | 押金扣款执行 | 是 | 是 |
| `ORDER_FORCE_CANCEL_APPLY` | `ORDER` | 强制取消申请 | 是 | 是 |
| `ORDER_FORCE_CANCEL_EXECUTE` | `ORDER` | 强制取消执行 | 是 | 是 |
| `ORDER_STATUS_FORCE_EXECUTE` | `ORDER` | 状态强转 | 是 | 是 |
| `PRICE_ADJUST_APPLY` | `PRICE` | 超 20% 调价申请 | 是 | 是 |
| `PRICE_ADJUST_APPROVE` | `PRICE` | 超 20% 调价审批 | 是 | 是 |
| `PRICE_MANAGE_EXECUTE` | `PRICE` | 价格维护 | 是 | 是 |
| `SENSITIVE_VIEW` | `SENSITIVE` | 查看身份证/驾驶证/手机号明文 | 是 | 否（记录查看对象） |
| `EMPLOYEE_MANAGE_EXECUTE` | `EMPLOYEE` | 员工创建/修改/禁用/软删 | 否 | 是 |
| `ROLE_MANAGE_EXECUTE` | `ROLE` | 角色创建/修改/删除/授权 | 否 | 是 |
| `CONFIG_MANAGE_EXECUTE` | `CONFIG` | 参数修改 | 是 | 是 |
| `BOOTSTRAP_ADMIN` | `EMPLOYEE` | 首个管理员引导 | 否 | 是 |

- 登录成功/失败、401/403 拦截属于安全日志与 D12 计数，不写 `operation_log`，避免被刷量。
- 未列入本表的写操作不强制审计；新增高风险动作须先更新本契约。

## 二、字段与内容

| 字段 | 规则 |
| --- | --- |
| `trace_id` | 取 TraceId Filter 生成的值；响应中必须可查 |
| `operator_type` | `USER`/`STORE`/`ADMIN`/`SYSTEM`，来自已验证身份 |
| `operator_id` | 员工 ID 或用户 ID；`SYSTEM` 为空 |
| `action_code` | 本契约的 action_code 或权限码 |
| `resource_type` / `resource_id` | 业务资源类型与主键；敏感查看填被查看对象 |
| `before_json` / `after_json` | 只存发生变化的字段；无变化为 `null` |
| `reason` | 必填项缺失或去空格后为空 → `40001`；长度 ≤200 |
| `ip` | 按第五节解析；`VARCHAR(45)` |
| `user_agent` | 截断到 255 字符 |
| `result` | `SUCCESS`/`FAILED` |
| `error_code` | 失败时的业务码；成功为 `null` |

### 脱敏规则

- 密码、密码哈希、token、refresh token、`session_key`、微信 code：**永不写入**，连掩码也不写。
- 身份证号、驾驶证号、手机号、姓名：写入前统一掩码，如 `110***********1234`、`138****5678`。
- `before_json`/`after_json` 只保留审计需要的字段；不得整对象序列化。
- 单侧 JSON 序列化后超过 8 KB 时截断并追加 `"_truncated":true`；具体上限待评审。
- 实现集中在一个 `SensitiveMasker`，禁止各业务自行拼接。

### 集合字段

- 字段名归一化后按语义识别，支持单数、复数和 `List` 后缀：`phone`/`phones`/`phoneList`、`mobile`/`mobiles`/`mobileList`、`idCardNo`/`idCardNos`、`licenseNo`/`licenseNos`、`name`/`names`、`realName`/`realNames`、`contactName`/`contactNames` 等。
- 集合元素为对象时，递归按元素内部字段名脱敏；集合元素为字符串时，按外层字段语义脱敏。
- `roleName`、`storeName`、`modelName` 等业务名称不按个人姓名处理。
- 新增集合字段须遵循本命名约定；无法覆盖时先更新本契约和测试，不得依赖“审计时人工检查”。

## 三、写入时机与失败语义

- **写操作**：审计与业务在同一事务；审计插入失败 → 整个事务回滚，对外 `50000`。禁止 `REQUIRES_NEW` 另开事务留下“业务成功、审计丢失”。
- **敏感明文读**：先写审计再返回明文；审计失败 → 不返回明文，`50000`。
- **业务失败**：已通过授权并进入服务层的失败写操作，记 `result='FAILED'` 与 `error_code`；参数校验失败（`40001`）和授权失败（`40100`/`40300`）不写。
- **原因传递**：敏感明文原因用 `X-Sensitive-Reason`；其他高风险动作原因放请求体 `reason` 字段。两者都不得放 URL。
- **只追加**：不提供更新/删除审计的常规入口；保留期 6 个月，清理任务不在 M1。

## 四、审计与业务事务示意

```mermaid
sequenceDiagram
    participant C as Controller
    participant S as Service
    participant A as AuditWriter
    participant D as DB
    C->>S: 受保护操作
    S->>D: BEGIN
    S->>D: 业务变更
    S->>A: 写 operation_log
    A->>D: INSERT（同事务）
    alt 审计失败
        A-->>S: 异常
        S->>D: ROLLBACK
        S-->>C: 50000
    else 成功
        S->>D: COMMIT
        S-->>C: 成功
    end
```

## 五、IP 与代理链

- 默认只信任 TCP 连接的对端地址。
- 仅当请求来自配置的可信代理（`RC_TRUSTED_PROXIES`，逗号分隔 CIDR）时，才解析 `X-Forwarded-For`；取最右侧非可信地址。
- 无法解析或格式非法时回退到对端地址，不阻断请求。
- 禁止直接信任客户端自带的 `X-Forwarded-For`。

## 六、测试要求

- 每个必审计动作至少一条成功用例：`operation_log` 字段齐全、敏感值已掩码。
- 审计插入失败时业务回滚；敏感明文读不返回数据。
- 原因缺失/超长 → `40001`，业务不执行。
- 不可信来源伪造 `X-Forwarded-For` 不改变记录的 IP。
- 审计表只追加：代码层不提供 update/delete。

## 七、评审结论（2026-12-02 按提议批准）

1. `ORDER_STATUS_FORCE_EXECUTE` 纳入 V1 高风险动作清单。
2. `before_json`/`after_json` 单侧 8 KB 上限保留，超出截断并标记。
3. 资金/强制取消/调价/敏感查看/参数变更原因必填；员工/角色变更原因可选。
4. 登录失败不写 `operation_log`，只写应用安全日志与 Redis 计数。
