# 60 API → 数据库（全量，方法级）

> 生成：`python3 backend/scripts/gen-api-db-map.py`（直接解析源码，不依赖其他清单）。
> 明细：[endpoints.tsv](endpoints.tsv)（一端点一行）· [tables.tsv](tables.tsv)（一表一行）· [legacy.tsv](legacy.tsv)（旧商品实体 / 旧 Mapper 的使用者，删除旧实体的工作单）。
> 已迁入口的逐方法调用链与实测 SQL 见 [50-已完成链路](../50-已完成链路/README.md)；理想终态见 [理想表清单](../30-清理/理想表清单.md)。

## 1 统计

- 端点 **2688** 个，触达库表 **1805** 个；触达门店交易库 **911** 个，其中交易库表全走生成 Mapper **173** 个、仍有旧 Mapper **738** 个。（读别库——商户、评价、账号等——经端口走各库自己的 Mapper，不算「旧」。）
- 被触达的表 **365** 张；其中设计表（n_trade_full）**46** / 64 张。
- 旧商品实体 / 旧 `ProductMappers` 仍有生产使用者的类型 **6** 个（[legacy.tsv](legacy.tsv)）。
- 判定口径：Mapper 定义在 `shop-store-mybatis` 的 `store` 包 = 生成；方法上带 `@Select/@Update/...` = 手写 SQL；其余实体 Mapper = 旧。调用经端口（Port/Facade）跨模块的只记端口名，不再展开。

## 2 按端统计

| 端 | 端点 | 触达门店交易库 | 交易库全走新 Mapper | 交易库仍有旧 Mapper |
|---|---:|---:|---:|---:|
| B端 | 1307 | 447 | 86 | 361 |
| 运营端 | 592 | 121 | 54 | 67 |
| 内部 | 553 | 230 | 21 | 209 |
| C端 | 208 | 108 | 12 | 96 |
| device | 6 | 0 | 0 | 0 |
| 回调 | 5 | 3 | 0 | 3 |
| public | 5 | 2 | 0 | 2 |
| common | 3 | 0 | 0 | 0 |
| open | 3 | 0 | 0 | 0 |
| l | 3 | 0 | 0 | 0 |
| private | 1 | 0 | 0 | 0 |
| callbacks | 1 | 0 | 0 | 0 |
| s | 1 | 0 | 0 | 0 |

## 3 设计表的接入情况

| 设计表 | 新 Mapper | 旧 Mapper | 触达端点 |
|---|---|---|---:|
| `biz_print_fact` | ✓ |  | 48 |
| `chn_account` |  |  | 0 |
| `chn_catalog_scope` |  |  | 0 |
| `chn_connection` |  |  | 0 |
| `chn_order` |  |  | 0 |
| `chn_resource_mapping` |  |  | 0 |
| `cmt_arrival_batch` |  |  | 0 |
| `cmt_period` |  | ✓ | 33 |
| `cmt_pickup_point` |  | ✓ | 116 |
| `ord_after_sale` |  | ✓ | 75 |
| `ord_after_sale_item` |  | ✓ | 25 |
| `ord_business_day` |  |  | 1 |
| `ord_cart` |  |  | 0 |
| `ord_cart_item` |  | ✓ | 11 |
| `ord_execution` |  |  | 0 |
| `ord_fulfillment` |  |  | 4 |
| `ord_fulfillment_unit` | ✓ |  | 13 |
| `ord_item` |  | ✓ | 135 |
| `ord_item_component` |  |  | 0 |
| `ord_offline_draft` | ✓ |  | 12 |
| `ord_pay_group` |  | ✓ | 94 |
| `ord_payment` |  |  | 44 |
| `ord_payment_redemption_item` |  |  | 0 |
| `ord_price_quote` |  | ✓ | 18 |
| `ord_price_quote_allocation` |  |  | 10 |
| `ord_price_quote_line` |  |  | 0 |
| `ord_pricing_definition` |  |  | 0 |
| `ord_refund_obligation` |  |  | 37 |
| `ord_split_plan` | ✓ |  | 5 |
| `ord_split_share` | ✓ |  | 5 |
| `ord_store_order` |  | ✓ | 191 |
| `ord_terminal_payment` | ✓ |  | 47 |
| `ord_terminal_refund` | ✓ |  | 13 |
| `ord_visit` |  |  | 0 |
| `ord_visit_attendee` |  |  | 0 |
| `ord_visit_line` |  |  | 0 |
| `prd_bundle_choice` |  |  | 0 |
| `prd_bundle_group` |  |  | 0 |
| `prd_catalog_item` | ✓ |  | 44 |
| `prd_catalog_item_sku` |  |  | 4 |
| `prd_catalog_schedule` |  |  | 0 |
| `prd_category` | ✓ |  | 85 |
| `prd_fulfillment_requirement` | ✓ |  | 4 |
| `prd_goods` | ✓ |  | 216 |
| `prd_goods_revision` | ✓ |  | 29 |
| `prd_sales_quota` | ✓ |  | 26 |
| `prd_sellable_rule` | ✓ |  | 9 |
| `prd_service_definition` | ✓ | ✓ | 25 |
| `prd_sku` | ✓ | ✓ | 184 |
| `prd_sku_barcode` | ✓ |  | 11 |
| `prd_spec_dim` | ✓ |  | 52 |
| `prd_spec_usage` | ✓ |  | 26 |
| `prd_spec_value` | ✓ |  | 50 |
| `prd_standard_goods` | ✓ |  | 10 |
| `prd_stock_lock` | ✓ | ✓ | 47 |
| `prd_store_catalog` | ✓ |  | 8 |
| `prd_store_category` | ✓ |  | 34 |
| `prd_store_sku` | ✓ | ✓ | 121 |
| `prd_topic` | ✓ |  | 12 |
| `prd_topic_goods` | ✓ |  | 9 |
| `rfq_quote` |  | ✓ | 17 |
| `rfq_quote_revision` |  | ✓ | 14 |
| `rfq_request` |  | ✓ | 13 |
| `rfq_request_interest` |  | ✓ | 8 |

## 4 旧商品实体 / Mapper 的使用者（前 20）

| 旧类型 | 生产使用类数 |
|---|---:|
| 退役实体 PrdStoreStockSync | 5 |
| 退役 Mapper StoreStockSyncMapper | 2 |
| 退役 Mapper StockRestoreMapper | 1 |
| 退役 Mapper StockSyncLogMapper | 1 |
| 退役实体 PrdStockRestore | 1 |
| 退役实体 PrdStockSyncLog | 1 |
