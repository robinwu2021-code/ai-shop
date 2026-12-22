# TDD-券迁移：旧券链改到会员营销库 ent_*

状态：实施中（P0～P4 已实现，未上线；P5 已删旧券代码，见 [会员营销第二批](TDD-会员营销通用能力-第二批.md)；
删旧券表、删调 near-pay 的权益端点未做）
档位：2 · 依据：[会员营销库字段设计 ent_*](./design/数据库设计/字段/07-会员营销库.md)、[db-split-manifest](./design/schema/db-split-manifest.csv)、[TDD-会员营销库收敛](./TDD-会员营销库收敛.md)；用户 2026-12-04「旧的直接清理」「基于设计的原则，不做临时方案」「near-pay 不包含券，券目前在会员营销部分」
创建：2026-12-04 · 最后更新：2026-12-17

## 背景

81（v2，主库 `n_base`、会员营销库 .61 `n_member`）上 `GET /biz/coupons` 回 10500：`Table 'n_base.pmt_coupon' doesn't exist`。原因：

- **券功能的代码还在读写旧券链，而且都在主库。** 商家券用 `pmt_coupon`、`pmt_coupon_version`、`pmt_coupon_scope`、`pmt_coupon_issue`、`pmt_user_coupon`、`pmt_apply`（券行）。运营端平台券用更早的 `mkt_coupon`、`mkt_user_coupon`、`mkt_coupon_issue`。
- **新库里没有这些表。** 81 的 `n_base`、`n_trade_full` 没有任何 `pmt_%`、`ent_%` 表（12-04 商品订单域只读核对）。设计把旧券链并入会员营销库的 `ent_template`、`ent_issue_batch`、`ent_grant`、`ent_instance`、`ent_ledger`、`ent_use_intent`、`ent_usage`、`ent_use_reversal`（`db-split-manifest.csv`、`03-表名对照.md`）。.61 `n_member` 里已有 10 张 `ent_` 表，全部 0 行。

**券归会员营销，不归 near-pay**（用户 2026-12-04 更正）。代码里有两样东西指向相反方向，本次一并纠正：

- **ADR-038**「权益归支付」里关于券、兑换券的那部分不再成立，需要加更正说明。次卡、储值等其余权益的归属不在本 TDD 讨论范围。
- **`shop-gateway/payclient` 有一整套呼叫 near-pay 的券客户端**：`LegacyCouponTemplateAppService`、`LegacyCouponIssueAppService`、`EntitlementMigrationAppService`、`RemoteLegacyCouponUsePort`、`RemoteLegacyCouponHistoricalReturnPort`；`paybridge` 有一套「旧券 → pay」迁移、冻结、兼容投影层。near-pay 不含券，这些都没有对端，删除。

**near-pay 现状**（pay-v2 会话 12-04 按 near-pay v2 d9040aac 代码核对，非线上实测）：
- near-pay 的 `pay-domain` 里还留着 entitlement 包，对外暴露 `/internal/pay/entitlement/**`，读写 ent_*。
- 但 near-pay 自己的迁移不建这些表，也没有连 `n_member` 的数据源，运行时只能靠主库里碰巧存在的 ent_* 表；v2 的新支付库里没有这些表。所以这套接口在新环境里没有可用的数据。
- near-pay 不再调用 core 的 `/internal/core/**`，删除 core 的旧券内部端点不影响它。
- 储值（`sv_*`）在 near-pay，由它自己的迁移建表。
- 次卡、付费卡模板在 near-pay 里没有对端。
- near-pay 里的 entitlement 包属于待移出范围，何时删由用户排期，不在本 TDD。

**没有旧数据要搬。** 81 上旧表不存在，ent_* 为 0 行；其他联调库的旧券数据按用户「旧的直接清理」处理，丢弃（§2.0 决定 5）。

所以「券迁移」= **在本仓库按设计实现 ent_* 券链（会员营销句柄），对外端点照旧，删掉旧券链与它的 near-pay 迁移、兼容层**。

## §0 对账一 · 需求 → 设计

没有单独的券 PRD；验收标准按现行端点行为补写。

| AC | 验收（Given / When / Then） | 落点 |
|---|---|---|
| AC1 | Given 81 这类只有新库的环境，When 商家打开「我的券」`GET /biz/coupons`，Then 返回该商家的券模板列表（空列表也算成功），不再 10500 | `BizCouponController` → `CouponTemplateService`（`ent_template`） |
| AC2 | Given 商家新建或编辑一张满减券并发布，When 读详情，Then 面额、门槛、有效期、适用范围、每人限领、发行量与提交一致 | `ent_template` 版本行 + `pmt_activity_scope`（所有者 ENT_TEMPLATE）+ `pmt_quota` |
| AC3 | Given 一张已发布的券，When 商家暂停发放或停用，Then 列表状态变化，已领的券不受影响 | `ent_template.issue_paused` / `status=DISABLED` |
| AC4 | Given 商家选人群定向发券，When 发放完成，Then 发放记录显示计划数、已发数、跳过数与原因 | `CouponIssueService` → `ent_issue_batch` + 逐人 `ent_grant` |
| AC5 | Given C 端用户在领券中心，When 领取一张可领的券，Then 「我的券」出现这张券；超过每人限领时第二次被拒 | `CouponClaimService` → `ent_grant`（来源 CLAIM）+ `ent_instance`；限领 `pmt_quota` |
| AC6 | Given 用户持有满足门槛的券，When 下单选券，Then 抵扣额等于面额（或折扣封顶），券变已用；取消订单后券恢复可用 | `CouponUseService.hold/commit/release` → `ent_use_intent`、`ent_instance`、`ent_ledger`、`ent_usage` |
| AC7 | Given 已用券的订单整单售后退款，When 退款完成，Then 券按规则回补一次，重复回补被拒 | `CouponUseService.reverse` → `ent_use_reversal` |
| AC8 | Given 到店兑换券，When 店员扫码核销，Then 核销一次成功，重复扫码被拒 | `CouponUseService` 到店路径（`redeem_mode=STORE_CODE`） |
| AC9 | Given 运营端平台券，When 新建、预算、状态、定向发放、归档，Then 与商家券同一条链路，出资方 PLATFORM | `/ops/coupons*` → 同上服务，主体 = 平台 |
| AC10 | Given 裂变活动引用一张券模板，When 被邀请的新用户注册，Then 双方按份数得券（`ent_grant` 来源 ACTIVITY） | `FissionInviteServiceImpl.grantReward` → `CouponGrantService` |
| AC11 | Given 迁移完成，When 扫描代码，Then 旧券表名、旧券服务、near-pay 券客户端与迁移兼容层在主代码零引用，棘轮清单相应行已删 | `DesignTableNameTest`、`MemberMapperRoutingTest`、`known-*` |
| AC12 | Given 会员营销模块（会员、活动、券、裂变、归因、触达）的代码，When 架构扫描，Then 没有任何一处调用 near-pay（不依赖 `payclient`、`PayInternalApi`、`Remote*Entitlement*`、`/internal/pay/**`） | 新守卫 `MemberMarketingNoNearPayTest` |

**孤立项**
- 没落点的 AC：无。
- 挂不上 AC 的设计：P5「旧表下线脚本」只服务清理，挂在 AC11 名下。

## §1 现状与影响面

**旧券链（全在主库，`BaseMapper`，主库事务）**
- 商家券：`promotion/service/impl/PmtCouponServiceImpl`（模板、领取、发放），`CouponAllocServiceImpl`（下单占用、释放），`CouponRedeemServiceImpl`（到店核销），`PmtCouponVersionPublisher`、`IssuedCouponRules`。Mapper 在 `promotion/mapper/PromotionMappers`：`CouponMapper`、`CouponVersionMapper`、`CouponScopeMapper`、`UserCouponMapper`、`CouponIssueMapper`、`ApplyMapper`。
- 平台券：`marketing/coupon/impl/CouponServiceImpl`、`marketing/port/CouponPortImpl`、`CouponMappers`；启动时 `CouponIntegrityChecker` 读 `mkt_coupon`。
- 实际注入的是 `shop-gateway/paybridge` 的 `@Primary` 兼容层：`LegacyCouponCompatibilityServiceImpl`、`MktCouponCompatibilityServiceImpl`、`LegacyCouponArchiveCompatibilityServiceImpl`、`portal/port/CouponPortRouter`。它们先读旧表，再按「迁到 pay」的决定改调 near-pay。
- 写围栏：每次旧券写入先调 `LegacyCouponSourceFenceServiceImpl.requireWritable`（MANDATORY，主库）。
- 迁移层与表：`LegacyCouponMigrationCommitCoordinator`、`LegacyCouponMigrationPreflightServiceImpl`（主代码无调用方）、`LegacyCouponFenceMapper` 等五个 Mapper；表 `pmt_migration_source`、`pmt_migration_decision`、`pmt_migration_return`、`pmt_pay_coupon_projection`、交易库 `ord_legacy_coupon_checkout`。
- 四个 outbox 消费者：`LegacyCouponCheckoutDecisionConsumer`、`LegacyCouponHistoricalReturnConsumer`、`LegacyCouponIssueCompletedConsumer`、`LegacyCouponRefundCompletedConsumer`。另有 `EntitlementRecoveryScanServiceImpl`。
- core 给 near-pay 的五个旧券内部端点：`shop-app/.../portal/internal/InternalLegacyCoupon*Endpoint`。

**订单侧**
- `OrderServiceImpl`：
  - 计价 `couponPort.quoteOrdinary/allocate`，最省组合用 `heldUsable`；
  - 下单 `couponPort.markUsed` + `refundCouponScopes.freeze`，取消 `couponPort.release`；
  - 券单另走 `LegacyCouponOrderCreationCoordinatorImpl`。
- 柜台结账 `CheckoutServiceImpl.quoteOrdinary`、`CheckoutQuoteGuard.lockOrdinary`。
- 售后 `AfterSaleServiceImpl`、`RefundObligationServiceImpl`、`RefundResourceServiceImpl` 调 `release`。
- **现状缺陷**：`markUsed` 写主库，订单却在交易事务里，没有共同事务。迁移后券在会员营销库，订单在交易库，同样跨库，改由「预占 → 提交 / 释放」承担（§2）。

**可直接复用**
- **跨库名额与预留的做法**：活动名额已在用 `pmt_quota` + `pmt_reservation`，两库之间靠台账与补偿，另有超时回收任务 `ActivityReservationRecoveryJob`（见 [TDD-会员营销库收敛](./TDD-会员营销库收敛.md) C2、C3）。券的预占照此办。
- **会员营销句柄与标记接口**：`MemberMarketingTableMapper`、`ModuleDataSources.MEMBER_MARKETING_TX_MANAGER`；MySQL 独立库测试开关 `SHOP_TEST_MEMBER_DB=separate`。
- **适用范围**：`pmt_activity_scope` 已支持按所有者、版本冻结（P6-R2），券模板用所有者类型 ENT_TEMPLATE。
- **SPI 接口**：`shop-base/spi/entitlement` 下的 `EntitlementGrantPort`、`EntitlementUsePort`、`EntitlementQueryPort` 现在由 `Remote*` 实现（调 near-pay）。本次评估：券这部分不用它们，订单侧继续依赖现有 `CouponPort` 语义（§2.0 决定 3）。

**会被改到的已在跑的功能**
- b-app：我的券、编辑券、发券、发放记录、核销。
- c-app：领券中心、我的券、下单选券、门店券条。
- ops-web：营销页的券列表、预算、发放、归档；会员页的券列表。
- 交易：下单、柜台结账、取消、售后。
- 其他：
  - 裂变奖励；
  - 旧活动 `mkt_campaign` 的 COUPON 类型；
  - 会员人群「谁领过、用过这张券」（`AudienceRefPortImpl`）；
  - 门店换绑的历史表清单（`StoreRelinkHostFactsPortImpl`）；
  - 营销概览券计数（`MarketingSummaryServiceImpl`）。

**明确不受影响**：储值；品牌券来源表 `pmt_brand_coupon_source/_command`；活动规则与版本 `pmt_activity*`；美业插件只透传 `couponNo`。次卡、付费卡这类其他权益不在本 TDD。

**不在本 TDD**：`pmt_apply` 的活动行（`promo_type = ACTIVITY`，活动计价、名额、效果统计在用）。设计把它并入 `ent_usage`（两者都在会员营销库），但它牵动整条活动计价链，另立一项；81 上 `pmt_apply` 也不存在，属 C4（§2.0 决定 4）。

**库结构现状要先核对**
- **测试库：** ent_* 来自历史迁移 V478、V487、V488、V489、V493 等，是旧结构：`ent_template` 带 `draft_snapshot`、`current_version_no`，另有 `ent_template_version`、`ent_use_allocation`。
- **设计：** 已改为「`ent_template` 每版一行」「`ent_use_allocation` 并入 `ent_use_intent`」（8 张）。
- **.61：** `n_member` 有 10 张，含 `ent_use_allocation`，看起来也是旧结构。
- **开工前要做：** 先像 `pmt_invite` 那次一样，逐表核对 .61 实表与设计（P0）。

## §2 方案

### §2.0 需用户确认的决定

| # | 决定 | 建议 | 理由 |
|---|---|---|---|
| 1 | 券在本仓库按设计实现，读写会员营销库 ent_*；near-pay 的券客户端与迁移兼容层删除；ADR-038 加更正说明（券、兑换券归会员营销） | ✅ 采用 | 用户 12-04 更正；库设计本就把 ent_* 放在 `n_member` |
| 2 | **对外端点不变**：`/biz/coupons*`、`/biz/coupon-redeem*`、`/mp/coupon*`、`/mp/my-coupons`、`/ops/coupons*` 的路径与响应结构保留 | ✅ 采用 | 三端零改动或小改 |
| 3 | 订单侧继续依赖现有 `CouponPort` 语义（报价、锁定、占用、释放），实现换成 ent_* | ✅ 采用 | 订单代码改动最小，不引入调 near-pay 的 `EntitlementUsePort` |
| 4 | `pmt_apply` 活动行不在本 TDD | ✅ 采用 | 牵动活动计价链，另立一项 |
| 5 | 不迁旧数据；旧券链表在各环境写下线脚本删除（只写不执行，逐环境审批） | ✅ 采用 | 用户「旧的直接清理」；81 本无旧表 |
| 6 | 本次只做 ORDER_COUPON（优惠券）与 STORE_EXCHANGE（到店兑换券）；`ent_template` 里次卡、储值卡的列照设计建，但不实现其业务 | ✅ 采用 | 范围收在「券」；表结构按设计一次到位，不做半截表 |
| 7 | **会员营销模块不调用 near-pay**（用户 12-04）：`/biz/entitlement-templates*`、`BizEntitlementIssue/Use/Query`、`MpEntitlementController`、`OpsEntitlement*` 这批调 near-pay 的权益端点及其 `Remote*Entitlement*` 端口、`EntitlementManagement/Batch/Code/Lifecycle/Reconciliation/Exception AppService` 一并删除 | ✅ 采用，放进 P5 | pay-v2 确认 near-pay 没有对端；三端只有 c-app 调 `/mp/entitlement-service-orders`，删除前确认它的归属（若属储值或服务单，另议）。储值在 near-pay（`/internal/pay/stored-value/**`），不在本 TDD |

### 契约变更

- **端点**：路径与响应结构不变（决定 2）。
  - 券号即 `ent_template.template_no`，领到的券号即 `ent_instance.instance_no`。
  - 状态映射集中在一处：
    - 模板：旧 `ACTIVE` ↔ `ACTIVE`，旧 `PAUSED` ↔ `ACTIVE` 且 `issue_paused=1`，旧 `ENDED` ↔ `DISABLED`；
    - 实例：C 端 `UNUSED` ↔ `ACTIVE`，`USED` ↔ `EXHAUSTED`，`EXPIRED` ↔ `EXPIRED`。
  - 删除 core 给 near-pay 的五个旧券内部端点 `/internal/core/entitlement/legacy-*`。pay-v2 已确认 near-pay 不调用它们。
- **库表（会员营销库）**：
  - 测试库与主库：Flyway 把 ent_* 改成设计结构，即 8 张表，`ent_template` 每版一行，`ent_use_allocation` 并入 `ent_use_intent`。旧的 `ent_template_version`、`ent_use_allocation` 删除（0 行）。
  - 线上 `n_member`：一支补齐脚本，对照 .61 实表逐列补、改，只写不执行（P0）。
  - 下线：主库旧券链表一支下线脚本 + Flyway（P5），同拼团旧表 V733 的做法。
- **权限码**：沿用现有 biz 券权限与 ops 营销权限，不新增。
- **i18n**：无新增。
- **配置项**：无。

### 模块设计（P0 + 五期，每期结束时对外端点完整可用）

| 期 | 动作 | 路径 | 说明 |
|---|---|---|---|
| P0 库结构 | 核对 | .61 `n_member` 的 10 张 ent_ 表 vs 设计 8 张 | 商品订单域只读查列，我出差异 |
| | 新增 | Flyway `V7xx__entitlement_coupon_design.sql`；`deploy/ume/v2-166-release/NN-member-entitlement-expand.sql` | 按设计补齐 / 重建 ent_*（0 行，可重建）；脚本可重复执行 |
| | 新增 | `shop-core/.../entitlement/entity/Ent*`、`mapper/EntitlementMappers`（全部 `MemberMarketingTableMapper`） | 实体按设计列；`ModuleMapperScanConfig` 加包 |
| P1 商家券 | 新增 | `shop-core/.../entitlement/coupon/CouponTemplateService`（+ `CouponStatusMapping`） | 建草稿版、发布（新版本行 ACTIVE，旧版写 `effective_to`）、暂停发放、停用；范围写 `pmt_activity_scope`，发行量、限领、预算写 `pmt_quota`；事务 = 会员营销 |
| | 修改 | `BizCouponController` | 注入新服务 |
| P2 C 端 | 新增 | `CouponClaimService`、`CouponWalletQuery` | 领取 = `pmt_quota` 占限领 → `ent_grant`（CLAIM，唯一键「来源 + 单号 + 模板版本」防重）→ `ent_instance` + `ent_ledger`（GRANT），同一会员营销事务；我的券查 `ent_instance` |
| | 修改 | `MpCouponCenterController`、`MpMyCouponController` | 换实现 |
| P3 下单与核销 | 新增 | `CouponUseService` + `EntitlementCouponPort`（实现 `CouponPort`，替换 `CouponPortRouter`） | 报价只读；锁定 = `ent_use_intent` HELD + `ent_instance.reserved_units`（会员营销事务）；下单成功 `commit`（COMMITTED、`ent_usage`、ledger USE）；取消 `release`；售后 `reverse` → `ent_use_reversal` |
| | 新增 | `CouponHoldRecoveryJob` | HELD 超过 `expires_at` 且订单未成：释放（参照 `ActivityReservationRecoveryJob`） |
| | 修改 | `OrderServiceImpl`、`CheckoutServiceImpl`、`CheckoutQuoteGuard`、`AfterSaleServiceImpl`、`RefundObligationServiceImpl`、`RefundResourceServiceImpl` | 去掉 `LegacyCouponOrderCreationCoordinator` 分支与 `legacyCheckoutJournal`；订单记使用意图号（P3 开工前对 `ord_*` 设计定字段） |
| | 修改 | `BizCouponController` 核销两端点 | 到店码校验 + `CouponUseService` 直接 COMMITTED |
| P4 平台券与发券方 | 修改 | `OpsMarketingController`、`OpsPromotionController` | 平台券走 P1 服务，主体 = 平台，`funder=PLATFORM` |
| | 新增 / 修改 | `CouponIssueService`（定向发放 → `ent_issue_batch` + 逐人 `ent_grant`，人群取 `mbr_segment`） | 商家、平台共用 |
| | 修改 | `FissionServiceImpl`、`FissionInviteServiceImpl`、`InvitationDocumentNumberReservationAdvisor` | 校验、展示读 `ent_template`；发奖 `CouponGrantService`（ACTIVITY，`source_no` = 邀请行）；`pmt_activity.benefit_ref` 存模板号 |
| | 修改 | `CampaignServiceImpl` | 旧活动 COUPON 类型：改建 `ent_template`，或该类型下线（P4 开工前问用户） |
| | 修改 | `AudienceRefPortImpl`、`MarketingSummaryServiceImpl`、`StoreRelinkHostFactsPortImpl` | 改读 ent_*；历史表清单换表名 |
| P5 清理 | 删除 | 旧券 core 代码：`PmtCouponServiceImpl`、`CouponAllocServiceImpl`、`CouponRedeemServiceImpl`、`PmtCouponVersionPublisher`、`IssuedCouponRules`、实体 `PmtCoupon*`、`PmtUserCoupon`、`PromotionMappers` 中五个券 Mapper；`marketing/coupon` 整包（含 `CouponIntegrityChecker`）、`CouponPortImpl` | |
| | 删除 | `shop-gateway/paybridge` 旧券兼容与迁移层（`LegacyCoupon*`、`MktCouponCompatibilityServiceImpl`、`CouponPortRouter`、四个 outbox 消费者、`EntitlementRecoveryScanServiceImpl` 旧券部分、五个 Mapper）；`core/promotion/migration` | 写围栏随之消失 |
| | 删除 | `payclient` 的 near-pay 券客户端：`LegacyCouponTemplateAppService`、`LegacyCouponIssueAppService`、`EntitlementMigrationAppService`、`RemoteLegacyCouponUsePort`、`RemoteLegacyCouponHistoricalReturnPort` 及 `pay-api/migration`；`InternalLegacyCoupon*Endpoint` | |
| | 新增 | Flyway `V7xx__retire_legacy_coupon_tables.sql`；`deploy/ume/v2-166-release/NN-legacy-coupon-retire.sql` | 删 `pmt_coupon*`、`pmt_user_coupon`、`mkt_coupon*`、`mkt_user_coupon`、`pmt_migration_*`、`pmt_pay_coupon_projection`、交易库 `ord_legacy_coupon_checkout`；`pmt_apply` 不删；先核对行数，只写不执行 |
| | 删除 | 会员营销里调 near-pay 的权益端点与客户端（决定 7）：`BizEntitlement*Controller`、`MpEntitlementController`、`OpsEntitlement*Controller`、`Remote*Entitlement*Port`、`Entitlement*AppService` 及其远程实现 | 删前核对 `/mp/entitlement-service-orders` 的归属 |
| | 新增 | `shop-app/src/test/.../arch/MemberMarketingNoNearPayTest` | 守卫：会员营销包零调用 near-pay |
| | 修改 | `ADR-038`（加更正说明）；`DataScopeRegistration`；棘轮 `known-legacy-table-names.txt`、`known-unregistered-value-domains.txt`、`known-common-table-access.txt`、`known-trade-prepare-failures.txt`、`known-sql-dialect.txt`、`known-plural-paths.txt` | 棘轮只准变短 |
| 各期 | 修改 | 测试（§5） | 旧券测试改写到 ent_*；迁移、围栏、兼容层测试随代码删除 |

### 关键接口

```java
// 商家券、平台券共用，owner 区分主体（entityNo 或 PLATFORM）
interface CouponTemplateService {
    List<CouponVO> list(String owner, boolean includeEnded);
    CouponVO detail(String owner, String templateNo);
    CouponVO save(String owner, CouponSaveCommand cmd, String operatorNo);    // 草稿版 → 发布新版本行
    CouponVO setStatus(String owner, String templateNo, String status, String operatorNo);
}

interface CouponGrantService {   // 领取、定向、活动发放共用
    GrantResult grant(GrantCommand cmd);   // sourceType CLAIM/BATCH/ACTIVITY + sourceNo 幂等
}

// 订单侧仍依赖 CouponPort；实现 EntitlementCouponPort：
//   quoteOrdinary/allocate → 只读试算（ent_instance + 版本规则 + 范围）
//   lockOrdinary            → ent_use_intent HELD，reserved_units +1（会员营销事务）
//   markUsed                → COMMITTED，写 ent_usage、ent_ledger(USE)
//   release                 → 未提交：RELEASED；已提交：reverse → ent_use_reversal
```

**边界**：会员营销模块不调用 near-pay（用户 12-04）。券链只依赖本仓库会员营销句柄与交易端口；守卫 `MemberMarketingNoNearPayTest` 防止回退。

**跨库一致**：券的写入都在会员营销事务里，订单在交易事务里，不做跨库事务。
- 下单前先 HELD，订单提交成功后 COMMIT；
- 订单失败时显式 release；
- 崩溃留下的 HELD 由 `CouponHoldRecoveryJob` 按订单是否存在决定提交或释放，与活动名额同一套做法。

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A. 本仓库按设计实现 ent_* 券链（会员营销句柄） | 符合「券归会员营销」与库设计；旧链、near-pay 券客户端、迁移层全删 | 工作量大：要写模板、发放、持有、使用、回补全套 | ✅ 采用 |
| B. 券经 near-pay 权益接口 | 本仓库代码少 | near-pay 不含券，无对端 | ❌ 用户 12-04 否定 |
| C. 新环境主库补建旧券表 | 改动最小 | 临时方案，违反「基于设计、不做临时方案」 | ❌ 用户已否 |

不可逆部分（删旧链、删旧表）随本 TDD 确认；ADR-038 加更正说明，不另开新 ADR。

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| .61 / 166 的 ent_* 实表是旧结构 | 代码按设计写，实表对不上就报列不存在 | P0 先逐表核对、出补齐脚本，再开 P1（`pmt_invite` 的教训） |
| 订单与券跨库，崩溃留下 HELD | 券被占住或订单无券记录 | HELD 带 `expires_at`；回收任务按订单事实提交或释放；下单失败显式 release |
| 状态映射不一致 | 前端显示错 | 映射集中在 `CouponStatusMapping`，单测覆盖每个取值 |
| 联调库旧券数据被删 | 联调数据丢失 | 决定 5 已确认丢弃；下线脚本先输出行数，逐环境审批，执行前备份 |
| 改动面大、跨多期 | 中途半迁移 | 每期结束对外端点完整可用；P5 前旧代码不删 |
| near-pay 实际仍调用 core 的旧券内部端点 | P5 删端点后它报错 | 已排除：pay-v2 12-04 确认 near-pay 主代码无 `/internal/core/**` 出站调用 |

## §5 对账三 · 实现 → 需求（测试）

实现时填「跑过」与「消融」两列。H2 与 MySQL 独立会员营销库（`SHOP_TEST_MEMBER_DB=separate`）各跑一次。

| AC | 测试方法（计划） | 跑过 | 消融验证 |
|---|---|---|---|
| AC1 | `MerchantCouponTemplateFlowTest#listWorksWithoutLegacyTables` | 12-17 H2、MySQL（设计 DDL）各一遍 | 改前报 `Table "pmt_coupon" not found` |
| AC2 | `MerchantCouponTemplateFlowTest#publishFreezesVersionScopeAndQuota` | 12-17 H2、MySQL（设计 DDL）各一遍 |  |
| AC3 | `MerchantCouponTemplateFlowTest#pauseResumeEnd`、`#orderUsesAndGivesBack`（停用后手里的照样能用） | 12-17 H2、MySQL（设计 DDL）各一遍 | |
| AC4 | `MerchantCouponTemplateFlowTest#targetedIssueReportsSkips`、`#budgetRejectsTheWholeBatch` | 12-17 H2、MySQL（设计 DDL）各一遍 | |
| AC5 | `MerchantCouponTemplateFlowTest#claimAppearsInMineAndRespectsPerUserLimit`、`#concurrentClaimsNeverOversell`；`CouponCenterFlowTest`（走接口） | 12-17 H2、MySQL（设计 DDL）各一遍 | |
| AC6 | `MerchantCouponTemplateFlowTest#orderUsesAndGivesBack`、`#failedOrCrashedOrdersDoNotKeepTheCoupon`；`CouponCenterFlowTest`（真下单） | 12-17 H2、MySQL（设计 DDL）各一遍 | 取消订单的接口在测试库里因 `biz_print_fact` 缺列报错（改前就有），退券改由 `CouponPort.release` 触发来验 |
| AC7 | `MerchantCouponTemplateFlowTest#orderUsesAndGivesBack`（退回一次、再退无效） | 12-17 H2、MySQL（设计 DDL）各一遍 | 只验了整单退回；按售后单退回的入口没有单独用例 |
| AC8 | `MerchantCouponTemplateFlowTest#storeCodeRedeemsOnce`、`StoreCodeRedeemTest`（改写，6 条） | 12-17 H2、MySQL（设计 DDL）各一遍 | |
| AC9 | `MerchantCouponTemplateFlowTest#platformCouponLifecycle`、`M6bCouponFlowTest`（运营端接口）、`OpsArchiveFlowTest`、`OpsApiKeyFlowTest#couponIssuesFollowStaffMerchantScope` | 12-17 H2、MySQL（设计 DDL）各一遍 | |
| AC10 | `OpsGrowthFlowTest#fissionLedgerIsActuallyWritten`、`FissionMineFlowTest` | 12-17 H2、MySQL 各一遍 | |
| AC11 | `DesignTableNameTest`、`SchemaDriftTest`、`MapperSmokeTest`、`MemberMapperRoutingTest`（ent_* Mapper 只命中会员营销句柄） | | |
| AC12 | `MemberMarketingNoNearPayTest`（会员营销包不引用 `payclient`、`pay-api` 客户端与 `Remote*Entitlement*`） | | |

## §6 对账二 · 设计 → 实现（实现完再填）

（每期提交后贴 `git show --stat`，与 §2 模块设计逐行比。）

### P0（部分）+ P1 · 2026-12-17

| 动作 | 文件 | 说明 |
|---|---|---|
| 新增 | `V772__drop_legacy_ent_template.sql`、`V773__coupon_template_on_member_model.sql` | 删旧 `ent_template`、`ent_template_version`，重建 `ent_template` 为每版一行；`pmt_quota` 放行 `TEMPLATE` |
| 新增 | `deploy/ume/v2-166-release/60-member-coupon-precheck.sql` | .61 三张表的只读核对；2026-12-17 已跑，无缺口 |
| 新增 | `promotion/entity/EntTemplate`、`promotion/mapper/EntTemplateMapper` | 会员营销句柄 |
| 新增 | `promotion/service/CouponTemplateService`、`impl/CouponTemplateServiceImpl` | 列表、详情、保存、改状态 |
| 新增 | `promotion/service/impl/CouponSaveRules` | 建券校验，从 `PmtCouponServiceImpl` 移出，新旧共用一份 |
| 修改 | `BizCouponController`、`CouponVOs.CouponSaveCmd`、`PmtActivityBudget`、`PmtCouponServiceImpl` | 四个端点换实现；枚举取值由框架校验，填错回 400 |
| 修改 | `gen-test-schema.py` 与两份生成的测试库结构 | 认 V723 那条无名约束 |
| 修改 | `scripts/lib/ddl.mjs` | 删掉又重建的表不再从表清单里消失 |
| 测试 | `MerchantCouponTemplateFlowTest`、`MemberMapperRoutingTest` | |

### P2～P4 · 2026-12-17

| 动作 | 文件 | 说明 |
|---|---|---|
| 新增 | `V774__drop_legacy_ent_grant_chain.sql`、`V775__coupon_grant_on_member_model.sql` | 旧结构的六张 `ent_*` 删掉，按设计重建 |
| 新增 | `deploy/ume/v2-166-release/61-member-coupon-grant-precheck.sql`、`62-member-coupon-grant-expand.sql` | .61 的只读核对（2026-12-17 已跑）与补列、补索引（2026-12-17 已执行，不要重跑） |
| 新增 | `promotion/entity/Ent{IssueBatch,Grant,Instance,Ledger,UseIntent,Usage}` 与同名 Mapper | 会员营销句柄 |
| 新增 | `promotion/service/CouponGrantService`（及实现） | 自领、商家定向发放、平台发给一个人、活动奖励 |
| 新增 | `promotion/service/CouponWalletService`（及实现） | 领券中心、我的券 |
| 新增 | `promotion/service/CouponUseService`（及实现） | 算价、占用、用掉、退回、到店核销；替代 `CouponRedeemServiceImpl`（已删） |
| 新增 | `marketing/coupon/OpsCouponService`（及实现） | `/ops/coupons*`、`/ops/coupon-issues`；返回形状不变 |
| 修改 | `CouponTemplateService` | 平台主体；改预算、归档、活动同步、按数据域列商家券 |
| 修改 | `BizCouponController`、`MpCouponCenterController`、`MpMyCouponController`、`OpsMarketingController` | 换实现 |
| 修改 | `CampaignServiceImpl`、`FissionServiceImpl`、`FissionInviteServiceImpl` | 「店铺券」活动与邀请奖励用新券 |
| 修改 | `MarketingSummaryServiceImpl`、`AudienceRefPortImpl`、`OpsPromotionServiceImpl`、`StoreRelinkHostFactsPortImpl` | 统计、人群引用、运营端商家券列表、门店换主体检查改读新表 |
| 修改 | `CouponPortRouter`、`LegacyCouponOrderFactsPortImpl`、`LegacyCouponOrderCreationCoordinatorImpl` | 先看新券，不是新券才走旧链（P5 删旧链） |
| 修改 | `ActivityReservationRecoveryJob` | 顺带收尾崩溃留下的券占用，不另起定时任务 |
| 修改 | `DataScopeRegistration` | 登记 `ent_template`、`ent_issue_batch` |

### 偏差说明

P2～P4：

- **新增三个索引，已补进设计 DDL 与字段文档。** `pmt_quota`、`ent_use_intent` 没有它们，MySQL 锁一行会锁住整张表。
- **代码在写 `ent_issue_batch.audience_snapshot`**（发放记录显示「发给了谁」）。.61 上有这一列，设计里没有；[TDD-会员营销库收敛](./TDD-会员营销库收敛.md) AC2 定的是只存人群快照号，两边不一致，留待决定，设计文档未改。
- **`ent_issue_batch.issue_mode` 多一个取值** `SINGLE_USER`（平台发给一个人）。
- **没有建 `ent_use_reversal`。** 券一次只用一份，退回记在 `ent_use_intent.reversed_*` 与一行 `ent_usage`（REVERSAL）里就够。
- **「店铺券」活动类型保留**，改为生成新券（原计划写「改建或下线，开工前问用户」，选了不改变功能的那个）。它现在也受建券规则约束：没填面额或发行量会被拒，草稿也一样；原来分别是减 0 元、不限量。
- **三处错误码更具体**：领取、平台发放遇到停发或过期的券，从 `COUPON_SOLD_OUT` 变为 `COUPON_NOT_ACTIVE`；平台发放超预算从 `CONFLICT` 变为 `COUPON_BUDGET_EXCEEDED`；平台折扣券的折扣低于一折或高于等于十折，建券时报 `COUPON_RATE_INVALID`。
- **平台主动发放只能发正在发放中的券**，原来暂停、过期的也发得出去。
- **运营端 `/ops/coupons` 仍只管平台券与「店铺券」活动的券**，商家自建券在商家券那一页只读。平台只能改平台券的内容。
- **邀请奖励**一个人的几张要么都发要么都不发；邀请人与被邀请人各自独立，与原来一样。
- **旧链还在、但不再有写入方**：旧表里已有的券仍能通过旧链用掉。按决定 5 不迁旧数据，P5 连表一起删。

- **`marketing` 对 `promotion` 的引用多了几处**（运营端券接口、「店铺券」活动、邀请奖励直接用新服务）。这条模块边界的闸门（`ArchitectureTest#svcModulesMustNotDependOnEachOther`）改前就红在同一方向；没有新增反方向的引用。

P0、P1：


- **P0 只做 P1 用到的表。** `ent_grant`、`ent_instance` 等随用到它们的那一期改，避免改了结构却没有代码验证。
- **.61 不用补列，原计划的 `NN-member-entitlement-expand.sql` 取消。** 2026-12-17 只读核对 `n_member`：`60-member-coupon-precheck.sql` 三段均无输出；列、可空性、自增、CHECK 都满足 P1，`ent_template`、`pmt_quota` 0 行。库级读写权限只有 .81 的零售账号（`@192.168.3.81`）有，换到别的机器上线要先授权。
- **类放在 `promotion` 包**，不新建 `entitlement` 包：Mapper 扫描、范围表、额度表都已在这里。
- **不另建 `CouponStatusMapping`**：状态映射只有模板这一处用到，是 `CouponTemplateServiceImpl#status` 三行。
- **币种固定 `CNY`**，与订单、活动现状一致。
- **P1 单独上线会「建得了、发不了」**，所以 P1～P4 一起上线。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-04 | 草稿：起因 81 `/biz/coupons` 10500；用户选「做券迁移」，不在新库补旧表 |
| 2026-12-04 | 用户更正：near-pay 不包含券，券在会员营销；方案改为本仓库实现 ent_*，删除 near-pay 券客户端 |
| 2026-12-04 | 用户：会员营销模块不存在调用 near-pay —— 定为边界，加守卫 AC12；调 near-pay 的权益端点并入 P5 删除 |
| 2026-12-04 | pay-v2 核对 near-pay 代码：near-pay 未建 ent_* 表、不连 n_member、不调 core 旧券端点；储值在 near-pay，次卡模板无对端 |
| 2026-12-17 | 用户：「现在做券迁移」。按 §2.0 建议值实施 P0（部分）+ P1；7 个决定没有逐条答复，涉及删除的（决定 5、7）未动手 |
| 2026-12-17 | 用户：「可以，只读核对」。.61 核对通过，P1 不需要改线上表 |
| 2026-12-17 | 用户：「继续迁移」。实施 P2（领券）、P4（发券）；领到的券要能用、平台券不能丢，所以 P3 与平台券一并完成 |
| 2026-12-17 | 用户：「可以，只读核对」。.61 六张券表 0 行；五张与设计一致，`ent_use_intent` 是旧结构、缺七列，另缺三个索引。62 按此重写，未执行 |
| 2026-12-17 | 用户：「可以，执行 62」。09:08:39Z 在 .61 `n_member` 执行成功，补七列、三个索引；随后重跑 61，四段都没有输出。记录见 [发布目录 README](../../deploy/ume/v2-166-release/README.md) |
