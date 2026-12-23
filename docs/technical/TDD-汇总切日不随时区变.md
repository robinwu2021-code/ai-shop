# TDD-汇总切日不随时区变

状态：已实现（后端；分支 `claude/retail-c7-day-boundary-0053b6`，已合入 v2、未部署）；§2.5 已合入 v2、未部署；§7 待用户定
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
| AC5 | 柜台现金退款归到退款那一刻的班次，与 JVM 时区无关 | §2.5 |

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
| `StoreOrderRefundServiceImpl` 现金退款 | OFFLINE / REFUND | UTC（原来存 JVM，2026-12-23 改，见 §2.5） |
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
| 班次、日结、营业日 | 门店时区 | 日期不会；**班次里的现金退款会**，已改，见 §2.5 | 算法换成同一处 |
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
`OrderPaymentTimes` 说明哪些行存 UTC（`STORED_UTC`），并给出「实收时间落在这几天」的 SQL 条件（`RECEIVED_IN_DAYS`），按 §1.2 每一行用对应的边界。写入时存什么没有改；写入点全部统一成 UTC 之后，`STORED_UTC` 这层区分可以删掉。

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
| 修改（§2.5） | `StoreOrderRefundServiceImpl`、`OrderPaymentTimes`、`StoreRefundReceiptMapper`、`BusinessPrintFactServiceImpl`、`OpsStoreOrderMapper`、`OrderPageQueryServiceImpl`；新增测试 `CashRefundShiftTest` |
| 修改 | `shop-app` 测试 `StoreOrderMysqlTest`（补构造参数；`money()` 还原成查今天，见 §5） |

### 2.5 现金退款改存 UTC（2026-12-23 补）

**原来错在哪。** 班次表的时刻是 UTC，`CashShiftMapper` 拿它直接比 `received_at`；现金收款存 UTC，现金退款存的却是 JVM 时区。JVM 不是 UTC 时，这笔退款会落到别的班次，或者哪个班都不算。金额汇总与日报已按行分开比（§2.2），不受影响。

**改法。** 写入点只有一处：`StoreOrderRefundServiceImpl` 执行现金那一笔时，改用 `OrderPaymentTimes.utc`。其余退款行（原路退、终端退、储值退回）没有动，仍存 JVM 时区，它们不进钱箱。

| 读取点 | 处理 |
|---|---|
| 班次合计、交班盖班次号、没归班的现金（`CashShiftMapper`），日结 | 不改，写对了就对 |
| 金额汇总、日报 | `OrderPaymentTimes.STORED_UTC` 把线下退款也算作存 UTC |
| 退款小票的退款时间 | 原来一律按 JVM 时区换算，改为按这一行怎么存换算（`OrderPaymentTimes.instant`） |
| 运营端订单详情的收款记录 | 同上；线下收款那几行原来在非 UTC 的 JVM 上就显示错，一并对了 |
| 商家端订单动态（`StoreSaleDetail`） | 不改。它一律按 UTC 换算，现金退款因此对了；原路退那些行在非 UTC 的 JVM 上仍不对，见 §7 |

**已经写进库的旧行：只有方案，没有执行。** 写入时 JVM 是 UTC 的不用动，部署脚本固定了 UTC，预计查出来是 0 行。先查（只读，门店交易库）。退款义务上的完成时间是毫秒，不带时区，拿它当准：

```sql
SELECT p.id, p.store_no, p.store_order_no, p.received_at, p.cash_shift_no,
       ROUND(TIMESTAMPDIFF(SECOND, TIMESTAMPADD(MICROSECOND, o.finished_at * 1000, '1970-01-01'), p.received_at) / 900) * 15
           AS off_minutes
FROM ord_payment p
JOIN ord_refund_obligation o ON o.tenant_no = 'MAIN' AND o.kind = 'CASH' AND o.execution_no LIKE 'SRX%'
     AND o.store_order_no = p.store_order_no AND o.authority_proof = p.request_key AND o.deleted = 0
WHERE p.tenant_no = 'MAIN' AND p.source = 'OFFLINE' AND p.purpose = 'REFUND' AND p.deleted = 0
  AND ABS(TIMESTAMPDIFF(SECOND, TIMESTAMPADD(MICROSECOND, o.finished_at * 1000, '1970-01-01'), p.received_at)) >= 900;
```

`off_minutes` 应该都等于那台机器当时的时区偏移（例如 +08:00 是 480）。不等于的是补记晚了，不要改。核对过之后，按查出来的 `id` 改，每次带上偏移：

```sql
UPDATE ord_payment SET received_at = TIMESTAMPADD(MINUTE, -480, received_at)
WHERE id IN (/* 上面查出、偏移为 480 的 id */)
  AND tenant_no = 'MAIN' AND source = 'OFFLINE' AND purpose = 'REFUND' AND cash_shift_no IS NULL;
```

- **先改数据再上新代码，或停写时一起做。** 新代码把线下退款都当 UTC 读，旧行没改之前会算到别的日子。同一行不能改两次，改完重跑上面的查询应为 0。
- **已经盖了班次号的不改。** 那个班交班时金额已经定格，改了时间也不会重算；列出来由店里对账。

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
| AC5 | `CashRefundShiftTest`：真的退款服务写一笔，再按班次合计；另查日报归日、退款小票、运营端详情的时间 | 改前 5 个时区里 UTC 绿、其余 4 个红；改后全绿 |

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

- `OrderPaymentCodesGateTest` 的 2 条红已在结算小修里改绿。当时在起点提交上就有：`OfflinePaymentMapper`、`StoredValueTenderMapper`、`StoreOrderRefundServiceImpl` 里写了取值字面量。这三个文件本次没有动。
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
- 现金退款归错班次已改（§2.5）。刷卡、扫码、线上与各种原路退的行仍存 JVM 时区；商家端订单动态与付款明细（`StoreSaleDetail`）一律按 UTC 换算，这些行在非 UTC 的 JVM 上时间不对。根治是把剩下的写入点也统一成 UTC。
- 会员「本月」按 UTC 切（`MemberTotals`、`MemberAudienceServiceImpl`），消息发送记录的日期筛选没有带时区（`NotifyLogServiceImpl`），都不在交易模块，没有动。
