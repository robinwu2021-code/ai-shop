# ai-shop v2

本仓维护服务端、插件和三个 Web 工程。使用 Node.js 22 或更高版本，在根目录运行 `npm ci`。

| 工程 | 本地启动 | 用途 |
|---|---|---|
| ops-web | `npm run dev:p` | 运营后台 |
| checkout-h5 | `npm run dev:checkout` | 独立收银台 |
| site | `npm run dev:site` | 官网 |

运行 `npm run type-check` 做类型检查，`npm test` 执行各工作区测试，`npm run build:web` 构建三个站点。

消费者小程序、H5 和 iOS 离线资源由 [c-miniapp](https://codeup.aliyun.com/67221143cff8dd759318ddd9/p2027/c-miniapp) 维护。官网的 `/c/` 仍指向该仓库发布的 H5。商家 App 已从本仓移除。保留服务端商家和消费者接口，`docs/api/openapi-b.yaml` 与 `docs/api/openapi.yaml` 为契约快照。

[数据库表清单](docs/technical/reference/数据库表清单.md)按部署库归类，运行 `python3 scripts/table_inventory.py --check` 核对代码与文档。旧版代码和历史文档可在 `v2-bak` 查询。
