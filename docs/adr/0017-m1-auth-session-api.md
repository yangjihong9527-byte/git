# ADR-0017 M1 登录与会话 API

**状态**：已接受（2026-12-08，项目负责人确认 API 提议）

## 决策

- 三类登录使用请求体：用户 `{code}`，门店/后台员工 `{username,password}`。所有登录、刷新、登出请求均要求 `X-Request-Id`。登录和刷新不按请求 ID 保存/重放响应。
- 登录/刷新成功返回统一 Result，数据含 `accessToken`、`refreshToken`、`expiresIn=7200`；员工额外含 `mustChangePassword`。用户不返回 `mustBindPhone`、openid 或微信 session key。
- 刷新请求体只含不透明 `refreshToken`。每次成功使用后令牌立即旋转，旧值不可重放；无效、过期、重放或入口不符统一返回 HTTP 401 / `40100`。
- 登出使用 Bearer 访问令牌、无请求体，撤销该身份所有会话：递增 `token_version` 并使所有刷新令牌失效。撤销后的访问令牌返回 HTTP 401 / `40100`。
- 员工或用户禁用、员工角色变更/改密时同样递增 `token_version`，令牌版本缓存显式失效。

## 影响

- 登录、刷新、登出 schema 已同步到 `docs/contracts/openapi.yaml`。员工密码管理接口、微信手机号绑定接口仍须单独评审。
- 请求 ID 用于追踪，不提供认证请求的幂等重放；客户端遇到网络结果不明时须重新登录或使用当前仍有效的令牌状态恢复。
