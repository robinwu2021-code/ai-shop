# 04 Service 层

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- 入口可达的服务层类 1403 个；行数 ≤200 / 200–1000 / >1000：961 / 405 / 37（规范：单类 ≤200 行）。

**>1000 行**

| 类 | 行数 | 方案 |
|---|---:|---|
| `trade.service.impl.OrderServiceImpl` | 5802 | R2c,R3,R4,T1,T2,T4,T8 |
| `product.service.impl.MerchantGoodsServiceImpl` | 4355 | P1,T8 |
| `merchant.port.MerchantPortImpl` | 2204 | T8 |
| `trade.service.impl.CheckoutServiceImpl` | 2047 | R2c,R3,T0,T1,T4,T8 |
| `trade.service.impl.AfterSaleServiceImpl` | 2038 | R3,R4,T1,T4,T8 |
| `merchant.plan.impl.EntityPlanPurchaseServiceImpl` | 1855 | T8 |
| `food.service.impl.KitchenTaskServiceImpl` | 1851 | F2,F4,F5,T8 |
| `food.service.impl.DiningOrderServiceImpl` | 1732 | F2,F3,F4,F5,T8 |
| `platform.impl.OpsServiceImpl` | 1700 | T8 |
| `food.service.impl.CheckServiceImpl` | 1693 | F2,F5,T8 |
| `trade.service.impl.MerchantOrderServiceImpl` | 1674 | R3,R4,R6,T1,T2,T3,T4,T8 |
| `trade.service.impl.IndustryOrderServiceImpl` | 1657 | R2c,R3,R4,T1,T2,T5,T7,T8 |
| `pay.impl.SettleServiceImpl` | 1645 | T8 |
| `beauty.service.impl.ServiceSubmissionServiceImpl` | 1606 | B4,T5,T8 |
| `community.service.impl.CommunityAdminServiceImpl` | 1601 | R6,T8 |
| `promotion.service.impl.ActivityPricingServiceImpl` | 1583 | T8 |
| `product.service.impl.SpecLibraryServiceImpl` | 1529 | P1,T8 |
| `commerce.service.impl.ChannelRedemptionServiceImpl` | 1392 | R6,T8 |
| `food.service.impl.ProductionConsumptionServiceImpl` | 1343 | F4,T8 |
| `food.service.impl.BusinessCloseServiceImpl` | 1317 | F4,F5,T1,T8 |
| `beauty.service.impl.ServiceTaskExecutionServiceImpl` | 1298 | B3,T3,T8 |
| `trade.service.impl.IndustryFulfillmentServiceImpl` | 1280 | R2c,R3,R4,R6,T1,T2,T3,T4,T8 |
| `marketing.group.impl.GroupServiceImpl` | 1245 | R6,T8 |
| `merchant.service.impl.MerchantGovernServiceImpl` | 1220 | T8 |
| `trade.service.impl.IndustryOrderAmendmentServiceImpl` | 1217 | R3,R4,T1,T2,T4,T8 |
| `trade.service.impl.ManualServiceAdmissionServiceImpl` | 1203 | R2c,R3,R4,T0,T1,T4,T8 |
| `food.service.impl.CheckCartServiceImpl` | 1195 | F2,F4,F5,T8 |
| `commerce.service.impl.ChannelAfterSaleServiceImpl` | 1158 | R2c,R3,T8 |
| `ai.neargo.inventory.domain.service.impl.ReservationServiceImpl` | 1138 | T8 |
| `ai.neargo.commerce.core.fulfillment.CommerceFulfillmentService` | 1109 | T8 |
| `promotion.service.impl.PmtCouponServiceImpl` | 1069 | R2f,T8 |
| `commerce.service.impl.ChannelAvailabilityServiceImpl` | 1057 | R6,T8 |
| `food.service.impl.ConfigRevisionServiceImpl` | 1045 | F1,T8 |
| `beauty.service.impl.ServiceSourceObservation` | 1032 | T8 |
| `ai.neargo.inventory.domain.service.impl.InventoryAclServiceImpl` | 1028 | T1,T8 |
| `product.service.impl.GoodsServiceImpl` | 1019 | P1,T8 |
| `commerce.service.impl.ChannelAuthorizationServiceImpl` | 1016 | R2c,R6,T8 |

明细：[services.tsv](services.tsv)。
