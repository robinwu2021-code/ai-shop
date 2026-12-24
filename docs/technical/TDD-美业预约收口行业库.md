# TDD-美业预约收口行业库

档位：2（换存储、拆掉宿主与来源之间的命令协议，不可逆）· 依据：用户 2026-12-04「美业的预约交给美业处理，尽可能放在行业库完成所有逻辑」「先整理设计方案，所有的预约功能放到行业库，需要订单再调用订单服务」「美业针对交易库的操作，尽可能的是调用零售的api。而不是自己操作交易库」· 产出：本文件；[ADR-068](ADR/ADR-068-门店交易库按耦合簇换表与行业插件公用部分并回.md) 修订三

状态：**已确认（12-04，§7 Q1–Q6 已定）**；ADR-068 修订三已记
前序：[TDD-交易域旧库配置清理](TDD-交易域旧库配置清理.md) §2.3（R5 → C6，本文件取代其中的步骤表）· [TDD-预约资源改走平台接口](TDD-预约资源改走平台接口.md)（`StaffEmploymentFactsPort`，照用）· [TDD-美业域迁移新库](TDD-美业域迁移新库.md) §2.13、§2.14（本文件推翻其中「宿主回执写 `sys_idempotent`、同一主连接写全限定交易表」的做法）· ADR-068 修订二（餐饮：订单域与业务域分开、跨域用补偿，本文件对美业照做）
创建：2026-12-04 · 最后更新：2026-12-10（§2.11）

## 起因

预约现在分在三个地方：

1. **资源引擎在平台**（`shop-merchant` 的 `merchant/booking`，43 个类）：资源、班表、技能、时段容量、占用。它有两套存储，用三个开关切：旧的 `mch_*`（测试与默认）和新的 `rsv_*`（81）。
2. **预约单在交易库**（`ord_appointment`、`_item`、`_revision`、`_command`，美业插件经交易句柄读写）。
3. **两者之间是一套跨进程命令协议**：美业发资源命令 → 平台受理、回调美业要许可（`ResourceSourceAuthorityPort`）→ 平台执行并写回执 → 美业按回执对账、恢复。新路径的回执写主库 `sys_idempotent`，占用写 `n_trade_full.rsv_*`，两库同一条主连接同一事务（`RsvCommandCompletion`「Effect writes must use the same primary connection」），库名靠 `rsv-read.trade-schema` 拼。

这套协议存在的唯一理由是「资源归平台、预约归美业」两方各自记账。资源只有美业在用（`TDD-预约资源改走平台接口` §0 已查实），用户定了预约整段归美业、放行业库，那么**两方变一方，协议就没有存在的必要**：预约单、修订、占用、时段容量在同一个行业库里，一次本地事务写完。需要订单时，美业调订单服务。

## 验收标准

- AC1：预约的全部业务数据（资源、班表、技能、时段容量、占用、占用单元、分段，预约单、预约内容、预约修订）只在行业库 `n_industry`，经行业句柄读写；生产代码不再有 SQL 读写 `mch_resource*`、`mch_booking_*`、`mch_schedule_rule`、`mch_personnel_skill`、交易库的 `rsv_*` 与 `ord_appointment*`。
- AC2：新约、改约、取消、爽约、到店开始、结束服务，预约这边的状态变化在**一次行业库本地事务**里完成；不跨库写、不写主库 `sys_idempotent`、不拼库名。
- AC3：同一请求键重放返回原结果；同键异参返回冲突；同一预约同一时刻只有一个变更生效；同一资源时段不超卖（并发下由数据库条件更新与唯一约束保证）。
- AC4：美业生产代码不再直接读写交易库（不再有交易句柄的 Mapper、数据源、事务管理器）；要订单的地方（到店后付开单、订金抵扣、结账）由美业调零售的订单接口，缺的接口列成清单（§2.10）。订单服务不再反查预约或资源；跨域不用事务，按业务键可重复执行，失败向前补做或补偿，两边对不上以订单域为准。
- AC5：删除 `shop.booking.rsv-canonical` / `rsv-create` / `rsv-read.*` 三个开关、`BookingReadTables`、平台的资源命令协议（受理、许可、回执、对账）及其内部端点；守卫防回流。
- AC6：平台人员维护不再写、不再读预约表；`known-platform-table-access.txt` 只减不增。
- AC7：预约相关测试在 MySQL 上不比基线（§1.4）差；新路径用例跑在按设计 DDL 建的独立行业库上。
- AC8：81 要跑的 DDL 先写成脚本（只读核对 → 备份 → 执行 → 核对），经用户批准后再执行。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | §2.1 表清单；§2.5 B2、B3 迁到 `beauty-core` 的 `booking` 包，Mapper 一律 `IndustryTableMapper` |
| AC2 | §2.2 一次本地事务的写法；§2.5 B3 |
| AC3 | §2.3 防重与并发 |
| AC4 | §2.4 订单协作；§2.10 交易库读写逐项去向与零售接口缺口；§2.5 B3、B4 |
| AC5 | §2.6 删除清单；守卫 `LegacyBookingStorageTest`（§5） |
| AC6 | §2.7 平台人员与缺口 |
| AC7 | §2.8 测试；§5 |
| AC8 | §2.9 81 DDL |

**孤立项**：无。`mch_appointment_slot`（零售商品预约时段，`AppointmentSlotPort`，订单服务在用）不是本文件的「资源预约」，不动；餐饮订位（`fnb_reservation` 等）已在行业库，不动。

## §1 现状与影响面

### 1.1 平台预约引擎（`backend/shop-merchant/.../merchant/booking`）

| 部分 | 类 | 开关开（81） | 开关关（测试、默认） |
|---|---|---|---|
| 资源命令受理、终态回执 | `RsvCommandAcceptance`、`RsvCommandCompletion` | 回执写主库 `sys_idempotent`（`RequestIdempotencyPort`） | `ResourceCommandServiceImpl` 写 `mch_resource_command` |
| 占用、确认、替换、释放、开始/结束使用 | `RsvCreateOrConfirm`、`RsvHoldRelease`、`RsvHoldLookup` | 主连接上写 `` `n_trade_full`.rsv_booking* `` | `ResourceBookingServiceImpl` 写 `mch_booking_hold*`、`mch_resource_occupation*`、`mch_booking_owner` |
| 容量读 | `RsvResourceCapacityRead` | 读 `rsv_resource_bucket/booking/_unit/_segment` | 旧 Mapper |
| 资源、班表、技能写 | `RsvResourceCreateStore` | 写 `rsv_resource/_schedule_rule/_personnel_skill` | `ResourceServiceImpl`、`ScheduleServiceImpl`、`PersonnelServiceImpl` 写 `mch_*` |
| 读改写 | `BookingReadTables` | 把旧 Mapper SQL 改写成 `<库>.rsv_*` | 不改 |
| 许可回调 | `ResourceSourceAuthorizationServiceImpl` | 回调美业 `AppointmentSourceAuthorityPortImpl` | 同 |
| 端口 | `ResourceBookingPortImpl`、`ResourceCandidatesPortImpl`、`ResourceFactsPortImpl`、`ResourceCommandFactsPortImpl`、`ScheduleWindowsPortImpl` | 只有 `*Original` 系列走新路径；`query/execute/reconcile/queryHold/reconcileHold` 仍查旧表 | 旧表 |
| 内部端点 | shop-app `InternalResourceBookingController`、`InternalResourceRecoveryController`、`InternalMerchantFactsController`（资源、班表、技能部分） | 供 standalone 美业经 `beauty-channel` 的 `Remote*Port` 调 | 同 |
| B 端端点 | `BizResourceController`（`/biz/resources`）、`BizScheduleController`（`/biz/schedules`、`/biz/schedule-rules`），权限 `biz:store:admin` | `b-app`、`c-app`、`ops-web` 里**没有调用方**（12-04 grep） | 同 |

调用方（12-04 grep，只列生产代码）：资源端口的调用方**只有美业插件**（`beauty-core` 15 个类、`beauty-channel` 7 个 `Remote*Port`）和交易侧一处 `AppointmentPostpaidOrderStore`（后付开单时 `queryOriginal` 反查资源「开始使用」回执）。`PersonnelFactsPort` 的技能部分也只有美业用。

### 1.2 美业预约（`beauty-core`）

- 预约单四张表在交易库（`BtyAppointment*` 实体映射 `ord_appointment*`，`TradeTableMapper`）；工单、服务任务等 12 张在行业库（`IndustryTableMapper`）；`bty_appointment_operation` 暂在主库（4-7、4-8 待退役）。
- `beauty-core` 已有行业句柄全套（`BeautyPersistenceConfiguration` 按标记接口分两个 `@MapperScan`，`INDUSTRY_TX_MANAGER`），也有按设计 DDL 建的测试行业库（`src/test/resources/db/n_industry/V1、V2`，`BeautyIndustryDatabaseIT`）。
- `BeautyAppointmentConfiguration` 第 70、148 行读 `rsv-canonical`，决定用不用 `*Original` 协议。
- 订金：已按 [TDD-美业订金线下记账](TDD-美业订金线下记账.md) 在订单侧线下记一笔、单号填预约号，不碰预约表。

### 1.3 已知缺口（交接 + 基础功能域）

| # | 缺口 | 位置 |
|---|---|---|
| G1 | `countPendingMaintenance` 用 `mch_resource_command.status='ACCEPTED'` 判断「还有未恢复的命令」 | `MerchantMappers.PersonnelMapper` 333 行；调用：`PersonnelServiceImpl:405`、`ResourceServiceImpl:204`、`ScheduleServiceImpl:315` |
| G2 | `countResourceWork` 读 `mch_resource_bucket`、`mch_booking_hold_unit` | 同上 338 行 |
| G3 | `PersonnelDataScopeRegistration` 19–22 行登记三张旧表；`ResourceOccupationSchemaVerifier` 校验旧占用表结构 | `shop-merchant` |
| G4 | `mch_resource_command`、`mch_booking_owner` 的去向没设计（BS-4-3「待设计」） | `TDD-美业域迁移新库` 389、840 行 |
| G5 | 平台建人员时在平台事务里经 `RsvResourceCreateStore` 建 STAFF 资源；停用前查预约占用 | `PersonnelServiceImpl` 173、234、393–425 行 |
| G6 | 交易侧后付开单反查资源回执，订单域依赖预约 | `AppointmentPostpaidOrderStore:196`、`AppointmentPostpaidAdmissionPort.Start.accepted` |

### 1.4 基线（HEAD `786da25a0`，`SHOP_TEST_DB=mysql`，forkCount=4，交接会话实测）

17 个类、335 例：红 217（失败 190、错误 27），跳过 20。12 个 `scenario/Resource*IT`、`Schedule*IT`、`ActualResourceExecutionIT` 要 `-Dresource-booking.test.admin-url`，测旧 `mch_*` 路径，全红；`MerchantSubdomainBoundaryTest` 1 红（`StoreMapperScanConfig` 用了 `BookingMappers`）。新路径覆盖：`shop-merchant` 的 `Rsv*Test`、美业 `AppointmentBusinessIT`（`CanonicalResourceNativeFixture`）、`WalkInRecoveryIT`。实现开工前在当时的 HEAD 重测一次作为对照。

### 1.5 明确不受影响

零售商品预约时段（`mch_appointment_slot`）、餐饮订位与占台、平台人员与任职（`mch_personnel*` 仍归平台，美业经 `StaffEmploymentFactsPort` 读）、订单金额与收款、订金线下记账。

## §2 方案

### 2.1 行业库放哪些表

| 设计表（新，`n_industry`） | 来自 | 变化 |
|---|---|---|
| `rsv_resource` | `n_trade.rsv_resource` | 原样（含 `uk_mch_resource_personnel`：一人一个 STAFF 资源） |
| `rsv_schedule_rule` | `n_trade.rsv_schedule_rule` | 原样 |
| `rsv_personnel_skill` | `n_trade.rsv_personnel_skill` | 原样 |
| `rsv_resource_bucket` | `n_trade.rsv_resource_bucket` | 原样（`held_qty/confirmed_qty/occupied_qty` 做条件更新的计数） |
| `rsv_booking` | `n_trade.rsv_booking` | 原样（`current_key` 生成列 + 唯一约束仲裁「一个来源单只有一条当前占用」，取代 `mch_booking_owner`） |
| `rsv_booking_unit` | `n_trade.rsv_booking_unit` | 原样 |
| `rsv_booking_segment` | `n_trade.rsv_booking_segment` | 原样 |
| `bty_appointment` | `n_trade.ord_appointment` | 改名（Q1）；列不变 |
| `bty_appointment_item` | `n_trade.ord_appointment_item` | 改名；列不变 |
| `bty_appointment_revision` | `n_trade.ord_appointment_revision` | 改名；**加** `request_key_hash char(64)`、`request_hash char(64)` 与唯一键 `(tenant_no, entity_no, store_no, action, request_key_hash)`（§2.3）；**去掉**只为跨方协议存在的列：`next_retry_at`、`applying_key`（及其唯一键与扫描索引）、状态 `APPLYING/RELEASING`（见下） |
| ~~`ord_appointment_command`~~ | — | **不建**。它是美业发给宿主的命令账本，宿主没了它就没了（G4 一并了结：`mch_resource_command`、`mch_booking_owner` 也不建） |

`rsv_` 前缀保留：它是「资源预约」这一能力的表族，现在只有美业用，以后餐饮若要并入也不用再改名。表结构由 `scripts/gen-retail-ddl.py` 生成进 `06-n_industry.sql`（同「从交易库移来的 5 张」的做法），`05-n_trade.sql` 删掉这 11 张。

修订状态收成：`DRAFT` 草稿 → `CONFIRMED` 生效 / `REJECTED` 资源不足；`SUPERSEDED` 被新版取代、`EXPIRED` 草稿过期、`DISCARDED` 放弃（12-24 起代码里没有这个状态：从没写过，任务 6.11 删了常量，列注释不改）。原来的 `APPLYING`（命令已发、等宿主）与 `RELEASING`（等宿主释放）只在两方协议下才有「在途」，一方本地事务里不存在。

**主库 `bty_appointment_operation`**：本批一起退役（4-7、4-8 原计划），它记的「操作进度、租约」由修订行本身承担。

### 2.2 一次本地事务怎么写

以新约为例（改约、取消、爽约、到店开始、结束同理，只是动的行不同）。全部在 `INDUSTRY_TX_MANAGER` 一个事务里，`READ COMMITTED`：

1. 按请求键插修订行（`DRAFT` 已存在时按预览号锁它）。键冲突 → 走 §2.3 重放。
2. 锁资源根：按 `resource_no` 排序后 `SELECT … FROM rsv_resource … FOR UPDATE`（沿用现在 `RsvCreateOrConfirm` 的根锁顺序，防死锁）。
3. 读班表窗口与技能（本库，同一快照），任职经 `StaffEmploymentFactsPort` 读一次（平台接口，只读，不加锁；与 `TDD-预约资源改走平台接口` §2.3 一致：先锁本库资源根，再读任职并比对）。
4. 时段桶：`INSERT … ON DUPLICATE KEY` 补桶，再 `UPDATE rsv_resource_bucket SET held_qty=held_qty+? WHERE … AND held_qty+confirmed_qty+occupied_qty+cleaning_qty+? <= capacity`，影响行数不对 → 整体 `REJECTED`（修订行记拒绝码，占用不写）。
5. 写 `rsv_booking`（`is_current=1`，`current_key` 唯一键保证同一预约单只有一条当前占用）与 `rsv_booking_unit`。
6. 修订行 `CONFIRMED`，预约单 `current_revision`、`hold_no`、`version+1`（`WHERE version=?`）。
7. 提交。

改约：同一事务里旧占用 `is_current=0, status=RELEASED, replaced_by_hold_no`、旧单元释放、桶回减，新占用按 4–5 写；不再需要「原占用抵扣」的跨方证据核对（`TDD-美业域迁移新库` §2.13 里「改约的原占用抵扣暂不开放」这一限制随之解除）。

预留过期：`LOCAL_TTL` 的占用由美业的恢复任务（现 `AppointmentRecoveryJob`）按 `idx_booking_hold_2 (status, expires_at)` 扫到期行，逐条一个短事务释放。

### 2.3 防重与并发（不再写 `sys_idempotent`）

| 事实 | 唯一归属 | 做法 |
|---|---|---|
| 请求防重 | 修订行 `request_key_hash` 唯一键 | 照行业库已有的 `bty_service_submission.request_key_hash`。键 = `IdempotencyScope.requestHash(tenant, entity, store, action, key)`；`request_hash` 存规范化请求体摘要。重放：按键查到修订行，摘要相同 → 按修订行与预约单原样组装返回；不同 → `CONFLICT`。插入与业务写同一事务，**回执就是业务行本身**，不存在「回执提交了、效果没提交」 |
| 同一预约只有一个变更生效 | 预约单 `version` 条件更新 | `UPDATE bty_appointment … WHERE version=?`，0 行 → `CONFLICT` |
| 同一来源单一条当前占用 | `rsv_booking.current_key` 唯一键 | 取代 `mch_booking_owner` |
| 资源不超卖 | 桶的条件更新 + 资源根行锁 | §2.2 第 2、4 步 |

用户 11-28 定过「业务库只存业务数据、防重是功能能力，走 `n_common` 统一防重」。那条规则的前提是防重回执与业务效果分在两处也能对上；现在要求「不跨库」，回执若仍在 `n_common`，就又回到两库一事务。所以这里用业务行自带的唯一键充当防重，不另建防重表（Q4 请用户确认）。

### 2.4 要订单时调订单服务（照 ADR-068 修订二）

预约域（行业库）管过程，订单域（交易库）管单与钱；跨域不开事务、不跨库加锁，每一步带由业务单号派生的业务键，可重复执行；对不上以订单域为准；进度记在美业自己的业务行上，由现有恢复任务扫描补做，不建 saga 表。

| 场景 | 顺序 | 失败与未知 |
|---|---|---|
| 订金 | 不变：订单侧线下记账，单号填预约号；预约这边只显示 | — |
| 到店开始服务（后付开单） | ① 美业本地事务：占用 `IN_USE`、开分段、服务任务进入「待开单」② 调订单服务 `AppointmentPostpaidAdmissionPort.admit / recordStarted`，业务键 = 预约单号 + 修订号 + 服务行号 ③ 回写订单号、子单号到美业行 | 订单拒绝：美业本地补偿（分段作废、占用回到 `CONFIRMED`、任务退回）；结果未知：恢复任务按同一业务键再调（订单侧按键返回原结果） |
| 结束服务 | 美业本地结束分段、占用 `FINISHED` → 调订单服务记交付份数 | 向前补做 |
| 取消、爽约 | 美业本地释放占用、修订落账 → 有订金的由店员在订单侧处理（现状） | 不涉及订单写 |
| 结账 | 归 R2c（原美业会话在做），本文件不改；只要求它不再读资源回执 | — |

**订单服务的契约变化（G6）**：`AppointmentPostpaidAdmissionPort.Start` 去掉 `Receipt accepted`（资源受理回执），改为美业给出的开始事实 `(appointmentNo, arrangementRevision, segmentNo, startedAt)`；`AppointmentPostpaidOrderStore` 删掉 `observeResourceStart` 与对 `ResourceBookingPort` 的依赖。订单侧照旧校验它自己的事实（订单、履约单元、人员任职、权限），不再判断「资源是否真的开始了」——那是预约域的事实，由调用方负责。

### 2.5 分批计划（每批单独提交，到本地 v2，不推送）

| 批 | 内容 | 测试（先写，删前红） |
|---|---|---|
| B0 | **已完成**：本文件定稿、ADR-068 修订三 | 无（文档） |
| B1 | **结构与测试底座**：`gen-retail-ddl.py` 把 11 张表移到行业库并按 §2.1 改；重生 `05/06` DDL；美业测试行业库 `V1__industry_design.sql` 同步；`BeautyIndustryTables`/`BeautySchemaCheck` 改为在行业句柄核对这 10 张；`deploy/ume/beauty-booking-industry/`（§2.9）；守卫 `LegacyBookingStorageTest` 进仓库（此时红） | `BeautyIndustryDatabaseIT` 在新结构上绿；`gen-retail-ddl.py --check` |
| B2 | **资源引擎搬进美业**：`beauty-core` 新包 `ai.neargo.shop.beauty.booking`（`entity`/`mapper`/`service`/`policy`），实体映射行业库 `rsv_*`，Mapper `IndustryTableMapper`。逻辑取自 `Rsv*` 新路径（容量读、占用写、释放、到期），去掉库名拼接、回执与许可；资源/班表/技能维护取自 `ResourceServiceImpl`/`ScheduleServiceImpl` 的 `rsv` 分支；`RsvPlatformJoin` 照用（经 `StaffEmploymentFactsPort`）。B 端 `/biz/resources`、`/biz/schedules`、`/biz/schedule-rules` 不搬（Q5 定删除，B5 随平台包删） | 从 `shop-merchant` 的 `Rsv*Test` 迁来的单测；新 IT 跑在独立行业库：并发同资源、同来源、改约、过期释放、跨店 STAFF、清洁段 |
| B3 | **预约单收进行业库、去掉命令协议**：`BtyAppointment*` 改 `IndustryTableMapper` 映射 `bty_appointment*`；`AppointmentCoordinator`、`AppointmentPreparation`、`AppointmentPersistence`、`ReceptionCoordinator`、`WorkOrder*` 改调本地 `booking` 服务，按 §2.2 一个事务；删 `AppointmentSourceAuthority*`、`AppointmentSubmissionReceipts`、`HoldEvidence`、`BtyAppointmentCommand`、`BtyAppointmentOperation`；`AppointmentRecoveryJob` 只剩过期草稿与过期预留；`BeautyAppointmentConfiguration` 去掉 `rsv-canonical` | `AppointmentBusinessIT`、`WalkInRecoveryIT` 改到独立行业库、不设任何 `rsv-*` 仍绿；重放、同键异参、并发改约 |
| B4 | **订单边界**：美业到店后付开单改调 T1 `OrderPlacementPort`（§7 Q7；旧 `AppointmentPostpaidAdmissionPort`/`AppointmentPostpaidOrderStore` 已在 B5 删除）；`ServiceTaskExecutionServiceImpl` 按 §2.4 顺序与补偿；美业生产代码不用交易句柄的守卫并进 `LegacyBookingStorageTest`。**等 T0 报价端口**（T1 只认 T0 报价，`spi.trade.QuotePort` 尚无） | 新写后付开单 IT；订单拒绝后美业补偿、结果未知后补做 |
| B5 | **平台删除**（§2.6）、平台人员（§2.7） | 守卫 `LegacyBookingStorageTest` 绿；`ArchitectureTest`；`PlatformTableAccessTest`；`MerchantSubdomainBoundaryTest` 的已有 1 红随 `BookingMappers` 删除转绿 |

B2、B3 之间预约在本地会短暂两套并存（新包已建、旧调用未切），只在同一批次的提交序列里，不发布中间态。81 只在 B5 之后整包发布。

### 2.6 删除清单（B5）

- 开关：`shop.booking.rsv-canonical.enabled`、`shop.booking.rsv-create.enabled`、`shop.booking.rsv-read.platform-schema`、`shop.booking.rsv-read.trade-schema`；`BookingReadTables` 及 `BookingReadTablesTest`。
- `shop-merchant/.../merchant/booking/**` 整包（43 个类：旧实体 13 个（含主库的班表变更日志 `mch_schedule_change_log`，新路径本来就不写它）、`BookingMappers`、`ResourceCommandServiceImpl`、`ResourceBookingServiceImpl`、`ResourceAdmissionServiceImpl`、`ResourceSourceAuthorizationServiceImpl`、`ResourceOccupationSchemaVerifier`、全部 `Rsv*`、全部端口实现）；`AppointmentSlot*` 两个类与 `MchAppointmentSlot`、`AppointmentSlotMapper` **除外**，挪到 `merchant` 其他包，零售在用。
- `shop-base` 的 `spi/resource/` 中只服务两方协议的：`ResourceBookingPort`、`ResourceSourceAuthorityPort`、`ResourceCommandFactsPort`、`ResourceBookingInternalApi`、`ResourceRecoveryInternalApi`、`ResourcePlanContract`；`ResourceCandidatesPort`、`ResourceFactsPort`、`ScheduleWindowsPort` 只剩美业用，改为美业内部服务，从 spi 删除；`MerchantFactsInternalApi` 去掉资源、班表、技能三项，留人员任职。
- B 端：`BizResourceController`、`BizScheduleController`（Q5 定删除）及其 DTO。
- shop-app：`InternalResourceBookingController`、`InternalResourceRecoveryController`，`InternalMerchantFactsController` 对应三项。
- `beauty-channel`：`RemoteResourceBookingPort`、`RemoteResourceCandidatesPort`、`RemoteResourceFactsPort`、`RemoteResourceCommandFactsPort`、`RemoteScheduleWindowsPort`、`RemoteAppointmentSourceAuthorityPort`；`BeautyBookingResponses` 里对应项。
- `shop-store-mybatis` 的 `store/mapper/BookingMappers` 与 `store/entity/Rsv*` 7 个实体（12-04 grep 无调用方）。
- 测试：12 个旧路径 `scenario/Resource*IT`、`Schedule*IT`、`ActualResourceExecutionIT`（测的是被删的旧路径，不改写；新路径覆盖在 B2/B3 的 IT），`BookingOwnerMachineTransportTest`；`shop-merchant` 的 `booking/**` 测试随代码迁到美业或删除。

### 2.7 平台人员与各缺口

| 缺口 | 处理 |
|---|---|
| G1 `countPendingMaintenance` | **删除**。它守的是「宿主还有未恢复的命令」，命令协议没了，就没有「未恢复的命令」；美业本地事务要么全提交要么全不提交 |
| G2 `countResourceWork` | 从平台删除；判断「这个资源还有没有未结束的占用」变成美业内部查询（`rsv_booking_unit` 未释放未消耗、桶计数），由美业资源维护（停用资源、改班表）自己调 |
| G3 `PersonnelDataScopeRegistration` 三张旧表、`ResourceOccupationSchemaVerifier` | 三行删除（平台不再碰这些表）；校验器随整包删除，行业库表结构由 `BeautySchemaCheck` 核对 |
| G4 `mch_resource_command`、`mch_booking_owner` | 不建（§2.1）。BS-4-3 改为「不需要：命令协议随宿主一并取消」 |
| G5 平台建人员时建 STAFF 资源；停用前查占用 | 平台 `PersonnelServiceImpl` 不再写、不再读预约表（删 `RsvResourceCreateStore` 依赖、`fence`、`createStaffResource`、`countScheduleRules`）。STAFF 资源由美业在给人员排班或配技能时按需建（一人一个，`uk_mch_resource_personnel` 保证）。人员停用时还有未来预约怎么办：Q3 |
| G6 订单反查资源回执 | §2.4 |

`known-platform-table-access.txt`：B5 后预约相关行只删不加；`ResourceServiceImpl`、`BookingMappers` 两行已在 12-03 删除，若还有预约包内的行一并删。

### 2.8 测试底座

- 美业 `beauty-core` 的 IT 已经能起独立行业库（`db/n_industry/V1`、`V2`），新增的 IT 一律用它，不再依赖 shop-app 主库迁移链。
- shop-app 场景测试若需要美业预约（`AppointmentPostpaidOrderIT`、`AppointmentSlotFlowTest`、`BeautyReceptionIdentityIT`），照 `9b72ca615` 的做法加 `SHOP_TEST_INDUSTRY_DB=separate`：行业句柄绑到一个按 `06-n_industry.sql` 建的独立库，库名在 `shop.test.industry-db.schema`。
- 本机全部用 MySQL（`SHOP_TEST_DB=mysql`），对照 §1.4 的基线。

### 2.9 81 要跑的 DDL（.61，`n_industry`；**2026-12-05 已执行**：apply + copy，见部署目录 README）

脚本放 `deploy/ume/beauty-booking-industry/`，照 `beauty-industry-cutover` 同一套：`run.sh check`（只读）→ `apply`（核对目标库名与表为空 → 备份 → 执行 → 按期望结构核对）。

| 文件 | 内容 |
|---|---|
| `01-check.sql` | 只读：`n_industry` 里这 10 张表是否存在、行数；`n_trade_full` 里 `rsv_*`、`ord_appointment*` 的行数（给 Q2 用） |
| `02-create-booking-tables.sql` | 在 `n_industry` 建 §2.1 的 10 张表（已存在且为空的先删再建；有数据就拒绝） |
| `03-copy-config.sql`（可选，看 Q2） | 同实例 `INSERT INTO n_industry.rsv_resource/_schedule_rule/_personnel_skill SELECT … FROM n_trade_full.…`，只搬配置不搬占用与预约 |
| `04-config-revision-request-key.sql` | 共用表 `ind_config_revision` 加 `request_key_hash`、`request_hash` 与唯一键 `uk_ind_config_revision_request`（§7 Q8）；先只读预检两列不存在。与餐饮对齐后再并入 `run.sh` |
| `expected-structure.tsv`、`gen.py` | 由美业测试行业库建好后 `SHOW CREATE TABLE` 生成，`--check` 防漂移 |

不在这一步：`n_trade_full` 里旧的 `rsv_*`、`ord_appointment*` 不删，等新版在 81 回归通过后另给一份 `DROP` 脚本再批。主库的 `mch_resource*`、`mch_booking_*` 等旧表同理。`run.sh` 里 `rsv-canonical/rsv-create/rsv-read.*` 四个参数新版不再读，留着无害，下次改 `run.sh` 时顺手去掉。

服务器同步：81（embedded，`--shop.beauty.deployment=embedded`）的行业句柄已绑 `n_industry`；部署顺序 = 先跑 02（及 03）→ 再换包；包先换会因 `BeautySchemaCheck` 缺表拒绝启动（失败在启动，不会写错库）。.80、166 没开美业，不受影响；若以后开，部署前同样先建这 10 张表。

### 2.10 美业对交易库的每一处读写：搬进行业库，还是调零售 API

依据：用户 12-04「美业针对交易库的操作，尽可能的是调用零售的api。而不是自己操作交易库」。和「预约放行业库」合起来：预约自己的数据与逻辑归行业库、美业自管；凡要动交易库的，美业不直接读写，调零售的接口（embedded 进程内 Port，standalone 经 `*InternalApi` + `beauty-channel` 的 `Remote*Port`）。

**盘点范围**：`backend-plugins/shop-industry-beauty/*/src/main`（12-04，HEAD `dff1375a6`）。判据：`TradeTableMapper`、`TRADE_DATA_SOURCE`/`TRADE_TX_MANAGER`/`TRADE_SQL_SESSION_FACTORY`、SQL 里出现 `ord_|prd_|pay_|stl_|chn_|mkt_|inv_|rsv_` 表名、`spi.trade|product` 的 Port。结果：直接 SQL 只碰 `ord_appointment*` 四张表；其余交易操作已全部经零售 Port。

**A. 美业直接读写交易库的（全部要消掉）**

| # | 位置 | 现在 | 去向 |
|---|---|---|---|
| T1 | `BeautyMappers.AppointmentMapper`、`AppointmentItemMapper`、`AppointmentArrangementMapper`（`TradeTableMapper`，读写 `ord_appointment`、`_item`、`_revision`） | 交易句柄直接读写 | **搬进行业库**：`bty_appointment*`（§2.1），改 `IndustryTableMapper` |
| T2 | `BeautyMappers.AppointmentCommandMapper`（`ord_appointment_command`） | 同上 | **删除**：命令协议取消（§2.1） |
| T3 | `BeautyMappers.AppointmentOperationMapper`（`bty_appointment_operation`，标记是 `TradeTableMapper`） | 同上 | **删除**：退役（§2.1） |
| T4 | `BeautyStoreRelinkFactsPortImpl`：交易 `JdbcTemplate` 查 `ord_appointment`、`ord_appointment_revision`、`bty_appointment_operation` 是否有门店历史 | 直接查交易库 | **改查行业库** `bty_appointment`、`bty_appointment_revision`（与 `bty_work_order`、`bty_reception_operation` 同一个行业 `JdbcTemplate`） |
| T5 | 资源占用 `rsv_*`（经平台宿主写 `n_trade_full`） | 间接写交易库 | **搬进行业库**（§2.1、§2.5 B2） |
| T6 | `BeautyAppointmentConfiguration:66` 预约事务用 `TRADE_TX_MANAGER` | 交易库事务 | 改 `INDUSTRY_TX_MANAGER`（B3） |
| T7 | `BeautyCatalogConfiguration:25`、`BeautyDefinitionConfiguration:27` 用 `TRADE_TX_MANAGER`，而它们写的门店政策表 `StorePolicyMapper`/`StorePolicyVersionMapper` 是 `IndustryTableMapper` | **已有问题**：事务开在交易库，行业库的写不在事务里 | 改 `INDUSTRY_TX_MANAGER`（B3 顺手改，补一条「政策发布中途失败不留半截」的用例） |
| T8 | `BeautyPersistenceConfiguration` 的交易 `@MapperScan`、`BeautySchemaCheck` 的交易库核对 | 交易句柄装配 | T1–T3 后交易侧没有美业 Mapper，删除；`BeautySchemaCheck` 只核对行业库 |

做完 A 后，守卫加一条：`beauty-core`/`beauty-web`/`beauty-server` 的生产代码不得出现 `TradeTableMapper`、`TRADE_DATA_SOURCE`、`TRADE_TX_MANAGER`、`TRADE_SQL_SESSION_FACTORY`（并进 `LegacyBookingStorageTest`，或另起 `BeautyNoTradeStorageTest`）。

**B. 已经调零售 API 的（保持，不改）**

| 零售 Port（`spi`） | 用途 | standalone 远程实现 |
|---|---|---|
| `trade.CheckoutPort` | 结账 | `RemoteCheckoutPort` |
| `trade.ManualServiceAdmissionPort` | 手工开单（到店不预约） | `RemoteManualServiceAdmissionPort` |
| `trade.ServiceExecutionPort`、`ServiceExecutionPreparationPort` | 订单行履约、执行准备 | `RemoteServiceExecutionPort`、`RemoteServiceExecutionPreparationPort` |
| `product.ServiceCatalogFactsPort`、`ServiceProductFactsPort`、`ServiceDefinitionPort` | 服务商品、目录、定义 | 各有 `Remote*` |
| `product.ExecutionStockRetentionPort` | 执行耗料保留（库存域） | 经库存域，不属交易库 |

（`trade.ServiceExecutionSourcePort` 方向相反：零售回调美业，美业实现，不在本表。）

**C. 零售要补或要改的接口**

| # | 接口 | 现状 | 要做 | 归谁 |
|---|---|---|---|---|
| C1 | `trade.AppointmentPostpaidAdmissionPort`（到店后付开单：`admit`、`reserveExecution`、`recordStarted`） | 只有进程内实现 `AppointmentPostpaidOrderStore`；**没有 `InternalApi` 与远程实现**，standalone 下用不了；`Start` 带资源受理回执，订单侧反查 `ResourceBookingPort` | ① 改契约：`Start` 去掉 `Receipt accepted`，换成美业的开始事实 `(appointmentNo, arrangementRevision, segmentNo, startedAt)`；订单侧按业务键（预约单号 + 修订号 + 服务行号）可重复调用、同键返回原结果 ② 补 `AppointmentPostpaidAdmissionInternalApi` + 内部端点 + `beauty-channel` 的 `RemoteAppointmentPostpaidAdmissionPort` | 契约改动随 B4 由本会话提；零售侧实现要商品订单域确认由谁做（Q6） |
| C2 | 「按业务键查后付开单结果」 | 美业补做任务要判断「订单到底开没开」，现在只能重放 `admit` | 若 `admit` 同键重放即返回原结果，可不另加；否则补 `findAdmission(业务键)` | 同 C1 |
| C3 | `product.StoreSalesCatalogPort`（`ServiceCatalogQueryServiceImpl` 用，读零售商品目录） | 只有进程内实现，无远程 | 不属预约范围；standalone 要用时补 `InternalApi` + 远程。记入缺口，不在本批做 | 记录 |

### 2.11 行业库收尾：租户、索引、共用表、桶计数（清单 P1-4 / #10 M2 M3 M5 M6，2026-12-10）

1 档（只改行业库结构与美业自己的写法，不动对外契约）。.61 脚本：`deploy/ume/beauty-execution-industry/02-booking-tenant-index.sql`，**2026-12-10 已在 .61 执行**，排在 01（服务执行两列）之后、新包之前。

**M2 租户号**。美业所有写入的租户都是 `MAIN`，但分散在约 200 处字面量里（SQL 119 处、Java 80 余处），`rsv_*` 一侧用 `scope.tenantNo()`，`scope` 的来源又是字面量。

- 收成一处：beauty-api 新增 `BeautyTenant.NO = "MAIN"`，Java 引用它，SQL 写 `${@ai.neargo.shop.beauty.BeautyTenant@NO}`；`rsv_*` 的 `scope.tenantNo()` 照旧（`Scope` 由 `BeautyTenant.NO` 构造）。以后真有多租户，改的是 `Scope` 从哪来，不是 200 处。
- 美业自有的 7 张表 `tenant_no` 改 `NOT NULL DEFAULT 'MAIN'`（与 `bty_*` 已有写法一致）：`bty_appointment`、`bty_appointment_item`、`bty_appointment_revision`、`rsv_resource_bucket`、`rsv_booking`、`rsv_booking_unit`、`rsv_schedule_rule`。可空时以 `tenant_no` 开头的唯一键对 NULL 不生效。.61 上执行前先把存量 NULL 补成 `MAIN`（12-05 从交易库复制的配置行可能带 NULL）。
- `rsv_booking` 的当前占用唯一键补上租户：`(tenant_no, entity_no, store_no, source_type, current_key)`。
- 共用表 `ind_store_policy`、`ind_config_revision`、`ind_assignment` **不改可空性**：餐饮也写这三张表，改 NOT NULL 要餐饮确认其写入都带租户（.61 上已有 root 写入的行）。美业这一侧的写入已全部带 `MAIN`；记入清单，与餐饮对齐后另出脚本。

**M3 热路径索引**。

- `rsv_booking_unit` 加 `idx_rsv_booking_unit_resource_start (tenant_no, entity_no, resource_no, start_at)`：`UnitMapper.selectUsage` 在资源根锁内按资源与时间查用量。
- `BookingMapper.selectCurrentHoldNos` 由 `is_current=1` 改为 `current_key=#{sourceNo}`，命中上面的唯一键（`current_key` 只在当前行等于来源号，语义不变）。

**M5 共用表美业行补值**。

- `ind_assignment`（服务参与，TASK 行）：写 `store_no`；`designated` = 任务对应的预约项目有顾客指定人员，且就是开工的这个人（1/0）。提成按它区分指定与轮排。
- `ind_config_revision`（门店策略版本）：写 `actor_no`（发布人）。`status` **不写**：美业版本行只插不改，生效看 `effective_at`；写成 `SCHEDULED` 后没有谁把它翻成 `EFFECTIVE`，反而误导。餐饮读这张表时只读 `config_kind` 属于自己的行，不受影响。

**M6 桶计数与过期方式：改文档对齐代码**。

- §2.2 第 4 步写的条件含 `occupied_qty + cleaning_qty`。实际做法：开工时这个项目的确认量从桶里扣掉，使用中的量由开着的实际使用段（`rsv_booking_segment`）计入容量（`capacityUnderLocks`）；清洁不建模。所以桶只维护 `held_qty`、`confirmed_qty`，`occupied_qty`、`cleaning_qty` 恒为 0。两列保留（结构与平台引擎一致，删列要另批），DDL 注释写明「美业不用」。
- §2.2 末段写「`LOCAL_TTL` 由恢复任务扫到期行释放」。实际：没有任何调用方调 `BeautyBooking.expire`；预留在同一次请求里确认，确认失败当场释放（`CONFIRM_REJECTED`），确认时校验 `expires_at`。所以写入的 `SOURCE_COORDINATED`（由来源单决定）是对的，改用常量 `RsvBooking.SOURCE_COORDINATED`。悬空的 `HELD`（确认前进程中断）没有人清，记入清单。12-22 复核：预留与确认在同一事务，中断会整体回滚，不会留下悬空的 `HELD`；`expire` 12-24 删除（任务 6.11）。

验收：美业 `*Test` 与 `*IT` 不比 P1-1 后多红；`deploy/ume/beauty-booking-industry/gen.py --check` 与新结构一致（期望结构随之重生成）；源码里除 `BeautyTenant` 外不再出现 `'MAIN'` / `"MAIN"`（加进 `BeautyArchitectureTest` 守住）。

结果（12-10，只含本改动的干净副本）：闸门 `*Test` 285 跑 0 红（含新的 `tenantLiteralLivesOnlyInBeautyTenant`），embedded / standalone 装配通过；`*IT` 287 跑，红 1 条为已登记的 `BeautyStandaloneEndToEndIT`；`ManualExecutionSourceIT` 断言参与段的 `tenant_no/store_no/designated`（指定 1、轮排 0），`BeautyPolicyPublicationIT` 断言 `actor_no`；`gen.py` 重生成期望结构；02 脚本在旧结构上演练后 7 张表与新设计逐字一致。

## §3 选型

| 方案 | 做法 | 结论 |
|---|---|---|
| A 资源引擎与预约单都进行业库，归美业，一方本地事务 | 本文件 | ✅ 采用：用户方向；两方协议（受理、许可、回执、对账、恢复）整段消失，删的比加的多；同库同事务天然原子 |
| B 资源引擎留平台，存储换行业库 | 平台代码挂行业句柄写 `rsv_*`，美业照旧走命令协议 | ❌ 协议原样保留，回执仍要和效果同库同事务（得在行业库再建一张回执表），平台还要依赖行业库句柄 |
| C 原「选项甲」：保留主连接跨库事务，库名从 JDBC URL 推 | `TDD-交易域旧库配置清理` §2.3 | ❌ 已作废（用户 12-04）：仍跨库，且要求主库与交易库同实例 |

## §4 风险

| 风险 | 应对 |
|---|---|
| 81 上 `n_trade_full` 已有验收数据（Oscar 的测试预约、资源、班表），切换后看不到 | Q2；配置三张表可选同实例复制（`03-copy-config.sql`） |
| B3 改动面大（美业预约 15 个类），回归覆盖不够 | 新 IT 覆盖重放、同键异参、同资源并发、同来源并发、改约、过期释放、中断后重试；`AppointmentBusinessIT` 全量跑在独立行业库 |
| standalone 形态：原来美业经 `Remote*Port` 调宿主，现在引擎在美业本地 | 引擎进 `beauty-core`，standalone 时随 `beauty-server` 部署；`BeautyEmbeddedWiringTest` 两种形态都跑 |
| 订单拒绝后补偿漏做，美业显示「服务中」而订单没有 | 恢复任务扫描「待开单」超时的任务，按业务键查订单服务：有则回填，无则补偿；以订单域为准 |
| 平台人员停用后美业还有它的未来预约 | Q3 |
| Q5 删掉平台 B 端资源、班表端点后，系统里暂时没有维护资源、班表、技能的接口（这三个端点本来就没有前端调用） | 81 靠 Q2 复制的配置跑；美业要在 B 端维护排班时，另起需求在 `beauty-web` 做，不在本文件 |

## §5 对账三 · 实现 → 需求（实现后回填真实输出）

| AC | 测试 |
|---|---|
| AC1、AC5 | `arch/LegacyBookingStorageTest` 4/4（B5）：生产代码无旧预约表 SQL/表名（主库 `mch_resource*`/`mch_booking_*`/`mch_schedule_rule`/`mch_personnel_skill`、`ord_appointment*`、`bty_appointment_operation`）；`rsv_*` 只在 `beauty-core` 且不拼库名；无 `rsv-*` 开关与 `BookingReadTables`；平台预约协议类不存在。美业不得用交易句柄那一条（§2.10 末）留到 B4：`BeautyMappers` 仍有待 B4 处理的交易表 Mapper |
| AC2、AC3 | 美业 `booking` 包 IT（B2）；`AppointmentBusinessIT`、`WalkInRecoveryIT`（B3） |
| AC4 | B4 新写（旧 `AppointmentPostpaidOrderIT` 随后付旧路径在 B5 删除）；美业补偿与补做用例 |
| AC6 | `PlatformTableAccessTest`；`known-platform-table-access.txt` diff 只有删除 |
| AC7 | 预约相关测试类清单（§1.4）在 MySQL 上对照基线 |
| AC8 | `deploy/ume/beauty-booking-industry/gen.py --check`；`run.sh check` 输出贴回本节 |

## §6 对账二 · 设计 → 实现

**B1（12-04）**：结构与部署脚本。
- `scripts/gen-retail-ddl.py`：新增 `move_booking`（`BOOKING_TO_INDUSTRY` 等常量），在全部列规则、键规则、审计列补齐之后把 10 张表移到行业库，只改 §2.1 列出的几处；不再并入 `ord_appointment_command`。
- `05-n_trade.sql`（58 张）、`06-n_industry.sql`（50 张）；美业测试行业库 `db/n_industry/V1__industry_design.sql` 末尾追加同样 10 张。
- 下游生成物重生成：`schema-trade-design-mysql-test.sql`；`gen-trade-entities.py` 删掉 `shop-store-mybatis` 里 11 个 `Rsv*`/`OrdAppointment*` 实体与 `AppointmentMappers`、`BookingMappers`（无调用方）；`gen-trade-mapper-list.py` 去掉原 T6/R5 三行，`41-Mapper清单` 四个文件随之更新。
- `deploy/ume/beauty-booking-industry/`（新）；`deploy/ume/beauty-trade-cutover/README.md` 标作废。

偏差：
- **生成器 `--check` 本机跑不了**：它的输入是 ai-shop-slim 的基础 DDL，本机没有。做法：`move_booking` 是生成流程的最后一步、只作用于已定稿的表结构，所以用同一个函数作用于 HEAD 的 `05/06` 产物得到新产物，并先断言「不改动时 parse→render 与原文件逐字一致」。拿到基础 DDL 的人跑一次 `gen-retail-ddl.py <dir> --check` 即可确认。
- 守卫 `LegacyBookingStorageTest` 不在 B1 进仓库（红测试会让 `known-failures` 变长），改到 B5 与删除同一提交，删前红的证据写在 B5。
- `BeautySchemaCheck`/`BeautyIndustryTables` 在 B3 改（B1 时代码仍在交易句柄读预约单，提前改会拒绝启动）。美业测试交易库 `db/n_trade/V1__trade_design.sql` 也在 B3 去掉这些表。

验证：`BeautyIndustryDatabaseIT` 在本机 MySQL 9.7（3499）上 1/1 通过（新 V1 建得起来）；`gen.py --check` ok；`run.sh` 在一次性库上演练 check → apply（核对通过）→ copy（配置 1+1 行、占用指针置空）→ 再 copy/apply 均拒绝；`gen-trade-entities.py`、`gen-trade-design-test-schema.py`、`gen-trade-design-test-overlay.py`、`gen-mysql-test-schema.py` 的 `--check` 均通过；`shop-store-mybatis` 编译通过。

**B2 记录（12-04）**：`beauty-core` 新包 `ai.neargo.shop.beauty.booking`（`entity` 7 个、`mapper/BookingMappers` 7 个 `IndustryTableMapper` 注解 Mapper、`policy`、`service/BeautyBookingService`，接口 `BeautyBooking`），装配 `config/BeautyBookingConfiguration`（`@ConditionalOnBeautyEnabled`）。逻辑取自 `RsvCreateOrConfirm`/`RsvHoldRelease`/`RsvHoldLookup`/`RsvResourceCapacityRead`/`ResourceCandidatesPortImpl`/`ResourceFactsPortImpl`/`ScheduleWindow*`/`RsvPlatformJoin`/`ResourceDemandNormalizer`，去掉库名前缀、回执、许可与开关；占用号由调用方给。`BeautyIndustryTables` 登记 7 张 `rsv_*`，启动核对覆盖它们。

偏差：
- 改约不再「先释放、被拒靠 savepoint 恢复」：先把旧占用自己的确认量记回试算，通过才释放旧的、写新的；所有拒绝都在第一笔写之前，被拒时零写入。
- 桶计数加量多一道条件 `held_qty+confirmed_qty+qty<=capacity`（调用方事务若在锁前已读过 `rsv_*`，RR 快照可能旧；条件更新兜底）。
- 新增拒绝码 `HOLD_NOT_EXPIRED`（`expire` 遇到未过期或非 HELD；12-24 随没人调的 `expire` 一起删，任务 6.11）；保留平台的 `CURRENT_HOLD_EXISTS`、`ACTUAL_OUTSIDE_BOOKING`。状态对、版本不对一律抛 `RESOURCE_DEPENDENCY_UNAVAILABLE`。
- 未搬：维护端用的 `storeStaff`/`employmentsInStore`（Q5 删维护端点）；平台 `ResourceCapacityContractTest`（测平台 SPI JSON 形状）。
- 美业现有预约流程尚未调用新引擎（B3 切）；B2–B3 之间本地两套并存。
- **部署前提**：启动核对要求 `n_industry` 已有 7 张 `rsv_*`。v2 含 B2 后再发 166，须先在 .61 跑 §2.9 的 `02-create-booking-tables.sql`（2026-12-05 已执行），否则美业启动拒绝。

验证（本机 MySQL 3499）：`BeautyBookingIT` 10/10（占用→确认→开始→结束、两线程抢同格只过一个、旧快照下不超卖、同来源第二条当前占用被挡、改约 RESCHEDULED 与被拒零写入、各拒绝码、expire、release 原因、跨店 STAFF 与技能、清洁段）；`CapacityProjectionTest` 8/8、`ResourceDemandNormalizerTest` 15/15、`RsvPlatformJoinTest` 5/5、`ScheduleWindowAssemblerTest` 3/3、`BeautyIndustryDatabaseIT` 1/1、`BeautyConditionalWiringTest` 8/8。`BeautyPersistenceWiringTest` 2/5 红，原因是 778f7bc4a 起要求显式绑定 `member-marketing` 数据源、夹具 `BeautyModuleHandles` 未跟上，与本批无关（美业关闭的用例同样红）。

**Q8 记录（12-04）**：门店策略发布改用修订行唯一键防重。`StorePolicyServiceImpl` 不再依赖 `RequestIdempotencyPort`：先按 `request_key_hash`（= `requestHash(endpoint, key)`）查本店 STORE_POLICY 修订行，摘要（含发布人、期望版本、策略内容）相同则原样组装返回、不同则 `CONFLICT`；未命中则与头指针同一行业库事务写入，并发同键由唯一键裁决为 `CONFLICT`。结构改 `06-n_industry.sql` 与美业测试行业库 V1（手改：生成器本机跑不了，同 B1 偏差；拿到基础 DDL 的人重生成时须带上这两列）。

验证（本机 MySQL 3499）：`BeautyPolicyPublicationIT` 8/8（原红 2 例转绿；新增「外层回滚后同键重试成功」「他人同键 → 冲突」「全程 `sys_idempotent` 零行」）、`PolicyDefinitionPersistenceIT` 4/4、`BeautyIndustryDatabaseIT` 1/1、`BeautyPersistenceWiringTest` 5/5、`BeautyConditionalWiringTest` 8/8、`AppointmentBusinessIT` 26（跳过 1）、`PublicCatalogIT` 5/5；food-core 在 MySQL 与 H2 上：`ConfigRevisionServiceTest` 11、`CatalogPublicationServiceTest` 10、`RecipePublicationServiceTest` 8（跳 1）、`BundlePublicationServiceTest` 8、`MenuSourceVerificationTest` 8、`KitchenLifecycleAcceptanceTest` 11、`ServiceEntitlementPersistenceTest` 4、`CatalogCurrencyBusinessTest` 9 全过；一次性库 `FoodPrimaryDatabaseTest` 24/24、`FoodIndustryDatabaseTest` 1/1（MySQL）。`run.sh apply` 在一次性库演练：建 10 表 → 跑 04 → 核对两列与唯一键，原有策略行保留。餐饮 `gen.py --check` 在 HEAD 上已报 `02-rebuild-food-tables.sql`、`final-tables.sql` 过期（与本改动无关），故餐饮产物手改、未重生成。`WorkOrderScopeIT` 30 例中 1 例红为既有（`legacyContextIsReadOnlyUnknownAndReceiptOwnershipIsScoped`，见 TDD-美业本机联调后端修复 §2.3 记录）。

**B3 记录（12-04，分支 `beauty-b3`：daa66372f、a124e5615、4e8aeaedc、22d116348、611af78bf、0f8c959d8）**：预约三表改 `IndustryTableMapper` 映射 `bty_appointment*`，与占用同一行业库事务；修订行唯一键 `(tenant, entity, store, action, request_key_hash)` 做防重（同键同体重放、同键异体 `CONFLICT`、并发由唯一键裁决）；「操作」改为由修订行合成的只读视图；删命令协议、许可回调、回执与 `HoldEvidence`；恢复任务只剩过期草稿与过期预留。美业全量 378 例，只剩 `ServiceSubmissionIT` 3 例（2 例 `createBean(ServiceSubmissionServiceImpl)` 有两个构造器、Spring 选不出，自 base 起代码未动；1 例并发偶发，单跑过）。

**B5 记录（12-04，分支 `beauty-b3`）**：按 §2.6、§2.7 删除。实际与计划的差别：
- `ResourcePlanContract` 不删，移进 `beauty-core` 的 `booking/policy`（冻结方案的编码只有美业用）。
- `ResourceCandidatesPort`/`ResourceFactsPort`/`ScheduleWindowsPort` 直接删除，没有另起美业内部服务：B3 起美业已直接调 `BeautyBooking`。
- **技能改读行业库**：`PersonnelFactsPort.PersonnelFact` 去掉 `qualifications`，`BeautyBooking` 新增 `skills(scope, personnelNos, at)`（读 `rsv_personnel_skill`：已核验、本店或不限店、在有效期内、未删除；1..200 人，超过 2000 行按依赖不可用）。`AppointmentMatching` 改用它。B 端人员接口随之去掉 `skills` 入参、`resourceNo`/`qualifications` 出参，人员列表去掉按技能筛选（契约变化：`b-app`/`ops-web` 无调用方，12-04 grep）。
- **后付旧路径提前删除**：`AppointmentPostpaidAdmissionPort`、`AppointmentPostpaidOrderStore`、`ServiceTaskExecutionServiceImpl` 的后付分支（B3 起已无入口可达），`core-industry-neutral-baseline.txt` 同步删行。B4 改走 T1 `OrderPlacementPort`，不再「改契约」。
- **操作员权限端点保留**：路径 `/internal/merchant/recovery/operator-access` 是外部契约，原来挂在被删的 `ResourceRecoveryInternalApi` 上，改挂新接口 `spi/user/MerchantOperatorAccessInternalApi` 与 `InternalMerchantOperatorAccessController`（令牌校验同前；所有者歧义 → 409，其余异常 → 503）。
- 匹配前先判断「格数 × 资源数」是否超过引擎上限（`CapacityProjection.fits`），超了按「搜索不完整」报，不再撞上参数错。
- shop-app 原生 IT（默认不跑，`beauty.execution.test.native`）：`ManualExecutionIT` 等 6 个执行库存 IT 在合回 v2 时已被进销存删除（库存测试清理），本批对它们的改写与夹具 `NativeBeautyStaff` 随之丢弃；`BeautyClaimedGuestResourceIT` 整份删除（测的是跨库命令对账，B3 已改为同一事务；认领回执由 `GuestClaimReceiptIT` 覆盖）；`BeautyReceptionIdentityIT` 删掉依赖旧回执夹具的到店、开单 5 个用例，保留登记、认领、引用 5 个。
- `H2FixtureProjection`：V621 的四张旧占用表仍按描述文件排除出 H2（`h2-fixture-policy.json` 不动、生成的 H2 结构不变），守卫类已删，列为「已退役主人」并断言它确实不存在。
- 设计表清单 `db-module-tables.csv`：预约三表改为 `n_industry.bty_appointment*`，七张 `rsv_*` 改为 `n_industry`；`known-legacy-table-names.txt` 删 15 个旧预约表名；`known-platform-table-access.txt` 删两行预约注释（只减）。
- `.61` 旧表的 `DROP` 不在 B5：仍随 §2.9 一并给用户批准。

验证：本机 MySQL 3499（`SHOP_TEST_DB=mysql`）。
- `beauty-core` 全量（`*IT,*Test`）379 例：只剩 `ServiceSubmissionIT` 2 例。原因是 `createBean(ServiceSubmissionServiceImpl)` 有两个构造器，属既有问题（同 B3）。新增两例：
  - `AppointmentIncompleteSearchTest`「容量窗口超上限先报不完整、不问容量」
  - `BeautyBookingIT`「技能只认已核验、本店或不限店、有效期内、未删除」
- `beauty-api`/`web`/`channel` 全绿（2、80、55 例，跳过 1）。
- `beauty-server` 49 例红 5，全是既有环境问题：
  - 3 例 `member-marketing` 数据源未绑定（778f7bc4a 起，同 B2 记录）
  - `BeautyArchitectureTest` 父 pom 相对路径（worktree 里解析到 `../../backend/pom.xml`）
  - `BeautyStandaloneEndToEndIT` 连不上它要的库
- shop-app：
  - 绿：`LegacyBookingStorageTest` 4/4、`PlatformTableAccessTest`、`MerchantSubdomainBoundaryTest`（原有 1 红转绿）、`ModuleTxManagerConventionTest`、`BizEndpointPermTest`、`CoreIndustryNeutralTest`、`EndpointSnapshotTest`、`InternalEndpointTokenTest`、`SchemaGeneratorTest`、`H2FixtureProjectionTest`、`MerchantFactsControllerTest`、`AppointmentSlotFlowTest`。
  - 红，都落在本批没动的文件上：
    - `ArchitectureTest` 3 例：`trade.placement`/`trade.visit` 的 `ServiceImpl` 包位置、marketing→promotion、食品/营销的全限定名
    - `CommonTableAccessTest`：pay 名单该删
    - `DesignTableNameTest`：fnb/ivc/payment 旧表名该删
- `shop-base`、`shop-merchant` 单测全绿（228 例，跳过 39）。

未跑：
- `PersonnelMaintenanceIT`、`PersonnelFactsPersistenceIT`、`PersonnelOperatorFactsIT` 把 root 空密码写死，本机 MySQL 要密码，连不上（既有环境限制）。
- shop-app 原生美业 IT（`beauty.execution.test.native`、`beauty.source.test.native`）只编译通过。
- `gen-api-db-map.py`、`gen-api-catalog.py` 生成的两份 API 清单在 base 上已过期，不在 pre-push 闸门里，本批不重生。清单里仍列着已删的 14 个端点，下次重生自然去掉。

## §7 用户已定（2026-12-04，经商品订单域转达）

| 编号 | 问题 | 定 |
|---|---|---|
| Q1 | 预约单三张表进行业库后的名字 | 同意推荐：改名 `bty_appointment`、`_item`、`_revision`；不建 `ord_appointment_command` |
| Q2 | 81 `n_trade_full` 里现有数据 | 「不搬，配置复制一次」：预约与占用从空表开始；资源、班表、技能三张配置表同实例复制一次（`03-copy-config.sql`） |
| Q3 | 平台停用有未来预约的人员 | 「平台不拦」：新约按任职事实拒绝；已有预约在美业列表标「人员已停用」由店员改派或取消 |
| Q4 | 请求防重 | 同意推荐：用修订行唯一键，不走 `n_common`，对美业预约收回 11-28 那条 |
| Q5 | 平台 B 端资源、班表端点 | **「直接删除」**（与推荐不同）：不搬到 `beauty-web`，B5 随平台包删。**12-05 补记**：合回 v2 前发现 pocket 美业人员排班（`android/feature/beauty/.../Staffing.kt`）在调这三个端点，并读人员的 `resourceNo`、`qualifications`（定 Q5 时只查了 b-app/c-app/ops-web）；用户再定「照合，pocket 改」，经商品订单域转 pocket。资源、班表、技能暂无维护入口，81 用 §2.9 复制的配置 |
| Q6 | §2.10 C1、C2 的零售侧由谁做 | 商品订单域分派：契约修改与零售实现（内部端点、远程实现）、C2 都由本会话随 B4 做；**契约定稿前发交易域对齐会话评审，与主干 T1 `OrderPlacementPort` 的开单语义对齐**；C3 只记录 |
| Q7 | 后付开单接口放哪、叫什么 | 用户原则「shop-core 只包含零售和基础，不包含行业应用」（经商品订单域转达）：C1 不再是美业专用的 `AppointmentPostpaidAdmissionPort`，改为**行业无关的零售开单接口**——caller、品类、来源类型由调用方传入，shop-core 不出现 `BEAUTY`、预约语义与 `ord_appointment*` 联表（现 `AppointmentPostpaidOrderStore` 写死 `CALLER="BEAUTY"`、`SERVICE_CATEGORY="SERVICE"` 并联交易库 `ord_appointment*`，这些表 B1 已移出交易库）。到店、修订号、服务行等美业校验留在 beauty 插件、在行业库事务里做完，事实作参数传入。开单语义照 T1（`TDD-主干挂接端口` §2.5）；倾向复用 T1 `OrderPlacementPort` 加「服务后付」模式，C2 用 T1 通用的按业务键查询。修订稿已发交易域对齐会话。**对齐会话答复（12-04）**：T1 `OrderPlacementPort` 契约（含「服务后付」模式）由对齐会话写，写好发本会话评审，本会话按它接入美业，此前不动 shop-base/shop-core 开单代码；(a) `sourceType` 不设枚举，core 当不透明串存（非空、≤32），美业用 `BEAUTY_APPOINTMENT`；(b) 一键一子单，行按调用方 `lineKey`（美业 = `appointmentItemNo`）区分，未付款前可逐次追加：同 lineKey 同摘要 = 重放、同 lineKey 异摘要 = `CONFLICT`、新 lineKey = 追加，已付或作废后追加 = `CONFLICT`；改约换 `sourceRevision`，先作废旧单再开新单；(c) C2 用通用只读 `findPlacement(业务键)`，不设 `findAdmission`；开始执行两步做成通用接口，幂等键 `(unitNo, 调用方开始键)`，不带资源回执。**T1 草稿（`TDD-主干挂接端口` §2.6，d6f3d202f）已评审同意**：服务后付 = `POSTPAY` + `SERVICE` 行（开单即建履约单元）；开始执行幂等键 `(tenantNo, unitNo, startKey)`，美业 `startKey` = `taskNo`；`bindingNo`/`bindingRevision` 留行业库；B4 接入后删 `AppointmentPostpaidOrderStore` 与 `AppointmentPostpaidAdmissionPort`，同步删 `core-industry-neutral-baseline.txt` 对应行（守卫 `CoreIndustryNeutralTest`，46d2d00fd）。**待定**：T1 价格只认 T0 报价，美业凭预约时冻结的价格——倾向到店开单前即时取 T0 报价按现价收、冻结价只作展示比对，需对齐会话确认 T0 能报 SERVICE 行，否则请用户定「现价还是预约价」。**对齐会话答复（T1-Q3，2d44813f5）**：开单前现取 T0 报价按到店现价算 = T0 正常用法，支持；按 `skuRevision` 倒推当时价不支持（无价格历史）。B4 按现价接入，冻结价只作展示比对、对不上由美业提示店员；若用户要按预约价收，需 T0 另加「价格承诺」凭据，本期不做。**用户已定 T1-Q3：「按现价收」**（经对齐会话转达） |
| Q8 | 门店策略发布的防重（`StorePolicyServiceImpl.publishPolicyVersion`：策略修订写行业库、回执写平台库 `sys_idempotent`，两库不同事务 → 失败后同键重试卡到 24h 过期；行业库提交失败时回执已记成功） | **用户定 (a)「行业库唯一键」**（12-04，本会话直接问）：照 §2.3，在共用表 `ind_config_revision` 加可空列 `request_key_hash`、`request_hash` 与唯一键 `uk_ind_config_revision_request (tenant_no, entity_no, store_no, config_kind, request_key_hash)`，修订行即回执，不再调 `RequestIdempotencyPort`。餐饮不填两列（NULL 不受唯一键约束），行为不变。**已与餐饮会话对齐（12-04 同意列名与唯一键；餐饮的 `expected-structure.tsv`、`03-alter-shared-tables.sql`、`final-tables.sql`、food-core 测试 V1、`food-industry-tables.sql` 由本会话同改；ALTER 只放美业 `04`，餐饮不另带；`FoodSchemaValidator` 只查必需列与必需唯一键，不用改），DDL 交用户批准**；.61 执行随 §2.9 同一次批准。未选 (b)「失败时删占位」（餐饮现行 `ReleasingIdempotency`）：只解重试卡住，解不了「回执成功、策略没写」 |
