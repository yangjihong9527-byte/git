# 微信登录决策与 HTTP 403 映射实施计划

> 状态：2026-12-05 项目负责人确认实施范围；本轮契约同步与错误映射已完成，验证结果见执行记录。

**Goal:** 固化不自动合并账号、手机号可由多个微信账号复用、`50020` 返回 HTTP 403，并同步当前契约与 M1 实施指引。

**Architecture:** 账号仍按 `openid` 识别，手机号使用普通索引；微信风控通过独立业务码表达，全局异常处理器返回已确认的 HTTP 状态。微信客户端、绑定接口和迁移按 M1 任务另行实施。

**Tech Stack:** Spring Boot 3.3.13、JDK 17、JUnit 5、Maven。

**Spec:** [ADR-0015](../../adr/0015-d1-wechat-materials-landing.md)、[微信登录契约](../../contracts/wechat-login.md)，以及项目负责人本次批准的逐文件方案。

## 全局约束

- 保留既有未提交工作；密钥只由环境变量提供。
- 不自动合并与手机号是否唯一是独立决策；V1 明确允许手机号复用。
- 绑定和改绑须验证号码控制权；不得仅凭手机号访问、登录或找回另一个账号。
- 微信风控拒绝时不签发令牌、不自动重试；客服只能协助排查，不能绕过微信拦截。
- `V2` 尚未生成，按修订后的 DDL 一次生成；本次不执行迁移。
- 当前授权限于本计划，M1 整体实现仍按原计划的开工条件执行。

## Task 1：固化契约与同步执行指引

**Files:**

- Modify: `docs/adr/0015-d1-wechat-materials-landing.md`：记录批准、业务边界及 403 映射。
- Modify: `docs/adr/0011-m1-wechat-login.md`：标明部分决策由 ADR-0015 修订，保留历史。
- Modify: `docs/contracts/wechat-login.md`：关闭 W-10，拆开 W-3 待办，补绑定与风控边界。
- Modify: `docs/contracts/ddl-m1.md`：纠正手机号索引的决策理由。
- Modify: `docs/contracts/errors.md`：冻结 `50020` 的 403 映射，补充 `40903` 的缺手机号场景。
- Modify: `docs/contracts/wechat-login-fill-guide.md`：移除 V4、两类异常和唯一性互斥等过时指引。
- Modify: `docs/modules/M1.md`：同步状态、真实客户端实现条件及 V2 尚未生成的事实。
- Modify: `docs/superpowers/plans/2026-12-02-m1-auth-rbac-audit.md`：更新 M1-T1a/T1d 的约束与验收。

- [x] 完成上述修订，当前指引不再要求 V4 或禁止手机号列；ADR-0011 的历史内容明确标注已被修订。
- [x] 区分接口 schema 评审、客户端实现、真机联调、上线资料四个阶段。

## Task 2：错误映射与回归验证

**Files:**

- Modify: `backend/rc-server/src/test/java/com/yunchi/rc/GlobalExceptionHandlerTest.java`
- Modify: `backend/rc-server/src/main/java/com/yunchi/rc/web/GlobalExceptionHandler.java`

**Interfaces:** `handleBusinessException(BizException, HttpServletRequest)` 返回 `ResponseEntity<Result<Void>>`，风险拒绝响应保留 `code=50020`、业务消息及 traceId，HTTP 为 403。

- [x] 测试先将 `50020` 从兜底列表移入已确认映射列表，添加字面期望 `"50020, 403"`。
- [x] 执行定向测试，确认旧实现返回 HTTP 500 导致断言失败。
- [x] 在 `statusFor` 中将分支改为 `case 40300, 50020 -> HttpStatus.FORBIDDEN;`。
- [x] 重跑同一测试类，确认状态、业务码、消息、traceId 及其余异常路径通过。

验证命令（PowerShell，使用本项目既有工具链）：

```powershell
$taskIdea = 'D:\code-p\java\IntelliJ IDEA Community Edition 2023.2.1'
$env:JAVA_HOME = "$taskIdea\jbr"
& "$taskIdea\plugins\maven\lib\maven3\bin\mvn.cmd" -B -f backend/pom.xml '-Duser.timezone=UTC' '-Dtest=GlobalExceptionHandlerTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

## Task 3：复核与交付

- [x] 复核本轮 diff，并运行 `git diff --check`。
- [x] 记录定向测试结果与未覆盖项，交付当前工作区改动。

## 执行记录

- 环境：IntelliJ 内置 Maven 3.9.2 / JBR 17，测试 JVM 设置 `-Duser.timezone=UTC`；不加载 `.env`，不调用微信。
- RED：运行上方命令，22 项中 1 项失败、0 错误、0 跳过；失败为 `50020` 期望 HTTP 403、实际 HTTP 500。
- GREEN：加入映射后以相同参数重跑，附加 `-l backend/rc-server/target/wechat-decisions-test.log` 保存输出；22 项通过、0 失败、0 错误、0 跳过，Maven 返回 `BUILD SUCCESS`。
- 测试报告：`backend/rc-server/target/surefire-reports/com.yunchi.rc.GlobalExceptionHandlerTest.txt`。测试覆盖业务码、消息、traceId 保留及其余异常处理分支。
- 静态检查：`git diff --check` 通过；Git 提示既有换行转换（LF/CRLF），未报告空白错误。
- 环境提示：Maven 启动输出 `Access is denied.`，但完成编译并执行全部定向测试；测试上下文另提示缺少 Bean Validation provider。本轮未据此宣称 Bean Validation、全量集成测试或微信联调通过。
- 范围：本轮修改 11 个文件（含本计划），保留既有未提交改动；M1 微信客户端、手机号绑定、风控拒绝后令牌不签发等仍为后续实现与验收项，V2/V3 尚未生成。AppSecret 重置仍由负责人完成并确认。
