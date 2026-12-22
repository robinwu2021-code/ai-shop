# 04 Service 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 入口可达的服务层类 1080 个；行数 ≤200 / 200–1000 / >1000：740 / 311 / 29（规范：单类 ≤200 行）。

**>1000 行**

| 类 | 行数 | 方案 |
|---|---:|---|
| `trade.service.impl.OrderServiceImpl` | 5035 | R2c,R3,R4,T1,T2,T4,T8 |
| `merchant.port.MerchantPortImpl` | 2258 | T8 |
| `food.service.impl.DiningOrderServiceImpl` | 2048 | F2,F3,F4,F5,T8 |
| `trade.service.impl.AfterSaleServiceImpl` | 2038 | T1,T4,T8 |
| `food.service.impl.KitchenTaskServiceImpl` | 1876 | F2,F4,F5,T8 |
| `trade.service.impl.IndustryOrderServiceImpl` | 1753 | R2c,R3,T1,T2,T5,T7,T8 |
| `trade.service.impl.MerchantOrderServiceImpl` | 1753 | R3,R4,R6,T1,T2,T3,T4,T8 |
| `platform.impl.OpsServiceImpl` | 1609 | T8 |
| `community.service.impl.CommunityAdminServiceImpl` | 1601 | R6,T8 |
| `food.service.impl.CheckServiceImpl` | 1562 | F2,F4,F5,T8 |
| `product.service.impl.SpecLibraryServiceImpl` | 1538 | P1,T8 |
| `food.service.impl.BusinessCloseServiceImpl` | 1448 | F4,F5,T1,T8 |
| `merchant.service.impl.MerchantGovernServiceImpl` | 1420 | T8 |
| `commerce.service.impl.ChannelRedemptionServiceImpl` | 1392 | R6,T8 |
| `beauty.service.impl.StoreSaleCheckout` | 1353 | T8 |
| `food.service.impl.ProductionConsumptionServiceImpl` | 1336 | F4,T8 |
| `food.service.impl.CheckCartServiceImpl` | 1301 | F2,F4,F5,T8 |
| `trade.service.impl.IndustryFulfillmentServiceImpl` | 1296 | R2c,R3,R4,R6,T1,T2,T3,T4,T8 |
| `marketing.group.impl.GroupServiceImpl` | 1248 | R6,T8 |
| `trade.service.impl.IndustryOrderAmendmentServiceImpl` | 1231 | R3,T1,T2,T4,T8 |
| `commerce.service.impl.ChannelAfterSaleServiceImpl` | 1158 | R3,T8 |
| `merchant.service.impl.MerchantStaffServiceImpl` | 1151 | T8 |
| `promotion.service.impl.ActivityPricingServiceImpl` | 1118 | T8 |
| `food.service.impl.BusinessReturnServiceImpl` | 1109 | F4,F5,T8 |
| `commerce.service.impl.ChannelAvailabilityServiceImpl` | 1057 | R6,T8 |
| `food.service.impl.ConfigRevisionServiceImpl` | 1045 | F1,T8 |
| `product.service.impl.GoodsServiceImpl` | 1030 | P1,T8 |
| `commerce.service.impl.ChannelAuthorizationServiceImpl` | 1016 | R6,T8 |
| `beauty.booking.service.BeautyBookingService` | 1003 | T8 |

明细：[services.tsv](services.tsv)。
