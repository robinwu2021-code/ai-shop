# TDD-会员营销通用能力：第三批

状态：已实现（未部署） · 2026-12-22

依据：[会员营销任务清单](会员营销-任务清单.md) §1.3；用户 12-22「现在并，开工」（`pmt_apply` 现在就并入 `ent_usage`）。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 没有 `pmt_apply`、`pmt_effect_projection` 的库上，线上带活动的单能下、能取消，订单详情看得到活动名、减了多少、谁出的钱 | `ActivityOrderQuota`、`ActivityPricingServiceImpl` |
| AC2 | 同样的库上，柜台带活动的单能下、能取消；新模型活动和旧模型活动都行 | `ActivityPricingServiceImpl#apply`、`ActivityOrderFactsPortImpl#find` |
| AC3 | 订单事务回滚后，名额、预算、使用记录一样都不留；进程中途退出时由恢复任务收尾 | `ActivityOrderQuota#recoverPending` |
| AC4 | 同一单重复提交只占一次；重复取消只退一次；取消后再重放不会重新占用 | `pmt_reservation` 的来源唯一键 |
| AC5 | 超出限量仍成交的单照样留账、标明超发，取消时不退走别人的名额 | `ActivityOrderQuota` |
| AC6 | 平台活动按出资方记两行，取消时报名份数退一份、平台预算原数退回 | `ActivityOrderQuota` |
| AC7 | 本月优惠额、活动效果、送积分、运营端退回份数，都从 `ent_usage` 算，不重复计 | 各读取方 |
| AC8 | 柜台单整单退完，券能再用、活动名额加回；部分退不退；重复通知只退一次；「退款退券」开关关掉就都不退 | `StoreOrderBenefitReturnConsumer` |
| AC9 | 会员营销的实体在设计库表里没有缺列；`mbr_member_source` 不写租户号也能插入 | 设计库表 |
| AC10 | 接口入口检查不再报会员营销的 4 条 | `known-app-backend-orphan.txt` |

**孤立项**：没有。
**不做**：删旧表 `pmt_apply`、`pmt_effect_projection`（清单 库-07、库-04）；支付侧事件的活动效果（仍写 `pmt_effect_projection`，
清单 §6 第 2 项未定）；报名商品等三张表并表（库-05，随后另做，见 [V1 与三表合并](TDD-会员营销库V1与三表合并.md)）；Pocket 页面。

## §1 现状与影响面

- `pmt_apply` 在主库，占名额在会员营销库，两边不在一个事务里。旧模型活动（商家活动、平台活动、特价买赠）更进一步：
  名额直接改在 `pmt_activity` / `pmt_enrollment` 上，没有台账。分库后订单回滚，名额退不回来。
- 新分库没有 `pmt_apply`。柜台报价默认自动用活动，确认建单时会写它，整单失败。
- **柜台单用不了新模型活动**（读代码时发现）：`ActivityOrderFactsPortImpl#find` 只按合并支付单号找订单，柜台单没有这个号，
  永远查不到，一用就报「活动不可用」。
- `pmt_reservation.reservation_no` 设计 32 位，现在生成的是 34 位（前缀 2 位 + 32 位随机串），照设计建的库写不进去。
- 活动效果的「订单优惠」先写 `pmt_effect_projection` 再连 `pmt_apply` 汇总，两张都是新分库没有的表。
- 门店订单退款结算里没有退券，也没有退活动。取消时有。

**影响面**：线上下单与取消、柜台建单与取消、退款结算、订单详情优惠明细、送积分、营销首页、活动效果、运营端活动列表、
品牌活动费用分摊、门店改挂核查。

**已有数据**：不迁。仍有 `pmt_apply` 行的环境，升级前下的单在升级后取消，名额不会退，详情里不显示活动名。
发版前要核一次未完成订单的行数（清单 §1.4）。

## §2 方案

### 契约变更

- **端点、权限码、词条**：不变。
- **库表**：Flyway 只加 `V780__ent_usage_order_index.sql`，给 `ent_usage` 加按来源订单查的索引；要用的列都已有。设计库表见下。
- **读写切换**：`pmt_apply` 不再有读写。原字段去向：

| `pmt_apply` | 去向 |
|---|---|
| `apply_no` | `ent_usage.usage_no` |
| `promo_no`、`activity_version_no` | `ent_usage.activity_no`、`activity_version_no`；柜台旧模型的 64 位规则摘要取前 32 位，与订单侧同一规则 |
| `order_no`、`sub_order_no` | `source_order_no`、`sub_order_no` |
| `budget_minor` | `pmt_reservation.budget_minor` |
| `pos_rule_snapshot` | `pmt_reservation.source_snapshot` |
| `applied_at`、`reverted_at` | `occurred_at`、`reverted_at` 加 `status`（时间按 UTC） |
| 逻辑删（旧模型的撤销） | `status=REVERTED`，另记一行 `REVERSAL`，与券同一做法 |

- **设计库表**（库-13、库-02）：
  - `ent_issue_batch` 补 `audience_snapshot`，`pmt_activity_scope` 补 `rule_snapshot`；
  - 去掉 `ent_use_reversal`；
  - 22 张表的 `tenant_no` 加默认值 `MAIN`（原来数的 23 张里有一张就是去掉的 `ent_use_reversal`）；
  - `ent_usage` 补唯一键 `uk_usage(tenant_no, usage_no)` 和按来源订单查的索引 `ix_usage_order(tenant_no, source_order_no)`；
  - `pmt_reservation.reservation_type` 的注释补上 `ORDER_ACT`。
- **现场脚本**：`deploy/ume/v2-166-release/65-member-usage-ledger.sql`：`ent_usage` 的键、20 张表的租户默认值；两个缺的列默认注释掉，`.61` 已经有。
  12-22 只读核过 `.61` 后改的（[对齐文档 §5.3](会员营销-领域对象接口库表对齐.md)），并在同结构的本机空库上把 `64`、`65` 跑通、默认值重复执行过。`.61` 已于 12-22 12:30Z 执行，只多了两个键和 20 个默认值，行数没变。
- **`known-app-backend-orphan.txt`**：登记等级规则 3 个、核销记录 1 个。

### 模块设计

**占用台账一条路**（`ActivityOrderQuota`）。一单用一个活动 = 一行 `pmt_reservation` + 一到两行 `ent_usage`，与扣名额同一个会员营销事务：

| 活动 | 名额记在哪 | `quota_no` |
|---|---|---|
| 新模型（有发布版本） | `pmt_quota` | 额度号 |
| 商家旧模型、特价买赠 | `pmt_activity` 的已用份数、已用预算 | 活动号 |
| 平台活动 | 份数在 `pmt_enrollment`，预算在 `pmt_activity` | 报名号 |
| 超发（名额已满仍成交） | 没占 | 空串，占用额记 0 |

- **防重复**靠来源唯一键（租户、活动、单号、主体、门店）。旧模型先插台账再扣名额，撞键就按原来那次的结果返回，
  避免对不存在的行加锁。
- **订单回滚**：名额退回，使用记录和台账都删掉（没有成立的单，不留账），同一张单再下一次能重新占。台账标 `RELEASED` 的只有成过又取消的单，不能再占。
- **订单提交**：台账标 `COMMITTED`，这时才看是否用完、把活动收尾。放在提交后，回滚的单就不会误停活动。
- **恢复**：超时仍 `RESERVED` 的，问订单侧「这一单下成了没有」（`ActivityOrderFactsPort#placed`），成了就确认，没成就退回。
- **取消**：按台账行里记的份数和预算退，每行只退一次。
- 主库与会员营销库是同一个库时，全部并进订单事务，不需要上面的收尾。

**读取方**：`appliedOf`、`bonusPoints`、营销首页、运营端退回份数、活动效果的「订单优惠」都改查 `ent_usage`。
活动效果按使用记录直接汇总，去掉投影那一步；顺带把线上旧模型活动也算进来（原来漏算）。
品牌费用分摊改由调用方把这一次优惠的事实传进来，不再回查。

**整单退完退券退名额**（`StoreOrderBenefitReturnConsumer`）：接在门店订单退款事件后面，订单状态是已退款才退。
不放在退款事务里：退券、退名额在另一个库，放在事件里失败能重试，而且两样退回都幂等。

**走售后退款的单**：没有合并支付单、走售后退款的门店单，以及线上单，券由售后自己退
（`AfterSaleServiceImpl#returnBenefitsIfWholeOrderRefunded`）。本批做的时候它们的活动名额不退；
2026-12-24 改为整单退完也退，部分退不退，见 [走查后补齐 §2.5](TDD-会员营销走查后补齐.md)。

### 任务

1. 代码-16 登记接口
2. 库-13、库-02 改设计库表，写现场脚本
3. 库-03、代码-05：先写没有旧表的验收用例，再改
4. 代码-15：先写用例，再加消费者
5. 受影响测试（H2、真 MySQL 双库）、静态检查、生成文档

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `MemberMarketingWithoutLegacyTablesTest#onlineActivityOrder`：先删 15 张旧表（含 `pmt_apply`、`pmt_effect_projection`），再走真实接口 |
| AC2 | 同上 `#counterOrderWithMerchantActivity`、`#counterOrderWithPublishedActivity`：真实报价、建单、取消 |
| AC3 | `ActivityOrderQuotaSeparateDatabaseTest`（回滚、旧模型活动同样退回）、`ActivityOrderQuotaTest#recovery…`、`MemberMarketingMysqlDualDatabaseTest` |
| AC4 | `ActivityOrderQuotaTest#reserveCountsOnce…`、`#reverseReturnsCapacityOnce…`、`RetailItemBenefitNativeMysqlTest`（真 MySQL 并发） |
| AC5 | `ActivityQuotaOverrunLedgerTest` |
| AC6 | `PlatformActivityReleaseTest`、`PlatformActivityFlowTest` |
| AC7 | `ActivityMarketingSummaryServiceTest`、`UnifiedOrderActivityTransactionTest`、`BrandOrderActivityConsumerTest` |
| AC8 | `MemberMarketingWithoutLegacyTablesTest#fullCounterRefundReturnsBenefits`、`StoreOrderBenefitReturnConsumerTest`（开关、部分退、未转已退款） |
| AC9 | 逐个比过实体与设计库表；`MerchantCouponTemplateFlowTest` 在 MySQL 上直接照设计 DDL 建表跑通，不再自己补列 |
| AC10 | `check-app-backend-orphan.py`：四条显示为已登记 |

真实输出：

```text
H2，受影响的 281 个类          Tests run: 1494, Failures: 19, Errors: 13, Skipped: 100
                              32 条失败里没有一条是本批引入的：31 条与合并后的基线逐条相同，另一条
                              PhaseOneOrderEndToEndFlowTest 是这次才选进来的，早先未改动的代码上同样失败；
                              原来失败的 BizKeyConventionTest 现在过了
MySQL 9.7，订单与会员营销分两个库  16 个类 Tests run: 187，全部通过（StoreOrderMysqlTest 121 条在内）
```

## §6 对账二 · 设计 → 实现

与 §2 的偏差：

- **加了一个迁移 `V780`**：原以为不用加。`ent_usage` 没有按订单号的索引，取消和订单详情每次都要按它查。
- **活动名最长 128，`ent_usage.title` 只有 100**：写入时截断，不改列宽。
- **同一单重放时金额变了，按「活动不可用」拒绝**（柜台和新模型活动）。原来新模型就是这样，现在旧模型的柜台单也一样。
- **`MarketingCurrency` 改成公开类**：手工组装服务的真库用例要用它。
- **币种来源**：旧模型活动的使用记录取商户所在市场的币种；品牌费用分摊在没有合并支付单时，取门店订单上的币种。
- **测试建表与现场不一致**：主库迁移里的 `ord_price_quote` 三张表、`ord_store_order` 还是旧结构（列必填、有检查约束），
  现场交易库没有这些限制。验收用例里先放宽再测，没有改主库迁移。
- **品牌费用分摊补了柜台单**：柜台能用新模型活动后，品牌活动也会走到柜台。币种和付款时间改成先查合并支付单、没有再查门店订单，
  否则建单会失败，对账单也漏掉这一单。
- **顺带修了品牌券记费用**：`captureCoupon` 查的列是 `pay_group_no`，读的却是 `order_no`，订单改名时漏改，取到的单号是空的。
  只改了取值，没有单独的用例。
- **退款消费者只收事件内容**，不引用事件表实体（`CommonTableAccessTest` 不允许）。
- **没做**：删旧表（库-07）；旧数据迁移；`pmt_effect_projection` 的支付侧读写（清单 §6 第 2 项未定）。新库没有这张表，
  所以**活动效果接口在新库上仍会失败**。

未在测试环境部署，也没有连现场库核对。

闸门：静态闸门 18 道，仍红的 2 道（接口入口、SQL 方言）都是本批之前就有的，没有本批的条目。没有跑：整套后端、前端检查（本批没改前端）。
