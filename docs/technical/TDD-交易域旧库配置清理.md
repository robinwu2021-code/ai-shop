# TDD-交易域旧库配置清理

档位：1（配置与数据源契约）· 依据：任务「确认旧库已迁移完毕，移除代码与仓库里的旧库配置，并验证」（2026-12-02）；用户 2026-11-27「业务不再访问旧库」

状态：**部分实施**：C1 已完成（12-02）；Q4 已定甲，81 已执行，待 pocket 回归；Q5 已定不迁移（12-03）；C2–C6 待前置条件

盘点：[商品到订单-三业态](交易开发清单/10-关联/商品到订单-三业态.md)（含 TSV）· 只读核对：[`deploy/ume/trade-legacy-verify`](../../deploy/ume/trade-legacy-verify/README.md) · 前序：[TDD-零售域对齐门店交易库](TDD-零售域对齐门店交易库.md) §2.12、[TDD-商品领域迁到门店交易库](TDD-商品领域迁到门店交易库.md) §2.5、[旧库调用清单](design/旧库调用清单.md)

## 起因

任务要求把交易域三业态从商品到订单对齐到门店交易库，并删除旧库配置。删之前先确认两件事：旧库是否已迁完，以及每项配置是否已经无人引用。本文件记录逐项核对的结果和删除计划。

## 验收标准

- AC1：交易域里每一处指向旧库或过渡库的配置、句柄回落、迁移位置、回落开关都列出来，并写明引用方。
- AC2：无人引用的项删除，并有测试证明删除后启动与相关流程不变。
- AC3：仍有引用的项写明删除条件和删除时要补的测试，不在条件满足前删除。
- AC4：服务器上的环境文件不改，只在文档里列出每台要改的项。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | §1.1 表（L1–L11） |
| AC2 | §1.2 结论；L7 已按 C1 删除，守卫 `RetiredBeautyMigrationRefTest` 防回流（§5） |
| AC3 | §2 分步计划，每步的删除条件与测试 |
| AC4 | [专题 §7](交易开发清单/10-关联/商品到订单-三业态.md#7-要你执行或改的项汇总) |

## §1 现状与影响面

### 1.1 旧路径清单（v2 @ `47d129d98`，2026-12-02）

`application.yml` 里的旧主库连接（`spring.datasource`、`spring.flyway`）11-27 已删。部署模板 `deploy/env-templates/shop-app.env.example` 也已删掉旧主库三项。剩下的旧路径都在代码默认值、插件私有迁移和测试里：

| # | 位置 | 作用 | 引用方（证据） | 现在能删吗 |
|---|---|---|---|---|
| L1 | `ModuleDataSources.unboundTarget` / `ModuleDataSourceRegistrar` | 句柄没绑定就落回主库 `dataSource` | 主库句柄上还有 195 个 Mapper（基座 165、餐饮 30，`05-Mapper/mappers.tsv` 句柄列 = `main`）；测试的 h2db/MySQL 测试库就是单个主库 | 否 |
| L2 | `shop.trade.canonical-storage`（默认 `false` = 旧表） | 门店单、活动事实、退款执行与义务、积分退款在新旧存储之间切换 | 7 个类：`StoreOrderServiceImpl`、`StoreOrderSettlementServiceImpl`、`PosActivityEffectServiceImpl`、`RefundExecutionStore`、`RefundObligationServiceImpl`、`PointsRefundResourceServiceImpl`、`RefundQuantityFactsPortImpl` | 否。12-02 已核实：.81 把键名配成了 `canonical-pos-storage`（没有代码读它），实际是 false，旧分支在 `n_trade_full` 上每次付清都报 1054（专题 §5.1）；12-02 13:20Z 已改正键名并重启，待 pocket 回归。.80 未核实 |
| L3 | `shop.trade.canonical-offline-records`（默认 `false` = `ord_offline_record`） | 线下收款真源 | 3 个类：`OfflineRecordServiceImpl`、`StoreOrderSettlementServiceImpl`、`OfflineRecordInvoiceSourcePortImpl` | 否：订单.md Q2 待裁决 |
| L4 | `ModuleDataSources.LEGACY_DATABASES` | 具名数据源连到旧库就拒绝启动 | 名单里没有过渡库 `n_trade_v2`、`n_trade_retail` | 不是删除项；加入名单会让 .80 下次启动失败（交易句柄仍连 `n_trade_v2`），Q6 |
| L5 | 餐饮私有迁移 `food-core/db/industry/food`、历史表 `fnb_flyway_history`、`FoodSchemaValidator` | 在交易句柄所连库里建、校验 `fnb_*` 私有表 | 餐饮插件 89 个旧表 Mapper（F1–F5 未开工）；.80 的 `n_trade_v2` 有 38 行历史 | 否 |
| L6 | 主库迁移链 `shop-app/src/main/resources/db/migration`（V1…V728，637 个文件）、`application-e2e.yml`（`ai_shop_e2e` + `classpath:db/migration`） | 测试与 E2E 建库 | `gen-mysql-test-schema.py`、`schema-test.sql` 系列、R2a 的 V727 仍在往这条链上加 | 否（交易之外的模块也在用） |
| L7 | shop-app 场景测试里的美业私有迁移残留：`shop.beauty.migration.mode=…`、反射 `config.BeautySchemaValidator`、`db/industry/beauty/V8/V9__*.sql`、`bty_flyway_history` | 美业私有迁移 11-29 已退役（美业插件 README），这些引用指向已删除的类与资源 | `ManualSourceBindingIT`、`ManualSourceV8Driver`、`ManualSourceHostFixture`、`BeautySourceCheckoutIT`、`BeautyClaimedGuestResourceIT`、`BeautyReceptionIdentityIT`、`BeautyEmbeddedWiringTest`；均为 `@EnabledIfSystemProperty` 手动开启的原生测试，默认不跑 | **已删（C1，12-02）**：用户 12-02 定「三业态都在本会话处理」，不再等美业域确认 |
| L8 | `shop.booking.rsv-read.platform-schema/trade-schema` + `BookingReadTables` | 主库连接上的 `mch_*` SQL 改写成跨库限定名 `n_trade_full.rsv_*` | 预约 14 个 Mapper（R5 未完成），.81 `run.sh` 在用 | 否 |
| L9 | `shop.member.guest.existing-schema` | 会员到店登记跨库写 `n_member` | `ExistingMemberGuestRegistration`（会员域，不在交易范围） | 不在本范围 |
| L10 | `deploy/ume/**` 下引用 `ai_shop_ume`、`n_trade_v2` 的 SQL 与 README | 已执行的部署记录与回退脚本 | 审计留痕 | 不删（是执行记录，不是运行配置） |
| L11 | `backend/scripts/migrate-product-to-n-trade.sql`（目标 `n_trade_v2`） | 11 月商品迁移脚本 | 历史记录 | 不删；Q5 已定不迁移，不再另写迁移脚本 |

### 1.2 结论

- **旧库数据不迁移（Q5 已定，用户 2026-12-03「n_trade_v2 以及其他旧的数据库的交易数据不用迁移」）。** 数据层：`n_trade_v2` 的 402 行（12-01 快照）、`ai_shop_ume` 里的交易数据都不搬到 `n_trade_full`，各实例切到 `n_trade_full` 后从空的设计表开始。所以「迁移完毕」不再是删除条件，删除条件只看代码与各实例连哪个库。代码层：.81 所连库里缺表的有 126 张（专题 §0），这一项不变。
- 所以 L1–L3、L5、L6、L8 都还有引用，**本轮不删**。L4 是加名单，不是删除，会影响 .80，要先裁决。L7 的引用目标已经不存在，12-02 按 C1 删除。
- 因此第一轮只交付盘点、核对 SQL 和本计划；第二轮（12-02）实施 C1，其余步骤等前置条件。

## §2 方案（分步计划）

每步都按档位 1 走：先写失败测试 → 删除 → 跑相关测试与守卫 → 回填 §6。

| 步 | 删什么 | 前置（删除条件） | 先写的测试（删除前应失败或能证明行为不变） |
|---|---|---|---|
| C1 | L7：删掉 shop-app 场景测试里指向已退役美业私有迁移的属性与反射；整类都依赖已删资源的，整类删除 | 引用目标已不存在（`BeautySchemaValidator` 类与 `db/industry/beauty` 资源均已删除）；用户 12-02 定由本会话处理 | 守卫：shop-app 测试源码不得出现 `shop.beauty.migration.mode`、`BeautySchemaValidator`、`db/industry/beauty`（删前红） |
| C2 | L2、L3（.81 的键名配错说明开关本身就是风险，C2 让它没法再配错）：删除 `canonical-storage`、`canonical-offline-records` 的 `false` 分支与两个属性，设计表成为唯一路径 | R2d、R3 完成；Q4 核实 .81 已开两个开关且回归 H09、门店单带活动、退款通过；订单.md Q2 定 | 现有 `StoreOrderMysqlTest`、`OfflineReceiptFlowTest`、退款流程测试在「只有新路径」下通过；守卫：源码不得再出现这两个属性名 |
| C3 | L4：`LEGACY_DATABASES` 加 `n_trade_v2`、`n_trade_retail` | .80、166 的交易句柄都已改连 `n_trade_full`（Q6）。Q5 已定不迁移，不再是前置 | `LegacyDatabaseGuardTest` 加两条：连到这两个库启动失败 |
| C4 | L1（交易、商品句柄部分）：`trade`、`product` 未绑定时启动失败，不再回落主库 | 交易/商品范围内主库句柄 Mapper 数 = 0（R2–R6 完成）；测试库按 `n_trade_full` 结构单独建（R0 底座已有） | 守卫：主库句柄上不得有交易表 Mapper；`ModuleDataSourceRegistrar` 测试：`trade` 未绑定启动失败 |
| C5 | L5：餐饮私有迁移与 `FoodSchemaValidator` | F1–F5 完成，`fnb_*` 只剩行业库的设计表 | 餐饮插件全量测试；守卫：交易句柄所连库不再建 `fnb_*` |
| C6 | L8：`BookingReadTables` 与 `shop.booking.rsv-read.*` | R5 完成（预约 Mapper 全部直接映射 `rsv_*` 并挂交易句柄） | `AppointmentBusinessIT`、`WalkInRecoveryIT` 在不设 `rsv-read.*` 时通过 |

L6、L9–L11 不在交易域清理范围：L6 要等全部模块离开主库，L9 属会员域，L10、L11 是历史记录。

服务器上每台要改的项列在专题 §7，本仓库不改服务器文件。

## §3 不在本步

- 写任何 .61 DDL/DML。迁移 `n_trade_v2` 等旧库的交易数据：Q5 已定不迁移，任何一步都不做。
- 改 .80/.81/166 上的 env 或 `run.sh`。
- n_base 合库涉及的平台/公共句柄（交给基礎功能域）。

## §4 风险

- **C2 提前做**：.80 的交易句柄连 `n_trade_v2`，那里有旧表、也有设计表。删掉旧分支后 .80 的现金单改写 `ord_payment`，`ord_offline_record` 里的历史单就读不到了。Q5 已定不迁移，所以这些历史单读不到是预期结果，不再需要迁移。C2 前只需确认 .80 已切到 `n_trade_full`，或者接受 .80 上的旧单不可见。
- **C3 提前做**：.80 下次启动直接失败。
- **静态盘点的盲区**：拼接 SQL、反射取 Bean 看不到（专题 §1 边界）。所以每步删除前都要按 TSV 再核一次引用。

## §5 对账三 · 实现 → 需求

| AC | 证据 |
|---|---|
| AC2（C1） | 守卫 `arch/RetiredBeautyMigrationRefTest`：删前红（列出 7 个场景测试文件），删后绿；相关 8 个测试类编译通过，`BeautyEmbeddedWiringTest` 6 过 2 跳（standalone 形态），其余原生 IT 按 `@EnabledIfSystemProperty` 默认跳过，与改前一致 |

C1 处置（只删指向已退役私有迁移的部分，业务场景保留）：

| 文件 | 处置 |
|---|---|
| `ManualSourceV8Driver` | 整类删除：它只做「V8 私有迁移旧运行时 → V9」的升级验证，依赖已删的 V8/V9 脚本与 `bty_flyway_history` |
| `ManualSourceBindingIT` | 删 3 处：`startupRejectsLiveTriggerLiteralDrift`（启动时核对触发器文本，该职责已改由行业库部署脚本承担）、`preM2UnknownManualPlaceholderAdoptsSameIdentityAfterV9`（调用上面的驱动）、`manualTypedDomainRejectsFinancialWritesAndStructuralDrift` 末尾的校验器段（触发器拦截改写的断言保留）；同文件的 `ManualSourceV8ProtocolTest` 只测驱动的序列化函数，一并删除。其余场景保留 |
| `ManualSourceHostFixture`、`BeautySourceCheckoutIT`、`BeautyClaimedGuestResourceIT`、`BeautyReceptionIdentityIT`、`BeautyEmbeddedWiringTest` | 只删 `shop.beauty.migration.mode` 属性（已无代码读取） |

遗留（不在 C1）：这些原生 IT 仍按私有迁移年代的库结构写，要按 `n_trade_full`/行业库结构改写才能真正跑通（部署包 `deploy/ume/v2-166-release` B-6、`TDD-美业域迁移新库` 已记）；`scripts/verify-manual-counter-source.mjs` 的 `source-upgrade` 阶段仍列出已删的驱动，该阶段依赖 V8/V9 脚本，本来就跑不起来。

## §6 对账二 · 设计 → 实现

- C1（12-02）：新增 `arch/RetiredBeautyMigrationRefTest`；删除 `scenario/ManualSourceV8Driver`；改 `scenario/` 下 6 个测试类（见 §5 表）。只动测试代码，生产代码与配置不变。
- Q5 裁决（12-03）：只改文档：本文件 §1.1 L11、§1.2、§2 C3、§3、§4、§7，专题 §4/§6/§7/§8，`deploy/ume/trade-legacy-verify/README.md` 注明 Q1–Q3 不再需要。
- 第一轮（12-02）：只改文档与只读脚本：专题 md/TSV、`trade-three-industry-matrix.py`、`deploy/ume/trade-legacy-verify/`、本文件、交易开发清单 README 与重新生成的清单文件。

## §7 待确认

| 编号 | 问题 | 推荐 |
|---|---|---|
| Q4 | .81 `canonical-storage` 键名配错（实为 false）；`canonical-offline-records` 已开；.80 未核实 | **已定甲，81 已执行，待 pocket 回归**：12-02 13:20Z「商品訂單域」改键名并重启（备份 `retail-v2-notification.env.before-canonical-storage-20261202`，13:21:44Z 启动完成，health 200）；生效值等 pocket 现金收款付清实测确认（专题 §5.1） |
| Q5 | `n_trade_v2` 已有数据迁不迁 | **已定：不迁移**。用户 2026-12-03「n_trade_v2 以及其他旧的数据库的交易数据不用迁移」。范围包括 `n_trade_v2`、`n_trade_retail`、`ai_shop_ume` 里的交易数据；专题 §4 的 Q1–Q3 行数与差集核对不再需要 |
| Q6 | 何时把 `n_trade_v2`、`n_trade_retail` 列入旧库黑名单 | .80/166 切到 `n_trade_full` 之后（C3） |
| — | L7 的美业测试由谁删 | **已定**：用户 12-02「三业态都在本会话处理」，已按 C1 删除 |
