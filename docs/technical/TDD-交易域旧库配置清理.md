# TDD-交易域旧库配置清理

档位：1（配置与数据源契约）· 依据：任务「确认旧库已迁移完毕，移除代码与仓库里的旧库配置，并验证」（2026-12-02）；用户 2026-11-27「业务不再访问旧库」；用户 2026-12-03「n_trade_v2 以及其他旧的数据库的交易数据不用迁移」「但是要从代码中清理掉旧的数据库设置」

状态：**实施中（第三轮，12-03）**：C1 已完成（12-02）；Q5 已定不迁移；C3 已完成（12-03）；C2 已完成（12-03，测试前置按 §2.2 分批提交，本体 `3c8ae13bf`）；Q7 已定全部做（12-04）：R5 → C6、主干 → C4 由本会话做，F1–F5 → C5 交餐饮会话

盘点：[商品到订单-三业态](交易开发清单/10-关联/商品到订单-三业态.md)（含 TSV）· 只读核对：[`deploy/ume/trade-legacy-verify`](../../deploy/ume/trade-legacy-verify/README.md) · 前序：[TDD-零售域对齐门店交易库](TDD-零售域对齐门店交易库.md) §2.12、[TDD-商品领域迁到门店交易库](TDD-商品领域迁到门店交易库.md) §2.5、[旧库调用清单](design/旧库调用清单.md)

## 起因

任务要求把交易域三业态从商品到订单对齐到门店交易库，并删除旧库配置。删之前先确认两件事：旧库是否已迁完，以及每项配置是否已经无人引用。本文件记录逐项核对的结果和删除计划。

12-03 用户定了两件事：旧库交易数据不迁移（Q5），旧库设置要从代码里清掉。所以删除不再等数据，只看代码前置：代码里还有引用的，先把引用迁到设计表，再删。

## 验收标准

- AC1：交易域里每一处指向旧库或过渡库的配置、句柄回落、迁移位置、回落开关都列出来，并写明引用方。
- AC2：无人引用的项删除，并有测试证明删除后启动与相关流程不变。
- AC3：仍有引用的项写明删除条件和删除时要补的测试，不在条件满足前删除。
- AC4：服务器上的环境文件不改，只在文档里列出每台要改的项；每一步都写明哪台服务器（81、.80、166）的哪个 env 键或 `run.sh` 参数要同步改，不改会启动失败还是走错库。
- AC5：每步先写失败用例或守卫测试（删前红），再删代码；每步单独提交。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | §1.1 表（L1–L11） |
| AC2 | §1.2 结论；L7 已按 C1 删除，守卫 `RetiredBeautyMigrationRefTest` 防回流（§5） |
| AC3 | §2 分步计划，每步的删除条件与测试 |
| AC4 | §2「服务器同步」列；[专题 §7](交易开发清单/10-关联/商品到订单-三业态.md#7-要你执行或改的项汇总) |
| AC5 | §2「先写的测试」列；§5 每步证据 |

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
- **第三轮（12-03）**：数据不迁移、旧库设置要从代码里清掉。各步的「等数据」前置删掉，只留代码前置。C2、C3 没有代码前置，直接做。C4–C6 的前置是把仍在用旧表的 Mapper 迁到设计表，规模见 §2.1，待用户定范围（Q7）。

## §2 方案（分步计划）

每步都按档位 1 走：先写失败测试或守卫（删前红）→ 删除 → 跑相关测试与守卫 → 回填 §5、§6，单独提交。顺序按依赖：C2 → C3 → C6 → C5 → C4。C4 要等其余各步与主干迁移都完成。

| 步 | 删什么 | 前置（只剩代码前置） | 先写的测试（删除前应失败或能证明行为不变） | 服务器同步（部署前必须先改，否则见括号） |
|---|---|---|---|---|
| C1 | L7：删掉 shop-app 场景测试里指向已退役美业私有迁移的属性与反射；整类都依赖已删资源的，整类删除 | 已完成（12-02） | 守卫 `RetiredBeautyMigrationRefTest` | 无 |
| C2 | **已完成（12-03，`3c8ae13bf`）**。L2、L3：删除 `canonical-storage`、`canonical-offline-records` 的 `false` 分支与两个属性，旧表专用的 Mapper 方法一起删；设计表成为唯一路径 | **测试改到设计表（§2.2）**。设计表路径就是现有的 `true` 分支，81 已在用（Q4）；「订单.md Q2」唯一选项是开 `canonical-offline-records`，用户 12-03 定清掉旧设置，等于定了。但测试库由旧主库迁移链生成，没有 `ord_payment`、缺设计列，约 30 个场景测试直接查旧表，所以设计表路径在 shop-app 测试里几乎没被覆盖过 | 守卫：生产代码不得再出现这两个属性名（删前红）；`RefundObligationStorageTest` 去掉旧路径用例；门店单、现金收款、退款、活动相关测试在只有新路径下通过 | 81：两个键没人读了，可留可删，不影响启动。.80、166：如果原来是 `false`（旧表），部署后改写设计表；它们连的 `n_trade_v2` 缺设计表时会报 1146。所以 **C2 与 C3 同一次部署**，部署前先把交易、商品句柄改连 `n_trade_full` |
| C3 | L4：`LEGACY_DATABASES` 加 `n_trade_v2`、`n_trade_retail`；同时删掉 `shop.legacy-databases` 覆盖项（它能把整份名单换掉，本身就是绕过旧库守卫的开关） | 无代码前置。**已完成（12-03）** | `LegacyDatabaseGuardTest` 加两条：连到这两个库拒绝启动（删前红）；配置 `shop.legacy-databases` 不再生效 | .80、166：交易、商品句柄的 `shop.datasources.*.url`，以及任何指向 `n_trade_v2`/`n_trade_retail` 的具名句柄，都必须先改成 `n_trade_full`，**否则下次启动直接失败**。哪一台设了 `SHOP_LEGACY_DATABASES`/`shop.legacy-databases`，部署后不再生效。81 已连 `n_trade_full`，不受影响 |
| C6 | **转美业（12-04）**。L8：`BookingReadTables` 与 `shop.booking.rsv-read.*` | **R5**：预约 14 个 Mapper 直接映射 `rsv_*` 并挂交易句柄 | `AppointmentBusinessIT`、`WalkInRecoveryIT` 在不设 `rsv-read.*` 时通过；守卫：源码不得出现 `rsv-read` | 81 `run.sh`：去掉 `shop.booking.rsv-read.platform-schema/trade-schema` 两个参数（留着无害，不再生效）；.80、166 同 |
| C5 | L5：餐饮私有迁移 `food-core/db/industry/food`、`fnb_flyway_history`、`FoodSchemaValidator` | **F1–F5**：餐饮 89 个旧表 Mapper 迁到 `prd_*`、`ord_*` 与行业库设计表 | 餐饮插件全量测试；守卫：交易句柄所连库不再建 `fnb_*`，源码不得出现 `FoodSchemaValidator` | 餐饮私有迁移相关参数同步去掉；餐饮实例要先确认行业库已有设计表 |
| C4 | L1（交易、商品句柄部分）：`trade`、`product` 未绑定时启动失败，不再回落主库 | **主库句柄上交易/商品 Mapper 清零**：现有 79 个（§2.1），即 R2c–R2f、R3、R4、R6、F1/F4/F5 与 37 个未排方案的 Mapper；测试库按 `n_trade_full` 结构单独建 | 守卫：主库句柄上不得有交易表 Mapper（删前红，列出 79 个）；`ModuleDataSourceRegistrar` 测试：`trade`/`product` 未绑定启动失败 | 每台都必须显式配 `shop.modules.trade.datasource`、`shop.modules.product.datasource` 及对应 `shop.datasources.*`，**否则启动失败**。81 已绑；.80、166 未核实 |

### 2.3 R5 → C6 方案（12-04，**已转美业**）

> 12-04 起由 [TDD-美业预约收口行业库](TDD-美业预约收口行业库.md) 取代：资源引擎与预约单整段进行业库、归美业，命令协议取消。下文只留作现状与基线记录。

> 用户 12-04 回 R5-Q1：「美业的预约交给美业处理，尽可能放在行业库完成所有逻辑」。R5 → C6 改由「美业 API 对齐」会话负责，方向是预约逻辑放进行业库，不再走主库 + 交易库的跨库事务；下面的选项甲/乙/丙作废，现状、基线与缺口分析留作交接材料。R5-2（测试交易库按设计结构单独建，`9b72ca615`）本会话已完成，C4 与主干端口继续用。

**现状**：预约资源有两条路，用三个开关切换。81 上三个都开着；测试一个都没开，测的全是旧路径。

| 开关 | 开（81） | 关（测试、默认） |
|---|---|---|
| `shop.booking.rsv-canonical.enabled` | `RsvCommandAcceptance/Completion`、`RsvCreateOrConfirm`、`RsvHoldLookup/Release`、`RsvResourceCapacityRead`：命令回执走统一防重 `sys_idempotent`，占用写 `rsv_booking*` | `ResourceCommandServiceImpl`、`ResourceBookingServiceImpl`：命令写 `mch_resource_command`，占用写 `mch_booking_hold*`、`mch_resource_occupation*`、`mch_booking_owner` |
| `shop.booking.rsv-create.enabled` | `RsvResourceCreateStore`：资源、班表、技能写 `rsv_*` | 写 `mch_resource`、`mch_schedule_rule`、`mch_personnel_skill` |
| `shop.booking.rsv-read.trade-schema` | `BookingReadTables` 把 `mch_resource/_schedule_rule/_personnel_skill` 的读改写成 `<库>.rsv_*`；上面各 `Rsv*` 类用它拼带库名的 SQL | 读旧表 |

**基线（12-04，HEAD `786da25a0`，MySQL）**：17 个类、335 个用例，红 217（失败 190、错误 27），跳过 20。其中 12 个 `scenario/Resource*IT`、`Schedule*IT`、`ActualResourceExecutionIT` 全红：它们要 `-Dresource-booking.test.admin-url`，自己重放 V592–V595 旧迁移，测的是旧 `mch_*` 路径，平时没人跑。`MerchantSubdomainBoundaryTest` 1 红（`StoreMapperScanConfig` 用了 `BookingMappers`，已有问题）。新路径的覆盖在 `shop-merchant` 的 `Rsv*Test` 与美业 `AppointmentBusinessIT`（`CanonicalResourceNativeFixture`，设计结构 `V1__trade_design.sql`）。

**决定点（R5-Q1，要先定）**：新路径在**同一条主库连接**里写防重回执（主库 `sys_idempotent`）和占用（交易库 `rsv_*`，靠 `rsv-read.trade-schema` 拼库名），两库同一事务提交（`RsvCommandCompletion`：「Effect writes must use the same primary connection」）。所以 C6 原写法「Mapper 挂交易句柄、删 `rsv-read.*`」会拆掉这份原子性。

| 选项 | 做法 | 代价 |
|---|---|---|
| 甲（推荐） | 保留同连接跨库事务；库名不再配，启动时从交易句柄的 JDBC URL 取库名，并校验主库与交易库在同一实例（不在就拒绝启动）。删 `BookingReadTables`（只服务旧 Mapper 的读改写）与 `shop.booking.rsv-*` 全部开关 | 交易库与主库必须同实例（81、.80、166 现状都是 .61 同实例）；拆实例时要重新设计 |
| 乙 | 占用改挂交易句柄，防重回执也搬进交易库 | 要在 `n_trade_full` 加防重表（.61 DDL 需批准），等于重做命令回执 |
| 丙 | 两库分开写，按「先回执后占用 + 补做扫描」恢复 | 新增补做扫描与幂等重放，量最大 |

另一个缺口（基础功能域提出）：`PersonnelMapper.countPendingMaintenance` 用 `mch_resource_command.status='ACCEPTED'` 判断「还有未恢复的命令」，新路径的等价判据要从 `sys_idempotent` 里取 `RESOURCE_COMMAND` 未完成的回执，同 R5-Q1 一起定。

**步骤**（每步单独提交，档位 1）：

| # | 内容 | 测试 |
|---|---|---|
| R5-1 | 守卫：生产代码不得出现 `shop.booking.rsv-(canonical\|create\|read)`，不得有 SQL 读写 `mch_booking_*`、`mch_resource_occupation*`、`mch_resource_command`、`mch_resource_bucket`（删前红，列出文件） | 守卫本身 |
| R5-2 | 新路径测试前置：`shop-app` 场景测试的交易库可选按设计 DDL 单独建（`SHOP_TEST_TRADE_DB=separate`，同会员营销库的做法），新路径用例跑在它上面 | 新路径用例在 MySQL 上绿 |
| R5-3 | 去掉三个开关：`Rsv*` 无条件装配；删 `ResourceCommandServiceImpl`、`ResourceBookingServiceImpl` 旧分支、`BookingMappers` 旧 Mapper、`ResourceOccupationSchemaVerifier`、`PersonnelDataScopeRegistration` 里三张旧表；`PersonnelMapper` 两个计数改读新表 | 守卫绿；`Rsv*Test`、美业 `AppointmentBusinessIT`、`WalkInRecoveryIT` 不变；12 个旧路径 IT 删除或改到新路径 |
| R5-3 拆分（12-04 摸底） | 开着 `rsv-canonical` 时，`ResourceBookingPortImpl` 的 `query/execute/reconcile/queryHold/reconcileHold` 仍查旧表 `mch_resource_command`、`mch_booking_hold/owner`；新路径只用 `*Original` 系列。所以分四批：**3a** SPI `ResourceBookingPort` 去掉旧方法，`*Original` 成为唯一入口（调用方：`InternalResourceBookingController`、美业 `RemoteResourceBookingPort`、`AppointmentCoordinator`、`AppointmentPostpaidOrderStore`、`ResourceCandidatesPortImpl`）；**3b** 资源、班表、技能只写 `rsv_*`（`RsvResourceCreateStore` 无条件，`ResourceServiceImpl`/`ScheduleServiceImpl`/`PersonnelServiceImpl` 删旧写）；**3c** 旧 Mapper 的读改成直接读 `rsv_*`；**3d** 删旧实体、`BookingMappers` 旧 Mapper、`ResourceCommandServiceImpl`、`ResourceBookingServiceImpl`、`ResourceOccupationSchemaVerifier`、12 个旧路径 IT，`PersonnelMapper` 两个计数改新判据 | 每批编译 + `shop-merchant`、美业 `beauty-core`、守卫；3d 后守卫绿 |
| R5-4（C6） | 按 R5-Q1 处理库名；删 `BookingReadTables` 与 `rsv-read.*` | 守卫：源码不得出现 `rsv-read` |

服务器同步：81 `run.sh` 的 `rsv-canonical/rsv-create/rsv-read.*` 参数在 R5-3/R5-4 部署后不再生效（留着无害）；.80、166 若没开这三个开关，部署后预约直接走新表，部署前要确认 `n_trade_full` 已有 `rsv_*` 表。

### 2.2 C2 的测试前置（12-03 实测）

先写的守卫 `LegacyTradeStorageSwitchTest` 删前红（9 个文件）、删后绿；10 个类的 `false` 分支与两个属性已删，编译通过。随后按 MySQL 测试库跑相关 48 个测试类：

| 项 | 基线（删前） | 删后 |
|---|---|---|
| 测试数 | 274 | 274 |
| 失败 + 错误 | 6（3 类，均为已有问题） | 85 |

85 个里大部分不是生产代码错，而是测试本身写在旧表上：
- 约 30 个测试类、约 150 处断言直接查 `ord_refund_execution`、`ord_offline_record`、`ord_store_collection`、`ord_pos_activity_line`、`ord_refund_obligation` 的旧列（38 个 `EmptyResultDataAccessException`）。最多的是 `ManualServiceFinancialIsolationIT` 35 处、`AfterSaleRefundExecutionTest` 19 处、`BasicPartialRefundSettlementFlowTest` 11 处。
- 测试库是旧主库迁移链生成的（L6），没有 `ord_payment`，`ord_price_quote_allocation`、`ord_refund_obligation`、`ord_after_sale*`、`ord_sub_order` 缺设计列。已试过在 `schema-test-extra.sql` 按设计 DDL 补表补列（旧列保留），表能建出来。
- 设计表路径暴露的真问题要逐个核：`ord_refund_obligation.after_sale_no` 设计长度 32，测试里的售后号写不进（8 次 `Data too long`）；另有 5 次违反约束。

所以 C2 的前置是：① 测试库补设计表与设计列；② 约 30 个测试类改成断言设计表；③ 逐个核设计表路径的真问题（必要时提 .61 DDL，交用户执行）。用户 12-03 定「现在做」（Q8），按下表分批提交（均在本地 v2，MySQL 为 `SHOP_TEST_DB=mysql`，每步在独立 worktree 里先红后绿）：

| 提交 | 内容 | 前后对比 |
|---|---|---|
| `1e5a3588a` | 测试库补设计表：`ord_payment` 与 8 张交易表缺的设计列，由 `backend/scripts/gen-trade-design-test-overlay.py` 从 `05-n_trade.sql` 生成（旧列保留、补的列可空） | 基线 43 类逐类不变 |
| `a289ab407` | 真问题（见下）＋测试 profile 打开设计表路径＋共用测试助手 `RefundExecutions` | 4 个测试类红→绿 |
| `b6c4fab05` | 批 1：`BizOfflineRecordFlowTest` 断言改 `ord_payment`；生成器加 `--check` | 5F3E → 30/30 |
| `ac60853d7` | 批 2：18 个退款场景测试＋2 个 fixture 改读写 `ord_refund_obligation`（kind=CASH） | 49 类：17 类红 → 只剩基线同样的 3 类旧红 |
| `6d9dde1d5`、`85b2be5fc`、`764467282` | H2 兼容：约束名全 schema 唯一（`uk_ord_payment_*`）；JSON 列在测试库按 TEXT；`IF()` 改 `CASE` | H2 上现金单三个类 27F/4F/1F → 全绿 |
| `3c8ae13bf` | C2 本体：删开关与 `false` 分支、旧表专用 Mapper；测试 profile 去掉开关 | 守卫删前红（9＋3 个文件）删后绿；MySQL 与 H2 本体前后一致 |

设计表路径核出的问题与结论：
- **读旧表的三处读者**（真问题，已修）：门店换绑历史检查 `StoreRelinkHostFactsPortImpl` 读 `ord_offline_record`；结账「子单有无在办退款」`CheckoutMappers.LineMapper.refundWork` 与拆单回退队列 `RefundSplitBackPortImpl` 读 `ord_refund_execution`。开设计表后它们看不见新数据，改读 `ord_payment` / `ord_refund_obligation`。
- **单号长度**：真实售后号是 `BizKey` 的 `AS`＋yyMMdd＋10 位 = 18 位，执行号 `RF-`＋售后号 = 21 位，都在设计长度 32 内。写不进的是测试自造的 33 位单号（`"A"/"S"+UUID`），属测试数据不合规，已改测试；不涉及库表契约。
- **其余**：设计路径上跳过的库存义务记 `SKIPPED`（旧路径是 `NOT_REQUIRED`），断言已改；删旧 `RecordMapper` 后 `OrdOfflineRecord` 的 lambda 缓存没了，现金单列表改用列名条件。
- **仍红、与 C2 无关**（改前改后一致）：`AfterSaleRefundExecutionTest` 2 个 `ClassCastException`；`ManualServiceFinancialIsolationIT` 3 个（依赖本机路径 `/beauty-data/ai-shop-codex/`、`HikariDataSource` 解包、柜台商品前置；H2 上还在建手工单处 FORBIDDEN）；`StoreOrderMysqlTest` 没配 `COMMERCE_MYSQL_URL`；`SchemaSeedReplayTest` 在更早的基线就红。

### 2.1 C4–C6 前置的迁移规模（12-03 统计，`05-Mapper/mappers.tsv`）

| 前置 | 内容 | 规模 | 归属 |
|---|---|---|---|
| R5（C6） | 预约 `mch_*` 资源 → `rsv_*` | 14 个 Mapper | 独立方案，B2 前置 |
| F1–F5（C5） | 餐饮 `fnb_*` 并入 `prd_*`、到店单、`ord_item_component`、只读快照 | 89 个 Mapper（其中 29 个在主库句柄上） | 餐饮分支 |
| 主库清零（C4） | 主库句柄上的交易/商品 Mapper | 79 个（基座 50、餐饮 29），77 个连非设计表。已排方案：R3 7、R2e 6、R2c 6、R2f 5、R4 4、R2d 3、F1 3、R6 2、H1 2、其他 4；**未排方案 37 个** | 主干 T0–T4 |

C4 的「测试库按 `n_trade_full` 结构单独建」还要清掉旧迁移链留在场景测试库（`schema-test.sql` / `schema-mysql-test.sql`）里、设计 DDL 没有的结构，设计路径会撞上：`ord_order` 的 `ck_counter_order_party`（V602/V615/V693，门店会员单带 `user_no` 被拒）、`ord_price_quote` 的 23 条旧 CHECK（如 `status` 只许 READY/EXPIRED/SUPERSEDED），以及旧链 NOT NULL 无默认、设计里可空或有默认的列（`created_at`、`created_by`、报价金额列等）。`StoreOrderMysqlTest` 已在复制出来的表上按设计 DDL 对齐（`5527adbda`），C4 建好设计结构后那段对齐可删。

三项合起来就是交易主干与两个业态分支的大部分迁移，一次清理做不完。按要求先停下报给「商品訂單域」，由用户定范围与先后（Q7）。

#### 2.1.1 C4 未排方案的 Mapper（12-04 重算后 34 个，补方案）

12-04 按 HEAD 重跑 `trade-dev-inventory.py`（输出到临时目录，未覆盖仓库清单）：主库句柄上碰交易/商品/餐饮表的 Mapper 72 个，其中未排方案的从 12-03 的 37 个降到 34 个（基座 10、餐饮 24；差额是期间别的会话删掉的）。去向全部按 `db-split-manifest.csv` 定，分组如下：

| 新方案 | Mapper（旧表） | 去向（manifest） | 谁做 | 卡点 |
|---|---|---|---|---|
| A1 审计并入 | 基座 `TradeMappers.StatusLogMapper`、`OrderStatusLogMapper`（`ord_status_log`）、`ServiceExecutionMapper.ActionMapper`（`ord_service_execution_action`）、`TradeMappers.ChannelFundingHistoryMapper`（`ord_channel_funding_history`）；餐饮 `FoodMappers.ActionLogMapper`（`fnb_action_log`） | 基础能力库统一审计 `sys_audit_log`（02-n_common） | 本会话改写入方；审计写入端口归基础功能域 | 需基础功能域给出审计写入端口（或确认直接挂 `common` 句柄写 `sys_audit_log`） |
| I1 开票并入 | `TradeMappers.InvoiceDataFillMapper`（`ord_invoice_data_fill`）、`TradeMappers.InvoiceRequestMapper`、`order.mapper.InvoiceRequestMapper`（`ord_invoice_request`） | `ivc_invoice_application`（12-n_service，`invoice` 句柄） | 本会话 | `ord_invoice_data_fill` 是门店单补资料（StoreOrderMysqlTest 在用），并入前要核字段映射 |
| J1 任务游标 | `OrderPointsRecoveryCursorMapper`、`OrderPointsWorkCursorMapper`、`OrderPointsRefundRetryMapper` | 任务库 `job_cursor`（14-n_job） | 本会话 | 积分退还已并入 `ord_refund_obligation`（C2），先核这三张是否还有读写方，没有就直接删 |
| F6 餐饮二套库存账退役 | 餐饮 `ProductionConsumption(Line)Mapper`、`ReturnStockDispositionMapper`、`Stock{Balance,Command,Item,Movement,Reservation,ReservationItem}Mapper`、`StockSync{Config,Delivery,Difference,ItemState,Mapping,Reconciliation}Mapper`（15 个） | 退役，改走库存库（`inventory` 句柄） | 餐饮会话（不动 food-core） | 随 C5 |
| F7 餐饮桌边身份与设备 | `DiningIdentityMappers.{Authorization,Device,Operation}Mapper`、`FoodMappers.{GuestSession,TableToken}Mapper`（5 个） | `guest_session`、`mch_store_device`、`mch_store_code`（平台基础库）；`fnb_identity_operation` 不建表（应用层防重） | 餐饮会话；平台表归基础功能域 | **设计缺口**：`guest_session`、`mch_store_device` 在设计 DDL 里还没有建表语句，只有 `mch_store_code`（01-n_platform）|
| F8 餐饮日结并入支付 | `FoodMappers.Close{Run,Adjustment,Exception}Mapper`（3 个） | `stl_settlement`（类型=日结）、`pay_exception` | 餐饮会话；支付侧归 pay 会话 | 随 C5 |

本会话做 A1、I1、J1（基座 10 个），其余 24 个归餐饮分支（F6–F8），C4 收口时一并核对。

L6、L9–L11 不在交易域清理范围：L6 要等全部模块离开主库，L9 属会员域，L10、L11 是历史记录。

服务器上每台要改的项列在专题 §7，本仓库不改服务器文件。

## §3 不在本步

- 写任何 .61 DDL/DML。迁移 `n_trade_v2` 等旧库的交易数据：Q5 已定不迁移，任何一步都不做。
- 改 .80/.81/166 上的 env 或 `run.sh`。
- n_base 合库涉及的平台/公共句柄（交给基礎功能域）。

## §4 风险

- **C2 提前做**：.80 的交易句柄连 `n_trade_v2`，那里有旧表、也有设计表。删掉旧分支后 .80 的现金单改写 `ord_payment`，`ord_offline_record` 里的历史单就读不到了。Q5 已定不迁移，所以这些历史单读不到是预期结果，不再需要迁移。C2 前只需确认 .80 已切到 `n_trade_full`，或者接受 .80 上的旧单不可见。
- **v2 在 C2 落地前部署到开关为 `false` 的环境**：`a289ab407` 之后，换绑预检、结账退款工作与拆单回退队列只读设计表。开关仍为 `false`（写旧表）的环境上，这三处会少看到数据：换绑预检漏掉旧表里的现金单、结账看不到在办的现金退款、回退队列漏单。所以 v2 部署到这类环境前，必须带上 C2（`3c8ae13bf`）一起部署；C2 部署后两个开关已不存在，统一写设计表。
- **C3 部署前没改 env**：.80、166 的交易句柄还连 `n_trade_v2` 时，带 C3 的包一部署就起不来。所以部署 C2、C3 前，先按专题 §7 把这两台的句柄改连 `n_trade_full`。代码可以先提交，部署必须等 env。
- **静态盘点的盲区**：拼接 SQL、反射取 Bean 看不到（专题 §1 边界）。所以每步删除前都要按 TSV 再核一次引用。

## §5 对账三 · 实现 → 需求

| AC | 证据 |
|---|---|
| AC2（C2） | 守卫 `arch/LegacyTradeStorageSwitchTest`：删前红（9 个生产文件读开关、3 个文件有旧表 SQL），删后绿；MySQL 51 类测试集只剩基线同样的 3 类旧红；H2 同一测试集本体前后一致。测试前置与真问题见 §2.2 |
| AC2（C3） | `LegacyDatabaseGuardTest` 新增 2 条（过渡库拒绝启动、名单不能被配置覆盖）删前红、改后绿；`shop-store-mybatis` 124 测全过；`EmbeddedDomainDataSourceTest` 5 过 |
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
- C2（12-03）：测试前置 `1e5a3588a`、`a289ab407`、`b6c4fab05`、`ac60853d7`、`6d9dde1d5`、`85b2be5fc`、`764467282`，本体 `3c8ae13bf`（明细见 §2.2）。生产代码：删两个开关与 10 个类里的 `false` 分支，删 `OfflineRecordMappers`、`TradeMappers.StoreCollectionMapper`、`PosActivitySaleMapper` 的 5 个旧方法；三处读者改读设计表；`OfflinePaymentMapper` 的 `IF()` 改 `CASE`。
- R5 → C6 转美业（12-04）：用户回 R5-Q1「美业的预约交给美业处理，尽可能放在行业库完成所有逻辑」。本会话停 R5-1/3/4，交接给「美业 API 对齐」；R5-2 已完成（`9b72ca615`）。只改文档。
- Q7 裁决（12-04）：用户定「全部做」，分派见 §7 Q7；本条只改文档。
- C3（12-03，`46f303d4a`）：`ModuleDataSources.LEGACY_DATABASES` 加两个过渡库；`ModuleDataSourceRegistrar.rejectLegacyTarget` 不再读 `shop.legacy-databases`；`LegacyDatabaseGuardTest` 加 2 条。
- Q5 裁决（12-03）：只改文档：本文件 §1.1 L11、§1.2、§2 C3、§3、§4、§7，专题 §4/§6/§7/§8，`deploy/ume/trade-legacy-verify/README.md` 注明 Q1–Q3 不再需要。
- 第一轮（12-02）：只改文档与只读脚本：专题 md/TSV、`trade-three-industry-matrix.py`、`deploy/ume/trade-legacy-verify/`、本文件、交易开发清单 README 与重新生成的清单文件。

## §7 待确认

| 编号 | 问题 | 推荐 |
|---|---|---|
| Q4 | .81 `canonical-storage` 键名配错（实为 false）；`canonical-offline-records` 已开；.80 未核实 | **已定甲，81 已执行，待 pocket 回归**：12-02 13:20Z「商品訂單域」改键名并重启（备份 `retail-v2-notification.env.before-canonical-storage-20261202`，13:21:44Z 启动完成，health 200）；生效值等 pocket 现金收款付清实测确认（专题 §5.1） |
| Q5 | `n_trade_v2` 已有数据迁不迁 | **已定：不迁移**。用户 2026-12-03「n_trade_v2 以及其他旧的数据库的交易数据不用迁移」。范围包括 `n_trade_v2`、`n_trade_retail`、`ai_shop_ume` 里的交易数据；专题 §4 的 Q1–Q3 行数与差集核对不再需要 |
| Q6 | 何时把 `n_trade_v2`、`n_trade_retail` 列入旧库黑名单 | **已定**：用户 12-03「要从代码中清理掉旧的数据库设置」，代码现在就加（C3）；.80、166 部署前先改交易句柄（专题 §7） |
| Q8 | C2 的测试前置（§2.2：测试库补设计表、约 30 个测试类改断言、核设计表路径的真问题）是否现在做 | **已定：现在做**（用户 12-03），已按 §2.2 分批完成 |
| Q7 | C4–C6 的前置迁移（R5、F1–F5、主库句柄上 79 个交易/商品 Mapper）做多少、先后 | **已定：全部做**（用户 12-04）。按 README §4.1 顺序：R5 → C6、主干 R2c–R6 → C4 由本会话做（先补 37 个未排方案的 Mapper 方案）；F1–F5 → C5 交给餐饮会话；C4 等 R5、F1–F5 完成后收口 |
| — | L7 的美业测试由谁删 | **已定**：用户 12-02「三业态都在本会话处理」，已按 C1 删除 |
