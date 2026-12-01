# M0-T6 SpringDoc 与契约校验设计

**状态：** 方案已由负责人确认；实现细节待评审
**任务：** M0-T6
**日期：** 2026-12-01

## 目标

让当前已实现的 Spring MVC 接口可从 `/v3/api-docs` 获取运行时 OpenAPI 文档；为仓库中的 `docs/contracts/openapi.yaml` 建立自动校验，防止已列出的路径、方法和操作结构意外缺失。契约中 `pending-schema`、`partial-schema` 的内容继续保持待补状态。

## 已确认的边界

- SpringDoc 运行时文档只反映当前实际实现的接口。
- `docs/contracts/openapi.yaml` 是完整接口清单草案及契约维护来源，不要求当前运行时文档包含尚未实现的全部接口。
- 不为满足文档输出而添加业务 Controller，也不从数据库字段或 Java 实现推导未定义的接口 schema。
- `docs/contracts/errors.md` 中尚未确认的 HTTP 映射保持原样。
- M0-T4 的 Docker/MySQL 阻塞独立跟进，不影响本任务的契约校验。

## 方案选择

1. **运行时文档与静态契约分开维护（选定）**：SpringDoc 生成实际接口文档；仓库中的 OpenAPI 草案由测试单独校验。职责清楚，不会把未实现 API 展示为运行能力。
2. **把全部静态契约伪装成运行时接口**：会让文档误示未实现接口，拒绝。
3. **为全部草案操作创建 Controller**：超出 M0 范围，并违反未定义 schema 不得实现的约束，拒绝。

## 组件与依赖

- `springdoc-openapi-starter-webmvc-api`：提供 `/v3/api-docs`，不引入 Swagger UI 页面。SpringDoc 官方兼容表将 Spring Boot 3.3.x 对应到 SpringDoc 2.6.x，建议使用 2.6.0。
- `swagger-parser`（仅测试范围）：解析 OpenAPI YAML 并报告结构错误；建议版本 2.1.48。其官方项目说明支持 JSON/YAML 输入并返回解析验证结果。
- 增加 OpenAPI 元数据配置，仅设置标题、版本和说明；不声明不存在的端点。

## 契约校验

- 解析 `docs/contracts/openapi.yaml`，解析错误或 OpenAPI 结构错误使校验失败。
- 从 SRS 9.2 的接口表读取方法和路径；将 `GET/POST/PUT` 拆为多个操作，并将 `CRUD` 展开为 GET、POST、PUT、DELETE；与 YAML 中的路径/方法集合对比。
- 每个操作必须包含唯一 `operationId`、非空 `responses` 和有效的 `x-contract-status`；当前允许值为 `pending-schema`、`partial-schema`。
- 对于待补 schema，只验证其明确写出的部分；不要求补充请求体、响应字段或必填性。

## 测试与验收

- Spring MVC 测试请求 `/v3/api-docs`，断言 HTTP 200、OpenAPI 版本和元数据存在；测试不依赖本机 MySQL/Redis。
- 契约测试验证 YAML 可解析、SRS 路径/方法集合完整、操作标识唯一且响应定义存在，同时允许待补 schema。
- Maven 目标测试和完整 `test` 通过后，再更新 M0-T6 状态与验收记录；测试失败不将任务标为完成。

## 影响与限制

- 本任务需要新增 SpringDoc 运行时依赖及 Swagger Parser 测试依赖；开工前应在实施方案中列明版本、用途和受影响文件。
- `/v3/api-docs` 当前只包含已实现接口；完整草案继续由仓库内的 `openapi.yaml` 承载。
- SRS 路径/方法表是契约覆盖校验的依据。SRS 对 CRUD 的定义目前由四种标准方法展开，若负责人后续另作决策，测试映射与 OpenAPI 必须同步更新。
- 按当前交接要求保留所有改动，不提交、不清理或覆盖其他未提交文件。
