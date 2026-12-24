# TDD-会员营销通用能力：第二批

状态：已实现 · 2026-12-22（未合并、未上线）

依据：用户 12-22「优先完善会员营销模块的通用能力，然后再处理业务调用」「做第二批」；会员营销任务清单 §1.1 第二批；
[TDD-券迁移](TDD-券迁移-旧券链改走权益服务.md) P5（用户 12-04 已定：不迁旧券数据、旧链直接清理）。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 商家发布等级规则后，全部会员立即按新规则定级；会员详情能看到等级和规则版本 | `MemberGradeServiceImpl#publish` |
| AC2 | 付款、退款后，会员的等级跟着单数、消费变；每日重算时再对齐一次 | `MemberServiceImpl`、`MemberLevelServiceImpl` |
| AC3 | 两个人同时改规则，后发布的那个被拒，不会悄悄盖掉 | `MemberGradeServiceImpl#publish` |
| AC4 | 停用等级后，会员不再有等级；以前的版本仍留着 | `MemberGradeServiceImpl#stop` |
| AC5 | 看规则要会员权限，发布和停用要门店管理权限 | `BizMemberGradeController` |
| AC6 | 运营端会员名单、详情从会员营销库读，主库没有会员表也能查 | `CustomerReportingServiceImpl` |
| AC7 | 收回会员权限后，马上不能再识别会员码 | 现有实现，改正测试 |
| AC8 | 建活动、发布活动时，门店不是本主体的，或不是自己能管的，被拒 | 现有实现，补测试 |
| AC9 | 权益到期处理、到期提醒两个任务不再登记，也不再调用支付服务 | 删任务与它们独用的服务 |
| AC10 | 没有任何旧券表的库上，领券、下单用券、取消退券都正常；没用券的单能下能取消 | `CouponPort` 只剩新券一条路 |
| AC11 | 用券的订单，详情里看得到券名、减了多少、谁出的钱 | `OrderServiceImpl#discountLinesOf` |

**孤立项**：没有。**不做**：各级权益（折扣、专享券）怎么用到算价里，属于业务调用；按成长值定级（没有成长值数据）；
删旧券表（清单 库-07，要逐环境核行数）；删调用支付服务的权益端点（清单 接口-08）。

## §1 现状与影响面

- **等级规则**：表 `mbr_level_rule` 和「当前生效版本」的查询都有，没有写入方，也没有任何代码写会员的 `grade_code`。
- **运营端名单**：平台一侧已经走 `OpsCustomerDirectoryPort`，会员一侧注入的还是主库数据源。
- **会员码**：判权读 `mch_role_point`，带 30 秒缓存，键里有角色版本号；正常改权限会加版本号，缓存随即作废。
  失败的用例直接改旧列，没有加版本号。**不是漏洞，是用例没走真实的改权限入口。**
- **活动核对门店**：`ActivityVersionServiceImpl#references` 在存草稿和发布时都已核对。清单里的 Q9 已经过期。
- **到期任务**：`EntitlementExpiryJob`、`EntitlementExpiryReminderJob` 调支付服务的 `/internal/pay/entitlement/lifecycle/*`，
  支付服务没有这些接口，每一轮都失败。任务从代码里去掉后，任务平台会把定义标成「缺失」，不再调度。
- **旧券链**：主代码约 100 个类。新券上线后旧链没有写入方，只剩读、退、恢复三种动作。
- **订单详情的券明细**（写验收用例时发现的缺陷）：明细只读 `pmt_apply`，新券不写这张表，用券的单看不到券减了多少。

## §2 方案

### 契约变更

- **端点**（新增 3 个，`BizMemberGradeController`）

| 方法 | 地址 | 权限 | 说明 |
|---|---|---|---|
| GET | `/biz/member-grade/get` | `biz:customer` | 当前生效的规则；没有发布过为空 |
| POST | `/biz/member-grade/publish` | `biz:store:admin` | 整份规则一次提交，立即生效。带上自己看到的版本号，对不上报冲突 |
| POST | `/biz/member-grade/stop` | `biz:store:admin` | 停用，清掉会员的等级 |

- **请求**：`basis`（`ORDER_COUNT` 累计单数 / `SPEND` 累计消费）、`tiers`（1–10 级，每级 `code`、`name`（必填）、`minOrders` 或
  `minSpentMinor`，从低到高且门槛递增，另有可空的 `payableRateBp` 是这一级的会员价折扣，见 [TDD-试算与报价统一](TDD-试算与报价统一.md) §6.10）、`expectedVersionNo`（第一次发布为空）。
- **返回字段**：`GradeThreshold` 加 `name`、`minSpentMinor`；`minOrders` 在按消费定级时为空。`MemberSettingVO` 的
  `gradeThresholds` 同步，按消费定级的规则也能读到。
- **库表**：不改。`mbr_level_rule` 的 `deleted` 列现场没有，代码不读不写它。
- **去掉字段**：订单详情的 `returned.couponReturn`（旧券历史返还的凭据），连同 c-app 的展示和三语词条
  `cancelCoupon`、`refundCoupon`。用过的券退没退，看 `returned.couponTitle`。
- **权限码**：不变。**删除配置**：两个到期任务的 cron、旧券迁移的开关与水位密钥、事件名单里的三种 `LEGACY_COUPON_*`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-core/.../member/service/MemberGradeService`、`impl/MemberGradeServiceImpl` | 读、发布、停用、定级 |
| 新增 | `shop-core/.../member/entity/MbrLevelRule`、`member/mapper/MemberGradeMapper` | 会员营销句柄；一条集合更新定级 |
| 修改 | `MemberServiceImpl`、`MemberLevelServiceImpl`、`MemberMappers`、`MemberVOs` | 付款、退款、每日重算时定级；设置页改用新服务读规则 |
| 新增、修改 | `BizMemberGradeController`、`ShopStoreMemberRoutes`、`packages/shared` 的 `member.ts` | 端点、路由、类型 |
| 修改 | `CustomerReportingServiceImpl` | 数据源和事务绑会员营销库 |
| 删除 | `EntitlementExpiryJob`、`EntitlementExpiryReminderJob`、`EntitlementExpiryReminderService(Impl)` 及客户端对应方法 | |
| 删除 | TDD-券迁移 P5 前两行：旧券 core 代码、`paybridge` 兼容与迁移层、`payclient` 旧券客户端、`InternalLegacyCoupon*Endpoint` | 支付契约包 `pay-api` 不动：它与支付服务共用 |
| 修改 | `OrderServiceImpl`、`EntitlementRecovery*ServiceImpl`、`EntitlementUseSourcePortImpl`、`ActivityPricingServiceImpl` | 去掉旧券分支；订单详情补券明细 |
| 新增 | `promotion/port/CouponPortImpl` | `CouponPort` 唯一的实现，直接转给 `CouponUseService` |
| 新增 | `MemberMarketingWithoutLegacyTablesTest` | 分库验收：删掉旧券表后跑主要流程 |

### 关键约定

- **版本号**：`rule_no` 由主体号推出，`version_no = rule_no-序号`。两人同时第一次发布时，唯一键让后到的失败。
- **定级**：一条 `UPDATE ... CASE` 覆盖主体下全部会员，只写变了的行，不动乐观锁版本号；会员的常规更新本来就不写等级列。
- **没到最低一级的**，等级为空。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC2、AC4 | `MemberGradeFlowTest`：发布即定级、付款退款跟着变、每日重算补齐、停用后清空且留历史 |
| AC3 | `MemberGradeFlowTest#concurrentPublishersDoNotOverwriteEachOther`、`#aRuleThatStartsJustAfterMyClockStillCounts` |
| AC5 | `BizEndpointPermTest`（三个端点已登记） |
| AC6 | `MemberSeparateDatabaseTest#opsCustomerListReadsTheMemberMarketingDatabase`；详情由 `CustomerReportingMysqlTest` 覆盖 |
| AC7 | `MemberCodeHttpFlowTest`（改走真实的改权限入口） |
| AC8 | `UnifiedActivityStoreScopeTest#storesMustBelongToTheMerchantAndTheActor` |
| AC9 | `OpsEntitlementLifecycleApiTest`；两个任务类已不存在 |
| AC10、AC11 | `MemberMarketingWithoutLegacyTablesTest`：先删 13 张旧券表，再走真实接口 |
| 用券规则 | `CouponUseRulesFlowTest`：旧链测试里仍有意义的规则都移到这里，另加并发领取 |

真实输出：

```text
MySQL 9.7（临时实例，17 个类）   Tests run: 101, Failures: 0, Errors: 0, Skipped: 0
H2（26 个类）                    Tests run: 171, Failures: 0, Errors: 0, Skipped: 5
c-app 单测                       Test Files 104 passed · Tests 634 passed
整套后端（H2，854 个类）          307 条失败，逐条与未改动的 da40bdc4e 相同，本批没有新增
packages/shared                  32 条失败，除文档索引（已重出）外与未改动的代码相同
```

整套后端是在下面「MySQL 上才出现的两个缺陷」修好之前跑的；修好之后只重跑了相关的类。

## §6 对账二 · 设计 → 实现

242 个已跟踪文件有改动，其中删除 118 个（含第一批的改动，两批在同一个工作树里，都还没有提交）。与 §2 的偏差：

- **端点放在新的 `BizMemberGradeController`**，没有塞进已经很大的 `BizMemberController`。
- **MySQL 上才出现的两个缺陷**，H2 测不出来，已一起修好：
  - 多位顾客同时第一次领同一张券会死锁，有人看到报错。原因是锁总量行时唯一键少写了一列，连带锁住了间隙。
    以前就有，不是本批引入的。改在 `PmtActivityBudgetMapper#lockTemplate`。
  - 两个人同时第一次发布等级规则，偶尔两份都成功。这是本批新写的代码，改在 `MemberGradeMapper#lockCurrent`。
- **留下 6 个旧券类型**（`spi/entitlement/LegacyCoupon*`）：`pay-api` 编译要用，随接口-08 一起删。
- **恢复任务没有删**：`EntitlementRecoveryJob` 还管储值充值和活动送券没做完的单，不是空跑。只去掉了其中的旧券两类。
- **不写 `ord_item.coupon_share_minor`**：审查单（12-16）记着正式交易库可能没有这一列，写了会让用券下单失败。
  因此用券的单仍然不能部分退款，与原来一样。
- **旧券迁移的 4 个脚本已删**：它们要跑的测试类早已不在本仓库。
- **没做**：删旧券表（库-07）；删调支付服务的权益端点（接口-08）；照设计库从头建一套来验收（要等库-01、库-02）。

闸门：静态闸门 18 道，结果与未改动的代码相同；生成文档已重出；`b-app`、`c-app` 的 `vue-tsc` 只剩原有的 4 条报错。
没有跑：`API清单/` 生成器、`check-pocket-permissions.py`（工作树里读不到 Pocket）。
