# ADR-0005 M0 基线表 `store`、`sys_config` 的 DDL

- 日期：2026-11-30
- 状态：已接受（2026-11-30，D1—D5 按“建议”列确认）
- 决策人：项目负责人

## 背景

M0-T3 要求 Flyway 从空库迁移出 `sys_config`、`store` 两张基线表，且“DDL 与 SRS 一致”。

核对 SRS V2.1 后确认：这两张表的完整 DDL 在文档中并不存在。

- SRS 3.4「核心 DDL」给出 12 张表的建表语句，未包含 `store`、`sys_config`。
- SRS「资产表关键字段」只给出 `store` 的 8 个字段名（`store_no`、`name`、`city_code`、`address`、`lat/lng`、`business_hours` JSON、`status`、`version`），无类型、可空性、主键与索引。
- `sys_config` 全文出现两次：3.3 表清单（“参数 / 规则版本”）与 6.8（“参数存 `sys_config`，修改需审批并写审计”），无字段定义。
- 产品 PRD、审计报告、复核意见、开发 PRD 均无补充；项目此前从未建库，无现成 schema 可反向导出。

因此“与 SRS 一致”无法作为验收口径：SRS 无此 DDL。本 ADR 的目的，是把这两张表的基线结构**显式决策并冻结**，作为 M0-T3 的唯一依据。

## 决策

1. 基线 DDL 以 `docs/contracts/ddl-v1-baseline.md` 为准，`V1__baseline.sql` 逐字照抄该契约；两者不一致即为缺陷。
2. 只建 `store`、`sys_config` 两张表，不建其他表，不插种子数据；参数初值随首次使用它们的模块落。
3. 结构统一沿用 SRS 3.4 现有 DDL 的写法：`BIGINT AUTO_INCREMENT` 主键、`INT version` 乐观锁、`DATETIME`（不用 `TIMESTAMP`）、`utf8mb4`、状态用 `VARCHAR(16)` 字符串枚举（SRS 3.3 明确订单状态用字符串）。
4. 不加 `CREATE TABLE IF NOT EXISTS`：重复执行由 Flyway 版本表保证，不用 `IF NOT EXISTS` 掩盖结构漂移。
5. SRS 未定义的取值与维度，由 D1—D5 逐条确认，不在实现中推断。

## 决策清单（已确认）

| ID | 决策点 | 结论 | 影响 |
| --- | --- | --- | --- |
| D1 | `store` 唯一键与索引 | `UNIQUE(store_no)` + `KEY(city_code, status)` | 门店列表按城市+状态过滤走索引；`store_no` 对外可引用 |
| D2 | `store.status` 取值 | `ENABLED` / `DISABLED` | SRS 3.5 枚举字典未定义门店状态；营业中/停业由 `PUT /api/store/status` 修改 |
| D3 | `sys_config` 维度 | V1 全平台一套：`UNIQUE(config_key)`；门店级覆盖留 P1 | 无需 `store_id` 列；P1 要做时加列并改唯一键，走 `V2` 迁移 |
| D4 | 规则版本落法 | 一行 = 一组规则（JSON），`rule_version` 跟行走；报价/订单快照写对应组的值 | 满足 SRS 6.8“规则变更只影响新单”；按单个标量参数拆行会让同组费率无法共进退 |
| D5 | 参数修改的审批/审计落点 | 审计只写 `operation_log`，`sys_config` 保留 `updated_by`/`updated_at` | SRS 6.8 要求审批+审计，但未要求独立审批表；若 V1 要审批流，另开 ADR 加表 |

## 备选方案

- **等 SRS 补 DDL 再开工**：SRS 为只读基线，补写会牵动其他模块；且 M0-T3 只依赖这两张表，用契约先冻结、后续回填 SRS 更省。被否，但 SRS 回填与否由负责人定。
- **先从 SRS 字段名直接生成 DDL 就算数**：字段名不等于类型与约束，属于猜，且违反“不以未确认信息推导实现”。
- **引入通用模板（如常见 RBAC/配置表模板）**：等于引入外部契约，与业务规则版本、审批审计要求不对应。

## 影响

- `store`、`sys_config` 的结构有了唯一依据，M0-T3 可以开工。
- `docs/contracts/README.md` 增加 DDL 契约文件；`docs/adr/README.md` 索引本 ADR。
- M0 卡 AC-M0-03 的“DDL 与 SRS 一致”在 SRS 补齐前不成立，需改为“DDL 与 `contracts/ddl-v1-baseline.md` 一致”，本轮不自行修改模块卡。
- 后续模块（M2 门店/车型、M7 参数）只能读这两张表，不得在各自迁移脚本里改它们的结构；改结构须新 ADR。

## 回滚方式

D1—D5 确认前，本 ADR 保持“提议”，`V1__baseline.sql` 不得合并。若决策被推翻或需改结构：新增替代 ADR，改契约并把已进入环境的迁移改为新的 `V2__` 变更脚本，不修改已发布的 `V1`（Flyway 校验和不允许）。
