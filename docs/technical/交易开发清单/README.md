# 交易开发清单（三业 × 三端，2026-12-01 起作为开发依据）

> 依据：[三业交易主干与分支嫁接](../三业交易主干与分支嫁接-抽象与代码对齐.md)、[结账与报价-需求重整与清单](../结账与报价-需求重整与清单.md)；用户 12-01「都按照建议；完整整理代码清单（含方案名）与依赖关系，分别从 B 端、运营端、零售/美业/餐饮为维度和入口；接下来以清单为依据开发；最终 Mapper 层要对应到数据库表」。
> 生成器：[`backend/scripts/trade-dev-inventory.py`](../../../backend/scripts/trade-dev-inventory.py)，只读源码与设计文件，不连库。

## 0 分层入口（渐进式披露，[整理策略](00-整理策略.md)）

| 层 | L1 统计与问题 | L2 明细 | 审查 |
|---|---|---|---|
| 页面（Pocket） | [01-页面](01-页面/README.md) | [screens.tsv](01-页面/screens.tsv)、[app-api.tsv](01-页面/app-api.tsv) | [页面与API](20-审查/页面与API.md) |
| API | [02-API](02-API/README.md) | [api.tsv](02-API/api.tsv) | 同上 |
| Controller | [03-Controller](03-Controller/README.md) | [controllers.tsv](03-Controller/controllers.tsv) | [Controller](20-审查/Controller.md) |
| Service | [04-Service](04-Service/README.md) | [services.tsv](04-Service/services.tsv) | [Service](20-审查/Service.md) |
| Mapper | [05-Mapper](05-Mapper/README.md) | [mappers.tsv](05-Mapper/mappers.tsv)、[target-mappers.tsv](05-Mapper/target-mappers.tsv) | [Mapper](20-审查/Mapper.md) |
| 数据库 | [06-数据库](06-数据库/README.md) | [tables.tsv](06-数据库/tables.tsv) | [数据库](20-审查/数据库.md) |

**清理**：[30-清理](30-清理/README.md)（交易库只用 `n_trade_full` 的 69 张设计表；不在范围的 175 张逐表 review、分 C1–C4 批清理，之后对齐 Mapper）。

**重构方案**：[40-重构方案](40-重构方案.md)（基于 `n_trade_full` 重写 Mapper 层 + Service 层按能力新建、逐入口切换；与增量重构的评判）。

**Mapper 清单**：[41-Mapper清单](41-Mapper清单/README.md)（69 张表的实体、基类、Mapper、句柄、唯一键；目标服务 → Mapper；现有服务 → 目标 Mapper 的迁移依赖）。

**已完成链路**：[50-已完成链路](50-已完成链路/README.md)（S1 已迁 21 个端点，API → Controller → 服务方法 → 生成 Mapper → 表，附 Pocket 页面与零售/美业/餐饮实测 SQL 条数；`gen-done-chains.py` 生成）。

**API → 数据库（全量）**：[60-API到数据库](60-API到数据库/README.md)（全部 1843 个端点按方法追到 Mapper 与表，标出生成 / 旧 / 手写 Mapper、表归属，附旧商品实体与旧 Mapper 的使用者清单；`gen-api-db-map.py` 生成）。

**零售调用链**：[70-零售调用链](70-零售调用链/README.md)（Pocket 零售与共用页面 178 个 → API → Controller 方法 → 服务方法 → Mapper 方法 → 表，按层各一份清单，页面→API、API→表两张关联表以 API 键相接，另有按页面阅读版；页面配原型编号；`gen-retail-chain.py` 生成）。

**关联**：专题 [订单域](10-关联/订单.md)（Pocket ↔ API ↔ 交易库正向、反向、再对齐，含待裁决 Q1–Q3）；专题 [商品到订单-三业态](10-关联/商品到订单-三业态.md)（零售/餐饮/美业 × 商品→开票 8 个环节，逐表落库、句柄、.81 缺表、`n_trade_v2` 未迁数据，含待裁决 Q4–Q6；明细 [TSV](10-关联/商品到订单-三业态.tsv)，`trade-three-industry-matrix.py` 生成）；专题 [商品服务菜品](10-关联/商品服务菜品.md)（Pocket 页面 → API → Controller → Service → Mapper → 表，方法级）；按端/行业的入口链路 [B端](10-关联/B端.md)、[运营端](10-关联/运营端.md)、[零售](10-关联/零售.md)、[美业](10-关联/美业.md)、[餐饮](10-关联/餐饮.md)；交易链路全表 [交易链路.tsv](10-关联/交易链路.tsv)。

**L0 要点**（Pocket，2026-12-01）：Screen 209、调用点 242、去重接口 188，服务端对不上 11 个；Pocket 在用端点 175、Controller 52；服务层 32% 超 200 行；交易域表 72% 非设计表。性能首要问题是三业都用「一个全量接口当所有页面数据源 + 无共享缓存 + 写后全量重拉」：美业 `board()` 带预约详情 N+1（issue #64），零售整店目录写后重拉，餐饮尚未接后端。

## 1 用法

1. **开发以清单为准**：每个开发任务先在本目录找到它的入口（维度文件）、所属方案（§3）、涉及的类与 Mapper、目标表（`target-mappers.tsv`），再按 [TDD-零售域对齐门店交易库](../TDD-零售域对齐门店交易库.md) §2.12 的做法执行：缺表清单 → 先写测试 → 改 → 验证 → 回填。
2. **改完就重跑**：`python3 backend/scripts/trade-dev-inventory.py`。已完成的工作会让对应行的方案号消失、非设计表减少、待建 Mapper 变成「已有」。`--check` 只比对、不写文件。
3. **不手改生成文件**：除本 README 外都是生成的。分类规则（方案归属、端与行业判定、句柄与库）写在生成器顶部，改规则即改脚本。

## 2 已定裁决（12-01 用户「都按照建议」）

| 编号 | 裁决 |
|---|---|
| M1 | 订单状态**以状态机为准**（订单域 V2 / `OrderMachine`）；新库 DDL 的状态注释改为与状态机一致，长值按[状态短值换值表](../零售域-状态短值换值表.md)存短值 |
| M2 | 商品模型**以 ADR-068 现行 DDL 为准**；V2 文档的 Trait/Modifier/Listing/渠道价条目方案标为被取代 |
| M3 | `line_kind` 以 DDL 取值 `GOODS/FEE/CARD/SERVICE` 为准；开票口径改由 `category_type` + 开票名表达 |
| M4 | 到店单 `ord_visit` 归基座（容器、并台拆台、结账冻结）；餐饮制作任务、美业服务任务留行业库 |
| M5 | 预约单 `ord_appointment*` 由基座提供服务与端口，插件只经端口，不直写 |
| M6 | 行业表金额列允许登记为「只读快照、非真源」，登记表随闸门维护；真源永远在基座 |
| M7 | 基座不再同步回调行业：来源快照随工作流的调用带入 |
| D1 | 下单意图 `ord_create_intent` 补进交易库设计（独立补偿账本） |
| D2 | 确认人身份冻结进 `ord_price_quote.facts_snapshot`，不加列 |
| D3 | 交易写动作防重：统一防重 + 交易库内业务唯一键兜底（报价号、确认号、`ord_payment.request_key`） |
| D4 | 渠道报价受理号用 `source_no`（`source_type=CHANNEL_ORDER`） |
| D5 | 零售 C 端普通下单本轮不改为先报价后下单 |

（D1–D5 是[结账文档](../结账与报价-需求重整与清单.md) §7 的五项，随本次「都按建议」一并定；如有异议在此表改。）

## 3 方案（方案名）与目标代码

包名省略前缀 `ai.neargo.shop.`；「→ 表」即该 Mapper 的唯一归属表。Mapper 统一 MyBatis-Plus（实体 + 句柄标记接口）；手写 SQL 只用于跨表读，挂 `TradeSqlMapper`。

### 3.1 主干（三业共用，零售先用）

| 方案 | 名称 | 目标类（新建或收口后的唯一入口） | Mapper → 表（句柄） | 收口的现有类 |
|---|---|---|---|---|
| **T0** | 报价单一入口（A0） | `trade.service.PriceQuoteService` / `impl.PriceQuoteServiceImpl`；`trade.service.CheckoutQuoteService`、`CheckoutConfirmationService`、`CheckoutPlacementService` 及各 `impl`；`trade.policy.CheckoutPriceSeal`；`trade.assembler.PriceQuoteAssembler`；对外 `spi.trade.QuotePort` | `TradeMappers.PriceQuoteMapper` → `ord_price_quote`；`PriceQuoteLineMapper` → `ord_price_quote_line`；`PriceQuoteAllocationMapper` → `ord_price_quote_allocation`；`PricingDefinitionMapper` → `ord_pricing_definition`（trade） | `CheckoutServiceImpl`（删）、`PricingQuoteServiceImpl`（改名）、`PricingCheckoutServiceImpl`、`CheckoutQuoteGuard`、`PricingQuoteAssembler`+`CounterEconomicCodec`、`CheckoutMappers`（删） |
| **T1** | 开单单一入口与订单行组装（A1） | `trade.service.OrderPlacementService` / `impl.OrderPlacementServiceImpl`；`trade.assembler.OrderLineAssembler`；对外 `spi.trade.OrderPlacementPort` | `TradeMappers.OrderMapper` → `ord_order`；`SubOrderMapper` → `ord_sub_order`；`ItemMapper` → `ord_item`；**新建** `ItemComponentMapper` → `ord_item_component`；`CartMapper` → `ord_cart`、`CartItemMapper` → `ord_cart_item`；`BusinessDayMapper` → `ord_business_day`；`OfflineDraftMapper` → `ord_offline_draft`；下单意图（D1）→ `ord_create_intent` | `OrderServiceImpl` 开单部分、`StoreOrderServiceImpl`、`IndustryOrderServiceImpl.place*`、`IndustryChannelOrderCommitter`、`CounterOrderPlacementServiceImpl`、`AppointmentPostpaidOrderStore`（删）；5 处 `new OrdItem()` |
| **T2** | 收款（A2） | `trade.service.PaymentService` / `impl.PaymentServiceImpl`（发起、查询、线下确认、结清）；对外 `spi.trade.PaymentPort` | **新建** `TradeMappers.PaymentMapper` → `ord_payment`；`SplitPlanMapper` → `ord_split_plan`；`SplitShareMapper` → `ord_split_share`；`PaymentRedemptionItemMapper` → `ord_payment_redemption_item` | `CheckoutPaymentServiceImpl`、`IndustryCheckoutServiceImpl`（收款部分）、`OfflineReceiptServiceImpl`；旧表 `ord_offline_record`、`ord_store_collection`、`ord_payment_resolution`、`ord_checkout_payment_request`、`ord_ent_payment_seal` |
| **T3** | 履约与执行（A3） | `trade.service.FulfillmentService` / `impl.FulfillmentServiceImpl`；对外 `spi.trade.FulfillmentPort` | **新建** `TradeMappers.FulfillmentMapper` → `ord_fulfillment`；`FulfillmentUnitMapper` → `ord_fulfillment_unit`；`ExecutionMapper` → `ord_execution` | `IndustryFulfillmentServiceImpl`、`ServiceExecutionServiceImpl`、`MerchantOrderServiceImpl` 履约部分；旧表 `ord_industry_fulfillment*`、`ful_group_pickup`、`ful_verify_log`、`ord_service_execution*` |
| **T4** | 售后（A4） | `trade.service.AfterSaleApplyService`、`AfterSaleReviewService`、`RefundExecutionService` 及各 `impl`；对外 `spi.trade.AfterSalePort` | `TradeMappers.AfterSaleMapper` → `ord_after_sale`；`AfterSaleItemMapper` → `ord_after_sale_item`；`RefundObligationMapper` → `ord_refund_obligation` | `AfterSaleServiceImpl`（拆）、`IndustryAfterSaleServiceImpl`、`IndustryOrderAmendmentServiceImpl`（改应收并入售后「修改」）；旧表 `ord_refund_execution`、`ord_channel_after_sale*`、`ord_industry_amendment*` 等 |
| **T5** | 事件回路与去回调（A5、M7） | 行业订阅者：`food` `DiningOrderEventConsumer`、`beauty` `BeautyOrderEventConsumer`（订阅 `spi.trade.OrderEvents`）；端口收敛为 `QuotePort`/`OrderPlacementPort`/`PaymentPort`/`FulfillmentPort`/`AfterSalePort`/`VisitPort`/`AppointmentPort` | — | 删除 `PricingSourceFactsPort`、`ServiceExecutionSourcePort`、`IndustryAmendmentSourcePort` 及其行业实现、`PricingSourceServiceImpl` 回调；行业轮询 `findOperation/queryPayment/source` 改订阅 |
| **T6** | 来源容器（M4、M5） | `trade.service.VisitService` / `impl`（到店单）；`trade.service.AppointmentService` / `impl`（预约单）；对外 `spi.trade.VisitPort`、`AppointmentPort` | **新建** `TradeMappers.VisitMapper` → `ord_visit`；`VisitLineMapper` → `ord_visit_line`；`VisitAttendeeMapper` → `ord_visit_attendee`；`AppointmentMapper` → `ord_appointment`；`AppointmentItemMapper` → `ord_appointment_item`；`AppointmentRevisionMapper` → `ord_appointment_revision`；`AppointmentCommandMapper` → `ord_appointment_command`（均 trade，基座） | 美业 `BeautyMappers` 里 4 个 `ord_appointment*` Mapper（移到基座）；餐饮 `fnb_check`、美业 `bty_work_order` 的容器部分 |
| **T7** | 状态机唯一入口（M1、L6） | `trade.order.machine.order.OrderMachine` / `PaymentMachine` / `AfterSaleMachine` 为唯一迁移入口；状态短值常量 | — | `LegacyOrderStateCompatibility`（旧状态图的兼容规则；转发它的 `OrderStateMachine` 已删）；`IndustryOrderServiceImpl.acceptUnpaid` 旁路写（删）；`AppointmentPostpaidOrderStore` |
| **T8** | 大类拆分（单类 ≤200 行、单方法 ≤50 行） | 随所在方案按业务能力拆 | — | 交易范围 >1000 行：`OrderServiceImpl` 5802、`MerchantGoodsServiceImpl` 4352、`MerchantPortImpl` 2204、`CheckoutServiceImpl` 2047、`AfterSaleServiceImpl` 2038、`SpecLibraryServiceImpl` 1863、`KitchenTaskServiceImpl` 1851、`DiningOrderServiceImpl` 1732、`CheckServiceImpl` 1693、`MerchantOrderServiceImpl` 1674、`IndustryOrderServiceImpl` 1657、`ServiceSubmissionServiceImpl` 1606、`ServiceTaskExecutionServiceImpl` 1298、`IndustryFulfillmentServiceImpl` 1280、`IndustryOrderAmendmentServiceImpl` 1217 等（全量见 `04-Service/services.tsv` 行数列） |
| **H1** | 模块句柄改绑 | — | `05-Mapper/mappers.tsv` 目标列含「句柄库 ≠ 设计库」的 24 个：会员 `MemberMappers.*` → n_member、营销活动 `PromotionMappers.*`/`PmtActivity*` → n_member、评价 `ReviewMappers.*` → n_member、归因 → n_member、物流承运商与轨迹 → n_service、打印尝试 → n_service、`FoodMappers.ConfigRevisionMapper` → n_industry 等 | 对账表 §六 2、3 条（`/biz/activities` 10500 的根因） |

### 3.2 商品

| 方案 | 名称 | 目标 | Mapper → 表（product 句柄） |
|---|---|---|---|
| **P1** | 商品模型对齐 ADR-068（M2） | `PrdGoods` 补 `industry_code/industry_ext/review_no/online_revision_no/source_*`；`PrdSku` 补 `sku_kind/config_version/cutoff_at/arrive_at`；`PrdSpecDim/Value` 补 OPTION 列；`prd_store_category` 一表三用拆清 | **新建** `ProductMappers.BundleGroupMapper` → `prd_bundle_group`、`BundleChoiceMapper` → `prd_bundle_choice`、`SkuBarcodeMapper` → `prd_sku_barcode`、`CatalogScheduleMapper` → `prd_catalog_schedule`、`CatalogItemSkuMapper` → `prd_catalog_item_sku`、`SalesQuotaMapper` → `prd_sales_quota` |

### 3.3 零售落库（§2.12 原步骤，归入主干方案）

| 方案 | 名称 | 归入 |
|---|---|---|
| R2b | 收货地址 `usr_address`（设计缺口，仍待定归属） | 独立 |
| R2c | 结账报价旧表 → `ord_price_quote*` | T0 |
| R2d | 权益/改价/费用分摊 → `ord_price_quote_allocation` | T0 |
| R2e | 计价定义 → `ord_pricing_definition`（先修 `uk_ord_pricing_template_no` 加 `version_no`，.61 DDL 需批准） | T0 |
| R2f | 退役（库存同步 8 表、旧券、`prd_spec_value_usage`、`prd_topic`） | 独立 |
| R3 | 收款、售后、来源旧表 → `ord_payment`/`ord_after_sale*`/`ord_sub_order` | T2、T4 |
| R4 | 履约与执行旧表 → `ord_fulfillment*`/`ord_execution` | T3 |
| R5 | 预约资源 `mch_*` → `rsv_*` | 独立（B2 前置） |
| R6 | 渠道 `ord_channel_*` → `chn_*`；社区团购询价 → `cmt_*`/`rfq_*` | 独立 |

### 3.4 美业分支

| 方案 | 名称 | 目标 | 前置 |
|---|---|---|---|
| B1 | 到店登记 | `mbr_guest_registration` → 行业库 `ind_guest_registration`（.61 建表需批准） | — |
| B2 | 预约资源写入与恢复 | 预约经 `AppointmentPort`（T6）；资源占用 `rsv_booking*`（R5） | T6、R5 |
| B3 | 服务执行 | 开工、步骤、完工经 `FulfillmentPort`（T3）；`ServiceTaskExecutionServiceImpl` 改调端口 | T3 |
| B4 | 结账收款 | 工单结账经 `QuotePort`→`OrderPlacementPort`→`PaymentPort`；工单容器用到店单；补耗卡（资产抵扣）、取消/爽约逆向（`AfterSalePort`）、订阅 A5 | T0、T1、T2、T4、T5、T6 |

### 3.5 餐饮分支

| 方案 | 名称 | 目标 | 前置 |
|---|---|---|---|
| F1 | 商品类 `fnb_*` 并入 `prd_*` | 按 `db-split-manifest.csv` 去向：菜品→`prd_goods.industry_ext`、套餐→`prd_bundle_*`、选配→`prd_spec_*`(OPTION)、菜单→`prd_store_catalog*`、估清→`prd_sales_quota`、工位要求→`prd_fulfillment_requirement`、配方→`inv_recipe*` | P1 |
| F2 | 台账 → 到店单 | `fnb_check` 容器部分改用 `VisitPort`；结账冻结用 `ord_visit` FROZEN | T6 |
| F3 | 后付走 `WAIT_OFFLINE_PAY` | 删 `acceptUnpaid` 旁路与生命周期版本 3 的关单豁免；收钱经 `PaymentPort` 线下确认/结清 | T2、T7 |
| F4 | 订单行明细 → `ord_item_component` | `fnb_order_modifier/_component` 不再写；`fnb_order_line` 只留行业映射 | T1 |
| F5 | 金额列登记为只读快照（M6） | `fnb_settlement(_item)`、`fnb_core_line_allocation`、`fnb_close_balance`、`fnb_business_share_plan` 登记 | — |

## 4 依赖关系

### 4.1 方案之间

```
P1 ──────────────┐
T0（含 R2c/R2d/R2e）──▶ T1 ──▶ T2（含 R3 收款）──┬──▶ T4（含 R3 售后）
                    │        │                     │
                    │        └──▶ T7（与 T1/T2 同步收口）
                    │                               └──▶ T3（含 R4）
R5 ─────────────────────────────────────────────────────────────┐
T6 ─────────────────────────────────────────────────┐           │
                                                    ▼           ▼
T0+T1+T2+T4+T6 ──▶ T5（端口收敛 + 订阅）    B4 ◀── B3 ◀── T3   B2 ◀── T6+R5
P1 ──▶ F1        T6 ──▶ F2        T2+T7 ──▶ F3        T1 ──▶ F4
H1、R2b、R2f、R6、T8：随时可做（T8 跟着所在方案拆）
```

**执行顺序**（用户：先零售、后美业，美业建在零售之上；全部在 `v2`）：
1. 阶段一 主干 + 零售：P1 → T0 → T1 → T7 → T2 → T3 → T4；并行 H1、R2f、R5、R6；部署 .81 重测零售。
2. 阶段二 美业：T6 → B1、B2 → B3 → B4 → T5（美业部分）；部署 .81 重测美业。
3. 阶段三 餐饮：F1 → F2、F4 → F3 → F5 → T5（餐饮部分）。

### 4.2 分层规则（每条都可由生成器或守卫核对）

| 层 | 只能依赖 | 不得 |
|---|---|---|
| Controller（`<domain>.api.biz/ops/mp/internal`） | 本域 Service 接口 | 直接用 Mapper；跨域 Service |
| Service（`<domain>.service.impl`） | 本域 Mapper、本域其他 Service、`spi` 端口 | 别域 Mapper；单类 >200 行 |
| 端口实现（`<domain>.port`） | 本域 Service | 业务逻辑 |
| 行业插件 | `spi.trade` 七个端口（Quote/OrderPlacement/Payment/Fulfillment/AfterSale/Visit/Appointment）+ 订阅 `OrderEvents` | 读写任何 `ord_*`/`prd_*` 表；被基座同步回调 |
| Mapper | 一张表一个实体 Mapper（MyBatis-Plus，`<域>Mappers.<对象>Mapper`）；跨表读用 `TradeSqlMapper` | 无句柄标记；句柄库 ≠ 设计库 |

### 4.3 Mapper ↔ 表 ↔ 库

- 句柄标记决定库（.81）：`TradeTableMapper`/`TradeSqlMapper`/`ProductTableMapper` → `n_trade_full`；`IndustryTableMapper` → `n_industry`；`MemberMarketingTableMapper` → `n_member`；`CommonTableMapper` → `n_common`；`PlatformTableMapper` → `n_platform`；无标记 → 主库。
- [`target-mappers.tsv`](05-Mapper/target-mappers.tsv)：n_trade + n_industry 的 109 张设计表逐张给出现有 Mapper、目标实体、目标 Mapper、目标句柄、状态（已有 / 待建 / 多个共表收为一个 / 在行业插件须移到基座）。**阶段收口的验收是这张表全部「已有」**。
- [`mappers.tsv`](05-Mapper/mappers.tsv)：现有 Mapper → 表 → 句柄 → 库，非设计表的去向，句柄与设计库不符的标注。
- [`tables.tsv`](06-数据库/tables.tsv)：交易域表 → 谁在用 → 设计库 → 拆库处置 → 目标表 → 方案。

## 5 入口维度（生成）

| 文件 | 内容 |
|---|---|
| [B端.md](10-关联/B端.md) | `/biz/**` 入口：每个 Controller 的端点 → 依赖服务（行数、方案、直接读写表与句柄）→ 可达交易表 |
| [运营端.md](10-关联/运营端.md) | `/ops/**`、支付运营入口，同上 |
| [零售.md](10-关联/零售.md) | 基座零售入口（B/运营/C/内部） |
| [美业.md](10-关联/美业.md) | 美业插件与基座美业入口（`/x/beauty`、`service-orders`、`/internal/beauty`） |
| [餐饮.md](10-关联/餐饮.md) | 餐饮插件与基座餐饮入口 |
| [交易链路.tsv](10-关联/交易链路.tsv) | 端点全表：端、行业、Controller、方法、路径、直接依赖、可达表、方案 |
| [services.tsv](04-Service/services.tsv) | 入口可达的服务层类：种类、模块、行业、行数、依赖、直接 Mapper、可达表、方案、目标 |

当前统计见 [_generated.md](_generated.md)（每次生成更新）。

## 6 已知局限

- 依赖按字段与构造参数注入解析，`ApplicationContext.getBean`、反射、`ObjectProvider` 取的依赖看不到；可达表按 4 层内计算。
- 插件远程端口（`Remote*`、`Core*PortImpl`）与基座本地实现都列出，远程那条标「（远程）」。
- 手写 SQL 的表名按 `FROM/JOIN/INTO/UPDATE` 抽取；动态表名、`JdbcTemplate` 拼接的 SQL 不在 Mapper 清单（服务类里的 JDBC 用法另见 [代码与81库对账](../../../deploy/ume/v2-166-release/代码与81库对账/README.md)）。
- 端与行业按路径前缀和模块判定：`/biz` B 端、`/ops`/`pay-ops` 运营端、`/mp` C 端、`/internal` 内部；插件模块或 `/x/beauty`、`/x/food`、`service-orders` 判为美业/餐饮，其余基座入口归零售。
