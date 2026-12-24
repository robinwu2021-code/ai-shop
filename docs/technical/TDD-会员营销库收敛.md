# TDD-会员营销库收敛

状态：草稿
关联需求：[会员体系与活动联动](../requirements/会员体系与活动联动-需求.md)、[PRD-会员标签与定向营销](../requirements/PRD-会员标签与定向营销.md)、[PRD-营销-活动统一模型](../requirements/PRD-营销-活动统一模型.md)、[活动卡券储值-模块功能矩阵](../requirements/活动卡券储值-模块功能矩阵.md) U01–U30
评审依据：[会员营销库表评审-按功能模块](design/数据库设计/会员营销库表评审-按功能模块-2026-12-03.md)（15 项决议，2026-12-03 逐项确认）
创建：2026-12-03 · 最后更新：2026-12-03

档位：2 · 依据：上述 PRD 与评审决议 · 产出：本 TDD；不可逆部分（九张表移出本库）的 ADR 待确认后另开

## L1 定位

会员营销库目标表由 56 张收敛为 41 张：合并重复的、取消没有功能支撑的、把不属于会员营销的九张移走。**只收敛设计，不改任何已发布的行为。** 动代码与迁移分到后续阶段，本文只定到哪里、先后怎么走、怎么验。

## L2 结构

| 模块 | 收敛前 | 收敛后 | 变化 |
|---|---:|---:|---|
| 会员 | 14 | 10 | 取消 `mbr_store_view`；移出 `mbr_guest_registration`、`mbr_customer_profile`、`mbr_organization` |
| 活动 | 10 | 7 | `pmt_preset_template` 改种子数据；移出 `prd_topic`、`prd_topic_goods` |
| 额度与预留 | 2 | 2 | 不变 |
| 卡券 | 10 | 8 | `ent_use_allocation` 并入 `ent_use_intent`；`ent_code_token` 放缓存 |
| 储值（发行方 + 账户入账） | 9 | 9 | 不变 |
| 触达 | 3 | 2 | `mbr_reach_recipient` 并入 `mbr_reach_log` |
| 归因 | 2 | 1 | `mkt_attribution_rule` 并入配置 |
| 评价与内容 | 4 | 0 | 整体移出 |
| 品牌成本分摊 | 2 | 2 | 不变（复核后保留 `pmt_brand_cost_source`） |
| **合计** | **56** | **41** | −15 |

## §0 对账一 · 需求 → 设计

原 PRD 没有针对"表收敛"的 AC。按规范补临时 AC，来自评审决议。每条 AC 都要能写成一句断言。

| AC | Given / When / Then | 落点 |
|---|---|---|
| AC1 | Given 一次预约触达任务，When 任务投递完成，Then 同一任务同一会员只有一行触达明细，含处理结果、跳过原因、投递号、发送、打开、下单；任务表上无打开数、下单数、下单金额列 | `mbr_reach_log`（吸收 `mbr_reach_recipient`），去掉 `mbr_reach_task` 三汇总列 |
| AC2 | Given 活动发布、定向发券、触达三处都要圈人，When 圈选完成，Then 三处只存快照号，人群内容只在一处读取 | `mbr_brand_audience_snapshot` 为唯一存储；`pmt_activity_version`、`ent_issue_batch`、`mbr_reach_task` 改存 `snapshot_no` |
| AC3 | Given 商家录入一个未注册手机号，When 保存，Then 建平台人档加 `status=LEAD` 的会员，不可触达；该号注册后自动转正。柜台访客的认领凭证保留原协议、不并入 `LEAD`，归属行业库 | 平台人档 + `mbr_member.status=LEAD`；柜台凭证表迁往 `ind_guest_registration` |
| AC4 | Given 某主体选择按门店经营会员，When 打开会员列表，Then 读 `mbr_setting` 的会员范围；`mbr_setting` 与会员表同库读取 | `mbr_setting` 保留，不跨库 |
| AC5 | Given 顾客浏览了某店但没有入会，When 查询归因，Then 不产生归因记录 | 取消 `mbr_store_view`；`mkt_attribution` 不增列 |
| AC6 | Given 一张券预占后确认核销，When 查预占与使用记录，Then 预占的分摊（实例、次数、折扣、累计冲回量）在 `ent_use_intent` 上，预占被释放的操作不产生 `ent_usage`；一张卡券一条使用记录；无单独的核销分摊表 | `ent_use_intent` 吸收 `ent_use_allocation` 的实例号、周期、次数、折扣、累计冲回；`ent_usage` 不变 |
| AC7 | Given 一笔品牌活动成本分摊，When 按行部分退多次，Then 每行成本基数、累计退款进度、重复提交检测都在 `pmt_brand_cost_source`，累计成本冲回不超过原基数；储值消费同样写使用记录 | `pmt_brand_cost_source` 保留 |
| AC8 | Given 储值消费、整退，When 记账，Then 凭证和批次分录在同一事务里同库写入，不跨库 | `sv_voucher`、`sv_entry` 留在 n_member |
| AC9 | Given 评价、内容、专题、美业档案、单位客户，When 查会员营销库表清单，Then 这八张不在其中；每张有明确的目标库 | 见 §2「移出八张的目标库」 |
| AC10 | Given 券的订单行分摊，When 查使用记录，Then 使用记录只存对交易侧行分摊的引用；储值预占保留按批次的分行分摊 | `ent_usage` 去掉行快照；`sv_hold_allocation.items_allocation` 保留 |
| AC11 | Given 一个储值充值档位，When 配置活动，Then 档位是一行 `ent_template` 版本，门店与余额使用范围写 `pmt_activity_scope`；无独立档位表 | `ent_template`、`pmt_activity_scope` |
| AC12 | Given 生日礼券活动（AP006），When 圈选受众，Then 生日从平台人档读取，会员表不存生日 | 平台人档 |
| AC13 | Given 归因的有效期天数与冲突策略，When 读取，Then 按版本与生效期取值，来自配置而非 `mkt_attribution_rule` 表 | 配置（见 §4 风险 R1） |
| AC14 | Given 预置目录 40 + 6 项，When 运营查看活动模板，Then 内容来自随版本发布的种子数据，不在业务库建表 | 种子文件（见 §4 风险 R3） |
| AC15 | Given 商品券核销码，When 顾客出示，Then 码放缓存、有短有效期，缓存丢失只需重新出示，已记录的核销不受影响 | 缓存；核销事实在 `ent_usage` |

**孤立项**

- 没落点的 AC：无。AC13 的"配置"落在哪张表、哪个库，依赖 §4 R1 的结论。
- 挂不上 AC 的设计：§2「旧表去向调整」中 `mkt_store_visit` 的去向变更。原计划并入 `mbr_store_view`，AC5 取消该表后失去目标；见 §4 R4。

## §1 现状与影响面

### 设计层面（本阶段要改）

| 文档 | 改什么 |
|---|---|
| [库/07-会员营销库.md](design/数据库设计/库/07-会员营销库.md) | 表数 56 → 41，分组一览、各节表、跨表说明 |
| [字段/07-会员营销库.md](design/数据库设计/字段/07-会员营销库.md) | 删除被取消、被移出的表，补并入后的列 |
| [01-清单.md](design/数据库设计/01-清单.md)、[03-表名对照.md](design/数据库设计/03-表名对照.md) | 库 07 表数、旧表去向、`pmt_topic` 系列的去向 |
| `docs/technical/design/schema/ddl/07-n_member.sql` | 设计 DDL，按 41 张重排 |
| `deploy/ume/v2-166-release/数据库清单-逐表对账.tsv` | 受影响旧表的处置栏 |
| [会员营销重构任务清单](design/数据库设计/会员营销重构任务清单.md) | D1–D3 里的"56 张"口径改 41 |

### 代码与迁移层面（后续阶段，只列影响面，不是本阶段改）

| 受影响对象 | 引用情况（静态检索，仅作影响面） | 对应决议 |
|---|---|---|
| `mbr_reach_recipient` / `mbr_reach_log` | shop-core、shop-app；迁移 V716、V243、V341 | 触达合并 |
| `mbr_guest_registration` | shop-core 3 处；迁移 V597、V602 | 保留协议，迁出到行业库 |
| `ent_use_allocation` | pay 5 处；迁移 V489 | 并入 `ent_use_intent` |
| `pmt_brand_cost_source` | shop-core、shop-gateway；迁移 V652 | 保留，不动 |
| `mkt_attribution_rule` | shop-core；迁移 V121 | 并入配置 |
| `pmt_preset_template` | shop-core 2 处；迁移 V483 | 改种子 |
| `ent_code_token` | pay、shop-app；迁移 V493 | 放缓存 |
| `rvw_*`、`prd_topic*` | 多模块；迁移 V1、V84、V155、V172、V347 | 移出 |
| `mkt_store_visit`（旧表） | shop-core 5、shop-gateway 2、shop-app、shop-base；迁移 V290、V298、V300、V361 | 去向待定，见 R4 |
| `mbr_store_view`、`cnt_content`、`mbr_customer_profile`、`mbr_organization` | 代码无引用 | 纯设计删除 |

- **已发布且在跑的功能**：触达（V12、T07）、券核销、储值消费与整退。后续任何阶段动它们前，须先说影响范围。
- **已应用的 Flyway 迁移是冻结的**：不得改已有脚本，只能新增。
- **明确不受影响**：储值账户、批次、凭证、批次分录、预占（`sv_account`、`sv_lot`、`sv_recharge`、`sv_voucher`、`sv_entry`、`sv_hold_allocation`）、发行方两张表、活动主表与版本、额度与预留。

## §2 方案

### 契约变更

- **库表（设计层）**：见 L2 与下表。迁移号在实现阶段按执行顺序分配，本文不预占。
- 端点、权限码、i18n、配置项：本阶段不动。配置项仅 AC13 涉及，待 R1 结论。

### 旧表去向调整

评审改变了以下旧表的原处置，对账表要同步：

| 旧表 | 原处置 | 新处置 |
|---|---|---|
| `mkt_store_visit` | 并入 `mbr_store_view` | **待定**（R4） |
| `cnt_post`、`cnt_material`、`cnt_question` | 并入 `cnt_content` | 并入 `cnt_content`，但该表移出本库，随内容域落地 |
| `pmt_recharge_tier` | 待确认 | 并入 `ent_template` 版本行 |
| `pmt_brand_cost_fact`、`pmt_brand_cost_statement` | 并入支付库 `stl_settlement*` | 不变 |
| `mkt_attribution_rule` 对应的现行表 | 保留 | 并入配置 |

### 移出九张的目标库

| 表 | 建议目标库 | 状态 |
|---|---|---|
| `rvw_review`、`rvw_review_like`、`rvw_appeal` | 商品与评价所在域（对账表已标「改归属」） | 待确认库名 |
| `prd_topic`、`prd_topic_goods` | 门店交易库（对账表已标「改归属」） | 待确认 |
| `cnt_content` | 内容社区域 | 待确认库名 |
| `mbr_customer_profile` | 美业行业库 | 待确认 |
| `mbr_organization` | 餐饮行业库或交易库 | 待确认 |
| `mbr_guest_registration` | 行业库 `ind_guest_registration`（11-29 已定） | 已定库，待迁移实现 |

另外，现场 `n_member` 里多出的 `ent_template_scope`、`pmt_topic`、`pmt_topic_goods` 三张，按本设计一并清理。

### P2 实施计划（2026-12-03 核对现行实现后补）

P2 动已发布的触达与核销，已应用的迁移（V243、V341、V489、V652、V716）冻结不改，只新增迁移，并按「先扩展、代码切换、再收缩」分两步，收缩迁移在代码不再读写旧结构之后另发。

**P2-a 触达明细合并（可开工）**

- 迁移（扩展）：`mbr_reach_log` 的 `reach_no`、`sent_at` 改可空，新增 `outcome`（默认 `SENT`，现有行都是已发送）；把 `mbr_reach_recipient` 中 PENDING 与跳过的行补成明细行，已 SENT 的行回写 `outcome`。加 `task_no + member_no` 唯一键之前，先查现有数据有无重复：字段文档写了该唯一键，但 V243、V341 里并没有，只有 `task_no` 普通索引。
- 迁移（收缩，代码切换后）：删 `mbr_reach_recipient`，删任务表 `opened_count`、`ordered_count`、`ordered_amount_minor`。
- 代码：`ReachRecipientMapper` 改读写 `mbr_reach_log`；`ScheduledReachServiceImpl` 候选名单与续跑；`MemberMappers` 里两处汇总计数 UPDATE 删除；`MemberReachServiceImpl` 的任务视图改为按任务号统计明细。
- 要核的点：频次闸按 `entity_no, member_no, scene, sent_at` 查最近发送，`sent_at` 为空的待处理与跳过行不得被算成「最近发过」。
- 测试：`MemberReachFlowTest`、`ReachEffectFlowTest.sentOpenedOrderedCounts`，以及两份测试建表 SQL（`schema-test.sql`、`schema-mysql-test.sql`）。
- 字段文档修正：已投递的结果值是 `SENT`（现行数据如此），此前草稿写成 `DELIVERED`，已改。

**P2-b `ent_use_allocation` 并入 `ent_use_intent`（决议已改，R11 已决）**：预占写分摊的位置改为意图；迁移把 `ent_use_intent` 加实例号、周期、次数、币种、折扣、累计冲回列，回填自分摊表，代码切换后另发收缩迁移删表。涉及 pay 的 `EntitlementUseWriter`、`EntitlementReversalWriter`、`EntitlementQueryServiceImpl`、两个统计 Mapper、`EntReconciliationFactsMapper`、`EntUseAllocationMapper` 及测试建表。待 P2-a 完成后开工。

**P2-c `pmt_brand_cost_source`：复核后保留（R12 已决），无动作。**

**P3 设计（2026-12-03 读代码后，待确认；未改代码）**

*P3-a 人群快照收口。* 读代码发现 TDD 原设想「三处都存 `mbr_brand_audience_snapshot` 的快照号」与现行实现不符，原因有三：

| 位置 | 现状 | 与原设想的冲突 |
|---|---|---|
| `pmt_activity_scope.rule_snapshot` | 存的是**圈选规则**（条件 + 门店范围，`MemberSegmentServiceImpl.Snapshot`），下单时 `matchesRule` 逐人判定 | `mbr_brand_audience_snapshot` 是品牌级**名单**，有过期时间、只能被使用一次；活动要在整个有效期内逐单判定，二者生命周期不同 |
| `mbr_reach_task.audience_json` | 受众项列表（ALL / SEGMENT / TAG 等），预约任务到期时重新选人 | 到期重算要读规则，不是读固定名单 |
| `ent_issue_batch.audience_snapshot` | pay 侧发券批次的受众快照 | 与品牌快照同类，可改存快照号 |

用户 2026-12-03 决定「规则存人群表」。落地方案（待确认）：

1. `mbr_segment` 改为**只增版本行**：加 `version_no`、`is_current`，唯一键 (`segment_no`,`version_no`)；编辑 = 插新版本并翻转 `is_current`，旧版本行不可改。人群列表只读 `is_current=1`。
2. 活动受众行存 (`segment_no`, `segment_version_no`) 取代 `rule_snapshot`；`matchesRule` 按版本读规则。
3. 预约触达任务存受众项里 SEGMENT 项的版本号；非 SEGMENT 项（标签等）本来就是实时条件，保留在 `audience_desc` 的结构化引用里，不另存。
4. `ent_issue_batch.audience_snapshot` 改存 `mbr_brand_audience_snapshot` 的快照号。
5. 迁移：现有 `rule_snapshot` 里的规则无法反推到某个版本号 → 回填时把它**作为新版本行**写入对应人群（内容相同则复用同一版本），再把引用指过去。
6. 影响面：`MemberSegmentServiceImpl`、`MemberQueryPortImpl.matchesRule`、`ActivityVersionServiceImpl`、`ActivityPricingServiceImpl`、`UnifiedOrderActivityPricingServiceImpl`、`ActivityEligibilityPolicy`、`ScheduledReachServiceImpl`/`MemberReachServiceImpl`、pay `EntIssueBatch`，及对应测试建表。动活动定价热路径，须单独评审。

*P3-b `mbr_guest_registration`。* 评审结论（2026-12-03，用户采纳）：它是柜台访客的认领协议（密文联系方式、认领令牌、登记与认领两套幂等键、认领审计、`REGISTERED`→`CLAIMED` 的库内约束），14 个以上集成测试围绕它，**不并入 `mbr_member.status=LEAD`**；`LEAD` 只管商家录入的未注册手机号。同步发现 11-29 已定该表归属行业库 `ind_guest_registration`，故记为「待迁出」，本库仍 41 张、待迁出 9 张。详见[评审](design/数据库设计/访客登记并入人档评审-2026-12-03.md)。迁移到行业库属 P4，不在 P3。

两项都不在本次直接实现；等确认方案后再走 TDD 先行。

### P6 · mkt_ 17 张处置计划（2026-12-03 草稿，待确认）

依据：对账 TSV 处置列 + 对 `backend` 主代码的引用数（只数 Java，不含测试）。18 条 `mkt_` 记录里 `mkt_attribution` 已是设计表，其余 17 张是本期对象。全部在 .61 为 0 行，旧库数据量未查，所以下面的「并入」暂不含数据迁移，进入执行前须取旧库只读快照。

**A 批 · 只有实体、没有 Mapper/Service，零风险（先做）**

| 表 | 现状 | 处置 |
|---|---|---|
| `mkt_quote`、`mkt_quote_revision`、`mkt_request`、`mkt_request_interest` | **更正（12-03）**：原稿称「仅有实体、无读写」有误，它们是在用的求购报价功能（`GroupServiceImpl` 约 30 处、4 个 Controller、`M6cGroupFlowTest`）。门店交易库已有 `rfq_request`、`rfq_request_interest`、`rfq_quote` 与 `RfqMappers`（见 [零售域-旧表新表对照](零售域-旧表新表对照.md)） | 用户决定「保留，改归属」：功能保留，**归属门店交易库，不进会员营销库**。本库不新增表、不删代码；`GroupMappers` 的旧表读写切到 `rfq_*` 由零售域的「切（先修 DDL）」推进；`mkt_quote_revision` 属零售域「先留，或设计补表」 |
| `mkt_attribution_rule` | **更正（12-03）**：在用，`AttributionRuleServiceImpl`、`AttributionServiceImpl`、`FissionInviteServiceImpl`、`OpsGrowthController` 读写 | 保持设计表；是否并入配置表取决于 R1，P5 一并处理 |
| `mkt_content_slot` | **更正（12-03）**：在用，运营端 `OpsContentSlotController`（`/ops/content-slots` 三个端点）、`ContentSlotServiceImpl`、`ContentSlotPortImpl`、`ContentSlotFlowTest`，另有归档种类 | 并入 `prd_topic` 是功能迁移，不是删实体；归属门店交易库，进 C 批排期 |
| `mkt_counter_campaign_fence` | **更正（12-03）**：在用，`CounterCampaignFence` 启动自检、`CampaignPortImpl` 引用，有 `CounterCampaignFenceIT` 与 V603 迁移 | 并入 `sys_sequence` 须先确认其语义（柜台活动归属栅栏，非发号），语义对不上就改为保留，进 C 批评估 |

**A 批结论（12-03）：没有零风险可删的表。** 本批 7 张全部是在用功能，我之前按表名搜 Java 文件、漏掉经实体类名的引用，判断有误。A 批清空，本期不动代码；各表挪到 C 批或 P5。

**B 批 · 旧一代券链路，同一批退役/兼容（依赖券迁移）**

`mkt_coupon`（18 个文件）、`mkt_user_coupon`（8）、`mkt_coupon_issue`（3）、`mkt_fission_campaign`（2，经 `LegacyCouponFenceMapper`）。处置分别是兼容期保留、兼容期保留、退役、并入活动。它们被 `ent_legacy_coupon_*`、`pmt_pay_coupon_projection` 绑在一起，**不能单表动**。需要先有券迁移的退出条件（旧券全部核销或过期），本批只出盘点，不改。

**C 批 · 在用功能，要并入新表（需 TDD 与迁移）**

| 旧表 | 新表 | 代码面 |
|---|---|---|
| `mkt_fission_invite` | `pmt_invite` | `FissionService`、`MpFissionController`、`FissionOutboxConsumer`、`FissionPort`（6 文件） |
| `mkt_group_buy`、`mkt_group_member` | `pmt_group`、`pmt_group_member` | `ActivityPricingServiceImpl`、`GroupExpireJob`、`GroupVOs`、`PmtActivity`（8 文件） |
| `mkt_campaign` | `pmt_activity`（活动类型） | 16 文件，含订单与网关，影响面最大，放最后 |
| `mkt_attribution_log` | 基础能力库统一审计 | 6 文件，含运营端报表 |
| `mkt_store_visit` | 待定（R4） | 9 文件；R4 未决前**不动** |

C 批每一项按 expand → 切代码 → contract 三步各出独立迁移，沿用 P2、P3 的做法，一次只做一项，顺序：拼团 → 裂变邀请 → attribution_log → campaign。

**本期没有可直接动的表（见 A 批结论）**：B 要等券迁移，C 每项各是独立的 TDD。

待确认：
1. ~~报价、求购（4 张）是否保留~~ 已决：保留，归属门店交易库（rfq_*）。
2. `mkt_content_slot` 删实体后，归档种类 `CONTENT_SLOT` 是否同步删除。
3. C 批顺序是否同意。

### P6-C1 · 拼团 `mkt_group_buy`/`mkt_group_member` → `pmt_group`/`pmt_group_member`（2026-12-03 草稿，待确认）

**核对结果：这是纯改名加换库，不是改模型。** 设计列与旧表列一一对应（字段/07 全部标「原有」），无拆并、无字段改义。

| 项 | 现状 | 目标 |
|---|---|---|
| 表名 | `mkt_group_buy`、`mkt_group_member` | `pmt_group`、`pmt_group_member`（n_member 已建，.61 为 0 行） |
| Mapper 句柄 | `GroupBuyMapper`、`GroupMemberMapper` 继承 `BaseMapper`，无标记，落全局扫描即**主库** | 打 `MemberMarketingTableMapper` 标记，并在 `ModuleMapperScanConfig` 为 `marketing.group` 加一条会员营销句柄扫描 |
| 同包 rfq 类 Mapper | `TradeTableMapper` 标记，走交易句柄 | 不动（归零售域，见 P6 更正） |
| 代码改动面 | 2 个实体 `@TableName`；`CoreMediaRefs` 一行；`DataScopeRegistration` 一行；注释里 3 处提到旧名 | 全部指新名 |
| 测试 | `GroupAuditFlowTest`、`GroupNotifyFlowTest`、`M6cGroupFlowTest`、`GroupOrderFlowTest`、`OpsDataScopeFlowTest`，以及 test schema 两份建表 | 随表名改；先改测试再改实现 |

**差异要先定的两点：**
1. 实体有状态 `PENDING`，设计 `status` 说明里只有 OPEN/FORMED/FAILED/CLOSED，需要在设计里补上 PENDING，否则字段说明与代码对不上（设计 varchar(10) 能装下）。
2. `pmt_group_member.uk_group_user (group_no,user_no)` 设计 DDL 是**唯一键**，字段/07 文字写「团号+用户索引」。旧库是否有此唯一键、历史数据是否重复，要查旧库才知道，查之前不加唯一。

**迁移三步（沿用 P2/P3 做法）：**
- expand：脚本 `18-…`，在主库**不动旧表**；n_member 的新表已存在，不需要建。有数据时按列拷贝 `INSERT … SELECT`（.61 为 0 行，旧库行数未查，需只读快照）。
- 切代码：改名 + 句柄标记，测试先行；验证 MySQL 与 H2 两套。
- contract：旧表 drop 另写脚本，放在发布批次决定之后。

**实施记录（2026-12-03，提交 4a003203a）：** 代码与测试已切到 `pmt_group`/`pmt_group_member`，Mapper 走会员营销句柄；设计里补了 PENDING；expand 核对脚本为 `deploy/ume/v2-166-release/18-member-group-expand.sql`（未执行，须旧库只读核对行数与重复）。验证：`GroupOrderFlowTest` 14、`GroupAuditFlowTest` 7、`GroupNotifyFlowTest` 5、`M6cGroupFlowTest` 23、`ArchitectureTest` 27、`MediaRefCoverageTest` 3 全过；`MediaRefCoverageTest` 为旧表 `mkt_group_buy.cover` 加了待 contract 的豁免。`OpsDataScopeFlowTest.reviewQueueIsScopedByMerchant` 失败（`rvw_review.like_count` 写入 NULL），与拼团无关：`RvwReview.likeCount` 为 Integer、测试 schema 的 `like_count` 自 2026-08 起 NOT NULL，`seedReview` 不设该值，实体与 schema 自 8 月后未变（静态判断，未在 HEAD 上重跑）。默认 `@Transactional` 的五个方法已逐个核对（12-03）：只有 `createGroupBuy` 跨库写两处（`openBuyerGroup` 写 `pmt_group` 于 n_member，`groupPickupPort.createForGroup` 写自提点于另一库），且仅在勾了「送到我家」时发生；自提点创建失败会留下一个没有自提点的团（OPEN），目前无补偿，风险低、列为已知。`auditGroup` 两处 `updateById` 是互斥分支、各为单表单语句，`createMerchantGroup` 只有一次 `pmt_group` 插入，`confirmGroupBatch`、`verifyGroupPickup` 不写拼团表，均不受影响。**166 发布依赖：** 166 未把会员营销句柄绑到 n_member、主库也没有 `pmt_group`，下次发 166 前必须先定绑定方案，或把脚本 18 排进发布批次（待用户决定）。

**风险：** 主库与会员营销库是两个数据源，若拼团付款链上有跨库事务，切换后会失去原子性。查过 `GroupJoinPortImpl` 没有 `@Transactional`，`GroupServiceImpl` 的事务边界还要看一遍再动手。

待确认：1. 按此方案做；2. PENDING 补进设计；3. 是否先取旧库只读快照确认行数。

### P6-R2 · 商家活动的规则与范围按发布版本冻结（2026-12-03 用户确认「按版本存」）

**触发**：11ee1ba37 把活动主表、范围、版本 Mapper 切到 n_member 后，商家活动（`ActivityServiceImpl` 那一套，`draft_snapshot` 为空）的范围、人群、组合规则仍读写主库的 `pmt_activity_goods`、`pmt_activity_audience`、`pmt_activity_rule`。新库设计里没有这三张表：字段/07 写明人群与商品「并入 `pmt_activity_scope`」，组合规则「收进 `pmt_activity_version.rule_snapshot`，发布后整体不可变」。81 上「保存商品」回读详情时算限时价（`liveByGoods`）、商家「活动列表」都因此 10500。

**模型**（与统一活动 `ActivityVersionServiceImpl.publish` 同一套表，不另起炉灶）：

| 事实 | 存在哪 | 说明 |
|---|---|---|
| 规则集（组合条件与利益） | `pmt_activity_version.rule_snapshot`，`schema_version=0`（商家活动规则集，区别于统一活动的 1） | JSON 数组：`kind`、`seq`、`ruleType`、`params`；没有组合规则时为 `[]` |
| 适用商品 | `pmt_activity_scope`：`owner_type=ACTIVITY`、`version_no=该版`、`scope_dimension=TARGET`、`scope_kind` GOODS/CATEGORY/ALL | ALL 的 `ref_no` 固定 `*` |
| 适用人群 | 同上，`scope_dimension=AUDIENCE`、`scope_kind` TAG/LEVEL/SOURCE/SEGMENT/NON_MEMBER | SEGMENT 的人群快照引用写 `rule_snapshot`（沿用 P3-a 的版本引用），一行都没有 = 所有人 |
| 当前生效版本 | `pmt_activity.current_version_no` | 读一律按它取；历史版本不删，供对账 |
| 时段、限量、预算、状态 | 仍在 `pmt_activity` 主表列上（字段/07 标「原有」） | 版本行的 `starts_at`/`ends_at`/`schedule_type` 对商家活动留空，避免两处时段不一致 |

**写**：商家活动没有草稿，「保存」即发布。`saveNumbered` 在写主表前，把本次的商品、人群、规则交给新的范围存取层 `MerchantActivityScopes.publish`：与当前版本的规则快照和范围行完全相同则不出新版本（开始后只改结束时间或上限的保存不会产生空版本）；否则新增一版（`version_index` 递增），写范围行，返回新版本号，由调用方随主表一并写入 `current_version_no`。合并标签（`AudienceRefPortImpl.retargetTag`）对每个受影响活动同样发布一版，不改旧版本行。

**读**：范围存取层提供按活动取商品 / 人群 / 规则、按商品号或人群值反查活动，SQL 统一连 `pmt_activity` 并限定 `version_no = current_version_no AND draft_snapshot IS NULL`。调用方 `ActivityServiceImpl`、`ActivityPricingServiceImpl`、`AudienceRefPortImpl`、`SaleGatePortImpl`、`GroupRulePortImpl`、`PeriodPortImpl`、`OpsPromotionServiceImpl` 原来用的 `PmtActivityGoods` / `PmtActivityAudience` / `PmtActivityRule` 降为值对象（去掉 `@TableName`），业务判断不动。

**判别口径收紧**：商家活动有了 `current_version_no` 之后，「是不是统一活动」只能看 `draft_snapshot IS NOT NULL`。`ActivityPricingServiceImpl` 两处（柜台强制效果检查、普通单选择复核）与 `UnifiedOrderActivityPricingServiceImpl.supportsOrdinarySelection` 原来用 `current_version_no` 判，一并改。

**数据**：
- 本机与测试库：Flyway 新迁移把旧三张表按活动回填为第 1 版（规则集 + 范围行）并写 `current_version_no`，旧表不删（contract 另做）。
- .61：脚本 22 回填 n_member 的 5 个商家活动（均 PAUSED/ENDED）：`ai_shop_ume.pmt_activity_goods` 2 行、`pmt_activity_rule` 4 行、人群 0 行；没有旧行的活动也补一版空规则集，使「有主表就有当前版本」成立。执行前出 SQL 请用户批准。

**测试先行**：新增 `MerchantActivityVersionTest`（保存出第 1 版并写当前版本号；规则不变的再保存不出新版；改商品出第 2 版、旧版本行不变；按商品反查只认当前版本；合并标签出新版）；`ActivityChainMapperRoutingTest` 把新句柄纳入会员营销句柄检查；改写直接插旧表的测试夹具（`CheckoutPricingFlowTest`、`ManualCounterDiscountIT`、`CampaignGoodsOwnershipTest`、`PosActivityQuoteTest` 等）改走存取层。验收：活动、限时价、集单、拼团、受众相关场景测试在 MySQL 通过；部署 81 后由 pocket 复测保存商品、改价、库存、规格绑定与活动列表。

**实施记录（2026-12-03）**：新增 `MerchantActivityScopes`、`MerchantScopeRow`；三个旧 Mapper 删除，三个实体去掉 `@TableName`；Flyway `V732__merchant_activity_versions.sql`（放宽版本表四列 + 回填）；测试建表同步放宽四列并重新生成 MySQL 版；.61 回填脚本 `deploy/ume/v2-166-release/22-member-merchant-activity-versions.sql`（未执行，待批准）。测试（MySQL）：`MerchantActivityVersionTest` 4、`ActivityChainMapperRoutingTest`（新增退役检查）、`ArchitectureTest` 27 及活动、限时价、集单、拼团、受众、标签相关 30 余个类全部通过；`StoreCampaignFlowTest` 三条老模型门店满减算价用例按合并 TDD 第②步改为「老活动不再算价」一条。未跑：`CheckoutPricingFlowTest`（需原生 MySQL 与 `checkout.test.native=true`，夹具已改走存取层）；`ManualCounterDiscountIT`、`CounterCampaignFenceIT` 仍插旧表，测的是已下线的柜台老模型，本来就因环境断言失败，随合并第④步处理。`BizDashboardAndReviewFlowTest` 12 条失败为 `rvw_review.tenant_no` 无默认值，与本项无关。

**不在本项**：`pmt_apply`、`pmt_activity_budget`、`pmt_period`、`pmt_enrollment_goods` 在新库同样缺表，属下单与报名链路，另列；它们不影响保存商品与活动列表。

### P6-Q · `pmt_quota` 拆出订单事务，名额与预算进会员营销库（2026-12-03 草稿，用户确认「先拆」，方案待确认）

**为什么要拆。** `UnifiedOrderActivityPricingServiceImpl.commit` 在订单提交的主事务里（`MANDATORY` + `transactionManager`）同时做：锁活动头 `pmt_activity`、锁并扣 `pmt_quota`（预算与人次，`PmtActivityBudgetMapper`/`PmtActivityParticipantMapper`/`UnifiedOrderActivityAccountingMapper`）、写 `pmt_apply`、写品牌成本与效果投影。会员营销库与主库是两个数据源，没有共同事务，`pmt_quota` 一旦切走，这几步不能再靠一个事务回滚。

**11ee1ba37 遗留的同类问题（先记账）。** `ActivityMapper` 已切会员营销句柄，但 `commit`/`release` 里 `heads.selectOne(... FOR UPDATE)` 仍在主事务里执行。句柄与主库是不同数据源时，会员营销连接没有事务，`FOR UPDATE` 随语句结束即释放，「头锁串行化重试」失效。同一数据源（H2、166 未绑句柄）时一切正常，所以现有测试看不出来；81 上因 `pmt_quota` 不存在，提交本来就失败，也掩盖了它。

**方案：预留台账 + 补偿。**
1. 新增 `ActivityQuotaService`（会员营销库自己的事务，`memberMarketingTxManager`），对外三个操作：`reserve(activityNo, userNo, sourceKey, amount)`、`confirm(sourceKey)`、`release(sourceKey)`；`sourceKey = 子订单号 + 活动号`，**幂等**：同键重复调用返回同一结果。
2. 台账用设计里已有的 `pmt_reservation`（会员营销库，`PmtActivityReservation`），不新增表：`reserve` 在一个会员营销库事务里同时写预留行（HELD）并加 `pmt_quota` 的 held；`confirm` 转 USED；`release` 退回。
3. 订单提交流程改成：先 `reserve`（独立提交）→ 主事务里写 `pmt_apply`、品牌成本、效果投影 → 主事务提交后 `confirm`；主事务回滚（`afterCompletion` 为 ROLLED_BACK）时 `release`。头锁改为在会员营销库自己的事务里取，`reserve` 内部完成，不再依赖主事务。
4. 取消订单：`release(PmtApply)` 先在主事务里标 `reverted_at`，再调 `ActivityQuotaService.release`；会员营销库侧按 `sourceKey` 幂等。
5. **崩溃窗口**（`reserve` 已提交、主事务未提交且进程挂了）：HELD 超时（默认 30 分钟）且主库没有对应 `pmt_apply` 的预留行，由对账任务释放。对账任务读 `pmt_apply`（主库）与 `pmt_reservation`（会员营销库）两边，不跨库事务。
6. `pmt_apply` 本阶段**留在主库**：它是订单侧的「已应用活动」记录，被券核销、分摊、订单展示等十几处读写；设计里归 `ent_usage` 的并入是另一件事，不与本阶段绑。

**不在本阶段：** `pmt_apply` → `ent_usage` 并入；券链路（`CouponRedeemServiceImpl`、`CouponAllocServiceImpl`）对 `pmt_apply` 的读写保持不变。

**测试（先写）。**
- `ActivityQuotaServiceTest`：`reserve` 超额被拒；同 `sourceKey` 重复 `reserve` 幂等；`confirm`/`release` 幂等；`release` 后可再 `reserve`。
- 两数据源的事务测试（不是 H2 同源）：`reserve` 成功后主事务回滚 → 名额与预算回到原值；主事务提交 → USED。
- 并发：同一活动并发 `reserve`，预算不超卖（验证头锁在会员营销库事务内生效）。
- 对账任务：构造「只有预留行、没有 `pmt_apply`」，超时后被释放；有 `pmt_apply` 的不动。
- 回归：`UnifiedOrderActivityTransactionTest`、`ActivityItemQuotaCommitTest`、`ActivityParticipationTransactionTest`、`ComboActivityFlowTest` 等 `pmt_quota` 相关场景在新流程下仍通过。

**待确认：** ①预留行复用 `pmt_reservation`：已核对，`PmtActivityReservation` 本就有 `sourceKey`、`quotaUnits`、`budgetMinor`、`status`、`deadline`，现只被 `ActivityParticipationServiceImpl` 用于参与活动的预留，语义同类，可复用；用 `reservationType` 区分订单侧预留；②HELD 超时取值；③`ActivityParticipationServiceImpl` 的人次预留（用户参与活动）是否同样走 `ActivityQuotaService`。

**实施记录（2026-12-03）。**
- 新增 `ActivityOrderQuota`（`promotion/service/impl`）：`reserve`/`reverseApplied`/`recoverPending`，台账用 `pmt_reservation`，`reservation_type='ORDER_ACT'`，键为租户+活动+子订单的摘要，同键幂等。与会员营销库共用主事务管理器时直接加入订单事务，否则独立事务提交，靠完成回调补偿。
- `PmtActivityBudgetMapper`、`PmtActivityParticipantMapper`、`UnifiedOrderActivityAccountingMapper` 已路由到会员营销句柄；订单提交与取消改走 `ActivityOrderQuota`，头锁只在能共用主事务时才在主事务里取。
- 同一单重试进来、前一次还没收尾（2026-12-24 补）：重试把台账接过去，`version` 加一；前一次回滚后的收尾看到版本变了就不动，名额归重试那一次。接手的也失败时先问订单成没成，成了就确认，没成才退。不加列。
- 对账任务：`ActivityReservationRecoveryJob` 同时调用 `ActivityOrderQuota.recoverPending`，有未撤销的 `pmt_apply` 就确认，没有就释放；取消订单时先还名额再标记撤销，名额侧幂等。
- **实施中发现的一处与方案不同：** `ActivityParticipationServiceImpl`（充值参与）切到会员营销事务后，调用方（充值意向，主事务）回滚时名额不会跟着回滚。Spring 在不同事务管理器之间会把调用方的完成回调挂起，所以回调必须在会员营销事务**返回之后**注册。现在 `reserve` 拆成「会员营销事务内预留」与「调用方回滚时 `abandon`：删除预留行并还名额，同一原请求可重试」。`ActivityParticipationService` 接口新增 `abandon`。
- 未绑句柄时会员营销句柄落在支付域那一组（`payTxManager`，另一个连接池、同一个库），所以**默认配置下它与主事务也是分开的**；H2 回归因此走的是补偿路径，不是共事务路径。
- 测试：`ActivityOrderQuotaTest`（幂等、超额、个人上限、取消只还一次、旧 apply 无台账时回退、对账）；`ActivityOrderQuotaSeparateDatabaseTest`（会员营销句柄绑到另一个 H2 库：订单回滚后名额退回，提交后确认）；`ActivityChainMapperRoutingTest` 加入三个 Mapper；原 `UnifiedOrderActivityAccountingTest`、`BrandOrderActivityConsumerTest` 改为校验与台账的交互。H2 上 100 项相关测试通过。
- **没做：** MySQL 上两个真实库的验证（本机没有起专用测试库，未碰其他会话的容器）；`ActivityVersionServiceImpl`、`ActivityGovernanceServiceImpl` 的事务管理器仍为主库，它们与 `pmt_command_dedup`（二十余处共用）同事务，要和命令去重表的归属一起处理；`pmt_apply` 并入 `ent_usage`。

### P6-M1 · 会员域 Mapper 切会员营销句柄（2026-12-03 草稿，用户确认「先做 D1 再发布 166」，方案待确认）

**盘点。** 会员域的写入集中在 `member/service/impl` 六个 Service（共约 25 处 `@Transactional`，全是主事务管理器），调用方是 Controller 与 pay 桥接层（`StoredValueMemberSelectionService`、`ScopedStoredValueMemberService`），**没有订单事务里的写入**，所以不存在 pmt_quota 那种和订单同事务的耦合。会员 Service 只用会员自己的 Mapper，不写主库其他表。

**列核对（以字段文档 07 为目标契约，不用 ddl/07，它落后于字段文档）。**

| 表（实体） | 实体比文档多 | 文档比实体多 | 结论 |
|---|---|---|---|
| `mbr_member` | 无 | has_recharge、last_consume_at、last_recharge_at、scope_no、scope_type、shared_profile | 可切；DDL 里这些列均可空 |
| `mbr_member_source`、`mbr_member_tag`、`mbr_tag`、`mbr_segment`、`mbr_setting`、`mbr_reach_log` | 无 | 无 | 可切 |
| `mbr_store_profile`（`MbrMemberStore`） | 无 | advisor_actor_no、last_seen_at、legacy_member_store_id、remark | 可切；字段文档已并入 order_count 等指标列，只是 ddl/07 没跟上，**需补 ddl/07**；DDL 里 `store_profile_no`、`customer_no`、`first_seen_at` 为 NOT NULL，要核对代码插入时是否都填了 |
| `mkt_attribution` | 无 | rule_version_no | 可切 |
| **`mbr_reach_task`** | **audience_json、opened_count、ordered_count、ordered_amount_minor** | audience_fact_ref | **不可直接切**：n_member 表没有这四列，而 `ScheduledReachServiceImpl`、`MemberReachServiceImpl` 仍在写 `audience_json`；后三列由脚本 16 contract 删除，前一列要先改成写 `audience_fact_ref` |

**分两批。**
- **D1a**（本批）：`MemberMapper`、`MemberStoreMapper`、`MemberSourceMapper`、`SettingMapper`（含 `mbr_level_rule` 的 `activeGradeVersion`）、`TagMapper`、`MemberTagMapper`、`SegmentMapper`、`AttributionMapper`。做法同活动链：打 `MemberMarketingTableMapper` 标记（`MemberMapper` 带注解 SQL 的用 `MemberMarketingSqlMapper`），加入扫描清单，六个 Service 与 `AttributionServiceImpl` 的 `@Transactional` 改成会员营销事务管理器，`member/mapper` 里混着的待迁出 Mapper 不动。
- **D1b**（下一批）：`mbr_reach_task` / `mbr_reach_recipient` / `mbr_reach_log` 及 `ReachRecipientMapper`、`MemberReachServiceImpl`、`ScheduledReachServiceImpl`：先把受众改写 `audience_fact_ref`（人群快照），去掉 `audience_json` 读写，再切句柄。

**不动：** `MemberGuestRegistrationMapper`（待迁出 n_industry）、`MemberIdentityTicketMapper`（`mbr_identity_ticket` 不在设计 41 张内，旧结构）。

**风险与处理。**
- 会员 Service 的读会 join `mbr_store_profile`、`mbr_member`（同库，没问题），但 `MemberCodeResolveServiceImpl` 等还读主库的用户表；跨库读没有事务但无需事务，保持。
- pay 桥接层从自己的事务里调会员 Service：被调方会开自己的会员营销事务，调用方回滚时会员侧已提交。**逐个核对这两处调用**是不是在调用方事务内写入，若是，要么调整调用顺序，要么用 abandon 式补偿。

**测试（先写）。**
- `MemberMapperRoutingTest`（静态，同 `ActivityChainMapperRoutingTest`）：D1a 的 Mapper 只命中会员营销句柄，`MemberGuestRegistrationMapper`、`MemberIdentityTicketMapper` 不命中。
- `MemberSeparateDatabaseTest`：会员营销句柄绑到另一个 H2 库，跑会员加入、来源写入、标签、分群的读写路径，验证两个库下仍通。
- 回归：现有会员、标签、分群、等级、储值会员选择相关的场景测试。

**待确认：** ①`mbr_store_profile` 的 ddl/07 是否由我补齐；②pay 桥接层两处调用的处理方式（待核对后写入）。

**实施记录（D1a，2026-12-03）。**
- 路由：`MemberMapper/MemberStoreMapper/MemberSourceMapper/SettingMapper/TagMapper/MemberTagMapper/SegmentMapper` 与 `AttributionMapper` 改继承 `MemberMarketingTableMapper`，`ModuleMapperScanConfig` 扫描包加入 `member.mapper`、`marketing.attribution.mapper`；`ReachTask/ReachLog` 留给 D1b，`MemberGuestRegistration/IdentityTicket/AttributionLog` 不动。
- 事务：会员、标签、分群、受众、归因 5 个 Service 的 `@Transactional` 全部指向 `memberMarketingTxManager`。
- `mbr_tag_merge_log` 退役：合并标签改写基础能力库统一审计（动作码 `MEMBER_TAG_MERGE`），删除 `MbrTagMergeLog`、`TagMergeLogMapper`。
- 跨事务：`OrderServiceImpl` 支付后的 `memberEventPort.onOrderPaid` 改为 `AfterCommit.runOutsideTransaction`（订单提交后执行，失败仅记日志，夜间全量重算兜底，`onOrderPaid` 按子单号幂等），回滚的订单不在会员库留指标。pay 桥接层两处只读会员 Service，无跨库写入问题。
- `ddl/07-n_member.sql` 的 `mbr_store_profile` 补齐并入列（member_no、entity_no、legacy_member_store_id、首末单时间、订单数、消费额、近 90 天、level、is_first_store）及唯一键 uk_3、uk_4，与字段文档一致。
- 测试：`MemberMapperRoutingTest`（3）、`MemberSeparateDatabaseTest`（会员库绑第二个 H2，数据只落该库）；会员/标签/分群/触达/范围/等级/储值选择/架构回归 88+ 项通过。
- 已知取舍：归因报告日志（主库 `mkt_attribution_log`）在会员事务之外写入，失败时可能有日志无归因行。

**实施记录（D1b，2026-12-03）。**
- 用户确认：触达任务的受众冻结**保留 `audience_json` 列**（商家触达的受众是条件不是名单，不进品牌人群快照）；字段文档与 ddl/07 同步改，`audience_fact_ref` 保留不用。
- 路由：`ReachTaskMapper`、`ReachLogMapper` 改继承 `MemberMarketingTableMapper`；`ReachRecipientMapper`（注解 SQL，操作 mbr_reach_log）打 `MemberMarketingSqlMapper`，`ModuleMapperScanConfig` 的注解 SQL 扫描加入 `member.mapper`。至此 `member.mapper` 里除访客登记、身份票据外都在会员营销库。
- 事务：`MemberReachServiceImpl.send` 与 `ScheduledReachServiceImpl` 的 TransactionTemplate 改用会员营销事务管理器；`MbrReachTask` 去掉代码不用的 opened/ordered 三个计数字段（效果仍由触达日志现算）。
- 补列脚本：`deploy/ume/v2-166-release/23-member-reach-task-expand.sql`（n_member.mbr_reach_task 加预约触达列与 audience_json，**未执行**）。
- 取舍：站内信在主库、触达明细在会员营销库，两边不共事务。`send` 先发站内信再写明细，写明细失败时站内信已发出而无触达记录（频次闸看不到）；预约任务 `deliverNext` 同理，失败后下一轮可能重发。窗口仅为写库异常，不另建补偿，已知。
- 测试：`MemberMapperRoutingTest` 触达三个 Mapper 归会员营销句柄；`MemberSeparateDatabaseTest` 新增触达发送只落会员营销库；触达流程、效果、架构回归通过（ReachEffect 9、MemberReachFlow 11、Architecture 27）。

**C 阶段验证记录（2026-12-03，本机测试专用 MySQL 9.7 双库）。**
- 测试：`MemberMarketingMysqlDualDatabaseTest`（`SHOP_TEST_DB=mysql`，会员营销句柄绑到测试自建的第二个 MySQL 库；H2 下跳过）5 项全过：名额与订单不同事务；订单回滚后名额退回、台账 RELEASED；订单提交后台账 COMMITTED；**30 个并发抢 5 个名额，恰好 5 个成功，已用与预算（500）不超、台账 COMMITTED 5 行**；会员、触达任务与日志只落会员营销库，主库为 0。
- 未覆盖：活动版本发布、报名、拼团在 MySQL 双库上的路径；81 现网核对（C4，缺表由商品订单域补）。
- 环境：测试专用 MySQL 的内存盘被 263 个残留 `shopt_` 库占满（建表报 SDI 错误）。`reset` 只删库不收缩系统表空间，必须 `down` 再 `up` 重建容器。

**实施记录（D2，2026-12-03）。**
- 用户确认：`pmt_command_dedup` **在 n_member 另建一份**（设计清单原定「不建表」，改为暂留技术表）；主库那份与 `ActivityCommandDeduplicator` 不动，仍服务十几个未迁移的服务，两边指令类型不重叠。
- 代码：防重逻辑抽到包内基类 `CommandDedupSupport`；`ActivityCommandDeduplicator`（主库，MANDATORY 主事务）与新增 `MemberActivityCommandDeduplicator`（`MemberCommandDedupMapper`，MANDATORY 会员营销事务）各自实现存取。`ActivityVersionServiceImpl`（发布、状态变更）与 `ActivityGovernanceServiceImpl`（强制停止）改用会员营销防重器与事务管理器。
- 草稿保存：编号预留与绑定仍在主库事务里，草稿本体用会员营销事务包在里面（`TransactionTemplate`）。已知取舍：会员营销事务先提交、主库编号绑定后提交，极端情况下草稿已存在而编号绑定未落（展示无单据号），不另做补偿。
- 补列脚本 `24-member-command-dedup.sql`（建表，未执行）；ddl/07 与字段文档补 `pmt_command_dedup`；发布清单同步。
- 测试：`MemberCommandDedupSeparateDatabaseTest`（防重只落会员营销库；回滚不留占位；提交后重试原样返回；不在会员营销事务内拒绝）；`ActivityChainMapperRoutingTest` 加路由断言；活动、储值、订单活动相关回归 100 余项通过。

**C 阶段补验（2026-12-03）。** 测试定制器加开关 `SHOP_TEST_MEMBER_DB=separate`：会员营销句柄绑第三个 MySQL 库（同一份建表脚本）。活动、报名、拼团等 9 个流程测试类原先用主库 `JdbcTemplate` 直接读写会员营销表，改为走会员营销句柄（未绑时即主库）；66 例在 MySQL 双库与 H2 上都通过。

### P6-I · 门店码核销票据 `mbr_identity_ticket` → 平台 `auth_ticket`（2026-12-03，用户确认「不补列、去掉门店会员复核」）

**背景。** 81 主库 n_base 没有 `mbr_identity_ticket`，会员码签发、扫码识别、选顾客在 81 上报表不存在。设计清单把它并入平台基础库 `auth_ticket`（身份票据统一）；用户确认不补旧表，直接改到新去处。

**列核对（以 `ddl/01-n_platform.sql` 的 `auth_ticket` 为契约）。** 旧表的 ticket_hash、purpose、user_no、customer_no、entity_no、store_no、actor_no、actor_realm、actor_kind、source_ticket_hash、issued_at、expires_at 都有对应列；**`operator_scope_type`、`brand_scope_revision`、`scope_member_no`、`issuer_no` 四列没有**（后者代码不写）。`purpose` 为 varchar(16)，放不下 `CUSTOMER_REFERENCE`（18）、`CUSTOMER_SELECTION`（18）。

**方案（契约不变）。**
- 用途值：会员码 `MEMBER_CODE` 不变；顾客引用与选顾客两种合并为设计取值 `CUST_REF`（查票时本来就把两种当同一种，行为不变）。
- 去掉门店会员复核：选门店会员（`selectScopedCustomer`）签发时仍校验会员状态与范围，但票据上不再记范围类型、品牌范围版本、门店会员号，取用时（`requireReference`）也不再复核这三项。**已知取舍**：引用有效期 2 分钟内，若会员被停用或品牌范围调整，收银仍可用这张引用识别顾客。
- 路由：`MbrIdentityTicket` 改映射 `auth_ticket`，`MemberIdentityTicketMapper` 改继承 `PlatformTableMapper`，平台句柄扫描加入 `member.mapper`；`MemberCodeResolveServiceImpl` 的写事务改平台事务管理器（票据只在平台库写，会员与人档只读）。
- 数据范围登记 `mbr_identity_ticket` 改为 `auth_ticket`；`known-legacy-table-names.txt` 删除该行。旧表不删、不迁数据（票据最长 2 分钟有效）。
- 不需要补列脚本：81 的 `auth_ticket` 已随登录票据在用。

**测试（先写）。** 平台路由静态断言（`MemberIdentityTicketMapper` 只命中平台句柄）；会员码签发、识别、选顾客、守客认领的场景测试改查 `auth_ticket`、用途 `CUST_REF`；删去门店会员复核的断言。

**实施记录（2026-12-03）。** 按上述方案改完；`PlatformTableAccessTest` 把 `MbrIdentityTicket` 按文件登记为平台代码（同 `SysOpsStaff`）。`MemberCodeResolveFlowTest` 的测试用户号原为 41 位，超出 `auth_ticket.created_by` 的 32 位，改为符合真实长度。通过：`MemberMapperRoutingTest`、`MemberScopeReferenceTest`、`PlatformTableAccessTest`、`DesignTableNameTest`、`ArchitectureTest`、会员码签发与识别（H2 与 MySQL）、储值选会员、卡券模板等。不改代码也失败的已有问题，与本项无关：`PlatformSchemaGapTest`（`mch_store` 缺列）、`MemberBrandHttpFlowTest`、`StoredValueMemberRechargeHttpFlowTest`（10409），以及 MySQL 上的 `BrandStoredValueHttpSelectionTest`。

### P6-A · 归因留痕与归因规则进会员营销库（2026-12-03，用户确认「放进会员营销库」）

**背景。** 81 主库没有 `mkt_attribution_log`、`mkt_attribution_rule`。设计清单原把留痕并入基础能力库统一审计，但运营端门店获客看板（`StoreVisitServiceImpl.funnelGroups`）对留痕按主体、门店分组做去重计数，统一审计把这些放在 JSON 里，做不了。规则表清单定为会员营销库保留表，但 ddl/07 与字段文档漏了。

**方案。** 两张表按现行结构进 n_member（设计清单、ddl/07、字段文档同步）；`AttributionLogMapper`、`AttributionRuleMapper` 改继承 `MemberMarketingTableMapper`，`AttributionRuleServiceImpl` 写事务改会员营销事务管理器。归因与留痕从此同库同事务，D1a 记下的「有留痕无归因」取舍随之消除。建表脚本 `27-member-attribution-tables.sql`（只写不执行）。规则表「每行一版」仍留待 P5。

**测试。** `MemberMapperRoutingTest` 两个 Mapper 归会员营销句柄；`MemberSeparateDatabaseTest` 归因留痕只落会员营销库；归因轨迹（`OpsGrowthFlowTest`）、获客看板（`StoreAcquisitionFlowTest`）、会员入会在 H2 与 MySQL 双库上通过。

### P6-F · 裂变迁入 `pmt_activity` 与 `pmt_invite`（2026-12-03，用户确认「补列，奖励先接旧券」）

**背景。** 81 主库没有 `mkt_fission_campaign`、`mkt_fission_invite`。设计清单：活动并入 `pmt_activity`（作为一种活动），邀请改存会员营销库 `pmt_invite`。

**列核对。** `pmt_activity` 设计已有裂变用的 `inviter_reward_count`、`invitee_reward_count`，但现行实体与测试库没有；`invited_count`、`converted_count` 不用（计数一直从邀请台账现算）。`pmt_invite` 缺 `tenant_no`、`device_id`、`phone_tail`、`is_new_user`、`reward_error` 五列（用户确认补），并缺「同一活动同一被邀请人」唯一键（现行防重复发奖靠它，一起补）。

**方案。**
- 活动：一行 `pmt_activity`，`owner=PLATFORM`、`entity_no=PLATFORM`、`trigger_type=FISSION`（与 GROUP、CUTOFF 一样用触发类型区分活动种类；实体尚无 `activity_type`）、`benefit_type=COUPON`、`benefit_ref`=旧券模板号、两个奖励份数；启用 = `RUNNING`，停用 = `PAUSED`，新建 = `DRAFT`。单据号改按 `PMT/pmt_activity` 绑定。
- 隔离：平台活动列表（运营端 `opsList`、商家端 `forMerchant`）排除 `FISSION`。下单计价只经报名行命中平台活动，裂变没有报名，不会进计价。
- 邀请：新实体 `PmtInvite`（会员营销句柄）。状态取值：发奖成功 `REWARDED`；发奖失败 `INVITED` 并记 `reward_error`；非新客 `INVALID`、`invalid_reason=NOT_NEW_USER`。首单回填 `qualify_order_no`、`qualified_at`（只填空的那行）。邀请计数、转化计数仍从台账现算。
- 奖励：继续调旧券 `CouponService.grantTo`（主库），等旧券链迁移时再换。旧券围栏的「被裂变活动引用数」原是主库一条跨表 SQL，改为经 `FissionPort.couponReferences` 查会员营销库后相加。
- 事务：启停、首单回填用会员营销事务管理器；记一次邀请仍在编号事务（主库，发券）里，邀请行单写会员营销库。已知取舍：券已发出而邀请行写入失败时，同一被邀请人重试会再发，窗口仅限写库异常。
- 库结构：主库与测试库由 Flyway `V734` 给 `pmt_activity` 加两列、建 `pmt_invite`；线上 n_member 由 `28-member-fission-expand.sql` 做同样的事（列已在则跳过），只写不执行。旧表不删、不迁数据（联调阶段）。

**测试。** 裂变活动保存、启停、C 端「我的邀请」、邀请落台账与发奖、非新客不发奖、首单回填、旧券围栏计数；路由断言 `InviteMapper` 归会员营销句柄；平台活动列表不含裂变。

**实施记录（2026-12-03）。**
- 代码：`PmtActivity` 加 `TRIGGER_FISSION` 与两个份数字段；新实体 `PmtInvite`、`PromotionMappers.InviteMapper`（会员营销标记）；`FissionServiceImpl`、`FissionInviteServiceImpl`、`InvitationDocumentNumberReservationAdvisor`、`FissionPortImpl` 改读写 `pmt_activity`/`pmt_invite`；删除 `MktFissionCampaign`、`MktFissionInvite` 与两个旧 Mapper。平台活动 `opsList`、`forMerchant`、`requirePlatform` 排除 FISSION。旧券围栏 `legacyProgramReferences` 去掉裂变子查询，改为主库旧活动数 + `FissionPort.couponReferences`（`ObjectProvider` 注入，避免与裂变服务循环依赖）。
- 与方案的一处偏差：**启停仍用主库事务**。旧券围栏 `requireWritable` 要求已有主库事务（MANDATORY），改用会员营销事务管理器后启用直接报错；活动行是单行更新，围栏通过后才写。首单回填用会员营销事务管理器。
- 设计的「邀请编号唯一」暂不建：现行不发邀请编号（`invite_no` 为空），唯一键只建活动 + 被邀请人。
- 库结构：Flyway `V734`；另补 `V735` 建 `pmt_group`、`pmt_group_member` —— P6-C1 只在测试库结构里手改了表名、没有迁移，`V733` 删旧表后按迁移重新生成测试库结构会丢这两张表。生成器 `gen-test-schema.py` 同时修正：删表时一并丢掉此前写该表的种子语句（`V347` 改 `mkt_group_buy` 图片域名的 UPDATE 会在建库时撞上不存在的表）。`known-legacy-table-names.txt` 去掉 `mkt_fission_*` 两行。线上脚本 `28-member-fission-expand.sql`，只写不执行。
- 验证（本人 worktree，基于 14fcde697）：H2 上 `OpsGrowthFlowTest`（7）、`FissionMineFlowTest`（4）、`LegacyMktCouponCompatibilityFlowTest`（3）、`InvitationDocumentNumberReservationAdvisorTest`、`LegacyCampaignNumberingTest`、`MemberMapperRoutingTest`、`PlatformTableAccessTest`、`DesignTableNameTest`、`SchemaDriftTest`、`MapperSmokeTest`、`GroupOrderFlowTest`、`GroupAuditFlowTest`、`PlatformActivityReleaseTest` 全过；MySQL + 独立会员营销库（`SHOP_TEST_MEMBER_DB=separate`）上裂变三组、`GroupOrderFlowTest`（14）、`PlatformActivityReleaseTest`、`MapperSmokeTest`、`MemberMarketingMysqlDualDatabaseTest`（5）全过。

### 实施顺序

| 阶段 | 内容 | 依赖 |
|---|---|---|
| P0 | 更新 §1 列出的设计文档与设计 DDL，表数统一为 41，对账表同步 | 本 TDD 确认 |
| P1 | 纯设计删除的四张：`mbr_store_view`、`cnt_content`、`mbr_customer_profile`、`mbr_organization`，无代码引用，随 P0 完成 | P0 |
| P2 | 触达合并、`ent_use_allocation` 并入 `ent_use_intent`：各自新增迁移与代码，先扩展、切换、再收缩，每步可回退 | R2 |
| P3 | 人群快照收口（P3-a 已完成）；访客登记复核（P3-b 已结论：保留协议、迁出行业库） | 已完成 |
| P4 | 九张移出，配合目标库设计 | 目标库确认 + ADR |
| P5 | 低优先级三项：归因规则、预置目录、核销码 | R1、R3 |

每阶段单独验收，不跨阶段合并提交。

## §3 选型

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A 一次收敛到 41 张 | 设计统一，对账表只改一次 | 动面大，需分阶段落地 | 采用设计一次到位，落地分阶段 |
| B 先只做无风险的四张纯设计删除 | 零风险 | 剩余重复继续存在，口径仍不统一 | 作为 P1，不作为终点 |
| C 保持 56 张，只在说明里标注重复 | 不动 | 重复事实继续散在多处，后人会再建一份 | ❌ 不采用 |

不可逆部分（九张表离开本库，目标库归属）另开 ADR。

## §4 风险与待决

| # | 风险 | 影响 | 缓解 |
|---|---|---|---|
| R1 | AC13 并入配置与评审第 4 项理由矛盾：`sys_setting` 在 n_common、无主体维度、无版本与生效期 | 归因规则读取可能跨库，或丢版本语义 | 先确认配置侧能否支持版本与生效期、归因读取是否接受跨库；做不到则 `mkt_attribution_rule` 回退为保留（表数变 42） |
| R2 | `ent_use_allocation` 并入的前提是一张卡券一条使用记录 | 如果存在一次核销同时用多张卡抵同一项，并入会丢信息 | 并入前用 U13、U16 场景逐条核对；有反例则回退 |
| R3 | 预置目录改种子数据后，运营无法在线编辑这 46 项 | 目录变更要随版本发布 | 确认运营是否需要在线维护；需要则回退为保留 |
| R4 | `mkt_store_visit` 现有 10 余处引用，取消 `mbr_store_view` 后没有承接 | 到店、浏览统计、归因相关读写失去落点 | 决议：浏览不进归因。需另定这批读写是退役还是迁到别处，**没定之前，不得下线 `mkt_store_visit`** |
| R5 | 已核对：储值消费写 `ent_usage`（`asset_kind=STORED_VALUE`）；`pmt_brand_cost_source` 已保留，本项不再阻塞 | — | — |
| R6 | 核销码放缓存后，缓存丢失 | 顾客需重出示 | 核销事实以 `ent_usage` 为准；码只做取证与防重放 |
| R7 | 九张表中八张的目标库尚未确认（访客登记已定行业库） | P4 无法开工 | 各域责任人确认库名后补 ADR |
| R9 | 人群快照只留一套后，`mbr_reach_task.audience_json`、`pmt_activity_scope.rule_snapshot`、`ent_issue_batch.audience_snapshot` 已在字段文档改为只存快照号。预约任务到期要重新选人，条件的来源须明确 | 条件若不在快照里，到期重算无依据 | 到期重算读 `mbr_segment.rule_json`（人群条件）；快照冻结当次结果。P3 设计已出（见 §2「P3 设计」），待确认 |
| R10 | 设计 DDL 与字段文档在 14 张表上存在列级差异（DDL 来自 11-29 的现场结构，字段文档是目标设计），P0 未处理 | P4 前需决定以谁为准 | 列级对齐另排；表级集合已一致 |
| R11 | 已决（2026-12-03）：`ent_use_allocation` 与意图同生命周期，改并入 `ent_use_intent`，不并入 `ent_usage` | — | AC6、字段文档、DDL 已同步 |
| R12 | 已决（2026-12-03）：`pmt_brand_cost_source` 保留。现行实现用它冻结行成本基数、逐次退款进度和重复提交检测，来源键是订单而非使用记录 | 表数 41；R1 若回退则 42 | AC7、库/07、字段文档、DDL、对账表已同步 |
| R8 | `n_member` 现场与设计 DDL 当前有 11 张表缺失 | 收敛与补表同时进行，易搞错基线 | 补建（见[审计](design/数据库设计/会员营销数据库审计-2026-12-03.md)）以本 TDD 收敛后的 40 张为准，不再按 56 张补 |

## §5 对账三 · 实现 → 需求（测试）

实现尚未开始。下表是计划的验证，**未跑**。每阶段完成时填输出。

| AC | 计划验证 | 跑过 |
|---|---|---|
| AC1 | 触达明细：预约任务重试与中断续跑后，同任务同会员仅一行 | 未跑 |
| AC2 | 三处只存快照号，快照内容读取单一来源 | 未跑 |
| AC3 | 未注册手机号入会为 LEAD、不入受众；注册后转正 | 未跑 |
| AC4 | 会员范围读取在 n_member 内完成 | 未跑 |
| AC5 | 浏览不产生归因 | 未跑 |
| AC6 | 一张券一条使用记录；部分退后累计冲回正确 | 未跑 |
| AC7 | 成本分摊由使用记录与规则版本算出，储值消费有来源 | 未跑 |
| AC8 | 储值整退写分录失败后账内无半笔 | 未跑 |
| AC9 | 表清单对账：本库 41 张，九张不在 | 未跑 |
| AC10–AC15 | 随各自阶段给出 | 未跑 |

三张表清单（设计文档、设计 DDL、对账表）在 P0 完成时用一次脚本对账：三份表名集合必须一致，不一致即失败。

## §6 对账二 · 设计 → 实现

实现完成后填写（`git show --stat` 与 §2 对账）。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-03 | 评审决议 15 项确认；TDD 草稿 |
| 2026-12-03 | 核对现行实现后调整两项：`ent_use_allocation` 改并入 `ent_use_intent`；`pmt_brand_cost_source` 保留。目标表 41 张，库/07、字段/07、清单、DDL、对账表同步 |
| 2026-12-03 | P0 完成：库/07、字段/07、01-清单、03-表名对照、业务模块用表清单、设计 DDL、对账 TSV、重构任务清单已改为 40 张（当日复核后调为 41 张，见下一行）。表名集合在库/07、字段/07、清单、DDL 四处一致；DDL 新增 10 张按字段文档生成（只有主键）；移出的 8 张 DDL 另存 `07-n_member-待迁出.sql`。未改代码与迁移 |
| 2026-12-03 | P2-a expand 完成：新增 `V729__reach_log_absorbs_recipient.sql`（`mbr_reach_log.reach_no`/`sent_at` 可空、加 `outcome`、加 `idx_mbr_reach_pending`、回填非 SENT 的逐人行）；预约触达改写 `mbr_reach_log`（`ReachRecipientMapper` 的 `sent`/`skip`）；批次头 `opened/ordered/amount` 改为按发送记录现算（`ReachLogMapper.taskStats`），不再累加；频次闸与最近触达查询加 `sent_at IS NOT NULL`，「没来的」与按任务筛人只数 `outcome='SENT'`。测试：`MemberReachFlowTest`、`ReachEffectFlowTest` 在本机 MySQL 19 项通过（H2 当前因他人未提交的 `schema-test-extra.sql` 重复约束报错，与本改动无关，未跑）。**未做**：`uk(task_no, member_no)`（需先查线上重复）；contract 迁移（删 `mbr_reach_recipient` 与 `mbr_reach_task` 三个汇总列）待部署后另起 |
| 2026-12-03 | P2-b expand 完成：新增 `V730__use_intent_absorbs_allocation.sql`（`ent_use_intent` 加 instance_no/period_key/units/currency/discount_minor/reversed_units/reversed_discount_minor 与 `idx_use_intent_instance`，并从 `ent_use_allocation` 回填；`items_allocation` 已冻结在 command_snapshot，不保留）；`EntitlementUseWriter` 预占时写意图、`EntitlementReversalWriter` 累加冲回改意图、`EntitlementQueryServiceImpl` 与四个统计/对账 Mapper 改读意图；删除 `EntUseAllocation` 与 `EntUseAllocationMapper`。测试：`EntitlementUse/Quote/Reversal/Query/ServiceOrder/OrderCoordinator`、`StoredValueConsumption`、`EntitlementConsumerQueryHttpFlow`、`BrandCoupon*` 通过。**环境说明**：本机 H2 在 HEAD 上就因 `uk_offline_record_no` 在 `schema-test.sql` 与 `schema-test-extra.sql` 重名而加载失败（与本改动无关，本次只在 target 副本改名绕过，未改源文件）；这些场景测试含 H2 专用 `DATEADD`，不能跑 MySQL。`EntitlementUseNativeMysqlTest` 在 HEAD 即缺 `PayRightsDocumentNumbers` 无法装配，已把 V730 加入其建表脚本但未能运行。**未做**：contract 迁移删 `ent_use_allocation` 待部署后另起 |
| 2026-12-03 | P3-a 完成（按用户确认的「规则存人群表」方案）：新增 `V731__segment_versions.sql`，`mbr_segment` 加 `version_no`、`is_current`，唯一键改为 (人群号, 版本号) 与 (租户, 主体, 名称, is_current)；改规则新增版本行，规则不变不新增；`MemberSegmentServiceImpl.snapshot()` 返回 `人群号@版本号`，`matchesSnapshot` 按版本读（含已删除人群），仍兼容迁移前内嵌的 JSON；预约触达保存时把 SEGMENT 项冻结为版本引用，`row()` 认引用。测试：`MemberAudienceFlowTest`（新增版本行用例）、`MemberReachFlowTest`（新增预约冻结版本用例）等在 H2 与 MySQL 通过，`ArchitectureTest` 通过。**与原设计的偏差**：(1) 活动受众行的 `rule_snapshot` 列保留，改存版本引用而非新增列，旧 JSON 值继续可读，因此不需要回填、不动活动定价代码；列名收缩留到 contract；(2) 第 4 项 `ent_issue_batch.audience_snapshot` 未改——它是 pay 侧批次契约（`BatchSnapshot`：受众、版本、规则、受益摘要），不是人群规则，改存品牌快照号要跨服务设计，另行评审 |
| 2026-12-03 | P3-b 复核结论：保留认领协议，不并入 `LEAD`；归属按 11-29 决定迁行业库，本库待迁出由 8 张变 9 张，本库表数仍 41。库/07、字段/07、01-清单、03-表名对照、设计 DDL（待迁出文件）、对账 TSV、表评审决议同步 |
| 2026-12-03 | contract 脚本已写，**待发布**，未执行：`deploy/ume/v2-166-release/15-member-contract-precheck.sql`（只读核对，五条结果须全为 0）与 `16-member-contract-pending.sql`（删 `mbr_reach_recipient`、`mbr_reach_task` 三个汇总列、`ent_use_allocation`）。刻意放在 Flyway 目录之外，避免随下一次发布自动执行；定下发布批次、旧实例全部下线后，再改成迁移并同步清理测试建表脚本与 `MediaRefCoverageTest` 里对旧列的豁免。`uk(task_no, member_no)` 在核对第 3 条为 0 后再另行加上 |
