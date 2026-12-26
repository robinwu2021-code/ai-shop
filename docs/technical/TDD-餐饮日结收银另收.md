# TDD · 餐饮日结里的「收銀另收」

> 状态：**已实现**（餐饮 2026-12-25；零售查询 `98138c762f`）· 主清单 2.48
> 只进 v2，开业后做。依据：用户 12-25「全部照建議」第 93 项。

档位：2（三个查询的返回加字段，零售多开一个只读查询；不改库表、权限、配置，不加对外接口）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 预览、看日结、看报表都有同样三个数：笔数、实收、退款 | §2.1 |
| AC2 | 按餐饮营业日（含切日时间）与币种算；退款算退款那天 | §2.2 |
| AC3 | 只算不是餐饮的单；餐饮结帐产生的单一定不算 | §2.2 |
| AC4 | 读不到和 0 笔分得开 | §2.1 |
| AC5 | 关帐时存下，之后看关了的日子用存下的 | §2.3 |
| AC6 | 数变了不挡关帐，也不要求重新预览 | §2.3 |

## §1 现状

- 餐饮店的「收銀」分页卖的是零售单，钱不进餐饮日结。走查时交班 255、日结 195，差的 60 看不到。
- 日结报表整份算进摘要（`snapshotHash`），里面多一个数，数一变就要重新预览。
- 日结有一张指标表 `fnb_close_balance`，一份日结一项一行，存金额或数量。
- 零售订单 `ord_store_order.caller` 记着属于哪个行业：`RETAIL`、`FOOD`、`BEAUTY`。收款、退款都在 `ord_payment`，退款是负数的一行，时间存 UTC。

## §2 方案

### 2.1 返回什么

`ReportVO` 加一个 `posSales`，和 `gifts` 同一层。`report/get`、`close/preview`、`close/confirm`、`close/get` 的 `report` 都带：

```json
"posSales": { "count": 2, "collectedMinor": 6000, "refundedMinor": 0 }
```

| 字段 | 说明 |
|---|---|
| `count` | 这天收过钱的单有几张；一张单分几次付算一张 |
| `collectedMinor` | 这天实收，最小货币单位，不减退款 |
| `refundedMinor` | 这天退出去的，正数 |

- 没有这种收款：三个 0。
- **读不到：明确回 `"posSales": null`，不省略这一栏**，页面写「暂时读不到」，不写 0。
- 关帐时没存下的日子（上线前已关的，或关帐那刻读不到的）也回 null，不补。

`posSales` 在返回前才补到 `report` 上，算摘要、存签核快照时都不含它（和 `closing` 同一种做法）。
摘要里连 `null` 也不能出现，否则升级前预览好的那份会变成「日结内容变了」。

做法：`ReportVO.posSales` 是 `Optional<PosSales>`，空值不输出。字段本身为空 = 没这一栏（快照、摘要里就是这样）；`Optional.empty()` = 读不到，输出成 `null`。独立部署多传一趟，这个区别还在。Jackson 默认把「没有这一栏」也读成 `Optional.empty()`，已存的快照会因此对不上，所以自带一个读法（`PosSalesReader`）分清两样。

幂等记录里存的那份也不含它，所以同一个操作号重送，拿到的是现在的数；关了的拿到存下的数。

### 2.2 要零售开的查询

请零售在 `shop-base` 开一个只读端口方法，独立部署时同时开内部接口：

| | |
|---|---|
| 入参 | 主体、门店、币种、起、止（两个时刻，含起不含止）、要排除的行业 `FOOD` |
| 返回 | 收过钱的单数、实收、退款。没有就是三个 0；查不了要抛错，不要回 0 |
| 哪些单 | 这家店、这个币种、`caller` 不是 `FOOD` 的单。餐饮的单不论先付、后付、外带、外卖都排除 |
| 收款 | 收款时间在范围内；已确认的，以及后来被现金整笔退掉的（`REVERSED`，钱收过） |
| 退款 | 退款时间在范围内，不看原来哪天卖的 |
| 不算 | 记错作废的；储值充值；取消后才到账、重复付、多付出来又退回的 |
| 线上单 | 线上收的、走旧售后退的也要算，否则收在里面、退不在里面 |

**起止由餐饮给**，就是营业日的 `startsAt`、`endsAt`（UTC）。不能按日历天查，切日在凌晨的店会算错。

零售现成的 `MoneySummaryMapper#payments` 口径基本相同，差两点：它按日历天查，也不分行业。

断网收的餐饮单，补传时对不上原来那桌（桌号不对、拼桌、金额不符、那桌已经结了），会另记一张零售单（`caller=RETAIL`），所以那笔钱会出现在「收銀另收」，不在餐饮实收里。这是照实记，不另外排除。

要零售确认：

1. 餐饮的每一种单，`caller` 是不是都写成 `FOOD`；有旧单没写的，要怎么认。
2. 一笔收款行找不到对应的单时怎么算。建议不算，并记日志。

### 2.3 关帐时存下

- 点「关帐」时先读一次，再进关帐的事务。营业日没结束本来就不能关，所以这时读到的是整天的。
- 存在 `fnb_close_balance`，三行：`POS_ORDER_COUNT`、`POS_COLLECTED`、`POS_REFUNDED`，与签核同一个事务。
- 读不到照样能关帐，不存这三行；以后看这天是 `null`。不事后补，免得和关帐时看到的对不上。
- 这三个数不进 `ReportVO` 的签核快照和 `sourceHash`，所以变了不挡、不用重新预览。
- 没关的日子每次现读；关了的只读存下的，之后再收再退都不改它。
- 一天有几个币种时，各币种的日结各存各的。

### 2.4 改哪些文件

| 谁 | 文件 | 改什么 |
|---|---|---|
| 零售 | `shop-base` 端口与内部接口、`shop-core` 实现 | §2.2 |
| 餐饮 | `BusinessCloseContracts` | 加 `PosSales`，`ReportVO` 带上 |
| 餐饮 | `PosSalesFacts`（新） | 问零售、存、读存下的；读不到记 WARN、回 null |
| 餐饮 | `BusinessCloseServiceImpl`、`BusinessDayFacts` | 四个返回补上这一栏，签核时存 |
| 餐饮 | `CoreStoreMoneyPortImpl`（新）、`FoodPricingClientConfiguration` | 独立部署时经内部接口问零售 |
| 餐饮 | Pocket 契约快照 | 不动：快照的接口清单里没有日结 |

## §3 不在本件

- 收銀卖的钱不并进餐饮的实收、应收，也不参与关帐能不能关。
- 不列逐单明细；要看去「收銀」的订单。
- 不改「收銀」分页本身。

## §4 需求 → 测试

| AC | 测试 |
|---|---|
| AC1、AC4 | `BusinessCloseEvidenceTest.counterSalesAreListedApart`；跨服务 `BusinessCloseCarryTransportTest.unreadableCounterSalesStayUnreadableAcrossServices`、`CoreStoreMoneyPortImplTest` |
| AC2 | `BusinessCloseEvidenceTest.counterSalesFollowTheBusinessDay`；整链 `FoodPosSalesNativeIT`：切日 04:00 的店，凌晨 3 点收的算前一天，隔天退的算隔天 |
| AC3 | 整链 `FoodPosSalesNativeIT`：同店一张收银单、外带先付一单、后付一桌，只算收银那张 |
| AC5、AC6 | `counterSalesNeverHoldTheCloseAndFreezeWithIt`、`aDayClosedWithoutCounterSalesStaysUnknown`；整链同上：预览后再卖一笔直接能关，关了再卖再退都不变 |
| 摘要不变 | `theDigestOfAnOrdinaryDayDoesNotChange`（原有） |

## §5 照建议做的

1. **储值充值算不算**：建议不算，它是预收，不是卖东西。
2. **笔数是几张单还是几次收款**：建议几张单。
