# TDD-汇总切日不随时区变

状态：已实现（后端；分支 `claude/retail-c7-day-boundary-0053b6`，未合入 v2、未部署）；§7 待用户定
档位：0（端点、库表、权限码、词条、配置项、对外 JSON 都没动）。按任务要求写本文，因为它改了钱按哪天算
关联：[零售-任务清单](./零售-任务清单.md) §33；[TDD-统一业务时区](./TDD-统一业务时区.md)；[TDD-班次钱箱日结上服务端](./TDD-班次钱箱日结上服务端.md) 第 8 项
创建：2026-12-23 · 最后更新：2026-12-23

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 同一批收款，JVM 在 UTC、+04、+08 时「门店今天」的汇总相同 | §2.2 `OrderPaymentTimes` + `MoneySummaryMapper` |
| AC2 | 指定日期的汇总、线上退款、日报里的退款归日也一样 | §2.1 `DayRange` |
| AC3 | 「某一天从几点到几点」只有一处算法，交易代码不许自己换算 | §2.1 + 约束测试 `BusinessDayGateTest` |
| AC4 | 时区先取门店的，没有再取配置项，不用 JVM 默认 | §2.1 `StoreCalendars` |

## §1 现状重核

### 1.1 结论先说

清单里记的是「汇总按 JVM 时区切今天，台湾门店会按 UTC 切」。核代码后要更正：

- **「今天是哪天」没有错。** 汇总一直用 `shop.business-zone`（默认 `+08:00`），不看 JVM。
- **错在拿什么去比。** 边界换算成 JVM 本地时间后去比 `received_at`，而线下记账那部分行存的是 UTC。JVM 是 UTC 时两者相同；JVM 不是 UTC 时，这些行会整体偏几个小时，靠近零点的收款算到前一天或后一天。
- **生产目前不受影响。** 部署脚本固定 `-Duser.timezone=UTC`。受影响的是开发机（+04）与任何没固定时区的部署。

### 1.2 `ord_payment.received_at` 同一列有两种存法

| 写入点 | 行的特征（`source` / `purpose` / `biz_type`） | 存的时区 |
|---|---|---|
| `OfflineRecordServiceImpl` 线下记账、更正、整笔退现金的冲正 | OFFLINE / PAY | UTC |
| `StoredValueTenderPortImpl` 储值充值、充值冲正 | OFFLINE / PAY / SV_RECHARGE | UTC |
| `StoreOrderRefundServiceImpl` 现金退款 | OFFLINE / REFUND | JVM |
| 储值退回、收款原路退、终端撤销与退款、异常退回、晚到款退回 | STORE_COLLECT 或 ONLINE / REFUND | JVM |
| `insertCollection` 刷卡、扫码、储值付款 | STORE_COLLECT / PAY | JVM；没给付款时间时是 `NOW(3)`，即数据库会话时区 |
| `insertPayGroupShare`、`insertLateOnline` 线上分摊、晚到款 | ONLINE / PAY | JVM |
| `PaymentPortImpl#record` 支付单入帐口 | 任意 / 任意 / ORDER | JVM（生产代码暂无调用方） |

其它列：`checkout_at`、`created_at` 是 JVM 时区；`refunded_at`、`paid_at` 是毫秒；班次表与 `ord_business_day` 的时刻是 UTC。

### 1.3 各处按日切的查询

| 查询 | 改前切日用的时区 | 改前会不会随 JVM 时区变 | 处理 |
|---|---|---|---|
| 金额汇总 `/biz/order/money-summary` | 平台业务时区 | **会**（线下记账、冲正、储值充值） | 按行分开比；时区改取门店的 |
| 日报、商品榜的退款 `storeRefunds` | 平台业务时区 | **会**（整笔退现金的冲正行） | 取数与归日都按行分开；时区仍用平台的，见 §7 |
| 订单列表与计数的日期筛选 | 平台业务时区 | 不会 | 改取门店时区，与汇总同一个「天」；运营端不限门店时用平台的 |
| 班次、日结、营业日 | 门店时区 | 日期不会；**班次里的现金退款会**，见 §7 | 算法换成同一处 |
| 线下记账列表与汇总 | 门店时区 | 不会 | 算法换成同一处 |
| 活动效果 | 调用方传入 | 不会 | 算法换成同一处 |
| 经营指标 `AiMetricsServiceImpl`、工作台 | 平台业务时区 | 不会 | 算法换成同一处，改掉「时区 = JVM 默认」的过期注释 |

零售交易代码里没有 `CURDATE()`，也没有不带时区的 `LocalDate.now()`。

## §2 方案

### 契约变更
无。`/biz/order/money-summary` 的入参（`from`、`to` 可空，空 = 今天）与出参不变，Pocket、运营端不用跟。

### 2.1 切日只有一处
- `BusinessCalendar.range(from, to)` 输入日期，输出 `DayRange`：首末日期，加上同一段时刻的三种写法 —— `startUtc/endUtc`（UTC 列）、`startLocal/endLocal`（JVM 时区列）、`startMillis/endMillis`（毫秒列）。左闭右开。
- `BusinessCalendar.in(zone)` 换成门店时区，算法不变。`zone()` 的返回类型因此从 `ZoneOffset` 放宽为 `ZoneId`（门店时区可能有夏令时）；配置项仍只接受固定偏移。
- `StoreCalendars.of(entityNo)`：主体的市场 → `sys_market.time_zone`；没有市场 → `shop.business-zone`。与门店资料回给端上的 `timeZone` 同源。

### 2.2 `received_at` 怎么比，只写一处
`OrderPaymentTimes` 说明哪些行存 UTC（`STORED_UTC`），并给出「实收时间落在这几天」的 SQL 条件（`RECEIVED_IN_DAYS`），按 §1.2 每一行用对应的边界。写入时存什么没有改；写入点统一成 UTC 之后，这个类可以整个删掉。

### 2.3 给 G36 留的位置
切日时刻现在都是当地 0 点，只出现在 `BusinessCalendar.startOf / dateOf` 两个方法里。G36 要做的是给 `BusinessCalendar` 加一个「切日分钟」参数（默认 0），由 `StoreCalendars` 按门店取值；汇总、列表、班次、日结都不用再改。餐饮 `ServiceCalendarPolicy.businessDate(at, timezone, cutoverMinute)` 是同一个算法，可以并过来。`BusinessDays.lock` 只在当天第一次用到时写起止时刻，已经开出来的营业日不会因为改了切日时刻而变。

### 2.4 模块设计
| 动作 | 路径 |
|---|---|
| 新增 | `shop-base/.../common/time/DayRange.java` |
| 修改 | `shop-base/.../common/time/BusinessCalendar.java`、`BusinessCalendarTest.java` |
| 新增 | `shop-core/.../trade/support/StoreCalendars.java`、`trade/payment/OrderPaymentTimes.java` |
| 修改 | `shop-core/.../trade/mapper/MoneySummaryMapper.java`、`service/impl/` 下 `MoneySummaryServiceImpl`、`MerchantOrderServiceImpl`、`OrderPageQueryServiceImpl`、`OfflineRecordServiceImpl`、`BusinessDays`、`CashShiftServiceImpl`、`DayCloseServiceImpl`、`PosActivityEffectServiceImpl`、`AiMetricsServiceImpl` |
| 新增 | `shop-core` 测试 `MoneySummaryDayBoundaryTest`、`StoreCalendarsTest`、`shop-app` 测试 `arch/BusinessDayGateTest` |
| 修改 | `shop-app` 测试 `StoreOrderMysqlTest`（补构造参数；`money()` 还原成查今天，见 §5） |

## §3 `shop-app/pom.xml` 的 `argLine`：查清了，没有改

- 同一个 surefire 配置里写了两行 `argLine`，后一行 `-Xmx${surefire.heap}` 盖掉前一行，所以前一行的 `-Duser.timezone=Asia/Shanghai` 与 mockito 的 `-javaagent` **都没有生效**。`shop-app` 的测试一直跑在开发机自己的时区（+04）。
- 不能简单合并。前一行的注释说「生产是 Asia/Shanghai」，现在生产是 UTC；而且固定成 +08 会与业务时区相同，正好把本文这类错位遮住。
- 建议合并成一行 `-Xmx${surefire.heap} -Duser.timezone=UTC -javaagent:…`，与生产一致。它会改变 `shop-app` 全部测试的时区，约 17 个测试类自己用 `LocalDate.now()` 一类写法算日期，必须跑一遍完整测试才知道影响，所以留给统一完整测试时做。

## §5 对账三 · AC → 测试（2026-12-23 实跑）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `MoneySummaryDayBoundaryTest#todayAddsUpTheSameWhateverZoneTheJvmRunsIn`（UTC、+04、+08、奥克兰） | 改 SQL 前 +04、+08、奥克兰三组红，UTC 绿；改后 4 组全绿 |
| AC2 | 同类 `#aGivenDateIsTheStoresDayForOrdersAndOnlineRefundsToo`、`#storeRefundsLandOnTheSameDayWhateverZoneTheJvmRunsIn` | 8 组全绿 |
| AC3 | `BusinessDayGateTest`（3 条） | 绿；同一规则在改动前的代码上能查出 12 处 |
| AC4 | `BusinessCalendarTest#rangeOfAStoreDayInEveryStorageForm`、`#aDaylightSavingDayEndsAtTheNextLocalMidnight` | 绿 |
| AC4 | `StoreCalendarsTest`（取市场时区；没有市场或不限门店时用平台时区） | 绿 |

```
Tests run: 15, Failures: 0 -- BusinessCalendarTest
Tests run: 12, Failures: 0 -- MoneySummaryDayBoundaryTest
Tests run: 2,  Failures: 0 -- StoreCalendarsTest
Tests run: 3,  Failures: 0 -- PosActivityEffectServiceTest
Tests run: 5,  Failures: 0 -- GenericIndustryFulfillmentGuardTest
Tests run: 1,  Failures: 0 -- StoreSaleFullDetailTest
Tests run: 3,  Failures: 0 -- BusinessDayGateTest
Tests run: 3,  Failures: 2 -- OrderPaymentCodesGateTest（原有，见下）
```

- `OrderPaymentCodesGateTest` 的 2 条红在起点提交上就有：`OfflinePaymentMapper`、`StoredValueTenderMapper`、`StoreOrderRefundServiceImpl` 里写了取值字面量。这三个文件本次没有动。
- 单元测试用 H2 跑真实的 Mapper SQL，JVM 时区显式传入，不改进程默认时区。**没有在真 MySQL 上跑过新 SQL。**
- `StoreOrderMysqlTest#money()` 之前为了躲开本缺陷把范围放宽成前后各一天，现在还原成查今天，可作整体回归。它要连 MySQL，只编译过，留到统一完整测试。

## §6 偏差与对账二

无偏差。改动文件与 §2.4 一致，另有随代码重出的 `reference/静态常量清单.md`、`reference/glossary.json` 与本文、索引。

## §7 限制与待定

**待用户定**
1. 门店时区存哪。现在门店没有自己的时区，取所属主体的市场。一个主体跨时区开店时要在门店上加一列；加了之后只改 `StoreCalendars`。
2. 零售营业日是不是自然日（当地 0 点切）。沿用班次日结文档第 8 项的暂定值。

**限制**
- 日报、商品榜一次扫全部商户，按平台业务时区切日。目前只有台湾市场，与门店时区相同；开了别的时区的市场后要按主体分开切。
- 存 JVM 时区的列，要求同一个库的写入方都在同一时区。部署应继续固定 UTC。
- `insertCollection` 没有付款时间时用数据库的 `NOW(3)`，随数据库会话时区。

**另立任务**
- 班次的现金统计（`CashShiftMapper`）把所有现金行的 `received_at` 当 UTC，但现金退款行存的是 JVM 时区。JVM 不是 UTC 时，现金退款会归错班次。根治办法是写入点统一存 UTC，本次约定不改写入；统一后 `OrderPaymentTimes` 可删。
- 会员「本月」按 UTC 切（`MemberTotals`、`MemberAudienceServiceImpl`），消息发送记录的日期筛选没有带时区（`NotifyLogServiceImpl`），都不在交易模块，没有动。
