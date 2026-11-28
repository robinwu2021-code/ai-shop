# n_trade_v2 完整表清单（.61，2026-11-29 只读）

共 206 张。行数为 `information_schema.table_rows` 估计值；建表时间为 UTC。来源对照：设计 DDL `docs/technical/design/schema/ddl/05-n_trade.sql`（69 张，全部已建），其余为本次及 RobinWu 线为让现有代码与启动校验能跑而补建的旧结构表。

## 设计内（05-n_trade.sql 定稿） · 69 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `chn_account` | 0 | 11-28 06:54 | 渠道账号：商家在某个平台产品上的账号与当前授权状态，凭据在密钥库；一个账号下挂多家店 |
| `chn_catalog_scope` | 0 | 11-28 06:54 | 同步范围：哪些商品同步到渠道、何时同步、选品结果 |
| `chn_connection` | 0 | 11-28 06:54 | 渠道连接：门店与平台门店的对应，及其收款策略、对平台单的限制 |
| `chn_order` | 0 | 11-28 06:54 | 渠道订单：平台推来的一张单，记平台状态、接单状态与时限、导入结果与失败原因、平台侧金额、对应的商家订单号；先于商家订单存在 |
| `chn_resource_mapping` | 0 | 11-28 06:54 | 资源映射：本地的门店、目录、商品对应渠道上的哪个对象 |
| `cmt_arrival_batch` | 0 | 11-28 06:54 | 到货批次：一个自提点一天的到货，团长按批次收货 |
| `cmt_period` | 0 | 11-28 06:54 | 团购周期：截单时间、提货日 |
| `cmt_pickup_point` | 0 | 11-28 06:54 | 自提点：小区下的提货点 |
| `ord_after_sale` | 0 | 11-28 06:54 | 售后单：类型（退货、仅退款、修改）、原因、状态、退款金额 |
| `ord_after_sale_item` | 0 | 11-28 08:12 | 售后行：退哪一行、退几份、退多少钱；带行业扩展 |
| `ord_appointment` | 10 | 11-28 13:18 | 预约单：时间、顾客、人数、订金、状态；资源占用走平台基础的预约 |
| `ord_appointment_command` | 0 | 11-28 18:20 | 预约的资源命令：一次预约变更发给资源方的每条命令一行，记受理请求、回执、许可与终态；许可一经写入不再改 |
| `ord_appointment_item` | 12 | 11-28 06:54 | 预约内容：预约的内容 |
| `ord_appointment_revision` | 12 | 11-28 18:20 | 预约修订：每次改约一行，记当时的时间、人数、内容和对应的占用；未确认的草稿也是一版 |
| `ord_business_day` | 0 | 11-28 06:54 | 营业日：订单归属哪一天（跨零点营业按门店的切日时间算） |
| `ord_cart` | 0 | 11-28 06:54 | 购物车：谁、在哪家店、哪种履约方式、配送信息；可挂在到店单或预约单上 |
| `ord_cart_item` | 0 | 11-28 06:54 | 购物车行：商品、SKU、数量、选配取值 |
| `ord_execution` | 0 | 11-28 06:54 | 执行：谁（人或工位）在什么时候做了哪一份，开始、完成、凭据 |
| `ord_fulfillment` | 0 | 11-28 06:54 | 履约单：一张商家订单的一次交付，类型有发货、自提、堂食、服务 |
| `ord_fulfillment_unit` | 0 | 11-28 06:54 | 履约单元：一个订单行里可以单独交付的一份，记是否已交付；进度由它汇总 |
| `ord_item` | 32 | 11-28 06:54 | 订单行：买了什么、单价、数量、金额、已发已退；带商品快照和行业扩展 |
| `ord_item_component` | 0 | 11-28 06:54 | 订单行组成：这一行选了套餐里的哪几样、加了什么料 |
| `ord_offline_draft` | 0 | 11-28 06:54 | 离线草稿单：断网时在设备上签名暂存的订单，联网后转正 |
| `ord_order` | 31 | 11-28 06:54 | 支付单：一次结账付的一笔钱，记总金额、支付渠道、支付流水 |
| `ord_payment` | 34 | 11-28 22:43 | 订单收款记录：线上支付回执、线下记账、门店代收、外部凭证核销，用来源区分 |
| `ord_payment_redemption_item` | 0 | 11-28 06:54 | 外部凭证核销明细：一次核销用了哪几张券 |
| `ord_price_quote` | 0 | 11-28 06:54 | 报价：对一辆购物车或一张到店单算出的应付结果，带有效期 |
| `ord_price_quote_allocation` | 0 | 11-28 10:48 | 报价分摊：每一笔优惠、费用、改价、用券、积分抵扣落在哪一行、由谁出钱 |
| `ord_price_quote_line` | 0 | 11-28 06:54 | 报价行：每个订单行算出来的价 |
| `ord_pricing_definition` | 0 | 11-28 06:54 | 计价定义：行业模板、门店配置、费用规则、人工改价权限，用类型和范围区分；每行一版，报价记下用的是哪一版 |
| `ord_refund_obligation` | 0 | 11-28 06:54 | 退款义务：一次售后要退的各项——现金、券、积分、库存，各自执行、各自重试 |
| `ord_split_plan` | 0 | 11-28 06:54 | 分摊方案：一张到店单怎么分给几个人付 |
| `ord_split_share` | 0 | 11-28 06:54 | 分摊份额：一个分摊方案下每个付款人一行，记应付、已付、对应哪一笔收款 |
| `ord_sub_order` | 31 | 11-28 06:54 | 商家订单：属于某个商家的那部分，记金额、优惠、履约方式、状态、来源（自有、渠道及外部单号） |
| `ord_visit` | 0 | 11-28 06:54 | 到店单：一次到店消费的容器，从开始到结清；下面可以有多张商家订单。并台、拆台记在它自己身上：并入了哪张、从哪张拆出 |
| `ord_visit_attendee` | 0 | 11-28 06:54 | 同行人：一张到店单上的每个人或每个座位，成人或儿童；可以先只有座位标签、没有具体的人 |
| `ord_visit_line` | 0 | 11-28 06:54 | 到店单行归属：订单行属于哪张到店单；保留变更，支持合并和拆分 |
| `prd_bundle_choice` | 0 | 11-28 06:54 | 套餐可选项：每组里可以选哪些 SKU、默认数量、是否加价 |
| `prd_bundle_group` | 0 | 11-28 06:54 | 套餐分组：一个套餐 SKU 由哪几组构成，每组最少最多选几样 |
| `prd_catalog_item` | 6 | 11-28 06:54 | 目录条目：目录里的一个商品，带排序与展示 |
| `prd_catalog_item_sku` | 0 | 11-28 06:54 | 目录条目的 SKU：这个条目卖哪几个 SKU、在这份目录里各卖多少钱 |
| `prd_catalog_schedule` | 0 | 11-28 06:54 | 目录的生效时段：每周的售卖时段（周几、几点到几点）和按日期的例外，用类型区分 |
| `prd_category` | 6 | 11-28 06:54 | 平台类目：全平台统一的商品分类树，决定规格模板、资质要求、可用支付方式 |
| `prd_fulfillment_requirement` | 0 | 11-28 11:58 | 交付要求：一个商品需要哪类资源、工位或角色，各几个、什么顺序 |
| `prd_goods` | 5 | 11-28 10:48 | 商品：标题、图文、类目、履约方式；带一段行业扩展内容 |
| `prd_goods_revision` | 10 | 11-28 06:54 | 商品修订：商品每次修改的草稿、审核与发布版本 |
| `prd_sales_quota` | 0 | 11-28 06:54 | 限量与估清：门店、SKU、营业日或时段、总量、已占、已售 |
| `prd_sellable_rule` | 0 | 11-28 06:54 | 可售量规则：库存里拿多少出来卖——全部、给线下留几件、按比例；范围是整店、类目或商品 |
| `prd_service_definition` | 0 | 11-28 11:58 | 服务定义：服务做这一档要多久、前后缓冲、步骤、注意事项；商品默认行加按 SKU 的覆盖行，有自己的版本号，与商品修订脱钩 |
| `prd_sku` | 5 | 11-28 06:54 | SKU：具体可售的一款，带规格取值、默认价、税类、是否可参加促销 |
| `prd_sku_barcode` | 0 | 11-28 06:54 | SKU 条码：一个 SKU 可以有多个条码，记码的类型（单品码、箱码）与换算数量 |
| `prd_spec_dim` | 2 | 11-28 06:54 | 规格维度：如“份量”“辣度”“发长”；带用途（生成 SKU / 下单选配）和可选数量上下限。平台预设的常用维度也在这里 |
| `prd_spec_usage` | 0 | 11-28 06:54 | 规格维度的使用范围：哪个类目、哪个商家、哪个商品用哪些维度 |
| `prd_spec_value` | 5 | 11-28 06:54 | 规格值：维度下的取值，如“微辣、中辣”；选配的加料项可指向一个 SKU |
| `prd_standard_goods` | 0 | 11-28 06:54 | 标准品：平台维护的商品模板，按条码唯一，没有价格、不上下架；商家扫码建品时从它复制 |
| `prd_stock_lock` | 2 | 11-28 06:54 | 下单锁量：下单时先锁住数量，支付后扣减、取消后释放 |
| `prd_store_catalog` | 0 | 11-28 06:54 | 门店目录：一家店的一份在售清单，一家店可以有多份；带类型、生效日期、同时生效时的优先级、适用的下单来源和履约方式。不留历史版本，只有草稿、已发布、上一版，带版本 |
| `prd_store_category` | 9 | 11-28 06:54 | 门店展示分类：门店自己定义的分组、名称和排序 |
| `prd_store_sku` | 12 | 11-28 06:54 | 门店 SKU：这家店对某个 SKU 的门店价、是否在售和常规可售量；各店的差异放这里 |
| `rfq_quote` | 0 | 11-28 06:54 | 报价回复：商家对求购给出的价格 |
| `rfq_request` | 0 | 11-28 06:54 | 求购：买家发布想买什么 |
| `rfq_request_interest` | 0 | 11-28 06:54 | 求购的关注：谁对这条求购感兴趣 |
| `rsv_booking` | 12 | 11-28 06:54 | 一次预约占用：为哪张预约单或到店单占的、是否当前有效；预留、确认、释放是它的状态 |
| `rsv_booking_segment` | 0 | 11-28 06:54 | 预约的分段：中途换人、换资源 |
| `rsv_booking_unit` | 72 | 11-28 06:54 | 占用的资源时段单元：占了哪个资源的哪一段 |
| `rsv_personnel_skill` | 0 | 11-28 06:54 | 服务资格：这位人员能做哪个商品、什么级别 |
| `rsv_resource` | 3 | 11-28 06:54 | 资源：可以被预约的东西——技师、房间、设备、桌台 |
| `rsv_resource_bucket` | 42 | 11-28 06:54 | 时段容量：某个资源某个时段还能约几个 |
| `rsv_schedule_rule` | 3 | 11-28 06:54 | 班表：资源什么时候可约，每周规则与日期例外（请假、调班、临时歇业、加班）用类型区分 |

## 餐饮交易表（industry-release/02-food-trade.sql，从旧库取定义） · 44 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `fnb_bundle` | 0 | 11-28 18:21 | ???? Bundle SKU |
| `fnb_bundle_choice` | 0 | 11-28 18:21 | ????? Bundle choice |
| `fnb_bundle_group` | 0 | 11-28 18:21 | ????? Bundle group |
| `fnb_business_day` | 0 | 11-28 18:21 | ??? |
| `fnb_business_share_plan` | 0 | 11-28 18:21 | Business responsibility plan, no settlement authority |
| `fnb_cart_delivery` | 0 | 11-28 18:21 |  |
| `fnb_channel_import_guard` | 0 | 11-28 18:21 |  |
| `fnb_channel_order_source` | 0 | 11-28 18:21 |  |
| `fnb_channel_party` | 0 | 11-28 18:21 |  |
| `fnb_charge_intent` | 0 | 11-28 18:21 | ?????? |
| `fnb_check` | 0 | 11-28 18:21 | ???? |
| `fnb_check_cart` | 0 | 11-28 18:21 | ????? |
| `fnb_check_cart_item` | 0 | 11-28 18:21 | ???? |
| `fnb_core_line_allocation` | 0 | 11-28 18:21 | ???????? |
| `fnb_core_order_binding` | 0 | 11-28 18:21 | ????? |
| `fnb_dish` | 0 | 11-28 18:21 | ???? Dish |
| `fnb_dish_option_group` | 0 | 11-28 18:21 | ?????? Dish options |
| `fnb_menu` | 0 | 11-28 18:21 | ?? Menu |
| `fnb_menu_category` | 0 | 11-28 18:21 | ???? Menu category |
| `fnb_menu_channel_binding` | 0 | 11-28 18:21 | ?????? Menu channel binding |
| `fnb_menu_context` | 0 | 11-28 18:21 | ???? Menu context |
| `fnb_menu_exception` | 0 | 11-28 18:21 | ????? Menu exception |
| `fnb_menu_item` | 0 | 11-28 18:21 | ???? Menu item |
| `fnb_menu_item_option_group` | 0 | 11-28 18:21 | ?????? Menu item options |
| `fnb_menu_item_sku` | 0 | 11-28 18:21 | ?????? Menu SKU |
| `fnb_menu_schedule` | 0 | 11-28 18:21 | ???? Menu schedule |
| `fnb_menu_store` | 0 | 11-28 18:21 | ???? Menu stores |
| `fnb_modifier` | 0 | 11-28 18:21 | ????? Modifier |
| `fnb_modifier_component` | 0 | 11-28 18:21 | ?????? Modifier component |
| `fnb_option_group` | 0 | 11-28 18:21 | ??? Option group |
| `fnb_option_group_item` | 0 | 11-28 18:21 | ???? Group option |
| `fnb_order_batch` | 0 | 11-28 18:21 | ??????? |
| `fnb_order_component` | 0 | 11-28 18:21 | ?????? |
| `fnb_order_line` | 0 | 11-28 18:21 | ?????? |
| `fnb_order_modifier` | 0 | 11-28 18:21 | ?????? |
| `fnb_return` | 0 | 11-28 18:21 | ???? |
| `fnb_return_amendment` | 0 | 11-28 18:21 |  |
| `fnb_return_item` | 0 | 11-28 18:21 | ???? |
| `fnb_sales_quota_claim` | 0 | 11-28 18:21 | ???????? Quota claim |
| `fnb_sales_restriction` | 0 | 11-28 18:21 | ?????? Sales restriction |
| `fnb_seat` | 0 | 11-28 18:21 | ???? |
| `fnb_settlement` | 0 | 11-28 18:21 | ???? |
| `fnb_settlement_item` | 0 | 11-28 18:21 | ???? |
| `fnb_sku_station` | 0 | 11-28 18:21 | ?????? SKU routing |

## 餐饮其余表（v2-166-release/03，从旧库取定义，P3/P4 待迁走） · 60 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `fnb_action_log` | 0 | 11-28 21:58 | ???? |
| `fnb_business_command` | 0 | 11-28 21:58 |  |
| `fnb_business_organization` | 0 | 11-28 21:58 |  |
| `fnb_cash_count` | 0 | 11-28 21:58 | ???? |
| `fnb_cash_entry` | 0 | 11-28 21:58 | ??????? |
| `fnb_cash_payment_link` | 0 | 11-28 21:58 | ?????? |
| `fnb_cash_shift` | 0 | 11-28 21:58 | ???? |
| `fnb_check_batch_membership` | 0 | 11-28 21:58 | ???????? Check batch membership |
| `fnb_check_freeze` | 0 | 11-28 21:58 |  |
| `fnb_check_line_membership` | 0 | 11-28 21:58 |  |
| `fnb_check_relation` | 0 | 11-28 21:58 | ????? |
| `fnb_close_adjustment` | 0 | 11-28 21:58 | ????? |
| `fnb_close_balance` | 0 | 11-28 21:58 | ?????? |
| `fnb_close_exception` | 0 | 11-28 21:58 | ??????? |
| `fnb_close_run` | 0 | 11-28 21:58 | ?????? |
| `fnb_custody_entry` | 0 | 11-28 21:58 | ???? |
| `fnb_dining_device` | 0 | 11-28 21:58 |  |
| `fnb_edge_lease` | 0 | 11-28 21:58 | ?????? |
| `fnb_external_mapping` | 0 | 11-28 21:58 | ?????? |
| `fnb_fee_contract_claim` | 0 | 11-28 21:58 |  |
| `fnb_fee_source_binding` | 0 | 11-28 21:58 |  |
| `fnb_guest_session` | 0 | 11-28 21:58 | ?????? |
| `fnb_identity_authorization` | 0 | 11-28 21:58 |  |
| `fnb_identity_operation` | 0 | 11-28 21:58 |  |
| `fnb_integration_exception` | 0 | 11-28 21:58 | ???? |
| `fnb_metric_definition` | 0 | 11-28 21:58 | ?????? |
| `fnb_offline_audit` | 0 | 11-28 21:58 |  |
| `fnb_offline_challenge` | 0 | 11-28 21:58 |  |
| `fnb_offline_draft` | 0 | 11-28 21:58 |  |
| `fnb_offline_line` | 0 | 11-28 21:58 |  |
| `fnb_offline_signer` | 0 | 11-28 21:58 |  |
| `fnb_offline_writer` | 0 | 11-28 21:58 |  |
| `fnb_operation_case` | 0 | 11-28 21:58 |  |
| `fnb_production_consumption` | 0 | 11-28 21:58 | ?????? Production consumption |
| `fnb_production_consumption_line` | 0 | 11-28 21:58 | ?????? Consumption line |
| `fnb_queue_notice` | 0 | 11-28 21:58 |  |
| `fnb_recipe` | 0 | 11-28 21:58 | SKU????? SKU recipe |
| `fnb_recipe_adjustment` | 0 | 11-28 21:58 | ?????? Recipe selection adjustment |
| `fnb_recipe_line` | 0 | 11-28 21:58 | ????? Recipe material line |
| `fnb_report_run` | 0 | 11-28 21:58 | ?????? |
| `fnb_reservation_preorder` | 0 | 11-28 21:58 |  |
| `fnb_return_stock_disposition` | 0 | 11-28 21:58 |  |
| `fnb_room_charge_intent` | 0 | 11-28 21:58 | ???? |
| `fnb_service_attendee` | 0 | 11-28 21:58 |  |
| `fnb_service_form` | 0 | 11-28 21:58 |  |
| `fnb_service_form_batch` | 0 | 11-28 21:58 |  |
| `fnb_stock_balance` | 0 | 11-28 21:58 |  |
| `fnb_stock_command` | 0 | 11-28 21:58 |  |
| `fnb_stock_item` | 0 | 11-28 21:58 |  |
| `fnb_stock_movement` | 0 | 11-28 21:58 |  |
| `fnb_stock_reservation` | 0 | 11-28 21:58 |  |
| `fnb_stock_reservation_item` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_config` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_delivery` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_difference` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_item_state` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_mapping` | 0 | 11-28 21:58 |  |
| `fnb_stock_sync_reconciliation` | 0 | 11-28 21:58 |  |
| `fnb_sync_batch` | 0 | 11-28 21:58 | ?????? |
| `fnb_table_token` | 0 | 11-28 21:58 | ???? |

## 餐饮迁移历史（v2-166-release/04） · 1 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `fnb_flyway_history` | 38 | 11-28 21:58 |  |

## 美业私有迁移结果（v2-166-release/05） · 31 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `bty_action_log` | 0 | 11-28 21:58 | 行业动作与关键业务证据 |
| `bty_appointment` | 0 | 11-28 21:58 | 预约单 |
| `bty_appointment_arrangement` | 0 | 11-28 21:58 |  |
| `bty_appointment_assignment` | 0 | 11-28 21:58 | 预约确认人员安排历史 |
| `bty_appointment_current` | 0 | 11-28 21:58 |  |
| `bty_appointment_item` | 0 | 11-28 21:58 | 预约项目行 |
| `bty_appointment_operation` | 0 | 11-28 21:58 |  |
| `bty_appointment_preparation` | 0 | 11-28 21:58 |  |
| `bty_appointment_resource_decision` | 0 | 11-28 21:58 |  |
| `bty_appointment_resource_fence` | 0 | 11-28 21:58 |  |
| `bty_appointment_resource_intent` | 0 | 11-28 21:58 |  |
| `bty_arrival_challenge` | 0 | 11-28 21:58 |  |
| `bty_flyway_history` | 12 | 11-28 21:58 |  |
| `bty_guest_claim_receipt` | 0 | 11-28 21:58 |  |
| `bty_reception_operation` | 0 | 11-28 21:58 |  |
| `bty_service_definition` | 0 | 11-28 21:58 | 项目执行定义头 |
| `bty_service_definition_version` | 0 | 11-28 21:58 | 受理用服务规则版本 |
| `bty_service_execution_fence` | 0 | 11-28 21:58 | Permanent beauty manual execution source fence |
| `bty_service_execution_stock_intent` | 0 | 11-28 21:58 | Permanent execution stock original and observation companion |
| `bty_service_participation` | 0 | 11-28 21:58 | 实际服务人员参与段 |
| `bty_service_requirement` | 0 | 11-28 21:58 | 服务资源需求明细 |
| `bty_service_step` | 0 | 11-28 21:58 | 任务步骤实例 |
| `bty_service_submission` | 0 | 11-28 21:58 | 业务提交与跨域恢复意图 |
| `bty_service_task` | 0 | 11-28 21:58 | 可独立执行服务任务 |
| `bty_source_allocation_guard` | 0 | 11-28 21:58 | 来源行服务分配仲裁 |
| `bty_source_observation` | 0 | 11-28 21:58 |  |
| `bty_store_policy` | 0 | 11-28 21:58 | 美业门店政策头 |
| `bty_store_policy_version` | 0 | 11-28 21:58 | 不可变政策版本 |
| `bty_trade_binding` | 0 | 11-28 21:58 | 服务来源行数量分配 |
| `bty_work_order` | 0 | 11-28 21:58 | 服务工单 |
| `bty_work_order_context` | 0 | 11-28 21:58 |  |

## 主库请求回执（v2-166-release/06） · 1 张

| 表 | 行数 | 建表时间 | 说明 |
|---|---|---|---|
| `sys_idempotent` | 0 | 11-28 21:58 | ???????/??/??/???? |
