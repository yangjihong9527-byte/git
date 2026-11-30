# web

**状态**：待建（F1/F4/F5）。
**技术栈**：Vue3 + Vite + Element Plus + Pinia + Vue Router。
**范围**：一个 Web 应用同时承载门店工作台 + 运营后台，按角色渲染菜单和路由；不拆两套。

## 约定

- API client 从 `docs/contracts/openapi.yaml` 生成或按契约手写，页面不直接 fetch。
- 金额 `formatMoney`、时间 `formatDateTime`、状态字典统一。
- 页面必须有 loading / empty / error / disabled 四态。
- 权限用 `v-permission`；无权限不渲染按钮，但后端仍校验。
- 设计 token：颜色、间距、字号、圆角、阴影统一。

## 切片

- F4 门店：来单、看板、接单/拒单/换车、交车/还车、结算。
- F5 后台：资产/价格、订单、实名、押金/退款、审计、参数。

## 命令（建好后）

```bash
pnpm install
pnpm dev
pnpm lint && pnpm build && pnpm test
```
