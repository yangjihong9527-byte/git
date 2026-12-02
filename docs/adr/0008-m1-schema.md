# ADR-0008 M1 身份、RBAC 与审计表结构

- 日期：2026-12-02
- 状态：已接受（2026-12-02 按提议批准）
- 决策人：项目负责人（2026-12-02 批准）

## 背景

M1 需要七张表：`user`、`sys_employee`、`sys_role`、`sys_permission`、`sys_role_permission`、`sys_employee_role`、`operation_log`。SRS §3.3 只给出表名与用途，§3.4 的核心 DDL 未覆盖这些表；已冻结的 V1 契约只有 `store`、`sys_config`。

M1 规格 D4 要求：先产出 `docs/contracts/ddl-m1.md` 和本 ADR，再生成 Flyway V2。VIBE 6.2 要求新增依赖/结构变更写明理由、影响与替代方案。

## 决策

采用 [`docs/contracts/ddl-m1.md`](../contracts/ddl-m1.md) 的七表结构，关键点：

| 决策 | 理由 |
| --- | --- |
| `user` 只建 `openid`、`status`、`token_version`、`last_login_at` 等登录必需列 | D1 微信资料未定，不推断 `unionid`/昵称/头像/手机号 |
| `openid` 用 `utf8mb4_bin` | openid 区分大小写，默认 `_ci` 会误判重复 |
| 员工密码存 `password_hash`，不存明文 | SRS 10.3；bcrypt cost=12 由 D8 批准后启用 |
| 数据范围放 `sys_employee.data_scope` + `store_id`/`city_code` | SRS 3.3 明确「数据范围在 employee」 |
| 关联表只建唯一键，不建 `version`/`updated_at` | 只有增删，变更由审计记录 |
| `operation_log` 只追加，无 `updated_at`/`version` | D6；审计不可改 |
| 审计前后值存脱敏 JSON，原因 ≤200 字，IP 取可信代理链 | D6；不记密码/token/证件明文 |
| 不建物理外键 | 与 V1 基线一致，避免跨模块写表与迁移耦合 |
| 不建 `request_id` 幂等列 | D15 未定去重键与重复响应 |
| 不写角色/权限种子 | D9 单独落地，种子只含角色/权限、不含密码 |

## 备选方案

- **把数据范围放到 `sys_role`**：与 SRS 3.3「数据范围在 employee」冲突；多角色还要先算范围并集。被否。若 D5 最终改为角色持有范围，按新 ADR 调整。
- **`user` 与 `sys_employee` 合并为一张身份表**：三类入口的身份来源、密码策略、数据范围和禁用机制不同，合并会让授权分支复杂化。被否。
- **现在就补微信资料列和 `request_id` 幂等列**：分别依赖未评审的 D1、D15，属于推断字段。被否，后续以 `V3__` 追加。
- **建物理外键**：V1 基线未使用，且跨模块表会形成迁移顺序耦合。被否。
- **审计日志与业务写同事务失败即回滚（fail-closed）**：D6 方向已定，但实现细节（哪些动作、写失败如何映射错误码）仍需在 D6 评审中确认，本 ADR 只固化表结构。

## 影响

- 批准后新增 `V2__m1_auth_rbac_audit.sql`，是 M1 所有持久层实现的 schema 依据。
- 员工/角色管理接口的字段与分页契约仍受 D10 约束，本 ADR 不替代 D10。
- 权限码清单、角色→范围映射和种子数据仍受 D5/D9 约束。
- 审计的 fail-closed、IP 可信链和保留期清理仍受 D6 约束。
- 首次管理员引导、首登改密仍受 D9/D16 约束。
- 本 ADR 不新增 Maven 依赖；D7/D8 的依赖审批另行处理。

## 回滚方式

当前只有文档，无数据库变更，直接撤回本 ADR 与契约即可。

若 `V2` 已在任一环境执行：不得修改 `V2`，只能新增 `V3__` 修正；需要整体回退时按环境备份恢复，且须评估已写入的 `operation_log` 数据。

## 验证记录

- 2026-12-02：完成契约草案与 ADR 文本，未生成迁移、未执行数据库变更。
- 2026-12-02：项目负责人按提议批准；待办：实现时在空库执行 V2 并记录幂等验证结果。
