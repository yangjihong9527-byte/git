# V1 状态契约（草案）

**依据**：SRS V2.1 第 3.5、4.2—4.8、5.1—5.6、7.1—7.2 节。本文只记录 SRS 明确列出的状态与转换；没有列出的转换不得推断。

## 状态取值

| 对象 | 状态 |
| --- | --- |
| 订单 | `WAIT_PAY`、`WAIT_CONFIRM`、`WAIT_PICKUP`、`IN_USE`、`WAIT_SETTLE`、`DISPUTED`、`COMPLETED`、`CANCELLED`、`BREACH` |
| 支付单 | `PENDING`、`SUCCESS`、`FAILED`、`CLOSED`、`PARTIAL_REFUNDED`、`REFUNDED` |
| 押金单 | `WAIT_PAY`、`HELD`、`PARTIAL_DEDUCTED`、`REFUNDING`、`REFUNDED`、`REFUND_FAILED`、`CANCELLED` |
| 车辆 | `AVAILABLE`、`RESERVED`、`RENTED`、`PREPARING`、`MAINTENANCE`、`DISABLED` |
| 车辆档期 | `ACTIVE`、`RELEASED` |
| 档期来源 | `ORDER`、`MAINTENANCE`、`PREP`、`TRANSFER` |
| 库存预占 | `CREATED`、`PAID`、`BOUND`、`RELEASED`、`CONSUMED` |
| 退款 | `PENDING`、`PROCESSING`、`SUCCESS`、`FAILED`、`CANCELLED` |
| 结算 | `DRAFT`、`WAIT_CONFIRM`、`CONFIRMED`、`DISPUTED`、`COMPLETED` |
| 争议 | `OPEN`、`NEGOTIATING`、`RESOLVED`、`REJECTED`、`CLOSED` |
| 验车 | `PICKUP`、`RETURN`（类型） |
| 取消原因 | `TRIP_CHANGE`、`PRICE`、`BETTER_CAR`、`NO_CAR`、`PAY_TIMEOUT`、`OTHER` |

## 订单转换

| 当前 | 事件 | 触发方 | 守卫 | 下一状态 | 主要副作用 |
| --- | --- | --- | --- | --- | --- |
| `WAIT_PAY` | 支付成功 | 回调 | 金额一致、未重复 | `WAIT_CONFIRM` | 支付成功、预占已付、通知门店 |
| `WAIT_PAY` | 支付超时 | 延迟任务 | 仍为 `WAIT_PAY` | `CANCELLED` | 释放预占、关闭支付单 |
| `WAIT_PAY` | 用户取消 | 用户 | 未支付 | `CANCELLED` | 释放预占 |
| `WAIT_CONFIRM` | 门店接单 | 门店 | 车可用、驾照有效 | `WAIT_PICKUP` | 绑车、车辆预留、预占已绑 |
| `WAIT_CONFIRM` | 门店拒单 | 门店 | 填写原因 | `CANCELLED` | 全额退款、50 元补偿、释放资源 |
| `WAIT_CONFIRM` | 用户取消 | 用户 | 符合 SRS 7.1 | `CANCELLED` | 按规则收费/退款、释放资源 |
| `WAIT_CONFIRM` | 30 分钟未接单 | 任务 | 仍为 `WAIT_CONFIRM` | 不变 | 标记超时并升级店长 |
| `WAIT_CONFIRM` | 60 分钟未接单取消 | 用户 | 仍为 `WAIT_CONFIRM` | `CANCELLED` | 免费取消 |
| `WAIT_CONFIRM` | 120 分钟未接单 | 任务 | 仍为 `WAIT_CONFIRM` | `CANCELLED` | 全额退款、50 元补偿 |
| `WAIT_PICKUP` | 交车 | 门店 | 验车签字、证件有效、人脸通过 | `IN_USE` | 记录实际取车，车辆出租 |
| `WAIT_PICKUP` | 用户取消 | 用户 | 符合 SRS 7.1 | `CANCELLED` | 按规则收费/退款、释放资源 |
| `WAIT_PICKUP` | 门店换车 | 门店 | 同车型同价或用户确认 | `WAIT_PICKUP` | 释放旧车档期并绑新车 |
| `WAIT_PICKUP` | 确认爽约 | 门店 | 取车时间 +2 小时且门店确认 | `BREACH` | 收首日租金 100%（最低 100），退余款 |
| `WAIT_PICKUP` | 爽约未确认超时 | 任务 | 门店未确认，之后再 2 小时 | `CANCELLED` | 全额退款，不扣违约金 |
| `IN_USE` | 还车 | 门店 | 还车验车签字 | `WAIT_SETTLE` | 车辆整备、生成结算单 |
| `WAIT_SETTLE` | 用户确认 | 用户 | 无未决争议、补缴已付 | `COMPLETED` | 进入押金退款流程 |
| `WAIT_SETTLE` | 用户发起争议 | 用户 | 填写类型和凭证 | `DISPUTED` | 暂缓押金退款 |
| `WAIT_SETTLE` | 48 小时未确认 | 任务 | 无争议、补缴已付 | `COMPLETED` | 自动确认、押金退款 |
| `WAIT_SETTLE` | 补缴支付成功 | 回调 | 金额一致 | `WAIT_SETTLE` | 更新结算单 |
| `DISPUTED` | 协商完成 | 店长 | 上传凭证 | `WAIT_SETTLE` | 更新费用、恢复确认入口 |
| `DISPUTED` | 驳回 | 店长 | 填写理由 | `WAIT_SETTLE` | 维持原结算 |
| `COMPLETED` | 违章押金到期 | 任务 | 无违章或已处理 | `COMPLETED` | 退违章押金 |
| `CANCELLED` / `BREACH` | — | — | 终态 | — | 仅归档 |

## 其他状态规则

- 支付单：`PENDING → SUCCESS / FAILED / CLOSED`；`SUCCESS → PARTIAL_REFUNDED / REFUNDED`。
- 押金单：`WAIT_PAY → HELD / CANCELLED`；`HELD → PARTIAL_DEDUCTED / REFUNDING`；`PARTIAL_DEDUCTED → REFUNDING`；`REFUNDING → REFUNDED / REFUND_FAILED`；`REFUND_FAILED → REFUNDING`（最多重试 5 次，之后人工处理）。
- 车辆物理状态：`AVAILABLE → RESERVED → RENTED → PREPARING → AVAILABLE`；`AVAILABLE ↔ MAINTENANCE` 按维保开始/结束；`DISABLED` 仅允许无未来订单时进入。
- 争议：`OPEN → NEGOTIATING → RESOLVED / REJECTED → CLOSED`；争议期间订单为 `DISPUTED`，押金不退款。
- 库存预占：下单创建 `CREATED`，支付成功 `PAID`，绑车 `BOUND`；释放时 `RELEASED`。SRS 未给出 `CONSUMED` 的触发条件，本状态仅记录枚举，不补写转换。
- 档期：`ACTIVE → RELEASED`；占用区间按 `[start_time, end_time)` 判断。

## 并发与审计守卫

- 状态更新使用 `UPDATE ... WHERE id=? AND status=? AND version=?`；影响行数为 0 时返回冲突（409）。
- 状态变更写操作日志，记录前后值、操作人和原因；状态变更与 outbox 事件同事务。
- 支付回调、超时任务等竞态由订单 CAS 决定唯一胜者；重复回调幂等返回成功。
- 具体状态变更若未列在 SRS 5 章，不在本草案中扩展。
