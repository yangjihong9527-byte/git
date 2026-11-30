# M0-T2 统一响应、异常与 traceId 设计

**状态**：已确认（2026-11-30）

**日期**：2026-11-30

**范围**：M0-T2；不包含 Flyway、持久层、API schema 补齐或其他 M0 任务。

## 目标

为后端建立统一响应体、业务异常和 HTTP 异常处理入口。响应字段严格沿用 SRS 9.1 与 `docs/contracts/openapi.yaml`：`code`、`msg`、`data`、`traceId`、`timestamp`。不增加业务码或字段。

## 方案

- `rc-common` 提供不可变 `Result<T>` 和携带既有业务码、消息的 `BizException`。
- `rc-server` 提供 Spring MVC `@RestControllerAdvice`，处理业务异常与未预期异常；未预期异常使用既有 `50000`，对外消息使用契约中的“系统异常”，详细异常仅写服务端日志并关联 traceId。
- `rc-server` 提供请求过滤器，在请求期间生成唯一 traceId、放入日志 MDC，并在请求结束时清理 MDC，避免线程复用造成串号。当前契约未定义客户端传入 traceId 的请求头，因此本任务由服务端生成，不读取未定义的请求头。
- 响应时间使用注入的 `Clock`，按已确认的 `Asia/Shanghai` 时区格式化为 `yyyy-MM-dd HH:mm:ss`；测试使用固定 Clock。
- 不引入额外 tracing、日志或序列化库。

## HTTP 状态映射

已明确的状态映射按契约处理：`40001` → HTTP 400；`40100` → 401；`40300` → 403；`409xx` → 409；`50000` → HTTP 500（负责人已确认）。`40400`、`42900`、`50010`、`50020`、`50030` 的 HTTP 映射仍待确认，不按错误码推测映射。若这些未确认码被抛出，统一按系统异常 `50000` / HTTP 500 返回，并在服务端记录未映射的原业务码。

## 依赖与文件范围

- 在 `rc-server/pom.xml` 增加 Spring Web 与 Spring Boot 测试依赖，以提供 MVC 异常处理和 MockMvc/JUnit 测试能力；不新增其他运行时依赖。
- 生产代码：`rc-common` 的 `Result`、`BizException`；`rc-server` 的全局异常处理器、traceId 过滤器。
- 测试代码：在 `rc-server` 覆盖响应结构/时间格式、业务异常映射、系统异常消息脱敏、traceId 生成与 MDC 清理。

## 验收

1. 先编写测试并观察其因实现缺失而失败，再逐项实现。
2. 成功响应包含五个必需字段，时间格式准确，traceId 非空。
3. 已确认映射的业务异常保持原业务码与消息，并返回契约规定的 HTTP 状态；未确认的业务码回退为通用系统异常。
4. 未预期异常返回业务码 `50000` 和通用消息，不向客户端暴露异常详情；traceId 可用于关联服务端日志。
5. 请求结束后 MDC 中的 traceId 被清除。
6. 执行 `mvn -f backend/pom.xml -Dtest=ResultTest,GlobalExceptionHandlerTest,TraceIdFilterTest test`，并执行 `mvn -f backend/pom.xml -DskipTests package`。

## 非目标与风险

- 不定义字段校验错误明细、错误响应 `data` 新结构、重试响应头或新业务码。
- 不接入 Micrometer Tracing；本任务的 traceId 仅作为请求关联标识，未来接入分布式链路追踪时可替换生成来源。
- `40400`、`42900`、`50010`、`50020`、`50030` 的状态映射仍待确认；实现不得据其码段推测 HTTP 状态。
