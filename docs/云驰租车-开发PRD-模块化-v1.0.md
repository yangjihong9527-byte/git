# 云驰租车 · 开发 PRD（模块化 · Vibe Coding 版）V1.0

**定位**：把 [SRS V2.1](<云驰租车-开发需求规格说明书-v2.1.md>) 拆成可独立开发、可独立验收的模块。每个模块是一张开发卡，人和 AI 读同一份上下文、按同一套验收标准交付。
**不替代 SRS**：业务规则、DDL、状态机、计费算例以 SRS 为准；本文件负责“怎么拆、按什么顺序、每步交什么、怎么验收”。
**读者**：后端、前端、测试、以及参与编码的 AI Agent。
**版本**：2026-11-30 / V1.0

---

## 0 先看结论

1. 按“垂直模块”拆，不按“页面/接口”拆。一个模块 = 后端域 + 对应前端切片 + 测试 + 验收用例。
2. 模块顺序是硬依赖：M0 底座 → M1 身份 → M2 主数据 → M3 库存报价 → M4 交易 → M5 履约 → M6 资金 → M7 后台 → M9 上线硬化；M8 通知任务从 W6 起贯穿 M4—M7。跳序会让 AI 在错误的前提下写代码。
3. Vibe Coding 可行的前提不是“Prompt 写得好”，而是**契约先冻结、模板先跑通、测试能自动跑、评审有闸门**。这四件事没有，AI 写得越快，返工越大。
4. 先补 5 件事：OpenAPI/状态/错误码/DDL 冻结、M0 黄金样板、Flyway+种子数据、Testcontainers+支付/OCR mock、CI+PR 门禁。详见第 1 章与 [VIBE-CODING.md](<VIBE-CODING.md>)。
5. 每个任务 0.5—2 天、只碰一个模块、一次 Prompt 只做一个任务。禁止“帮我写完整个订单模块”。

---

## 1 Vibe Coding 方式评估

### 1.1 已经够用的部分

- SRS 已有可落库 DDL、状态机、取消/计费算例、权限矩阵、AC 用例；AI 不需要猜业务规则。
- D1/D3/D5/D6 已定：押金实收+退款、三档取消、V1 到店取还、Boot 3.3 + 无 MQ。技术方向不飘。
- 模块边界清楚：认证、资产、库存、交易、履约、资金、后台、通知可以按域分包。

### 1.2 缺口与补充物

| # | 缺口 | 为什么会影响 Vibe Coding | 补充物 | 落地位置 |
| --- | --- | --- | --- | --- |
| 1 | 只有文字接口清单，没有机器契约 | AI 会自造字段名、状态码、分页结构 | `docs/contracts/openapi.yaml`，按模块 tag 分组 | M0-T6 |
| 2 | 没有“标准写法”样板 | AI 每个模块各写一套 Result/异常/分页/Mapper | 一条黄金链路：Controller → Service → Mapper → Test | M0-T8 |
| 3 | 没有迁移与种子数据 | AI 直接改表、手写 DDL，环境对不上 | Flyway 版本化 + 2 门店/5 车型/10 车/价格种子 | M0-T3 |
| 4 | 没有可重复的测试环境 | AI 说“测试通过”，实际只跑了单测 | Testcontainers + Docker Compose + 支付/OCR mock | M0-T4、7.2 |
| 5 | 模块上下文太大 | AI 改到别的模块，或漏读状态机 | 每模块一张卡：必读文件、允许改的路径、禁止改的路径 | 第 4 章 |
| 6 | 任务粒度太粗 | “写完 M4”必然生成一堆看似能跑、实际没测的代码 | 任务拆到 0.5—2 天，一条 AC 一个任务 | 第 6 章 |
| 7 | 没有评审闸门 | AI 生成的代码直接进主干，越权/并发/金额问题没人挡 | CI + PR 模板 + 独立评审清单 | 第 7 章、VIBE-CODING.md |
| 8 | 没有 Prompt 护栏 | AI 会加 RocketMQ、Spring Security、Boot 2/javax、Lombok | 禁依赖/禁写法清单 + 允许依赖表 | VIBE-CODING.md |
| 9 | 前端没有设计系统 | 小程序/门店/后台三套风格，AI 每次重新造组件 | 一个 Vue3 Web + Element Plus；小程序组件库；设计 token | 第 5 章 |
| 10 | 环境与密钥没有约定 | AI 把密钥、真实证件号写进代码或 Prompt | `.env.example`、mock、合成数据、PII 禁令 | 7.4、VIBE-CODING.md |
| 11 | 没有决策记录 | 后面的人不知道为什么不用 MQ/存管 | ADR 目录 + 变更记录 | M0-T7 |
| 12 | 可观测性没进任务 | AI 只写业务，不写日志/指标/告警 | 每模块 DoD 强制日志、指标、错误码 | 各模块 DoD |

### 1.3 先做这 5 件事，再让 AI 写业务代码

1. **冻结四份契约**：`openapi.yaml`、`state.md`、`errors.md`、`backend/src/main/resources/db/migration/V1__baseline.sql`。冻结后改契约要走 ADR。
2. **跑通 M0 黄金样板**：一个 CRUD + 一个事务 + 单测/集成测试 + Flyway + CI，全绿。后面所有模块照抄结构。
3. **建模块上下文包**：每个模块一个 `docs/modules/MN.md`，只放该模块必读的 SRS 章节、表、接口、AC、允许路径。
4. **建测试底座**：Testcontainers 起 MySQL/Redis；支付、OCR、OSS 用 mock；固定时钟；种子数据可重置。
5. **建 CI/PR 闸门**：编译、单测、集成测试、迁移校验、OpenAPI diff、密钥扫描；PR 必须贴测试命令与结果。

### 1.4 适合/不适合交给 AI

| 适合 | 不适合（必须人主导） |
| --- | --- |
| CRUD、DTO/VO、Mapper、参数校验 | 库存事务边界、锁顺序、幂等设计 |
| 单元测试、集成测试骨架、测试数据 | 支付/退款/押金账务与对账 |
| 页面骨架、表单、列表、状态展示 | 权限模型、敏感字段访问、审计 |
| 文档、注释、错误码映射 | DDL/索引/迁移的最终评审 |
| 有测试保护的重构 | 生产发布、回滚、资金类故障处理 |

> AI 可以写实现，但不能替业务拍 D1—D9；也不能替人做“这笔退款能不能放”的最终判断。

---

## 2 模块地图

### 2.1 后端模块

| 模块 | 目标 | 依赖 | 主要产出 | 周次 | 关键 AC |
| --- | --- | --- | --- | --- | --- |
| M0 工程底座 | 能跑、能测、能迁移、能出文档 | — | 多模块骨架、Flyway、Compose、CI、OpenAPI、黄金样板 | W1 | 构建/健康检查 |
| M1 身份与权限 | 登录、RBAC、数据范围、审计 | M0 | 用户/员工登录、`@RequirePermission`、字段脱敏、操作日志 | W2 | 认证/授权原语验证 |
| M2 主数据 | 门店/车型/车辆/价格 | M0/M1 | 资产 CRUD、60 天价格、押金上限校验 | W2—3 | 资产/价格用例 |
| M3 库存与报价 | 不超卖、报价可复算 | M2 | 日库存、预占、档期、报价、重建、并发 | W4—5 | AC-01—07/16 |
| M4 交易 | 下单、支付、取消闭环 | M3/M1/M6a | 订单、支付单、回调、超时、取消、订单查询 | W6—7 | AC-08—11/16/24 |
| M5 履约 | 接单绑车、验车、取还车 | M2/M3/M4 | 接单/拒单/换车、交车/还车验车、看板 | W8—9 | AC-03/06/12—15/19 |
| M6 资金 | 结算、押金、退款、对账 | M5（结算）/M4（支付只读） | 押金收单（W6）、结算单、押金流水、退款重试、补缴、日结（W10） | W6/W10 | AC-17—23/27/28 |
| M7 后台与风控 | 运营、审核、审批、审计 | M1/M4/M6 | 订单查询、实名审核、退款/扣款审批、参数、报表 | W11 | AC-25/26 |
| M8 通知与任务 | 异步可靠、消息可达 | M1/M4/M5 | WebSocket、站内信、delay_task、outbox、定时任务 | W6 起贯穿 | AC-13/15/28 |
| M9 硬化与上线 | 能扛、能恢复、能回滚 | 全部 | 压测、安全、备份、值班手册、UAT、上线 | W12 | AC-30 |

**依赖图**

```text
M0 → M1 → M2 → M3 → M4 → M5 → M6 → M7 → M9
              ↘         ↘         ↘
               M8（通知/任务，贯穿 M4/M5/M6）
```

- M2 的 CRUD 可与 M1 后半段并行；M3 必须在 M2 价格/车辆可用后开始。
- M4 可以在 M3 契约冻结后先写订单骨架，但支付/库存联调必须等 M3 事务完成。
- M7 的查询/审核可以早做，退款审批必须等 M6。
- M8 不要等最后：M4 的超时任务、M5 的交接提醒都需要它；先做 `delay_task` 骨架。

> 依赖图表示**开发顺序**，不是运行时禁止调用。模块间允许通过 Service 接口双向调用，但表写入必须按 3.4 单向；跨模块只能调接口或发事件。
> M6 拆两段：M6a 押金收单在 W6 与 M4 并行；M6b 结算/退款在 M5 之后（W10）。

### 2.2 并行轨道

| 轨道 | W1 | W2—3 | W4—5 | W6—7 | W8—9 | W10 | W11 | W12 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 后端 A | M0 | M1 | M3 | M4 | M5 接口 | M6b 结算 | M7 | M9 |
| 后端 B | M0 | M2 | M3 报价 | M4 支付 + M6a 收单 + M8 outbox | M5 验车 | M6b 退款 | M8 通知完善 | M9 |
| 前端 | 设计 token | F1 | F2 选车/报价 | F2 下单/支付 | F4 门店 | F3 订单/押金 | F5 后台 | 联调 |
| 测试 | 契约测试 | 登录/权限 | 库存/报价 | 支付/取消 | 验车/结算 | 押金/退款 | 对账/压测 | UAT |

---

## 3 共享契约（所有模块必读）

### 3.1 接口与错误

- 统一返回：`Result{code,msg,data,traceId,timestamp}`；分页 `PageResult`。
- HTTP 只表达协议语义；业务错误放 `code`；冲突 409，参数 400，未登录 401，越权 403。
- 写操作带 `X-Request-Id`；订单用 `(user_id, request_id)` 唯一；支付回调用 `channel_trade_no` 唯一。
- API 契约以 `docs/contracts/openapi.yaml` 为准；实现与契约不一致，先改契约再改代码。
- 错误码只用 SRS 9.4 表里的；新增错误码必须同 PR 更新 `errors.md`。

### 3.2 状态、金额、时间

- 状态一律字符串枚举，禁止 TINYINT 魔数；状态流转只走所属模块的 StateMachine。
- 金额 `BigDecimal`，落库 `DECIMAL(10,2)`，`HALF_UP`；禁止 `double`。
- 时间 `Asia/Shanghai`，`DATETIME` 秒精度；业务时间用注入的 `Clock`，禁止直接 `System.currentTimeMillis()`。
- 计费/取消规则版本写入报价/订单快照；规则变更不影响在途订单。

### 3.3 权限与审计

- 权限注解 `@RequirePermission("ORDER_ACCEPT")`；数据范围在查询层强制，不靠前端隐藏。
- 资金操作双人复核：申请人 ≠ 审批人 ≠ 执行人；同人直接 40908。
- 敏感字段默认脱敏；查看明文需 `SENSITIVE_VIEW` + 原因 + 审计。
- 以下动作必须写 `operation_log`：退款、扣款、解冻、改价、强制取消、状态强转、敏感查看。

### 3.4 模块边界

| 模块 | 拥有/可写表 | 只读/通过服务调用 |
| --- | --- | --- |
| M1 | `user`、`sys_employee/role/permission/...`、`operation_log` | `user_realname`、`user_license`（仅经 M7 服务/授权接口） |
| M2 | `store`、`car_model`、`car`、`car_model_day_price`、`holiday_calendar` | — |
| M3 | `car_model_day_stock`、`stock_reservation`、`stock_reservation_day`、`car_availability`、`quote_snapshot` | `car`、`store`、价格 |
| M4 | `rc_order`、`order_driver`、`order_fee_item`、`payment_order`、`payment_allocation` | 库存（M3）、押金收单（M6a）、通知（M8） |
| M5 | `inspection_order`、`inspection_item` | 订单状态（M4）、车辆状态（M2）、档期（M3）、结算（M6b） |
| M6 | `settlement_order`、`deposit_order`、`deposit_ledger`、`deposit_deduction`、`refund_order`、`violation_record`、`reconciliation_daily` | 订单（M4）、支付（M4） |
| M7 | `user_realname`、`user_license`、`sys_config` | 其他业务数据通过服务/查询 |
| M8 | `notification`、`delay_task`、`outbox_event` | 业务事件 |
| M9 | — | 全部 |

**红线**：不允许跨模块直接写表；跨模块只能调 Service 接口或发事件。AI 最容易犯的错是“顺手在订单模块里更新押金表”，PR 直接拒。

**允许的服务调用例外**：
- M4 → M6a：仅允许 `DepositService.createForOrder(order, quote)`，与下单同事务创建两笔押金单；M4 不写押金表。
- M6b → M4：仅允许 `PaymentQueryService` 只读查询支付/分摊；M6 不写订单/支付表。
- M5 → M3：仅允许 `AvailabilityService.bind/release`；M5 不写档期表。
- M5 → M6：不直接调用；还车完成后发 `ReturnCompleted` 事件，M6b 消费后创建结算单。

### 3.5 项目红线

1. 不新增依赖，除非 PR 里写明理由、版本、许可证，并获技术负责人批准。
2. 不引入 RocketMQ、XXL-Job、Kafka、K8s、Nacos、SkyWalking。
3. 不用 Spring Security 全家桶；沿用 JWT + `@RequirePermission`。
4. 不用 `javax.*`；Boot 3.3 一律 `jakarta.*`。
5. 不手改数据库；所有 DDL 走 Flyway。
6. 不改状态枚举/错误码/接口字段而不更新契约文档。
7. 不把密钥、真实证件号、真实手机号写进代码、测试或 Prompt。
8. 不用 `double` 算钱，不用系统默认时区。
9. 不在 Controller 写业务逻辑，不在 Mapper 写跨表业务。
10. 不用“先合并再补测试”。

---

## 4 后端模块卡

> 每张卡的“规则来源”指向 SRS 章节；AI 读卡后仍必须读对应 SRS 段和 `docs/contracts/*`。
> 任务表中的“验收”优先给可执行命令或 AC 编号；没有可执行验收的任务不允许开工。

### M0 工程底座（W1）

**目标**：新人和 AI 能一条命令起环境、跑测试、看接口文档；后面所有模块照抄这条黄金链路。

**范围**
- Maven 多模块：`rc-parent`、`rc-common`、`rc-pojo`、`rc-server`。
- 包结构：`auth`、`asset`、`inventory`、`trade`、`fulfillment`、`fund`、`admin`、`support`。
- 公共能力：Result/PageResult、BizException、ErrorCode、TraceId、全局异常、MyBatis、Redis、Jackson、Flyway、审计 AOP、权限注解骨架。
- 工程资产：`docker-compose.yml`、`.env.example`、`docs/contracts/`、`docs/adr/`、`scripts/`、CI。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M0-T1 | 建多模块骨架 | 父 POM + 4 子模块 + 启动类 | `mvn -q -DskipTests package` 通过 |
| M0-T2 | 统一返回/异常/traceId | `Result`、`BizException`、`GlobalExceptionHandler` | 单测覆盖成功/业务异常/系统异常 |
| M0-T3 | Flyway 基线 | `V1__baseline.sql`：`sys_config`、`store` 最小表 | `flyway migrate` 可重复执行 |
| M0-T4 | Docker Compose | MySQL 8、Redis 7、健康检查 | `docker compose up -d` 后应用能连 |
| M0-T5 | MyBatis/Redis/Jackson | 配置 + 一个查询 | 集成测试通过 |
| M0-T6 | OpenAPI/错误码 | `openapi.yaml` 骨架、`errors.md` | `/v3/api-docs` 可访问；契约校验通过 |
| M0-T7 | ADR/目录约定 | `docs/adr/0001-stack.md`、目录说明 | 评审通过 |
| M0-T8 | 黄金样板 | 一个 CRUD + 一个事务 + 单测/集成测试 | 新模块可照抄；CI 全绿 |

**DoD**：clone → `docker compose up` → `mvn verify` → 打开接口文档，四步无人工干预。

---

### M1 身份、权限与审计（W2）

**目标**：用户/员工能登录；接口按角色、门店、字段三层授权；关键操作可追溯。

**依赖**：M0。**规则来源**：SRS 2.1—2.4、8.4、9.1。

**数据**：`user`、`sys_employee`、`sys_role`、`sys_permission`、`sys_role_permission`、`sys_employee_role`、`operation_log`。`user_realname`、`user_license` 归 M7；M1 提供脱敏、授权与审计原语，不实现实名/驾照业务。

**接口**：`/api/user/auth/*`、`/api/store/auth/login`、`/api/admin/auth/login`、`/api/admin/employees`、`/api/admin/roles`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M1-T1 | 用户/员工表 + 登录 | 微信 code 登录、员工账号密码、刷新/登出 | 登录成功/失败/禁用、刷新与撤销 |
| M1-T2 | JWT 身份过滤 | claim：uid/entryType/storeId/cityCode；角色不作为最终授权依据 | 入口隔离、过期与禁用即时生效 |
| M1-T3 | RBAC | 角色-权限表、`@RequirePermission`、权限并集 | 无权限 403；员工/角色变更后缓存失效 |
| M1-T4 | 数据范围 | Mapper 显式 scope 参数与测试；CITY 预留 | 代表性跨范围拒绝用例；AC-24 端到端归 M4 |
| M1-T5 | 敏感字段 | 脱敏 + `SENSITIVE_VIEW` + 必填原因 + 同步审计 | 合成数据验证授权、脱敏与审计；AC-25 归 M7 |
| M1-T6 | 员工/角色管理 | 分页 CRUD、禁用/软删、错误码、审计；不得返回密码哈希 | 契约冻结、`X-Request-Id` 幂等决策完成 |

**前端**：F1 登录、角色菜单、字段脱敏展示。
**DoD**：所有后台接口都有权限注解；越权用例进 CI。

---

### M2 资产主数据与价格（W2—3）

**目标**：门店、车型、车辆、价格可维护；V1 车辆押金不超过 3000；价格日历可生成。

**依赖**：M0/M1。**规则来源**：SRS 3.3、6.1—6.3、9.2。

**数据**：`store`、`car_model`、`car`、`car_model_day_price`、`holiday_calendar`。

**接口**：`/api/user/stores`、`/api/user/models`、`/api/admin/{stores,models,cars,prices}`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M2-T1 | 资产表 + 种子 | 2 门店/5 车型/10 车/60 天价格 | 迁移可重复，种子可重置 |
| M2-T2 | 门店/车型 CRUD | 上下架、参数、基准图 | 唯一键/校验用例 |
| M2-T3 | 车辆 CRUD | 车牌/VIN 唯一、状态、里程 | 重复车牌 409 |
| M2-T4 | 价格日历 | 平日/周末/节假日生成、手工覆盖 | 60 天价格查询正确 |
| M2-T5 | 用户侧查询 | 门店列表、车型列表/详情 | 只返回可租车型 |
| M2-T6 | 押金上限校验 | 保存车型押金 ≤3000 | 超限拒绝并审计 |

**前端**：F5 资产/价格页；F2 门店/车型列表。
**DoD**：价格改动写审计；车型下架不影响在途订单。

---

### M3 库存与报价（W4—5，最高风险）

**目标**：同一车型同一日期不超卖；报价可复算、15 分钟快照；绑车时车辆区间不冲突。

**依赖**：M2。**规则来源**：SRS 4.1—4.9、6.1—6.4、9.3。

**数据**：`car_model_day_stock`、`stock_reservation`、`stock_reservation_day`、`car_availability`、`quote_snapshot`。
**接口**：`POST /api/user/quotes`、`GET /api/user/models*`；内部库存初始化/重建。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M3-T1 | 库存/预占/档期表 | Flyway 迁移 + 索引 | 约束/唯一键用例 |
| M3-T2 | 日库存初始化/重建 | 未来 60 天生成、差异告警 | 缺行不下单；重建幂等 |
| M3-T3 | 报价计算 | 计费块、价格日、长租折扣、押金 | AC-16；跨周末算例 |
| M3-T4 | 预占事务 | 按日条件更新 + `reservation_day` | AC-01/05；多日不足全回滚 |
| M3-T5 | 档期冲突助手 | 车辆行锁 + 区间查询 | AC-03；同车重叠拒绝 |
| M3-T6 | 缓存读写 | Redis 只读缓存 + 失效 | Redis 清空后不超卖 |
| M3-T7 | 并发压测 | 1000 并发同车型 | AC-01；无负库存 |

**前端**：F2 报价明细、日期选择、价格展示。
**DoD**：并发用例进 CI；Redis 故障不影响下单；任何“扣库存”只走 M3 服务。

---

### M4 交易、支付与取消（W6—7）

**目标**：下单幂等、支付回调幂等、15 分钟超时释放、取消按三档计费。

**依赖**：M3/M1/M6a（押金收单）。**规则来源**：SRS 5.1—5.3、6.7、7.1—7.2、9.3。

**数据**：`rc_order`、`order_driver`、`order_fee_item`、`payment_order`、`payment_allocation`。
**接口**：`/api/user/orders`、`/api/user/orders/{id}/pay`、`/api/common/pay/callback`、`cancel/preview`、`cancel`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M4-T1 | 订单表 + 下单事务 | 幂等键、订单/费用/驾驶员快照、调用 M6a 创建押金单 | 重复提交同单（SRS 4.2）；AC-08/09 在 T3/T4 |
| M4-T2 | 报价转订单 | 价格/规则版本快照 | 报价=订单=结算 |
| M4-T3 | 支付单/回调 | 微信 mock、金额校验、分摊 | AC-08；重复回调只推进一次 |
| M4-T4 | 超时/竞态 | 15 分钟任务 + CAS | AC-09；晚付自动退 |
| M4-T5 | 取消试算/取消 | 三档费率、释放库存 | AC-10/11；边界 24h/2h |
| M4-T6 | 订单查询 | 列表/详情/时间轴 | 权限/分页/状态筛选 |

**前端**：F2 确认订单、收银台、支付结果、取消弹窗。
**DoD**：支付回调必须能被重复调用；取消试算与实际退款一致。

---

### M5 履约：接单、验车、取还车（W8—9）

**目标**：门店接单绑车不冲突；验车留痕；交车/还车状态正确。

**依赖**：M2/M3/M4。**规则来源**：SRS 3.4—3.7、5.1、5.4、9.2。

**数据**：`inspection_order`、`inspection_item`；更新 `rc_order`、`car`、`car_availability`（通过 M3 服务）。
**接口**：`/api/store/orders/{id}/accept|reject|car|pickup|return`、`/api/store/board`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M5-T1 | 接单绑车 | 调用 M3 绑车服务（行锁+档期插入） | AC-03/06；冲突返回候选 |
| M5-T2 | 拒单/换车 | 原因、退款补偿、释放旧车 | AC-12；同车型无感换车 |
| M5-T3 | 验车模板 | 6 类 18 项、照片、签字 | AC-09（验车必填） |
| M5-T4 | 交车 | 证件/人脸/验车校验；调用 M4 推进订单 | AC-09/26；状态变 IN_USE |
| M5-T5 | 还车 | 复检、EventPublisher 发 `ReturnCompleted`、调用 M2/M3 释放车辆 | AC-19；车转 PREPARING；事件落 outbox |
| M5-T6 | 门店看板 | 今日取还、车辆状态、待办 | 30 秒刷新 |

**前端**：F4 来单、接单/拒单、验车、还车、看板。
**DoD**：验车照片缺失不能提交；签字后不可改；换车必须重跑绑车事务。

---

### M6 结算、押金与退款（W6 收单 / W10 结算）

**目标**：还车费用可算、押金可追、退款可重试、日结能平。

**依赖**：M5（结算事件）/M4（支付只读）。**规则来源**：SRS 5.3、6.4—6.8、7.5、10.3、13.1。

**数据**：`settlement_order`、`deposit_order`、`deposit_ledger`、`deposit_deduction`、`refund_order`、`violation_record`、`reconciliation_daily`。
**接口**：用户结算/确认/争议/补缴；门店结算；后台押金/退款/日结。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M6-T1 | 结算计算 | 消费 `ReturnCompleted` 创建结算单，算超时/油/里程/损伤/清洁 | AC-17—19 |
| M6-T2a | 押金收单（W6） | 下单时创建两笔 `WAIT_PAY`；支付成功转 `HELD` | AC-20 前置；金额/类型正确 |
| M6-T2b | 押金流水/退款（W10） | HOLD/DEDUCT/REFUND、T+0/T+30 | AC-20；台账平衡 |
| M6-T3 | 退款重试 | 5 次 + 人工队列 | AC-21；不丢账 |
| M6-T4 | 补缴 | 支付单、未付拦截 | 补缴后才可完成 |
| M6-T5 | 违章 T+30 | 任务、扣款、余额退 | 违章单关联 |
| M6-T6 | 日结对账 | 渠道/系统差异清单 | 差异可解释 |

**前端**：F3 结算单/押金进度/争议；F4 门店结算。
**DoD**：每笔押金能从订单追到渠道流水和凭证；退款失败不静默。

---

### M7 后台、风控与审计（W11）

**目标**：运营能查单、审核实名、审批退款/扣款；所有高风险操作可追溯。

**依赖**：M1/M4/M6。**规则来源**：SRS 2.1—2.4、4.4、8.2、10.3。

**接口**：`/api/admin/orders`、`force-cancel`、`realname/*`、`deposits`、`refunds/*`、`audit-logs`、`configs`、`employees`、`roles`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M7-T1 | 后台订单查询/强取消 | 多条件、原因、审计 | 依赖 M4 订单查询与授权原语 |
| M7-T2 | 实名审核 | `user_realname`、`user_license`；队列、通过/驳回、SLA | AC-25/26；AC-25 使用合成数据验证明文授权与审计 |
| M7-T3 | 退款/扣款审批 | 申请/审批/执行三段，与 M6 协作 | AC-22/23 归 M6；同人操作拒绝 |
| M7-T4 | 审计查询 | 操作人/前后值/IP | 关键操作可查 |
| M7-T5 | 参数配置 | 押金/费率/提醒时点 | 变更审计 |
| M7-T6 | 基础报表 | 订单/押金/出租率 | 口径见 SRS 13.1 |

**前端**：F5 后台。
**DoD**：运营不能执行退款；同一人不能申请+审批；跨店数据 403。

---

### M8 通知、延迟任务与可观测性（W6 起贯穿）

**目标**：超时、提醒、押金到期可靠执行；门店来单可达；指标能看。

**依赖**：M1/M4/M5。**规则来源**：SRS 5.1、7.5、8.4.4、10.4。

**数据**：`notification`、`delay_task`、`outbox_event`。
**接口**：`/ws/store/{storeId}`、`/api/user/notifications`。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M8-T1 | delay_task | 表 + ShedLock 调度 + SKIP LOCKED | 双实例只执行一次 |
| M8-T2 | outbox | 同事务写事件、异步投递 | 失败重试、不丢事件 |
| M8-T3 | WebSocket | 按 store 分组、重连、离线消息 | 门店 3 秒内收到 |
| M8-T4 | 站内信 | 支付/接单/取还/押金 | 未读数正确 |
| M8-T5 | 任务注册 | 支付超时、爽约、T+30、日结 | 重复执行无副作用 |

**前端**：F4 来单弹窗；F3 消息中心。
**DoD**：任务表积压有告警；消费/执行幂等。

---

### M9 硬化与上线（W12）

**目标**：按 SRS 10.1/10.2 压测、故障演练、备份恢复、UAT、上线。

**任务**

| ID | 任务 | 产出 | 验收 |
| --- | --- | --- | --- |
| M9-T1 | 压测 | 50 TPS 下单/300 QPS 查询 | AC-30；报告可复现 |
| M9-T2 | 安全 | 越权/脱敏/防重放/限流、密码复杂度与重置策略 | 覆盖 AC-22—25 的安全回归；密码策略落入 M9 |
| M9-T3 | 故障演练 | 单实例宕机、Redis 故障、退款失败 | 降级可用 |
| M9-T4 | 备份恢复 | 全备+binlog 恢复 | RTO/RPO 达标 |
| M9-T5 | UAT | 3 门店、20 笔真实单 | 无卡点 |
| M9-T6 | 上线/回滚 | 灰度、回滚脚本、值班表 | 回滚演练通过 |

**DoD**：上线门禁全绿；回滚脚本有人实际跑过。

---

## 5 前端工作流

### 5.1 代码库与路由

- **一个 Vue3 + Element Plus Web**：门店工作台 + 运营后台共用，按角色渲染菜单与路由；不要拆两个 Web。
- **一个微信原生小程序**：用户端。
- API 客户端由 OpenAPI 生成或按契约手写 wrapper；禁止页面里直接 `wx.request`/`axios` 散落。
- 设计 token：颜色、间距、字号、圆角、阴影统一；金额、日期、状态标签用统一组件。

### 5.2 前端切片

| 切片 | 页面 | 依赖 | 验收 |
| --- | --- | --- | --- |
| F1 登录/实名 | 登录、手机号、实名、驾照、审核状态 | M1 | 未实名不能下单 |
| F2 选车/报价/下单 | 首页、门店、车型列表/详情、报价、确认、收银台、支付结果 | M2/M3/M4 | AC-16；金额分项正确 |
| F3 订单/验车/结算 | 订单列表/详情、取消、验车签字、结算、押金、争议 | M4/M5/M6 | AC-10/11/17—21/27 |
| F4 门店工作台 | 来单、看板、接单/拒单/换车、交车/还车、结算 | M5/M6 | AC-03/06/12—15/19 |
| F5 运营后台 | 资产/价格、订单、实名、押金/退款、审计、参数 | M2/M7 | AC-22—25 |

**前端任务卡**

| ID | 任务 | 验收 |
| --- | --- | --- |
| F1-T1 | 小程序登录、手机号绑定、token 续期 | 未登录跳登录；过期重登 |
| F1-T2 | 实名/驾照提交与审核状态 | 未通过禁用下单 |
| F2-T1 | 首页、门店、取还时间选择 | 时间约束 +24h；过去时间不可选 |
| F2-T2 | 车型列表/详情 | 按档期过滤；空态推荐 |
| F2-T3 | 报价明细/价格日历入口 | 金额分项；15 分钟倒计时 |
| F2-T4 | 确认订单、收银台 | 实名拦截；金额与报价一致 |
| F2-T5 | 支付结果轮询、失败重试 | 30 秒未到账给刷新 |
| F2-T6 | 取消试算/二次确认 | 与后端试算一致 |
| F3-T1 | 订单列表/详情/时间轴 | 状态按钮正确 |
| F3-T2 | 验车单查看/签字 | 照片缺失不可提交 |
| F3-T3 | 结算确认/争议 | 争议后押金暂缓 |
| F3-T4 | 押金进度/补缴 | T+0/T+30 展示 |
| F4-T1 | 门店登录、看板、来单提醒 | 3 秒内提醒；30 秒刷新 |
| F4-T2 | 接单/拒单/换车 | 冲突显示候选；拒单填原因 |
| F4-T3 | 交车验车、签字、PDF | 必填项拦截 |
| F4-T4 | 还车验车、结算提交 | 费用明细正确 |
| F5-T1 | 后台登录、角色菜单 | 无权限菜单不渲染 |
| F5-T2 | 资产/价格维护 | 押金 ≤3000；改价审计 |
| F5-T3 | 订单查询、强制取消 | 双人复核/原因必填 |
| F5-T4 | 实名审核、押金/退款审批 | 申请≠审批≠执行 |
| F5-T5 | 审计日志、参数配置 | 关键操作可查 |

### 5.3 前端任务规则

- 每个页面先做 loading/empty/error/disabled 四态，再接真实 API。
- 金额展示统一 `formatMoney`；日期统一 `formatDateTime`；状态用字典映射，禁止页面里写死中文。
- 权限用 `v-permission` 指令；无权限不渲染按钮，但后端仍必须校验。
- 表单校验与后端同规则：取车时间、还车时间、证件有效期、押金上限。
- 小程序兼容：微信 8.0+、iOS 14+、Android 8+；不引入大体积 UI 库。

---

## 6 任务卡模板与示例

### 6.1 模板

```text
任务 ID：M3-T4
模块：M3 库存与报价
目标：实现下单预占事务（按日条件更新 + reservation_day）
必读：docs/modules/M3.md、SRS 4.2、docs/contracts/state.md、errors.md、goldenpath 交易样例
允许改：src/main/java/.../inventory/**、src/test/java/.../inventory/**、backend/src/main/resources/db/migration/Vxxx
禁止改：trade/fund 模块、公共 Result/异常、其他模块 Mapper
约束：Boot3.3/JDK17、BigDecimal、Asia/Shanghai、状态字符串、无新依赖
验收：AC-01/05；mvn -Dtest=StockReservationServiceTest,StockConcurrencyTest test
输出：diff、测试结果、风险、未覆盖项
```

### 6.2 示例：M3-T4 的 Prompt

```text
你是云驰租车后端开发，只改 M3 模块。

先读：
- docs/modules/M3.md
- docs/contracts/openapi.yaml（tag: quote/stock）
- docs/contracts/state.md（订单/预占状态）
- src/main/java/.../inventory/（现有代码）
- src/test/java/.../goldenpath/（测试写法）

任务：实现 StockReservationService.reserve(order, quote)。
要求：
1. 按库存日逐日 UPDATE car_model_day_stock，条件 reserved < total；
2. 任一日失败整体回滚，不允许部分扣减；
3. 写 stock_reservation + stock_reservation_day，状态 CREATED，expire_at = now + 15min；
4. 用 (user_id, request_id) 幂等，重复请求返回首单；
5. 不写 Redis 扣减，不引入分布式锁；
6. 补单测：3 天成功、中间日不足、重复提交、并发 100 线程。
验收命令：mvn -Dtest=StockReservationServiceTest,StockConcurrencyTest test
只输出 diff、测试结果、风险；不要顺手改订单/支付模块。
```

### 6.3 反例

- “帮我实现整个库存模块。” → 范围太大，AI 会自造表、跳过事务。
- “把 Redis 库存扣减改成 Lua。” → 违反 SRS 4.1，缓存不是权威。
- “加个 RocketMQ 处理延迟任务。” → 违反 D6，禁止。
- “测试跑不过就改测试。” → 必须先判断是测试错还是实现错，AC 为准。

---

## 7 测试、CI 与环境

### 7.1 测试金字塔

| 层 | 范围 | 工具 | 要求 |
| --- | --- | --- | --- |
| 单元 | 计费、取消、状态守卫、权限判断 | JUnit 5 + AssertJ | 边界值、异常路径 |
| 集成 | 事务、Mapper、Flyway、Redis | Testcontainers（MySQL/Redis） | 每个模块至少 3 条主链路 |
| 契约 | OpenAPI 字段/状态码 | Spring Cloud Contract 或 schema 校验 | 契约变更必须过 |
| 端到端 | 下单→支付→接单→交车→还车→结算 | Playwright/接口脚本 | 每周跑一次全链路 |
| 并发 | 同车型抢租、绑车冲突、回调重复 | JUnit + 线程池/压测工具 | AC-01/03/08 |
| 安全 | 越权、脱敏、重放、限流 | 接口用例 + 扫描 | AC-22—25 |

### 7.2 测试环境与 Mock

- `docker compose up -d` 起 MySQL/Redis；Testcontainers 用同版本镜像。
- 微信支付 mock：成功、失败、重复回调、延迟回调、退款失败。
- OCR/人脸 mock：通过、拒绝、超时、姓名不一致。
- OSS mock：本地文件系统或 MinIO；签名 URL 可过期。
- 固定 `Clock`：测试不依赖当前时间；跨日/边界用注入时间。
- 种子数据：2 门店、5 车型、10 车、60 天价格、3 个用户（未实名/已实名/黑名单）。

### 7.3 CI 门禁

1. `mvn -q verify`（单测 + 集成测试）。
2. Flyway 迁移从空库执行成功。
3. OpenAPI diff：新增字段允许，删除/改类型失败。
4. 前端 `pnpm lint && pnpm build && pnpm test`。
5. 密钥扫描、依赖许可证扫描。
6. 每个 PR 必须贴：改了什么、AC 哪条、测试命令、测试结果、风险。

### 7.4 环境与数据

- `.env.example` 提交；`.env` 不进库；生产密钥走环境变量/KMS。
- 禁止把真实证件、手机号、支付流水放测试/Prompt；用合成数据。
- 种子数据脚本可重复执行；测试库每次从迁移+种子重建。

---

## 8 12 周计划

| 周 | 后端 | 前端 | 测试/交付 |
| --- | --- | --- | --- |
| W1 | M0 底座、契约冻结 | 设计 token、脚手架 | 契约测试、CI |
| W2 | M1 认证/权限 | F1 登录/实名 | 登录/越权用例 |
| W3 | M2 资产/价格 | F1 完成 | 资产/价格用例 |
| W4 | M3 库存/报价 | F2 选车/报价 | 库存并发用例 |
| W5 | M3 完成 | F2 报价完成 | AC-01—07 |
| W6 | M4 订单/支付 + M6a 押金收单 + M8 outbox | F2 下单/支付 | 支付回调/超时 |
| W7 | M4 取消/查询 | F2 完成 | AC-08—11 |
| W8 | M5 接单/验车 | F4 门店工作台 | 绑车/验车用例 |
| W9 | M5 还车/看板 | F4 完成 | AC-12—15/19 |
| W10 | M6b 结算/押金退款 | F3 订单/押金 | AC-17—21 |
| W11 | M7 后台 + M8 通知完善 | F5 后台 | 审批/对账/任务 |
| W12 | M9 硬化 | 联调 | 压测/UAT/上线 |

**缓冲规则**：每周五演示；任何模块延期超过 2 天，砍 P1 或加人，不挪上线质量门禁。

---

## 9 上线门禁

- [ ] SRS 11 章 AC 全部有执行记录。
- [ ] Flyway 从空库迁移成功；种子数据可重建。
- [ ] 支付/退款/押金日结差异为 0 或有解释。
- [ ] 越权、脱敏、双人复核用例通过。
- [ ] 1000 并发同车型无超卖；绑车冲突无脏数据。
- [ ] 单实例宕机、Redis 故障、退款失败降级演练通过。
- [ ] 备份恢复演练达到 RTO 1h/RPO 15min。
- [ ] 监控指标/告警/值班手册就绪。
- [ ] 回滚脚本实际跑过；灰度名单确定。
- [ ] 3 家门店、20 笔真实订单 UAT 无卡点。

---

## 10 模块验收矩阵

| 模块 | 关键 AC | 主要命令/证据 |
| --- | --- | --- |
| M0 | 构建/健康 | `mvn verify`、`/actuator/health` |
| M1 | 认证/授权原语 | 代表性受保护资源、合成数据、审计日志样例 |
| M2 | 资产/价格 | 迁移+种子、价格日历查询 |
| M3 | AC-01—07/16 | 并发测试、报价算例、Redis 清空 |
| M4 | AC-08—11/16/24 | 回调重复、超时竞态、取消边界、跨店订单范围 |
| M5 | AC-03/06/12—15/19 | 绑车冲突、验车必填、还车结算 |
| M6 | AC-17—23/27/28 | 押金台账、退款重试、日结、退款权限与双人复核 |
| M7 | AC-25/26 | 实名审核、敏感字段授权与审计 |
| M8 | AC-13/15/28 | 双实例任务、WS 重连、通知 |
| M9 | AC-30 | 压测报告、故障演练、UAT |

---

## 附录 A 目录与文件约定

```text
docs/
  contracts/openapi.yaml
  contracts/state.md
  contracts/errors.md
  adr/0001-stack.md
  modules/M0.md ... M9.md
  云驰租车-开发PRD-模块化-v1.0.md
  VIBE-CODING.md
backend/src/main/resources/db/migration/
  V1__baseline.sql
  V2__auth.sql
  ...
scripts/
  dev-up.sh
  seed-reset.sh
  smoke.sh
```

- 每个模块的 `docs/modules/MN.md` 从第 4 章复制，补上该模块的接口/AC/允许路径。
- 允许路径：`src/main/java/com/yunchi/rc/{auth|asset|inventory|trade|fulfillment|fund|admin|support}/**`；禁止改其他模块包、`rc-common` 公共契约、他人 Mapper。
- PR 标题：`[M3] T4 预占事务`；提交信息：`feat(inventory): reserve stock by day`。
- 模块合并后冻结；后续改动走小 PR，不重写模块。
