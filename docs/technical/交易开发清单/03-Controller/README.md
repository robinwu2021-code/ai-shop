# 03 Controller 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Controller 669 个（交易域 439 个、Pocket 在用 52 个）。
- 行数分布 ≤200 / 200–500 / 500–1000 / >1000：622 / 42 / 3 / 2；跨 ≥3 个资源的 143 个；直接注入 Mapper（越层）5 个。

**直接注入 Mapper 的 Controller**

- `marketing.attribution.api.ops.OpsGrowthController` → AttributionLogMapper
- `merchant.api.ops.OpsStoreBasicsController` → MchStoreMapper
- `platform.api.ops.OpsBannedWordController` → BannedWordMapper
- `product.api.ops.OpsCategoryPolicyController` → CategoryMapper
- `trade.api.ops.OpsStoreStatsController` → AfterSaleMapper StoreOrderMapper

**资源最多的 Controller**（规范 §七：按业务资源一个 Controller）

| Controller | 资源数 | 端点数 | 行数 |
|---|---:|---:|---:|
| `product.api.biz.BizGoodsController` | 30 | 37 | 1112 |
| `community.api.ops.OpsCommunityController` | 22 | 24 | 472 |
| `portal.biz.BizMerchantController` | 22 | 30 | 1307 |
| `trade.api.mp.MpTradeController` | 21 | 24 | 351 |
| `platform.api.ops.OpsPlatformController` | 20 | 25 | 444 |
| `portal.mp.MpCatalogController` | 19 | 24 | 450 |
| `portal.biz.BizMemberController` | 15 | 26 | 541 |
| `printing.api.internal.InternalPrintController` | 15 | 15 | 179 |
| `marketing.api.mp.MpGroupController` | 14 | 18 | 164 |
| `pay.svc.InternalPayOpsEndpoint` | 13 | 22 | 187 |
| `portal.ops.pay.OpsPointsInspectionController` | 13 | 14 | 171 |
| `message.api.ops.OpsNotifyLogController` | 12 | 16 | 330 |

明细：[controllers.tsv](controllers.tsv)。
