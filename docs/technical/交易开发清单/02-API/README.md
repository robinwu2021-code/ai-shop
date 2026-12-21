# 02 API 层 · 服务端端点

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 端点 2691 个（交易域 2040 个）；Pocket 在用 216 个；Pocket 调了但服务端找不到 21 个（见 [页面层](../01-页面/README.md)）。

| 端 \ 行业 | 零售 | 美业 | 餐饮 | 合计 |
|---|---:|---:|---:|---:|
| B端 | 985 | 49 | 231 | 1265 |
| 运营端 | 601 | 0 | 3 | 604 |
| C端 | 171 | 14 | 29 | 214 |
| 内部 | 199 | 48 | 311 | 558 |
| 其他 | 49 | 0 | 1 | 50 |

**Pocket 在用端点按端**：B端 215；其他 1

**Pocket 调用点最多的端点**（同一端点被多处调用，优先看是否可合并或缓存）

| 端点 | 调用点 | 调用方 |
|---|---:|---|
| `GET /biz/invoice-setup/profile` | 8 | invoice.addRange invoice.channels invoice.createApplication invoice.devSwitchProvider invoice.overview invoice.profile i |
| `GET /biz/invoice-channel-accounts` | 4 | invoice.accountOf invoice.channelAccounts invoice.channels invoice.overview |
| `GET /biz/store/context` | 4 | auth.identifier mall.opening mall.storeContext store.context |
| `GET /biz/inventory/balances` | 3 | catalog.balances catalog.fetchCatalog inventory.availableItems |
| `GET /biz/invoice-channel-routes` | 3 | invoice.channelRoutes invoice.overview invoice.route |
| `PUT /biz/invoice-setup/profile` | 3 | invoice.devSwitchProvider invoice.ensureProfile invoice.reverifyAccount |
| `GET /biz/invoice-setup/ranges` | 3 | invoice.channels invoice.overview invoice.storeRanges |
| `POST /biz/invoices` | 3 | backend.issue invoice.issue invoice.reopen |
| `GET /biz/member-tags` | 3 | members.tagNames members.tags promos.pushAudience |
| `GET /biz/members` | 3 | beauty.findCustomer members.findByPhone members.list |
| `POST /biz/members` | 3 | backend.createMember beauty.joinMember members.create |
| `GET /biz/my-spec-dims` | 3 | catalog.fetchCatalog catalog.specs goods.saveSpecs |
| `POST /biz/number/segment/allocate` | 3 | backend.allocate backend.importOrder backend.record |
| `GET /biz/payment/offline-records` | 3 | orders.cashStatus orders.get sale.cancelIfNoRecord |
| `POST /biz/pickup/verify` | 3 | orders.pickup promos.pickup staff.PickupVerification |

明细：[api.tsv](api.tsv)。
