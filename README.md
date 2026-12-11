# 云驰租车 · 项目工作区

**工作目录**：`G:\yjh9527\project\car\yunchi-rental`
**状态**：M0 已完成；M1 身份、RBAC、审计主体实现与审核修复已完成（P0/P1 代码与治理项已关闭，P2 保留）；下一步 M2 资产主数据与价格。
**原则**：所有开发文档、代码、脚本、迁移都放在本目录内；根目录不再放开发文件。

## 目录

```text
yunchi-rental/
├─ README.md
├─ docs/                  # 所有开发文档
│  ├─ README.md           # 文档索引与阅读顺序
│  ├─ 云驰租车服务平台-产品需求文档-v1.0.md
│  ├─ 审计报告-云驰租车PRD-v1.0-复审.md
│  ├─ 审计复核意见-云驰租车PRD-v1.0.md
│  ├─ 云驰租车-开发需求规格说明书-v2.1.md   # 内容版本 V2.1
│  ├─ 云驰租车-开发PRD-模块化-v1.0.md
│  ├─ VIBE-CODING.md
│  ├─ modules/            # M0—M9 模块卡
│  ├─ contracts/          # OpenAPI / 状态 / 错误码
│  └─ adr/                # 架构决策记录
├─ backend/               # Spring Boot 多模块（M0 底座 + M1 实现）
├─ web/                   # Vue3 门店 + 后台（待建）
├─ miniprogram/           # 微信小程序（待建）
└─ scripts/               # 本地开发脚本（待建）
```

## 先读什么

1. [docs/README.md](<docs/README.md>)：文档索引与阅读顺序。
2. [SRS](<docs/云驰租车-开发需求规格说明书-v2.1.md>)：业务规则、DDL、状态机、AC。
3. [开发 PRD](<docs/云驰租车-开发PRD-模块化-v1.0.md>)：M0—M9 模块卡与任务拆分。
4. [VIBE-CODING.md](<docs/VIBE-CODING.md>)：开发流程、Prompt 模板、护栏与评审。

## 开工顺序

- W1：M0 工程底座 + 契约冻结（OpenAPI / 状态 / 错误码 / Flyway）。
- W2 起：按 M1 → M2 → M3 → M4 → M5 → M6 → M7 → M9；M8 从 W6 起贯穿。
- 任何任务先读模块卡，再读 SRS 对应章节；一次 Prompt 只做一个任务。

## 约定

- 文档改动同步更新 `docs/README.md` 的版本记录。
- 代码目录建好后，模块包名与开发 PRD 第 3.4 节一致。
- 不把密钥、真实证件号、真实手机号写进代码/测试/Prompt。
- 所有 schema 变更走 Flyway；所有接口变更先改 `docs/contracts/openapi.yaml`。
