# TDD-餐饮赠菜、合并与按份拆

状态：后端已实现；规则用户 2026-12-23 确认（§1）
档位：1（新端点、新表、新错误码；不改交易库、不改零售代码、不新增权限码）
关联：餐饮任务清单 B4.4（赠菜）、B3.2（合并、按份拆）；[TDD-餐饮拆菜移批后的结帐](TDD-餐饮拆菜移批后的结帐.md)、[TDD-餐饮结帐折扣抹零与会员券](TDD-餐饮结帐折扣抹零与会员券.md)、[TDD-餐饮付款后退菜退款](TDD-餐饮付款后退菜退款.md)、[TDD-餐饮关台放台作废与改人数](TDD-餐饮关台放台作废与改人数.md)
创建：2026-12-23 · 基线 `ee1433e7a6`

## 结论

1. 赠菜和按份拆是同一个底层：一道菜可以分成几「份」（`fnb_order_line_portion`），每份各自归一桌、各自能赠送。没分过份的菜，走的代码与算出来的钱都和从前一样。
2. 赠送的份不送零售，所以**零售不用改**：不需要零元行，也不需要按份分摊。
3. 整桌全赠时应收是 0，建不了门店订单：结帐单直接记成已付清，还是走原来的结帐端点。
4. 合并复用移批、移菜的归属表，加上「旧帐单转已并桌、放台」；现有的并桌（`combineTables`）只能并空桌，留着不动。
5. 交易库不改结构：退的是哪一份，记在退菜单已有的 JSON 快照里。

## §0 对账一 · 需求 → 设计

清单只有一句话，验收标准按任务的「做完的标准」补成下面几条。

| AC | 可观测的结果 | 落点 |
|---|---|---|
| G1 | 赠掉的菜不进应收、不分摊服务费 | `DiningPostpayCheckout#receivables` |
| G2 | 谁赠的、谁授权的、原因、免了多少钱、成本多少查得到 | `fnb_line_gift`、`gift/list`、操作记录 |
| G3 | 店员没有店长授权不能赠；店长、老板可以直接赠 | `BizCheckGiftController` + `ManagerGrantPort` |
| G4 | 结帐前可以撤销赠送，应收恢复 | `gift/revoke` |
| G5 | 退赠菜不退钱：没结帐时应收不变，结完帐也不发起退款 | `BusinessReturnServiceImpl`、`PaidReturnApproval` |
| G6 | 整桌全赠能结帐，日结不被它挡住 | `DiningPostpayCheckout#free` |
| G7 | 日结列出这天赠了几份、免了多少；实收、已退不含赠菜 | `BusinessDayFacts` |
| G8 | 厨房照常出单；看板、帐单、预结单看得出是赠送 | `check/line/list`、`TableBillVO`、预结单 |
| M1 | 合并后应收等于两单之和，只结一次 | `CheckRegroupServiceImpl` |
| M2 | 正在结帐、收过钱、有退菜没定案的不能合 | 同上 |
| M3 | 人数相加；空出的桌转待清；旧桌的扫码会话失效 | 同上 |
| S1 | 3 份拆 1 份过去，两桌应收之和不变，零头归原桌 | `LinePortions#split` |
| S2 | 两桌各结各的；退其中一份只退那桌那份的钱 | `PaidBatchRefunds` |
| S3 | 厨房不重出单 | 出品任务仍按菜，不动 |
| C1 | 重送、并发不出两份 | 命令防重 + 帐单行锁 + 版本 |
| C2 | 整桌操作记录里看得到谁做的 | `TableRecords` |

孤立项：无。

## §1 规则（用户 2026-12-23 确认）

并桌、拆单沿用现有的员工权限，不另要店长；送过菜或拆过份的桌，先不支援分开付。

任务给的规则加上实现时必须定的几条。会按意见改的都集中在 `CheckOperationRules` 一个类里，改一处就生效。

| # | 问题 | 现在按这个做 | 谁提的 |
|---|---|---|---|
| 1 | 谁能赠菜 | 有「收银时改成交价」权限的（老板、店长）直接赠；店员要店长当场授权，做法同结帐折扣 | 任务 |
| 2 | 上限、原因 | 不设上限；原因必填，最多 64 字 | 任务 |
| 3 | 什么时候能赠、能撤 | 结帐前：已受理的菜，没做、做好、上桌的都行。撤销与赠送同样要权限 | 任务 |
| 4 | 服务费与成本 | 赠菜不算服务费；成本照计 | 任务 |
| 5 | 赠几份 | 可以只赠其中几份，按整份 | 实现 |
| 6 | 能不能赠加料、套餐里的一项 | 不能，只能赠整份 | 实现 |
| 7 | 整桌全赠时还能不能选活动、券、折扣 | 不能，没有应收可减 | 实现 |
| 8 | 什么情况不能合并 | 有一桌正在结帐、收过钱、有退菜没定案、有单还没受理完；或有一桌是先付桌 | 任务 + 实现 |
| 9 | 合并后的人数、优惠、桌 | 人数相加；优惠结帐时重选；旧桌回到待清 | 任务 |
| 10 | 合并时没送出的购物车 | 并走那桌的关掉；留下那桌的不动，客人选好的菜还在 | 实现 |
| 11 | 按份拆的零头 | 归原桌 | 任务 |
| 12 | 称重的菜能不能按份拆、按份赠 | 不能拆；要赠就整道赠 | 实现 |
| 13 | 赠送的份能不能拆给别桌 | 不能，先撤销。整单合并、整道移菜时赠送跟着走 | 实现 |
| 14 | 厨房缺货、顾客申请退菜时，退的是哪一份 | 先退没结帐的、没赠的；顾客只能退自己这桌的 | 实现 |
| 15 | 店员退分到几桌的菜，没指明哪一份 | 带发起的预点单就只退这桌的；没带时只剩一桌还有份才自动退，否则拒绝，不替他挑 | 12-23 Pocket 走查 |

## §2 现状与影响面

### 能复用多少

| 现有的 | 结论 |
|---|---|
| `CheckServiceImpl#combineTables` | 只能并空桌（桌台操作，帐单不变）。合并两张有单的桌用不上它，保留 |
| `moveBatches`、`moveLines` | 归属表、锁的顺序、作废分帐、清购物车、发事件都复用；但一次只搬指定的几批或几道，也不关旧帐单，所以合并另写 |
| 行归属 `fnb_check_line_membership` | 一道菜只能归一桌（唯一键 + CHECK），按份拆放不进去，要新表 |
| `releaseService` | 合并后撤会话、关购物车、结束占台照它的顺序做 |
| 预点单状态 `MERGED` | V3 就有，读取的地方都认，一直没有人写 |

### 会被改到的

结帐应收、整桌帐单、关台前查欠款、退菜（申请、批准、退款）、日结、整桌操作记录、帐单菜品行。

### 不受影响的

- 先付单、外带、外送、外卖平台单：不进份表。
- 出品任务、扣料、库存：仍按菜和批次，赠菜、拆份、合并都不碰。
- 零售：门店订单上只有要收钱的行。

## §3 方案

### 3.1 「份」

一道菜要么没有份，要么被几份**正好铺满**。份只增不改数量：再拆时旧份作废、换成两份新的，历史留着。

| 时刻 | 做什么 |
|---|---|
| 第一次拆或赠 | 按这道菜**现在还剩的**数量与应收建份；之前已核准的退菜已经扣掉，不再算到份上 |
| 分出 K 份 | 分出去的应收 = 应收 × K ÷ 剩余份数，向下取到收得到的步长（台币一元）；其余全部留在原来那份 |
| 移动 | 只改这份现在归哪桌 |
| 退菜 | 退菜单快照记退了哪份、几件；这份还剩的应收 = 应收 ×（份数 − 已退）÷ 份数 |

归属的规则从三层变四层：**份 → 行归属 → 整批归属 → 下单时的帐单**。

### 3.2 库表（行业库，迁移 `V46`，脚本 `13`）

`fnb_order_line_portion` 菜品行分出的一份

| 列 | 说明 |
|---|---|
| `portion_no` | 编号，唯一 |
| `store_no`、`batch_no`、`food_line_no` | 哪道菜 |
| `check_no` | 现在归哪张预点单 |
| `qty`、`line_amount`、`currency` | 份数、分份时冻结的应收 |
| `status` | `ACTIVE` 在用 / `REPLACED` 又拆过、已换成新的份 |
| `from_portion_no` | 从哪份拆出来的 |
| `operation_no` | 哪次操作建的 |

`fnb_line_gift` 赠菜记录

| 列 | 说明 |
|---|---|
| `gift_no` | 编号，唯一 |
| `store_no`、`check_no`、`batch_no`、`food_line_no`、`portion_no` | 赠的是哪一份；`check_no` 是赠的时候那桌 |
| `business_date` | 营业日，日结与查询用 |
| `qty`、`gift_amount`、`currency` | 免了几份、多少钱 |
| `operation_no` | 哪次操作，对应操作记录 |
| `reason`、`operator_no`、`approver_no`、`grant_no` | 原因、谁赠的、哪位店长授权、授权单 |
| `status`、`active_portion_no` | `ACTIVE` / `REVOKED`；在用时等于 `portion_no`，唯一键保证一份只赠一次 |
| `revoked_by`、`revoked_at`、`revoke_reason`、`revoke_approver_no` | 撤销 |

两张都是新表，回退就是删表；脚本只交付，不执行。

### 3.3 结帐怎么算

- 有份的批次逐份算：这桌的、没赠的份进应收；赠掉的份和它分到的批次费用都不收。
- 门店订单每份一行；结帐单快照加 `portionNos`（与 `lines` 一一对应，没有份时不带，旧快照照读）。
- 应收为 0 而且有赠菜：结帐单直接写成 `SETTLED`，`core_cashier_ref` 为空、没有明细项，提交后关帐单、走清台。不建门店订单。
- 核对应收（`expectedDueMinor`）、同键重放、同一桌只有一张在结，都沿用原来的。

### 3.4 端点

一律 `POST`、编号在请求体、带 `Idempotency-Key`（查询不用）。门店取当前登录门店。

| 路径 | 权限 | 请求 | 回 |
|---|---|---|---|
| `/biz/x/food/check/gift/create` | `biz:verify`；没有 `biz:order:reprice` 的要带 `grantNo` | `checkNo`、`version`、`items[{foodLineNo, portionNo?, qty?}]`（1–100）、`reason`、`grantNo?` | `GiftResultVO` |
| `/biz/x/food/check/gift/revoke` | 同上 | `checkNo`、`version`、`giftNos[]`（1–100）、`reason`、`grantNo?` | `GiftResultVO` |
| `/biz/x/food/gift/list` | `biz:order:view` | `checkNo?` 或 `from`、`to`（营业日，含头不含尾，最多 31 天）、`page`、`size` | 分页 `GiftVO` |
| `/biz/x/food/check/merge` | `pos:dine:merge` | `source{checkNo,version}`、`target{checkNo,version}`、`reason` | `CheckMergeVO` |
| `/biz/x/food/check/line/split` | `pos:dine:merge` | `source`、`target`、`items[{foodLineNo, portionNo?, qty}]`、`reason` | `LineSplitVO` |

```
GiftResultVO  { operationNo, checkNo, checkVersion, gifts: [GiftVO] }
GiftVO        { giftNo, checkNo, batchNo, foodLineNo, portionNo, name, qty, amountMinor, currency, reason,
                operatorNo, approverNo?, giftedAt, status, revokedBy?, revokedAt?, revokeReason?,
                costMinor?, costCurrency?, tableNos?, operatorName?, approverName?, revokedByName?,
                revokeApproverNo?, revokeApproverName? }
CheckMergeVO  { operationNo, sourceCheckNo, targetCheckNo, targetVersion, partySize, status }
LineSplitVO   { operationNo, sourceCheckNo, targetCheckNo, sourceVersion, targetVersion,
                portions: [{ foodLineNo, portionNo, checkNo, qty, amountMinor }] }
```

`costMinor` 是库存已经实扣的成本；还没做、还没扣、门店没接库存时没有这一栏，不拿估算顶替。

`tableNos` 与四个姓名只有 `gift/list` 带。`tableNos` 是赠的那一刻坐的桌台编号，之后换桌不改；
`revokeApproverNo` 是撤销时当场授权的店长，操作人自己有权限时没有；
姓名照 `FoodStaffNames`：老板没填姓名显示「店主」，员工没填的不带。记录里老板可能存的是登录号，也可能是员工号，两种都认。

改到的现有响应（都是加字段，旧客户端不受影响）：

| 响应 | 加什么 |
|---|---|
| `check/line/list` 的每行 | `portions: [{portionNo, qty, returnedQty, giftNo?}]`，没分过份为空数组。`qty` 改成**这桌有的**份数 |
| `check/quote` | `giftMinor`：赠掉多少，没赠不带。`goodsMinor` 不含赠菜 |
| `checks/checkout` | 整桌全赠时直接回 `status=SETTLED`、`dueMinor=0`、没有 `storeOrderNo`，前端不进收款页 |
| 整桌帐单（顾客看） | 每行 `giftQty`，没有不带 |
| 退菜申请 | 行可带 `portionNo`；整张可带 `checkNo`（从哪张预点单发起）。菜分到几桌时：带 `checkNo` 只退这桌的，这桌没有或不够回 `FOOD_PORTION_QTY_INVALID`；都没带、又有几桌还有份回 `FOOD_LINE_SPLIT`。没分过份的菜不看 `checkNo` |
| 日结报告 | `gifts: {count, amountMinor}`，按币种；`count` 是几笔，没有不带 |
| 整桌操作记录 | 新动作见 3.7 |

### 3.5 错误码（独立部署带回同名）

| 码 | 什么时候 |
|---|---|
| `FOOD_LINE_GIFTED` 80140 | 已经赠过，或要拆的是赠送的份 |
| `FOOD_LINE_SPLIT` 80141 | 这道菜已按份分到几桌，不能整批移；或退菜跨了几份说不清 |
| `FOOD_PORTION_QTY_INVALID` 80142 | 份数不对：超过剩余、不是整数、称重的菜 |
| `FOOD_CHECK_NOT_MERGEABLE` 80143 | 有一桌正在结帐、收过钱、有单没受理完 |

版本不对、帐单已关仍是 `CONFLICT`；退菜没定案仍是 `FOOD_RETURN_PENDING`；没权限又没授权单是 `BIZ_ROLE_FORBIDDEN`。

### 3.6 并发与失败补偿

- 赠、撤、拆都只写行业库，一个事务：先占防重回执，再按编号顺序锁预点单、核对版本、改、写操作记录、发「预点单变了」。
- 授权单在事务外核销，绑定动作、帐单、请求内容与键：核销后写库失败，同一个请求重送还能用；换动作、换桌、换菜或换键都要重新授权。
- 和结帐抢：结帐先把预点单改成结帐中，之后赠、拆、合并都会被拒；反过来版本变了，结帐按新应收算，店员确认过的应收对不上就回 `PRICE_CHANGED`。
- 合并分两段：帐单一侧一个行业事务（归属、人数、旧帐单转 `MERGED`、回执）；提交后撤旧桌会话、关购物车、结束占台。后一段每步可重复，失败了同键重送会补做；没人重送时，清台补做扫描认 `MERGED`，会结束占台。

### 3.7 与其他功能的关系

| 功能 | 关系 |
|---|---|
| 结帐折扣、活动、券 | 都在赠菜之后算，只减没赠的菜钱；合并后重选 |
| 退菜 | 没结帐：退赠送的份应收不变；退没赠的份按份扣。结完帐：赠送的份不在门店订单上，只停厨房、放库存，不发起退款 |
| 移批、移菜 | 整道移：这桌有的份一起走，赠送跟着。整批移：有份在别桌就拒绝 |
| 日结 | 实收取自门店订单，赠菜天然不在里面；全赠的桌算「没有应收」；另列赠送份数与金额。`effectiveReceivableMinor` 是各批零售原单的应收（只减没付款就退的菜），不扣赠菜、折扣、抹零，也不含没建零售单的批次，不能拿来和实收比；还欠多少看 `money` |
| 成本报表 | 扣料与售价无关，成本照计；`gift/list` 能逐条看 |
| 厨房 | 不重出单、不改任务。后厨单在受理时已经出了，赠送发生在之后，所以标记出现在看板用的菜品行里，不补打后厨单 |
| 打印 | 预结单、结帐单上列出赠送的菜，金额 0，标「赠送」 |
| 操作记录 | 新动作：`CHECK_LINE_GIFT`、`CHECK_LINE_GIFT_REVOKE`、`CHECK_MERGE`、`CHECK_LINE_SPLIT`。两桌都看得到合并与拆份 |

### 3.8 模块设计

| 动作 | 路径（`backend-plugins/shop-industry-food/` 下） | 说明 |
|---|---|---|
| 新增 | `food-core/.../db/industry/food/V46__food_line_portion_and_gift.sql` | 两张表 |
| 新增 | `deploy/ume/food-tables/13-n_industry-line-portion.sql`、`-rollback.sql` | 同一份结构与回退 |
| 新增 | `entity/FnbOrderLinePortion`、`FnbLineGift` 与 Mapper | MyBatis-Plus |
| 新增 | `service/support/LinePortions` | 份的读取、建份、拆份；全部金额取整在这里 |
| 新增 | `service/support/CheckOperationRules` | §1 的规则 |
| 新增 | `service/CheckGiftService`、`CheckRegroupService` 与实现 | 赠、撤、查；合并、按份拆 |
| 修改 | `CheckCollaborationServiceImpl` | 移批、移菜带上份 |
| 修改 | `DiningPostpayCheckout`、`PaidBatchRefunds`、`UnbilledBatchReceivable` | 逐份应收、全赠、按份退 |
| 修改 | `BusinessReturnServiceImpl`、`PaidReturnApproval` | 退菜认份 |
| 新增 | `mapper/DishOwnership` | 「这道菜归哪桌」的 SQL 只写在这里，各归属查询都用它 |
| 修改 | `CheckBusinessGuardService#lockDishChecks` | 多收份号：退哪一份，只看那份在的桌 |
| 修改 | `BusinessDayFacts`、`TableRecords`、`FoodPrintServiceImpl` | 见 3.7 |
| 新增 | food-web 控制器与远程实现、food-server 内部接口 | 嵌入与独立部署都通 |

`DiningPostpayCheckout`、`TableRecords` 另一个会话也在改，动手前先合它的提交。

## §4 要不要零售改

不用。原先担心的两点：零元行（赠菜不送零售）、按份分摊（餐饮自己分，零售只收到分好的行）。

有零售原单的后付批次，一批拆在几桌时这样分：

- 批次级差额 = 原单应收 − 各份金额，按份的金额分摊。付款后退掉的份，钱从结帐的门店订单退，原单里还含着，所以照样占着它那部分，不会摊给别桌（`LinePortions.Portion#ordered`）。
- 别桌都已付清时，剩下的这桌付「原单应收 − 别桌付过的 − 赠掉的」，合计一分不差。这桌的份都赠了或退光、又没有批次级费用时不收。

## §5 对账三 · 实现 → 需求（测试）

实现后逐项填。

| AC | 测试方法 | 结果 |
|---|---|---|
| G1 | `DiningPostpayCheckoutTest#aGiftedPortionIsServedButNotCharged`、`#aDiscountIgnoresGiftedDishes` | 过 |
| G2 | `DiningPostpayCheckoutTest#aRevokedGiftIsChargedAgain`（查询）；成本：`GiftCostsTest#theCostIsKnownOnlyWhenTheWholeDishWasDeducted` | 过 |
| G3 | `DiningPostpayCheckoutTest#aClerkNeedsTheManagersGrantForAGift`、`#aGrantOnlyCoversTheRequestItWasUsedFor`、`CheckGiftApiTest` | 过 |
| G4 | `DiningPostpayCheckoutTest#aRevokedGiftIsChargedAgain` | 过 |
| G5 | `PaidReturnRefundTest#aGiftedPortionIsReturnedWithoutARefund` | 过 |
| G6 | `DiningPostpayCheckoutTest#aFullyGiftedTableClosesWithoutAStoreOrder` | 过 |
| G7 | `BusinessCloseEvidenceTest#giftedDishesAreReportedApartFromMoney` | 过 |
| G8 | `CheckServiceTest#linesListThePortionsOnThisTable`、`FoodPrintServiceTest#giftedDishesArePrintedAtZero` | 过 |
| C1（赠菜） | `DiningPostpayCheckoutTest#aRepeatedOrOversizedGiftChangesNothing` | 过 |
| C2（赠菜） | `TableRecordsTest#giftsNameTheDishesAndFollowThemToAnotherTable` | 过 |
| 移桌 | `DiningPostpayCheckoutTest#aGiftFollowsItsDishToAnotherTable` | 过 |
| M1 | `DiningPostpayCheckoutTest#twoTablesBecomeOneBill`、`#mergingTheOtherWayGivesTheSameBill` | 过 |
| M2 | `DiningPostpayCheckoutTest#tablesInTheMiddleOfSomethingCannotBeMerged` | 过 |
| M3 | `DiningPostpayCheckoutTest#twoTablesBecomeOneBill`（桌台、会话、购物车三步核对调用，桌台自己的放台另有原来的用例） | 过 |
| C1（合并） | `DiningPostpayCheckoutTest#twoTablesBecomeOneBill`（重送）、`#anInterruptedMergeIsFinishedByResending`（中断后补做） | 过 |
| C2（合并） | `TableRecordsTest#aMergeIsSeenFromBothTables` | 过 |
| S1 | `DiningPostpayCheckoutTest#aDishIsSharedByTwoTables`、`#portionsCanBeSplitAgainAndMergedBack` | 过 |
| S2 | 各结各的：`DiningPostpayCheckoutTest#aDishIsSharedByTwoTables`；退款：`PaidReturnRefundTest#aPortionIsRefundedOnTheTableThatPaidForIt`、`#aCustomerReturnsOnlyThePortionOnTheirTable`；关掉的桌只挡自己的份：`CheckAmendmentGuardTest#aClosedTableDoesNotBlockAPortionOnAnotherTable` | 过 |
| S2（有零售原单） | `DiningPostpayCheckoutTest#aPaidReturnOnOneTableDoesNotChargeTheOther`、`#returningAGiftAfterPayingDoesNotChargeTheOther`、`#aRealBatchFeeIsStillSharedAfterAPaidReturn`、`#aReturnBeforePayingLowersOnlyItsOwnTable`、`#theLastTablePaysExactlyWhatIsLeft` | 过 |
| S3 | 拆份不写出品任务（`FoodModuleWriteBoundaryTest` 限定只写帐单模块的表）；没有单独的出单用例 | 过 |
| 赠菜纪录的桌与姓名 | `DiningPostpayCheckoutTest#giftRecordsNameTheTablesAtThatMoment`、`CheckGiftApiTest#recordsCarryStaffNames`、`OperationsHttpAcceptanceTest#ownerIsRecognisedByTheirStaffNumberToo`；真接口：`FoodPostpayFlowNativeIT#giftsAreNamedAndASharedDishIsReturnedFromItsOwnTable` | 过 |
| 规则 15 | `PaidReturnRefundTest#aStaffReturnTakesThePortionOfTheTableItStartedFrom`；真接口同上一条 | 过 |
| 退菜批准了但厨房没做成 | `PaidReturnRefundTest#aPortionStuckAtTheKitchenContinuesOrIsWithdrawn`：赠送的份、收过钱的份各走一次续做与撤回 | 过 |
| C1（按份拆） | `DiningPostpayCheckoutTest#aDishIsSharedByTwoTables`（重送）、`#portionsThatCannotBeSplitAreLeftAlone` | 过 |
| C2（按份拆） | `TableRecordsTest#aSplitIsSeenFromBothTables` | 过 |
| 权限、独立部署 | `CheckRegroupApiTest`（合并两条通道都测；拆份测了权限，内部转发没有单独用例） | 过 |

库表：V46 与脚本 13 在本机 MySQL 9.7.4 上建出来的结构逐字一致；零份、重复赠送、撤销缺人缺时间都被约束拒绝；空表能回退，有数据时回退会跳过。没有在共享库执行。

归属查询：把「份、单行、整批、下单时那张」四种归属放进同一批菜，在本机 MySQL 9.7.4 上逐条查过，拆成两桌的菜两桌都查得到、不重复，已被替换的旧份不算。

## §6 实现后的偏差

- 分过份的帐单先不能建分帐方案（按人分摊），回 `FOOD_LINE_SPLIT`。分帐按整道菜的零售分摊额算，认不出赠掉、拆走的份。
- 赠菜路径从 `check/gift` 改成 `check/gift/create`：网址规范要求最后一段是动作词。
- 合并时留下那桌的购物车不清：它的预点单没换，车里的菜还能照送。原稿写两桌都清。
- 合并后人数超过留下那桌的座位时，人数照加，占座数留着原来的。
- 合并、按份拆放在同一个服务 `CheckRegroupService`，不进 `CheckCollaborationServiceImpl`。
- 整道拆过去也允许，等于移整道。一道菜分在两桌时，移菜、移批回 `FOOD_LINE_SPLIT`；都在同一桌时照常能移。
- 按份拆不动两桌的购物车：两张预点单都还开着。
- 这一批正在另一桌结帐时不能拆，回 `CONFLICT`，结完再拆。
- 顾客自己申请退菜，只能退留在自己桌的份。
- 退菜「批准了但厨房没做成」（`ReturnRefundRecords#stalled`）时仍算没定案：那份被占住，不能再退、再赠、再拆，也不能合并；续做照原来选的那份退，撤回后放出来。
- 拆出去的份再移到第三桌，第三桌的操作记录里看不到更早那次拆份，原来两桌都看得到。
- 网址动词表登记了 `split`。
