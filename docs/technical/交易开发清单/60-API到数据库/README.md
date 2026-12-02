# 60 API → 数据库（全量，方法级）

> 生成：`python3 backend/scripts/gen-api-db-map.py`（直接解析源码，不依赖其他清单）。
> 明细：[endpoints.tsv](endpoints.tsv)（一端点一行）· [tables.tsv](tables.tsv)（一表一行）· [legacy.tsv](legacy.tsv)（旧商品实体 / 旧 Mapper 的使用者，删除旧实体的工作单）。
> 已迁入口的逐方法调用链与实测 SQL 见 [50-已完成链路](../50-已完成链路/README.md)；理想终态见 [理想表清单](../30-清理/理想表清单.md)。

## 1 统计

- 端点 **3268** 个，触达库表 **2205** 个；触达门店交易库 **926** 个，其中交易库表全走生成 Mapper **168** 个、仍有旧 Mapper **758** 个。（读别库——商户、评价、账号等——经端口走各库自己的 Mapper，不算「旧」。）
- 被触达的表 **525** 张；其中设计表（n_trade_full）**28** / 69 张。
- 旧商品实体 / 旧 `ProductMappers` 仍有生产使用者的类型 **25** 个（[legacy.tsv](legacy.tsv)）。
- 判定口径：Mapper 定义在 `shop-store-mybatis` 的 `store` 包 = 生成；方法上带 `@Select/@Update/...` = 手写 SQL；其余实体 Mapper = 旧。调用经端口（Port/Facade）跨模块的只记端口名，不再展开。

## 2 按端统计

| 端 | 端点 | 触达门店交易库 | 交易库全走新 Mapper | 交易库仍有旧 Mapper |
|---|---:|---:|---:|---:|
| B端 | 1287 | 453 | 94 | 359 |
| 内部 | 879 | 223 | 36 | 187 |
| 运营端 | 680 | 151 | 32 | 119 |
| C端 | 221 | 96 | 6 | 90 |
| api | 133 | 0 | 0 | 0 |
| open | 11 | 0 | 0 | 0 |
| terminal | 11 | 0 | 0 | 0 |
| device | 10 | 0 | 0 | 0 |
| pay-ops | 10 | 0 | 0 | 0 |
| pay | 5 | 1 | 0 | 1 |
| checkout | 5 | 0 | 0 | 0 |
| 回调 | 4 | 2 | 0 | 2 |
| common | 3 | 0 | 0 | 0 |
| public | 3 | 0 | 0 | 0 |
| l | 3 | 0 | 0 | 0 |
| private | 1 | 0 | 0 | 0 |
| callbacks | 1 | 0 | 0 | 0 |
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
| `cmt_pickup_point` |  | ✓ | 190 |
| `ord_after_sale` |  | ✓ | 76 |
| `ord_after_sale_item` |  | ✓ | 30 |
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
| `ord_item` |  | ✓ | 116 |
| `ord_item_component` |  |  | 0 |
| `ord_offline_draft` | ✓ |  | 12 |
| `ord_order` |  | ✓ | 86 |
| `ord_payment` |  |  | 9 |
| `ord_payment_redemption_item` |  |  | 0 |
| `ord_price_quote` |  |  | 4 |
| `ord_price_quote_allocation` |  |  | 4 |
| `ord_price_quote_line` |  |  | 0 |
| `ord_pricing_definition` |  |  | 0 |
| `ord_refund_obligation` |  |  | 14 |
| `ord_split_plan` |  |  | 0 |
| `ord_split_share` |  |  | 0 |
| `ord_sub_order` |  | ✓ | 164 |
| `ord_visit` |  |  | 0 |
| `ord_visit_attendee` |  |  | 0 |
| `ord_visit_line` |  |  | 0 |
| `prd_bundle_choice` |  |  | 0 |
| `prd_bundle_group` |  |  | 0 |
| `prd_catalog_item` | ✓ |  | 69 |
| `prd_catalog_item_sku` |  |  | 0 |
| `prd_catalog_schedule` |  |  | 0 |
| `prd_category` | ✓ |  | 130 |
| `prd_fulfillment_requirement` | ✓ |  | 4 |
| `prd_goods` | ✓ | ✓ | 344 |
| `prd_goods_revision` | ✓ |  | 27 |
| `prd_sales_quota` |  |  | 0 |
| `prd_sellable_rule` |  | ✓ | 9 |
| `prd_service_definition` | ✓ | ✓ | 23 |
| `prd_sku` | ✓ | ✓ | 258 |
| `prd_sku_barcode` |  |  | 0 |
| `prd_spec_dim` | ✓ |  | 52 |
| `prd_spec_usage` | ✓ |  | 26 |
| `prd_spec_value` | ✓ |  | 50 |
| `prd_standard_goods` | ✓ |  | 10 |
| `prd_stock_lock` |  | ✓ | 37 |
| `prd_store_catalog` | ✓ |  | 6 |
| `prd_store_category` | ✓ | ✓ | 32 |
| `prd_store_sku` | ✓ | ✓ | 197 |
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
| 实体 PrdGoods | 22 |
| Mapper SkuMapper | 18 |
| 实体 PrdSku | 18 |
| Mapper GoodsMapper | 16 |
| Mapper StockLockMapper | 8 |
| Mapper StoreSkuMapper | 6 |
| 实体 PrdSellRule | 5 |
| 实体 PrdStockLock | 5 |
| 实体 PrdStoreSku | 5 |
| 实体 PrdStoreStockSync | 5 |
| Mapper StoreStockSyncMapper | 2 |
| 实体 PrdStockRestore | 2 |
| Mapper EntityCategoryInvMapper | 1 |
| Mapper ExecutionRetentionMapper | 1 |
| Mapper GoodsFavoriteMapper | 1 |
| Mapper SellRuleMapper | 1 |
| Mapper StockSyncLogMapper | 1 |
| Mapper TopicGoodsMapper | 1 |
| Mapper TopicMapper | 1 |
| 实体 PrdEntityCategoryInv | 1 |
