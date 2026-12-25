# TDD-餐饮日结收尾（D1 / T18）

状态：**规则与契约已定（2026-12-23），已写完**，验证见 §7 · 创建：2026-12-23
档位：1（新接口地址、返回字段、错误码、行业库建表）· 依据：餐饮任务清单 D1、功能清单 J7
没有动交易库结构，没有改零售代码。

## 1 现在关不了、算错的情况（对着代码核实）

| # | 情况 | 结果 | 处理 |
|---|---|---|---|
| 1 | 先付单已付清 | 永远报「应收未收」 | 改代码 |
| 2 | 顾客自己付的先付单（结账单不是整桌的） | 永远报「付款未知」 | 改代码 |
| 3 | 有过退菜，不管批准、驳回、撤回 | 永远报「退款」 | 改代码 |
| 4 | 付清后又全额退款 | 重新报「应收未收」「付款未知」 | 改代码 |
| 5 | 作废成坏账、全退光的桌 | 永远报「应收未收」 | 改代码 |
| 6 | 送单失败（`FAILED`）的批次 | 永远报「待同步」 | 改代码 |
| 7 | 签完只到 `CLOSING` | 没有代码写 `CLOSED` | 改代码 |
| 8 | 开了台没点菜、点单异常待处理 | **不报，能关账** | 改代码 |
| 9 | 结转到下一天的事项后来办完了 | 下一天仍报 | 改代码 |
| 10 | 签核被拒只回 10409 | 说不出哪一单、为什么 | §3 契约 |
| 11 | 打开 `business-close` | 启动校验要主库有 5 张日结表，没有建表稿，起不来 | 表归行业库，补建表稿 |
| 12 | 一个事务里读三个库的表 | 分库后不是同一个事务 | 三处分开读，签核前再比一次来源 |
| 13 | 预览的人不能签 | 只有一个人的店永远关不了 | §3 规则 2 |
| 14 | 放台后没收的桌、没收的后付外带 | 一直卡住 | §3 规则 1 |
| 15 | 报表只有应收，没有实收、退款 | 没法和零售对 | 加金额字段 |

营业日起止按门店策略的时区与切日时间算，存 UTC，不看 JVM，这条现在是对的；补一条换 JVM 时区的测试。

## 2 已做的基础部分

- **表归行业库**：`fnb_business_day`、`fnb_close_run`、`fnb_close_balance`、`fnb_close_exception`、`fnb_close_adjustment` 改走行业库。
  依据是「行业逻辑放行业库」，已同意（12-23）。
  新的行业库、交易库都没有建过这 5 张；旧的部署稿（`v2-166-release/03`、`industry-release/02`）按旧结构建过副本，那是另外的库，不沿用。
- **什么算没处理**（会拦住）：没结的桌、正在收款没结果、没付也没取消的先付单、没定案的退菜、退款没退成或没结果、
  点单异常 `OPEN` 与 `CHECKING`、没落定的送单。退菜与点单异常按它所属的单的营业日算，早于这天的也拦，不会漏到没人管。
- **后付外带**：有没有收、欠多少只听 `DiningPostpayCheckout#pickupDues` 的，日结不自己判断。钱收在按批次结账的那张门店订单上，
  实收、退款读那张，不读批次原来的零售订单，也不相加。没收款先交餐的仍算未收；作废的算坏账。
  结账单已建门店订单的拦住（客人可能正在付）；还没建成的没人付得了，照未收算，不会把关账卡死。
- **关闭**：这天出现过的币种都签完就写 `CLOSED`。关闭后再预览、再签，都回原来那份，不产生新版本。
- **重复提交**：同一份再签、换一把防重键再签，回的内容逐字相同（以前签核时间第一次带微秒、之后只到毫秒，不一样）。
- **金额**：只认门店订单。每张单收了多少、退了多少，向零售读（`IndustryStoreOrderPort.list`）；
  一张结账单跨两个营业日时，按各批应收分摊，合计不变。净收 = 实收 − 退款。

## 3 定下的规则与契约（2026-12-23）

### 规则

用户 2026-12-23 在主会话「餐饮流程节点清单」答复：问「日結的四條規則，都照建議做嗎？」，答「全部照建議」。下面 4 条都是这次定的，没有待定的。
「只有当天的未收要确认」是主会话按第 1 条的原意补的说明。

1. **放台后没收的桌、没收的后付外带**列为「未收」，写明每张单和金额，签的人确认后可以关账。钱仍欠着，不算坏账。
   还在用餐（没放台）的桌照样拦。只有**当天**的未收要确认；更早留下的每天再列，只提示。
   确认时的每张单和金额存在签核快照里，谁签的就是谁确认的。
2. **预览和签核可以是同一个人**，两步各记一次人和时间（`previewedBy`、`signedBy`），同一个人也都记。
3. **过了切日时间才能关**，不变。
4. **关账后才退的款**不改已关的那天，算在零售退款当天，当天的报表要加上它并看得出是退哪天的单（下面「关账之后才退的钱」）。

结转仍要两个人（提的人不能自己批），这次没动，见 §8。

不是用户定的、实现时的取舍：后付外带正在结账的，已建门店订单就拦住，没建成的算未收（§2「后付外带」）。

### 关账之后才收到的钱

已关的那天读的是签好的快照，不再变。收到后，在**实际收到钱的那个营业日**另列 `lateCollected`（用户 2026-12-23 定），合计是 `money.lateCollectedMinor`，
**不并进 `collectedMinor`**：它属于前几天的单。所以：

- 各天的 `collectedMinor` 相加，不含补收；各天的 `lateCollectedMinor` 相加就是补收总额，每张单只列一次。
- 与零售当天实收对账：餐饮当天实收 + 补收 = 零售按收款日算的实收（口径差别见 §4）。
- 一桌坐过切日、走了才收的：后一天那几批已经算在后一天的实收里，补收只算前一天的部分。
- 收到钱的那天已经关了，就记到之后第一个没关的营业日。所以没关账时看几天的报表，同一笔也只出现在一天，可以直接相加。
- 比收到钱更早、还没关的那几天，仍列为未收：到那天结束时确实还没收到。它不用确认，也不挡关账。
- 收到钱的时刻用餐饮自己记的：整桌是账单关闭时间，外带是「已收清」操作记录的时间；都没有时用结账单的更新时间（大约）。
  付款与餐饮记下来之间通常只差几秒，正好跨过切日时间的可能差一天。外带直接付在原零售订单上的没有时刻，记到最早那个没关的日子。
- 「上次日结」指同一币种最近签过的那天，从它的快照里找未收的单。中间有天没签、或日子没按顺序签，都不会漏，也不会列两次。

### 关账之后才退的钱

退款当天的报表把它**加进 `refundedMinor`、减掉 `netMinor`**，其中多少属于已关的日子看 `money.lateRefundedMinor`，
逐笔列在 `lateRefunded`，`businessDate` 是原来那天。所以各天的 `refundedMinor` 相加正好是全部退款，不漏也不重。

- 只有原来那天在退款之前已签（同一币种）才算「关账后」。还没签的，退款仍在它自己那天的合计里。
- 「当天」按退款时刻落在哪个营业日的起止里；那天还没开，起止按门店现在的营业策略算。
- 两个来源：付款退菜，时刻记在退款进度里（`settledAt`）；不经退菜、在订单中心直接退的，用餐饮收到退款事件的时刻，
  零售的事件里没有退款时间。事件要是晚到、中间那天正好签了，这笔会在两天各算一次；要避免得零售在事件里补退款时间。
- 整桌结账跨几天的，按各批应收分摊，只有已关那几天的份算到今天。分摊取整可能差 1 个最小货币单位。
- 与零售当天退款对账：退款当天的餐饮退款里，已含前几天的；补收仍是另列，两者不对称是因为用户要当天报表「加上」退款。

### 接口

全部 POST、固定路径、编号放 body。旧地址已删。前缀 `/biz/x/food/business-day/`。

| 旧 | 新 | 权限 |
|---|---|---|
| `POST business-days/{date}:open` | `open` | 财务或门店经营（店长） |
| `GET reports/business-day` | `report/get` | 看订单 |
| `POST closes:preview` | `close/preview`（没开营业日的顺手开） | 财务或门店经营（店长） |
| `POST closes:sign` | `close/confirm` | 财务或门店经营（店长） |
| `GET closes/{closeNo}` | `close/get` | 看订单 |
| `POST closes:adjust` | `close/adjust` | 财务 |
| `GET closes/{closeNo}/exceptions` | `exception/list` | 看订单 |
| — | `carry-owner/list`（能选的负责人） | 财务或门店经营（店长） |
| `POST …:propose-carry` | `carry/create` | 财务或门店经营（店长） |
| `POST …:approve-carry` | `carry/approve` | 财务或门店经营（店长），不能是提出的人 |

与原提案差 4 个名字：`sign`、`propose-carry`、`approve-carry` 不在仓库的动作词表里，`close/exception/list` 超过 5 段，按现行 URL 规则改成上面的。

### 两个人各用自己的手机（第 2.37 项）

「留到今天」要一个人提出、另一个人同意。原来预览每次都另建一份，提案留在旧的那份上，第二个人打开看不到。

- **内容没变就沿用**：最新一份还是 `REVIEW`，`snapshotHash` 与这次算出来的相同，就回那一份，`previewedBy` 是先预览的人。
  两个人同时预览也只留一份：读最新那份、另建一份都锁着营业日那一行。营业日还没开时同时预览，可能有一个回 10409，再点一次就是同一份。
- **指纹里没有时间，也没有这一份自己的提案与同意**，所以提了、同意了再预览还是同一份。会让它变的是：这天的单、收款、退款、退菜、
  厨房数量、赠送、没处理的事项、未收、补收，桌子改了名（`tableName` 在清单里），前几天结转来的事项办完了，或前一天刚签、又带来一件。
- **负责人**从 `carry-owner/list` 选：本店在职、有「看订单」权限的人，老板在内，提出的人也能选自己。餐饮三个角色都有这个权限；
  自建角色没勾「看订单」的不在里面，他也打不开那条事项。提交时后端再查一次，不在清单里回 80150。
- **姓名**：`exception/list`、`carry/create`、`carry/approve` 都带 `ownerName`、`proposedByName`、`approvedByName`，查不到的没有这一栏。

**内容变了另建一份时，提案与同意都带过去**（用户 12-25 定：「照建議帶過去」）。签之前要把别的事项都处理完，每处理一件内容就变一次，
不带的话两个人要一直重来。能结转的都不牵涉钱，同意的是「这件事明天谁跟」，与当天别的单无关。

| | 规则 |
|---|---|
| 带什么 | 同一件事项（`kind`、`sourceRef` 相同）的状态、提出人、同意人、同意时间与编号、负责人、去哪天、原因，原样照抄；`exceptionNo`、`version` 是新的。旧的那份不改 |
| 从哪份带 | 只从同一营业日、同一币种**最新**那份；中间那份没有的，更早的不会又带回来 |
| 不带，回到 `OPEN` 重新提 | 要去的那天这个币种已签或已关；负责人不在 `carry-owner/list` 里了（离职、看不到订单）；同意的不是另一个人 |
| 办完了的 | 新的那份上没有这件事 |

- **内容没变、但提案已经不算数的，也另建一份**，那件回到 `OPEN`。沿用的话，它要去的那天已签，这一天就永远签不掉。
- **旧的那份不再收提案与同意**：已经有新的一份时回 80123，要重新预览，不会写进旧的那份后不见。提出、同意与预览都锁营业日，
  两台手机同时操作时，提成了的一定在新的那份上；正好互相等的，其中一个回 10409，再做一次。
- **签核照旧查**：每件都要有两个不同的人确认过、要去的那天还没签。**负责人在不在职签核时不查**，由提出时（80150）和预览时拦；
  预览之后、签核之前才离职的拦不住，那件事照样列在下一天，再结转时要重新选人。
- 能当负责人的名单由商家接口那一层查好交给日结（`preview` 的 `carryOwners`），餐饮独立部署时跟着内部请求过去。
  查不到名单时一个都不算数，不会当成谁都可以。

### 错误码

| 码 | 什么时候 | `data` |
|---|---|---|
| 80120 `FOOD_DAY_NOT_ENDED` | 没过切日时间 | `endsAt`（UTC） |
| 80121 `FOOD_DAY_UNRESOLVED` | 还有没处理的 | `issues`，字段同 §5 |
| 80122 `FOOD_DAY_UNCOLLECTED` | 当天有未收，没传 `acceptUncollected=true` | `uncollected`，只列当天的 |
| 80123 `FOOD_DAY_CHANGED` | 预览之后数据变了；或已经有新的一份，还在旧的那份上提结转、同意结转 | 无，重新预览 |
| 80149 `FOOD_CARRY_SAME_PERSON` | 提出结转的人自己来同意 | 无，换另一位店长或老板来同意 |
| 80150 `FOOD_CARRY_OWNER_INVALID` | 提结转时选的负责人不在 `carry-owner/list` 里 | 无，重新选一位 |

前四个是签核时的，按这个顺序查：没到时间 → 数据变了 → 没处理的 → 未收。餐饮独立部署时码照样带回，`data` 不带，页面用预览里的清单。

### 库表

行业库新增 §2 的 5 张，列没有再改。建表稿 `deploy/ume/food-tables/10-n_industry-day-close.sql`，附回退，**没有执行**。

## 4 与零售对账

餐饮的实收、退款逐单取自零售，所以与零售金额汇总（`/biz/order/money-summary`）同源。两边只在这两处不同，不是算错：
餐饮按下单的营业日算，零售按收款时间的自然日算（所以关账后才收的另列补收，见 §3）；零售汇总含商品零售单。

**交接给零售**：`IndustryStoreOrderPort.list/get` 的 `paidMinor` 不含顾客线上付的钱（`OfflinePaymentMapper.collected` 不算 `source=ONLINE`），
状态却是 `PAID`，与接口注释「收进来的合计」不符，也与金额汇总不同。日结先按「已付清、已全退的至少收足应付」取数，零售改好后结果不变。

先吃后付在零售**报表**里的成交已按结帐单已收额计（`零售-先吃后付点菜单改查询.md` 第 1 条，`b66e868b2c`），整链测试核对它等于实收。日结不读那个数。


## 5 没处理的事怎么列

预览与报表的 `issues` 是会拦住关账的，`uncollected` 是未收的。每条都有这些字段（没有的不返回）：

`kind` 大类、`sourceRef` 要处理的那一笔的编号、`reason` 为什么、`handleAt` 去哪处理、`businessDate` 属于哪个营业日（可能更早）、
`batchNo`、`checkNo`、`tableNo`、`tableName` 桌号、`amountMinor` 金额。

| `reason` | 意思 | `kind` | `handleAt` | `sourceRef` |
|---|---|---|---|---|
| `TABLE_OPEN` | 桌还没结，开了台没点菜的也算 | `AR` | `TABLE` 桌台 | 帐单号 |
| `TABLE_SETTLING` | 正在结账 | `PAY_UNKNOWN` | `TABLE` | 帐单号 |
| `PICKUP_SETTLING` | 后付外带正在结账，客人可能正在付 | `PAY_UNKNOWN` | `ORDER` | 批次号 |
| `PREPAY_UNPAID` | 先付单没付清也没取消 | `AR` | `ORDER` 订单 | 批次号 |
| `PAYMENT_UNCONFIRMED` | 查不到收款结果，或餐饮说收完、零售说没有 | `PAY_UNKNOWN` | `ORDER`；桌已关却没有结账单的是 `TABLE` | 批次号、门店订单号或帐单号 |
| `RETURN_PENDING` | 退菜没定案 | `REFUND` | `RETURN` 退菜 | 退菜单号 |
| `REFUND_UNFINISHED` | 退款没退成或没结果 | `REFUND` | `RETURN` | 退菜单号 |
| 点单异常自己的种类；还在核对的是 `REFUND_CHECKING` | 点单异常没处理 | `ORDER_EXCEPTION` | `ORDER_EXCEPTION` 点单异常 | 异常编号 |
| `ORDER_PENDING` | 送单没落定 | `SYNC` | `ORDER` | 批次号 |
| `OPERATION_CASE`、`SERVICE_FORM`、`HANDOVER` | 异常登记、宴席、交接没办完 | `SYNC` | 同 `reason` | 各自的编号 |
| `CARRIED` | 前几天结转来的，原来那件还没办完 | `SYNC` | `ORDER` | 结转的编号 |
| `RELEASED_UNPAID` | 放了台没收 | `AR`，在 `uncollected` | `TABLE` | 帐单号 |
| `PICKUP_UNPAID` | 后付外带没收 | `AR`，在 `uncollected` | `ORDER` | 批次号 |
| `LATE_REFUNDED` | 今天退的，原来那天已关账 | `REFUND`，在 `lateRefunded` | `RETURN`；订单中心直接退的是 `ORDER_EXCEPTION` | 退菜单号或异常编号 |
| `LATE_COLLECTED` | 上次日结列为未收，这天收到了 | `AR`，在 `lateCollected` | 同原来那条 | 同原来那条 |

只有 `SYNC` 能结转到下一天，要两个人；其余必须处理完。金额说不出时不返回 `amountMinor`，那张单不算进合计。

## 6 Pocket 日结页要用的

前缀 `/biz/x/food/business-day/`，全部 POST。请求头：`X-Store-No`；写操作另带 `Idempotency-Key`。

| 步骤 | 路径 | 请求 | 返回 |
|---|---|---|---|
| 看当天 | `report/get` | `businessDate`、`currency` | 报表 |
| 开营业日（可不调，预览会顺手开） | `open` | `businessDate` | `dayNo`、`startsAt`、`endsAt`（UTC）、`status`、`version` |
| 预览 | `close/preview` | `businessDate`、`currency` | 日结单 |
| 签核 | `close/confirm` | `closeNo`、`snapshotHash`（照预览回传）、`acceptUncollected`（有当天未收时传 `true`） | 日结单 |
| 再看 | `close/get` | `closeNo` | 日结单 |
| 可结转的事项 | `exception/list` | `closeNo` | 清单，每件：`exceptionNo`、`kind`、`sourceRef`、`status`、`version`、`ownerNo`、`ownerName`、`proposedBy`、`proposedByName`、`approvedBy`、`approvedByName`、`approvedAt`、`nextDayNo`、`reason` |
| 选负责人 | `carry-owner/list` | `{}` | 清单，每人：`staffNo`（填进 `ownerNo`）、`name`（没填姓名的没有） |
| 提结转 | `carry/create` | `closeNo`、`exceptionNo`、`version`、`ownerNo`、`nextDayNo`、`reason` | 那件事项 |
| 批结转 | `carry/approve` | `closeNo`、`exceptionNo`、`version` | 那件事项 |
| 更正 | `close/adjust` | `originalCloseNo`、`currentDayNo`、`coreReference`、`reason`、`approvalRef` | `operationNo`、`status` |

- **日结单**：`closeNo`、`dayNo`、`currency`、`revision`、`status`（`REVIEW` 待签、`SIGNED` 已签）、`snapshotHash`、`previewedBy`、`signedBy`、`signedAt`、`report`。
- **报表**里页面要用的：`issues`、`uncollected`、`lateCollected`、`lateRefunded`（§5），`money`，`currencies` 这天出现过的币种，`batchCount`、`returnCount`。
- **`money`**（最小货币单位）：`collectedMinor` 实收、`refundedMinor` 退款、`netMinor` 净收、`uncollectedMinor` 未收（只算这天的）、`writtenOffMinor` 坏账、`lateCollectedMinor` 补收前几天的（不含在实收里）、`lateRefundedMinor` 退前几天的（**已含**在退款里，只用来说明）。
- **未收**：`uncollected` 里 `businessDate` 等于这天的要店员勾选确认；更早的只提示，不用勾。
- **营业日状态**：`OPEN` 没关、`CLOSING` 还有币种没签、`CLOSED` 已关。
- **关账状态**：只有 `report/get` 带 `closing`，看订单的权限就能看：`dayStatus` 营业日状态（还没开过是空），`currencies` 每个币种一条
  `currency`、`signed` 签了没有、`closeNo`、`signedAt`（UTC）、`signedBy`（没签的这三个是空），另带 `signedByName`，规则同下面的「姓名」。预览、签核、`close/get` 里的 `report` 没有它。
- **一段日期关了没有**：`POST /biz/x/food/business-day/list`（`biz:order:view`，只读），入参 `from`、`to`，两头都算、最多 62 天，超过回 10400。
  按日期从早到晚，每天 `businessDate`、`dayStatus`、`signed`（只列签了的币种，字段同上）。没开过营业日的那天不在清单里，页面当没关。
- **姓名**：日结单另带 `previewedByName`、`signedByName`，读的时候按员工编号查；老板没填姓名时返回「店主」（跟着请求的语言），员工查不到就不返回，页面显示编号。姓名不进快照。
  餐饮其他页面要显示员工姓名也用同一处：`FoodStaffNames`（`food-web`）。
- **错误码**：80120–80123 见 §3。其余：10400 参数不对；10403 门店不对；10404 编号不存在；10409 有人同时在操作，或结转、更正的条件不符。

## 7 做到哪、怎么验的

规则、契约、错误码都写完了，界面还没有。

| 验什么 | 测试 | 结果 |
|---|---|---|
| 每种拦截与带回的清单、当天未收要确认而更早的不用、一个人预览加签核、补收只算一次（含坐过切日的桌、不按顺序签）、重复提交、多币种、各种金额 | `BusinessCloseEvidenceTest`（30 条，H2 与 MySQL 9.7 各一遍） | 通过 |
| 先付从开台走到关账，含线上付、部分退款，收退与零售汇总相等 | `FoodPrepayFlowNativeIT#prepaidDayClosesAndAgreesWithRetail` | 单库通过；**三库分开是红的**，见下 |
| 先吃后付从开台走到关账，含坏账作废，收退与零售汇总相等 | `FoodPostpayFlowNativeIT#postpaidDayClosesAndAgreesWithRetail`，单库与三库分开各一遍 | 通过 |
| 没收的桌：不确认被拒、确认后关账、隔天收到另列补收，补收与零售当天实收相等 | `FoodPostpayFlowNativeIT#unpaidTableIsConfirmedAtCloseAndCollectedOnALaterDay`，单库与三库分开各一遍 | 通过 |
| 补收记在收到钱的那天：中间那天没关时不重复、后来才关也不漏；那天已关的顺延 | `BusinessCloseEvidenceTest#lateMoneyIsListedOnlyOnTheDayItWasPaid`、`#lateMoneyOfAClosedDayGoesToTheNextOpenDay`（H2）；`FoodPostpayFlowNativeIT#unpaidTableIsConfirmedAtCloseAndCollectedOnALaterDay`（单库） | 通过 |
| 关账后退款算退款当天：退菜退的、直接退的、原来那天没关的、坐过切日的桌 | `BusinessCloseEvidenceTest` 三条、`FoodPrepayFlowNativeIT#prepaidDayClosesAndAgreesWithRetail` | 通过 |
| 后付外带没收：零售拒收、结账单当场取消时，列未收，确认后能关 | `FoodTakeawayPostpayNativeIT#checkoutWaitsForRetailToAcceptPickupOrders` | 通过 |
| 结转两个人、没到切日签不了 | `FoodOperationalCloseNativeHttpIT`、`FoodNonPaymentNativeHttpIT#futureBusinessDayPreviewCannotBecomeAnEarlySignedClose` | 通过 |
| 权限、门店准入、错误码不重号、三种语言齐全 | `OperationsHttpAcceptanceTest`、`BizEndpointPermTest`、`StoreScopedDailyRoutesFlowTest#foodPluginRoutesPassAdmission`、`ErrorCodeUniqueTest`、`BackendI18nParityTest` | 通过 |
| 关账状态从没开过到全签完、快照里没有它；签核人姓名真实查出，查不到只回编号 | `BusinessCloseEvidenceTest#dayStaysClosingUntilEveryCurrencyIsSigned`、`FoodOperationalCloseNativeHttpIT`、`OperationsHttpAcceptanceTest` | 通过 |
| 内容没变再预览回同一份、另一个人找得到提案并同意、同意后仍是同一份、签得掉 | `BusinessCloseEvidenceTest#theOtherManagerPreviewsTheSameCloseAndFindsTheProposal` | 通过 |
| 内容变了提案与同意带过去、旧的不改；办完的不带、更早的不带回；去的那天已签或负责人不在了要重新提；旧的那份拒绝再写 | `BusinessCloseEvidenceTest#aChangedDayKeepsTheEarlierProposalsAndApprovals`、`#aFinishedItemDoesNotBringAnOldProposalBack`、`#aProposalThatNoLongerStandsHasToBeMadeAgain`、`#anOldCloseNoLongerTakesProposalsOrApprovals` | 通过 |
| 一台手机在旧的那份上提出、另一台同时重新预览，提案不会不见 | `FoodOperationalCloseNativeHttpIT#aProposalMadeWhileTheDayChangesIsNeverLost` | 三库分开通过 |
| 四台手机同时预览只留一份；真实员工的负责人清单与三个姓名 | `FoodOperationalCloseNativeHttpIT#previewingAtTheSameTimeLeavesOneClose`、`#endedDayRequiresDualActorCarryAndPreservesUnresolvedWorkIntoNextDay` | 三库分开通过 |
| 负责人清单只有编号与姓名、不在清单里的到不了日结服务、谁能看清单、还没人提的那条照样列得出 | `CloseCarryApiTest`、`FoodRolePermissionTest` | 通过 |
| 建表稿 10：建、重复执行会停、回退、重建 | 本机临时 MySQL 9.7 | 通过 |

三库分开时先付那条卡在顾客线上付款确认不了，是零售待改（[换行业库 TDD](TDD-餐饮点餐表换行业库.md) §9 第 1 件），还没走到日结；这一轮没有重跑它。

没验证：没在 166 与 .61 上执行建表稿、没部署；餐饮独立部署时四个错误码的传递没有测试；外卖平台代收的单没走过整链；后付外带收清后的日结只有单元测试，零售现在不收餐饮的自取单，整链走不到。

## 8 会不会有事项在功能没开时冒出来拦住关账

| 事项 | 功能没开时 | 一个人的店 |
|---|---|---|
| `OPERATION_CASE` 异常登记 | 开关 `operation-cases` 关着就不查，不会出现 | 没影响 |
| `SERVICE_FORM` 宴席 | 开关 `service-forms` 关着就不查，不会出现 | 没影响 |
| `HANDOVER` 服务交接 | **没有开关管**，表是共用的 `ind_assignment` | 自己发起不了（接收人不能是自己）；要有第二个员工才会出现，发起人可以取消 |

所以一个人的店不会被这三种卡住。剩下能结转的是送单没落定（`ORDER_PENDING`），一个人结转不了，要等那张单有结果。
结转的双人规则没有改。用户 12-25 定（第 73 项）：提出与同意放给有 `biz:finance` 或 `biz:store` 的人，仍要两个不同的人；关账后补记仍只给财务。
通用「店长」（`MANAGER`）与勾了 `biz:store` 的自建角色，在餐饮店里也因此能结转。零售、美业没有餐饮日结单，不受影响。
只有老板一个人时，提得出、同意不了，回 80149，提示要另一位店长；先给一名员工店长权限，由那位来同意。
