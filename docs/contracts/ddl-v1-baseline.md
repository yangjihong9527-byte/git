# V1 基线表 DDL 契约（`store`、`sys_config`）

**状态**：已冻结（2026-11-30）。D1—D5 按 [ADR-0005](../adr/0005-m0-baseline-tables.md) 的建议确认。
**依据**：SRS V2.1 第 3.3、3.4、6.8 节；对 SRS 未定义的部分由 ADR-0005 显式决策，不反过来改写 SRS。
**用途**：M0-T3 的 `V1__baseline.sql` 逐字照抄本文件；两者不一致即为缺陷。

## 字段来源标注

| 标注 | 含义 |
| --- | --- |
| SRS | 字段或要求直接出自 SRS |
| 基线 | 沿用 SRS 3.4 现有 DDL 的统一写法（主键/乐观锁/审计时间/字符集） |
| 决策 | 本契约提出，经 ADR-0005 的 D1—D5 确认 |

## `store` 门店

```sql
CREATE TABLE store (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  store_no VARCHAR(32) NOT NULL COMMENT '门店编号，对外可引用，唯一',
  name VARCHAR(64) NOT NULL COMMENT '门店名称',
  city_code VARCHAR(16) NOT NULL COMMENT '城市行政区划编码',
  address VARCHAR(255) NOT NULL COMMENT '详细地址',
  lat DECIMAL(10,7) DEFAULT NULL COMMENT '纬度，WGS84',
  lng DECIMAL(10,7) DEFAULT NULL COMMENT '经度，WGS84',
  business_hours JSON DEFAULT NULL COMMENT '营业时间，结构待定（见 D2）',
  status VARCHAR(16) NOT NULL DEFAULT 'DISABLED' COMMENT 'ENABLED/DISABLED，见 D2',
  version INT NOT NULL DEFAULT 0 COMMENT '乐观锁',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_store_no (store_no),
  KEY idx_city_status (city_code, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='门店';
```

| 字段 | 来源 | 说明 |
| --- | --- | --- |
| `id` / `version` / `created_at` / `updated_at` | 基线 | 与 SRS 3.4 各表一致 |
| `store_no`、`name`、`city_code`、`address`、`lat`、`lng`、`business_hours`、`status` | SRS | 3.3 表清单与「资产表关键字段」 |
| `lat`/`lng` 类型 `DECIMAL(10,7)` | 决策 | SRS 只写 `lat/lng`，精度由本契约定 |
| `status` 取值 `ENABLED`/`DISABLED` | 决策 | SRS 3.5 未定义门店状态（见 D2） |
| 唯一键与索引 | 决策 | 见 D1 |

## `sys_config` 系统参数

```sql
CREATE TABLE sys_config (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  config_key VARCHAR(64) NOT NULL COMMENT '参数键，全大写下划线，如 CANCEL_RULE',
  config_value VARCHAR(1024) NOT NULL COMMENT '参数值；结构复杂时存 JSON 文本',
  value_type VARCHAR(16) NOT NULL DEFAULT 'STRING' COMMENT 'STRING/INT/DECIMAL/BOOL/JSON',
  rule_version INT NOT NULL DEFAULT 1 COMMENT '规则版本，值变更即 +1（见 D4）',
  description VARCHAR(255) DEFAULT NULL COMMENT '含义与取值说明',
  updated_by BIGINT DEFAULT NULL COMMENT '最后修改人；审计以 operation_log 为准（见 D5）',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_config_key (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统参数';
```

**粒度**：一行 = 一组规则（如 `CANCEL_RULE`），不是单个标量参数。同一组内的数值必须一起涨 `rule_version`，否则报价快照里的 `cancel_rule_version` 对应不到确定的一组费率。

| 字段 | 来源 | 说明 |
| --- | --- | --- |
| `id` / `created_at` / `updated_at` | 基线 | 与 SRS 3.4 各表一致 |
| `config_key`、`config_value` | SRS | 6.8“参数存 `sys_config`”，键值结构是本契约的最小解释 |
| `value_type` | 决策 | 参数含百分比起算值（30%/50%/2000 等），无类型标记无法安全解析 |
| `rule_version` | SRS + 待确认 | 6.8 要求 `price_rule_version`、`cancel_rule_version` 写入报价快照和订单；取值为该组当前 `rule_version` |
| `updated_by` | 决策 | 6.8 要求修改需审批并写审计；见 D5 |
| 唯一键 `(config_key)` | 决策 | 见 D3 |

## 决策变体

- **D3 选“门店级参数”**：`sys_config` 增加 `store_id BIGINT NOT NULL DEFAULT 0`（0 = 全平台），唯一键改 `uk_config_scope (store_id, config_key)`。
- **D4 选“整表一个版本”**：删除 `rule_version` 列，改为 `sys_config` 表中的一行 `SYS_CONFIG_VERSION`，报价/订单快照取该行的值。
- **D5 选“建审批流”**：`sys_config` 本表不加列，另建 `sys_config_change`（申请/审批/生效），需新 ADR。

## 落地要求（M0-T3）

- 文件：`backend/rc-server/src/main/resources/db/migration/V1__baseline.sql`，只含上述两张表的 `CREATE TABLE`。
- 不写 `IF NOT EXISTS`；重复执行由 Flyway 版本表保证。
- 不插种子数据；参数初值随首次使用它的模块（M2 报价、M4 取消费率）落。
- `flyway_schema_history` 由 Flyway 自建，不进本契约。
- 迁移在空库跑通后，把实际执行结果记入 M0 卡验收记录；`V1` 一旦进入任何环境即不得修改，只允许后续 `V2__` 变更。
