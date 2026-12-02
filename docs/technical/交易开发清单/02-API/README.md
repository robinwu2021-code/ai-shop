# 02 API 层 · 服务端端点

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 端点 3274 个（交易域 2370 个）；Pocket 在用 195 个；Pocket 调了但服务端找不到 10 个（见 [页面层](../01-页面/README.md)）。

| 端 \ 行业 | 零售 | 美业 | 餐饮 | 合计 |
|---|---:|---:|---:|---:|
| B端 | 989 | 43 | 242 | 1274 |
| 运营端 | 709 | 0 | 3 | 712 |
| C端 | 178 | 14 | 29 | 221 |
| 内部 | 561 | 50 | 351 | 962 |
| 支付 | 29 | 0 | 0 | 29 |
| 其他 | 54 | 0 | 22 | 76 |

**Pocket 在用端点按端**：B端 194；其他 1

**Pocket 调用点最多的端点**（同一端点被多处调用，优先看是否可合并或缓存）

| 端点 | 调用点 | 调用方 |
|---|---:|---|
| `GET /biz/invoice-setup/profile` | 6 | invoice.addRange invoice.channels invoice.createApplication invoice.devSwitchProvider invoice.overview invoice.reviseApp |
| `GET /biz/payment/offline-records` | 4 | backend.findByIdempotencyKey orders.cashStatus orders.get sale.cancelIfNoRecord |
| `POST /biz/coupons/{couponNo}/issue` | 3 | members.issueCoupon promos.issueCoupon promos.issueToAudience |
| `GET /biz/inventory/balances` | 3 | catalog.balances catalog.fetchCatalog inventory.availableItems |
| `GET /biz/invoice-channel-accounts` | 3 | invoice.channelAccounts invoice.channels invoice.overview |
| `GET /biz/invoices/{invoiceNo}` | 3 | invoice.devProviderCheck invoice.getByRef network. |
| `POST /biz/invoices/{invoiceNo}/provider-checks` | 3 | invoice.checkInvoice invoice.devProviderCheck invoice.lookupBySource |
| `GET /biz/member-tags` | 3 | members.tagNames members.tags promos.pushAudience |
| `GET /biz/members` | 3 | beauty.findCustomer members.findByPhone members.list |
| `POST /biz/members` | 3 | backend.createMember beauty.joinMember members.create |
| `GET /biz/my-spec-dims` | 3 | catalog.fetchCatalog catalog.specs goods.saveSpecs |
| `POST /biz/payment/offline-records` | 3 | backend.importOrder backend.record sale.payCash |
| `GET /biz/payment/orders/{payOrderNo}` | 3 | orders.get orders.status sale.payRow |
| `GET /biz/store/context` | 3 | auth.identifier mall.storeContext store.operatingProfile |
| `GET /biz/stores/mine` | 3 | auth.list onboarding.storeSubjects store.stores |

明细：[api.tsv](api.tsv)。
