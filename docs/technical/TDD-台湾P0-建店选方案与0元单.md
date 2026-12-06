# TDD · 台湾 P0 M1：建店选方案与 0 元方案单（S1a–S1d）

状态：已实现（2026-12-06） · 档位：2（新增响应字段、请求字段、错误码 `PLAN_ALREADY_CONFIRMED`、配置项 `shop.capabilities.*` / `shop.job.mall-recovery.*`、迁移 V740）

依据（pocket 仓库 `docs/`）：P0 开发文档 §3 S1a–S1d、§6.2、§7、§11、§13；P0 技术方案 v3 §3.1、§3.2、§7；P0 接口契约 v4 K1、K5、三轴映射。

## §0 需求与落点

台湾新店建好后先进入「待选方案」，商家下一张方案单（含 0 元一年基础方案 `PLAN_BASE_0_1Y_TW`，tier BASE、价 0、periodDays 365）后门店开通。方案确认 = 门店 ACTIVE；方案到期订阅回落 FREE，门店保持 ACTIVE。不新增确认表、闸门或补数。

| AC | 落点 |
| --- | --- |
| S1a 门店上下文给出方案状态：SETUP 店无在途单 → `PLAN_REQUIRED`；有未过期未付单 → `PENDING_PAYMENT`；ACTIVE → `ACTIVE`，带 `planConfirmed/tier/periodEnd`；另给 `capabilities` | `FoundationQueryService.planState`、`JdbcPendingPlanPayments`、`HostStoreContext.Capabilities`、`BizFoundationController` |
| S1a（T18）能力位开时新店建好即进 `PENDING_OPEN`+`PENDING` | `StoreOpeningServiceImpl.open` → `StoreOperationalReviewService.submitCreated` |
| S1b 0 元单内部结算并走原付费开通链 | `CommerceBuyerMallHttpController.settleZero`（`startPayment(INTERNAL, ZERO)` → `refresh`）→ `CommerceFulfillmentService.paidPlan` → `PaidStoreActivationPort.activate` → `activatePaid` |
| S1b 已开通门店再下 0 元方案单被拒 | `DefaultMallFacade.requireReady` 抛 `PLAN_ALREADY_CONFIRMED`（HTTP 409） |
| S1b K5：报价 `paymentRequired`/`periodDays`；下单 `requestNo` 幂等并返回单一 `status`；`GET /orders?orderNo=` 轮询 | `CommerceBuyerMallHttpController`、`MallOrderStatusMapper` |
| S1c SETUP 店只可买全 PLAN 组件的 SKU，线上线下一致 | `ShopMallCheckoutReadiness.open` |
| S1d 请求内开通失败由恢复调度补做 | `MallRecoveryScheduler`（commerce-core）+ `ShopMallRecoveryJob`（ShedLock、游标表 V740） |

## §1 方案

- **T18 预检**：所有建店路径（`StoreAdminServiceImpl.create`、`SelfOperatedServiceImpl`、`MerchantPortImpl.ensureDefaultStore`、`HostStoreCreationAuthority`）都写 `ACTIVE`、`operational_review=NULL`；`activatePaid` 只命中 `PENDING_OPEN`+`PENDING`。用户 2026-12-06 拍板「建店后调 submit」：`shop.capabilities.plan-confirmation=true` 且门店 `commerce_model=STORE_V1` 时，`/biz/merchant/store-openings` 建店后调用 `submitCreated`（跳过数据范围校验，同一把锁与审计；若 OpsKit `shop.store_opening` 审批已启用，同样会送审）。
- **单一状态**（`MallOrderStatusMapper`）：PAID∧COMPLETED→COMPLETED；PAID∧(PENDING|PROCESSING|PARTIAL)→FULFILLING；UNPAID|PAYING|PAYMENT_UNKNOWN|CANCEL_PENDING→PENDING_PAYMENT；PAID∧FAILED→FAILED；CLOSED→CLOSED；其余抛 `INVALID_ORDER_STATE`。
- **锁与游标**：仓库已有 ShedLock（`LockingTaskExecutor`，表 `shedlock`），commerce 无锁、无调度状态表 → 宿主 `ShopMallRecoveryJob` 以锁名 `mall-recovery` 包住 `MallRecoveryScheduler.tick()`，游标落 `mall_recovery_cursor`（V740）。每批 ≤500，扫到底游标回 0；门面在事务外调用。

## §2 实施计划（已完成）

1. commerce-api：`FoundationQueryFacade.Subscription` 增 `status/planConfirmed/tier/periodEnd`（10 参兼容构造保留）。
2. commerce-core：`PendingPlanPayments`、`FoundationQueryService.planState`、`MallOrderStatusMapper`、`DefaultMallFacade` 已开通拒单、`MallRecoveryScheduler`。
3. commerce-persistence：`JdbcPendingPlanPayments`。
4. starter：`CommerceBuyerMallHttpController`（报价字段、`requestNo`、0 元结算、K5 视图）、装配注入。
5. 宿主：`HostStoreContext.Capabilities`、`ShopMallCheckoutReadiness.open`、`ShopMallEnvelope` 409、`ShopMallRecoveryJob`、`StoreOpeningServiceImpl`/`StoreOperationalReviewService.submitCreated`、V740、`application.yml` cron。
6. `docs/api/examples/b-foundation.json` 示例补新字段。

## §5 验证

- commerce 全量（MySQL）：api 14、core 124、persistence 207（4 跳过）、starter 72，全部通过。新增：`ZeroPlanOrderMysqlTest`(4)、`OrderStateTest.mapsAxesToTheStorePlanOrderStatus`、`MallRecoverySchedulerTest`(3)、`BuyerMallPlanOrderHttpTest`(4)。
- shop-app（MySQL）：`MallSetupStoreReadinessTest`(3)、`ShopMallRecoveryJobTest`(3)、`StoreOpeningContactTest`（新增 `planConfirmationSubmitsTheNewStoreForOpening`）、`MallHostReadinessTest`、`ScheduledJobConventionTest`、`HostStoreContextTest`、`StoreOpeningRecoveryMysqlTest`、`MallHostConfigurationTest`、`MallUntrackedHardwareTest` 通过。

## §6 与 pocket 开发文档 / 契约的差异

1. `MallOrderStatusMapper` 放 commerce-core（starter 控制器直接用），不在 GW。
2. 调度逻辑在 commerce-core，`@Scheduled`、锁、游标在宿主 `ShopMallRecoveryJob`。
3. K5 订单视图只在带 `requestNo` 下单或 `GET ?orderNo=` 时返回；不带时保持原 `OrderView` 形状，兼容老调用方。
4. `periodEnd` 为 epoch 毫秒，不是 `"2027-12-06"` 日期串；金额仍为 `{currency, minor}`，不是 `{amount, scale}`。
5. `canProcure` 仍在顶层，不进 `subscription`。
6. `subscription.status` 只有 `PLAN_REQUIRED / PENDING_PAYMENT / ACTIVE`（STORE_V1 无 GRACE/EXPIRED）。
7. SETUP 店买非方案 SKU 报 `CHECKOUT_UNAVAILABLE`（原因 `STORE_UNAVAILABLE`），不是直接报 `STORE_UNAVAILABLE`。
8. 能力位是全局配置 `shop.capabilities.onboarding-v2 / plan-confirmation`，非按租户/门店。
9. V740 占了开发文档给 S5c 预留的 V740，M2 需顺延编号。
10. 0 元自动结算覆盖经买家控制器下的所有应付为 0 的线上单，不限方案单。
11. 游标表放宿主迁移库（与 shedlock 同库），不在 commerce mall 库。
12. 旧建店入口 `/biz/store/create` 不调 `submitCreated`，只覆盖 `/biz/merchant/store-openings`（quickStart 与分店）。
