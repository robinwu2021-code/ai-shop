# 02 API 层 · 服务端端点

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 端点 2688 个（交易域 2095 个）；Pocket 在用 308 个；Pocket 调了但服务端找不到 46 个（见 [页面层](../01-页面/README.md)）。

| 端 \ 行业 | 零售 | 美业 | 餐饮 | 合计 |
|---|---:|---:|---:|---:|
| B端 | 945 | 63 | 261 | 1269 |
| 运营端 | 587 | 0 | 5 | 592 |
| C端 | 156 | 16 | 36 | 208 |
| 内部 | 176 | 42 | 336 | 554 |
| 其他 | 57 | 7 | 1 | 65 |

**Pocket 在用端点按端**：B端 307；其他 1

**Pocket 调用点最多的端点**（同一端点被多处调用，优先看是否可合并或缓存）

| 端点 | 调用点 | 调用方 |
|---|---:|---|
| `GET /biz/invoice-setup/profile` | 8 | invoice.addRange invoice.channels invoice.createApplication invoice.devSwitchProvider invoice.overview invoice.profile i |
| `GET /biz/invoice-channel-accounts` | 4 | invoice.accountOf invoice.channelAccounts invoice.channels invoice.overview |
| `GET /biz/member-tags` | 4 | members.tagNames members.tags promos.pushAudience promos.tags |
| `GET /biz/store/context` | 4 | auth.identifier mall.opening mall.storeContext store.context |
| `POST /biz/x/food/batch/list` | 4 | dine.batches dine.floor dine.page dine.tables |
| `GET /biz/inventory/balances` | 3 | catalog.balances catalog.fetchCatalog inventory.availableItems |
| `GET /biz/invoice-channel-routes` | 3 | invoice.channelRoutes invoice.overview invoice.route |
| `PUT /biz/invoice-setup/profile` | 3 | invoice.devSwitchProvider invoice.ensureProfile invoice.reverifyAccount |
| `GET /biz/invoice-setup/ranges` | 3 | invoice.channels invoice.overview invoice.storeRanges |
| `POST /biz/invoices` | 3 | backend.issue invoice.issue invoice.reopen |
| `POST /biz/member-segments` | 3 | members.rename members.save promos.saveNotOpened |
| `POST /biz/members/tags/batch` | 3 | members.batchTag promos.tagOrdered |
| `GET /biz/my-spec-dims` | 3 | catalog.fetchCatalog catalog.specs goods.saveSpecs |
| `POST /biz/number/segment/allocate` | 3 | backend.allocate backend.importOrder backend.record |
| `GET /biz/payment/offline-records` | 3 | orders.cashStatus orders.get sale.cancelIfNoRecord |

明细：[api.tsv](api.tsv)。
