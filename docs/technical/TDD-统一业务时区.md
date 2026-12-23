# TDD-统一业务时区

状态：已实现（§4 P1–P3，用户 12-03「照計劃改」）；D1–D3 待用户决定；P4 由进销存会话接
关联需求：用户 2026-12-03（经商品订单域转达）：「日期统一按照utc+x，在系统中统一设置」
创建：2026-12-03 · 最后更新：2026-12-03

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 系统里只有一处设置业务时区，形式是 UTC+x | 配置键 `shop.business-zone`（env `SHOP_BUSINESS_ZONE`），只接受固定偏移，默认 `+08:00` |
| AC2 | 「业务今天」与业务日期边界统一从一处取 | `shop-base` `ai.neargo.shop.common.time.BusinessCalendar`（自动配置注册为 bean） |
| AC3 | 首个使用方：进销存离线销售当天列表，不传 date 时用业务今天 | 进销存会话接（§2.3） |
| AC4 | 其余分散写死的地方列清单、给收敛计划，用户确认后再改 | §4 |

孤立项：无。

## §1 现状与影响面

- 没有统一设置。各处的「今天」有四种算法：
  1. 写死 `Asia/Shanghai`：32 个文件（促销、积分、储值、编号、结算、报表任务等）；
  2. 写死 `Asia/Taipei`：4 个文件（`BizDates` 的 TW、发票 `TwPeriods` / `InvoiceRegime`、`OpsKitReconcileJob`）；
  3. JVM 默认时区：`LocalDate.now()` 无参 24 个文件、`ZoneId.systemDefault()` 58 个文件。81 的 shop-app 与 inventory-svc 容器都是 `-Duser.timezone=UTC`，这些地方在 UTC+8 的 00:00–08:00 会少算一天；
  4. 各自的配置键：`shop.numbering.business-zone`（默认 Asia/Shanghai）、`shop.settle.zone`、`shop.job.food-report-daily.zone`、`shop.inventory.report-source-zone`、`shop.food.local-stock.report-source-zone`。
- 另有按记录存时区的列：`sys_market`、`rsv_schedule_rule`、`ord_appointment(_revision)`、`prd_store_catalog`。
- 可复用：`pay/funds/BizDates`（按市场切业务日，只在支付域）。新组件的边界算法与它相同，只是时区来自统一设置。
- 本次**不改**任何已有调用点；只新增组件与配置键（§4 经用户确认后分批改）。

## §2 方案

### 契约变更
- 配置项：新增 `shop.business-zone`（`SHOP_BUSINESS_ZONE`）。取值为固定 UTC 偏移：`+08:00`、`UTC+8`、`GMT+05:30`、`Z` 都可以；地区名（`Asia/Taipei` 等）在启动时拒绝，以保证「UTC+x」的语义，也不受夏令时影响。不配时默认 `+08:00`。
- 端点、库表、权限码、i18n：无。

### 2.1 模块设计
| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-base/src/main/java/ai/neargo/shop/common/time/BusinessCalendar.java` | 业务日历 |
| 新增 | `backend/shop-base/src/main/java/ai/neargo/shop/common/time/BusinessCalendarAutoConfiguration.java` | 注册 bean（`@ConditionalOnMissingBean`）。走自动配置，因为 pay-svc 只扫 `ai.neargo.shop.pay` |
| 新增 | `backend/shop-base/src/main/java/ai/neargo/shop/common/time/BusinessZoneEnvironment.java` | 启动最早期读配置：不合法当场失败；装好 `BusinessCalendar.current()`；补派生键 `shop.business-timezone`（`GMT+08:00` 形式，给 `@Scheduled(zone=…)` 用） |
| 修改 | `backend/shop-base/src/main/resources/META-INF/spring.factories` | 登记上面的 EnvironmentPostProcessor |
| 新增 | `backend/shop-base/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | 自动配置登记 |
| 新增 | `backend/shop-base/src/test/java/ai/neargo/shop/common/time/BusinessCalendarTest.java` | 测试 |

### 2.2 关键接口
```java
BusinessCalendar cal;               // 注入
cal.zone();                         // ZoneId
cal.range(from, to) / cal.in(zone)  // 一段日期的三种边界 / 换成门店时区，见 TDD-汇总切日不随时区变.md
cal.today();                        // 业务今天
cal.dateOf(Instant) / cal.dateOfUtc(LocalDateTime utc)   // 某时刻属于哪个业务日
cal.startOf(LocalDate) -> Instant;  // 业务日开始时刻
cal.startUtc(d) / cal.endUtc(d)     // 按日查库：[startUtc(d), endUtc(d))，与库里的 UTC 列直接比较
cal.dateOfMillis(ms) / cal.startMillis(d) / cal.todayStartMillis()  // 毫秒时间戳列
cal.dayStartLocal(d) / cal.todayStartLocal() / cal.dateOfLocal(dt) // 按 JVM 时区写进库的 DATETIME 列
BusinessCalendar.current()          // 不方便注入处（静态工具、手工 new 的类）
BusinessCalendar.of("+08:00", clock) // 测试或非 Spring 场景
```

**库里 DATETIME 的语义**：代码用 `LocalDateTime.now()` 写，即按 JVM 时区存（81 容器 UTC；166 视其 JVM 设置）。
所以业务日与这些列比较时用 `dayStartLocal` / `dateOfLocal`，**不能**用 `day.atStartOfDay()` / `createdAt.toLocalDate()`——那两种写法把 JVM 时区当成了业务时区。
「DATETIME ↔ 时间戳」的换算（`createdAt.atZone(ZoneId.systemDefault())`）本身是对的，保持不动。

**偏差**：原设计只有可注入的 bean；收敛时大量调用点是静态常量、工具类和测试里手工 new 的服务，改构造器会牵动大量测试，
所以加了 `BusinessCalendar.current()`（启动时按配置装好，没起 Spring 时为默认 +08:00），bean 也取同一个实例。

### 2.3 进销存服务
inventory-svc（`ai.neargo.inventory`）按设计不依赖 shop-base。它读**同一个键** `shop.business-zone`，语义相同（固定偏移，默认 `+08:00`），由进销存会话在 inventory-domain 里实现。部署时所有进程配同一个 `SHOP_BUSINESS_ZONE`。
首个使用方是离线销售当天列表（`OfflineSaleDocServiceImpl` 不传 date 时），也由进销存会话接。

## §4 收敛计划（待用户确认后再改）

偏移都是 +8，所以 P1、P2 对现有 +8 部署**行为不变**；P3 会修正 UTC 容器上「少一天」的问题，属于行为变化。

| 批次 | 范围 | 做法 | 行为变化 |
|---|---|---|---|
| P1 | 5 个分散配置键 | 默认值改为 `${shop.business-zone:+08:00}`，键先保留兼容，后续删除 | 无 |
| P2 | 写死 `Asia/Shanghai` 的业务日计算（28 个，清单见附录 A，外部协议除外） | 注入 `BusinessCalendar` | 无（+8 不变） |
| P3 | 按 JVM 默认时区算业务日期（附录 B：`LocalDate.now()` 24 个；`systemDefault()` 58 个要逐个分辨「业务日期」还是「时间戳换算」，只改前者） | 改用 `cal.today()` / `cal.dateOf(...)` | 有：UTC 容器 00:00–08:00 从此算对 |
| P4 | 进销存服务、餐饮插件（各自不依赖 shop-base 的部分） | 读同一个键 | 同 P3 |

**保持不动**（对方协议或法规规定的时区，与业务日无关）：
- `AlipayProtocol`：支付宝报文要求北京时间；
- `Kuaidi100TraceProvider`：快递 100 的接口时间；
- 发票 `TwPeriods` / `InvoiceRegime`：台湾统一发票期别按台湾法定时间。

**用户决定（12-03）**：「系统支持多时区，但是目前先解决台湾的问题」。
- 按市场 / 按记录的时区（D1、D2）**保留**，系统继续支持多时区；`shop.business-zone` 是部署的默认业务时区（台湾 +08:00），用在没有市场或记录时区可依的地方。
- 台湾问题的落点：`BizDates` 认不出的市场（含空）原来落到 UTC，台湾的单会少算一天，改为按 `shop.business-zone`；TW / CN / AE 仍按各自时区。测试 `BizDatesTest`。
- D3 `OpsKitReconcileJob` 写死 Asia/Taipei，与台湾一致，暂不动。

原待决事项（已按上面处理）：
- D1 `BizDates` 按市场分时区（CN / TW / AE）。是统一成 `shop.business-zone`，还是保留按市场？若保留，阿联酋 +4 会与统一设置不一致。
- D2 按记录存的时区（`sys_market`、预约排班、预约单、门店目录）。保留按记录还是一律改用统一设置？
- D3 `OpsKitReconcileJob` 写死 Asia/Taipei。按 P2 改成统一设置？

### §4.1 执行结果（12-03）

**P1 已改**：`shop.numbering.business-zone`（`CoreDocumentNumberConfiguration`、`PayDocumentNumberConfiguration`）、`shop.settle.zone`（`SettleBatchServiceImpl`、`SettleBatchJob`，配错时的回落也改为业务时区）默认值 → `${shop.business-zone:+08:00}`；
`shop.job.food-report-daily.zone`（`FoodReportDailyJob` 的 cron 时区）默认 → `${shop.business-timezone:GMT+08:00}`。
`shop.inventory.report-source-zone`、`shop.food.local-stock.report-source-zone` 是必填无默认的开关键，留给进销存 / 餐饮会话（P4）。

**P2 已改**（业务日 / 活动时段 / 业务日期展示）：`ActivityPricingServiceImpl`、`ActivityServiceImpl`、`SaleGatePortImpl`、`GroupRulePortImpl`、`MarketingSummaryServiceImpl`、`PeriodPortImpl`、`UserInboxPortImpl`、`MybatisPostingStore`（过期截止日）、`PointsJobServicesImpl`、`PointsReconServiceImpl`、`PointsAttentionServiceImpl`、`PointsInspectionServiceImpl`（对账日）。

P2 **没改**的写死 Asia/Shanghai，分两类：
- 「库里 DATETIME ↔ 时间戳」按 +8 解读：`PlatformActivityServiceImpl`、`PointsAdjustmentServiceImpl`、`PointsInspectionServiceImpl` 第 399 行、`PointsTreasuryServiceImpl`、`AcceptanceAvailabilityProjection`、`MybatisPointsOperationsStore`。这是列的存储语义问题，不是业务日；在 UTC 容器上它们与 `LocalDateTime.now()` 写入的值差 8 小时，**是独立的隐患**，另行处理；
- 写进数据的时区字符串（属 D2）：`BrandCouponServiceImpl`、`BrandOrderMarketingServiceImpl`、`BrandMarketingApplicationServiceImpl`、`StoredValueStoreIssuerServiceImpl`、`StoredValueIssuers`、`PlatformConfigServiceImpl` 的默认市场、`OrderPrintFactRecorder` 打印载荷。

**P3 已改**：
- 业务「今天」：附录 B 中除 inventory-domain 两处、`job-core JobRunner`（这两个模块不依赖 shop-base，属 P4）外全部；
- 同一文件里业务日与库里 DATETIME 的换算一并改成 `dayStartLocal` / `dateOfLocal`（`MerchantOrderServiceImpl` 报表、`TradeStatsPortImpl`、`OfflineSaleService` 等），否则只改「今天」会两头错；
- `systemDefault()` 里属于业务日期的：`AiMetricsServiceImpl`、`OpsSettleStatsAppServiceImpl`、`AiDataEndpoint`、`SettleServiceImpl`（日界）、`MessageServiceImpl`（按日筛）、`ReconServiceImpl`、`PayoutReconAxis`、`MerchantOrderServiceImpl`（退款归日）、`OrderNoGenerator`（单号里的 yyMMddHH）、`OpenHours`（是否营业中）、`WxSubscribeGateway`（订阅消息里的日期）。
- 其余 `systemDefault()` 都是「DATETIME ↔ 时间戳」换算，保持不动。

**仍待处理**：
- `shop-report` 汇总按日分桶的口径（本次只改了读取侧的「今天」）；
- ~~`JobRegistry` 的 cron 按 JVM 时区算下次触发~~：2026-12-23 已改，与 `JobRunner` 一起按 `shop.business-zone` 算；`YtoTraceProvider` 按 JVM 时区解读圆通时间（外部协议，应固定 +8）；
- P4：inventory-domain、餐饮插件。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `BusinessCalendarTest#acceptsFixedOffsets`、`#rejectsRegionNamesAndGarbage`、`#beanDefaultsToUtcPlus8AndReadsTheProperty` | 通过 |
| AC2 | `BusinessCalendarTest#todayFollowsTheBusinessZoneNotTheJvmZone`、`#dayBoundsAreHalfOpenInUtc` | 通过 |

| AC1/AC2（启动装配） | `BusinessCalendarTest#startupDefaultsToUtcPlus8AndReadsTheProperty`、`#jvmLocalColumnsAreComparedAtTheBusinessMidnight` | 通过 |
| AC4（收敛不回归） | 改动类的相关测试 49 个类（shop-base / shop-core / shop-merchant / shop-notify / pay-domain / shop-app），含 `StockSyncWritebackTest`、`AiDataEndpointTest`、`ReportVsLiveConsistencyTest`、`MapperSmokeTest`、`ArchitectureTest` | 全部通过 |

```
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.common.time.BusinessCalendarTest
Tests run: 11, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.scenario.AiDataEndpointTest
Tests run: 18, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.scenario.StockSyncWritebackTest
```

测试机时区是 Asia/Dubai（+04），与业务时区 +08 不同，正好覆盖「JVM 时区 ≠ 业务时区」。
`AiDataEndpointTest#refundsTrendAndCompare` 原来按 JVM 时区算查询区间，默认二者相同；改为按业务日历取区间（测试随实现更新，不是放宽断言）。

## 附录 A · 写死 Asia/Shanghai（32 个，除去 2 个外部协议）
- pay-domain：`funds/BizDates`、`impl/SettleBatchServiceImpl`、`numbering/PayDocumentNumberConfiguration`、`points/admin/impl/{PointsAdjustment,PointsInspection,PointsTreasury}ServiceImpl`、`points/event/impl/PointsAttentionServiceImpl`、`points/job/impl/PointsJobServicesImpl`、`points/recon/impl/PointsReconServiceImpl`、`points/store/impl/{AcceptanceAvailabilityProjection,MybatisPointsOperationsStore,MybatisPostingStore}`、`storedvalue/issuer/impl/StoredValueStoreIssuerServiceImpl`
- shop-base：`spi/storedvalue/StoredValueIssuers`
- shop-core：`message/port/UserInboxPortImpl`、`numbering/core/CoreDocumentNumberConfiguration`、`platform/impl/PlatformConfigServiceImpl`、`promotion/port/{GroupRule,Period,SaleGate}PortImpl`、`promotion/service/impl/{ActivityPricing,Activity,BrandCoupon,MarketingSummary,PlatformActivity}ServiceImpl`、`trade/order/printing/OrderPrintFactRecorder`
- shop-gateway：`merchantbridge/impl/BrandMarketingApplicationServiceImpl`、`paybridge/SettleBatchJob`、`promotion/impl/BrandOrderMarketingServiceImpl`、`reportbridge/job/FoodReportDailyJob`
- 外部协议（不动）：`pay-channel AlipayProtocol`、`logistics-channel Kuaidi100TraceProvider`

## 附录 B · 无参 `LocalDate.now()`（24 个）
- inventory-domain：`job/InvDailySnapshotJob`、`service/impl/OfflineSaleDocServiceImpl`
- job-core：`engine/JobRunner`
- pay-domain：`impl/SettleBatchServiceImpl`、`service/recon/{PayoutReconAxis,SplitReconAxis}`
- shop-base：`common/BizKey`
- shop-core：`community/support/MapBreaker`、`message/impl/MessageServiceImpl`、`message/notify/impl/NotifyChannelServiceImpl`、`message/nudge/impl/MerchantNudgeServiceImpl`、`platform/impl/DashboardServiceImpl`、`trade/port/TradeStatsPortImpl`、`trade/service/impl/{IndustryOrder,MerchantOrder,Order,PlatformOrder}ServiceImpl`
- shop-gateway：`invbridge/{OfflineSaleService,StockSyncSweepJob}`、`payclient/impl/BizSettleAppServiceImpl`、`reportbridge/{DailyReportService,ReportDailyRollupJob}`
- shop-merchant：`merchant/chain/impl/ChainPeerServiceImpl`、`merchant/port/MerchantPortImpl`

`ZoneId.systemDefault()` / `TimeZone.getDefault()` 的 58 个文件在 P3 逐个分辨（shop-core 29、pay-domain 6、shop-merchant 4、shop-gateway 4，其余 15 个分散在各模块）。
