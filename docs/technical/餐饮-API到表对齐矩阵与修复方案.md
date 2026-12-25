# 餐饮 API → Controller → Service → Mapper → 库表 对齐矩阵与统一修复方案

> 状态：历史，2026-12-03 的快照，不再更新。现状看[餐饮流程总览](餐饮-流程总览.md)。
>
> 写这份时，点单、帐单、菜单都还在交易旧表；现在点餐过程在行业库，菜品与菜单并进 `prd_*`，餐饮自带的库存帐已退役。下面的端点数、句柄、表名和路径都不能再当现状用。正文与编号原样保留，因为别的文档引用到章节。
>
> | 要查 | 现在看 |
> |---|---|
> | §1–§3、[逐端点明细](餐饮-API到表对齐明细.tsv)：接口走到哪些代码和表 | 流程总览第 4 节；没有端调用的接口在第 6 节，只列名单，不列表 |
> | §1.1、§4：表在哪个库，旧表换成了哪张 | 流程总览「表在哪个库」 |
> | §5.1–§5.2：先修的错和 App 缺的接口 | 都已有接口：结账 SF-07，并台带菜 SF-05，清台 SF-01；还缺的在流程总览第 5 节 |
> | §5.3：跨库写有没有补偿 | [点餐表换行业库 §4](TDD-餐饮点餐表换行业库.md)，逐步的在[场景调用链](餐饮-场景调用链.md) |
> | §5.4–§5.5：搬表阶段 | 搬到行业库与商品表，不按这里的目标表；剩下的看[餐饮任务清单](餐饮-任务清单.md) |

> 2026-12-03 · 范围：`backend-plugins/shop-industry-food` 全部 `src/main`
> 配套：[餐饮-领域实体与交易库行业库设计](餐饮-领域实体与交易库行业库设计.md)（实体与设计表）、
> [交易库 n_trade_full 代码对齐方案](../../deploy/ume/v2-166-release/交易库n_trade_full-代码对齐方案.md)（F-0～F-5）、
> 逐端点明细 [餐饮-API到表对齐明细.tsv](餐饮-API到表对齐明细.tsv)（390 行，可直接筛选）。

## 1 结论

| 项 | 数 | 说明 |
|---|---|---|
| 对外端点 | **292** | `/biz` 260、`/mp` 29、`/ops` 3；另有 `/internal` 98（food-server 87 是独立部署时的镜像，food-commerce 11 是渠道单） |
| Controller | 66 | biz 54、mp 10、ops 1（不含 Internal*） |
| Mapper | 98 | 交易句柄 45、主库句柄 30、行业句柄 17、裸 JDBC 7（交易 2、行业 4、主库 1） |
| 碰到的表 | 114 | 行业库设计表 26，**交易旧表 `fnb_*` 86 张**（含库存服务的 6 张），其它 2（列别名误报） |
| 碰到交易库**设计表**（`n_trade_full` 的 `ord_*`/`prd_*`）的端点 | **0** | 餐饮自己的 SQL 一张设计交易表都不碰；订单、商品只经宿主 Port |
| 碰到交易旧表的端点 | 240 / 292 | 只碰行业库的 32；不碰餐饮库的 20（打印、报表走宿主） |
| 一个请求同时用「行业 + 交易/主库」两个句柄 | 129 | 跨库但不跨事务管理器的写，见 §4 P1-3 |
| App（pocket）在用的端点 | 19 | 全部能在服务端找到；见 §3 |

一句话：**行业库已对齐设计，交易侧整体还在旧表**。App 的「开台/桌况/订位」读写都落在行业库（已对齐），而「帐单/点单/结帐」全部落在 `n_trade_v2` 的 `fnb_check*`、`fnb_order_*` 旧表上，设计里的 `ord_visit`/`ord_visit_line`/`ord_item` 没有一行代码在用。

### 1.1 句柄与库

| 句柄 | 标记 | 现连 | 放哪些表 |
|---|---|---|---|
| industry | `IndustryTableMapper`、`ModuleDataSources.INDUSTRY_DATA_SOURCE` | `n_industry` | 27 张设计表（`FoodIndustryTables.NAMES`），全部在 06-n_industry.sql |
| trade | `TradeTableMapper`、`TRADE_DATA_SOURCE` | `n_trade_v2`（三业共用） | 菜品/菜单/帐单/批次/结帐/退菜等旧表 |
| primary | `BaseMapper`（`foodSqlSessionTemplate`） | 主库，目前也指向 `n_trade_v2` | 库存、配方、日结、设备身份、桌码、顾客会话、操作日志 |
| 裸 JDBC | 构造器注入 `DataSource` | 见右 | `FoodBusinessOperationsMapper`/`ServiceFormMapper`→trade；`FoodIndustryOperationsMapper`/`FoodKdsMapper`/`FoodStationRuntimeMapper`/`ServiceEntitlementMapper`→industry；`OfflineDraftMapper`→primary |

### 1.2 方法与局限

静态追踪：解析全部 Java，从 `@RestController` 的映射方法出发，沿「本类辅助方法 + 字段调用」递归 6 层，接口取 food-core 的实现（排除 `Remote*`），Mapper 的表取 `@TableName` 与 SQL 字符串。
得到的是**可达上界**：分支里才走到的 Mapper 也算在内（例如 `saveSeats` 会把 `FoodBusinessOperationsMapper` 拉进来），读和写不分。要精确到「这一端点写了哪几张表」，看 TSV 后再读那条服务方法。

## 2 按 Controller 汇总

「交易旧表（簇）」的簇名即 `餐饮交易库旧表-设计去向.tsv` 的「分组」，决定它搬到哪张设计表；数字是该簇里被碰到的表数。

| 端 | Controller | 端点 | App | Service（主） | Mapper → 句柄 | 行业库表 | 交易旧表（簇） | 宿主/其它 |
|---|---|---|---|---|---|---|---|---|
| biz | `BizBottleCustodyController` | 5 |  | BottleCustodyService | 2 个：industry2 | fnb_custody, fnb_custody_movement | — |  |
| biz | `BizBundleController` | 4 |  | BundleService, CatalogCurrencyService | 4 个：primary1 trade3 | — | 4 张：catalog_product3 audit1 |  |
| biz | `BizBusinessCloseController` | 9 |  | BusinessCloseService | 17 个：industry5 primary4 trade8 | fnb_capacity_claim, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket 等13 | 27 张：dining_visit5 order4 cart_checkout3 payment_cash2 after_sale2 close_settlement2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizBusinessOperationsController` | 43 |  | BusinessCommandJournal, BusinessOperationsService, CatalogService 等27 | 30 个：industry12 primary2 trade16 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等16 | 34 张：dining_visit8 order6 cart_checkout4 catalog_sellable4 after_sale2 customer_organization1 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizBusinessReturnApprovalController` | 3 |  | BusinessReturnApprovalService, CheckBusinessGuardService | 6 个：trade6 | fnb_queue_ticket, fnb_reservation | 23 张：dining_visit5 order3 after_sale3 cart_checkout3 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizBusinessReturnController` | 3 |  | BusinessReturnService, CheckBusinessGuardService | 9 个：primary1 trade8 | fnb_queue_ticket, fnb_reservation | 24 张：order5 dining_visit5 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizBusinessShareController` | 4 |  | BusinessShareService, CheckBusinessGuardService | 7 个：trade7 | fnb_queue_ticket, fnb_reservation | 24 张：dining_visit5 order4 after_sale3 cart_checkout3 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizCartController` | 6 |  | CatalogService, CheckBusinessGuardService, CheckCartService 等9 | 15 个：industry6 primary2 trade7 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等14 | 26 张：dining_visit6 cart_checkout4 order3 after_sale2 catalog_sellable2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizCatalogController` | 1 | 1 | CatalogService, ConfigRevisionService, SalesRestrictionService 等4 | 6 个：industry3 trade3 | fnb_service_calendar, ind_config_revision, ind_store_policy | 3 张：catalog_sellable3 |  |
| biz | `BizCheckActionController` | 1 |  | CheckService | 2 个：primary1 trade1 | — | 8 张：dining_visit3 order2 after_sale1 audit1 cart_checkout1 |  |
| biz | `BizCheckController` | 6 | 5 | CheckBusinessGuardService, CheckService, StoreOperationService 等4 | 12 个：industry7 primary2 trade3 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等15 | 23 张：dining_visit6 order3 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizCheckSeatController` | 1 | 1 | CheckBusinessGuardService, CheckService, TableResourceLocks | 11 个：industry6 primary2 trade3 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等15 | 23 张：dining_visit6 order3 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizConfigRevisionController` | 8 |  | BundlePublicationSource, CatalogCurrencyService, ConfigRevisionService 等9 | 19 个：industry2 primary4 trade13 | fnb_station, ind_config_revision, ind_store_policy | 17 张：catalog_product10 inventory3 catalog_sellable2 audit1 channel1 |  |
| biz | `BizCourseController` | 4 |  | FoodStationRuntimeService, KitchenTaskService, ProductionConsumptionService | 11 个：industry5 primary3 trade3 | fnb_course, fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket 等5 | 11 张：order4 dining_visit3 inventory2 after_sale1 cart_checkout1 |  |
| biz | `BizDiningBatchQueryController` | 1 |  | DiningBatchQueryService | 1 个：trade1 | — | 6 张：dining_visit3 order2 order_binding1 |  |
| biz | `BizDiningDeliveryController` | 2 |  | CheckCartService, DiningDeliveryService | 3 个：trade3 | — | 5 张：cart_checkout3 order_binding1 order1 |  |
| biz | `BizDiningHandoverController` | 3 |  | KitchenTaskService, ProductionConsumptionService | 11 个：industry3 primary3 trade5 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, ind_config_revision | 9 张：order4 after_sale2 inventory2 order_binding1 |  |
| biz | `BizDiningIdentityController` | 6 |  | DiningIdentityService | 5 个：primary4 trade1 | — | 11 张：platform_identity4 dining_visit3 order2 after_sale1 cart_checkout1 |  |
| biz | `BizDiningPickupVerificationController` | 2 |  | DiningPickupVerificationService, KitchenTaskService | 7 个：industry3 trade4 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, ind_config_revision | 4 张：order3 order_binding1 |  |
| biz | `BizDiningPricingController` | 3 |  | CheckCartService, DiningPricingService | 2 个：trade2 | — | 4 张：cart_checkout2 order_binding1 order1 |  |
| biz | `BizDiningReportController` | 4 |  | DiningReportService | — | — | — | 宿主 shop-report |
| biz | `BizDiningReportExportController` | 3 |  | DiningReportService | — | — | — | 宿主 shop-gateway 报表导出 |
| biz | `BizDiningReturnController` | 1 |  | DiningReturnService | 2 个：trade2 | — | 2 张：after_sale2 |  |
| biz | `BizDishController` | 3 |  | CatalogCurrencyService, DishService | 5 个：primary1 trade4 | — | 5 张：catalog_product4 audit1 |  |
| biz | `BizFoodKdsController` | 5 |  | FoodDeviceRefresh, FoodKdsService, FoodKdsStreamTransport | 1 个：industry1 | fnb_kds_subscription, fnb_station, ind_store_device | — |  |
| biz | `BizFoodReturnStockController` | 1 |  | FoodReturnStockService | 1 个：primary1 | — | 3 张：inventory2 return_inventory1 | FoodLocalStockPortImpl → 主库 fnb_stock_reservation(_item) |
| biz | `BizFoodStationRuntimeController` | 4 |  | FoodDeviceRefresh, FoodKdsService, FoodStationRuntimeService | 2 个：industry2 | fnb_kds_subscription, fnb_kds_voice_command, fnb_station, ind_store_device | — |  |
| biz | `BizFoodStockController` | 10 |  |  | — | — | 4 张：inventory4 | FoodStockManagementServiceImpl → 主库 fnb_stock_balance/movement/command；FoodStockManagementServiceImpl → 主库 fnb_stock_item |
| biz | `BizFoodStockReservationController` | 1 |  |  | — | — | 2 张：inventory2 | FoodLocalStockPortImpl → 主库 fnb_stock_reservation(_item) |
| biz | `BizFoodStockSyncController` | 9 |  | FoodStockReconciliationService, FoodStockSyncPublisher, FoodStockSyncService | 9 个：primary9 | — | 9 张：stock_sync5 inventory3 audit1 |  |
| biz | `BizKitchenReturnController` | 2 |  | FoodStationRuntimeService, KitchenReturnService, KitchenTaskService 等4 | 13 个：industry3 primary4 trade6 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, ind_config_revision | 9 张：order4 after_sale2 inventory2 audit1 |  |
| biz | `BizKitchenTaskController` | 11 |  | FoodStationRuntimeService, KitchenTaskService, ProductionConsumptionService | 9 个：industry4 primary3 trade2 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, ind_config_revision | 5 张：order3 inventory2 |  |
| biz | `BizMenuChannelBindingController` | 4 |  | MenuChannelAuthorityPort, MenuChannelBindingService | 4 个：primary1 trade3 | — | 4 张：catalog_sellable2 channel1 audit1 |  |
| biz | `BizMenuController` | 6 |  | CatalogCurrencyService, MenuChannelAuthorityPort, MenuCompositionSource 等4 | 12 个：industry1 primary1 trade10 | ind_store_policy | 13 张：catalog_sellable9 audit1 catalog_product1 inventory1 channel1 |  |
| biz | `BizModifierController` | 3 |  | CatalogCurrencyService, ModifierService | 3 个：primary1 trade2 | — | 3 张：catalog_product2 audit1 |  |
| biz | `BizOptionGroupController` | 4 |  | CatalogCurrencyService, OptionGroupService | 6 个：primary1 trade5 | — | 6 张：catalog_product5 audit1 |  |
| biz | `BizOrderBatchController` | 3 |  | CatalogService, CheckBusinessGuardService, CheckCartService 等13 | 21 个：industry5 primary2 trade14 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等13 | 30 张：order6 dining_visit5 cart_checkout4 catalog_sellable4 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizPrintConfigurationController` | 3 |  |  | — | — | — | 宿主 shop-core 打印（主库 prn_*） |
| biz | `BizPrintDeviceController` | 5 |  |  | — | — | — | 宿主 shop-core 打印（主库 prn_*） |
| biz | `BizPrintJobController` | 5 |  | CheckCollaborationService, FoodPrintDocumentAssembler, FoodPrintService 等4 | 9 个：industry2 trade7 | fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket, fnb_reservation 等5 | 23 张：dining_visit5 order4 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 | 宿主 shop-core 打印（主库 prn_*） |
| biz | `BizProductionConsumptionController` | 6 |  | ProductionConsumptionService, ProductionSourceQuery | 10 个：industry4 primary4 trade2 | fnb_kitchen_event, fnb_kitchen_task, fnb_kitchen_ticket, ind_config_revision | 6 张：order3 inventory2 return_inventory1 |  |
| biz | `BizQueueController` | 9 |  | CheckService, FoodDeviceRefresh, QueueNotificationLifecycle 等6 | 12 个：industry7 primary2 trade3 | fnb_queue_ticket, fnb_reservation, fnb_reservation_table, fnb_table 等8 | 23 张：dining_visit6 order3 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizRecipeController` | 4 |  | CatalogCurrencyService, RecipeService | 6 个：primary4 trade2 | — | 6 张：inventory3 catalog_product2 audit1 |  |
| biz | `BizReservationController` | 7 | 5 | CheckService, ReservationPreorderLifecycle, ReservationService 等7 | 14 个：industry8 primary2 trade4 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等15 | 26 张：dining_visit8 order3 cart_checkout3 after_sale2 customer_organization1 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizSalesRestrictionController` | 2 | 2 | SalesRestrictionService | 3 个：industry1 primary1 trade1 | ind_store_policy | 2 张：catalog_sellable1 audit1 |  |
| biz | `BizServiceCalendarController` | 1 |  | StoreOperationService | 3 个：industry2 primary1 | fnb_service_calendar, ind_store_policy | 1 张：audit1 |  |
| biz | `BizServiceEntitlementController` | 6 |  | BusinessCommandJournal, CatalogCurrencyService, CheckCartService 等6 | 7 个：industry3 trade4 | fnb_banquet_attendance_confirmation, fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket 等14 | 27 张：dining_visit8 cart_checkout4 order3 after_sale2 customer_organization1 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| biz | `BizSettlementController` | 1 |  | DiningCheckoutService | 2 个：trade2 | — | 3 张：after_sale1 checkout1 order1 |  |
| biz | `BizStationController` | 6 | 1 | StationService | 3 个：industry1 primary1 trade1 | fnb_station, ind_store_policy | 2 张：catalog_product1 audit1 |  |
| biz | `BizStoreOperationPolicyController` | 2 | 1 | StoreOperationService | 2 个：industry1 primary1 | ind_store_policy | 1 张：audit1 |  |
| biz | `BizTableAreaController` | 4 | 1 | TableService | 2 个：industry1 primary1 | fnb_table, fnb_table_area, fnb_table_occupancy | 1 张：audit1 |  |
| biz | `BizTableController` | 6 | 2 | TableService | 4 个：industry3 primary1 | fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area 等5 | 1 张：audit1 |  |
| biz | `BizTableOperationController` | 1 |  | CheckService | 1 个：industry1 | fnb_table_operation | — |  |
| biz | `BizTableSharingController` | 1 |  | CheckService, StoreOperationService, TableResourceLocks | 10 个：industry6 primary2 trade2 | fnb_reservation, fnb_reservation_table, fnb_table, fnb_table_area 等7 | 10 张：dining_visit4 order2 platform_identity1 after_sale1 audit1 cart_checkout1 |  |
| biz | `BizTableTokenController` | 2 |  | DiningSessionService | 5 个：industry2 primary3 | fnb_table, fnb_table_area, fnb_table_occupancy | 3 张：platform_identity2 audit1 |  |
| mp | `MpCartController` | 4 |  | CatalogService, CheckBusinessGuardService, CheckCartService 等8 | 15 个：industry4 primary4 trade7 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等13 | 28 张：dining_visit6 cart_checkout4 order3 platform_identity3 after_sale2 catalog_sellable2 checkout1 notification1 order_binding1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| mp | `MpCatalogController` | 1 |  | CatalogService, ConfigRevisionService, SalesRestrictionService 等4 | 7 个：industry3 primary1 trade3 | fnb_service_calendar, ind_config_revision, ind_store_policy | 4 张：catalog_sellable3 platform_identity1 |  |
| mp | `MpDiningDeliveryController` | 2 |  | CheckCartService, DiningDeliveryService, DiningIdentityService | 6 个：industry1 primary1 trade4 | fnb_table_occupancy | 11 张：cart_checkout3 dining_visit3 order2 order_binding1 platform_identity1 after_sale1 |  |
| mp | `MpDiningDeviceSessionController` | 1 |  | DiningIdentityService | 4 个：primary4 | — | 4 张：platform_identity4 |  |
| mp | `MpDiningPricingController` | 3 |  | CheckCartService, DiningIdentityService, DiningPricingService | 5 个：industry1 primary1 trade3 | fnb_table_occupancy | 10 张：dining_visit3 cart_checkout2 order2 order_binding1 platform_identity1 after_sale1 |  |
| mp | `MpDiningReturnController` | 3 |  | CheckCartService, DiningIdentityService, DiningReturnService | 11 个：industry1 primary1 trade9 | fnb_table_occupancy | 13 张：order4 dining_visit3 cart_checkout2 after_sale2 order_binding1 platform_identity1 |  |
| mp | `MpDiningSessionController` | 2 |  | DiningSessionService | 5 个：industry2 primary3 | fnb_table, fnb_table_area, fnb_table_occupancy | 3 张：platform_identity2 audit1 |  |
| mp | `MpOfflineDraftController` | 6 |  | CheckCartService, DiningIdentityService, OfflineDraftService | 9 个：industry1 primary5 trade3 | fnb_table_occupancy | 18 张：platform_identity7 cart_checkout3 dining_visit3 order2 order_binding1 after_sale1 offline_receipt1 |  |
| mp | `MpOrderBatchController` | 2 |  | CatalogService, CheckBusinessGuardService, CheckCartService 等14 | 21 个：industry6 primary1 trade14 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等13 | 30 张：order6 dining_visit5 cart_checkout4 catalog_sellable4 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |
| mp | `MpSettlementController` | 5 |  | CheckBusinessGuardService, CheckCartService, DiningCheckoutService 等5 | 14 个：industry2 primary1 trade11 | fnb_queue_ticket, fnb_reservation, fnb_table_occupancy, ind_store_policy | 26 张：dining_visit5 cart_checkout4 order3 payment2 after_sale2 catalog_sellable2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 reservation1 |  |
| ops | `OpsFoodSupportController` | 3 |  | BusinessOperationsService, FoodSupportService | 2 个：industry1 trade1 | fnb_capacity_claim, fnb_kitchen_task, fnb_kitchen_ticket, fnb_queue_ticket 等12 | 22 张：dining_visit5 order3 cart_checkout3 after_sale2 checkout1 notification1 order_binding1 platform_identity1 operations1 audit1 idempotency1 payment1 reservation1 |  |

## 3 App 在用的 19 个端点

行业库表列为张数；交易旧表列为「张数 → 设计目标表」。

| App 调用 | Controller | Mapper(句柄) | 行业库表 | 交易旧表 → 设计去向 |
|---|---|---|---|---|
| `GET …/checks/{checkNo}` | `BizCheckController.getCheck` | CheckMapper(trade), SeatMapper(trade), TableOccupancyMapper(industry) | 1 | 8 张 → ord_after_sale, ord_cart, ord_item, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line |
| `PUT …/checks/{checkNo}/seats` | `BizCheckSeatController.saveSeats` | ActionLogMapper(primary), CheckMapper(trade), FoodBusinessOperationsMapper(trade), FoodIndustryOperationsMapper(industry), GuestSessionMapper(primary), ReservationTableMapper(industry), SeatMapper(trade), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry), TableOperationMapper(industry) | 15 | 23 张 → PROPOSED_SERVICE, PROPOSED_SHARED, guest_session, notify_message, ord_after_sale, ord_after_sale_item, ord_appointment_item, ord_cart, ord_item, ord_price_quote_allocation, ord_split_plan, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `POST …/checks/{checkNo}:clear` | `BizCheckController.clearCheck` | ActionLogMapper(primary), CheckMapper(trade), FoodBusinessOperationsMapper(trade), FoodIndustryOperationsMapper(industry), GuestSessionMapper(primary), ReservationTableMapper(industry), SeatMapper(trade), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry), TableOperationMapper(industry) | 15 | 23 张 → PROPOSED_SERVICE, PROPOSED_SHARED, guest_session, notify_message, ord_after_sale, ord_after_sale_item, ord_appointment_item, ord_cart, ord_item, ord_price_quote_allocation, ord_split_plan, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `POST …/checks/{checkNo}:transfer` | `BizCheckController.transferCheck` | ActionLogMapper(primary), CheckMapper(trade), FoodBusinessOperationsMapper(trade), GuestSessionMapper(primary), ReservationTableMapper(industry), SeatMapper(trade), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry), TableOperationMapper(industry) | 7 | 23 张 → PROPOSED_SERVICE, PROPOSED_SHARED, guest_session, notify_message, ord_after_sale, ord_after_sale_item, ord_appointment_item, ord_cart, ord_item, ord_price_quote_allocation, ord_split_plan, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `GET …/reservations/{reservationNo}` | `BizReservationController.get` | ReservationMapper(industry), ReservationTableMapper(industry) | 2 | — |
| `POST …/reservations/{reservationNo}:arrive` | `BizReservationController.arrive` | ActionLogMapper(primary), CheckMapper(trade), GuestSessionMapper(primary), ReservationMapper(industry), ReservationTableMapper(industry), SeatMapper(trade), StorePolicyMapper(industry), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry), TableOperationMapper(industry) | 7 | 10 张 → guest_session, ord_after_sale, ord_cart, ord_item, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `POST …/reservations/{reservationNo}:no-show` | `BizReservationController.noShow` | ActionLogMapper(primary), FoodBusinessOperationsMapper(trade), FoodIndustryOperationsMapper(industry), ReservationMapper(industry), ReservationTableMapper(industry), ServiceFormMapper(trade), TableAreaMapper(industry), TableMapper(industry) | 14 | 26 张 → PROPOSED_SERVICE, PROPOSED_SHARED, guest_session, mbr_organization, notify_message, ord_after_sale, ord_after_sale_item, ord_appointment_item, ord_cart, ord_item, ord_price_quote_allocation, ord_split_plan, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `GET …/stores/{storeNo}/catalog` | `BizCatalogController.read` | ConfigRevisionMapper(industry), MenuMapper(trade), MenuStoreMapper(trade), SalesRestrictionMapper(trade), ServiceCalendarMapper(industry), StorePolicyMapper(industry) | 3 | 3 张 → prd_sales_quota, prd_store_catalog |
| `GET …/stores/{storeNo}/checks` | `BizCheckController.listChecks` | CheckMapper(trade) | — | 7 张 → ord_after_sale, ord_cart, ord_item, ord_sub_order, ord_visit, ord_visit_line |
| `POST …/stores/{storeNo}/checks` | `BizCheckController.openCheck` | ActionLogMapper(primary), CheckMapper(trade), GuestSessionMapper(primary), ReservationTableMapper(industry), SeatMapper(trade), StorePolicyMapper(industry), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry), TableOperationMapper(industry) | 7 | 10 张 → guest_session, ord_after_sale, ord_cart, ord_item, ord_sub_order, ord_visit, ord_visit_attendee, ord_visit_line, sys_audit_log |
| `GET …/stores/{storeNo}/policy` | `BizStoreOperationPolicyController.getPolicy` | StorePolicyMapper(industry) | 1 | — |
| `GET …/stores/{storeNo}/reservations` | `BizReservationController.listReservations` | ReservationMapper(industry) | 1 | — |
| `POST …/stores/{storeNo}/reservations` | `BizReservationController.create` | ActionLogMapper(primary), ReservationMapper(industry), ReservationTableMapper(industry), TableAreaMapper(industry), TableMapper(industry), TableOccupancyMapper(industry) | 5 | 1 张 → sys_audit_log |
| `POST …/stores/{storeNo}/sales-restrictions` | `BizSalesRestrictionController.manage` | ActionLogMapper(primary), SalesRestrictionMapper(trade), StorePolicyMapper(industry) | 1 | 2 张 → prd_sales_quota, sys_audit_log |
| `GET …/stores/{storeNo}/sales-restrictions` | `BizSalesRestrictionController.list` | SalesRestrictionMapper(trade) | — | 1 张 → prd_sales_quota |
| `GET …/stores/{storeNo}/stations` | `BizStationController.listStations` | StationMapper(industry) | 2 | — |
| `GET …/stores/{storeNo}/table-areas` | `BizTableAreaController.listTableAreas` | TableAreaMapper(industry) | 3 | — |
| `GET …/stores/{storeNo}/tables` | `BizTableController.listTables` | TableMapper(industry) | 2 | — |
| `POST …/stores/{storeNo}/tables` | `BizTableController.createTable` | ActionLogMapper(primary), TableAreaMapper(industry), TableMapper(industry) | 3 | 1 张 → sys_audit_log |

App 侧要点：

- 桌台、桌区、订位、门店规则、出品站：**全在行业库，已对齐设计**，App 直接用不会因换库受影响。
- `GET checks/{c}`、`GET stores/{s}/checks`、`POST checks`、`:clear`、`:transfer`、`seats`：落 `fnb_check`/`fnb_seat`/`fnb_check_*_membership`，设计目标是 `ord_visit`/`ord_visit_attendee`/`ord_visit_line`。F-3 改表时**响应字段不能变**，App 不需要跟着改。
- 菜单 `catalog`、`sales-restrictions`：落 `fnb_menu*`、`fnb_sales_restriction`，设计目标是 `prd_store_catalog`、`prd_sales_quota`（F-2）。

## 4 交易旧表逐表去向

「用到的 Controller」是对外 66 个 Controller 中可达该表的个数，越大越是改造的公共底座。

| 簇 | 旧表 | 设计状态 | 目标 | Mapper(句柄) | 用到的 Controller |
|---|---|---|---|---|---|
| after_sale | `fnb_return` | DESIGN_TARGET | n_trade.ord_after_sale | BusinessSharePlanMapper(trade), CheckMapper(trade), FoodBusinessOperationsMapper(trade), ReturnItemMapper(trade), ReturnMapper(trade), SettlementMapper(trade) | 29 |
| after_sale | `fnb_return_amendment` | DESIGN_TARGET | n_trade.ord_after_sale | BusinessSharePlanMapper(trade), FoodReturnAmendmentMapper(trade) | 2 |
| after_sale | `fnb_return_item` | DESIGN_TARGET | n_trade.ord_after_sale_item | BusinessSharePlanMapper(trade), FoodBusinessOperationsMapper(trade), ReturnItemMapper(trade) | 21 |
| audit | `fnb_action_log` | PROPOSED_TARGET | n_common.sys_audit_log | ActionLogMapper(primary), FoodBusinessOperationsMapper(trade) | 37 |
| cart_checkout | `fnb_cart_delivery` | DESIGN_TARGET | n_trade.ord_cart | DiningDeliveryMapper(trade) | 2 |
| cart_checkout | `fnb_check_cart` | DESIGN_TARGET | n_trade.ord_cart | CheckCartMapper(trade), CheckMapper(trade), FoodBusinessOperationsMapper(trade), ServiceFormMapper(trade) | 27 |
| cart_checkout | `fnb_check_cart_item` | DESIGN_TARGET | n_trade.ord_cart_item | CheckCartItemMapper(trade) | 13 |
| cart_checkout | `fnb_fee_contract_claim` | DESIGN_TARGET | n_trade.ord_price_quote_allocation | FoodBusinessOperationsMapper(trade) | 17 |
| cart_checkout | `fnb_fee_source_binding` | DESIGN_TARGET | n_trade.ord_price_quote_allocation | FoodBusinessOperationsMapper(trade) | 17 |
| cart_checkout | `fnb_offline_draft` | DESIGN_TARGET | n_trade.ord_offline_draft | OfflineDraftMapper(primary) | 1 |
| catalog_product | `fnb_bundle` | DESIGN_TARGET | n_trade.prd_sku | BundleMapper(trade) | 2 |
| catalog_product | `fnb_bundle_choice` | DESIGN_TARGET | n_trade.prd_bundle_choice | BundleChoiceMapper(trade) | 2 |
| catalog_product | `fnb_bundle_group` | DESIGN_TARGET | n_trade.prd_bundle_group | BundleChoiceMapper(trade), BundleGroupMapper(trade) | 2 |
| catalog_product | `fnb_dish` | DESIGN_TARGET | n_trade.prd_goods | DishMapper(trade) | 3 |
| catalog_product | `fnb_dish_option_group` | DESIGN_TARGET | n_trade.prd_spec_usage | DishOptionGroupMapper(trade) | 3 |
| catalog_product | `fnb_modifier` | DESIGN_TARGET | n_trade|n_trade.prd_sku|prd_spec_value | ModifierMapper(trade) | 3 |
| catalog_product | `fnb_modifier_component` | DESIGN_TARGET | n_trade.prd_bundle_choice | ModifierComponentMapper(trade) | 2 |
| catalog_product | `fnb_option_group` | DESIGN_TARGET | n_trade.prd_spec_dim | MenuItemOptionGroupMapper(trade), OptionGroupMapper(trade) | 5 |
| catalog_product | `fnb_option_group_item` | DESIGN_TARGET | n_trade.prd_spec_value | OptionGroupItemMapper(trade) | 4 |
| catalog_product | `fnb_sku_station` | DESIGN_TARGET | n_trade.prd_fulfillment_requirement | SkuStationMapper(trade) | 2 |
| catalog_sellable | `fnb_menu` | DESIGN_TARGET | n_trade.prd_store_catalog | MenuMapper(trade), MenuStoreMapper(trade) | 10 |
| catalog_sellable | `fnb_menu_category` | DESIGN_TARGET | n_trade.prd_store_category | MenuCategoryMapper(trade), MenuItemMapper(trade), MenuItemOptionGroupMapper(trade), MenuItemSkuMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_context` | DESIGN_TARGET | n_trade.prd_store_catalog | MenuContextMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_exception` | DESIGN_TARGET | n_trade.prd_catalog_schedule | MenuExceptionMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_item` | DESIGN_TARGET | n_trade.prd_catalog_item | MenuItemMapper(trade), MenuItemOptionGroupMapper(trade), MenuItemSkuMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_item_option_group` | DESIGN_TARGET | n_trade.prd_catalog_item | MenuItemOptionGroupMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_item_sku` | DESIGN_TARGET | n_trade.prd_catalog_item_sku | MenuItemSkuMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_schedule` | DESIGN_TARGET | n_trade.prd_catalog_schedule | MenuScheduleMapper(trade) | 1 |
| catalog_sellable | `fnb_menu_store` | DESIGN_TARGET | n_trade.prd_store_catalog | MenuStoreMapper(trade) | 10 |
| catalog_sellable | `fnb_sales_quota_claim` | DESIGN_TARGET | n_trade.prd_stock_lock | SalesQuotaClaimMapper(trade) | 4 |
| catalog_sellable | `fnb_sales_restriction` | DESIGN_TARGET | n_trade.prd_sales_quota | SalesRestrictionMapper(trade) | 7 |
| channel | `fnb_menu_channel_binding` | DESIGN_TARGET | n_trade.chn_resource_mapping | MenuChannelBindingMapper(trade) | 3 |
| checkout | `fnb_settlement` | DESIGN_TARGET | n_trade.ord_visit | FoodBusinessOperationsMapper(trade), SettlementItemMapper(trade), SettlementMapper(trade) | 18 |
| close_settlement | `fnb_close_balance` | DESIGN_TARGET | n_settle.stl_settlement_line | CloseBalanceMapper(primary) | 1 |
| close_settlement | `fnb_close_run` | DESIGN_TARGET | n_settle.stl_settlement | CloseRunMapper(primary) | 1 |
| customer_organization | `fnb_business_organization` | DESIGN_TARGET | n_member.mbr_organization | ServiceFormMapper(trade) | 3 |
| dining_visit | `fnb_check` | DESIGN_TARGET | n_trade.ord_visit | CheckMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade), ServiceFormMapper(trade) | 26 |
| dining_visit | `fnb_check_batch_membership` | DESIGN_TARGET | n_trade.ord_visit_line | BusinessSharePlanMapper(trade), CheckMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade), ServiceFormMapper(trade) | 26 |
| dining_visit | `fnb_check_freeze` | DESIGN_TARGET | n_trade.ord_visit | FoodBusinessOperationsMapper(trade) | 17 |
| dining_visit | `fnb_check_line_membership` | DESIGN_TARGET | n_trade.ord_visit_line | BusinessSharePlanMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade), ServiceFormMapper(trade) | 18 |
| dining_visit | `fnb_seat` | DESIGN_TARGET | n_trade.ord_visit_attendee | SeatMapper(trade), ServiceFormMapper(trade) | 9 |
| dining_visit | `fnb_service_attendee` | DESIGN_TARGET | n_trade.ord_visit_attendee | ServiceFormMapper(trade) | 3 |
| dining_visit | `fnb_service_form` | DESIGN_TARGET | n_trade.ord_visit | CheckMapper(trade), FoodBusinessOperationsMapper(trade), ServiceFormMapper(trade) | 25 |
| dining_visit | `fnb_service_form_batch` | DESIGN_TARGET | n_trade.ord_visit | ServiceFormMapper(trade) | 3 |
| idempotency | `fnb_business_command` | PROPOSED_SHARED | — | FoodBusinessOperationsMapper(trade) | 17 |
| inventory | `fnb_production_consumption` | PROPOSED_TARGET | n_inventory.inv_production_operation | ProductionConsumptionMapper(primary) | 5 |
| inventory | `fnb_production_consumption_line` | PROPOSED_TARGET | n_inventory.inv_production_operation_line | ProductionConsumptionLineMapper(primary), ProductionConsumptionMapper(primary) | 5 |
| inventory | `fnb_recipe` | DESIGN_TARGET | n_inventory.inv_recipe | MenuItemSkuMapper(trade), RecipeMapper(primary) | 3 |
| inventory | `fnb_recipe_adjustment` | DESIGN_TARGET | n_inventory.inv_recipe_adjustment | RecipeAdjustmentMapper(primary) | 2 |
| inventory | `fnb_recipe_line` | DESIGN_TARGET | n_inventory.inv_recipe_line | RecipeLineMapper(primary) | 2 |
| inventory | `fnb_stock_balance` | PROPOSED_TARGET | n_inventory.inv_stock_balance | StockBalanceMapper(primary) | 2 |
| inventory | `fnb_stock_command` | PROPOSED_TARGET | n_inventory.inv_stock_operation | StockCommandMapper(primary) | 2 |
| inventory | `fnb_stock_item` | PROPOSED_TARGET | n_inventory|n_inventory.inv_item|inv_item_ref | StockItemMapper(primary) | 2 |
| inventory | `fnb_stock_movement` | PROPOSED_TARGET | n_inventory.inv_ledger | StockMovementMapper(primary) | 1 |
| inventory | `fnb_stock_reservation` | PROPOSED_TARGET | n_inventory.inv_reservation | StockReservationMapper(primary) | 2 |
| inventory | `fnb_stock_reservation_item` | PROPOSED_TARGET | n_inventory.inv_reservation_line | StockReservationItemMapper(primary) | 2 |
| notification | `fnb_queue_notice` | DESIGN_TARGET | n_service.notify_message | FoodBusinessOperationsMapper(trade) | 17 |
| offline_receipt | `fnb_offline_audit` | PROPOSED_TARGET | n_trade|n_platform|n_common.ord_offline_receipt|mch_store_device_lease|sys_audit_log | OfflineDraftMapper(primary) | 1 |
| operations | `fnb_operation_case` | PROPOSED_SERVICE | — | FoodBusinessOperationsMapper(trade) | 17 |
| order | `fnb_business_day` | DESIGN_TARGET | n_trade.ord_business_day | BusinessDayMapper(trade) | 1 |
| order | `fnb_core_line_allocation` | DESIGN_TARGET | n_trade.ord_item | CoreLineAllocationMapper(trade) | 9 |
| order | `fnb_order_batch` | DESIGN_TARGET | n_trade.ord_sub_order | BusinessSharePlanMapper(trade), CheckCartMapper(trade), CheckMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade), OrderBatchMapper(trade), OrderLineMapper(trade), ServiceFormMapper(trade) | 34 |
| order | `fnb_order_component` | DESIGN_TARGET | n_trade.ord_item_component | FoodProductionEvidenceMapper(primary), OrderComponentMapper(trade) | 10 |
| order | `fnb_order_line` | DESIGN_TARGET | n_trade.ord_item | BusinessSharePlanMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade), OrderLineMapper(trade), ServiceFormMapper(trade) | 25 |
| order | `fnb_order_modifier` | DESIGN_TARGET | n_trade.ord_item_component | OrderModifierMapper(trade) | 3 |
| order | `fnb_settlement_item` | DESIGN_TARGET | n_trade.ord_item | CheckMapper(trade), FoodBusinessOperationsMapper(trade), SettlementItemMapper(trade) | 25 |
| order_binding | `fnb_core_order_binding` | DESIGN_RETIRED | n_trade.ord_sub_order | CheckCartMapper(trade), CoreOrderBindingMapper(trade), DiningBatchQueryMapper(trade), FoodBusinessOperationsMapper(trade) | 26 |
| payment | `fnb_business_share_plan` | DESIGN_TARGET | n_trade.ord_split_plan | BusinessSharePlanMapper(trade), FoodBusinessOperationsMapper(trade) | 17 |
| payment | `fnb_charge_intent` | DESIGN_TARGET | n_trade.ord_payment | ChargeIntentMapper(trade) | 1 |
| payment_cash | `fnb_close_adjustment` | DESIGN_TARGET | n_pay.pay_exception | CloseAdjustmentMapper(primary) | 1 |
| payment_cash | `fnb_close_exception` | DESIGN_TARGET | n_pay.pay_exception | CloseExceptionMapper(primary) | 1 |
| platform_identity | `fnb_dining_device` | DESIGN_TARGET | n_platform.mch_store_device | DeviceMapper(primary) | 4 |
| platform_identity | `fnb_guest_session` | DESIGN_TARGET | n_platform.guest_session | FoodBusinessOperationsMapper(trade), GuestSessionMapper(primary) | 27 |
| platform_identity | `fnb_identity_authorization` | DESIGN_TARGET | n_platform.guest_session | AuthorizationMapper(primary) | 4 |
| platform_identity | `fnb_identity_operation` | PROPOSED_SHARED | — | OperationMapper(primary) | 3 |
| platform_identity | `fnb_offline_challenge` | DESIGN_TARGET | n_platform.mch_store_device | OfflineDraftMapper(primary) | 1 |
| platform_identity | `fnb_offline_signer` | DESIGN_TARGET | n_platform.mch_store_device | OfflineDraftMapper(primary) | 1 |
| platform_identity | `fnb_offline_writer` | DESIGN_TARGET | n_platform.mch_store_device | OfflineDraftMapper(primary) | 1 |
| platform_identity | `fnb_table_token` | DESIGN_TARGET | n_platform|n_platform.guest_session|mch_store_code | TableTokenMapper(primary) | 2 |
| reservation | `fnb_reservation_preorder` | DESIGN_TARGET | n_trade.ord_appointment_item | FoodBusinessOperationsMapper(trade) | 17 |
| return_inventory | `fnb_return_stock_disposition` | PROPOSED_TARGET | n_inventory.inv_return_disposition | ReturnStockDispositionMapper(primary) | 2 |
| stock_sync | `fnb_stock_sync_config` | PROPOSED_RETIRED | — | StockSyncConfigMapper(primary) | 1 |
| stock_sync | `fnb_stock_sync_delivery` | PROPOSED_RETIRED | — | StockSyncDeliveryMapper(primary) | 1 |
| stock_sync | `fnb_stock_sync_difference` | PROPOSED_RETIRED | — | StockSyncDifferenceMapper(primary) | 1 |
| stock_sync | `fnb_stock_sync_mapping` | PROPOSED_RETIRED | — | StockSyncMappingMapper(primary) | 1 |
| stock_sync | `fnb_stock_sync_reconciliation` | PROPOSED_RETIRED | — | StockSyncReconciliationMapper(primary) | 1 |

## 5 统一修复方案

按「现在就错的 → App 缺的 → 搬表」排。每条写明放在哪一层、哪个类，档位按 `ai-shop-dev-standards`：动端点/库表/枚举的先补 TDD §2，不动契约的直接先测后改。

### 5.1 P0：现在就是错的（2026-12-03 已修）

两条都已修并有测试：`FoodBusinessOperationsPersistenceTest.reservationAndQueueEvidenceIsReadFromTheIndustryDatabase`、`TableConfigurationTest.toCleanIsTheShortTurnoverStateAndBlocksSeating`。P0-2 按[零售域-状态短值换值表](零售域-状态短值换值表.md)已定的短值落地。

| # | 问题 | 证据 | 修在哪 |
|---|---|---|---|
| P0-1 | 运营单溯源按**交易句柄**查 `fnb_reservation`、`fnb_queue_ticket`，但这两张按 ADR-068 修订 2 已在行业库 | `FoodBusinessOperationsMapper.sourceEvidence`（`kind=RESERVATION/QUEUE`），绑 `TRADE_DATA_SOURCE`；唯一调用点 `BusinessOperationsServiceImpl:103`。`n_trade_v2` 若已无此表则 500，若还留旧副本则读到过期数据 | Mapper 层：把这两个分支挪进 `FoodIndustryOperationsMapper`（行业句柄）新方法 `sourceEvidence`；Service 层 `BusinessOperationsServiceImpl` 按 kind 选 Mapper。补一条集成测试（行业库有、交易库无） |
| P0-2 | 翻台状态名不一致且列放不下 | 设计 `fnb_table.turnover_state varchar(10)`，值 `TO_CLEAN`；代码常量 `FnbTable.NEEDS_CLEANING`（14 字符），`ListTablesQuery` 的 `@Pattern` 也只认 `NEEDS_CLEANING`。目前**没有代码写入**该值（清台 `CheckServiceImpl:1359` 直接回 `IDLE`），所以是潜伏缺陷 | 实体 `FnbTable` 常量改 `TO_CLEAN`；`ListTablesQuery`、`TableServiceImpl:273`、`TableOccupancyPolicy:21` 跟改。查询枚举属 API 契约 → 先在 TDD §2 记一笔。是否真要「待清台」见 5.2 的 G-5 |

### 5.2 P1：App 缺的服务端能力（动契约，先 TDD）

| # | 缺口 | 现状 | 放哪 |
|---|---|---|---|
| G-1 ✅ | 帐单菜品行 `GET /biz/x/food/checks/{checkNo}/lines` | 没有任何店员端点给出 `foodLineNo` 与菜名、数量、出品状态的对应；App 只能显示「几道菜」 | 已完成（2026-12-03），见 [TDD-餐饮帐单菜品行](TDD-餐饮帐单菜品行.md)。更正：`display_snapshot` 存的是下单输入，**没有菜名**；菜名改取商品标题（`GoodsCatalogQueryPort.getGoodsBatch`）。F-3 后换成 `ord_visit_line ⨝ ord_item`，**响应不变** |
| G-2 ◐ | 店员端结帐 | `/biz` 只有 `BizSettlementController.get`；建单、付款、完成、取消只在 `MpSettlementController`（5 个） | 原设想（复用 `DiningCheckoutService`）不成立：该服务只收顾客 H5 先付批次，核心收银要求 `buyerNo == actorNo`。改为店员整桌当面收款（D4）：餐饮侧已做，核心后付结清待商品订单域，见[TDD-餐饮店员整桌当面收款](TDD-餐饮店员整桌当面收款.md) |
| G-3 ✅ | 外送接单/拒单 | 店员端点已有：commerce-web `BizChannelOrderController` 的 `POST /biz/x/commerce/orders/{no}:accept`、`:reject`（门店清单 `GET /biz/x/commerce/stores/{s}/orders?sourceOwner=FOOD`，权限 `STORE_ADMIN`）。`InternalFoodChannelOrderController` 的 confirm/cancel 是 CIM 在平台已接单、已拒单之后才调的 | 不新增端点。不要在 `food-web` 包 internal 的 confirm/cancel：那样厨房开做而平台仍待接单，或餐厅取消而平台没收到拒单。仅 commerce-web 内嵌部署（`shop.commerce.enabled=true`、`deployment=embedded`）时可用 |
| G-4 | 并台带菜 | `checks/{c}:combine-tables` 只允许把**空桌**并进来 | 先定产品：是否要「两张已点菜的帐单合并」。要的话属新动作 `checks/{c}:merge`，落 `CheckService`，搬 `fnb_check_line_membership`（F-3 后 `ord_visit_line`）的归属；不要就只在 App 上提示 |
| G-5 | 清台（待清台 → 空闲） | 状态从未进入待清台，所以也没有清台端点 | 与 P0-2 一起定：要「待清台」就让 `:clear` 进 `TO_CLEAN`、新增 `tables/{t}:cleaned`（`TableService`，行业库单表）；不要就删掉这个状态值 |

### 5.3 P1-3：跨库写（核对，不一定要改）

129 个对外端点一次请求同时用行业句柄和交易/主库句柄，例如开台 `openCheck` 写行业库 `fnb_table_occupancy`、`fnb_table_operation`，又写交易库 `fnb_check`、`fnb_seat`。两个库不在一个事务里。
处理办法按 [TDD-餐饮域迁移新库 §2.3、§2.7](TDD-餐饮域迁移新库.md)「先写一边、失败补偿」。本次只做了静态可达，**没有逐个核对补偿是否都在**；建议先核 App 在用的 6 个写端点（开台、换桌、清台、改座、到店、标记未到），这 6 个出错会直接留下「桌占了但没帐单」。

### 5.4 P2：交易旧表搬到设计表（按簇，接 F-0～F-5）

| 阶段 | 簇（旧表数） | 目标库 | 先决 / 说明 |
|---|---|---|---|
| **F-0** 改挂主库 ✅ | 全部交易旧表 Mapper | 主库（仍连 `n_trade_v2`） | ✅ 2026-12-03 已完成：餐饮主代码不再引用交易句柄（旧表 Mapper 挂 `foodSqlSessionTemplate`，事务管理器全换 `transactionManager`，`FoodBusinessOperationsMapper`、`ServiceFormMapper` 改用主库数据源；只剩启动自检在交易句柄上查 `prd_goods`、`ord_order`）。核对结论：所列 6 处早已在餐饮事务外调宿主（`outside()` / `isActualTransactionActive` 守卫，10-23、10-25 起），不需要新拆补偿。守卫 `FoodTradeHandleGuardTest`；`FoodFirstTradeMapperDatabaseTest` 证明交易句柄绑别库时三张旧表在主库写入、回滚。 |
| **F-2** 商品 | catalog_product 10、catalog_sellable 11、channel 1 | `n_trade.prd_*` | 菜品/菜单走宿主商品领域（实体设计 §2.4）；餐饮只留门店菜单视图。App 的 `catalog`、`sales-restrictions` 在这簇 |
| **F-3** 订单 | dining_visit 8、order 7、cart_checkout 6、checkout 1、after_sale 3、payment 2、reservation 1、order_binding 1（退役） | `n_trade.ord_*` | 公共底座：`fnb_check` 被 26 个 Controller 可达。一簇一个提交，`CheckMapper` 先行。`fnb_reservation_preorder → ord_appointment_item` 与实体设计 §5 决定①（订位留行业库）有冲突，先定 |
| **F-4** 其它库 | platform_identity 8 → `n_platform`；inventory 11 + return_inventory 1 → `n_inventory`；close_settlement 2 → `n_settle`；payment_cash 2 → `n_pay`；customer_organization 1 → `n_member`；notification 1 → `n_service`；audit 1 → `n_common.sys_audit_log` | 各域库 | 这些都在主库句柄上（不阻塞交易句柄切换），可与 F-3 并行；`fnb_action_log` 有 122 个写端点可达（37 个 Controller），换审计表要一次改 `ActionLogMapper` |
| 退役 / 待定 | stock_sync 5（PROPOSED_RETIRED，先关同步入口）；idempotency、operations、offline_receipt、`fnb_identity_operation`（PROPOSED_*） | — | 去向未定稿，先不动 |
| **F-5** 收口 | 私有迁移 V1–V37、`FoodSchemaValidator` 退役 | — | `n_trade_v2` 无句柄使用 |

### 5.5 建议顺序

1. **P0-1**（一个类加一个方法，先测后改）。
2. 定 **P0-2 / G-5**（要不要待清台），一起改。
3. **G-1 → G-2**（G-3 已有端点，见 5.2）：App 帐单页最缺的项；先写 TDD §2，再做。都按「现在旧表、F-3 后换表、响应不变」实现，不等搬表。
4. 核 5.3 的 6 个 App 写端点补偿。
5. **F-0**（6 个跨事务点）→ 切交易句柄 → **F-3（帐单簇先行）/ F-4 并行** → F-2 → F-5。
6. G-4 待产品决定。

## 6 怎么重跑

追踪脚本是一次性的静态分析，没进仓库；要更新本文，就重读 TSV 里对应的 Controller 方法。新增端点时在 TSV 末尾补一行即可。
