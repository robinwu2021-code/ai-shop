# 03 Controller 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Controller 685 个（交易域 462 个、Pocket 在用 61 个）。
- 行数分布 ≤200 / 200–500 / 500–1000 / >1000：636 / 45 / 3 / 1；跨 ≥3 个资源的 155 个；直接注入 Mapper（越层）5 个。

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
| `portal.biz.BizMerchantController` | 23 | 33 | 1385 |
| `trade.api.mp.MpTradeController` | 21 | 24 | 351 |
| `platform.api.ops.OpsPlatformController` | 19 | 24 | 435 |
| `portal.biz.BizEntityProfileController` | 19 | 22 | 451 |
| `portal.mp.MpCatalogController` | 19 | 24 | 450 |
| `portal.biz.BizMemberController` | 15 | 26 | 560 |
| `printing.api.internal.InternalPrintController` | 15 | 15 | 179 |
| `marketing.api.mp.MpGroupController` | 14 | 18 | 164 |
| `pay.svc.InternalPayOpsEndpoint` | 13 | 22 | 187 |
| `portal.ops.pay.OpsPointsInspectionController` | 13 | 14 | 171 |
| `merchant.api.ops.OpsMerchantAuthController` | 12 | 12 | 250 |

明细：[controllers.tsv](controllers.tsv)。
