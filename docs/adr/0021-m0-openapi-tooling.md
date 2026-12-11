# ADR-0021 M0 OpenAPI 工具链依赖（springdoc / swagger-parser）

- 日期：2026-12-11（补记）
- 状态：已接受（项目负责人确认 P1-10 治理方案）
- 决策人：项目负责人

## 背景

M0-T6 要求 `/v3/api-docs` 可访问，M0-T8 要求契约检查进入 CI。实现中引入了两项依赖，但 ADR-0001/0009 未记录，依赖清单与许可证缺少可追溯记录：

- `org.springdoc:springdoc-openapi-starter-webmvc-api` 2.6.0
- `io.swagger.parser.v3:swagger-parser` 2.1.48（test scope）

两项均由提交 `3f105aa`（M0-T2/T6 阶段）引入，当前继续被 M0/M1 的运行时文档与契约测试使用。

## 决策

| 依赖 | 版本 | 作用 | Scope | 许可证 |
| --- | --- | --- | --- | --- |
| `springdoc-openapi-starter-webmvc-api` | 2.6.0 | 根据 Spring MVC 实际接口生成 `/v3/api-docs` | runtime | Apache License 2.0 |
| `swagger-parser` | 2.1.48 | 在测试中解析 `docs/contracts/openapi.yaml`，校验路径/方法/operationId/security 等 | test | Apache License 2.0 |

- 不引入 Swagger UI；`/v3/api-docs` 仅作为运行时接口视图，生产是否暴露由部署评审决定。
- `openapi.yaml` 仍是契约维护来源；SpringDoc 运行时文档不替代契约。
- 两项依赖版本固定在 `rc-server/pom.xml` 的属性中；升级须重新核对许可证与兼容性。
- test scope 的 `swagger-parser` 不进入运行时包。

## 备选方案

- **不引入 springdoc，只保留 openapi.yaml**：无法满足 M0-T6 的运行时 `/v3/api-docs` 验收；否决。
- **引入 Swagger UI**：当前前端不需要，增加静态资源与暴露面；否决。
- **手写 OpenAPI 解析器**：维护 YAML 解析、引用解析与错误处理成本高，且易偏离标准；否决。
- **引入 OpenAPI Generator**：当前只需解析校验，不生成客户端；过度设计；否决。

## 影响

- `rc-server` 运行时增加 springdoc 及其传递依赖；只暴露 `/v3/api-docs`，不新增业务 Controller。
- `swagger-parser` 仅测试使用，CI 执行契约校验；生产包不包含。
- 许可证与版本已从本地 Maven POM 核对：两者均为 Apache License 2.0。
- 后续升级须更新本 ADR，并重新执行 `OpenApiContractTest`/`OpenApiEndpointTest`。

## 回滚方式

移除 `springdoc-openapi-starter-webmvc-api` 与 `swagger-parser`，删除 `OpenApiConfig`、`OpenApiEndpointTest` 与 `OpenApiContractTest` 中依赖解析器的断言；`openapi.yaml` 保留为人工维护契约。回滚会失去运行时文档和自动契约校验，需在 M0/M1 验收中明确替代方案。

## 验证记录

- 2026-12-11：从本地 Maven 仓库读取 POM，确认 springdoc 2.6.0 与 swagger-parser 2.1.48 均为 Apache License 2.0。
- `OpenApiEndpointTest` 验证 `/v3/api-docs` 可访问；`OpenApiContractTest` 验证 SRS 路径/方法、operation 元数据与 `security: []` 白名单一致。
- 本次治理只补记录，不修改依赖版本或运行时代码。
