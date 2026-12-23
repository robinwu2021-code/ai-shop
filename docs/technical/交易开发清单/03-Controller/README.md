# 03 Controller 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Controller 574 个（交易域 422 个、Pocket 在用 102 个）。
- 行数分布 ≤200 / 200–500 / 500–1000 / >1000：531 / 38 / 4 / 1；跨 ≥3 个资源的 144 个；直接注入 Mapper（越层）5 个。

**直接注入 Mapper 的 Controller**

- `merchant.api.ops.OpsStoreBasicsController` → MchStoreMapper
- `platform.api.ops.OpsBannedWordController` → BannedWordMapper
- `product.api.ops.OpsCategoryPolicyController` → CategoryMapper
- `promotion.api.ops.OpsGrowthController` → AttributionLogMapper
- `trade.api.ops.OpsStoreStatsController` → AfterSaleMapper StoreOrderMapper

**资源最多的 Controller**（规范 §七：按业务资源一个 Controller）

| Controller | 资源数 | 端点数 | 行数 |
|---|---:|---:|---:|
| `community.api.ops.OpsCommunityController` | 23 | 24 | 475 |
| `portal.biz.BizMerchantController` | 23 | 33 | 1426 |
| `trade.api.mp.MpTradeController` | 21 | 24 | 351 |
| `platform.api.ops.OpsPlatformController` | 19 | 24 | 447 |
| `portal.biz.BizEntityProfileController` | 19 | 22 | 486 |
| `portal.mp.MpCatalogController` | 18 | 21 | 366 |
| `portal.biz.BizMemberController` | 17 | 28 | 580 |
| `portal.biz.BizStaffController` | 15 | 22 | 570 |
| `trade.api.biz.BizOrderController` | 13 | 15 | 347 |
| `merchant.api.ops.OpsMerchantAuthController` | 12 | 12 | 250 |
| `message.api.ops.OpsNotifyLogController` | 12 | 16 | 330 |
| `portal.mp.MpStoreController` | 12 | 12 | 319 |

明细：[controllers.tsv](controllers.tsv)。
