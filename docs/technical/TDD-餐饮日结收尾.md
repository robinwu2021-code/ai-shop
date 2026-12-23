# TDD-餐饮日结收尾（D1 / T18）

状态：§2 已做完（见 §7）；§3 的规则与契约待答复，还没写 · 创建：2026-12-23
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

## 2 不等答复先做的

- **表归行业库**：`fnb_business_day`、`fnb_close_run`、`fnb_close_balance`、`fnb_close_exception`、`fnb_close_adjustment` 改走行业库。
  依据是「行业逻辑放行业库」；表清单 12-22 写的「放哪边另外定」由此定下，有异议请说。
  新的行业库、交易库都没有建过这 5 张；旧的部署稿（`v2-166-release/03`、`industry-release/02`）按旧结构建过副本，那是另外的库，不沿用。
- **什么算没处理**（会拦住）：没结的桌、正在收款没结果、没付也没取消的先付单、没定案的退菜、退款没退成或没结果、
  点单异常 `OPEN` 与 `CHECKING`、没落定的送单。退菜与点单异常按它所属的单的营业日算，早于这天的也拦，不会漏到没人管。
- **关闭**：这天出现过的币种都签完就写 `CLOSED`。关闭后再预览、再签，都回原来那份，不产生新版本。
- **重复提交**：同一份再签、换一把防重键再签，回的内容逐字相同（以前签核时间第一次带微秒、之后只到毫秒，不一样）。
- **未收先挡着**：规则 1 没答复前，有未收的单就不让签。没有静默放行，也没有自行定规则。
- **金额**：只认门店订单。每张单收了多少、退了多少，向零售读（`IndustryStoreOrderPort.list`）；
  一张结账单跨两个营业日时，按各批应收分摊，合计不变。净收 = 实收 − 退款。

## 3 要答复的

### 规则（请转用户）

1. **放台后没收的桌、没收的后付外带**。建议：列为「未收」，写明每张单和金额，由签日结的人勾选确认后可以关账。
   钱仍然欠着，不算坏账；之后收到了，算收到那天零售的实收；没收也没作废的，每天日结都会再列一次，只提示、不拦。
   还在用餐（没放台）的桌不算，照样拦。
2. **预览和签核能不能是同一个人**。现在必须两个人。建议：可以同一个人，和零售日结一样；店里要两个人把关的，用财务权限区分。
3. **什么时候能关**。现在要过了切日时间（例如凌晨 4 点）才能签。建议：保持不变。
   提前关的话，之后来的单要被拒绝，会牵动下单。代价是店长要第二天早上关前一天的账。
4. **关账之后才退的款**。建议：已关闭的那天不改，退款算在零售退款当天；要在餐饮这边留记录时用现有的「更正」。

### 契约（请主会话确认）

**接口**：全部改成 POST、固定路径、编号放 body。旧地址没有任何一端调用（查过三端与 Pocket），直接删，不留两套。前缀 `/biz/x/food/business-day/`。

| 旧 | 新 | 权限 |
|---|---|---|
| `POST business-days/{date}:open` | `open` | 财务 |
| `GET reports/business-day` | `report/get` | 看订单 |
| `POST closes:preview` | `close/preview`（没开营业日的顺手开） | 财务 |
| `POST closes:sign` | `close/sign`，加 `acceptUncollected` | 财务 |
| `GET closes/{closeNo}` | `close/get` | 看订单 |
| `POST closes:adjust` | `close/adjust` | 财务 |
| `GET closes/{closeNo}/exceptions` | `close/exception/list` | 看订单 |
| `POST …:propose-carry`、`…:approve-carry` | `close/exception/propose-carry`、`close/exception/approve-carry` | 财务 |

**错误码**（现在都是 10409）：营业日还没结束、还有没处理的、有未收没确认、预览之后数据变了要重新预览。

**库表**：行业库新增上面 5 张，建表稿 `deploy/ume/food-tables/10-n_industry-day-close.sql`，附回退，不执行。

## 4 与零售对账

餐饮的实收、退款逐单取自零售，所以与零售金额汇总（`/biz/order/money-summary`）同源。两边只在这两处不同，不是算错：
餐饮按下单的营业日算，零售按收款时间的自然日算；零售汇总含商品零售单。

**交接给零售**：`IndustryStoreOrderPort.list/get` 的 `paidMinor` 不含顾客线上付的钱（`OfflinePaymentMapper.collected` 不算 `source=ONLINE`），
状态却是 `PAID`，与接口注释「收进来的合计」不符，也与金额汇总不同。日结先按「已付清、已全退的至少收足应付」取数，零售改好后结果不变。

先吃后付在零售**报表**里的成交现在恒为 0，是零售待改（`零售-先吃后付点菜单改查询.md` 第 1 条）。日结不读那个数，测试里写明，不绕过。


## 5 没处理的事怎么列

预览与报表的 `issues` 是会拦住关账的，`uncollected` 是未收的。每条都有这些字段（没有的不返回）：

`kind` 大类、`sourceRef` 要处理的那一笔的编号、`reason` 为什么、`handleAt` 去哪处理、`businessDate` 属于哪个营业日（可能更早）、
`batchNo`、`checkNo`、`tableNo`、`tableName` 桌号、`amountMinor` 金额。

| `reason` | 意思 | `kind` | `handleAt` | `sourceRef` |
|---|---|---|---|---|
| `TABLE_OPEN` | 桌还没结，开了台没点菜的也算 | `AR` | `TABLE` 桌台 | 帐单号 |
| `TABLE_SETTLING` | 正在结账 | `PAY_UNKNOWN` | `TABLE` | 帐单号 |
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

只有 `SYNC` 能结转到下一天，要两个人；其余必须处理完。金额说不出时不返回 `amountMinor`，那张单不算进合计。

## 6 Pocket 日结页要用的

现在能调的是旧地址；§3 契约答复后换成右边的新地址，**页面按新地址做**。请求头：`Idempotency-Key`（写操作必带）、`X-Store-No`。

| 步骤 | 现在 | 答复后 | 请求 | 返回 |
|---|---|---|---|---|
| 看当天 | `GET /biz/x/food/reports/business-day` | `POST …/business-day/report/get` | `businessDate`、`currency` | 报表 |
| 开营业日 | `POST /biz/x/food/business-days/{date}:open` | `POST …/business-day/open` | `businessDate` | `dayNo`、`startsAt`、`endsAt`（UTC）、`status`、`version` |
| 预览 | `POST /biz/x/food/closes:preview` | `POST …/close/preview` | `businessDate`、`currency` | 日结单 |
| 签核 | `POST /biz/x/food/closes:sign` | `POST …/close/sign` | `closeNo`、`snapshotHash`（照预览回传） | 日结单 |
| 再看 | `GET /biz/x/food/closes/{closeNo}` | `POST …/close/get` | `closeNo` | 日结单 |
| 可结转的事项 | `GET /biz/x/food/closes/{closeNo}/exceptions` | `POST …/close/exception/list` | `closeNo` | `exceptionNo`、`kind`、`sourceRef`、`status`、`version` 等 |

- **日结单**：`closeNo`、`dayNo`、`currency`、`revision`、`status`（`REVIEW` 待签、`SIGNED` 已签）、`snapshotHash`、`signedBy`、`signedAt`、`report`。
- **报表**里页面要用的：`issues`、`uncollected`（§5），`money`，`currencies` 这天出现过的币种，`batchCount`、`returnCount`。
- **`money`**（最小货币单位）：`collectedMinor` 实收、`refundedMinor` 退款、`netMinor` 净收、`uncollectedMinor` 未收（只算这天的）、`writtenOffMinor` 坏账。
- **营业日状态**：`OPEN` 没关、`CLOSING` 还有币种没签、`CLOSED` 已关。
- **错误码**：现在 10400 参数不对；10403 门店不对，或预览的人自己签；10404 没开营业日；10409 其余都是它
  （没到切日、还有没处理的、有未收、预览后数据变了）。拆成四个的方案在 §3，答复后补编号。页面先看预览的 `issues` 与 `uncollected`，不要靠 10409 猜原因。

## 7 做到哪、怎么验的

**做完的**：§2 全部。**没做的**：§3 的四条规则与契约，等答复；所以地址还是旧的，错误码还是 10409，有未收的单时当天关不了。

| 验什么 | 测试 | 结果 |
|---|---|---|
| 每种拦截、关闭与重复提交、多币种、换 JVM 时区、各种金额 | `BusinessCloseEvidenceTest`（25 条，H2 与 MySQL 9.7 各一遍） | 通过 |
| 先付从开台走到关账，含线上付、部分退款，收退与零售汇总相等 | `FoodPrepayFlowNativeIT#prepaidDayClosesAndAgreesWithRetail` | 单库通过；**三库分开现在是红的**，见下 |
| 先吃后付从开台走到关账，含坏账作废，收退与零售汇总相等，零售报表成交仍是 0 | `FoodPostpayFlowNativeIT#postpaidDayClosesAndAgreesWithRetail`，单库与三库分开各一遍 | 通过 |
| 开关 `business-close` 打开时启动校验 | 上面两条整链都是开着启动的 | 通过 |
| 建表稿 10：建、重复执行会停、回退、重建 | 本机临时 MySQL 9.7 | 通过 |

三库分开时先付那条卡在顾客线上付款确认不了，是零售待改（[换行业库 TDD](TDD-餐饮点餐表换行业库.md) §9 第 1 件），还没走到日结；
测试绕开那处缺口时通过过一次。三库的必启任务检查也因 §9 第 2 件是红的，与日结无关。经营报表读营业日（§9 第 6 件）三库下已通过。

没验证：没在 166 与 .61 上执行建表稿、没部署；外卖平台代收的单没走过整链；Pocket 页面还没有。
