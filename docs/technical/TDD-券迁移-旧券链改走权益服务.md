# TDD-券迁移：旧券链改走权益服务

状态：草稿（待用户确认 §2.0 的五个决定）
档位：2 · 依据：[ADR-038 活动归核心、权益归支付](./ADR/ADR-038-活动归核心权益归支付.md)、[TDD-活动卡券储值-模块化系统设计](./TDD-活动卡券储值-模块化系统设计.md)、[会员营销库字段设计 ent_*](./design/数据库设计/字段/07-会员营销库.md)、用户 2026-12-04「旧的直接清理」「基于设计的原则，不做临时方案」
创建：2026-12-04 · 最后更新：2026-12-04

## 背景

81（v2，主库 `n_base`、会员营销库 .61 `n_member`）上 `GET /biz/coupons` 回 10500：`Table 'n_base.pmt_coupon' doesn't exist`。原因不是句柄挂错：

- **券功能的代码还在读写旧券链。** 商家券用 `pmt_coupon`、`pmt_coupon_version`、`pmt_coupon_scope`、`pmt_coupon_issue`、`pmt_user_coupon`、`pmt_apply`（券行），运营端平台券用更早的 `mkt_coupon`、`mkt_user_coupon`、`mkt_coupon_issue`，都在主库。
- **新设计里这些表都不存在。** 81 的 `n_base`、`n_trade_full` 没有任何 `pmt_%`、`ent_%` 表（12-04 商品订单域只读核对）。设计把它们并入 `ent_template`、`ent_issue_batch`、`ent_grant`、`ent_instance`、`ent_ledger`、`ent_use_intent`、`ent_usage`、`ent_use_reversal`（`db-split-manifest.csv`）。这些表在 .61 `n_member` 已建好，全部 0 行。
- **ent_* 归支付服务。** ADR-038 定「pay 持有券、兑换券、次卡、储值的模板、实例、余次、发放与使用账」。支付实现自 2026-12-03 起在独立服务 near-pay（`backend/pay/pom.xml`），本仓库只剩契约 `pay-api` 与 HTTP 客户端 `shop-gateway/.../payclient`（`NearPayClients` → `PayInternalApi`，Nacos 服务名 `PAY`）。ent_* 由 pay 自己的数据源接管，不走本仓库的会员营销句柄（[层间对齐复核](./design/数据库设计/会员营销层间对齐复核-2026-12-03.md) 第 30 行）。

所以「券迁移」= **券功能改为经 near-pay 的权益接口实现，删掉旧券链与它的兼容、迁移层**。本仓库不新增 ent_* 的实体或 Mapper。

**没有旧数据要搬。** 81 上旧表不存在、ent_* 为 0 行；其他联调库里的旧券数据按用户「旧的直接清理」处理，不迁移（见 §2.0 决定 5）。这让现有那套「旧券 → pay 迁移计划、冻结水位、来源提交、兼容投影」整套失去用途，一并删除。

## §0 对账一 · 需求 → 设计

没有单独的券 PRD；验收标准按现行端点行为补写（模板见 dev-standards 附录）。

| AC | 验收（Given / When / Then） | 落点 |
|---|---|---|
| AC1 | Given 81 这类只有新库的环境，When 商家打开「我的券」`GET /biz/coupons`，Then 返回该商家的券模板列表（空列表也算成功），不再 10500 | `BizCouponController` → 新 `MerchantCouponAppService`（经 `EntitlementManagementAppService.list`） |
| AC2 | Given 商家新建或编辑一张满减券并发布，When 读详情，Then 面额、门槛、有效期、适用范围、每人限领、发行量与提交一致 | `POST /biz/coupons` → `create`/`draft`/`publish`/`policy` |
| AC3 | Given 一张已发布的券，When 商家改状态（暂停发放 / 停用），Then 列表状态变化，已领的券不受影响 | `PUT /biz/coupons/{no}/status` → `EntitlementManagementAppService.status` |
| AC4 | Given 商家选人群定向发券，When 发放完成，Then 发放记录 `GET /biz/coupon-issues` 显示计划数、已发数、跳过数与原因 | `POST /biz/coupons/{no}/issue` → `EntitlementBatchAppService.create` |
| AC5 | Given C 端用户在领券中心，When 领取一张可领的券，Then 「我的券」出现这张券；超过每人限领时第二次领取被拒 | `GET /mp/coupon`、`POST /mp/coupon/{no}/receive`、`GET /mp/coupon/mine` → `EntitlementGrantPort`（来源 CLAIM）+ `EntitlementQueryPort.mine` |
| AC6 | Given 用户持有满足门槛的券，When 下单选券，Then 订单抵扣额等于券面额（或折扣封顶），券状态变为已用；取消订单后券恢复可用 | `OrderServiceImpl` 计价与下单 → `EntitlementUsePort.quote/prepare/commit`，取消 → `release`/`reverse` |
| AC7 | Given 已用券的订单整单售后退款，When 退款完成，Then 券按规则回补（`ent_use_reversal`），不重复回补 | `AfterSaleServiceImpl`、`RefundObligationServiceImpl` → `EntitlementUsePort.reverse` |
| AC8 | Given 到店兑换券，When 店员扫码核销，Then 核销成功一次，重复扫码被拒 | `/biz/coupon-redeem` → `EntitlementCodeAppService.resolve` + `EntitlementUsePort` |
| AC9 | Given 运营端平台券，When 新建、预算、状态、定向发放、归档，Then 与商家券同一条权益链路（出资方 PLATFORM） | `/ops/coupons*` → 同上，`CatalogScope` 为平台 |
| AC10 | Given 裂变活动引用一张券模板，When 被邀请的新用户注册，Then 双方按份数得券（`ent_grant` 来源 ACTIVITY） | `FissionInviteServiceImpl.grantReward` → `EntitlementGrantPort` |
| AC11 | Given 迁移完成，When 扫描代码，Then 旧券链表名、旧券服务与兼容迁移层在主代码里零引用，相关棘轮清单行已删 | `DesignTableNameTest`、`known-*` 清单 |

**孤立项**
- 没落点的 AC：无。
- 挂不上 AC 的设计：§2 P5「旧表下线脚本」只服务清理，挂在 AC11 名下。

## §1 现状与影响面

完整盘点见本节末「盘点依据」。要点：

**旧券链（全在主库，`BaseMapper`，主库事务）**
- 商家券：`promotion/service/impl/PmtCouponServiceImpl`（模板、领取、发放），`CouponAllocServiceImpl`（下单占用、释放），`CouponRedeemServiceImpl`（到店核销），`PmtCouponVersionPublisher`、`IssuedCouponRules`；Mapper 在 `promotion/mapper/PromotionMappers`（`CouponMapper`、`CouponVersionMapper`、`CouponScopeMapper`、`UserCouponMapper`、`CouponIssueMapper`、`ApplyMapper`）。
- 平台券：`marketing/coupon/impl/CouponServiceImpl`、`marketing/port/CouponPortImpl`、`CouponMappers`，启动时 `CouponIntegrityChecker` 读 `mkt_coupon`。
- 实际注入的是 `shop-gateway/paybridge` 里的 `@Primary` 兼容层：`LegacyCouponCompatibilityServiceImpl`、`MktCouponCompatibilityServiceImpl`、`LegacyCouponArchiveCompatibilityServiceImpl`、`portal/port/CouponPortRouter`。它们先读旧表，再按迁移决定把已切到 pay 的模板投影成新视图。
- 写围栏：每次旧券写入先调 `LegacyCouponSourceFenceServiceImpl.requireWritable`（MANDATORY，主库）。
- 迁移层：`LegacyCouponMigrationCommitCoordinator`、`LegacyCouponMigrationPreflightServiceImpl`（主代码无调用方，只有测试用）、`LegacyCouponFenceMapper`、`LegacyCouponSourceCommitMapper`、`PmtPayCouponProjectionMapper`、`LegacyCouponHistoricalReturnMapper`、`LegacyCouponCheckoutMapper`；表 `pmt_migration_source`、`pmt_migration_decision`、`pmt_migration_return`、`pmt_pay_coupon_projection`、`ord_legacy_coupon_checkout`。
- 四个 outbox 消费者：`LegacyCouponCheckoutDecisionConsumer`、`LegacyCouponHistoricalReturnConsumer`、`LegacyCouponIssueCompletedConsumer`、`LegacyCouponRefundCompletedConsumer`；`EntitlementRecoveryScanServiceImpl`。
- core 给 near-pay 的五个内部端点：`shop-app/.../portal/internal/InternalLegacyCoupon*Endpoint`（路径在 `EntitlementCoreInternal`）。

**订单侧**
- `OrderServiceImpl`：计价 `couponPort.quoteOrdinary/allocate`，最省组合 `heldUsable`，下单 `couponPort.markUsed` + `refundCouponScopes.freeze`，取消 `couponPort.release`；券单另走 `LegacyCouponOrderCreationCoordinatorImpl`（按路由选旧链或 pay）。
- 柜台结账 `CheckoutServiceImpl.quoteOrdinary`、`CheckoutQuoteGuard.lockOrdinary`。
- 售后 `AfterSaleServiceImpl`、`RefundObligationServiceImpl`、`RefundResourceServiceImpl` 调 `release`；`LegacyCouponCheckoutJournalImpl`（交易库）。
- **现状缺陷**：`markUsed` 等写主库，而订单在交易事务里，跨库没有共同事务。迁移后由权益服务的「预占 → 提交 / 释放」两阶段协议承担。

**已有、可直接复用**
- 契约与客户端：`pay-api` 的 `EntitlementManagementService`、`EntitlementDefinition`、`CatalogScope`；`payclient` 的 `EntitlementManagementAppService`、`EntitlementBatchAppService`、`EntitlementCodeAppService`、`EntitlementLifecycleAppService`；SPI 远程实现 `RemoteEntitlementGrantPort`（prepare / commit / abort / query）、`RemoteEntitlementUsePort`（quote / preview / prepare / commit / release / reverse / query）、`RemoteEntitlementQueryPort`（mine / detail / merchantUsage / history / allowances）。
- 新权益端点已在 `shop-gateway`：`BizEntitlementTemplateController`、`BizEntitlementIssueController`、`BizEntitlementUseController`、`BizEntitlementQueryController`、`MpEntitlementController`、`OpsEntitlement*Controller`；三端除 `/mp/entitlement-service-orders` 外都没有调用。

**会被改到的已在跑的功能**：b-app 我的券、编辑券、发券、发放记录、核销；c-app 领券中心、我的券、下单选券、门店券条；ops-web 营销页券列表、预算、发放、归档，会员页券列表；下单、柜台结账、取消、售后；裂变奖励；旧活动 `mkt_campaign` 的 COUPON 类型（`CampaignServiceImpl.syncCoupon` 写 `mkt_coupon`）；会员人群「谁用过这张券」（`AudienceRefPortImpl`）；门店换绑的历史表清单（`StoreRelinkHostFactsPortImpl`）；营销概览 `MarketingSummaryServiceImpl` 的券计数。

**明确不受影响**：储值（不引用旧券表）；品牌券来源表 `pmt_brand_coupon_source/_command`；活动规则与版本（`pmt_activity*`）；美业插件只透传 `couponNo`。

**不在本 TDD**：`pmt_apply` 的活动行（`promo_type = ACTIVITY`，活动计价、名额、效果统计在用）。设计把它并入 `ent_usage`，但活动归 core、`ent_usage` 归 pay，这条边界要另议（§2.0 决定 4）；81 上 `pmt_apply` 也不存在，属 C4。

**盘点依据**：12-04 只读盘点（文件与行号见本会话记录），覆盖旧表逐表读写点、端点与前端调用方、订单集成、pay 客户端、依赖功能、测试与棘轮清单。

## §2 方案

### §2.0 需用户确认的五个决定

| # | 决定 | 建议 | 理由 |
|---|---|---|---|
| 1 | 券经 near-pay 实现，本仓库不建 ent_* 持久层 | ✅ 采用 | ADR-038 与层间复核已定；客户端与端点现成 |
| 2 | **对外端点不变**：`/biz/coupons*`、`/mp/coupon*`、`/mp/my-coupons`、`/ops/coupons*` 路径与响应结构保留，后端换实现 | ✅ 采用 | 三端零改动或小改；新 `/biz/entitlement-templates*` 端点保留不动，日后统一入口再议 |
| 3 | 平台券（`mkt_coupon`）、旧活动 COUPON 类型、裂变奖励一并迁 | ✅ 采用 | 只迁商家券的话，平台券和裂变在新环境照样报表不存在 |
| 4 | `pmt_apply` 活动行不在本 TDD | ✅ 采用 | 活动与权益的使用记录归属要另定，混进来会拖住券迁移 |
| 5 | 不迁旧数据；旧券链表在各环境写下线脚本删除（只写不执行，逐环境审批） | ✅ 采用 | 用户「旧的直接清理」；81 本无旧表；.61 等联调库数据丢弃 |

另需环境确认（商品订单域）：**81 的 near-pay 是否已部署、可达，其数据源是否指向 .61 `n_member`**。不可达时券功能会回「依赖不可用」，而不是 10500；这是部署项，不改本方案。

### 契约变更

- **端点**：路径与响应结构不变（决定 2）。行为变化：
  - 券号即权益模板号 `template_no`；领到的券号即 `instance_no`。
  - 状态取值映射：旧 `ACTIVE/PAUSED/ENDED` ↔ 模板 `ACTIVE` + `issue_paused` / `DISABLED`；C 端券 `UNUSED/USED/EXPIRED` ↔ 实例 `ACTIVE/EXHAUSTED/EXPIRED`。映射写在适配层，一处。
  - 删除 core 给 near-pay 的五个旧券内部端点（`/internal/core/entitlement/legacy-*`）—— 需 near-pay 同步删除调用方，否则它那边的旧券迁移任务会报错（§4）。
- **库表**：本仓库主库不新增表。旧表下线由脚本完成（P5），Flyway 另加一支 `V7xx__retire_legacy_coupon_tables.sql`（主库、测试库），与拼团旧表 `V733` 同一做法。
- **权限码**：沿用现有 `biz` 券权限与 ops 营销权限，不新增。
- **i18n**：无新增文案；如「依赖不可用」提示已有词条则复用。
- **配置项**：无新增；依赖现有 `shop.nacos.services.PAY` / `shop.services.targets.PAY`。

### 模块设计（分五期，每期独立可测、可提交）

| 期 | 动作 | 路径 | 说明 |
|---|---|---|---|
| P1 商家券 | 新增 | `shop-gateway/.../portal/biz/coupon/MerchantCouponAppService`（含状态映射 `CouponEntitlementMapping`） | 旧 `CouponVO`、保存命令 ↔ `EntitlementDefinition` / `ManagedTemplateView` / `PolicyView`；`CatalogScope` = 商家主体 |
| | 修改 | `BizCouponController` | 注入新服务；列表、详情、保存、状态、发放、发放记录 |
| P2 C 端 | 新增 | `shop-gateway/.../portal/mp/coupon/ConsumerCouponAppService` | 领券中心 = 已发布且允许 CENTER 的模板；领取 = `EntitlementGrantPort.prepare → commit`（来源 CLAIM，幂等键 = 用户 + 模板版本 + 请求号）；我的券 = `EntitlementQueryPort.mine` |
| | 修改 | `MpCouponCenterController`、`MpMyCouponController` | 换实现 |
| P3 下单与核销 | 新增 | `shop-gateway/.../portal/port/EntitlementCouponPort`（实现 `CouponPort`，替换 `CouponPortRouter`） | `quote → prepare（预占）`，下单成功 `commit`，取消 `release`，售后 `reverse`；最省组合用 `quote` 批量试算 |
| | 修改 | `OrderServiceImpl`、`CheckoutServiceImpl`、`CheckoutQuoteGuard`、`AfterSaleServiceImpl`、`RefundObligationServiceImpl`、`RefundResourceServiceImpl` | 去掉 `LegacyCouponOrderCreationCoordinator` 分支与 `legacyCheckoutJournal`；预占号存订单（现有 `coupon_no` 旁加 `entitlement_operation_no` 或复用订单券字段，P3 开工前对 `ord_*` 设计定） |
| | 修改 | `BizCouponController` 核销两端点 | `EntitlementCodeAppService.resolve` + `EntitlementUsePort` |
| P4 平台券与发券方 | 修改 | `OpsMarketingController`、`OpsPromotionController`、`OpsGrowth` 相关 | 平台券走 P1 同一服务，`CatalogScope` = 平台 |
| | 修改 | `FissionServiceImpl`、`FissionInviteServiceImpl`、`InvitationDocumentNumberReservationAdvisor` | 校验与展示读权益模板；发奖 `EntitlementGrantPort`（来源 ACTIVITY，`source_no` = 邀请行）；`pmt_activity.benefit_ref` 改存模板号 |
| | 修改 | `CampaignServiceImpl` | 旧活动 COUPON 类型：`syncCoupon` 改为建权益模板，或该类型下线（P4 开工前问用户） |
| | 修改 | `AudienceRefPortImpl`、`MarketingSummaryServiceImpl`、`StoreRelinkHostFactsPortImpl` | 改读 `EntitlementQueryPort` / `EntitlementMarketingFactsPort`；历史表清单去掉旧券表 |
| P5 清理 | 删除 | `promotion` 旧券：`PmtCouponServiceImpl`、`CouponAllocServiceImpl`、`CouponRedeemServiceImpl`、`PmtCouponVersionPublisher`、`IssuedCouponRules`、实体 `PmtCoupon*`、`PmtUserCoupon`、`PromotionMappers` 中五个券 Mapper；`marketing/coupon` 整包（含 `CouponIntegrityChecker`）、`CouponPortImpl` | |
| | 删除 | `shop-gateway/paybridge` 旧券兼容与迁移层：`LegacyCoupon*`、`MktCouponCompatibilityServiceImpl`、`CouponPortRouter`、四个 outbox 消费者、`EntitlementRecoveryScanServiceImpl` 中旧券部分；`LegacyCouponFenceMapper` 等五个 Mapper；`core/promotion/migration` | 写围栏随之消失 |
| | 删除 | `shop-app/.../portal/internal/InternalLegacyCoupon*Endpoint`、`EntitlementCoreInternal` 旧券路径 | 与 near-pay 协调 |
| | 删除 | `payclient` 中 `LegacyCouponTemplateAppService`、`LegacyCouponIssueAppService`、`EntitlementMigrationAppService`、`RemoteLegacyCouponUsePort`、`RemoteLegacyCouponHistoricalReturnPort` 及 `pay-api/migration` | 只服务旧券迁移 |
| | 新增 | Flyway `V7xx__retire_legacy_coupon_tables.sql`；`deploy/ume/v2-166-release/NN-legacy-coupon-retire.sql` | 删 `pmt_coupon`、`pmt_coupon_version`、`pmt_coupon_scope`、`pmt_coupon_issue`、`pmt_user_coupon`、`mkt_coupon`、`mkt_user_coupon`、`mkt_coupon_issue`、`pmt_migration_*`、`pmt_pay_coupon_projection`；交易库 `ord_legacy_coupon_checkout`。`pmt_apply` 不删（决定 4）。脚本先核对行数，只写不执行 |
| | 修改 | `DataScopeRegistration`、`known-legacy-table-names.txt`、`known-unregistered-value-domains.txt`、`known-common-table-access.txt`、`known-trade-prepare-failures.txt`、`known-sql-dialect.txt`、`known-plural-paths.txt` | 删对应行（棘轮只准变短） |
| 各期 | 修改 | 测试（§5） | 旧券链测试改写为经桩的权益端口；迁移、围栏、兼容层测试随代码删除 |

### 关键接口

```java
// P1/P4：商家与平台券共用，scope 区分主体
interface CouponTemplateFacade {
    List<CouponVO> list(CatalogScope scope, boolean includeEnded);
    CouponVO detail(CatalogScope scope, String templateNo);
    CouponVO save(CatalogScope scope, CouponSaveCommand cmd, String operatorNo);   // create|draft → policy → publish
    CouponVO setStatus(CatalogScope scope, String templateNo, String status, String operatorNo);
    IssueVO issue(CatalogScope scope, String templateNo, IssueCommand cmd, String operatorNo); // EntitlementBatchAppService
}

// P3：订单侧只依赖现有 CouponPort 的语义，实现换成 EntitlementCouponPort
//   quoteOrdinary/allocate → EntitlementUsePort.quote
//   lockOrdinary            → EntitlementUsePort.prepare（HELD，过期由 pay 回收）
//   markUsed                → EntitlementUsePort.commit（订单号作 source_decision_no）
//   release                 → EntitlementUsePort.release（未提交）或 reverse（已提交）
```

幂等：所有写都带业务键（订单号、领取请求号、发放批次号、邀请行号）作 `key`；pay 侧按 `ent_use_intent` 三个来源唯一键与 `ent_grant` 「来源类型 + 来源单号 + 模板版本」唯一键去重。

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A. 券经 near-pay 权益接口（本方案） | 符合 ADR-038 与库设计；跨库一致性由两阶段协议承担；旧链与迁移层全删 | 依赖 near-pay 可用；订单链路改动大 | ✅ 采用 |
| B. 本仓库在会员营销句柄上直接读写 ent_* | 不依赖远程服务 | 与 ADR-038「权益归支付」冲突；pay 与 core 双写同一批表 | ❌ |
| C. 新环境主库补建旧券表 | 改动最小 | 临时方案，违反「基于设计、不做临时方案」；`n_base` 带回旧表 | ❌ 用户已否 |

不可逆部分（删迁移层、删旧表）沿用 ADR-038，不另开 ADR；若决定 2（保留旧端点）被否，改为前端切新端点，再补一份 ADR。

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| near-pay 在某环境不可达 | 券相关端点全部「依赖不可用」，下单选券失败 | 环境确认项；下单不选券的路径不依赖 pay（P3 保证无券订单不调用权益端口） |
| near-pay 侧仍有旧券迁移任务调用 core 内部端点 | P5 删端点后 pay 报错 | P5 前与 near-pay 维护方确认并同步删除；P5 单独提交 |
| 订单预占后下单失败未释放 | 券被占住 | 预占带 `expires_at`，pay 回收；下单失败路径显式 `release` |
| 状态映射不一致（旧三态 ↔ 新状态 + `issue_paused`） | 前端显示错 | 映射集中在 `CouponEntitlementMapping`，单测覆盖每个取值 |
| 旧券表在联调库仍有数据被删 | 联调数据丢失 | 决定 5 已确认丢弃；下线脚本先输出行数，逐环境审批，执行前备份 |
| 改动面大、跨多期 | 中途环境处于半迁移 | 每期结束时对外端点完整可用；P5 前旧代码不删 |

## §5 对账三 · 实现 → 需求（测试）

实现时填「跑过」与「消融」两列。权益端口在测试里用桩（`EntitlementPortStub`，内存记录 grant / use / instance 状态），另各留一条契约测试对 `PayInternalApi` 的请求体做断言。

| AC | 测试方法（计划） | 跑过 | 消融验证 |
|---|---|---|---|
| AC1 | `MerchantCouponFlowTest#listWorksWithoutLegacyTables` | | |
| AC2 | `MerchantCouponFlowTest#savePublishesDefinitionAndPolicy` | | |
| AC3 | `MerchantCouponFlowTest#statusPausesIssuingOnly` | | |
| AC4 | `MerchantCouponFlowTest#targetedIssueReportsSkips` | | |
| AC5 | `ConsumerCouponFlowTest#claimAppearsInMineAndRespectsPerUserLimit` | | |
| AC6 | `CouponOrderFlowTest#holdCommitOnPlaceAndReleaseOnCancel` | | |
| AC7 | `CouponOrderFlowTest#afterSaleReversesOnce` | | |
| AC8 | `StoreCodeRedeemTest#redeemOnceRejectsReplay`（改写） | | |
| AC9 | `PlatformCouponFlowTest#opsCouponUsesPlatformScope` | | |
| AC10 | `OpsGrowthFlowTest#fissionLedgerIsActuallyWritten`（改为断言 grant 来源 ACTIVITY） | | |
| AC11 | `DesignTableNameTest`、`SchemaDriftTest`、`MapperSmokeTest` | | |

## §6 对账二 · 设计 → 实现（实现完再填）

（每期提交后贴 `git show --stat`，与 §2 模块设计逐行比。）

### 偏差说明

（实现时填。）

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-04 | 草稿：起因 81 `/biz/coupons` 10500；用户选「做券迁移」，不在新库补旧表 |
