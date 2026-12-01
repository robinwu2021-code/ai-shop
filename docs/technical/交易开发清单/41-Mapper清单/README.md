# 41 Mapper 清单（重写方案 M0）与 Service → Mapper 依赖

> 生成：`python3 backend/scripts/gen-trade-mapper-list.py`；输入：`05-n_trade.sql`（= .61 `n_trade_full`）与交易开发清单现状数据。方案见 [40-重构方案](../40-重构方案.md)。

## 1 继承结构

```
实体：  <表驼峰>  extends  ai.neargo.shop.common.BaseEntity
        BaseEntity = id(@TableId AUTO) · tenantNo · createdAt/By(@TableField INSERT 自动填) · updatedAt/By(INSERT_UPDATE) · version(@Version 乐观锁) · deleted(@TableLogic 逻辑删)
Mapper：<集合>.<对象>Mapper  extends  TradeTableMapper<实体> | ProductTableMapper<实体>  extends  com.baomidou.mybatisplus.core.mapper.BaseMapper<实体>
        句柄标记决定数据源：TradeTableMapper → tradeSqlSessionFactory；ProductTableMapper → productSqlSessionFactory（.81 都是 n_trade_full）
跨表读：<集合>.<名>Mapper  extends  TradeSqlMapper（只写 @Select，只联 n_trade_full 内的表；由 TradeMapperPrepareNativeTest 预编译验证）
```

- 69 张表全部带齐 8 个审计列（`id`、`tenant_no`、`created_at`、`created_by`、`updated_at`、`updated_by`、`version`、`deleted`），统一继承 `BaseEntity`；例外 4 张：`prd_sku_barcode` 缺 version；`ord_split_share` 缺 deleted；`ord_refund_obligation` 缺 tenant_no,version,deleted；`ord_visit_attendee` 缺 deleted
- **缺审计列的表不能直接继承 `BaseEntity`**（MyBatis-Plus 会按基类字段拼列，缺列即报错）。两种处理：① 改 DDL 补齐（设计约定每表都有审计四列 + 乐观锁 + 逻辑删，这几张属 DDL 缺陷，改 .61 需批准）；② 这几张实体不继承 `BaseEntity`，按实有列声明字段。建议 ①。
- 一表一个实体 Mapper；集合类按子域分（`OrderMappers`、`QuoteMappers`…），集合内去掉表前缀（规范 §七）。
- 不在 MapperScan 现有扫描包里的三组（渠道 `commerce.mapper`、社区团购 `community.mapper`、求购 `marketing.group.mapper`）要在 `ModuleMapperScanConfig` 的交易扫描里登记。

## 2 Mapper 清单（69）

处置：新建 39；替换为生成版 21；替换（收为一个） 5；移到基座并替换 4。明细（实体全名、继承、唯一键、状态列、JSON 列、现有类）：[mappers.tsv](mappers.tsv)。

### 商品（10）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `prd_bundle_choice` | `PrdBundleChoice` | `GoodsMappers.BundleChoiceMapper` | product | 10 | uk_food_1 等 2 个 | 新建 |
| `prd_bundle_group` | `PrdBundleGroup` | `GoodsMappers.BundleGroupMapper` | product | 8 | uk_food_1 | 新建 |
| `prd_category` | `PrdCategory` | `GoodsMappers.CategoryMapper` | product | 13 | uk_category_no | 替换为生成版 |
| `prd_fulfillment_requirement` | `PrdFulfillmentRequirement` | `GoodsMappers.FulfillmentRequirementMapper` | product | 18 | uk_prd_fulfillment_requirement_requirement__revision_no | 替换为生成版 |
| `prd_goods` | `PrdGoods` | `GoodsMappers.GoodsMapper` | product | 49 | uk_goods_no | 替换为生成版 |
| `prd_goods_revision` | `PrdGoodsRevision` | `GoodsMappers.GoodsRevisionMapper` | product | 14 | uk_goods_revision | 替换为生成版 |
| `prd_service_definition` | `PrdServiceDefinition` | `GoodsMappers.ServiceDefinitionMapper` | product | 16 | uk_prd_service_definition_version 等 2 个 | 替换为生成版 |
| `prd_sku` | `PrdSku` | `GoodsMappers.SkuMapper` | product | 26 | uk_entity_sku_market 等 2 个 | 替换为生成版 |
| `prd_sku_barcode` | `PrdSkuBarcode` | `GoodsMappers.SkuBarcodeMapper` | product | 10 | uk_prd_sku_barcode_entity_no_barcode | 新建 |
| `prd_standard_goods` | `PrdStandardGoods` | `GoodsMappers.StandardGoodsMapper` | product | 13 | uk_spu_std_barcode 等 2 个 | 替换为生成版 |

### 门店目录与可售（9）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `prd_catalog_item` | `PrdCatalogItem` | `CatalogMappers.CatalogItemMapper` | product | 13 | uk_food_1 等 2 个 | 替换为生成版 |
| `prd_catalog_item_sku` | `PrdCatalogItemSku` | `CatalogMappers.CatalogItemSkuMapper` | product | 6 | uk_prd_catalog_item_sku_catalog_item_sku_no | 新建 |
| `prd_catalog_schedule` | `PrdCatalogSchedule` | `CatalogMappers.CatalogScheduleMapper` | product | 10 | uk_food_1 | 新建 |
| `prd_sales_quota` | `PrdSalesQuota` | `CatalogMappers.SalesQuotaMapper` | product | 15 | uk_food_1 | 新建 |
| `prd_sellable_rule` | `PrdSellableRule` | `CatalogMappers.SellableRuleMapper` | product | 5 | uk_prd_sell_rule | 替换为生成版 |
| `prd_stock_lock` | `PrdStockLock` | `CatalogMappers.StockLockMapper` | product | 18 | uk_prd_stock_lock_restriction__batch_no 等 2 个 | 替换为生成版 |
| `prd_store_catalog` | `PrdStoreCatalog` | `CatalogMappers.StoreCatalogMapper` | product | 20 | uk_prd_store_catalog_tenant_no_entity_no_catalog_no_version_n 等 2 个 | 替换为生成版 |
| `prd_store_category` | `PrdStoreCategory` | `CatalogMappers.StoreCategoryMapper` | product | 9 | uk_food_1 | 替换（收为一个） |
| `prd_store_sku` | `PrdStoreSku` | `CatalogMappers.StoreSkuMapper` | product | 9 | uk_store_sku_market | 替换为生成版 |

### 规格库（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `prd_spec_dim` | `PrdSpecDim` | `SpecMappers.SpecDimMapper` | product | 15 | uk_spec_dim_code 等 2 个 | 替换为生成版 |
| `prd_spec_usage` | `PrdSpecUsage` | `SpecMappers.SpecUsageMapper` | product | 12 | uk_prd_spec_usage_scope_type_scope_ref_dim_no_value_no | 替换为生成版 |
| `prd_spec_value` | `PrdSpecValue` | `SpecMappers.SpecValueMapper` | product | 17 | uk_spec_value_code 等 2 个 | 替换为生成版 |

### 购物车与订单（8）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_business_day` | `OrdBusinessDay` | `OrderMappers.BusinessDayMapper` | trade | 9 | uk_food_1 等 2 个 | 新建 |
| `ord_cart` | `OrdCart` | `OrderMappers.CartMapper` | trade | 17 | uk_food_1 | 新建 |
| `ord_cart_item` | `OrdCartItem` | `OrderMappers.CartItemMapper` | trade | 12 | uk_ord_cart_item_cart_item_no | 替换为生成版 |
| `ord_item` | `OrdItem` | `OrderMappers.ItemMapper` | trade | 37 | uk_ord_item_sub_order_no_line_no | 替换（收为一个） |
| `ord_item_component` | `OrdItemComponent` | `OrderMappers.ItemComponentMapper` | trade | 11 | uk_food_1 | 新建 |
| `ord_offline_draft` | `OrdOfflineDraft` | `OrderMappers.OfflineDraftMapper` | trade | 16 | uk_offline_draft_no | 新建 |
| `ord_order` | `OrdOrder` | `OrderMappers.OrderMapper` | trade | 33 | uk_order_client_no 等 2 个 | 替换（收为一个） |
| `ord_sub_order` | `OrdSubOrder` | `OrderMappers.SubOrderMapper` | trade | 77 | uk_sub_checkout_operation 等 4 个 | 替换（收为一个） |

### 计价与报价（4）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_price_quote` | `OrdPriceQuote` | `QuoteMappers.PriceQuoteMapper` | trade | 53 | uk_ord_price_quote_no | 替换为生成版 |
| `ord_price_quote_allocation` | `OrdPriceQuoteAllocation` | `QuoteMappers.PriceQuoteAllocationMapper` | trade | 36 | uk_ord_price_quote_allocation 等 2 个 | 替换为生成版 |
| `ord_price_quote_line` | `OrdPriceQuoteLine` | `QuoteMappers.PriceQuoteLineMapper` | trade | 31 | uk_ord_price_quote_line 等 2 个 | 替换为生成版 |
| `ord_pricing_definition` | `OrdPricingDefinition` | `QuoteMappers.PricingDefinitionMapper` | trade | 26 | uk_ord_pricing_template_code 等 2 个 | 新建 |

### 收款与分摊（4）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_payment` | `OrdPayment` | `PaymentMappers.PaymentMapper` | trade | 37 | uk_offline_record_no 等 5 个 | 新建 |
| `ord_payment_redemption_item` | `OrdPaymentRedemptionItem` | `PaymentMappers.PaymentRedemptionItemMapper` | trade | 8 | uk_cim_redemption_item 等 2 个 | 新建 |
| `ord_split_plan` | `OrdSplitPlan` | `PaymentMappers.SplitPlanMapper` | trade | 18 | uk_food_share_plan | 新建 |
| `ord_split_share` | `OrdSplitShare` | `PaymentMappers.SplitShareMapper` | trade | 16 | uk_ord_split_share_share_no | 新建 |

### 售后与退款（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_after_sale` | `OrdAfterSale` | `AfterSaleMappers.AfterSaleMapper` | trade | 47 | uk_after_sale_no | 替换（收为一个） |
| `ord_after_sale_item` | `OrdAfterSaleItem` | `AfterSaleMappers.AfterSaleItemMapper` | trade | 17 | uk_ord_after_sale_item | 替换为生成版 |
| `ord_refund_obligation` | `OrdRefundObligation` | `AfterSaleMappers.RefundObligationMapper` | trade | 18 | uk_refund_obligation_source | 新建 |

### 履约与执行（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_execution` | `OrdExecution` | `FulfillmentMappers.ExecutionMapper` | trade | 26 | uk_sex_attempt 等 3 个 | 新建 |
| `ord_fulfillment` | `OrdFulfillment` | `FulfillmentMappers.FulfillmentMapper` | trade | 30 | uk_industry_fulfillment_no | 新建 |
| `ord_fulfillment_unit` | `OrdFulfillmentUnit` | `FulfillmentMappers.FulfillmentUnitMapper` | trade | 31 | uk_seu_source_unit 等 3 个 | 新建 |

### 到店单（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_visit` | `OrdVisit` | `VisitMappers.VisitMapper` | trade | 35 | uk_food_1 | 新建 |
| `ord_visit_attendee` | `OrdVisitAttendee` | `VisitMappers.VisitAttendeeMapper` | trade | 14 | uk_ord_visit_attendee_attendee_no | 新建 |
| `ord_visit_line` | `OrdVisitLine` | `VisitMappers.VisitLineMapper` | trade | 12 | uk_food_line_membership | 新建 |

### 预约单（4）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `ord_appointment` | `OrdAppointment` | `AppointmentMappers.AppointmentMapper` | trade | 25 | uk_bty_appointment_1 等 2 个 | 移到基座并替换 |
| `ord_appointment_command` | `OrdAppointmentCommand` | `AppointmentMappers.AppointmentCommandMapper` | trade | 20 | uk_ord_appointment_command_key 等 2 个 | 移到基座并替换 |
| `ord_appointment_item` | `OrdAppointmentItem` | `AppointmentMappers.AppointmentItemMapper` | trade | 15 | uk_bty_appointment_item_1 | 移到基座并替换 |
| `ord_appointment_revision` | `OrdAppointmentRevision` | `AppointmentMappers.AppointmentRevisionMapper` | trade | 27 | uk_bty_appointment_arrangement_1 等 4 个 | 移到基座并替换 |

### 预约资源（7）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `rsv_booking` | `RsvBooking` | `BookingMappers.BookingMapper` | trade | 18 | uk_booking_hold_1 等 2 个 | 新建 |
| `rsv_booking_segment` | `RsvBookingSegment` | `BookingMappers.BookingSegmentMapper` | trade | 18 | uk_rcs_group 等 2 个 | 新建 |
| `rsv_booking_unit` | `RsvBookingUnit` | `BookingMappers.BookingUnitMapper` | trade | 13 | uk_booking_hold_unit_1 | 新建 |
| `rsv_personnel_skill` | `RsvPersonnelSkill` | `BookingMappers.PersonnelSkillMapper` | trade | 11 | uk_mch_personnel_skill_1 | 新建 |
| `rsv_resource` | `RsvResource` | `BookingMappers.ResourceMapper` | trade | 9 | uk_mch_resource_no 等 2 个 | 新建 |
| `rsv_resource_bucket` | `RsvResourceBucket` | `BookingMappers.ResourceBucketMapper` | trade | 15 | uk_resource_bucket_1 等 2 个 | 新建 |
| `rsv_schedule_rule` | `RsvScheduleRule` | `BookingMappers.ScheduleRuleMapper` | trade | 17 | uk_mch_schedule_rule_no | 新建 |

### 渠道（5）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `chn_account` | `ChnAccount` | `ChannelMappers.AccountMapper` | trade | 10 | uk_cim_account_no | 新建 |
| `chn_catalog_scope` | `ChnCatalogScope` | `ChannelMappers.CatalogScopeMapper` | trade | 21 | uk_cim_scope_no 等 2 个 | 新建 |
| `chn_connection` | `ChnConnection` | `ChannelMappers.ConnectionMapper` | trade | 19 | uk_cim_connection_no 等 2 个 | 新建 |
| `chn_order` | `ChnOrder` | `ChannelMappers.OrderMapper` | trade | 37 | uk_cim_order_link_external 等 2 个 | 新建 |
| `chn_resource_mapping` | `ChnResourceMapping` | `ChannelMappers.ResourceMappingMapper` | trade | 12 | uk_cim_mapping_identity 等 2 个 | 新建 |

### 社区团购（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `cmt_arrival_batch` | `CmtArrivalBatch` | `CommunityMappers.ArrivalBatchMapper` | trade | 10 | uk_batch_no | 新建 |
| `cmt_period` | `CmtPeriod` | `CommunityMappers.PeriodMapper` | trade | 10 | uk_pmt_period_day 等 2 个 | 新建 |
| `cmt_pickup_point` | `CmtPickupPoint` | `CommunityMappers.PickupPointMapper` | trade | 21 | uk_pickup_no | 替换为生成版 |

### 求购报价（3）

| 表 | 实体 | Mapper | 句柄 | 业务列 | 唯一键 | 现有处置 |
|---|---|---|---|---:|---|---|
| `rfq_quote` | `RfqQuote` | `RfqMappers.QuoteMapper` | trade | 10 | uk_quote_no 等 2 个 | 新建 |
| `rfq_request` | `RfqRequest` | `RfqMappers.RequestMapper` | trade | 14 | uk_request_no | 新建 |
| `rfq_request_interest` | `RfqRequestInterest` | `RfqMappers.RequestInterestMapper` | trade | 3 | uk_request_user | 新建 |

## 3 目标服务 → Mapper

重写后每个能力服务只直接依赖本组 Mapper；跨组经服务或端口调用。明细：[target-service-mapper.tsv](target-service-mapper.tsv)。

| 方案 | 目标服务 | 职责 | 依赖 Mapper |
|---|---|---|---|
| P1 | `product.service.impl.GoodsServiceImpl` | 商品读写、提交审核、修订 | GoodsMappers.GoodsMapper GoodsMappers.GoodsRevisionMapper GoodsMappers.SkuMapper GoodsMappers.SkuBarcodeMapper GoodsMappers.BundleGroupMapper GoodsMappers.BundleChoiceMapper GoodsMappers.ServiceDefinitionMapper GoodsMappers.FulfillmentRequirementMapper |
| P1 | `product.service.impl.CategoryServiceImpl` | 平台类目、标准品 | GoodsMappers.CategoryMapper GoodsMappers.StandardGoodsMapper |
| P1 | `product.service.impl.SpecLibraryServiceImpl` | 规格库 | SpecMappers.SpecDimMapper SpecMappers.SpecValueMapper SpecMappers.SpecUsageMapper |
| P1 | `product.service.impl.StoreCatalogServiceImpl` | 门店分类、目录、上下架、门店价 | CatalogMappers.StoreCategoryMapper CatalogMappers.StoreCatalogMapper CatalogMappers.CatalogItemMapper CatalogMappers.CatalogItemSkuMapper CatalogMappers.CatalogScheduleMapper CatalogMappers.StoreSkuMapper |
| P1 | `product.service.impl.SellableServiceImpl` | 可售量、锁量、限量估清 | CatalogMappers.StoreSkuMapper CatalogMappers.StockLockMapper CatalogMappers.SalesQuotaMapper CatalogMappers.SellableRuleMapper |
| T1 | `trade.service.impl.CartServiceImpl` | 购物车 | OrderMappers.CartMapper OrderMappers.CartItemMapper |
| T0 | `trade.service.impl.PricingDefinitionServiceImpl` | 计价定义（模板、门店配置、费用、运费、改价权限） | QuoteMappers.PricingDefinitionMapper |
| T0 | `trade.service.impl.PriceQuoteServiceImpl` | 报价唯一存取：存、取、取代、确认、消费 | QuoteMappers.PriceQuoteMapper QuoteMappers.PriceQuoteLineMapper QuoteMappers.PriceQuoteAllocationMapper |
| T1 | `trade.service.impl.OrderPlacementServiceImpl` | 统一开单（经 OrderLineAssembler 组装行） | OrderMappers.OrderMapper OrderMappers.SubOrderMapper OrderMappers.ItemMapper OrderMappers.ItemComponentMapper OrderMappers.BusinessDayMapper |
| T1 | `trade.service.impl.OfflineDraftServiceImpl` | 离线草稿转正 | OrderMappers.OfflineDraftMapper |
| T7 | `trade.service.impl.OrderStateServiceImpl` | 主单/子单状态迁移唯一入口（经 OrderMachine） | OrderMappers.OrderMapper OrderMappers.SubOrderMapper |
| T1 | `trade.service.impl.OrderQueryServiceImpl` | 订单读（列表、详情） | OrderMappers.OrderMapper OrderMappers.SubOrderMapper OrderMappers.ItemMapper OrderMappers.ItemComponentMapper |
| T2 | `trade.service.impl.PaymentServiceImpl` | 收款：发起、回执、线下确认、结清、冲正 | PaymentMappers.PaymentMapper PaymentMappers.PaymentRedemptionItemMapper |
| T2 | `trade.service.impl.SplitPaymentServiceImpl` | 分摊（AA） | PaymentMappers.SplitPlanMapper PaymentMappers.SplitShareMapper |
| T4 | `trade.service.impl.AfterSaleApplyServiceImpl` | 售后申请与审核 | AfterSaleMappers.AfterSaleMapper AfterSaleMappers.AfterSaleItemMapper |
| T4 | `trade.service.impl.RefundExecutionServiceImpl` | 退款义务执行与重试 | AfterSaleMappers.RefundObligationMapper AfterSaleMappers.AfterSaleMapper |
| T3 | `trade.service.impl.FulfillmentServiceImpl` | 履约单与单元：发货、自提、堂食、服务 | FulfillmentMappers.FulfillmentMapper FulfillmentMappers.FulfillmentUnitMapper |
| T3 | `trade.service.impl.ExecutionServiceImpl` | 执行记录（谁何时做了哪一份） | FulfillmentMappers.ExecutionMapper FulfillmentMappers.FulfillmentUnitMapper |
| T6 | `trade.service.impl.VisitServiceImpl` | 到店单：开台/接待、并台拆台、冻结、结清 | VisitMappers.VisitMapper VisitMappers.VisitLineMapper VisitMappers.VisitAttendeeMapper |
| T6 | `trade.service.impl.AppointmentServiceImpl` | 预约单：预约、改约、到店、爽约 | AppointmentMappers.AppointmentMapper AppointmentMappers.AppointmentItemMapper AppointmentMappers.AppointmentRevisionMapper AppointmentMappers.AppointmentCommandMapper |
| R5 | `merchant.booking.service.impl.ResourceServiceImpl` | 资源、班表、技能 | BookingMappers.ResourceMapper BookingMappers.ScheduleRuleMapper BookingMappers.PersonnelSkillMapper BookingMappers.ResourceBucketMapper |
| R5 | `merchant.booking.service.impl.BookingServiceImpl` | 资源占用：预留、确认、释放 | BookingMappers.BookingMapper BookingMappers.BookingUnitMapper BookingMappers.BookingSegmentMapper BookingMappers.ResourceBucketMapper |
| R6 | `commerce.service.impl.ChannelConnectionServiceImpl` | 渠道账号、连接、映射、同步范围 | ChannelMappers.AccountMapper ChannelMappers.ConnectionMapper ChannelMappers.ResourceMappingMapper ChannelMappers.CatalogScopeMapper |
| R6 | `commerce.service.impl.ChannelOrderServiceImpl` | 渠道订单导入与履约同步 | ChannelMappers.OrderMapper |
| R6 | `community.service.impl.CommunityGroupServiceImpl` | 社区团购：自提点、团期、到货批次 | CommunityMappers.PickupPointMapper CommunityMappers.PeriodMapper CommunityMappers.ArrivalBatchMapper |
| R6 | `marketing.group.service.impl.RfqServiceImpl` | 求购与报价 | RfqMappers.RequestMapper RfqMappers.RequestInterestMapper RfqMappers.QuoteMapper |

69 张表中由目标服务覆盖 69 张，全部覆盖。

## 4 现有服务 → 目标 Mapper（迁移依赖）

现有服务里直接碰交易表的 314 个；重写时它们要改用的目标 Mapper 与要搬走的旧表见 [service-migration.tsv](service-migration.tsv)。按目标 Mapper 看（被多少个现有服务依赖，即迁移面）：

| 目标 Mapper | 表 | 依赖它的现有服务数 | 其中最大的 |
|---|---|---:|---|
| `OrderMappers.SubOrderMapper` | `ord_sub_order` | 106 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`AfterSaleServiceImpl`(2038) |
| `OrderMappers.ItemMapper` | `ord_item` | 74 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`AfterSaleServiceImpl`(2038) |
| `OrderMappers.OrderMapper` | `ord_order` | 71 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`MerchantOrderServiceImpl`(1674) |
| `AfterSaleMappers.AfterSaleMapper` | `ord_after_sale` | 59 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`AfterSaleServiceImpl`(2038) |
| `FulfillmentMappers.FulfillmentMapper` | `ord_fulfillment` | 48 | `OrderServiceImpl`(5802)、`AfterSaleServiceImpl`(2038)、`MerchantOrderServiceImpl`(1674) |
| `GoodsMappers.GoodsMapper` | `prd_goods` | 38 | `MerchantGoodsServiceImpl`(4352)、`SpecLibraryServiceImpl`(1863)、`GoodsServiceImpl`(1019) |
| `GoodsMappers.SkuMapper` | `prd_sku` | 31 | `MerchantGoodsServiceImpl`(4352)、`SpecLibraryServiceImpl`(1863)、`ConfigRevisionServiceImpl`(1045) |
| `CatalogMappers.StoreSkuMapper` | `prd_store_sku` | 25 | `MerchantGoodsServiceImpl`(4352)、`SpecLibraryServiceImpl`(1863)、`GoodsServiceImpl`(1019) |
| `AfterSaleMappers.AfterSaleItemMapper` | `ord_after_sale_item` | 23 | `CheckoutServiceImpl`(2047)、`KitchenTaskServiceImpl`(1851)、`IndustryFulfillmentServiceImpl`(1280) |
| `VisitMappers.VisitLineMapper` | `ord_visit_line` | 21 | `KitchenTaskServiceImpl`(1851)、`DiningOrderServiceImpl`(1732)、`CheckServiceImpl`(1693) |
| `QuoteMappers.PriceQuoteAllocationMapper` | `ord_price_quote_allocation` | 19 | `PointsOrderPlacementCoordinatorImpl`(675)、`StoreOrderServiceImpl`(599)、`EntitlementServiceOrderServiceImpl`(431) |
| `ChannelMappers.OrderMapper` | `chn_order` | 17 | `MerchantOrderServiceImpl`(1674)、`IndustryFulfillmentServiceImpl`(1280)、`RetailChannelOrderServiceImpl`(982) |
| `PaymentMappers.PaymentMapper` | `ord_payment` | 15 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`ManualServiceAdmissionServiceImpl`(1203) |
| `AfterSaleMappers.RefundObligationMapper` | `ord_refund_obligation` | 14 | `CheckoutServiceImpl`(2047)、`ManualServiceAdmissionServiceImpl`(1203)、`ChannelAfterSaleServiceImpl`(1158) |
| `ChannelMappers.ResourceMappingMapper` | `chn_resource_mapping` | 13 | `ChannelRedemptionServiceImpl`(1392)、`ChannelAvailabilityServiceImpl`(1057)、`ConfigRevisionServiceImpl`(1045) |
| `QuoteMappers.PriceQuoteMapper` | `ord_price_quote` | 13 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`GroupServiceImpl`(1245) |
| `CatalogMappers.StockLockMapper` | `prd_stock_lock` | 13 | `MerchantGoodsServiceImpl`(4352)、`ExecutionStockRetentionCoordinatorImpl`(765)、`StockPortImpl`(631) |
| `OrderMappers.CartMapper` | `ord_cart` | 11 | `KitchenTaskServiceImpl`(1851)、`DiningOrderServiceImpl`(1732)、`CheckServiceImpl`(1693) |
| `SpecMappers.SpecDimMapper` | `prd_spec_dim` | 11 | `SpecLibraryServiceImpl`(1863)、`ConfigRevisionServiceImpl`(1045)、`RecipeServiceImpl`(579) |
| `BookingMappers.BookingUnitMapper` | `rsv_booking_unit` | 10 | `PersonnelServiceImpl`(561)、`ResourceCommandServiceImpl`(534)、`ResourceBookingServiceImpl`(471) |
| `BookingMappers.ResourceBucketMapper` | `rsv_resource_bucket` | 9 | `PersonnelServiceImpl`(561)、`ResourceBookingServiceImpl`(471)、`ScheduleServiceImpl`(358) |
| `ChannelMappers.AccountMapper` | `chn_account` | 8 | `ChannelAuthorizationServiceImpl`(1016)、`ChannelConnectionServiceImpl`(769)、`CatalogPersistence`(679) |
| `SpecMappers.SpecValueMapper` | `prd_spec_value` | 8 | `SpecLibraryServiceImpl`(1863)、`ConfigRevisionServiceImpl`(1045)、`RecipeServiceImpl`(579) |
| `RfqMappers.QuoteMapper` | `rfq_quote` | 8 | `OrderServiceImpl`(5802)、`CheckoutServiceImpl`(2047)、`GroupServiceImpl`(1245) |
| `OrderMappers.ItemComponentMapper` | `ord_item_component` | 7 | `KitchenTaskServiceImpl`(1851)、`DiningOrderServiceImpl`(1732)、`ProductionConsumptionServiceImpl`(1343) |
| `QuoteMappers.PricingDefinitionMapper` | `ord_pricing_definition` | 7 | `LogisticsServiceImpl`(641)、`PricingPublicationPolicy`(567)、`PricingManualAdjustmentServiceImpl`(408) |
| `VisitMappers.VisitMapper` | `ord_visit` | 7 | `KitchenTaskServiceImpl`(1851)、`CheckServiceImpl`(1693)、`CheckCartServiceImpl`(1195) |
| `SpecMappers.SpecUsageMapper` | `prd_spec_usage` | 7 | `SpecLibraryServiceImpl`(1863)、`SpecTemplateBook`(414)、`OptionGroupServiceImpl`(383) |
| `CatalogMappers.CatalogItemMapper` | `prd_catalog_item` | 6 | `MerchantGoodsServiceImpl`(4352)、`GoodsServiceImpl`(1019)、`GoodsQueryPortImpl`(598) |
| `GoodsMappers.CategoryMapper` | `prd_category` | 6 | `SpecLibraryServiceImpl`(1863)、`PayModeServiceImpl`(147)、`CategoryUsagePortImpl`(145) |
| `BookingMappers.BookingMapper` | `rsv_booking` | 6 | `ResourceCommandServiceImpl`(534)、`ResourceBookingServiceImpl`(471)、`ResourceBookingPortImpl`(222) |
| `BookingMappers.ResourceMapper` | `rsv_resource` | 6 | `ResourceBookingServiceImpl`(471)、`ResourceAdmissionServiceImpl`(241)、`ResourceCandidatesPortImpl`(217) |
| `ChannelMappers.ConnectionMapper` | `chn_connection` | 5 | `ChannelConnectionServiceImpl`(769)、`CatalogPersistence`(679)、`IndustryChannelOrderStore`(626) |
| `CommunityMappers.PickupPointMapper` | `cmt_pickup_point` | 5 | `CommunityAdminServiceImpl`(1601)、`CommunityServiceImpl`(822)、`CommunityQueryPortImpl`(250) |
| `OrderMappers.CartItemMapper` | `ord_cart_item` | 5 | `OrderServiceImpl`(5802)、`CheckCartServiceImpl`(1195)、`DiningChannelSourceStore`(826) |
| `CatalogMappers.StoreCatalogMapper` | `prd_store_catalog` | 5 | `CatalogServiceImpl`(798)、`MenuServiceImpl`(590)、`StoreSalesCatalogServiceImpl`(279) |
| `BookingMappers.ScheduleRuleMapper` | `rsv_schedule_rule` | 5 | `ResourceBookingServiceImpl`(471)、`ResourceAdmissionServiceImpl`(241)、`ResourceCandidatesPortImpl`(217) |
| `FulfillmentMappers.ExecutionMapper` | `ord_execution` | 4 | `OrderServiceImpl`(5802)、`ManualServiceAdmissionServiceImpl`(1203)、`ServiceExecutionServiceImpl`(820) |
| `QuoteMappers.PriceQuoteLineMapper` | `ord_price_quote_line` | 4 | `StoreOrderServiceImpl`(599)、`PricingQuoteServiceImpl`(359)、`StoreOrderSettlementServiceImpl`(282) |
| `GoodsMappers.BundleChoiceMapper` | `prd_bundle_choice` | 4 | `ConfigRevisionServiceImpl`(1045)、`ModifierServiceImpl`(297)、`BundleServiceImpl`(276) |
| `CatalogMappers.StoreCategoryMapper` | `prd_store_category` | 4 | `MenuCompositionSource`(363)、`InvManagedServiceImpl`(340)、`StoreCategoryServiceImpl`(322) |
| `ChannelMappers.CatalogScopeMapper` | `chn_catalog_scope` | 3 | `ChannelAvailabilityServiceImpl`(1057)、`CatalogPersistence`(679)、`ChannelStatisticsServiceImpl`(239) |
| `GoodsMappers.FulfillmentRequirementMapper` | `prd_fulfillment_requirement` | 3 | `ServiceDefinitionPortImpl`(308)、`StationServiceImpl`(245)、`StationPublicationSource`(72) |
| `GoodsMappers.GoodsRevisionMapper` | `prd_goods_revision` | 3 | `MerchantGoodsServiceImpl`(4352)、`GoodsRevisionServiceImpl`(355)、`RetailProductSourcePortImpl`(148) |
| `GoodsMappers.ServiceDefinitionMapper` | `prd_service_definition` | 3 | `MerchantGoodsServiceImpl`(4352)、`ServiceDefinitionPortImpl`(308)、`ServiceProductFactsPortImpl`(49) |
| `OrderMappers.BusinessDayMapper` | `ord_business_day` | 2 | `BusinessCloseServiceImpl`(1317)、`DiningReportFactsPortAdapter`(219) |
| `FulfillmentMappers.FulfillmentUnitMapper` | `ord_fulfillment_unit` | 2 | `IndustryFulfillmentServiceImpl`(1280)、`ServiceExecutionServiceImpl`(820) |
| `VisitMappers.VisitAttendeeMapper` | `ord_visit_attendee` | 2 | `CheckServiceImpl`(1693)、`CheckCartServiceImpl`(1195) |
| `GoodsMappers.BundleGroupMapper` | `prd_bundle_group` | 2 | `BundleServiceImpl`(276)、`BundlePublicationSource`(98) |
| `CatalogMappers.SalesQuotaMapper` | `prd_sales_quota` | 2 | `SalesRestrictionServiceImpl`(273)、`SalesQuotaClaimServiceImpl`(247) |
| `BookingMappers.PersonnelSkillMapper` | `rsv_personnel_skill` | 2 | `ResourceAdmissionServiceImpl`(241)、`PersonnelFactsPortImpl`(105) |
| `CommunityMappers.ArrivalBatchMapper` | `cmt_arrival_batch` | 1 | `DispatchServiceImpl`(406) |
| `CommunityMappers.PeriodMapper` | `cmt_period` | 1 | `PeriodServiceImpl`(301) |
| `AppointmentMappers.AppointmentMapper` | `ord_appointment` | 1 | `AppointmentPersistence`(246) |
| `AppointmentMappers.AppointmentCommandMapper` | `ord_appointment_command` | 1 | `AppointmentPersistence`(246) |
| `AppointmentMappers.AppointmentItemMapper` | `ord_appointment_item` | 1 | `AppointmentPersistence`(246) |
| `AppointmentMappers.AppointmentRevisionMapper` | `ord_appointment_revision` | 1 | `AppointmentPersistence`(246) |
| `PaymentMappers.PaymentRedemptionItemMapper` | `ord_payment_redemption_item` | 1 | `ChannelRedemptionServiceImpl`(1392) |
| `PaymentMappers.SplitPlanMapper` | `ord_split_plan` | 1 | `BusinessShareServiceImpl`(917) |
| `CatalogMappers.CatalogItemSkuMapper` | `prd_catalog_item_sku` | 1 | `MenuCompositionSource`(363) |
| `CatalogMappers.CatalogScheduleMapper` | `prd_catalog_schedule` | 1 | `MenuServiceImpl`(590) |
| `CatalogMappers.SellableRuleMapper` | `prd_sellable_rule` | 1 | `StockSyncServiceImpl`(337) |
| `GoodsMappers.StandardGoodsMapper` | `prd_standard_goods` | 1 | `SpuStdServiceImpl`(324) |
| `RfqMappers.RequestMapper` | `rfq_request` | 1 | `GroupServiceImpl`(1245) |
| `RfqMappers.RequestInterestMapper` | `rfq_request_interest` | 1 | `GroupServiceImpl`(1245) |
| `BookingMappers.BookingSegmentMapper` | `rsv_booking_segment` | 1 | `ResourceOccupationGuard`(97) |

没有现有服务碰的设计表 3 张（重写后由目标服务新建使用）：ord_offline_draft, ord_split_share, prd_sku_barcode。

**改动最大的现有服务**（重写后要依赖的目标 Mapper 最多）

| 现有服务 | 行数 | 目标 Mapper 数 | 并入的旧表数 | 移出的表数 |
|---|---:|---:|---:|---:|
| `trade.service.impl.ManualExecutionSourceReader` | 491 | 10 | 9 | 3 |
| `trade.service.impl.ManualServiceAdmissionServiceImpl` | 1203 | 10 | 9 | 6 |
| `trade.service.impl.OrderServiceImpl` | 5802 | 10 | 8 | 4 |
| `trade.service.impl.CheckoutServiceImpl` | 2047 | 9 | 7 | 3 |
| `trade.service.impl.PosActivityEffectServiceImpl` | 109 | 9 | 2 | 1 |
| `trade.service.impl.StoreOrderServiceImpl` | 599 | 9 | 2 | 2 |
| `trade.service.impl.StoreOrderSettlementServiceImpl` | 282 | 9 | 3 | 1 |
| `food.service.impl.BusinessShareServiceImpl` | 917 | 8 | 13 | 0 |
| `food.service.impl.CheckCartServiceImpl` | 1195 | 8 | 10 | 0 |
| `food.service.impl.KitchenTaskServiceImpl` | 1851 | 8 | 12 | 0 |
| `trade.order.refund.service.impl.RefundResultServiceImpl` | 219 | 8 | 6 | 1 |
| `trade.service.impl.IndustryFulfillmentServiceImpl` | 1280 | 8 | 6 | 2 |
| `food.assembler.FoodPrintDocumentAssembler` | 459 | 7 | 10 | 0 |
| `food.service.impl.CheckServiceImpl` | 1693 | 7 | 8 | 0 |
| `product.service.impl.MerchantGoodsServiceImpl` | 4352 | 7 | 0 | 0 |
