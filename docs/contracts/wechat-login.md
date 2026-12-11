# D1 微信登录契约与资料清单（草案）

**状态**：内部契约已批准（2026-12-02，ADR-0011）；**W-1/W-2/W-4/W-6 已到位，W-10 已确认（2026-12-05，ADR-0015）**。W-3/W-5/W-7/W-8/W-9 按对应阶段补充；登录/刷新 schema 已按 ADR-0017 冻结，绑定接口仍为 `pending-schema`，D1 整体尚未关闭。
**依据**：SRS V2.1 §9.2、§10.3；M1 规格 D1、D3、D12；[`ddl-m1.md`](ddl-m1.md)、[ADR-0011](../adr/0011-m1-wechat-login.md)、[ADR-0015](../adr/0015-d1-wechat-materials-landing.md)。
**用途**：据此补 OpenAPI schema、实现 `WeChatAuthClient` 与登录流程。填写方法见 [`wechat-login-fill-guide.md`](wechat-login-fill-guide.md)。

## 一、外部资料状态

| 编号 | 资料 | 用途 | 责任方 | 状态 |
| --- | --- | --- | --- | --- |
| W-1 | 小程序 AppID、AppSecret 及保管人 | 调用 `auth.code2Session`；生产密钥只走环境变量 | 业务/小程序负责人 | **已到位**（正式 AppID `wx5b94c48e398836d3`；无测试号） |
| W-2 | 微信官方 `auth.code2Session` 文档版本、请求参数与响应字段 | 确认 `openid`/`session_key`/`unionid` 的返回条件 | 小程序负责人 | **已到位**（2026-12-05 取数） |
| W-3 | 小程序是否已绑定微信开放平台、是否稳定返回 `unionid` | 决定是否建 `unionid` 列；V1 默认不用 | 业务 | 待确认（已取默认：不建列） |
| W-4 | V1 是否要求"首次登录绑定手机号"，以及 `getPhoneNumber` 的资质、额度与接口版本 | 决定用户表是否加手机号、登录响应是否含 `mustBindPhone` | 产品 | **已确认：B 方案**（下单前绑定，登录不拦） |
| W-5 | 小程序类目、主体资质、服务器 request 合法域名白名单 | 保证生产环境可调用微信接口 | 小程序负责人 | 待提供 |
| W-6 | 微信侧错误码与频控说明 | 错误映射与告警 | 小程序负责人 | **已覆盖本接口**（官方 4 个码，见 2.3） |
| W-7 | 可用的测试号/体验版与测试 code 获取方式 | 联调与 fake 校准 | 小程序负责人 | 待提供 |
| W-8 | 隐私政策、用户授权文案、PIPL 同意项 | 登录页与合规 | 产品/法务 | 待提供 |
| W-9 | 生产网络出口/代理要求 | 3 秒超时与重试策略 | 运维 | 待确认（默认：连接失败重试 1 次，读超时不重试） |
| W-10 | 账号合并政策确认：V1 不自动合并 | 避免同手机号/unionid 合并歧义 | 产品 | **已确认**（2026-12-05，不自动合并；已独立确认手机号允许多账号复用） |

> 可按已确认契约实现客户端及本地测试；W-3 暂按 `unionid` 可空且不建列处理。W-5/W-7 在真机联调前补齐，W-8 在相关用户授权流程和上线前补齐，W-9 在部署网络验证时确认；若联调需要代理则提前补充。资料到位不等于接口 schema 已冻结，登录和绑定 API 实现前仍须完成对应 schema 评审。

### 1.1 已确认的官方事实（来源：W-2，取数 2026-12-05）

| 项 | 确认内容 |
| --- | --- |
| 地址 | `GET https://api.weixin.qq.com/sns/jscode2session` |
| 请求参数 | `appid`、`secret`、`js_code`、`grant_type`，四者均必填；`grant_type` 固定 `authorization_code` |
| 响应字段 | `openid`、`session_key`、`unionid`（可选）、`errcode`、`errmsg` |
| `unionid` 条件 | 官方原文："若当前小程序已绑定到微信开放平台帐号下会返回" |
| 失败形态 | HTTP 200 + 响应体 `errcode`/`errmsg`；成功示例同样带 `errcode:0` |
| 本接口官方错误码 | `-1` 系统繁忙、`40029` code 无效、`40226` 高风险用户登录拦截、`45011` 频率限制 |
| 不支持的调用方式 | 不支持云调用、不支持第三方平台调用 |

## 二、内部契约

### 2.1 客户端接口

```java
public interface WeChatAuthClient {
    WeChatSession exchangeCode(String jsCode);
}

public record WeChatSession(String openid, String unionid, String sessionKey) {
}
```

- `exchangeCode` 只在服务端调用微信；`sessionKey` 不返回客户端、不写日志、不落库。
- `unionid` 可为 `null`（W-3 未定），业务层不得据此判空失败。
- 失败用**三类**异常表达（`40226` 需要独立语义，见 ADR-0015），避免在业务层判断微信 `errcode`：
  - `WeChatCodeInvalidException` → 对外 `40100`（`40029`、`40163`）
  - `WeChatUserBlockedException` → 对外 `50020` / HTTP 403（`40226` 风控拦截）
  - `WeChatUpstreamException` → 对外 `50000`
- 生产实现用 Spring 的 `RestClient`（Boot 3.3 已有，不新增依赖）；测试用 `FakeWeChatAuthClient`。

### 2.2 调用约束

| 项 | 约定 |
| --- | --- |
| 地址 | `GET https://api.weixin.qq.com/sns/jscode2session` |
| 参数 | `appid`、`secret`、`js_code`、`grant_type=authorization_code` |
| 成败判定 | `errcode` 缺失或为 `0`，且 `openid` 非空 → 成功；否则按错误处理。**不得只看 HTTP 状态码** |
| 超时 | 总预算 3 秒；连接与读取分别设置，不得无限等待 |
| 重试 | 连接阶段失败（未发出）重试 1 次，仍计入 3 秒总预算；读超时/已发出不重试（code 一次性，重试会得到 `40163` 并误报为"登录已失效"） |
| 日志 | 记录 `traceId`、耗时、微信 `errcode`；不记录 `secret`、`session_key`、完整 code |
| 密钥 | `RC_WECHAT_APPID`、`RC_WECHAT_SECRET`，只从环境变量读取；缺失时生产启动失败，测试用 fake |

### 2.3 错误映射

| 场景 | 微信 errcode | 对外业务码 | 说明 |
| --- | --- | --- | --- |
| 请求缺 code 或格式错 | — | `40001` | 参数校验，不调用微信 |
| code 无效 | `40029` | `40100` | 提示"登录已失效"，不区分原因 |
| code 已使用/过期 | `40163` | `40100` | **非本接口官方列表**，来源为通用错误码与实测；保留兜底 |
| 高风险用户登录拦截 | `40226` | `50020` | HTTP 403；不重试、不签发令牌、不暴露微信文案；提示联系客服；单独告警 |
| 频控/系统繁忙 | `45011`、`45009`、`-1` | `50000` | `45011`、`-1` 为官方；`45009` 非官方，兜底。记录 errcode 并告警 |
| HTTP 超时、非 2xx、响应非 JSON、缺 `openid` | — | `50000` | 视为上游故障 |
| 未识别 errcode | 其他 | `50000` | 原样记录 errcode/errmsg（脱敏后），不猜语义 |
| 用户已禁用 | — | `40100` | 不提示"已禁用"，避免账号枚举 |

> D12 的登录失败锁定在我们这一侧计数，返回 `42900`；不要与微信频控混用。
> `50020` 的 HTTP 403 已经项目负责人确认，见 `errors.md`。客服只能协助排查和引导，不能承诺解除微信侧拦截，也不能绕过拦截签发令牌。
> `40013`（AppID 无效）、`40125`（AppSecret 无效）不属于本接口错误码，不进映射表；它们是配置错误，表现为"全员登录失败"，由运维排查，见 ADR-0015。

### 2.4 登录与建号规则

1. 小程序 `wx.login` 取得一次性 code，`POST /api/user/auth/login` 提交 `{ "code": "..." }`。
2. 服务端调用 `exchangeCode`，取得 `openid`。
3. 按 `openid` 查询 `user`；存在则校验 `status`，更新 `last_login_at`。
4. 不存在则在单事务内插入：`openid`、`status='ENABLED'`、`token_version=0`、`phone` 为 `NULL`；唯一键冲突时重新查询，按已存在处理。
5. W-10 已确认：不按手机号、`unionid`、昵称自动合并账号；订单、实名及资金记录保持各自账号归属，`unionid` 在 W-3 确认前不落库。
6. 禁用用户登录返回 `40100`；已签发令牌按 D3 即时失效。
7. 微信返回 `40226` 时终止本次登录，不签发令牌；不允许通过人工操作绕过拦截。
8. 令牌签发、刷新与撤销按 D2/D3/D11，不在本契约展开。

### 2.5 手机号绑定时机（W-4 = B）

- **登录不要求手机号**，登录响应不含 `mustBindPhone`。
- 下单、提交实名、提交驾照这三类写操作前校验 `user.phone` 非空；缺失返回 `40903`（复用"引导认证"语义，前端文案为"完善手机号"）。
- 绑定入口为 SRS 已列的 `POST /api/user/auth/phone`，其 schema 仍为 `pending-schema`，须在该接口实现前评审冻结，届时明确号码验证方式及凭证字段。
- 项目负责人已独立确认：一个手机号可绑定多个微信账号，故 `user.phone` **不建唯一键**，只有普通索引 `idx_phone`。不自动合并与是否唯一并不互斥；V1 明确选择允许复用。
- 绑定、改绑均须在服务端验证当前用户对号码的控制权，不能只接受客户端自报的手机号；改绑允许，写操作记审计。
- 手机号用于联系和业务前置校验，不得仅凭相同手机号登录、找回另一个账号或访问其订单、实名及资金数据。
- 同一实名能否关联多个账号由实名和风控规则另行确定，不能从手机号允许复用推导。

### 2.6 请求/响应提议（未冻结）

请求：

```json
{ "code": "081abc..." }
```

响应 `data`（字段名待评审，`expiresIn` 等按 D2 最终定）：

```json
{
  "accessToken": "...",
  "refreshToken": "...",
  "expiresIn": 7200
}
```

- 不返回 `mustBindPhone`（W-4 已定 B）；不返回 `openid`、`session_key`、微信 `errcode`/`errmsg`。
- OpenAPI 登录/刷新 schema 已按 ADR-0017 冻结；`/api/user/auth/phone` 绑定接口仍在 D1 评审前保持 `pending-schema`。

## 三、测试 fake

| code 输入 | 行为 |
| --- | --- |
| `ok:<openid>` | 返回固定 `openid`，可选固定 `unionid`/`sessionKey` |
| `ok-nounionid:<openid>` | 返回 `unionid=null`，覆盖未绑定开放平台的路径 |
| `invalid` | 抛 `WeChatCodeInvalidException` → `40100`（`40029`） |
| `expired` | 抛 `WeChatCodeInvalidException` → `40100`（`40163`） |
| `blocked` | 抛 `WeChatUserBlockedException` → `50020` / HTTP 403（`40226`），登录编排不签发令牌 |
| `upstream-error` | 抛 `WeChatUpstreamException` → `50000` |
| 其他 | 抛 `WeChatUpstreamException`，防止测试误用真实网络 |

- fake 只在测试 profile 注册；生产 profile 缺密钥直接启动失败。
- 契约测试覆盖：成功、无效 code、已用 code、风控拦截、上游故障、禁用用户、首次建号、并发首次建号、重复登录不重复建号、`unionid=null` 不失败。

## 四、D1 关闭条件

- [x] W-1、W-2 到位，`openid`/`unionid`/错误码与官方文档一致（2026-12-05）。
- [x] W-4 确认：手机号按下单前绑定（B），登录链路不依赖手机号能力。
- [x] W-6 覆盖本接口四个官方错误码。
- [x] W-10 已于 2026-12-05 确认不自动合并；手机号允许多账号复用作为独立决定记录。
- [ ] W-3 确认 `unionid` 是否建列（当前默认不建列、可空，不阻塞客户端开发）。
- [x] 登录/刷新请求/响应 schema 已按 ADR-0017 冻结并写入 OpenAPI；手机号绑定 schema 仍待评审。
- [x] `WeChatAuthClient`、三类异常与 fake 已实现并通过代码复核。
- [x] 3 秒超时、错误映射（含 `40226`）、首次建号事务与禁用规则已有测试用例。
- [ ] 真机联调通过（依赖 W-5 域名白名单、W-7 测试 code）。
- [ ] 尽快重置已泄露的 AppSecret；联调和部署使用新环境变量凭据，重置完成情况由负责人确认（见 ADR-0015）。
