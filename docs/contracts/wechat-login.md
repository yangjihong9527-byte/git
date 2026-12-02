# D1 微信登录契约与资料清单（草案）

**状态**：内部契约已批准（2026-12-02，ADR-0011）；**外部资料未到位，D1 未关闭**。仍不实现外部调用、不扩写 `/api/user/auth/login` schema。
**依据**：SRS V2.1 §9.2、§10.3；M1 规格 D1、D3、D12；[`ddl-m1.md`](ddl-m1.md)、[ADR-0011](../adr/0011-m1-wechat-login.md)。
**用途**：资料到位并经评审后，据此补 OpenAPI schema、实现 `WeChatAuthClient` 与登录流程。

## 一、必须由外部提供的资料

| 编号 | 资料 | 用途 | 责任方 | 状态 |
| --- | --- | --- | --- | --- |
| W-1 | 小程序 AppID、AppSecret（测试/生产两套）及保管人 | 调用 `auth.code2Session`；生产密钥只走环境变量 | 业务/小程序负责人 | 待提供 |
| W-2 | 微信官方 `auth.code2Session` 文档版本、请求参数与响应字段 | 确认 `openid`/`session_key`/`unionid` 的返回条件 | 小程序负责人 | 待提供 |
| W-3 | 小程序是否已绑定微信开放平台、是否稳定返回 `unionid` | 决定是否建 `unionid` 列；V1 默认不用 | 业务 | 待确认 |
| W-4 | V1 是否要求“首次登录绑定手机号”，以及 `getPhoneNumber` 的资质、额度与接口版本 | 决定用户表是否加手机号、登录响应是否含 `mustBindPhone` | 产品 | 待确认 |
| W-5 | 小程序类目、主体资质、服务器 request 合法域名白名单 | 保证生产环境可调用微信接口 | 小程序负责人 | 待提供 |
| W-6 | 微信侧错误码与频控说明（尤其 40029、40163、45011、-1） | 错误映射与告警 | 小程序负责人 | 待提供 |
| W-7 | 可用的测试号/体验版与测试 code 获取方式 | 联调与 fake 校准 | 小程序负责人 | 待提供 |
| W-8 | 隐私政策、用户授权文案、PIPL 同意项 | 登录页与合规 | 产品/法务 | 待提供 |
| W-9 | 生产网络出口/代理要求 | 3 秒超时与重试策略 | 运维 | 待确认 |
| W-10 | 账号合并政策确认：V1 不自动合并 | 避免同手机号/unionid 合并歧义 | 产品 | 待确认 |

> W-1、W-2、W-6 未到位前，D1 不能关闭；W-4 未确认前，用户表不新增手机号列。

## 二、已可先定的内部契约

### 2.1 客户端接口

```java
public interface WeChatAuthClient {
    WeChatSession exchangeCode(String jsCode);
}

public record WeChatSession(String openid, String unionid, String sessionKey) {
}
```

- `exchangeCode` 只在服务端调用微信；`sessionKey` 不返回客户端、不写日志、不落库（除非 W-4 确认需要解密手机号）。
- 失败用两类异常表达，避免在业务层判断微信 `errcode`：
  - `WeChatCodeInvalidException` → 对外 `40100`
  - `WeChatUpstreamException` → 对外 `50000`
- 生产实现用 Spring 的 `RestClient`（Boot 3.3 已有，不新增依赖）；测试用 `FakeWeChatAuthClient`。

### 2.2 调用约束

| 项 | 约定 |
| --- | --- |
| 地址 | `GET https://api.weixin.qq.com/sns/jscode2session` |
| 参数 | `appid`、`secret`、`js_code`、`grant_type=authorization_code` |
| 超时 | 总预算 3 秒；连接与读取分别设置，不得无限等待 |
| 重试 | 默认不重试；网络类失败是否重试 1 次待 W-9 确认 |
| 日志 | 记录 `traceId`、耗时、微信 `errcode`；不记录 `secret`、`session_key`、完整 code |
| 密钥 | `RC_WECHAT_APPID`、`RC_WECHAT_SECRET`，只从环境变量读取；缺失时生产启动失败，测试用 fake |

### 2.3 错误映射

| 场景 | 微信 errcode | 对外业务码 | 说明 |
| --- | --- | --- | --- |
| 请求缺 code 或格式错 | — | `40001` | 参数校验，不调用微信 |
| code 无效、过期、已使用 | `40029`、`40163` | `40100` | 统一提示“登录已失效”，不区分原因 |
| 微信频控/系统繁忙 | `45011`、`-1`、`45009` | `50000` | 记录 errcode 并告警，不向用户暴露上游文案 |
| HTTP 超时、非 2xx、响应非 JSON、缺 `openid` | — | `50000` | 视为上游故障 |
| 用户已禁用 | — | `40100` | 不提示“已禁用”，避免账号枚举 |

> D12 的登录失败锁定在我们这一侧计数，返回 `42900`；不要与微信频控混用。

### 2.4 登录与建号规则

1. 小程序 `wx.login` 取得一次性 code，`POST /api/user/auth/login` 提交 `{ "code": "..." }`。
2. 服务端调用 `exchangeCode`，取得 `openid`。
3. 按 `openid` 查询 `user`；存在则校验 `status`，更新 `last_login_at`。
4. 不存在则在单事务内插入：`openid`、`status='ENABLED'`、`token_version=0`；唯一键冲突时重新查询，按已存在处理。
5. 不按手机号、`unionid`、昵称自动合并账号；`unionid` 在 W-3 确认前不落库。
6. 禁用用户登录返回 `40100`；已签发令牌按 D3 即时失效。
7. 令牌签发、刷新与撤销按 D2/D3/D11，不在本契约展开。

### 2.5 请求/响应提议（未冻结）

请求：

```json
{ "code": "081abc..." }
```

响应 `data`（字段名待评审，`expiresIn` 等按 D2 最终定）：

```json
{
  "accessToken": "...",
  "refreshToken": "...",
  "expiresIn": 7200,
  "mustBindPhone": false
}
```

- `mustBindPhone` 只在 W-4 确认需要手机号绑定时返回；否则删除。
- 不在响应中返回 `openid`、`session_key`、微信 `errcode`/`errmsg`。
- OpenAPI 在 D1 评审通过前保持 `pending-schema`。

## 三、测试 fake

| code 输入 | 行为 |
| --- | --- |
| `ok:<openid>` | 返回固定 `openid`，可选固定 `unionid`/`sessionKey` |
| `invalid` | 抛 `WeChatCodeInvalidException` → `40100` |
| `expired` | 抛 `WeChatCodeInvalidException` → `40100` |
| `upstream-error` | 抛 `WeChatUpstreamException` → `50000` |
| 其他 | 抛 `WeChatUpstreamException`，防止测试误用真实网络 |

- fake 只在测试 profile 注册；生产 profile 缺密钥直接启动失败。
- 契约测试覆盖：成功、无效 code、过期 code、上游故障、禁用用户、首次建号、并发首次建号、重复登录不重复建号。

## 四、D1 关闭条件

- [ ] W-1、W-2、W-6 到位，`openid`/`unionid`/错误码与官方文档一致。
- [ ] W-4 确认手机号绑定是否进入 V1；据此决定是否新增用户列与 OpenAPI 字段。
- [ ] W-10 确认不自动合并账号。
- [ ] 请求/响应 schema 评审通过并写入 OpenAPI。
- [ ] `WeChatAuthClient` 与 fake 的接口评审通过。
- [ ] 3 秒超时、错误映射、首次建号事务与禁用规则有测试用例。
