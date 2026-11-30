# scripts

**状态**：待建（M0）。

计划：

| 脚本 | 用途 |
| --- | --- |
| `dev-up.sh` | `docker compose up -d` 起 MySQL/Redis |
| `seed-reset.sh` | 重建测试库 + 种子数据 |
| `smoke.sh` | 健康检查 + 一条下单链路冒烟 |
| `openapi-check.sh` | 契约 diff / 校验 |

约定：脚本可重复执行；不写死密钥；不依赖本机已有数据。
