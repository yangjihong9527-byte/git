# M1 身份、RBAC 与审计表 DDL 契约（草案）

**状态**：已冻结（2026-12-02，ADR-0008 按提议批准）；2026-12-05 按 ADR-0015 修订 `user.phone`；2026-12-06 已据此生成 Flyway V2 迁移。
**依据**：SRS V2.1 §2.1—2.4、§3.3、§8.4、§9.1、§9.5、§10.3；M1 规格 D3—D6、D9、D10、D15；[ADR-0008](../adr/0008-m1-schema.md)、[ADR-0015](../adr/0015-d1-wechat-materials-landing.md)。
**用途**：批准后逐字生成 `V2__m1_auth_rbac_audit.sql`；两者不一致即为缺陷。

## 范围与统一约定

- 覆盖七张表：`user`、`sys_employee`、`sys_role`、`sys_permission`、`sys_role_permission`、`sys_employee_role`、`operation_log`。
- 不建物理外键，与 V1 基线一致；关联完整性由服务层和测试保证。
- `` `user` `` 是 MySQL 保留字，DDL 与 SQL 中必须加反引号。
- 可变的业务表带 `version`、`created_at`、`updated_at`；关联表和审计表不带`s updated_at/version`。
- 状态枚举用大写字符串，取值以本契约和 SRS 为准，不自造。
- 字符集统一 `utf8mb4`，引擎 `InnoDB`，MySQL 8.0。
- 本版建 `user.phone`（ADR-0015，W-4 定"下单前绑定"）；`unionid`、昵称、头像仍不建（W-3 未定），写接口幂等列不建（D15），见「未纳入本版的字段」。
- 不写种子数据；角色/权限种子与首个管理员引导按 D9 单独落地。

## DDL

### `user` 用户

```sql
CREATE TABLE `user` (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  openid VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '微信 openid，区分大小写，唯一',
  phone VARCHAR(20) DEFAULT NULL COMMENT '手机号，明文存储、展示脱敏；不唯一，一个号可绑多个微信',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  token_version INT NOT NULL DEFAULT 0 COMMENT '禁用/撤销凭证时 +1，用于即时失效',
  last_login_at DATETIME DEFAULT NULL COMMENT '最后登录时间',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_openid (openid),
  KEY idx_phone (phone),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户';
```

### `sys_employee` 后台/门店员工

```sql
CREATE TABLE sys_employee (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  username VARCHAR(64) NOT NULL COMMENT '登录账号，唯一',
  password_hash VARCHAR(100) NOT NULL COMMENT 'bcrypt 哈希，cost=12；禁止明文',
  real_name VARCHAR(64) NOT NULL COMMENT '员工姓名',
  phone VARCHAR(32) DEFAULT NULL COMMENT '手机号，展示默认脱敏',
  data_scope VARCHAR(16) NOT NULL DEFAULT 'STORE' COMMENT 'SELF/STORE/CITY/ALL',
  store_id BIGINT DEFAULT NULL COMMENT 'STORE 范围的门店 ID',
  city_code VARCHAR(16) DEFAULT NULL COMMENT 'CITY 范围的城市编码',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  token_version INT NOT NULL DEFAULT 0 COMMENT '禁用/改角色/改密时 +1',
  must_change_password TINYINT NOT NULL DEFAULT 0 COMMENT '1=下次登录必须改密（D9）',
  last_login_at DATETIME DEFAULT NULL COMMENT '最后登录时间',
  deleted_at DATETIME DEFAULT NULL COMMENT '软删时间；非空即视为已删除',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_by BIGINT DEFAULT NULL COMMENT '创建人员工 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_username (username),
  KEY idx_store_status (store_id, status),
  KEY idx_city_status (city_code, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工';
```

### `sys_role` 角色

```sql
CREATE TABLE sys_role (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  role_code VARCHAR(32) NOT NULL COMMENT '角色编码，如 STORE_STAFF，唯一',
  role_name VARCHAR(64) NOT NULL COMMENT '角色名称',
  description VARCHAR(255) DEFAULT NULL COMMENT '职责说明',
  built_in TINYINT NOT NULL DEFAULT 0 COMMENT '1=内置角色，不可删除',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  deleted_at DATETIME DEFAULT NULL COMMENT '软删时间；非空即视为已删除',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色';
```

### `sys_permission` 权限

```sql
CREATE TABLE sys_permission (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  permission_code VARCHAR(64) NOT NULL COMMENT '<RESOURCE>_<ACTION>，如 ORDER_VIEW，唯一',
  resource VARCHAR(32) NOT NULL COMMENT '资源编码',
  action VARCHAR(16) NOT NULL COMMENT 'VIEW/APPLY/APPROVE/EXECUTE',
  permission_name VARCHAR(64) NOT NULL COMMENT '权限名称',
  description VARCHAR(255) DEFAULT NULL COMMENT '说明',
  status VARCHAR(16) NOT NULL DEFAULT 'ENABLED' COMMENT 'ENABLED/DISABLED',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_permission_code (permission_code),
  KEY idx_resource_action (resource, action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限';
```

### `sys_role_permission` 角色权限关联

```sql
CREATE TABLE sys_role_permission (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  role_id BIGINT NOT NULL COMMENT '角色 ID',
  permission_id BIGINT NOT NULL COMMENT '权限 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_role_permission (role_id, permission_id),
  KEY idx_permission (permission_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色权限关联';
```

### `sys_employee_role` 员工角色关联

```sql
CREATE TABLE sys_employee_role (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  employee_id BIGINT NOT NULL COMMENT '员工 ID',
  role_id BIGINT NOT NULL COMMENT '角色 ID',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_employee_role (employee_id, role_id),
  KEY idx_role (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='员工角色关联';
```

### `operation_log` 操作审计

```sql
CREATE TABLE operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  trace_id VARCHAR(64) NOT NULL COMMENT '请求 traceId',
  operator_type VARCHAR(16) NOT NULL COMMENT 'USER/STORE/ADMIN/SYSTEM',
  operator_id BIGINT DEFAULT NULL COMMENT '操作人 ID；SYSTEM 为空',
  action_code VARCHAR(64) NOT NULL COMMENT '动作或权限编码',
  resource_type VARCHAR(32) NOT NULL COMMENT '资源类型',
  resource_id BIGINT DEFAULT NULL COMMENT '资源 ID',
  before_json JSON DEFAULT NULL COMMENT '脱敏后的变更前值',
  after_json JSON DEFAULT NULL COMMENT '脱敏后的变更后值',
  reason VARCHAR(200) DEFAULT NULL COMMENT '敏感明文查看或高风险操作原因，≤200 字',
  ip VARCHAR(45) DEFAULT NULL COMMENT '来源 IP，仅取可信代理链',
  user_agent VARCHAR(255) DEFAULT NULL COMMENT '客户端标识',
  result VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/FAILED',
  error_code VARCHAR(16) DEFAULT NULL COMMENT '失败时的业务错误码',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_operator (operator_type, operator_id, created_at),
  KEY idx_resource (resource_type, resource_id, created_at),
  KEY idx_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='操作审计';
```

`operation_log` 只追加，不提供 `UPDATE`/`DELETE` 的常规入口；保留期 6 个月，删除任务不在 M1。

## 字段来源

| 表 | 来源 | 说明 |
| --- | --- | --- |
| `user` | SRS 3.3「openid 唯一」、§2.4 | 只建登录必需列 |
| `user.phone` | SRS 9.2 `/api/user/auth/phone`；ADR-0015（W-4=B） | 绑定时机在下单前，登录不要求；不唯一 |
| `user.status`、`user.token_version` | 决策（D3） | 用户禁用须即时生效；若 D3 最终改用 Redis 禁用集合，则删 `token_version` |
| `sys_employee.password_hash` | SRS 10.3「员工密码 bcrypt」 | 长度按 bcrypt 60 字符预留到 100，便于将来换算法 |
| `sys_employee.data_scope`、`store_id`、`city_code` | SRS 3.3「数据范围在 employee」、§2.2 | 数据范围单一来源在员工行 |
| `sys_employee.must_change_password` | 决策（D9/D16） | 首个管理员首登强制改密 |
| `sys_employee.deleted_at` | 决策（D10） | 员工软删；禁用另用 `status` |
| `sys_role`、`sys_permission` | SRS 3.3 RBAC 五表 | `role_code`、`permission_code` 唯一 |
| `sys_role_permission`、`sys_employee_role` | SRS 3.3 | 多角色取并集，见 D5 |
| `operation_log` 字段 | SRS 10.3、D6 | 操作人/前后值/IP/原因；不记密码、token、证件明文 |
| 主键、`version`、`created_at`、`updated_at` | 基线 | 沿用 SRS 3.4 与 V1 契约写法 |
| 不建物理外键 | 基线 | 与 `V1__baseline.sql` 一致 |

## 本版明确决策

1. **`openid` 使用 `utf8mb4_bin`**：openid 区分大小写，默认 `_ci` 排序规则会把仅大小写不同的 openid 判为重复。
2. **用户名唯一且软删后不复用**：`uk_username` 不含 `deleted_at`，避免同一账号出现两条有效记录；如需复用须另立 ADR。
3. **数据范围放在 `sys_employee`**：按 SRS 3.3，不放到 `sys_role`；D5 的「角色→范围映射」作为服务层校验，不额外建列。若 D5 改为角色持有范围，再改本契约。
4. **关联表不建 `version`/`updated_at`**：只做增删，变更由审计表记录。
5. **审计表不做软删、不加 `updated_at`/`version`**：只追加。
6. **`operation_log.before_json`/`after_json` 存脱敏后的值**：敏感字段不得以明文进入审计；写失败是否阻断业务按 D6 的 fail-closed 执行。
7. **`phone` 暂存明文、展示脱敏**：SRS §8.4 只要求身份证/驾驶证加密；手机号按 §2.4 默认脱敏展示。若后续要求加密，另立 ADR 并改列。
8. **`phone` 不建唯一键，只建普通索引 `idx_phone`**：项目负责人已确认允许同一手机号绑定多个微信账号，故保留普通索引。W-10 的“不自动合并”是独立决定；手机号唯一也可以通过拒绝重复绑定等方式实现，无须自动合并。V1 不据手机号关联、授权或转移其他账号的实名、订单及资金数据（ADR-0015）。
9. **不建 `unionid` 列**：官方 `code2Session` 仅在绑定开放平台时返回 `unionid`（W-2）；W-3 未确认前不落库，字段在 Java 侧按可空处理。

## 未纳入本版的字段

| 字段/能力 | 原因 | 归属 |
| --- | --- | --- |
| `unionid`、`nickname`、`avatar_url` | 微信登录请求/响应 schema 未评审；W-3 未定 | D1 |
| 员工/角色写接口的 `request_id` 唯一键 | 幂等去重键、重复响应、保留期未定 | D15 |
| 角色的 `data_scope` 列 | SRS 明确数据范围在员工 | D5（如改向再补） |
| 密码复杂度、失败次数、锁定截止时间 | 登录锁定用 Redis 计数，不落库；密码策略归 M9 | D12、D16 |
| 审计日志归档/删除任务 | M1 只写，不做保留期清理 | M9/运维 |

## 落地要求

- 本契约经 ADR-0008 批准、ADR-0015 修订后，逐字生成 `backend/rc-server/src/main/resources/db/migration/V2__m1_auth_rbac_audit.sql`，只含上述 `CREATE TABLE`。
- 修订不另开 `V4`：ADR-0015 决策时 `V2` 尚未生成、未进任何环境，加列直接进入首次生成的 `V2`。
- 不写 `IF NOT EXISTS`；不插种子数据；`flyway_schema_history` 不进契约。
- 迁移须在空库执行一次、重复启动一次验证幂等，并记录结果。
- `V2` 一旦进入任何环境即不得修改，后续变更只允许新增 `V3__`。
- 本契约与迁移、数据库三者不一致即为缺陷。
