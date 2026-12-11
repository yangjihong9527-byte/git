# M1 员工改密 API 提议

**状态**：已冻结（2026-12-08，ADR-0018）；OpenAPI 已同步并实现。
**依据**：M1-D9/D16、ADR-0010/0013/0017/0018、m1-rbac.md。

## 接口

PUT /api/{store,admin}/auth/password

- 请求头：Bearer 访问令牌、X-Request-Id。
- 请求体 JSON：oldPassword（当前密码）、newPassword（新密码）。
- 成功：HTTP 200，统一 Result，data=null。
- 失败：字段缺失、相同的新旧密码或规则不符返回 400 / 40001；旧密码错误、账号失效或员工版本已变更返回 401 / 40100。

## 密码规则

- 新密码至少 12 个 Unicode 字符（按 Unicode 码点计数）；最多 72 个 UTF-8 字节，bcrypt 输入不截断；M1 不增加复杂度规则，完整策略归 M9/D16。
- 新旧密码不能相同。
- bcrypt cost=12；服务端拒绝无法安全编码的输入，不截断密码。
- 不记录或审计密码明文、哈希。

## 撤销语义

- 改密后清除 must_change_password 并递增 token_version，撤销该员工 STORE/ADMIN 两个入口的所有访问和刷新令牌。
- 成功响应不返回新令牌；客户端用新密码重新登录。
- 首登改密前 Filter 只放行改密和登出；改密后旧 access token 即刻返回 401。
