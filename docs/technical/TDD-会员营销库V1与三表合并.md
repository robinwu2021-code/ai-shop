# TDD · 会员营销库 V1 与三张旧表合并

> 状态：已实现（未提交，未部署）· 2026-12-22 · 档位：1（动库表、配置）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 库-01、库-05；[会员营销库表评审决议](design/数据库设计/会员营销库表评审-按功能模块-2026-12-03.md)第 11、14 项；用户 12-22「先做剩下两项」。

## 0 需求与验收

| AC | 验收 | 落点 |
|---|---|---|
| AC1 | 空库跑一次迁移就建出会员营销库，表、列、键与 `.61` 现场一致，差异逐条有说明 | `db/n_member/V1` |
| AC2 | 已有的库只记基线，不执行 V1，数据不动 | `MemberSchemaConfig` |
| AC3 | 平台活动报名只把商品写进 `pmt_activity_scope`；报名、重报、送审、算价、展示都读它 | 报名、审批、算价 |
| AC4 | 报名送审在会员营销库里读报名单，分库后也能送审 | `EnrollmentApprovalSubject` |
| AC5 | 发布储值活动时，每个档位在 `ent_template` 记一行，可用范围记在 `pmt_activity_scope`；商户的券列表里看不到这些行 | `ActivityVersionServiceImpl` |
| AC6 | 46 条预置随包发布，接口返回的内容与原来逐条相同，没有预置表也能列、能建活动 | `ActivityPresetCatalog` |
| AC7 | 预置默认全部关闭；开哪几条由配置决定 | `shop.promotion.presets.enabled-codes` |
| AC8 | 代码不再读写 `pmt_enrollment_goods`、`pmt_recharge_tier`、`pmt_preset_template` | 全部 |

不做：旧数据迁移（`.61` 的 `n_member` 没有前两张表，预置模板 1 行且停用）；删旧表（库-07）；储值账本 7 张表（等库-12）。

## 1 契约变化

- **库表**：新增模块迁移序列 `shop-core/src/main/resources/db/n_member`，历史表 `mbr_flyway_history`。三张旧表停止读写。
- **配置**：
  - `shop.member-marketing.flyway.enabled`，默认 `false`。与交易库同一做法：没有改表权限的环境由 root 执行。
  - `shop.promotion.presets.enabled-codes`，默认空。原来靠改 `pmt_preset_template.enabled`，换包后改成配这一项。
- **接口**：地址和返回结构都不变。没有 `pmt_preset_template` 数据的环境（`.61` 只有 1 条）换包后会列出全部 46 条。

## 2 设计

### V1 装什么

以设计库表 `07-n_member.sql` 为底，按现场实际有的表来出，共 41 张：

| 来源 | 张数 | 说明 |
|---|---:|---|
| 设计里有、现场也有 | 36 | 去掉现场的旧列；`mbr_member.scope_type` 按 `64` 执行后的样子，非空默认 `ENTITY` |
| 待迁出、代码还在这个库读写 | 5 | 评价 3 张、专题 2 张 |

不装：储值账本 7 张（现场没有，归属没定）；待迁出但代码不在这里读写的 4 张；设计外的 7 张。
`pmt_activity_scope` 的 4 条检查约束现场有、设计没有，V1 和设计都补上。
之后改表只加 V2 起的迁移；`deploy/ume` 的手工脚本由同一份迁移文件来执行。

### 三张表去哪

| 旧表 | 去向 | 做法 |
|---|---|---|
| `pmt_enrollment_goods` | `pmt_activity_scope`，`owner_type=ENROLLMENT` | 原来就两边都写，停掉旧的一边。报名单没有版本号时按空处理，不再回头读旧表 |
| `pmt_recharge_tier` | `ent_template`，`kind=STORED_VALUE`，一档一行 | 模板号、版本号各发一个新号；`activity_no` 记活动，`policy_snapshot` 记档位号和活动版本号。一个活动只发布一次，同一版本里金额不重复由发布校验保证。算价和充值仍读活动版本里冻结的规则，不读这几行 |
| `pmt_preset_template` | `promotion/activity-presets.json` | 只存 `draft_schema` 一份，名称、分类、标签、所需能力都从里面取 |

### 模块设计

| 文件 | 变化 |
|---|---|
| `shop-app/config/MemberSchemaConfig` | 新增，照 `TradeSchemaConfig` |
| `shop-core/resources/db/n_member/V1__member_baseline.sql` | 新增 |
| `promotion/policy/ActivityPresetCatalog`、`ActivityPreset` | 新增；替掉 `PmtPresetTemplate` 及其 Mapper |
| `promotion/config/PromotionFeatureProperties`、`policy/PromotionFeatureGate` | 加 `enabled-codes` |
| `ActivityVersionServiceImpl`、`ActivityPresetServiceImpl` | 换预置来源；档位写 `ent_template` |
| `EntTemplate` | 加活动号、实收、赠送三列 |
| `PlatformActivityServiceImpl`、`PmtActivityScopeMapper`、`EnrollmentApprovalSubject` | 只用 `pmt_activity_scope`；审批改用会员营销库的连接。报名单没有版本号时按空处理 |
| 删除 | `PmtEnrollmentGoods`、`PmtRechargeTier`、`PmtPresetTemplate` 三个实体和 Mapper |

`CounterCampaignFenceMapper` 里还出现 `pmt_enrollment_goods` 的名字：它核对的是旧主库触发器装没装齐，不读这张表的数据，这次不动。

### 上线要知道的

- 会员营销的活动代码换包后，**不再看 `pmt_preset_template.enabled`**。要开放哪几条预置，配 `shop.promotion.presets.enabled-codes`（逗号分隔的编号）。`.61` 现在没有启用的，不配就和现在一样。
- `.61`、166 不开 `shop.member-marketing.flyway.enabled`：第一次开会建历史表，要改表权限。V2 起的脚本照旧由 root 执行，内容就取迁移文件。
- 要先执行的还是 `64`、`65`（`.61` 已执行），这次没有新增脚本。

## 5 验证

测试在本机跑，没连测试环境，没在 `.81` 上点过。

| AC | 测试 | 结果 |
|---|---|---|
| AC1、AC2 | `MemberSchemaMysqlTest`（真 MySQL）；`check-ddl-vs-flyway.py --lib n_member --check`；V1 建出的库与 `.61` 快照逐项比 | 通过 |
| AC3 | `PlatformActivityFlowTest`、`PlatformActivityReleaseTest`（H2 与真 MySQL 双库） | 通过 |
| AC4 | `EnrollmentApprovalSubjectTest`；双库下的 `PlatformActivityFlowTest` | 通过 |
| AC5 | `UnifiedActivityManagementFlowTest#publishedRechargeTiersBecomeStoredValueTemplatesHiddenFromCoupons`（H2 与真 MySQL 双库） | 通过 |
| AC6、AC7 | `ActivityPresetServiceImplTest`、`PresetCapabilityAcceptanceTest` | 通过 |
| AC8 | 删掉实体和 Mapper 后全量编译；`MemberMarketingWithoutLegacyTablesTest` | 通过 |

受影响的 H2 用例 205 条：1 条失败、6 条跳过。失败的是 `DesignTableNameTest`，报的 17 个表名都是餐饮、权限、交易的，改之前就有。
真 MySQL 双库 6 个类全过。
静态检查里，SQL 方言、接口入口、枚举字段三道改之前就是红的。其中 **SQL 方言这次多报一个文件，就是 `V1__member_baseline.sql`**：建表语句写了 `utf8mb4_0900_ai_ci`，和现场一致。
`db/n_trade` 的 V1 因为同样的写法也在报。这份名单规定只减不增，所以没有登记，要不要放行模块基线和交易库一起定。`ArchitectureTest` 还有两条既有的红（支付桥接的三个端口位置、`OnlinePaymentService` 命名）。
`CounterCampaignFenceIT` 没跑成：它要旧主库的 21 个触发器，本机测试库没有；这次没改它。

**V1 与 `.61` 现场剩下的差异**（不影响读写，V1 按设计走）：

| 对象 | V1 | 现场 |
|---|---|---|
| `ent_usage.items_snapshot`；`mbr_reach_task` 的三个计数列；`pmt_activity_scope` 的 `activity_no`、`enrollment_no`、`entity_no`；`mkt_attribution_rule` 的 `effective_from`、`effective_to`、`status`、`version_no` | 没有 | 还在，随库-14 删 |
| `mbr_reach_task.audience_fact_ref` | 有 | 没有，代码不用 |
| `mkt_attribution_rule` 的 5 列默认值；`id`、`version`、`priority`、`created_by`、`updated_by`、`updated_at` 的类型 | 照设计 | 略小或不同；代码每次都写全 |
| `pmt_activity_scope.rule_snapshot` | json | text |
| `mbr_segment` 的 `idx_mbr_segment_entity` | 没有，被 `idx_mbr_segment_current` 覆盖 | 有 |
| 11 张表 | 不建 | 旧表和待迁出的表，随库-07、库-09 处理 |

## 6 偏差说明

- V1 建好后和现场比，发现设计里 `mkt_attribution_rule` 的两个时间列、评价三张表的租户列没有默认值，而现场有。照现场补进了设计。
- `EnrollmentApprovalSubject` 顺手把商户端口的全限定写法改成 import，`known-fully-qualified-refs.txt` 减一行。
