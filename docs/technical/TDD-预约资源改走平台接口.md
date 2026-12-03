# TDD-预约资源改走平台接口（rsv_* 不再联平台表）

状态：已实现
关联：[TDD-零售域对齐门店交易库 §2.4 T13](TDD-零售域对齐门店交易库.md)（平台主体、门店只读校验，不跨库加锁）·
`backend/known-platform-table-access.txt`（越界棘轮）·
`docs/handoff/beauty81-merchant-endpoints-2026-11-30`（`RsvResourceCreateStore` 为什么走主库连接）
创建：2026-12-03 · 最后更新：2026-12-03

## §0 对账一 · 需求 → 设计

来源：基础功能域会话 2026-12-03 转交，用户原话「交給美業會話」；规则：「如果只有美业用，就走美业接口，如果是通用能力，则走平台接口」。
预约资源（`rsv_*`：资源、班表、占位、技能）实际只有美业在用，归美业；它要读的主体、门店、人员、任职是平台数据，所以走平台接口，不再联表。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 预约资源代码（`merchant/booking/*`）里的 SQL 不再出现平台表（`mch_entity`、`mch_store`、`mch_personnel`、`mch_personnel_store`）；`BookingReadTables` 不再改写平台表名 | `BookingMappers` 四条联表 SQL、`RsvResourceCreateStore#currentWindows`、`ResourceServiceImpl#listResources` 的 exists 子查询 |
| AC2 | 主体是否在用、门店状态、人员任职由平台端口 `StaffEmploymentFactsPort`（新增，shop-base）提供，实现放平台句柄下（`merchant/port`） | §2 契约 |
| AC3 | 结果与原联表逐条等价：一条任职一行（重叠任职照样暴露、照样拒）、排序和上限不变 | `RsvPlatformJoin`（应用层联表），`RsvPlatformJoinTest` |
| AC4 | 班表保存不再在交易事务里给平台人员行加锁（`ScheduleServiceImpl` 被棘轮扫到的原因）；改为先锁门店交易库资源根行，再经端口复读任职 | §2.3 一致性 |
| AC5 | `PlatformTableAccessTest` 通过；`known-platform-table-access.txt` 删 `ResourceServiceImpl`、`BookingMappers` 两行，不新增 | 棘轮 |
| AC6 | 预约时段 `mch_appointment_slot`（通用能力）不动 | 范围 |

**孤立项**：无。

## §1 现状与影响面

- 越界（HEAD 上 `PlatformTableAccessTest` 已红，多出 3 个）：
  - `BookingMappers`：`selectEffectiveFacts`、`selectCandidateIds`、`selectWindowRules` 联 `mch_entity/mch_store/mch_personnel/mch_personnel_store`；`selectEffectiveByPersonnel` 联 `mch_personnel`。
  - `ResourceServiceImpl#listResources`：分页查询里 `exists (… mch_personnel_store JOIN mch_personnel …)`。
  - `RsvResourceCreateStore#currentWindows`：主库连接上联平台表（不带库名，读的是主库默认库，和 `rsv-read.platform-schema` 指的库可能不是同一个）。
  - `ScheduleServiceImpl#saveReservationRule`：在主库事务里 `people.lockScopedPersonnel`（平台行 `FOR UPDATE`）。
  - `BookingReadTables`：正则里写着平台表名，把它们改写成 `rsv-read.platform-schema` 前缀。
- 调用方：`ResourceFactsPortImpl`、`ResourceCandidatesPortImpl`、`ScheduleWindowsPortImpl`、`ResourceAdmissionServiceImpl`（班表窗口 + 资格）、`PersonnelFactsPortImpl`（平台侧，读技能）。
- 不受影响：端点、DTO、库表、权限码、i18n；美业插件 `beauty-channel` 的 7 个 `Remote*Port` 经内部接口调这些端口，接口形状不变。
- 不在本期：`PersonnelServiceImpl`（平台代码）经 `RsvResourceCreateStore` 在平台事务里写 `rsv_*` —— 方向是平台写交易库，不是本棘轮管的范围，见 §2.3 末条；遗留写路径（`rsv-create` 关闭时的 `writes`）不动。

## §2 方案

### 契约变更

端点、库表、权限码、i18n：无。

新增平台端口 `ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort`（进程内，平台句柄读；可在调用方事务内调用 —— 平台读另取连接、不参与调用方事务、不加锁，符合 T13）：

| 方法 | 入参 | 返回 |
|---|---|---|
| `owner(tenantNo, entityNo, storeNos)` | 1..50 个门店 | `OwnerFacts(entityActive, Map<storeNo, StoreFact(status, acceptingOrders)>)`；`entityActive` = `status='ACTIVE' AND archived_at IS NULL AND deleted=0`；已删门店不返回 |
| `employments(EmploymentQuery)` | `tenantNo, entityNo, personnelNos(1..500), storeNos(1..50), from, until`（`null` = 不限） | 未删人员的未删任职，区间与 `[from, until)` 相交：`Employment(personnelNo, personnelStatus, assignmentNo, storeNo, status, publicVisible, validFrom, validTo)`；状态由调用方筛 |

配置：`shop.booking.rsv-read.platform-schema` 不再被预约资源使用（`BookingReadTables` 只改写交易库表；留着不报错）。

### 2.1 应用层联表 `RsvPlatformJoin`（booking/policy）

把原 SQL 的 JOIN/WHERE 原样搬到 Java，输入是只查 `rsv_*` 的行加端口事实：

| 原 SQL | 新的交易库 SQL | Java 侧条件 |
|---|---|---|
| `selectEffectiveFacts` | `rsv_resource` 按编号、在用 | 主体在用；门店未删且接单；STAFF：人员 ACTIVE、该店任职 ACTIVE 且 `valid_from<=at<valid_to`，一条任职一行；实体资源：`r.store_no=门店`；按资源号、任职号排序，上限 201 |
| `selectCandidateIds` | `rsv_resource` 在用、STAFF 或本店实体资源 | 同上；`publicOnly` 时任职须 `public_visible`；排序后截 `limit` |
| `selectWindowRules` | `rsv_schedule_rule` × `rsv_resource`（规则在用、日期锚点相交） | 主体在用；请求门店未删且 `status='ACTIVE'`；规则门店未删且接单；STAFF：人员 ACTIVE、规则门店的任职 ACTIVE 且与 `[from,until)` 相交；实体资源：`r.store_no=规则门店=请求门店`；按资源号、规则号、任职号排序 |
| `selectEffectiveByPersonnel` | 去掉 `JOIN mch_personnel` | 调用方 `PersonnelFactsPortImpl` 传入的人员已经过「人员 ACTIVE + 任职有效」筛选，联表多余 |
| `listResources` 的 exists | 先从 `rsv_resource` 取本主体 STAFF 的人员号，经端口取本店「任职 ACTIVE、未结束（`valid_to` 为空或晚于现在）」的人员，再 `IN` 进分页条件 | 与原子查询同义（原条件不看 `valid_from`、不看人员状态，只要人员未删） |

### 2.2 `ScheduleServiceImpl`

- `scope()`：`stores.selectActiveScope` → `owner()`（主体在用 + 门店未删且接单）。
- `resource()`：STAFF 的「人员存在且在本店有任职、要启用时人员 ACTIVE」→ `employments(人员, 本店, 不限区间)`。
- `saveReservationRule`：去掉 `people.lockScopedPersonnel`。顺序改为：经端口读 → 锁交易库资源根行（`lockScheduleResource`）→ STAFF 再经端口复读一次。

### 2.3 一致性

- 员工任职写入方（`PersonnelServiceImpl`）先写任职，再 `lockStaff` 锁同一交易库资源根行。班表保存在锁到根行之后复读任职：任职写入方已经提交的，班表能读到；还没提交的，它随后要拿根行锁，会排在班表事务之后，再做自己的校验（`requireNoWork`）。这和 T13「平台数据只读校验、仲裁靠交易库根行锁」一致。
- 窗口会少一点余量：任职在班表事务执行期间被结束时，班表可能按旧任职通过校验。窗口展开在读时总按当时的任职裁剪，所以不会排出不在职时段的号；接受这一点。
- 不在本期：`PersonnelServiceImpl` 在平台事务里经 `RsvResourceCreateStore` 写 `rsv_*`。`RsvResourceCreateStore` 走主库连接：主库和平台库是同一个数据源时同事务；分开部署时这些写是各自自动提交（81 即是）。原子性这一条原本就要求两库同实例同连接，另记待办，交给人员维护的负责方。

### 模块设计

| 动作 | 路径 |
|---|---|
| 新增 | `shop-base/…/spi/personnel/StaffEmploymentFactsPort.java` |
| 新增 | `shop-merchant/…/merchant/port/StaffEmploymentFactsPortImpl.java` + `MerchantMappers` 两条平台 SQL |
| 新增 | `shop-merchant/…/booking/policy/RsvPlatformJoin.java`、`dto/ScheduleRuleResourceRow.java` |
| 修改 | `BookingMappers`（四条 SQL 只查交易库）、`ResourceFactsPortImpl`、`ResourceCandidatesPortImpl`、`ScheduleWindowsPortImpl`、`ResourceAdmissionServiceImpl`、`RsvResourceCreateStore`、`ResourceServiceImpl`、`ScheduleServiceImpl`、`BookingReadTables` |
| 修改 | `backend/known-platform-table-access.txt` 删两行 |
| 新增 | `RsvPlatformJoinTest`（单测，覆盖 AC3 的每条条件） |

计划：① `RsvPlatformJoinTest` 先红 → ② 端口与实现 → ③ `RsvPlatformJoin` → ④ 替换五处调用 → ⑤ `ScheduleServiceImpl` 去锁 → ⑥ `BookingReadTables` 收窄、棘轮删行 → ⑦ 跑 `PlatformTableAccessTest`、shop-merchant 预约相关测试、shop-app 预约/美业流程测试。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1、AC5 | `PlatformTableAccessTest` |
| AC2、AC3 | `RsvPlatformJoinTest` |
| AC4 | `ScheduleServiceImpl` 相关既有测试；代码里不再调 `lockScopedPersonnel` |
| AC6 | `AppointmentSlot*` 既有测试 |

结果：见 §6。

## §6 对账二 · 实现记录

改动与 §2 对照：一致。偏差：

| 设计 | 实际 | 为什么 |
|---|---|---|
| 只改 §2 列的文件 | 6 个预约持久化集成测试（`ResourceFactsPersistenceIT` 等）的精简上下文加注册 `RsvPlatformJoin`、`StaffEmploymentFactsPortImpl` | 被测类新增了这两个依赖 |
| — | `MchStoreMapper.selectActiveScope` 在预约代码里也换成 `RsvPlatformJoin#activeScope` | 同一条「平台数据走平台接口」规则；语义相同 |
| — | `PersonnelMapper.countPendingMaintenance/countResourceWork` 留着 | 它们查的是交易库表（只是挂在平台 Mapper 上），不属于平台数据；归位另排 |

测试（2026-12-03，本机；集成测试连 3411 测试库）：

| 用例 | 结果 |
|---|---|
| `PlatformTableAccessTest` | 1/1（HEAD 上红：多 3 个越界） |
| shop-merchant 全部（含 `RsvPlatformJoinTest` 6、`BookingReadTablesTest` 4、`RsvResourceCreateStoreTest` 4） | 314/314（40 跳过，原有） |
| 预约持久化集成测试 8 个（167 用例） | 红 159；HEAD 同一批红 160，失败用例完全重叠（HEAD 多红 `ResourceFactsPersistenceIT.suspendedOrDeletedResourcesAreOmitted`）——这批测试在 HEAD 上就跑不通，与本次无关 |

部署提示：`shop.booking.rsv-read.platform-schema` 不再生效，预约资源读的平台数据改从平台句柄来（未绑时即主库）。81 原来经该配置读 `n_platform`，改后读主库。
