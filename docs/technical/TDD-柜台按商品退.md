# TDD-柜台按商品退

状态：已实现，在分支 `claude/retail-c1-line-refund-24eef2`，未合入、未部署；Pocket 未接
关联：[零售-任务清单](零售-任务清单.md) §3 T2.3、§23.3「按报价建的单整单退款后退券」；[TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md)；[TDD-订单改造C8-统一退款](TDD-订单改造C8-统一退款.md)
创建：2026-12-22 · 最后更新：2026-12-22

柜台退款现在只能填金额。这份设计让同一个退款接口能收「哪几行、各几件」：钱由后端按行算，退成的那几件回到库存，没退完的下次接着退。另补一条遗留：按报价建的单用了券，整单退完后券回到顾客手里。

2026-12-22 用户已定：柜台按商品退＝扩统一退款按行退，不走售后那一套。

## §0 对账一 · 需求 → 设计

任务清单只有一句话，这里写成验收条件。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 柜台退款带「行与件数」，金额由后端按这几行的实付分摊算；同时给金额时两者须一致 | `StoreOrderGate#lineRefundable` 放开零售门店单；金额沿用 `ServiceLineRefunds#plan` |
| AC2 | 钱退成的那几件归还库存，只还这几件 | `StoreOrderSettlementServiceImpl#closePlans` 记上件数后按行归还 |
| AC3 | 部分退之后还能再退剩下的；连退几次合计与一次退完相同；整单退完时库存合计只还一遍 | 行上已退件数与售后共用；`restoreStock` 减掉按行还过的 |
| AC4 | 行不属于这张单、重复、件数超过剩余、金额对不上，都拒绝，不留退款记录 | `ServiceLineRefunds#plan`（已有） |
| AC5 | 不带行的老写法结果不变：部分退不动库存，退完整单归还 | 不带行时不进按行那一段 |
| AC6 | 刷卡等要等结果的退款，钱退成之前不记件数、不还库存 | 沿用「钱退成了才记份数」 |
| AC7 | 按报价建、用了券的单，整单退完后券退回、可再用 | `CounterQuoteCoupons#release`，由结算服务在转已退款后调用 |
| AC8 | 部分退不退券 | 与线上单同一口径，见 §2「券」 |

**孤立项**：无。

## §1 现状与影响面

2026-12-22 按最新 v2（`0011921ca`）重核。

**柜台退款走哪**

- 接口：`POST /biz/store-orders/refunds`（退）、`POST /biz/store-orders/refunds/preview`（退前预览）、`GET /biz/store-orders/refund`（查进度），都在 `BizStoreOrderRefundController`。
- 服务：`StoreOrderRefundService#refund(Scope, RefundCmd)`。锁住门店订单定计划（每笔收款退多少，写进 `ord_refund_obligation`），提交后逐笔执行：现金记负数流水、刷卡到终端、扫码与线上原路退。三条最后都经 `StoreOrderSettlementServiceImpl#applyRefund` 落帐。

**接口其实已经能收行**

主干今天合入的美业「一张单只退一项」（`72464abb2`）和任务 E1（`55b58fef2`）已经给这两个接口的请求体加了 `lines`（`orderItemId`、`qty`），预览也会回每行还能退几份。但只对到店服务的行业单生效：`StoreOrderRefundServiceImpl#byLines` 先问 `StoreOrderGate#lineRefundable`，零售自己的门店单带 `lines` 回 `10400`。

所以这次**不加接口、不改请求体**，只放开闸门，再补零售才有的两件事：库存和券。

**按行退现在有两套算法**

| 入口 | 给谁 | 件数何时记 | 金额怎么算 |
|---|---|---|---|
| `refundLines`（只给行业端口） | 餐饮按菜退 | 定计划时先占住 | `lineRefund`：与售后同一算法 |
| `refund` 带 `lines` | 到店服务的行业单 | 钱退成了才记（`ServiceLineRefunds`） | 每行按件数累计向下取整（台币到元）；剩下的全退时退剩余可退全额 |

零售用第二套：柜台没有「先停做再退款」的审批，刷卡退款可能失败或过期，先占件数会留下「件数退了、钱没退」的行。

**库存**

- 退完归还在 `StoreOrderSettlementServiceImpl#restoreStock`：订单转成已退款的那一次，把全部 SKU 行按原件数经 `StockPort#restoreSale` 还回去，来源号 `SRF` + 门店订单号。
- 部分退不动库存（`StoreOrderRefundStockMysqlTest` 守着）。
- 本地库存的归还是直接加数，不认来源号；进销存服务按来源号去重、按原单回补。

**券**

- 按报价建的单在建单时占券（`StoreOrderServiceImpl`：`CouponPort#markUsed`，订单号用门店订单号），取消时退回（先查这张单的柜台报价有没有券额，有才调 `CouponPort#release`）。
- 整单退款不退券：线上单的退券按合并支付单号走（`AfterSaleServiceImpl#returnBenefitsIfWholeOrderRefunded`、`RefundResourceServiceImpl`），门店订单的统一退款走不到。
- 线上单的口径：合并支付单下所有门店订单都已退款或取消才退券，受平台开关 `refund.return-coupon`（默认开）管；部分退不退。

**会被改到的**

- 零售门店单（`admission_kind=STORE_SALE`、来源不是行业）的退款与退款预览。
- 整单退完归还库存的件数（只在这张单按行退过时不同）。
- 门店订单取消退券的那两行改调公共方法，行为不变。

**明确不受影响的**

- 餐饮按菜退（`refundLines`）、到店服务单按行退、美业只退一项：闸门对它们的结果不变。
- 旧人工收款单（`MANUAL_OFFLINE`）：不放开按行退，照旧按原单归还。
- 售后（`/biz/after-sale*`）、终端单独退款、异常收款退回。
- 班次、小票、算价试算。

## §2 方案

### 契约变更

- 端点：不加、不改路径。`POST /biz/store-orders/refunds` 与 `/preview` 的 `lines` 对零售门店单生效；预览的 `lines`（每行还能退几份）对零售门店单不再是空。
- 库表 / 迁移：无。
- 权限码：无（沿用 `pay:refund`、`cash:refund`）。
- 错误码：不加。沿用 `10400`（行不属于这张单、同一行给了两次、件数不是正数）、`20011`（超过这一行还能退的件数、金额与按行算的不一致、按重量卖的行）、`70086`（超过剩余可退）、`20024`（没付清或已退完）、`10409`（同一请求键换了内容）。
- i18n、配置项：无。退券沿用平台开关 `refund.return-coupon`。

### 做法

**1. 放开闸门**

`StoreOrderGate#lineRefundable` 加上零售门店单。之后 `refund` 带 `lines` 的整段（定计划、钱退成后记件数、作废没退成的、余额抵扣）零售直接用，不另写。

**2. 金额**

沿用 `ServiceLineRefunds#plan`，不改：

- 每行 = 这一行实付分摊（`paid_share_minor`，整单折扣、活动、券都已摊进去）按件数累计向下取整，台币取到元。分几次退与一次退完合计相同。
- 这次把剩下的件数全退掉时，退剩余可退全额，取整的零头一并退掉。
- 请求同时给了 `amountMinor` 时必须等于算出来的数，否则 `20011`。
- 按重量卖的行只记了整数份，不能按件退，回 `20011`；这类行用金额退。

**3. 库存**

钱退成、件数记到行上的同一个事务里，把这几件还回去：

- `ServiceLineRefunds#settle` 回这次记上了哪几次退款的哪几行；`closePlans` 对 SKU 行调 `StockPort#restoreSale`，来源号 `SRF` + 退款号（一次退款一个号，进销存服务按它去重），原单号仍是门店订单号。
- 整单退完时 `restoreStock` 改成「原件数 − 按行已经还过的件数」。没按行退过的单，这个数就是原件数，与现在一样。
- 次序：`applyRefund` 里先收计划（记件数、按行归还），再做整单归还。这样最后一次是按行退完的，最后那几件由按行归还还，整单归还算出来是 0，不重复。
- 订单已经是已退款之后才记上的件数（失败的一笔很久之后又退成）不再归还：整单归还时已经全还了。
- 归还失败只告警、不回滚退款，与现在整单归还相同。
- 库存能不能还，沿用 `StoreOrderGate#restoresCoreStock`（行业单不还）；自订行不碰库存。

**4. 券**

- 整单退完（订单转成已退款的那一次）退回报价占的券；部分退不退。理由与线上单相同：券是整张用掉的，部分退时每行退的是摊掉券之后的实付，顾客没有多拿钱。
- 受 `refund.return-coupon` 管，与线上单同一个开关。取消退券不看开关，不变。
- **12-22 与会员营销分支合并后改了做法**：整单退完的退券只留 `StoreOrderBenefitReturnConsumer` 一处，它接 `STORE_ORDER_REFUNDED`，失败会重投，活动名额一起退
  （[会员营销通用能力第三批](TDD-会员营销通用能力-第三批.md)）。结算服务里原来提交后直接退券的那段已删掉；`CounterQuoteCoupons#release` 只剩取消在用。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-core/…/trade/service/impl/StoreOrderGate.java` | `lineRefundable` 放开零售门店单 |
| 修改 | `backend/shop-core/…/trade/service/impl/ServiceLineRefunds.java` | `settle` 回这次记上的行；加 `appliedQty` |
| 修改 | `backend/shop-core/…/trade/service/impl/StoreOrderSettlementServiceImpl.java` | 按行归还库存；整单归还减掉已还的；整单退完退券 |
| 新增 | `backend/shop-core/…/trade/service/impl/CounterQuoteCoupons.java` | 按报价占的券退回 |
| 修改 | `backend/shop-core/…/trade/service/impl/StoreOrderServiceImpl.java` | 取消退券改调 `CounterQuoteCoupons` |
| 修改 | `backend/shop-core/…/trade/service/StoreOrderRefundService.java`、`…/api/biz/BizStoreOrderRefundController.java` | 只改注释：`lines` 不再只收行业单 |
| 修改 | `backend/shop-app/src/test/…/trade/StoreOrderMysqlTest.java` | 按行退、拒绝、刷卡、退券 |
| 修改 | `backend/shop-app/src/test/…/trade/StoreOrderRefundStockMysqlTest.java`、`StoreOrderRefundRemoteStockMysqlTest.java` | 真实库存、进销存客户端 |
| 修改 | `docs/technical/零售-任务清单.md`、`零售-功能清单.md` | 状态 |

### 计划

1. 写失败的测试（§5 的七条）。
2. 放开闸门；`settle` 回记上的行；按行归还、整单归还减已还。
3. `CounterQuoteCoupons`；结算服务整单退完退券；取消改调。
4. 跑相关测试类，对照未改动的 v2 判红。
5. 重出生成物、过闸门，回填 §5、§6。

## §4 给 Pocket 的对接说明

不改地址，不改已有字段。

1. 进退款页先调 `POST /biz/store-orders/refunds/preview`，只带 `storeOrderNo`。回的 `lines` 是每行还能退几份（`orderItemId`、`title`、`spec`、`qty`、`refundableQty`）。
2. 店员选好行与件数，再调一次预览带上 `lines`，拿到这几行该退多少、会走哪几条路线（`legs`），给店员确认。
3. `POST /biz/store-orders/refunds` 带同样的 `lines`。`amountMinor` 可以不给；给了必须等于预览算出的数。
4. 不带 `lines` 仍是按金额退，库存要到整单退完才归还。要让退回来的货当场回到库存，就带 `lines`。
5. 刷卡的那一笔结果是「到终端执行」，件数与库存要等终端退成才变。
6. 按重量卖的行带进 `lines` 会回 `20011`，改用金额退。

## §5 对账三 · 实现 → 需求（测试）

带库测试连本机 MySQL 9（127.0.0.1:3306），2026-12-22 实跑。

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1、AC2、AC3 | `StoreOrderMysqlTest#t23LineRefundTakesTheLinesShareRestoresThoseUnitsAndTheRestCanFollow`：3 件 7000，分三次退 2300、2300、2400；每次只还一件；重放不多退不多还；金额给错回 `20011` | 通过 |
| AC3 | `StoreOrderMysqlTest#t23RefundingTheRestByAmountAfterALineRefundRestoresOnlyWhatIsLeft`：按行退一件后按金额退完，整单归还只还剩下的一件 | 通过 |
| AC2、AC3 | `StoreOrderRefundStockMysqlTest#lineRefundPutsBackThoseUnitsAtOnceAndTheFullRefundOnlyTheRest`：真实本地库存，可售 7 → 8 → 9 → 10 | 通过 |
| AC2、AC3 | `StoreOrderRefundRemoteStockMysqlTest#lineRefundAsksTheServiceToRestoreThoseUnitsOfTheOriginalOrder`：向进销存客户端按原单回补一件，来源号带退款号；退完再补剩下的一件 | 通过 |
| AC4 | `StoreOrderMysqlTest#t23LineRefundRefusesBadLinesAndQuantities`：别的单的行、件数 0、同一行两次回 `10400`；超过剩余、金额对不上回 `20011`；没付清回 `20024`；都不留退款记录、不动库存 | 通过 |
| AC5 | 原有的 `StoreOrderMysqlTest#cashRefundsInPartsThenInFullRestoresStockAndReplaysByKey`，`StoreOrderRefundStockMysqlTest` 另三条，`StoreOrderRefundRemoteStockMysqlTest#fullRefundAsksTheServiceToRestoreTheOriginalOrder`：一行没改，照旧通过 | 通过 |
| AC6 | `StoreOrderMysqlTest#t23LineRefundOnACardPaymentCountsAndRestoresOnlyWhenTheTerminalRefundSucceeds`：到终端执行期间件数为 0、库存没动、在途的一件占着；终端退成后记件数并归还 | 通过 |
| AC7、AC8 | `StoreOrderMysqlTest#t23QuotedOrderGivesTheCouponBackOnlyWhenTheWholeOrderIsRefunded`：部分退后券仍被占，整单退完券退回，新报价带得上同一张券并建单 | 通过 |

实现前这七条新测试先跑过一遍，都是红的：`StoreOrderMysqlTest` 的五条里零售单带行回 `10400`、预览不回行；两条库存测试在同一次运行里因写错筛选没跑到，实现后才第一次跑（没有单独的红）。

**各测试类条数**（本分支）：

| 测试类 | 条数 | 结果 |
|---|---|---|
| `StoreOrderMysqlTest` | 126（新增 5） | 全过 |
| `StoreOrderRefundStockMysqlTest` | 4（新增 1） | 全过 |
| `StoreOrderRefundRemoteStockMysqlTest` | 2（新增 1） | 全过 |
| `IndustryServiceOrderMysqlTest` | 19 | 全过 |
| `FoodPrepayCounterCollectionTest` | 5 | 全过 |
| `StoreOrderSplitFlowTest` | 3 | 全过 |
| `StoreOrderServiceImplIndustryCallerTest` | 6 | 全过 |
| `BizEndpointPermTest` | 13 | 全过 |
| `ArchitectureTest` | 35 | 2 条红，v2 上已知（`implsMustLiveInDedicatedPackage`、`serviceMustBeInterface`） |
| `CoreIndustryNeutralTest` | 2 | 1 条红，v2 上已知 |
| `FoodPaidOrderRefundTest` | 9 | 6 条红 |
| `StoreOrderSplitCollectionTest` | 12 | 1 条红 |
| `MerchantP0Test` | 6 | 1 条红 |

`FoodPrepayCounterCollectionTest`、`StoreOrderSplitFlowTest`、`StoreOrderServiceImplIndustryCallerTest`、`CoreIndustryNeutralTest` 与最后三类是在把四个全限定类名改成 import 之前跑的（那次 `ArchitectureTest#noFullyQualifiedReferences` 多红一条，改后消掉）；改 import 之后重跑了前五类与 `IndustryServiceOrderMysqlTest`、`ArchitectureTest`。

最后三类的红在未改动的 v2（`0011921ca`）上单跑结果相同，不是本次带来的：`FoodPaidOrderRefundTest` 是 H2 上 `StoreOrderRefundMapper#mark` 的数值越界，`StoreOrderSplitCollectionTest#byLineCoversDishesServiceChargeAndDiscount` 是 JSON 反序列化，`MerchantP0Test#saleCannotDownloadMemberRoster` 期望 `BIZ_ROLE_FORBIDDEN` 得到 `NOT_FOUND`。

**没验证的**

- 行业插件（美业、餐饮）的测试没跑：它们取本机仓库里已装的 `shop-core`，这次不 `mvn install`。主干里对行业单的闸门结果没变（`IndustryServiceOrderMysqlTest` 19 条全过）。
- 进销存服务收到分次回补后的入帐没验（测试里服务客户端是替身）。读过服务端 `OriginalReservationRestoreServiceImpl`：按来源号去重、按原单累计不超过可回补量，支持分次。
- 退券只用券的替身验过「何时调、调的是哪张单」；真实的券服务退回（`CouponUseService#giveBack`）没在这条链上跑。
- 平台开关 `refund.return-coupon` 关掉时不退券：由 `StoreOrderBenefitReturnConsumerTest` 覆盖。
- 刷卡退款失败或过期后的余额抵扣、订单已退款之后才记上件数不再归还，这两条沿用或新加的分支没有零售的专门用例。
- 没起服务从接口走一遍；Pocket 没改。

## §6 对账二 · 设计 → 实现

提交：`d8d93246a`（TDD）→ `452750371`（实现）→ `ee121d950`（测试）→ 文档与生成物。

```
 .../shop/trade/StoreOrderMysqlTest.java            | 162 +++++
 .../StoreOrderRefundRemoteStockMysqlTest.java      |  24 +
 .../shop/trade/StoreOrderRefundStockMysqlTest.java |  31 +
 .../trade/api/biz/BizStoreOrderRefundController.java |   2 +-
 .../shop/trade/service/StoreOrderRefundService.java  |   5 +-
 .../trade/service/impl/CounterQuoteCoupons.java    |  30 +
 .../shop/trade/service/impl/ServiceLineRefunds.java |  29 +-
 .../shop/trade/service/impl/StoreOrderGate.java    |  11 +-
 .../service/impl/StoreOrderRefundServiceImpl.java  |   2 +-
 .../trade/service/impl/StoreOrderServiceImpl.java  |   3 +-
 .../impl/StoreOrderSettlementServiceImpl.java      | 107 ++-
```

与 §2 模块设计逐行对得上，多出两处：`StoreOrderRefundServiceImpl` 改了一行注释；`CounterQuoteCoupons` 与结算服务用到报价 Mapper，生成物 `docs/technical/design/旧库调用清单.md` 跟着多一行、改一行，`docs/technical/README.md` 多登记这份 TDD。

**偏差说明**

- `CounterQuoteCoupons` 做成静态方法，不是 Spring 组件：`StoreOrderServiceImpl` 有多处测试手工装配，加一个必填的组件要逐个补；静态方法只用它已有的报价 Mapper 与券端口。
- 结算服务里券端口、平台开关、报价 Mapper 的注入，12-22 合并后随退券那段一起删掉。
- 没有新接口，所以 `BizEndpointPermTest`、`ShopStoreMemberRoutes`、`docs/api/响应格式规范.md` 都没动。
- 订单已是已退款之后才记上的件数不再归还（§2 第 3 点）是实现时补的，开工前的计划里没有。

**遗留，没在这次做**

- ~~同一张零售单既走过售后退货入库、又用统一退款退完时，整单归还不认售后已经还过的件数，会多还~~：12-22 重核不成立。零售门店单开不了售后单，见 [TDD-退款后归还补全](TDD-退款后归还补全.md) §1.3。
- ~~整单退完不归还活动用量~~：12-22 合并后由 `StoreOrderBenefitReturnConsumer` 归还。
- ~~提交后退券失败没有补做~~：12-22 合并后改走事件，失败会重投。
- 按重量卖的行不能按件退；预览的 `lines` 里没有标出哪些行不能按件退。
