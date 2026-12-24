# TDD-餐饮结帐的整单折扣、抹零、会员与券（B5.1、B5.2）

状态：规则已定（2026-12-23，用户「全部照建議」），后端已写。零售的「服务费不打折」（X20）2026-12-24 已写。先付单的人工折扣 2026-12-24 已加授权（§3 末），等零售放行；先付单用活动与券、Pocket 页面未做
档位：1（结帐请求加字段、加一个试算端点；库表、权限码、错误码不变）
关联：餐饮任务清单 B5.1、B5.2、C5.2；[TDD-行业结账用活动和券](TDD-行业结账用活动和券.md)；[TDD-零售柜台服务端算价](TDD-零售柜台服务端算价.md)；[TDD-餐饮拆菜移批后的结帐](TDD-餐饮拆菜移批后的结帐.md)
创建：2026-12-23 · 基线 `8c0febd8f7`

## 结论

1. 零售的整单折扣，算法与权限码能直接用在先吃后付的结帐；端口不用改。它没有折扣上限，也没有主管批准。
2. 先付单现在用不了任何优惠：零售的试算引擎带券就拒，先付单带让价也拒。要零售先做，建议开业后再做（C5.2）。
3. 拆成两桌时不用另外分折扣：各桌各结各的，折扣、会员、券只作用在自己那张结帐单上。
4. 不用另做抹零：台币不到一元的零头，结帐时已经自动舍掉。
5. 会员、活动、券的后端已经能用，与零售柜台逐项对过，一致。

## §1 规则（2026-12-23 已定，照「定下的」一栏）

| # | 问题 | 定之前 | 定下的 |
|---|---|---|---|
| 1 | 谁能打折 | 零售：老板、店长（权限「收银时改成交价」）。店员送出去会被服务端拒绝 | 老板、店长直接打；店员要店长当场输密码或 PIN |
| 2 | 折扣要不要上限 | 零售没有上限，只要不减成负数 | 先不设上限；必须填原因；至少收 1 元（整单免费另走赠菜 B4.4） |
| 3 | 用了券还能不能再打折 | 零售现在可以叠。10-22 的规则稿写的是券后禁止人工打折，没有实现 | 不能叠，二选一。店里的活动可以和人工折扣一起用 |
| 4 | 服务费、包装费参不参加打折 | 用券时，服务费会跟着打折 | 折扣和券只减菜钱，服务费照收。券这一半要零售改 |
| 5 | 店里正在做的活动，结帐时要不要自动带上 | 零售柜台自动带；餐饮不选就不用 | 自动带上，店员可以拿掉 |
| 6 | 要不要抹零（例如 1,234 收 1,230） | 不到一元的自动舍掉，没有更大的抹零 | 不另做；要抹就用「减 4 元」，算作人工折扣，同样要权限、填原因 |
| 7 | 先付单（先付后吃、先付外带）要不要也能打折、用券 | 都不能用 | 开业后再做；开业时先付单按原价收 |

第 3 条只问餐饮。零售柜台要不要一起改由零售定，已写进给零售的说明。

## §2 现状

### 零售的整单折扣

| 问题 | 答案 | 位置 |
|---|---|---|
| 怎么打 | 减固定金额，或按比例（九折 = `payableRateBp` 9000）；可填原因，不必填 | `BizStoreOrderQuoteController.ManualBody` |
| 按什么算 | 活动、券之后剩下的金额；减额向下取到整元 | `CounterQuoteServiceImpl#manual` |
| 谁能打 | `biz:order:reprice`；内置角色里老板、店长有，店员没有 | `V694__store_order_role_permissions.sql` |
| 上限 | 没有。超过剩余金额才拒绝（`STORE_ORDER_TOTAL_INVALID`） | `StoreOrderBenefitPricing#manual` |
| 主管批准 | 柜台没有。报价接口也不收授权单 | 同上 |

零售另有一套带上限与审批的人工改价（`PricingManualAdjustmentServiceImpl`）：每店每个原因设自批额、最高额、最低实付比例，店员提出后由老板批。
它绑在试算引擎上，后付整桌结帐不走那条；而且只有老板能批，店长不行；单子默认 120 秒过期。不建议用在收银台前。

店长当场授权已有现成的：`POST /biz/auth/manager-grants` 签一张 5 分钟、一次有效的授权单，`ManagerGrantPort#consume` 核销。门店退款、储值退款在用。`biz:order:reprice` 可以授权。

### 行业端口

`IndustryStoreOrderPort.CreateCommand.discountMinor` 是整单优惠，排在活动、券之后，端口自己不核权限。
餐饮已经用它装批次级优惠和取整零头。人工折扣可以加进同一个数，所以零售不改也能用；代价是零售那边分不出哪部分是人工打的（§4）。

### 先付

先付单走 `PricingCheckoutPort`。选了券、储值或积分回 `PRICING_OWNER_UNSUPPORTED`；
餐饮的来源声明 `prepaidConcession=false`，先付单有让价就不建单（`IndustryOrderServiceImpl` 1233 行）。所以餐饮单方面做不了。

### 会员、活动、券

后付整桌结帐、店员后付外带的后端都已收 `memberNo`、`activityMode`、`activityNos`、`couponNo`；Pocket 页面已合入，没接真后端走过。
清单 SF-06 第 1 步写「Pocket 结帐只送 checkNo」已经过时（Pocket `ebeaff5b`）。

服务费为什么会被券打折：服务费以「其他费用」一行进门店订单，零售算券时用的是全部行的合计。活动不受影响，没有货号的行不参加活动。

## §3 做法

### 各场景怎么走

| 场景 | 折扣、会员、券在哪一步 |
|---|---|
| 堂食后付 | 整桌结帐时。点菜、加菜都按原价 |
| 店员后付外带 | 按批次结帐时，规则相同 |
| 先付（堂食、外带） | 开业时没有；以后在下单报价时定，付款后不能再改 |
| 拆成两桌 | 拆完各桌自己结。每桌可以各带一位会员、一张券；减固定金额只减在选的那一桌。结帐中不能拆，先取消收款 |
| 分几个人付 | 同一张单的钱，折扣只算一次 |
| 结帐后退菜 | 按这道菜实付的退，折扣自然按比例退回；整单退完券才退 |
| 断网收款 | 不能用券、不能打折，与现在一样 |

批次原有的差额仍按菜分到各桌（[拆菜 TDD](TDD-餐饮拆菜移批后的结帐.md) §2），发生在结帐折扣之前，两者不相干。
各批的应收记的都是优惠前的数，所以日结「这批收齐没有」不受折扣影响。

### 接口

| 接口 | 变化 |
|---|---|
| `POST /biz/x/food/check/quote`（新增，已写） | 结帐前试算：只读，不锁桌、不占券。入参同结帐（没有 `expectedDueMinor`），权限同结帐。返回 `goodsMinor` 菜钱、`feeMinor` 服务费等费用、`discountMinor` 一共减了多少、`dueMinor` 应收、`discounts` 各项优惠；菜钱 + 费用 − 减的 = 应收。结帐会拒绝的它一样拒绝，这桌已在收款回 `CONFLICT` |
| `POST /biz/x/food/batch/settlement/quote`（新增，已写） | 后付外带结帐前试算。入参同按批次结帐（没有 `expectedDueMinor`、`grantNo`），`version` 过期回 `CONFLICT`；返回同上，`batchNo` 有值、`checkNo` 为空。只读，不锁批次；已收款、正在收款或作废了回 `CONFLICT` |
| `POST /biz/x/food/checks/checkout`、`/biz/x/food/batch/settlement/create` | 加可空 `expectedDueMinor`、`manual`、`grantNo`（已写）；试算也收 `manual` |

- `manual`：`kind`（`AMOUNT` / `PERCENT`）、`amountMinor` 或 `payableRateBp`，与零售同名同义；`reason` 必填，最多 64 字。
- `grantNo`：店长授权单号，与 `manual` 并列，不在它里面。操作人自己有 `biz:order:reprice` 时不看；没有又不带就回 `BIZ_ROLE_FORBIDDEN`。试算不要授权。
- `expectedDueMinor`：店员在试算页看到的应收。对不上回 `PRICE_CHANGED`，不落结帐单、桌台退回用餐中，店员重新确认（B5.2 的「价格变了要重新确认」），同一个请求键可以再用。这桌已经在收款、或同一请求重送时不核对，直接回原来那张，以它的 `dueMinor` 为准。它不进请求摘要。
- 都不带时行为、请求摘要与从前一样；没有费用的桌，快照也一样。

### 算价与快照

- 整桌的试算与结帐都走 `DiningPostpayCheckout#priced`，只有这一段；后付外带的试算与结帐都走 `#pricedBatch`。会员、活动、券与人工折扣两边同一段（`#promoted`）。
- 结帐单快照的 `dueMinor` 是折后应收，`feeMinor` 是服务费等费用，分开存；没有费用时不带 `feeMinor`，旧快照也没有。费用不打折（§1 第 4 条），`feeMinor` 就是实收的数。
- 收款中的整桌帐单读快照的菜钱与费用，应收读门店订单，不重算合计。
- 付款后退菜本来就按快照的行对应门店订单的行，退实付；日结本来就读结帐时写下的各批应收，按比例分门店订单实收。两处这次都没改。日结不单列服务费，要列时读 `feeMinor`。

### 人工折扣的步骤

1. 核权限（`BizSettlementController#confirm`）：操作人有 `biz:order:reprice` 直接过；没有就要带授权单。
2. 按会员、活动算出折前应收。和券一起送回 `BAD_REQUEST`。
3. 算人工减额：基数是活动之后的菜钱，不含服务费；向下取到整元，与零售柜台同一算法。减过菜钱、减不到一元、折后不足 1 元，都回 `STORE_ORDER_TOTAL_INVALID`。
4. 减额并进 `discountMinor`，在 `discounts` 里另列一项 `MANUAL`，名称是原因。
5. 核对 `expectedDueMinor`，对得上才核销授权单。按这次结帐的请求键核销：同一请求重送还认，取消收款后再打折要重新授权。
6. 结帐单快照记下种类、数值、减额、原因、操作人、批准人；建好门店订单后写一条操作记录 `CHECKOUT_DISCOUNT`（记在这桌，外带记在这一批），一张结帐单只有一条。轮询补建用快照，不重新算、不再要授权。

已经在收款时换折扣，与换券相同：回 `CONFLICT`，先取消那次收款。

店长授权在独立部署时还没有远程实现；餐饮现在嵌在商城里跑，可以直接用。

### Pocket

- 结帐页的「會員與優惠」加整单折扣与原因；没权限的点了弹店长授权。
- 先调试算显示各项减额与应收，确认后再结帐。
- 第 5 条定「自动带上」时，默认送 `activityMode=AUTO`，后端不用改。

### 零售做什么

交接说明放在共享笔记 `零售-餐饮结帐折扣与券.md`。开业前要的只有「服务费不参加券」一件，而且只在第 4 条选「不参加」时才要；其余可以晚。

### 先付单（餐饮的第一步，2026-12-24）

零售让先付报价收下 `selection.manual`、并在报价里原样带回 `manual`（[零售-先付单用活动券与整单折扣](零售-先付单用活动券与整单折扣.md) §3）。餐饮管的是谁能用：

- **试算不查，下单才查**，与整桌结帐相同：没权限的店员也能先看价。选了人工折扣、活动或券，返回的报价却没带回 `manual`、`discounts`，就回 `40190`：对方没认出来，不能照原价下单（顾客报价也一样）。
- **下单**：`POST /biz/x/food/batch/place` 加可选的 `grantNo`。报价里的 `manual` 不为空时：有 `biz:order:reprice` 的直接过；没有的要带店长授权单；都没有回 70006。
  判断放在 `DiningOrderServiceImpl#staffPlace`，看的是报价，不是请求体，所以旧路径 `/stores/{storeNo}/batches`、独立部署的内部接口、预约预点转单都拦得到。后三个里只有旧路径认得出操作人自己有没有权限，都带不了授权单。
- 授权单在其他核对都过了、购物车也锁住之后才核销（车被别人动过时先被挡下，授权单还能用），按这次下单的请求键：重送还认同一张。`grantNo` 不进请求摘要，重送可以换一张。已经放行过的单重送，不再要授权。
- 授权人与授权单号冻结在批次的 `frozen_request`；绑定零售单的同一个事务里记一条操作记录：`ORDER_BATCH`、`CHECKOUT_DISCOUNT`、原因、减额、应收、授权人。建单结果不明、后来补上的单也会记。
- 至少收 1 元、券与人工折扣二选一、只减菜钱由零售报价算；1 元这一条下单时再核一次。
- 后付的点菜单带了人工折扣、活动或券，一律回 `BAD_REQUEST`，都在整桌结帐时算。店员与顾客下单都拦：不建点菜单时请求到不了零售，不拦就会折两次。
- 顾客报价带 `manual` 或 `memberNo`、顾客下单用了带 `manual` 的报价，都回 `BAD_REQUEST`。

- **建单时带授权人**：`Command.manualApprovedBy` 填员工号，零售收到带折扣而没带它的单会拒。自己有改价权限的填操作人，没有的填批授权单的店长；从批次里读，重送和补做填的都是第一次那个人。操作记录里的授权人仍只在用了授权单时才写。
- 有改价权限、但查不到员工号的帐号：不打折的单照样能下，打折回 `FORBIDDEN`。

- **店员看到的话**：没权限又没授权单时是「这一步需要「收银时改成交价」的权限……」（70006），授权单失效、折后不足 1 元各有自己的提示。
  餐饮独立部署时下单被拒带错误码名，商城照名字还原这三种，不再变成「服务出错」。

还没做：Pocket 先付单选活动与券的画面、`discounts` 存档；独立部署时，报价与餐饮到零售那一段的「券用不了」等仍只剩状态码。

## §4 不动的与已知的限制

- 交易库、`shop-core`、`../inventory` 不改；「后付不建零售订单」开关不动。
- 零售报表把人工折扣、批次优惠、取整零头都记成「整单优惠」，分不出人工打了多少。餐饮自己的快照与动作日志分得出。
- 单列的服务费行不参加券和整单优惠的摊分（零售 X20，2026-12-24 已写）：两道菜各 40 元、服务费 30 元，打八折收 94 元，退一道退 32 元。
- 放台后的帐单（`serviceState=RELEASED`，`status` 仍是 `OPEN`）照样用这几个接口，活动按收款当时算。帐单列表的 `owedMinor` 与日结的未收金额是优惠前的，会比试算的 `dueMinor` 大。
- 试算不回活动没用上的原因和还差多少：`IndustryStoreOrderPort.Quote` 只有用上的优惠；零售内部也只记「与别的活动不同用」，门槛没到的直接跳过、不留原因。
- 附加费已改成整桌结帐时算一次、单列一行（[TDD-餐饮附加费开关与两张表](TDD-餐饮附加费开关与两张表.md)）：折扣、活动、券都不减它，退菜也不带出它。`shop.food.fees.enabled` 仍缺省关，没有环境打开。逐单算的那种（`shop.food.order-fees.enabled`）仍摊进每道菜，不要打开。
- 附加费改成整桌结帐时算之后（C 方案 §3.5），第 3 步的「扣掉服务费」用那时算出来的费用。

## §5 测试

| 要证明的 | 测试 | 状态 |
|---|---|---|
| 会员 + 活动 + 券，与零售柜台对同样的菜逐项相同；取消收款券放回，能再用；退一道只退实付、券不退 | `FoodMenuPricePostpayNativeIT#memberActivityAndCouponMatchTheRetailCounterItemByItem` | 已写，真 MySQL 通过 |
| 用券付清后分两次退完：第一次券不退，退完那次券回到顾客手上，两次合计等于实付 | `FoodMenuPricePostpayNativeIT#theCouponComesBackOnceEveryDishIsRefunded` | 已写，真 MySQL 通过 |
| 折扣金额与比例、取整、不减服务费、活动之后算、至少收 1 元、与券二选一 | `DiningPostpayCheckoutTest` | 已写，通过 |
| 没权限拒绝、授权单一次有效、应收对不上不核销、重送同一结果 | `DiningPostpayCheckoutTest`；`FoodRolePermissionTest` | 已写，通过 |
| 中断后按快照补建，不再要授权，操作记录只有一条 | `DiningPostpayCheckoutTest#recoveryReplaysTheFrozenDiscount` | 已写，通过 |
| 试算与结帐同一个数，不锁桌、不占券、不留东西；应收变了不收，要重新确认（整桌与外带） | `DiningPostpayCheckoutTest`；`FoodMenuPricePostpayNativeIT`（试算后券还没用掉，带着应收结帐） | 已写，通过 |
| 外带的试算与结帐同一个数，不留东西、不核销授权单；别家门店看不到 | `DiningPostpayCheckoutTest#aTakeawayQuoteMatchesItsCheckoutAndLeavesNothingBehind`；`FoodTakeawayPostpayNativeIT`（真零售试算，带活动与五折） | 已写，通过 |
| 服务费与折后应收分开存；收款中的帐单读快照 | `DiningPostpayCheckoutTest#theFeeIsFrozenApartFromTheDiscountedDue` | 已写，通过 |
| 试算的权限与结帐一致 | `FoodRolePermissionTest`、`BizEndpointPermTest` | 已写，通过 |
| 拆两桌各自打折，互不影响 | `DiningPostpayCheckoutTest#aDiscountStaysOnTheTableThatGotIt` | 已写，通过 |
| 单列服务费的桌，活动、人工折扣后收款再退一道：退款、服务费、快照。| `FoodMenuPricePostpayNativeIT#anActivityLeavesTheTableFeeWholeWhenADishIsReturned`、`#aManualDiscountLeavesTheTableFeeWholeWhenADishIsReturned` | 已写，真 MySQL 通过；服务费是测试直接加到应收上的 |
| 放台、关帐之后才补收：自动带出收款当时的活动，照放台前的数收会被拒；日结补收与零售实收都是活动后的数 | `FoodMenuPricePostpayNativeIT#aReleasedTablePaysWithTheActivityRunningWhenItPays` | 已写，真 MySQL 通过 |
| 附加费单独一行，三轮点菜只收一次；活动、折扣、退菜都不动它 | `FoodPostpayFeeNativeIT`、`DiningPostpayCheckoutTest#theServiceChargeStaysOutOfTheDishes`、`#returningADishTakesItsServiceChargeToo` | 已写，见[附加费方案](TDD-餐饮附加费开关与两张表.md) |
| 店长用 PIN 真签授权单；过期、别家门店、用过的都拒绝，拒绝后桌还开着、不留结帐单 | `FoodMenuPricePostpayNativeIT#onlyAFreshGrantFromThisStoreCanDiscount` | 已写，真 MySQL 通过 |
| 折扣与零售柜台同一结果；店员凭授权单打折、收款、退一道 | `FoodMenuPricePostpayNativeIT#aClerkDiscountWithAGrantMatchesTheRetailCounter` | 已写，真 MySQL 通过 |
| 先付单：没权限没授权拒绝且不留批次；授权单核销一次、记授权人、重送不多记；补建的也有记录；后付带人工折扣或活动、顾客单带人工折扣都拒绝；不足 1 元拒绝 | `DiningOrderServiceTest`（`#aDiscountedPrepaidQuote…`、`#aGrantedDiscount…` 等 7 条） | 已写，通过（H2） |
| 先付单：报价没带回折扣、活动或券就报错；顾客报价不能带折扣或会员号 | `DiningPricingServiceTest` | 已写，通过 |
| 先付单：新旧两个下单地址把操作人的权限、授权单、员工号交下去；内部接口照传，被拒的原因照名字还原 | `TradingHttpAcceptanceTest`、`StaffOrderTransportTest`、`InternalDiningOrderRefusalTest` | 已写，通过 |

对数用的例子：两道菜 80.00，活动减 5.00，剩 75.00；八五折券减 11.25，取整减 11.00；应收 64.00。退一道退 32.00。

没验：Pocket 实机；店长用密码签授权单再结帐（PIN 已验）；独立部署时试算的内部接口；带服务费的桌用券；真支付服务下取消收款（测试里没有支付服务，这一步由替身顶替）；整单退完退券只有零售自己的测试（`IndustryBenefitOrderScenarioTest`）。
