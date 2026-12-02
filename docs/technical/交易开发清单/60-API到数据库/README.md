# 60 API → 数据库（全量，方法级）

> 生成：`python3 backend/scripts/gen-api-db-map.py`（直接解析源码，不依赖其他清单）。
> 明细：[endpoints.tsv](endpoints.tsv)（一端点一行）· [tables.tsv](tables.tsv)（一表一行）· [legacy.tsv](legacy.tsv)（旧商品实体 / 旧 Mapper 的使用者，删除旧实体的工作单）。
> 已迁入口的逐方法调用链与实测 SQL 见 [50-已完成链路](../50-已完成链路/README.md)；理想终态见 [理想表清单](../30-清理/理想表清单.md)。

## 1 统计

- 端点 **1843** 个，触达库表 **1432** 个；触达门店交易库 **512** 个，其中交易库表全走生成 Mapper **57** 个、仍有旧 Mapper **455** 个。（读别库——商户、评价、账号等——经端口走各库自己的 Mapper，不算「旧」。）
- 被触达的表 **361** 张；其中设计表（n_trade_full）**26** / 69 张。
- 旧商品实体 / 旧 `ProductMappers` 仍有生产使用者的类型 **35** 个（[legacy.tsv](legacy.tsv)）。
- 判定口径：Mapper 定义在 `shop-store-mybatis` 的 `store` 包 = 生成；方法上带 `@Select/@Update/...` = 手写 SQL；其余实体 Mapper = 旧。调用经端口（Port/Facade）跨模块的只记端口名，不再展开。

## 2 按端统计

| 端 | 端点 | 触达门店交易库 | 交易库全走新 Mapper | 交易库仍有旧 Mapper |
|---|---:|---:|---:|---:|
| B端 | 836 | 280 | 31 | 249 |
| 运营端 | 664 | 149 | 25 | 124 |
| C端 | 180 | 73 | 1 | 72 |
| api | 80 | 0 | 0 | 0 |
| 内部 | 23 | 8 | 0 | 8 |
| device | 10 | 0 | 0 | 0 |
| open | 9 | 0 | 0 | 0 |
| terminal | 9 | 0 | 0 | 0 |
| pay-ops | 6 | 0 | 0 | 0 |
| pay | 5 | 1 | 0 | 1 |
| checkout | 5 | 0 | 0 | 0 |
| common | 3 | 0 | 0 | 0 |
| public | 3 | 0 | 0 | 0 |
| 回调 | 2 | 1 | 0 | 1 |
| reserve | 1 | 0 | 0 | 0 |
| confirm | 1 | 0 | 0 | 0 |
| release | 1 | 0 | 0 | 0 |
| query | 1 | 0 | 0 | 0 |
| private | 1 | 0 | 0 | 0 |
| callbacks | 1 | 0 | 0 | 0 |
| l | 1 | 0 | 0 | 0 |
| s | 1 | 0 | 0 | 0 |

## 3 设计表的接入情况

| 设计表 | 新 Mapper | 旧 Mapper | 触达端点 |
|---|---|---|---:|
| `chn_account` |  |  | 0 |
| `chn_catalog_scope` |  |  | 0 |
| `chn_connection` |  |  | 0 |
| `chn_order` |  |  | 0 |
| `chn_resource_mapping` |  |  | 0 |
| `cmt_arrival_batch` |  |  | 0 |
| `cmt_period` |  |  | 0 |
| `cmt_pickup_point` |  | ✓ | 171 |
| `ord_after_sale` |  | ✓ | 64 |
| `ord_after_sale_item` |  | ✓ | 26 |
| `ord_appointment` |  |  | 0 |
| `ord_appointment_command` |  |  | 0 |
| `ord_appointment_item` |  |  | 0 |
| `ord_appointment_revision` |  |  | 0 |
| `ord_business_day` |  |  | 0 |
| `ord_cart` |  |  | 0 |
| `ord_cart_item` |  | ✓ | 11 |
| `ord_execution` |  |  | 0 |
| `ord_fulfillment` |  |  | 0 |
| `ord_fulfillment_unit` |  |  | 0 |
| `ord_item` |  | ✓ | 100 |
| `ord_item_component` |  |  | 0 |
| `ord_offline_draft` |  |  | 0 |
| `ord_order` |  | ✓ | 74 |
| `ord_payment` |  |  | 9 |
| `ord_payment_redemption_item` |  |  | 0 |
| `ord_price_quote` |  |  | 4 |
| `ord_price_quote_allocation` |  |  | 4 |
| `ord_price_quote_line` |  |  | 0 |
| `ord_pricing_definition` |  |  | 0 |
| `ord_refund_obligation` |  |  | 14 |
| `ord_split_plan` |  |  | 0 |
| `ord_split_share` |  |  | 0 |
| `ord_sub_order` |  | ✓ | 146 |
| `ord_visit` |  |  | 0 |
| `ord_visit_attendee` |  |  | 0 |
| `ord_visit_line` |  |  | 0 |
| `prd_bundle_choice` |  |  | 0 |
| `prd_bundle_group` |  |  | 0 |
| `prd_catalog_item` | ✓ | ✓ | 54 |
| `prd_catalog_item_sku` |  |  | 0 |
| `prd_catalog_schedule` |  |  | 0 |
| `prd_category` | ✓ |  | 130 |
| `prd_fulfillment_requirement` |  |  | 0 |
| `prd_goods` | ✓ | ✓ | 196 |
| `prd_goods_revision` | ✓ | ✓ | 24 |
| `prd_sales_quota` |  |  | 0 |
| `prd_sellable_rule` |  | ✓ | 9 |
| `prd_service_definition` | ✓ |  | 17 |
| `prd_sku` | ✓ | ✓ | 107 |
| `prd_sku_barcode` |  |  | 0 |
| `prd_spec_dim` | ✓ |  | 35 |
| `prd_spec_usage` | ✓ |  | 26 |
| `prd_spec_value` | ✓ |  | 33 |
| `prd_standard_goods` | ✓ |  | 10 |
| `prd_stock_lock` |  | ✓ | 29 |
| `prd_store_catalog` |  | ✓ | 3 |
| `prd_store_category` | ✓ | ✓ | 32 |
| `prd_store_sku` | ✓ | ✓ | 92 |
| `rfq_quote` |  |  | 0 |
| `rfq_request` |  |  | 0 |
| `rfq_request_interest` |  |  | 0 |
| `rsv_booking` |  |  | 0 |
| `rsv_booking_segment` |  |  | 0 |
| `rsv_booking_unit` |  |  | 0 |
| `rsv_personnel_skill` |  |  | 0 |
| `rsv_resource` |  |  | 0 |
| `rsv_resource_bucket` |  |  | 0 |
| `rsv_schedule_rule` |  |  | 0 |

## 4 旧商品实体 / Mapper 的使用者（前 20）

| 旧类型 | 生产使用类数 |
|---|---:|
| 实体 PrdGoods | 37 |
| Mapper GoodsMapper | 31 |
| Mapper SkuMapper | 26 |
| 实体 PrdSku | 26 |
| Mapper StoreSkuMapper | 9 |
| Mapper StockLockMapper | 8 |
| 实体 PrdStoreSku | 8 |
| 实体 PrdSellRule | 5 |
| 实体 PrdStockLock | 5 |
| 实体 PrdStoreStockSync | 5 |
| Mapper StoreGoodsMapper | 4 |
| 实体 PrdStoreGoods | 4 |
| Mapper GoodsRevisionMapper | 2 |
| Mapper ServiceDefinitionMapper | 2 |
| Mapper StoreStockSyncMapper | 2 |
| 实体 PrdGoodsRevision | 2 |
| 实体 PrdStockRestore | 2 |
| Mapper EntityCategoryInvMapper | 1 |
| Mapper ExecutionRetentionMapper | 1 |
| Mapper FulfillmentRequirementMapper | 1 |
