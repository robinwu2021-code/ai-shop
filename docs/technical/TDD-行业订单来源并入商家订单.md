# TDD · 行业订单来源并入商家订单（issue #77）

> 状态：**定稿 v2**（2026-12-04 用户确认「照 v2 定稿」）。§4-1 按本稿取向定；§4-2～4 仍待定，不挡本稿主线，落到对应部分前再定。.61 DDL 仍须单独批准。
> 关联：issue #77；`TDD-结账报价收口.md`（结账换存储、按业务单号防重；D1 把 `ord_create_intent` 补进交易库设计）；设计 `docs/technical/design/schema/ddl/05-n_trade.sql`；`db-split-manifest.csv:559`（`ord_industry_order_source` →「并入 ord_sub_order，行业订单来源是子订单的属性」）。

## §0 对账一 · 需求 → 设计

| # | 需求 | 验收 |
|---|---|---|
| AC1 | 新分库（设计交易库，无 `ord_industry_order_source`）下美业、餐饮行业单能下单、付款、查单、履约、售后、开票 | 对应流程测试在设计 DDL 库（`SHOP_TEST_TRADE_DB=separate`）上绿 |
| AC2 | 旧表 41 列每列有去向：新表同义列、经报价/意图可得，或写明不再存及其行为由谁承担 | §2.2 无「待定」 |
| AC3 | 「同一来源版本只生成一张单」仍由数据库唯一键兜底，且**在库存预占之前**生效 | 并发重复下单测试：只一次预占、只一张单 |
| AC4 | 付款现有行为不变：冻结请求比对、网关至多发起一次、查单回支付参数、多实例恢复租约 | 行业单付款流程测试与恢复测试绿 |
| AC5 | 代码中 `OrdIndustryOrderSource` / `ord_industry_order_source` 引用为 0 | grep 为 0 |

## §1 现状与影响面

- 旧表由**美业结账、餐饮下单、渠道单**共用；主程序 23 个类读写（见附录 A）。
- 它承担的不只是「子订单属性」，而是三个阶段：
  1. **下单前**：`PREPARED/RELEASED` 行在 `ord_sub_order` 插入**之前**写入（`IndustryOrderServiceImpl.java:734-735`，子单 `:825`），用于库存预占、作废墓碑、恢复；并发重复在此处撞 `uk_industry_source_version`（`:744`）。
  2. **子订单期**：`BOUND`（`:947`）、`ACCEPTED`（`:527`、`IndustryChannelOrderCommitter.java:250`）。
  3. **付款期**：`payment_*` 状态机（`IndustryCheckoutServiceImpl.java:110-175`）与恢复租约（`IndustryTransactionRecoveryServiceImpl.java:43-54、103-115`）。
- 同一事务还写 `ord_create_intent`（`IndustryOrderServiceImpl.java:698-713`），设计 DDL 里也没有它（结账收口 D1 已决定补进）。
- 同批 SQL 联着的其他设计外旧表：`ord_pricing_fee_application`、`ord_industry_fulfillment`、`ord_industry_amendment`、渠道 `ord_channel_quote/_import/_admission_guard/_preparation`。本 TDD 不处理，列入 §4；**渠道单不在本 TDD 的 AC1 内**。
- issue 引用的 `TDD-订单支付改走near-pay收单v2.md` 不在 v2 上。

## §2 方案

### 契约变更

- 端点、权限码、i18n、对外端口：无。
- 库表（.61 执行前须用户批准，SQL 先给）：见 §2.4。

### 2.1 原则

1. **下单前的事实归下单意图** `ord_create_intent`：它已有防重唯一键、请求摘要、库存需求、恢复时间。行业单用 `creation_kind='INDUSTRY'`、`operation_no` = 来源身份的确定性摘要。
2. **订单事实归子订单**：门店、买家、操作人、付款方式、库存归属、报价号落 `ord_sub_order` 已有列。
3. **价格事实归报价**：经济摘要、确认摘要、来源版本在 `ord_price_quote`（经 `quote_no`）。
4. **付款发起与恢复归 `ord_payment`**：付款结果以 near-pay 为准；ai-shop 保留「我方这笔」的冻结请求、发起闸、参数缓存与恢复租约，行为不变。若日后确认 near-pay 能按单号幂等开单并取回参数，再删这些列（另立）。
5. **子订单的 `source_operation_no` 保持「结账操作号」一个含义**，不拿来做来源防重。

### 2.2 逐列去向

| 旧列 | 去向 | 说明 |
|---|---|---|
| `tenant_no` `order_no` `sub_order_no` `entity_no` `store_no` | `ord_sub_order` 同名；下单前阶段 `ord_create_intent` 同名 | — |
| `buyer_no` | `ord_sub_order.user_no`（临客 `customer_kind/guest_no`） | — |
| `actor_no` | `ord_sub_order.operator_no` | — |
| `order_mode`（PREPAY/POSTPAY/CHANNEL） | `ord_sub_order.pay_mode` | 渠道判定改 `admission_kind='CHANNEL'`（`StatusCasMapper.java:96` 已在用） |
| `inventory_owner` | `ord_sub_order.inventory_owner`；下单前 `ord_create_intent.inventory_owner` | — |
| `quote_no` | `ord_sub_order.quote_no` | — |
| `source_system` | `ord_sub_order.caller`（行业：BEAUTY/FOOD） | 设计 `ord_sub_order.source_system` 是渠道（SELF/MEITUAN…），语义不同；报表 `IndustryReportFactsPortAdapter.java:76` 的 `source_system='FOOD'` 改 `caller`。设计字段文档的「并入自」说明须订正 |
| `source_type` `source_no` `source_version` `source_subject_no` | `ord_price_quote` 同名列（经 `quote_no`） | 仅行业单；渠道单报价在 `ord_channel_quote`（§4） |
| `source_hash` | `ord_price_quote.facts_snapshot.sourceHash` | 报价写入时须**显式**放进快照（现写的是 `factsHash`，`PriceQuoteServiceImpl.java:226`）；按它比对的 SQL 改成取报价后 Java 比对 |
| `confirmation_digest` | `ord_price_quote` 确认节 | 与结账收口 D2 一致 |
| `request_hash`（placementHash，含履约方式与整个命令） | `ord_create_intent.request_hash` | 比对点 `IndustryOrderServiceImpl.java:419、484、768` 改读意图，判定强度不变 |
| `economics_hash` | `ord_price_quote.economics_hash` | — |
| `allocations_json`（订单行 ↔ 来源行/组件/数量 + 库存证据） | 对应关系 → `ord_item.source_line_no`（**补列**）+ 已有 `source_component_ref`；库存证据 → `ord_fulfillment.inventory_receipt_json` | 不是优惠分摊，不进 `ord_price_quote_allocation`。开票取税类（`SubOrderInvoiceSourcePortImpl.java:158-161`）改按 `ord_item` |
| `status` | 见下表 | — |
| `payment_out_trade_no` | `ord_payment.pay_order_no` | 一单一行：`biz_type='SUB_ORDER'`、`source='ONLINE'`、`order_no/sub_order_no` |
| `payment_channel` | `ord_payment.pay_channel` | — |
| `payment_state` | `ord_payment.status`，见下表 | — |
| `payment_request_json` | `ord_payment.request_snapshot`（**补列**） | 冻结请求，重试比对（`IndustryCheckoutServiceImpl.java:363-371`） |
| `pay_params_json` `params_expires_at` | `ord_payment.pay_params`、`params_expires_at`（**补列**） | 查单回前端（`:303-305`） |
| `next_recovery_at` `last_recovery_code` | 下单前：`ord_create_intent.next_attempt_at/error_code`；付款期：`ord_payment.next_attempt_at`、`last_error_code`（**补列**） | 保留 CAS 租约 + 退避语义 |
| `party_no` `party_snapshot` | 待定（§4-2） | — |
| `delivery_snapshot` | `ord_sub_order.receiver_*` + `fulfillment` | 实现时逐字段核对 |
| `demand_plan_no` `demand_plan_snapshot` | `ord_fulfillment.command_snapshot` | 库存桥接 `FulfillmentStockIssueConsumer` 改读履约 |
| `demand_plan_hash` | `ord_fulfillment.demand_plan_hash`（**补列**）+ 索引 | 现按 `(tenant, entity, store, demand_plan_hash)` 查原来源（CORE V620） |
| 审计列 | 随所在表 | — |
| `uk_industry_order_no` | `ord_sub_order.uk_sub_order_no` | — |
| `uk_industry_source_version` | `ord_create_intent.uk_counter_intent_operation (tenant_no, creation_kind, caller, operation_no)`；`operation_no = SHA-256(entity_no, store_no, source_system, source_type, source_no, source_version)` 十六进制 64 位 | `operation_no` 为 varchar(64)，不截断；**在预占前**插入意图即撞键，满足 AC3 |

**旧 `status` 4 个值**（审阅核实：另外 WAITING_FUNDING/WAITING_STOCK/UNCONFIRMED 实际写在 `ord_channel_import`，DISPATCHING 是付款状态）：

| 旧值 | 新表达 |
|---|---|
| PREPARED | `ord_create_intent.status` 未提交（沿用意图现有状态） |
| RELEASED | `ord_create_intent.status=RELEASED`（作废墓碑） |
| BOUND | `ord_sub_order` 已存在，`status=WAIT_PAY` |
| ACCEPTED | `ord_sub_order.accepted_at IS NOT NULL` |

**付款状态逐值**（`ord_payment.status` varchar(10)）：

| 旧 `payment_state` | 新 |
|---|---|
| 空（未开始） | 无 `ord_payment` 行 |
| OPENING | `PENDING`，`pay_order_no` 空 |
| OPEN | `PENDING`，`pay_order_no` 有值 |
| DISPATCHING | `SENDING`（新值，CAS 闸：网关至多发起一次） |
| READY / UNPAID | `PENDING` + `pay_params` 有值 |
| UNKNOWN | `UNKNOWN` |
| SUCCESS | `CONFIRMED` |
| CLOSED | `CANCELLED` |

**「是否行业单」判定**：现用「来源行存在」（`StoreOrderMapper.java:33`、`OrderServiceImpl.java:3035`），改为 `ord_sub_order.caller IN ('BEAUTY','FOOD')`；渠道单另判 `admission_kind='CHANNEL'`，并要求渠道单也写 `caller`。

### 2.3 读写入口

- 零售内部只读组件 `IndustryOrderSourceView`：按 `sub_order_no` 组出（子订单 + 报价来源 + 订单行对应 + 付款记录）；23 个类改经它读，写入回各自的表。
- 手写联表 SQL（`PricingFeeRuleMapper` 4 处、`StatusCasMapper`、`StoreOrderMapper`）改联 `ord_sub_order`，来源比对移到 Java（同结账收口 §2.4）。
- `DataScopeRegistration` 补注册 `ord_payment`（`ord_sub_order` 已注册，`:54`）。

### 2.4 DDL（.61 须批准）

1. `ord_create_intent` 补进交易库设计（结账收口 D1，结构照主库现表）。
2. `ord_item` 加 `source_line_no varchar(40)`。
3. `ord_payment` 加 `request_snapshot json`、`pay_params json`、`params_expires_at bigint`、`next_attempt_at bigint`、`last_error_code varchar(64)`；`status` 注释补 `SENDING`。
4. `ord_fulfillment` 加 `demand_plan_hash char(64)` + 索引 `(tenant_no, entity_no, store_no, demand_plan_hash)`。
5. 文档：`ord_sub_order.source_system` 的「并入自」说明订正；`ord_sub_order.status` 注释 TO_PAY 与默认值 WAIT_PAY 不一致，一并订正。

### 计划

① 用户确认本稿与 §4 → ② 失败测试（设计 DDL 库上：并发重复下单只一次预占、付款冻结比对/至多一次发起/查单参数/恢复租约、开票税类）→ ③ `ord_create_intent` 承接下单前阶段 → ④ 子订单与 `ord_payment` 写入改向、`IndustryOrderSourceView` → ⑤ 手写 SQL 改造 → ⑥ 删实体与 Mapper → ⑦ DDL 交付 .61（批准后）。

## §4 待确认

1. **已定（2026-12-04）**：**付款列放 `ord_payment` 补列**（行为不变，§2.1-4）还是先确认 near-pay 能否按单号幂等开单、取回支付参数后再精简——本稿取前者。
2. **行业单参与方 `party_no/party_snapshot`**：餐饮是用餐方（可落 `ord_visit_attendee`），美业是顾客档案——落子订单补列，还是各回行业库。
3. **渠道单**：`ord_channel_*` 四张设计外表与渠道单的来源身份（改读 `ord_sub_order.source_system/channel_order_no/external_revision` 或 `chn_order`）另立 TDD，还是并入本稿。
4. `ord_pricing_fee_application`、`ord_industry_fulfillment`、`ord_industry_amendment` 是否同批处理（不处理则履约、改单、费用路径在新分库仍缺表）。

## §5 审阅记录

- 2026-12-04 独立审阅（对照代码与 05-n_trade.sql）：阻断 4（状态列表错且漏下单前阶段、漏 `ord_create_intent`、防重生效晚于预占、付款列「不再存」破坏行为）、应改 5（渠道单来源不在 `ord_price_quote`、`allocations_json` 去向错、`source_operation_no` 已有含义、`biz_type` 取值错、行业单判定未交代）、小 2。v2 已全部按审阅意见改写；渠道单相关移入 §4-3。
- 2026-12-04 用户确认照 v2 定稿。

## §6 对账二 · 实现记录

（未开始）

## 附录 A · 读写旧表的主程序类

`IndustryOrderServiceImpl`、`IndustryCheckoutServiceImpl`、`IndustryFulfillmentServiceImpl`、`IndustryChannelOrderStore`、`IndustryChannelOrderCommitter`、`IndustryChannelStockPreparation`、`IndustryOrderAmendmentServiceImpl`、`IndustryAfterSaleServiceImpl`、`IndustryTransactionRecoveryServiceImpl`、`PaymentLifecycleServiceImpl`、`OrderServiceImpl`、`RefundFinancialOwnerServiceImpl`、`OriginalRefundEvidenceServiceImpl`、`IndustryReportFactsPortAdapter`、`StoreRelinkHostFactsPortImpl`、`SubOrderInvoiceSourcePortImpl`、`FulfillmentStockIssueConsumer`、`DataScopeRegistration`；Mapper `TradeMappers`、`StatusCasMapper`、`StoreOrderMapper`、`PricingFeeRuleMapper`。
