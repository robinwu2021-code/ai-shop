# TDD-美业与零售隔离

状态：实施中（2026-12-22 用户定：整理美业与零售的隔离，零售核心功能美业统一调 API；分会话并行，全部完成后合并、统一打包）
档位：2（删端点、跨插件与宿主交易、跨 Pocket；库表只停用不删）
关联：[美业-节点清单与流程](美业-节点清单与流程.md) §0、§1（规则出处）· [TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md) · [美业-任务清单](美业-任务清单.md) 1.10、1.11、1.15、1.17、3.1
创建：2026-12-22 · 基线 ai-shop v2@4e6149512、Pocket main@c5821672 + 三个未合并分支

## 0. 规则

1. **零售的核心功能只有一份，在零售侧。** 商品、价格、试算、订单、收款、退款、履约、库存、会员、发票、打印，美业一律调零售的 API，不自己存、不自己算、不读写对方的表。
2. **「调 API」在后端指 `shop-base` 的 `spi.*` 接口。** 内嵌部署时进程内调用，独立部署时由 `beauty-channel` 的 `Remote*Port` 走 `/internal`，接口是同一套。端上（Pocket、H5）直接调零售的 HTTP 接口。
3. **零售不认行业。** `caller`、`sourceSystem` 是调用方传来的数据，零售原样存回。行业差异只准写在 `StoreOrderIndustryPolicy` 一张表，或由行业插件登记的端口提供，不准散写 `"BEAUTY"`、`"FOOD"` 判断。
4. **回写靠事件，消费者放在美业插件里。** 宿主里不放美业的消费者、任务和端点。
5. **表只停用不删。** 删表另批、由 root 执行。

## 1. 归属

### 1.1 能力

| 能力 | 归谁 | 美业怎么用 | 现在 |
|---|---|---|---|
| 门店营业策略、资源、班表、技能、预约、资源占用 | 美业 | 自己的服务，`n_industry` | 符合 |
| 到店、接待、工单、任务、步骤、参与人员、关单 | 美业 | 同上 | 符合 |
| 服务项目建档、门店价、上下架、销售目录 | 零售 | `StoreSalesCatalogPort`、`ServiceCatalogFactsPort`、`ServiceProductFactsPort` | 符合 |
| 商品名称（通知、单据上显示） | 零售 | `GoodsCatalogQueryPort`，只读名称 | 符合，12-23 加（[TDD-美业通知提醒与单据打印](TDD-美业通知提醒与单据打印.md)） |
| 实物商品的门店价与库存（随单买商品） | 零售 | `StoreGoodsQuotePort` 取价；库存由零售随门店订单锁、扣、还，美业不碰（[随单买商品](TDD-美业随单买商品.md)） | 符合 |
| 服务定义的发布与事实 | 零售存，美业编 | `ServiceDefinitionPort` | 符合 |
| 门店订单：建单、取消、读取 | 零售 | `IndustryStoreOrderPort` | 新路符合；旧路还在（§1.2） |
| 收款：现金、刷卡、出码、付款链接；退款 | 零售 | 端上直接调门店订单接口；付款链接 `StoreOrderCollectionPort`；`IndustryOrderRefundPort`：查各行实付与已退（[只退一项](TDD-美业只退一项作废对应任务.md)），批准了的服务售后从这里退（[售后与按量退](TDD-美业售后与按量退.md)）；`IndustryTerminalRefundPort`：那次退款里刷卡各笔的申请号，只读（[第三批](TDD-美业核心流程补齐-第三批.md)）；`StoreOrderEvent`：只读订单事件的载荷，不是调用端口 | 新路符合；旧路还在 |
| 试算、会员价、券、改价、免单 | 零售 | `PricingCheckoutPort` 试算、`IndustryOrderPort` 按试算单建单；美业登记 `PricingSourceFactsPort`（带 `PricingSourceRef`、`PricingSourceFacts`、`IndustrySourceDeclaration`） | 美业侧已接（[TDD](TDD-美业接零售试算与记履约.md)）；零售侧收款、退款放开在 E1；会员价零售还没有 |
| 记履约（服务已完成） | 零售 | `IndustryFulfillmentPort` | 美业侧已接，只对走试算建的单记 |
| 库存、耗料 | 零售 / 进销存 | 与餐饮共用 `InventoryReservationPort` | 旧接口 `ExecutionStockRetentionPort` 随旧路停用；新接法待用户定 |
| 会员、顾客、人员、门店 | 平台 / 会员 | `CustomerIdentityPort`、`Personnel*Port`、`StoreDirectoryPort` | 符合 |
| 发票、小票、日报 | 零售 | 跟着门店订单走，美业不另做 | 符合 |

### 1.2 后端代码：已经干净的和还混着的

**已经干净**：美业插件的 SQL 只读写 `bty_*`、`rsv_*`、`ind_*`；宿主没有任何代码读写这些表；餐饮、运营端、H5、Pocket 新分支都不调美业旧结账接口。

**还混着的**（约 1.4 万行，都在宿主）：

| 块 | 位置 | 处理 |
|---|---|---|
| 旧结账与准入 | `CheckoutPort`、`ManualServiceAdmissionPort` 及 `CheckoutService*`、`CheckoutPayment*`、`CounterOrder*`、`CounterEconomic*`、`ManualServiceAdmission*`、`OfflineReceipt*` | 退役 |
| 旧执行授权 | `ServiceExecutionPort`、`…SourcePort`、`…PreparationPort`、`…EvidencePort` 及实现、恢复任务 | 退役 |
| 旧耗料保留 | `ExecutionStockRetention*`、`ExecutionRetention*`、`ExecutionStockMirror*` | 退役；库存侧对它的守卫一并去掉 |
| 旧端点 | `/biz/service-orders/*`、`/biz/checkout/*/offline-receipts`、`/mp/checkout/*`、`/internal/trade/checkout*`、`…/manual-service-admission*`、`…/service-execution*` | 删除，连同映射表、权限表与接口清单里的行 |
| 宿主里的美业消费者 | `BeautyStoreOrderPaidConsumer` | 删除，插件自己消费 |
| 写死的行业判断 | `IndustryOrderServiceImpl`、`IndustryFulfillmentServiceImpl`、`IndustryOrderAmendmentServiceImpl`、`PricingManualPlanCompiler`、`Pricing*` | 改成「来源系统已登记」 |

### 1.3 Pocket

| 部分 | 归谁 | 现在 |
|---|---|---|
| 预约、服务单、服务项目展示、技师排班页 | `feature:beauty` | 符合；只依赖 `core:*`，不依赖别的 feature |
| 结账收款页、现金、刷卡、出码、退款、订单页 | `feature:sale`、`feature:orders` | 符合；美业把已建好的门店订单交过去收 |
| 店售商品（`beauty-products`） | 零售商品 | 用专门的快照种类，要核对是否等于零售商品 |
| 顾客查询 `/biz/members`、人员 `/biz/personnel` | 会员、员工 | 美业自己又写了一套调用 |
| 技师任务动作 `/biz/x/beauty/work-order/task-*` | 美业 | 写在共用的 `feature:staff` 里 |

## 2. 任务

| # | 任务 | 改哪里 | 依赖 | 状态 |
|---|---|---|---|---|
| A | **美业插件只走零售 API**：去掉旧结账、旧准入、旧执行授权、旧耗料保留的调用与 `Remote*`；开工只看零售订单已付；加白名单测试，插件只准用 §1.1 列的零售端口 | `backend-plugins/shop-industry-beauty` | — | 完成，12-22 合入 |
| B | **宿主退役美业旧交易代码**（§1.2 前五行）；写 ADR；补「宿主不得再出现美业交易代码」的守卫 | `backend/`（不含 C 的文件） | 删端口定义要等 A 合入 | 完成，12-22 合入 |
| C | **零售行业端口放开**：来源已登记即可用，餐饮行为不变 | `IndustryOrder*`、`IndustryFulfillment*`、`IndustryOrderAmendment*`、`Pricing*` | — | 完成，12-22 合入 |
| D | **Pocket 隔离**：合三个待合分支；技师任务调用搬回 `feature:beauty`；会员、人员、店售商品改用共用接口；加模块依赖守卫 | `../pocket` | — | 完成，12-22 合入 Pocket 本地 main（`531c9f00`） |
| E1 | **零售放开服务单的当面收款与退款**，删掉没人用的旧端口定义，收尾（§2.1） | `backend/`、脚本、生成文档 | A、B、C 合入 | 完成，12-22 合入（§5） |
| E2 | **美业接零售试算与记履约**：登记 `PricingSourceFactsPort`，完工记履约（任务清单 1.10、1.15；§2.1） | 美业插件 | 与 E1 同时，按 §2.1 的约定 | 完成，12-22 合入 |
| F | 合并、整体回归、统一打包（后端含美业插件、运营端、Pocket） | — | A～E | 12-22 A～E 已合入 v2，整体回归与隔离前相比没有新增失败；同日在合入后的提交上打包，未部署 |

### 2.1 任务 E 的约定

**哪些单走试算。** 门店启用了美业的定价配置，就先试算、再按试算单建行业订单，完工记履约；没启用的门店照旧按门店现价建门店订单，付清即交付。判断只有一处：`PricingCheckoutPort.configured(scope, "BEAUTY")`，看配置、不看报错。试算本身失败就提示重试，**不许退回门店现价**，否则同一张工单会出现两种价。

| 约定 | 内容 | 谁做 |
|---|---|---|
| `PricingCheckoutPort.configured(Scope, String sourceSystem)` | 该来源已登记，且门店有唯一一份启用的定价配置时为真；只读配置，不验能力证据 | E1 实现（含 `/internal`），E2 调用 |
| 行业先付单可当面收款 | 现金、刷卡、出码、付款链接、分账对「已登记来源的先付单」一视同仁；收款途中不被超时关单；`STORE_VERIFY` 单付清后进「履约中」 | E1 |
| 行业先付服务单可走门店统一退款 | `/biz/store-orders/refunds` 认 `STORE_VERIFY` 的行业先付单，按行退；退完发 `STORE_ORDER_REFUNDED`。餐饮先付单的退款入口不变 | E1 |
| 事件 | 付清发 `STORE_ORDER_PAID`，取消发 `STORE_ORDER_CANCELLED`，`caller='BEAUTY'`，与门店订单同一格式 | E1 核对，E2 消费 |
| 订单号 | 美业对外只暴露门店订单号，Pocket 不用区分两种单 | E2 |
| 记履约 | 每完成一项任务按累计数记一次，失败由恢复任务补，不影响技师完工 | E2 |

**`/biz/register/products` 加 `type`**（`NORMAL`、`FRESH`、`SERVICE`、`VIRTUAL`、`CARD`），只加字段：只有开单权限的收银员要靠它认出实物商品。E1 做。

**文件不交叉**：A 只动美业插件，B、C 都动 `shop-core` 交易代码但按上表分文件；共用的 `core-industry-neutral-baseline.txt`、映射表与生成文档各删各的行，由 F 合并时统一重出。

**不在这次范围**：删表；库存耗料新接法；H5 预约页；关单与技师开始/完成（任务清单 1.5、1.6）；旧 V4 柜台单的数据处理。

## 3. 验收

| AC | 内容 | 谁 |
|---|---|---|
| AC1 | 美业插件主代码引用的零售端口都在白名单内，由测试守住 | A |
| AC2 | 宿主主代码里没有美业交易代码；`CoreIndustryNeutralTest` 转绿，基线只剩有理由的条目 | B、C |
| AC3 | 餐饮、零售、美业现有用例全过（既有失败除外），餐饮行为不变 | A～C |
| AC4 | 预约到店、现场开单 → 送审建单 → 收款 → 开工 → 完工 → 退款，走新路全通 | A |
| AC5 | Pocket 各 feature 互不依赖，`feature:staff` 里没有 `/biz/x/beauty` 调用 | D |
| AC6 | 美业工单能走零售试算与改价，完工后零售侧能看到履约 | E |

## 4. 风险

- **旧单**：退役后，还没结清的 V4 柜台单在美业账单里读不到收款状态。代码可以先合并；**换包之前要在 .61 只读核一次有没有未结旧单**，有就先处理。（12-23 起未付的旧单可以在订单页收款或取消，见 [TDD-美业旧柜台单收尾与明细码词条](TDD-美业旧柜台单收尾与明细码词条.md)。）
- **回退**：换包后回退到旧包可行，表没有删，新单数据两边都认。
- **台币零头**：试算按两位小数，收单只收整数元，打折可能算出收不了的零头。口径待用户定；定之前美业门店不启用带折扣的定价配置。
- **券与储值能力查询**：near-pay 对来源 `BEAUTY` 会返回什么没核实，启用美业定价配置前要先联调。
- **旧版 Pocket**：仍调旧结账接口的版本在换包后不能结账，要与新版 Pocket 一起发。

## 5. 实现记录

### 任务 B：宿主退役旧美业交易链（2026-12-22）

决定、旧单影响、停用的表、上线与回退见 [ADR-072](ADR/ADR-072-宿主退役旧美业交易链.md)。

- 旧结账与准入、线下收据、执行授权、耗料留存的实现、端点、恢复任务、schema 校验已从宿主删除；路径映射、门店准入、权限登记、接口清单里的行一并去掉。
- 门店订单通用收款不再认旧柜台单（12-23 用户改定：重新能收款、取消，直到结清）；旧单仍在订单列表与详情里，已付的能退款，退完按原单占用归还库存。
- 库存侧原来借留存守卫做的「锁记录未删除」检查改成 `StockLockRoots`，四处共用。
- 守卫：`LegacyBeautyTradeRetiredTest`；旧单行为：`StoreOrderMysqlTest` 的 `historical…` 用例。
- 端口定义仍在 `shop-base`，等任务 A 合入后再删。

### 任务 E1：零售放开服务单的当面收款与退款（2026-12-22）

**收款放行条件**（全部满足）：订单是行业先付单（`admission_kind=LEGACY_FUNDED`、`order_kind=NORMAL`），`caller` 在 `StoreOrderIndustryPolicy` 登记过，状态 `WAIT_PAY`。现金、刷卡、出码、付款链接、分账、收款对账同一套条件，写在 `StoreOrderGate`。刷卡必须一次收完剩余应付。

- 收齐后 `STORE_VERIFY` 单转「履约中」，不碰库存；重复到账记 `DUPLICATE`，取消后才到账记 `LATE` 并自动原路退回。
- 超时关单先锁合并支付单、再锁门店订单，锁住后才看有没有收款在途或已收部分款；刷卡入账同一锁序。

**退款放行条件**（`/biz/store-orders/refunds`，全部满足）：门店销售单，或 `fulfillment=STORE_VERIFY` 的行业先付单；状态是待履约、履约中或已完成；操作人对每一笔原收款有对应的退款权限。餐饮先付单（`DINE_IN`）仍走原入口。

| 字段 | 说明 |
|---|---|
| 请求 `lines[]{orderItemId, qty}` | 可选，只收 `STORE_VERIFY` 行业先付单；与 `amountMinor` 同时给时两者必须对得上 |
| `preview` 返回 `lines[]` | 每行买了几份、还能退几份；`orderItemId` 从这里取 |

- 每行按累计份数向下取整分摊（台币到元），分几次退与一次退合计相同；剩下的全退时退剩余全额，零头一起退。
- 每一笔都退成才把份数记到订单行；在途的份数占着，不能再退。退款成功事件比应答先到也只记一次。
- 只退成一部分的，按整张单算余额：按行退已付出的钱，减去已记份数和在途各次值的钱。下一次先抵掉余额、只补差额；余额刚好够时不再付钱，只记份数，回应金额 0、没有退款笔；余额超过这次要退的份数时报 `CONFLICT`，要改选或多选几份。新的一次定下后，之前没退成的作废，不再记份数，晚到的钱只进余额。
- 没做的份数都退了、做过的都做完了，订单随退款到账转「已完成」；钱退完转「已退款」。按重量、时长卖的行不能按份退。
- 只给金额不给 `lines` 的退款仍可用，不减份数。

**事件**：`STORE_ORDER_PAID`、`STORE_ORDER_CANCELLED`、`STORE_ORDER_REFUNDED` 与门店订单同一格式，`caller` 是来源系统。

**行业看单与取消**：`IndustryStoreOrderPort.get` / `cancel` 认到店服务的先付单。取消只收没付款的：先撤收款码与付款链接，再关合并支付单；刷卡进行中、已收一部分、已付清的拒绝，已取消的原样返回。取消事件的 `event` 是 `CANCEL`，超时关单是 `TIMEOUT`。`paidMinor` 是收进来的合计，退款不减。

**`configured`**：`PricingCheckoutPort.configured(scope, sourceSystem)`，独立部署时走 `/internal` 端点。来源没登记回假；调用失败会抛错，**调用方不得当成「没启用」**。

**顺带修正**：建行业订单时按 `pay_group_no` 查来源表，而那张表只有 `order_no` 列，真库上必错；改用 `order_no`。

**删除**：旧结账、人工准入、线下收据、执行授权、执行证据、耗料留存的端口定义与编解码，柜台活动契约，以及随之没有调用方的共用端口方法；守卫 `LegacyBeautyTradeRetiredTest` 覆盖到 `shop-base`。`CounterCampaignFence` 留着：它对应 V603 的触发器，表不删它就不能删。

**验证**：`IndustryServiceOrderMysqlTest`（真 MySQL，非餐饮来源，18 条）；餐饮与门店单行为由 `StoreOrderMysqlTest` 118 条守住。

**没解决的**

1. 正式交易库 `n_trade_full` 缺 `ord_industry_fulfillment`、`ord_industry_fulfillment_progress`、`ord_store_pricing_config`、`ord_industry_amendment`、`ord_points_refund_execution`（依据 2026-12-22 的《全库表清单》，E1 没有连现场库核对）。`ord_industry_order_source`、`ord_create_intent` 现场有，但不在设计里，仓库的 `db/n_trade` 建表脚本也没有，列是否够用未核对。补齐之前行业先付单在正式库上走不通，美业门店**不能启用定价配置**（见「行业订单来源并入商家订单」）。 另外 `ord_create_intent` 的约束 `ck_counter_intent_party` 只准备放行餐饮散客单（`53-trade-food-party-intent.sql`，未执行），美业临客单启用前要同样放宽。
2. 当面收齐的行业单不会自动开票：付清事件带的是门店订单号，开票消费者按合并支付单号找单。餐饮原来就这样，改了餐饮会从不开变成开，口径待定。
3. 台币实付不是整元的单，最后一次全退会被拒，与 §4「台币零头」同一口径。
4. 只收了部分款的单没有退款入口：统一退款不认待付款的单，超时又不关。餐饮同样。
5. 应付为 0 的单（全额免单）没有入口转已付：柜台不收 0 元，员工代下的单也走不到顾客侧出口。启用带免单的定价配置前要定做法。
6. 建单在占位之后、落单之前失败，会留下 `PREPARED` 占位行；员工代下单时恢复任务放不掉，只积累残留与告警，不影响重新送审。
7. 已付出的钱超过没做的全部份数时，按行退一直报 `CONFLICT`，只能连做过的一起全退或人工处理。要失败的退款很久后又退成才会遇到。
8. 只退钱（不带 `lines`）与按行退分开算：先用「只退钱」补过差额，之后按行退不会扣掉那笔。端上应只用一种。
9. ~~`IndustryStoreOrderPort.View` 没有已退金额~~ 合并时已补：`View` 与门店订单视图加 `refundedMinor`（取 `ord_store_order.refunded_minor`），美业工单账单的「已退」「净收」随部分退款变。
