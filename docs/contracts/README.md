# V1 契约目录

本目录以 SRS V2.1 为业务依据。当前状态为**草案**：路径、方法、通用响应结构、状态取值及错误码按 SRS 整理；SRS 未给出请求/响应字段的接口均标为 `pending-schema`，不得据此直接实现。

| 文件 | 内容 | 状态 |
| --- | --- | --- |
| `openapi.yaml` | SRS 接口清单、明确的示例 schema、通用响应及待补标记 | 部分冻结：认证会话、员工/角色已冻结；多数接口 schema 待补 |
| `state.md` | SRS 已定义的状态取值、转换和守卫 | 按 SRS 汇总；未定义转换不推断 |
| `errors.md` | SRS 错误码与 HTTP 映射 | 错误码已汇总；标 `*` 的 HTTP 映射待确认 |
| `ddl-v1-baseline.md` | `store`、`sys_config` 基线表结构 | 已冻结（ADR-0005）；`V1__baseline.sql` 的唯一依据 |
| `ddl-m1.md` | M1 身份、RBAC 与审计七表结构 | 已冻结（ADR-0008）；2026-12-05 按 ADR-0015 修订 `user.phone` |
| `m1-rbac.md` | 权限码目录、角色映射、种子与首个管理员 | 已冻结（ADR-0010） |
| `wechat-login.md` | D1 微信登录契约、错误映射与外部资料清单 | 内部契约已批准（ADR-0011/0015）；登录/刷新 schema 已按 ADR-0017 冻结；W-3/W-5/W-7/W-8/W-9 待补，D1 未关闭 |
| `wechat-login-fill-guide.md` | W-1—W-10 的取数位置、填写格式、验收与回填模板 | 指引，非契约；只用于收集资料 |
| `audit.md` | M1 审计范围、事务、脱敏与 IP 规则 | 已冻结（ADR-0012） |
| `m1-admin-api.md` | 员工/角色接口、字段、分页与 `X-Request-Id` 幂等 | 已冻结（ADR-0013）；OpenAPI 已同步 |
| `m1-auth-runtime.md` | 登录防爆破阈值与 metrics 内网边界 | 已冻结（ADR-0014） |
| `m1-auth-api-proposal.md` | 登录、刷新与登出 API 契约 | 已冻结（ADR-0017），OpenAPI 已同步 |
| `m1-password-api-proposal.md` | 员工首登改密与日常改密契约 | 已冻结（ADR-0018），OpenAPI 已同步 |

## OpenAPI 文档

- `openapi.yaml` 是完整接口清单草案和契约维护来源，覆盖 SRS 已列出的接口；它不代表这些接口都已实现。
- `/v3/api-docs` 由 SpringDoc 根据当前 Spring MVC 实现生成，只描述运行中的接口。两份文档范围不同，不要求路径集合相同。
- 自动校验从 SRS 9.2 接口表核对契约中的路径与方法，并检查每个操作的 `operationId`、响应定义和 `x-contract-status`。`pending-schema`、`partial-schema` 仍允许保留，校验不会推导或补造接口字段。
- 补齐请求/响应 schema 并经负责人评审前，整份契约保持草案状态。

## 冻结规则

- 在请求/响应 schema、路径参数格式及分页字段补齐并由业务/技术负责人评审前，不得将整份 OpenAPI 标记为冻结。
- 新增/删除字段、改类型、改错误码按 ADR + 评审流程处理。
- OpenAPI diff 进 CI：删除/改类型失败；生成客户端前必须确认接口状态为已冻结。
- 状态只由所属模块的 StateMachine 修改；不得在业务代码中自造状态或转换。
