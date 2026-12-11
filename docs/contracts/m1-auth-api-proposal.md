# M1 登录、刷新、登出 API schema 提议

**状态**：已冻结（2026-12-08，ADR-0017）；OpenAPI 已同步。
**依据**：SRS V2.1 §9.1–9.2、M1-D1/D2/D3/D11、ADR-0011/0015/0016/0017、`wechat-login.md`、`openapi.yaml`。

## 路径与请求

| 路径 | 请求 JSON | 认证 |
| --- | --- | --- |
| `POST /api/user/auth/login` | `{ "code": "微信一次性 code" }` | 无 |
| `POST /api/store/auth/login` | `{ "username": "账号", "password": "密码" }` | 无 |
| `POST /api/admin/auth/login` | 同门店登录 | 无 |
| `POST /api/{user,store,admin}/auth/refresh` | `{ "refreshToken": "不透明令牌" }` | 无；以刷新令牌识别身份并核验入口 |
| `POST /api/{user,store,admin}/auth/logout` | 无请求体 | Bearer 访问令牌；撤销该身份所有会话 |

以上请求均使用 `Content-Type: application/json`（无请求体的登出除外）。按 SRS §9.1，所有认证 POST 均带 `X-Request-Id`。本提议只要求携带该头用于追踪；登录与刷新不会因为相同请求 ID 自动重放先前结果。员工/角色写接口的幂等语义仍按 ADR-0013。

## 成功响应

使用统一 `Result{code,msg,data,traceId,timestamp}` 包装，HTTP 200、`code=200`。

- 用户登录/刷新：`data={"accessToken":"...","refreshToken":"...","expiresIn":7200}`。
- 门店/后台登录/刷新：上述三个字段加 `"mustChangePassword":true|false`。
- 登出：`data=null`。

刷新令牌每次成功使用后立即旋转，旧值不可再使用。用户登录不返回 `mustBindPhone`、`openid`、`session_key`；员工响应不返回密码哈希或角色权限。所有令牌仅在响应体中传递，不放 URL 或日志。

## 失败与撤销

| 情形 | HTTP / 业务码 |
| --- | --- |
| 缺失/非法请求字段或缺 `X-Request-Id` | 400 / `40001` |
| code 无效、账号或密码错误、禁用、令牌无效/过期/撤销、入口不匹配 | 401 / `40100` |
| 首个管理员未改密而调用其他受限接口 | 403 / `40300` |
| 微信高风险用户拦截 | 403 / `50020` |
| Redis 不可用或微信上游故障 | 500 / `50000` |

登出递增身份的 `token_version` 并撤销其所有刷新令牌，因此同一身份的所有访问令牌即时失效。再次登出已撤销的访问令牌返回 401；刷新令牌重放返回 401。禁用和改密同样递增 `token_version` 并撤销刷新令牌。

## 待评审点

1. 所有认证 POST 均要求 `X-Request-Id`，但同一请求 ID 不保证重放结果；刷新/登出重试使用令牌状态判定，可能返回 401。
2. 登出是该身份的全部会话登出，无请求体；这与当前 M1-D3 的 `token_version` 整体递增方式一致。
3. 用户与员工认证操作已从 `pending-schema` 转为 `frozen`；登录成功可据此实现。
