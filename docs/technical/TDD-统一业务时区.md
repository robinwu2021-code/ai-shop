# TDD-统一业务时区

状态：§2 组件已实现；§4 收敛计划待用户确认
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
| 新增 | `backend/shop-base/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | 自动配置登记 |
| 新增 | `backend/shop-base/src/test/java/ai/neargo/shop/common/time/BusinessCalendarTest.java` | 测试 |

### 2.2 关键接口
```java
BusinessCalendar cal;               // 注入
cal.zone();                         // ZoneOffset
cal.today();                        // 业务今天
cal.dateOf(Instant) / cal.dateOfUtc(LocalDateTime utc)   // 某时刻属于哪个业务日
cal.startOf(LocalDate) -> Instant;  // 业务日开始时刻
cal.startUtc(d) / cal.endUtc(d)     // 按日查库：[startUtc(d), endUtc(d))，与库里的 UTC 列直接比较
BusinessCalendar.of("+08:00", clock) // 测试或非 Spring 场景
```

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

**需要用户决定**：
- D1 `BizDates` 按市场分时区（CN / TW / AE）。是统一成 `shop.business-zone`，还是保留按市场？若保留，阿联酋 +4 会与统一设置不一致。
- D2 按记录存的时区（`sys_market`、预约排班、预约单、门店目录）。保留按记录还是一律改用统一设置？
- D3 `OpsKitReconcileJob` 写死 Asia/Taipei。按 P2 改成统一设置？

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `BusinessCalendarTest#acceptsFixedOffsets`、`#rejectsRegionNamesAndGarbage`、`#beanDefaultsToUtcPlus8AndReadsTheProperty` | 通过 |
| AC2 | `BusinessCalendarTest#todayFollowsTheBusinessZoneNotTheJvmZone`、`#dayBoundsAreHalfOpenInUtc` | 通过 |

```
Tests run: 12, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.common.time.BusinessCalendarTest
```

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
