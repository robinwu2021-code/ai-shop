# TDD · 会员营销通用能力：旧包拆分

> 状态：已实现（未部署，测试待统一跑）· 2026-12-22 · 档位：1（动库表：加唯一键、换读写的表）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 代码-09、代码-11（拼团部分）、库-09（门店收藏）、库-07（脚本）。

## 0 需求与验收

| AC | 验收 | 落点 |
|---|---|---|
| AC1 | 归因、邀请、拼团的代码都在 `promotion`，`marketing` 里没有它们；接口地址、方法、权限码一个不变 | 搬包 |
| AC2 | 拼团服务拆成四个，各管一件事；行为与事务边界不变 | 拼团服务 |
| AC3 | 收藏、取消、列表、收藏数、上新通知的收件人都读写 `n_member.mbr_favorite`；代码不再出现 `usr_store_favorite` | 门店收藏 |
| AC4 | 同一个人重复收藏同一家店，表里只有一行，由唯一键保证 | `V4` |
| AC5 | 旧券表退役有一份可照着执行的脚本，每张表都查过没有代码读写 | 退役脚本 |
| AC6 | 删掉 `pmt_enrollment_goods` 前后，柜台活动围栏的启动核对都能通过 | 触发器核对 |

不做：集单、求团、推荐位、到店访问、旧营销活动的去向（库-09 其余部分，未定）；会员服务、活动算价、活动服务的拆分；旧券数据迁移（已定不迁）。

## 1 契约变化

- **库表**：`n_member.mbr_favorite` 的 `uk_user_store(user_no, store_no)` 从普通索引改成唯一键，迁移 `db/n_member/V4__store_favorite_unique.sql`。门店收藏从 `usr_store_favorite` 换到 `mbr_favorite`（`fav_type=STORE`）。
- **配置**：删 `shop.job.group-expire.cron`（环境变量 `SHOP_JOB_GROUP_EXPIRE_CRON`）。
- **接口、权限码、文案**：不变。

## 2 设计

### 2.1 搬包（代码-09）

归因、邀请、拼团进 `promotion` 现有的分层（`service`、`mapper`、`entity`、`dto`、`event`、`job`、`port`、`api`），不另起子包。

- 求团原来和拼团写在同一个服务、同一个控制器里。求团去向未定，留在 `marketing/group`，拆成 `GroupRequestService`、`MpGroupRequestController`；`/ops/demands*` 并进 `OpsQuoteController`。
- `GroupExpireJob` 去掉自带的定时触发，只留任务体（用户 12-22 定：定时任务都由任务系统执行）。任务名 `group-expire` 和声明不变，任务系统调 `/internal/job/group-expire/run`；**换包后任务系统里没启用它，团就不会到期失败**。
- 到店访问要的漏斗数字原来直接查归因表，现在走 `AttributionPort.storeCodeFunnels`。

### 2.2 拼团拆分（代码-11）

| 服务 | 管什么 |
|---|---|
| `GroupQueryService` | 买家、商户、运营三端的列表与详情 |
| `GroupOpenService` | 开团、参团 |
| `GroupSettleService` | 过期、解散、中止、审核、改状态 |
| `GroupPickupService` | 提货单、整批确认、提货核销 |

共用的两块单独放：`GroupViewAssembler` 拼返回结构，`GroupBuyFinder` 按编号取团。每个方法有没有 `@Transactional` 与拆之前相同。

### 2.3 门店收藏（库-09）

- 实体、Mapper、服务都换到会员营销库，用会员营销的事务管理器。
- `mbr_favorite` 同时放商品收藏，凡是读门店收藏的地方都带 `fav_type=STORE`。
- 这张表登记了「只看自己」的数据范围。商户看收藏数、上新通知找收件人是跨用户的查询，这两处明确解除范围。
- 旧表的数据用 [migrate-store-favorite-to-n-member.sql](../../backend/scripts/migrate-store-favorite-to-n-member.sql) 搬，人工执行。

### 2.4 旧券表退役（库-07）

脚本：[retire-legacy-coupon-tables.sql](../../backend/scripts/retire-legacy-coupon-tables.sql)。逐表查过主代码（含行业插件）里没有任何 SQL、实体或 Mapper 用到：

| 组 | 表 | 去向 |
|---|---|---|
| 旧券第一代 | `mkt_coupon`、`mkt_coupon_issue`、`mkt_user_coupon` | `ent_template`、`ent_asset`；不迁数据 |
| 旧券第二代 | `pmt_coupon`、`pmt_coupon_version`、`pmt_coupon_scope`、`pmt_coupon_issue`、`pmt_user_coupon` | 同上 |
| 迁移过渡 | `pmt_migration_source`、`pmt_migration_decision`、`pmt_migration_return`、`pmt_pay_coupon_projection` | 不再需要 |
| 已并走 | `pmt_apply`；`pmt_enrollment_goods`；`pmt_recharge_tier`；`pmt_preset_template` | `ent_usage` 与 `pmt_reservation`；`pmt_activity_scope`；`ent_template`；随包的预置目录 |

没列进去的：

- `ent_legacy_coupon_*`、`ent_migration_*`、`ent_owner_registry`：本仓库也不用，但不在库-07 的范围里，要先确认支付服务不读写。
- `pmt_benefit_intent`、`pmt_effect_projection`、`pmt_sv_*`、`mkt_campaign` 等：代码还在读写，或去向未定。

**触发器核对**：旧主库有一组触发器，由冻结迁移 V603 建，启动时 `CounterCampaignFence` 核对装没装齐，原来点名了 `pmt_enrollment_goods`。现在核对范围去掉这张表：七张表变六张，触发器 21 个变 18 个。V603 不改；它为这张表建的三个触发器在描述文件里单列为 `retiredTriggers`，只给测试建表脚本比对用，删表时随表一起删。

### 上线先后

1. root 在 `n_member` 执行 `V4`。此前这张表里没有门店收藏，不会撞存量。
2. 换包。
3. 执行门店收藏搬数脚本，停写窗口里做，照脚本里的核对走。换包后到搬完之前，用户看不到以前的收藏。
4. 所有实例都换完、`65-member-usage-ledger.sql` 已执行之后，再执行旧券表退役脚本。它不急，可以放到最后。

## 5 验证

按约定这次不跑 Java 测试，最后统一跑。已做的：

- `mvn -pl shop-app -am test-compile` 通过。
- 搬包前后的接口映射逐条比对，相同。
- `counter-campaign-owner-fence-schema.test.mjs` 5 条通过；`gen-test-schema.py` 重新生成的 `schema-test.sql` 与仓库里的一致。

| AC | 测试（待跑） |
|---|---|
| AC1 | `ArchitectureTest`、`EndpointSnapshotTest`、`ApiContractTest`、`MemberMapperRoutingTest` |
| AC2 | `GroupAuditFlowTest`、`GroupOrderFlowTest`、`GroupNotifyFlowTest`、`M6cGroupFlowTest` |
| AC3、AC4 | `StoreFavoriteCountFlowTest`、`GoodsFavoriteFlowTest`、`NewGoodsNotifyFlowTest`、`SchemaParityTest` |
| AC5 | `MemberMarketingWithoutLegacyTablesTest`（删表名单补上了后三张）、`DesignTableNameTest` |
| AC6 | `CounterCampaignFenceIT#droppingTheRetiredEnrollmentGoodsTableKeepsTheCapabilityReady`（要有触发器的真 MySQL）、`H2FixtureProjectionTest` |
