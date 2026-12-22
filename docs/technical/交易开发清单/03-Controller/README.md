# 03 Controller 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Controller 581 个（交易域 407 个、Pocket 在用 80 个）。
- 行数分布 ≤200 / 200–500 / 500–1000 / >1000：538 / 38 / 4 / 1；跨 ≥3 个资源的 139 个；直接注入 Mapper（越层）5 个。

**直接注入 Mapper 的 Controller**

- `marketing.attribution.api.ops.OpsGrowthController` → AttributionLogMapper
- `merchant.api.ops.OpsStoreBasicsController` → MchStoreMapper
- `platform.api.ops.OpsBannedWordController` → BannedWordMapper
- `product.api.ops.OpsCategoryPolicyController` → CategoryMapper
- `trade.api.ops.OpsStoreStatsController` → AfterSaleMapper StoreOrderMapper

**资源最多的 Controller**（规范 §七：按业务资源一个 Controller）

| Controller | 资源数 | 端点数 | 行数 |
|---|---:|---:|---:|
| `community.api.ops.OpsCommunityController` | 23 | 24 | 475 |
| `portal.biz.BizMerchantController` | 23 | 33 | 1419 |
| `trade.api.mp.MpTradeController` | 21 | 24 | 351 |
| `platform.api.ops.OpsPlatformController` | 19 | 24 | 447 |
| `portal.biz.BizEntityProfileController` | 19 | 22 | 486 |
| `portal.mp.MpCatalogController` | 18 | 21 | 366 |
| `portal.biz.BizMemberController` | 15 | 26 | 560 |
| `portal.biz.BizStaffController` | 15 | 22 | 570 |
| `marketing.api.mp.MpGroupController` | 14 | 18 | 164 |
| `trade.api.biz.BizOrderController` | 13 | 15 | 347 |
| `merchant.api.ops.OpsMerchantAuthController` | 12 | 12 | 250 |
| `message.api.ops.OpsNotifyLogController` | 12 | 16 | 330 |

明细：[controllers.tsv](controllers.tsv)。
