# ADR-0018 M1 员工改密 API

**状态**：已接受（2026-12-08，项目负责人确认改密 API 提议）

## 决策

- 员工改密路径为 `PUT /api/{store,admin}/auth/password`；Bearer 认证并要求 `X-Request-Id`。
- 请求含 `oldPassword`、`newPassword`。新密码至少 12 个字符；不增加 M1 复杂度规则，bcrypt cost=12。无法在 72 UTF-8 字节内编码的新密码返回 `40001`，不截断。
- 改密成功清除 `must_change_password`，递增员工 `token_version` 并清除 STORE/ADMIN 两入口缓存；所有旧访问和刷新令牌失效。响应不签发新令牌，客户端用新密码重新登录。
- 旧密码错误、身份无效或 tokenVersion 并发冲突返回 `40100`；字段或密码规则错误返回 `40001`。
- 首登改密前 Filter 仅放行改密与登出；改密后旧访问令牌即时失效。

## 影响

- OpenAPI 已冻结同步该操作；改密不记录密码明文或哈希。
- 完整密码复杂度、重置与找回策略仍归 M9/D16。
