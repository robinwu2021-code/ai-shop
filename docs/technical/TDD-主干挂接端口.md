# TDD-主干挂接端口（T6 到店单 → T1 开单 → T2+T7 收款与状态机 → T0 报价）

状态：**实现中**（T6、T1、T2+T7 本地端口与服务已实现，远程形态待做）
关联：[交易开发清单 README §3、§4.1](交易开发清单/README.md)（方案编号 T0–T7）·
[三业交易主干与分支嫁接-抽象与代码对齐](三业交易主干与分支嫁接-抽象与代码对齐.md)（挂接面 A0–A5）·
[餐饮-测试清理与F3帐单簇方案](餐饮-测试清理与F3帐单簇方案-2026-12-03.md) §二（F2 的八张表去向与待定问题）·
[TDD-交易域旧库配置清理](TDD-交易域旧库配置清理.md)（Q7、C4；测试交易库按设计结构单独建 `9b72ca615`）
创建：2026-12-04 · 最后更新：2026-12-04

## §0 对账一 · 需求 → 设计

来源：用户 12-04 定 Q7「全部做」；商品訂單域 12-04 分派：主干四个端口排在 R2c–R6 之前，按餐饮依赖排序 T6（解 F2）→ T1（解 F4）→ T2+T7（解 F3）→ T0。每个端口落地后通知「餐饮」会话。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 到店单 `ord_visit*` 由基座提供服务与端口，行业插件只经 `spi.trade.VisitPort`，不直写（M4） | §2.1 |
| AC2 | 端口覆盖餐饮帐单簇现有能力：开单（含由预约开、共享桌）、查单与列表、座位/同行人、行归属（下单挂入、转菜、拆并）、并台、转台、冻结/解冻、进入结账、结清、作废、清台 | §2.1 操作表 |
| AC3 | 状态机唯一入口（T7 的一部分）：`ord_visit.status` 只由 `VisitService` 改，非法迁移拒绝 | §2.2 |
| AC4 | 写操作幂等：同键重放返回同一结果；同键不同请求拒绝 | §2.3 |
| AC5 | 读写只在交易句柄（`n_trade_full`）上完成，单库事务，不跨库 | §2.3 |
| AC6 | 测试跑在设计结构的交易库上（`shop.test.trade-db=separate`） | §5 |
| AC7 | 美业工单容器（`visit_kind=SERVICE`）用同一端口；本期只保证契约能表达，不迁美业代码（归美业会话） | §3 |

**孤立项**：无。

## §1 现状与影响面

- 设计表：`ord_visit`、`ord_visit_line`、`ord_visit_attendee`（05-n_trade.sql 1003–1100 行）。实体与 Mapper 已由 `gen-trade-entities.py` 生成：`store.entity.OrdVisit*`、`store.mapper.VisitMappers`（交易句柄，`shop.store.mappers.trade.enabled` 打开后装配）。
- 生产代码里**没有**读写 `ord_visit*` 的服务；`spi.trade` 下没有 `VisitPort`。
- 餐饮现状（`food-api` `CheckService`）：`openCheck`、`openReservedCheck`、`openSharedCheck`、`listChecks`、`getCheck`、`listLines`、`saveSeats`、`clearCheck`、`transferCheck`、`combineTables`、`getTableOperation`、`listActions`。冻结在 `fnb_check_freeze`，行归属在 `fnb_check_line_membership`/`fnb_check_batch_membership`。
- 美业工单 `bty_work_order` 的容器部分同属 T6，归美业会话。
- 调用面：餐饮 F2 第 4 步加「到店单仓储」接口，第 5 步改用本端口实现。

## §2 方案

### 2.1 端口契约（`shop-base` `spi.trade.VisitPort`，草稿）

范围：`Scope(tenantNo, entityNo, storeNo)`；操作人 `actorNo`；写操作带幂等键 `key` 与期望版本 `expectedVersion`（乐观锁，`ord_visit.version`）。返回 `Visit`（`ord_visit` 的端口视图，含 `lines`/`attendees` 可选展开）。

| 操作 | 入参要点 | 状态前置 → 结果 |
|---|---|---|
| `open` | `visitKind`（DINE/BUFFET/GROUP_MEAL/SERVICE）、`resourceNo`、`partySize`、`payMode`、`businessDate`、`policyNo`、`customerRef/identityKind`、`appointmentNo`、`queueTicketNo`、团餐/自助字段 | — → OPEN；`opened_at`、`service_state=OPEN` |
| `openFromAppointment` | `appointmentNo` + 同上 | 预约须存在且可到店（经 `AppointmentPort`，T6 后半）→ OPEN |
| `get` / `list` | `checkNo`；列表按门店、营业日、状态、资源分页 | 只读 |
| `attachLines` | `operationNo`、`[ {batchNo(=subOrderNo), lineNo, qty, unit, sourceSeatNo} ]` | OPEN → 写 `ord_visit_line`（`attached_at`），版本 +1 |
| `moveLines` | 源单、目标单、行与数量 | 两单都 OPEN → 源行 `detached_at`，目标新增；同一事务；两单版本各 +1 |
| `touch` | `expectedVersion` | OPEN → 只加版本（帐单内容随购物车、批次变化时的版本围栏；基座购物车服务也可在同一交易库事务里调内部方法加） |
| `updateHeader` | `partySize`、`serviceEmployeeNo`、`policyNo`、`payMode`（含外送 `CHANNEL`）、整单备注 | OPEN/FROZEN → 改头，版本 +1 |
| `saveAttendees` | `[ {label, seatNo, guestRef, userNo, personClass, memberCardNo, status} ]` | OPEN/FROZEN → 覆盖式保存；**`label` 不变的人 `attendee_no` 保持不变**（行的 `source_seat_no` 指向它），返回每人的 `attendee_no` |
| `merge` | 源单并入目标单 | 两单 OPEN → 源 MERGED（`merged_into_check_no`），有效行**与同行人**一起移到目标（同行人保留 `attendee_no`，换 `check_no`；标签冲突时加源单前缀） |
| `split` | 从源单拆出新单，带行 | 源 OPEN → 新单 OPEN（`split_from_check_no`） |
| `transferResource` | 新 `resourceNo` | OPEN/FROZEN → 改 `resource_no` |
| `freeze` / `unfreeze` | `reason` | OPEN ⇄ FROZEN（`freeze_reason`）。冻结即「结账冻结」：FROZEN 下拒绝 `attachLines`/`moveLines`/`touch`，允许 `saveAttendees`、`transferResource`、`updateHeader`；解冻 = 取消结账回到 OPEN |
| `beginSettlement` | — | OPEN/FROZEN → SETTLING |
| `close` | — | SETTLING → CLOSED（`closed_at`）；前置在 `VisitService.close` 内同库检查：有效行所属子订单全部已付或已作废，否则拒绝 |
| `void` | `cancelReason` | OPEN（无有效行）→ VOIDED |
| `markServiceState` | TO_CLEAN / RELEASED | 与结清状态分开；CLOSED 后可 TO_CLEAN → RELEASED |

远程形态：同 `IndustryOrderPort` 的做法，另有 `VisitInternalApi` + `InternalVisitController`，插件进程经 `RemoteVisitPort` 调。

### 2.2 状态机（T7 的到店单部分）

`OPEN → FROZEN → OPEN`；`OPEN|FROZEN → SETTLING → CLOSED`；`OPEN → MERGED`；`OPEN → VOIDED`。终态 CLOSED/MERGED/VOIDED 不再变。`status` 只在 `VisitService` 内用 `UPDATE … WHERE status IN (…) AND version=?` 改，影响行数 0 即冲突。守卫：生产代码里除 `VisitService` 实现外不得有对 `ord_visit.status` 的写。

### 2.3 幂等与事务

- 端口方法要求调用方不在事务里；实现用交易句柄的事务管理器（`tradeTxManager`），一次写在一个事务内完成。
- **幂等不用主库 `sys_idempotent`**：它在 n_base，与 `ord_visit` 不同库，同一事务做不到（这正是 R5 的跨库问题）。改用交易库内的业务唯一键：
  - `open`：`check_no` 由 `(tenant, store, key)` 的摘要确定性生成（`CK` + 30 位十六进制），重放时 `uk_food_1` 冲突即读回已有单，并比对请求要素，不一致报 `CONFLICT`。
  - 其余写操作：每次写记一行**操作记录** `ord_visit_operation`（`check_no`、`operation_no` 唯一、`action`、`request_hash`、`result_version`），`operation_no` 由 `(checkNo, action, key)` 摘要生成，与业务改动同一事务提交。重放按 `operation_no` 读回当时的结果版本；同号不同 `request_hash` 报 `CONFLICT`。
  - 不用「状态 + 版本」判重放：冻结/解冻、换桌再换回、清台这些来回切换的操作，崩溃后补做扫描重放时分不清「已做过」和「真冲突」（餐饮 12-04 指出）。
  - `ord_visit_operation` 是新表，要补进 05-n_trade.sql，.61 DDL 需用户批准（§7 V7）。待定见 §7 V3、V7。
- **12-04 用户定「只考虑零售部分的需求」，V5–V7 不做，以下为实际实现**（不新增表、键、索引）：
  - `open`/`split`：单号 `CK` + hash(tenant, store, key)，`uk_food_1` 冲突即读回；开单要素不同报 `CONFLICT`。
  - `attachLines`/`moveLines`/`merge`：归属记录号 `VM` + hash(checkNo, operationNo, batchNo, lineNo)，`uk_food_line_membership` 保证唯一；同操作号全部已在即重放（返回当前单，不加版本），部分在或数量不同报 `CONFLICT`。新挂入的订单行若已有效归属任何到店单报 `CONFLICT`。
  - 其余写操作只以 `expectedVersion` 为围栏：版本不符报 `CONFLICT`，调用方重读后决定。来回切换类操作在崩溃后的补做记录归调用方，放行业库。
  - 已知限制：没有 V5 唯一键，两张不同到店单同时挂入同一订单行时，靠各自版本围栏挡不住，极端并发可能重复挂入。

### 2.4 测试

- 场景测试 `@TestPropertySource(properties = "shop.test.trade-db=separate")`，跑在设计结构交易库上；每个操作一条正向、一条非法迁移、一条重放。
- 守卫：`ord_visit` 状态写入口唯一（§2.2）。

### 2.5 T1 开单语义（与美业 `AppointmentPostpaidAdmissionPort` 共用，12-04 先定原则）

T1 `OrderPlacementPort` 的契约后写，但下面四条开单语义先定下，美业后付开单（`AppointmentPostpaidAdmissionPort`，r5-c6-tdd 会话改）照同一套做，不做成两套：

1. **业务键**：开单的幂等身份是 `(tenantNo, storeNo, sourceType, sourceNo, sourceRevision)`。来源是到店单、预约单、购物车或美业开始事实，由调用方给出；不另收随机幂等键作为身份。子订单号由业务键摘要确定性生成。
2. **重放返回原结果**：同一业务键重放时，返回当时的子订单号、金额、状态，不重算；请求摘要（行、价、数量）不同就报 `CONFLICT`。来源改版要换新的 `sourceRevision`，按「先作废旧单、再开新单」处理。
3. **单库单事务**：建子订单、写订单行、挂入到店单（`checkNo` 有值时调 §2.1 `attachLines` 的内部方法）在同一个交易库事务里完成，不跨库，所以不需要补做扫描。
4. **补偿**：开单之后的外部动作（库存保留、资源占用、行业库写入）由调用方按业务键重做，基座只保证开单可重放；撤销走 `void`（未付）或售后（已付），不提供「删单」。

### 2.6 T1 `OrderPlacementPort` 契约（`shop-base` `spi.trade`，草稿，待 r5-c6-tdd 与餐饮评审）

按 §2.5 四条语义和 §8.1 行业无关规则写。所有写操作在交易库 `tradeTxManager` 的一个事务里完成。

**入参**

| 字段 | 含义 | 约束 |
|---|---|---|
| `identity` | `tenantNo`、`entityNo`、`storeNo`、`buyerNo`（可空）、`actorNo` | 沿用 `IndustryOrderPort.Identity` |
| `key` | 业务键 `(sourceType, sourceNo, sourceRevision)`，连同 `tenantNo`、`storeNo` 构成 §2.5 的幂等身份 | `sourceType` 不透明字符串，非空、≤32，core 不按值分支；`sourceNo` ≤32；`sourceRevision` ≥1 |
| `caller` | 所属行业，原样写入 `ord_sub_order.caller` | 非空、≤16，不设枚举 |
| `mode` | `PREPAY` / `POSTPAY`，写入 `pay_mode` | 「服务后付」= `POSTPAY` + 含 `SERVICE` 行，不另设模式 |
| `checkNo` | 可空；有值时在同一事务里挂入到店单（§2.1 `attachLines` 的内部方法） | 到店单 `FROZEN` 及之后报 `CONFLICT` |
| `quoteNo`、`confirmationDigest` | 价格只认 T0 报价；不收客户端价格 | 报价须覆盖本次所有行 |
| `lines[]` | `lineKey`（调用方给，≤64，写入 `ord_item.client_line_ref`）、`skuNo`、`qty`、`saleQuantity`、`uom`、`lineKind`（`GOODS`/`FEE`/`SERVICE`/`CARD`）、`quoteLineRef` | `lineKey` 在一个业务键内唯一 |

**出参** `Placement`：`orderNo`、`subOrderNo`、`status`、`currency`、`payAmountMinor`、`version`、`replayed`，以及 `lines[]`：`lineKey`、`lineNo`、`orderItemId`、`amountMinor`、`unitNo`（只有 `SERVICE` 行有）。

**操作**

1. `place(cmd)`：
   - 业务键没有子订单：新建。子订单号 = `"SO"` + hash(业务键) 的 30 位十六进制；行号 = hash(业务键, `lineKey`)。
   - 业务键已有子订单、未付款：逐行比对。`lineKey` 已有且摘要（`skuNo`、数量、价）相同算重放，返回原行；摘要不同报 `CONFLICT`；新的 `lineKey` 追加一行，应付金额与 `version` 跟着变。
   - 子订单已付款或已作废：有新行或摘要不同报 `CONFLICT`；全部是重放时返回原结果。
   - 本次 `sourceRevision` 大于已有的：未付款时在同一事务里作废旧单、开新单；已付款报 `CONFLICT`（改走售后）。小于已有的报 `CONFLICT`。
   - `SERVICE` 行开单即建履约单元（`ord_fulfillment_unit`），后付模式下不等付款就可以开始执行。
2. `findPlacement(identity, key)`：只读，返回 `Optional<Placement>`。美业不再单设 `findAdmission`。
3. `voidPlacement(identity, key, reasonCode)`：只作废未付款的子订单，并在同一事务里从到店单摘出它的行；已作废时重放返回原结果。
4. `reserveExecution(start)` / `recordStarted(start)`：`start` = `scope`、`unitNo`、`startKey`（调用方给，≤32）、`executorType`、`executorNo`、`workOrderNo`（可空）。
   - 幂等键是 `(tenantNo, unitNo, startKey)`：`execution_no` = `"EX"` + hash(这三项) 的 30 位十六进制，由 `uk_sex_execution` 保证唯一，不加列。
   - `reserveExecution` 写 `ord_execution`，状态 `PREPARED`，分配 `attempt_no`；`recordStarted` 把状态改成 `DOING` 并写 `started_at`。重放返回原记录。
   - 不带资源回执（`grant_no` 留空）。资源占用归行业库，由调用方按业务键自己重做。

**与现有端口的关系**

- 美业 `AppointmentPostpaidAdmissionPort`：
  - `admit` 对应 `place`：`sourceNo` 填预约号，`sourceRevision` 填 `arrangementRevision`，`lineKey` 填 `appointmentItemNo`，行类型 `SERVICE`，`mode` 为 `POSTPAY`。`sourceType` 由美业自己定，例如 `BEAUTY_APPOINTMENT`。
  - `Original.unitNo` 取 `PlacedLine.unitNo`。
  - `bindingNo`、`bindingRevision` 属于美业语义，放行业库。
  - `reserveExecution`、`recordStarted` 对应 T1 的同名操作，`startKey` 由美业给，例如 `taskNo`。
- 零售与餐饮的 `IndustryOrderPort.place`、`placeForDiningRoom` 改成 T1 上的适配：堂食就是 `checkNo` 有值的 `place`。适配完成后，§8.2 中 T1/T6 那几行的行业分支就可以删掉。

**落库（12-04 实现，不新增表或列）**

- 业务键摘要 `"PL"+hash` → `ord_sub_order.source_operation_no`（`uk_sub_checkout_operation`）；子订单号 `"SO"+hash`，先付时支付单号 `"PO"+hash`（后付不建 `ord_order`，`order_no` 为空）。
- `sourceType`/`sourceNo`/`sourceRevision` → `source_system`/`channel_order_no`/`external_revision`：与渠道单同义（订单来源、来源单号、来源修订号）。没有专用索引，按门店查同来源的旧修订。
- `lineKey` → `ord_item.client_line_ref`，行号 `"LN"+hash(子订单号, lineKey)`；价、数量、SKU、行类型以报价行为准，行金额取报价行应收。报价用过即 `CONSUMED`，`retained_ref` 记子订单号。追加行要带覆盖新行的新报价。
- `SERVICE` 行建 `ord_fulfillment_unit`（`"FU"+hash`，一行一份，`PENDING`）；开始执行写 `ord_execution`（`PREPARED` → `DOING`），单元同步 `DOING`。
- 已开始执行的子订单不能 `voidPlacement`（报 `CONFLICT`）。

**待确认**

- T1-Q1（12-04 r5-c6-tdd 同意）：子订单「待付款」沿用零售短值表里的取值，并改正设计注释。
- T1-Q2（12-04 r5-c6-tdd 同意）：首版不支持未付款删行。取消或改约走 `voidPlacement`，或换 `sourceRevision`。
- T1-Q3（12-04 用户定：按现价收）：调用方开单前现取一次 T0 报价，按到店当时的现价收费；预约时冻结的价格只用于展示和比对，不一致时由插件提示店员。T0 不做按历史版本重算，也不做「价格承诺」凭据。

### 2.7 T2 `PaymentPort` 与 T7 状态机唯一入口（`shop-base` `spi.trade`，12-04 实现）

解餐饮 F3（后付走 `WAIT_OFFLINE_PAY`，删 `acceptUnpaid` 旁路）与美业 B4 的收款段。按 §8.1 行业无关：`source`、`method` 是数据。

**操作**

1. `open(scope, actorNo, operationNo, offline, checkNo, subOrderNos, payScene)`：开支付单并封存应付（`payable_sealed_at`）。
   - 子订单须同店、未付款；全部已在同一张支付单上（先付单由 T1 建）时返回它并封存，`offline` 须与它一致，否则 `CONFLICT`（状态机没有「待付 → 待当面收」的边）。
   - 全部没有支付单（后付）时新建：单号 `"PO"+hash(tenant|store|operationNo)`，`operation_no` 记结账操作号，状态经 `PaymentMachine` P1：`offline` → 待当面收（存短值 `TO_OFF_PAY`），否则 `WAIT_PAY`；金额为子订单之和，子订单与订单行写上 `order_no`。
   - 一部分有、一部分没有，或同一操作号对应的子订单集合不同：`CONFLICT`。
   - 封存后 T1 `place` 不能再往这些子订单追加行（`CONFLICT`）；要加菜就另开一个业务键。
2. `record(...)`：记一笔已收的钱到 `ord_payment`（`biz_type=ORDER`、`purpose=PAY`、`status=CONFIRMED`）。收款号 `"PR"+hash(tenant|orderNo|requestKey)`，同键同内容重放、不同内容 `CONFLICT`；已收 + 本笔 > 应付报 `CONFLICT`（不收找零，找零由调用方算好再记）。
3. `reverse(...)`：结清前把一笔记错的收款改为 `REVERSED`（`corrected=1`）；已付后改走售后。
4. `settle(scope, actorNo, orderNo, expectedVersion)`：
   - 已收 = 应付，且子订单金额之和 = 封存的应付，否则 `CONFLICT`。
   - 支付单：待当面收经 P3 `OFFLINE_CONFIRMED`（商家），待付经 P2 `PAY_SUCCEEDED`（通道）→ `PAID`；写 `paid_at`、`pay_channel`（多种方式时为 `MIXED`）、线下确认人与时间、`receipt_provenance`。
   - 子订单逐张经 `OrderMachine` O1 `PAY_CONFIRMED`：有服务履约单元的 → `FULFILLING`，否则 → 待履约（存短值 `TO_FULFILL`）。
   - 已付时重放返回原结果。
5. `find(scope, orderNo)`：只读。

**T7 状态机唯一入口**

- 新类 `trade.state.TradeStates`：先用 `PaymentMachine`/`OrderMachine` 算出迁移（非法组合抛 `ORDER_STATE_ILLEGAL`），再按[状态短值换值表](零售域-状态短值换值表.md)换成库里的短值，供 T1、T2 写库用；写库仍是 `WHERE status IN (…) AND version=?` 的同一道围栏。
- T1 `voidPlacement` 改走它：子订单 O2 `CANCEL` → `CANCELLED`，先付的支付单 P4 `CANCEL` → `CANCELLED`（原先直接写 `CLOSED`；`CLOSED` 按状态机只留给超时关单）。
- 执行者：开单/作废由插件代商家发起，按平台（`PLATFORM`）记；线下确认按商家（`MERCHANT`）；线上回执按通道（`CHANNEL`）。权限在插件入口判，端口只收已鉴权的调用。

**落库（不新增表或列）**：`ord_order`、`ord_sub_order`、`ord_item.order_no`、`ord_payment`。`request_key` 存收款号（`uk_ord_payment_entity_no_source_request_key` 天然唯一），`offline_request_hash` 存请求摘要。

**待确认**

- T2-Q1：结账中途取消（餐饮「解冻」、美业改单）时，后付合成的支付单怎么撤。状态机 P4 `CANCEL` 会级联把子订单也取消，不合「撤结账、菜还在」。推荐：加一条只用于后付合成单的「撤回结账」边（待当面收 → 已关闭，子订单清空 `order_no`、不级联），改图走 ADR；首版不提供，插件在收款前不要 `open`。
- T2-Q2：先付单在柜台收现金。状态机没有「待付 → 待当面收」的边，首版按通道回执记（`source` 由调用方传 `OFFLINE`，结清走 P2）。是否要补边，同 T2-Q1 一起定。

## §3 不在本期

- 美业 `bty_work_order` 迁移（归美业会话）；预约单 `AppointmentPort`（T6 后半，另起一节）。
- 开单挂入到店单：T1 `OrderPlacementPort` 收 `checkNo`，在同一交易库事务里建子订单并 `attachLines`，不让插件先开单再挂（餐饮 12-04 第 5 点）；在 T1 一节落实。
- 餐饮八张旧表的数据切换与删除（F2 第 6–8 步，归餐饮会话）。
- .61 上的任何 DDL（需要的列与唯一键见 §7，由用户批准、手工执行）。

## §4 风险

- **上线前置**：`VisitPortImpl`、`OrderPlacementPortImpl`、`PaymentPortImpl` 只在 `shop.store.mappers.trade.enabled=true` 时装配；仓库默认不开，81（Nacos）的实际值待用户确认。打开前交易句柄指向的库须有设计结构的 `ord_visit*`、`ord_sub_order`、`ord_item`、`ord_price_quote(_line)`、`ord_fulfillment_unit`、`ord_execution`、`ord_order`、`ord_payment`；打开会装配全部设计交易组 Mapper。服务器配置由用户改。
- 端口落地后餐饮仍走旧表，直到 F2 第 5 步切换；两边并存期间不得双写。
- `ord_visit_line` 没有「有效归属」唯一键，并台/转菜并发可能重复挂入（§7 V5）。

## §5 对账三 · 实现 → 需求

| AC | 实现 | 测试 |
|---|---|---|
| AC1 | `spi.trade.VisitPort`（shop-base）；`trade.visit.port.VisitPortImpl`（shop-core，交易组 Mapper 打开时装配） | 守卫 `VisitSingleWriterTest`：生产代码只有它用 `ord_visit*` |
| AC2 | §2.1 全部操作；`openFromAppointment` 待 `AppointmentPort`；远程形态（`VisitInternalApi`、`RemoteVisitPort`）待做 | `VisitServiceTest` 7 条 |
| AC3 | 状态改动集中在 `bump`：`UPDATE … WHERE status IN (…) AND version=?` | 非法迁移各一条 |
| AC4 | §2.3 实际实现 | 开单、挂行、转行、并台、拆台重放 |
| AC5 | `@Transactional(tradeTxManager)`，只用交易句柄 | 同上 |
| AC6 | `@TestPropertySource(shop.test.trade-db=separate)`，MySQL | 同上 |
| T2+T7 | `spi.trade.PaymentPort`；`trade.payment.port.PaymentPortImpl`；`trade.state.TradeStates`（状态经 `PaymentMachine`/`OrderMachine` 算出再换短值，T1 作废也改走它） | `PaymentServiceTest` 4 条：后付合成支付单+封存+逐笔收+结清、作废记错的收款、先付单走通道边、混合子订单拒绝 |
| T1 | `spi.trade.OrderPlacementPort`；`trade.placement.port.OrderPlacementPortImpl`（交易组 Mapper 打开时装配）；挂入/摘出到店单走 `VisitPortImpl.attachPlacedLines`/`detachPlacedBatch`，同一事务 | `OrderPlacementServiceTest` 5 条：先付报价与重放、报价校验、服务后付挂到店单+追加+开始执行、修订号、作废 |

## §6 对账二 · 设计 → 实现

- 12-04：只写本文件（契约草稿）。
- 12-04：§2.5 先定 T1 开单语义（业务键、重放、单事务、补偿），供美业后付开单对齐。
- 12-04：按餐饮评审补 7 点：`touch`/`updateHeader`、行操作加版本、操作记录表（V7）、同行人编号稳定、开单同事务挂入（转 T1）、结清前置同库检查、并台带同行人。
- 12-04：加 §2.6 T1 `OrderPlacementPort` 契约草稿（服务后付 = POSTPAY + SERVICE 行、`findPlacement`、通用 `reserveExecution`/`recordStarted`）。
- 12-04：r5-c6-tdd 评审 §2.6：同意两处不同；T1-Q1、T1-Q2 定案；新增 T1-Q3（现价还是预约时价）待用户定。
- 12-04：用户定 T1-Q3：按现价收。
- 12-04：T1 本地端口与服务落地（§2.6「落库」）。
- 12-04：用户定 V1、V2、V4 按推荐；V5–V7「只考虑零售部分的需求」，不做。T6 本地端口与服务落地，见 §5。
- 12-04：加 §2.7 T2 `PaymentPort` 与 T7 状态机唯一入口并落地；T1 作废的支付单改为状态机给出的 `CANCELLED`（原 `CLOSED`），封存后拒绝追加行。T2-Q1、T2-Q2 待定。
- 12-04：加 §8：主干端口与行业无关的规则、shop-core 行业命中归类，守卫 `CoreIndustryNeutralTest` + 已知清单 `core-industry-neutral-baseline.txt`（只减不增）。

## §7 待确认

| 编号 | 问题 | 推荐 | 依据 |
|---|---|---|---|
| V1 | 先于开单的状态（BOOKED、NO_SHOW）放哪 | 不进 `ord_visit`，并进预约单 `ord_appointment`；端口只管开单之后，另设 `openFromAppointment` | 餐饮 12-04 建议；manifest 把 `fnb_reservation` 归 `ord_appointment` |
| V2 | 宴会、企业团餐与人员类别 | 都用 `GROUP_MEAL`；`person_class` 设计取值补 `OTHER`；`OUT`→`LEFT` | 餐饮 12-04 建议（改字段文件取值，不改列） |
| V3 | 写操作幂等 | 交易库内业务唯一键（§2.3），不用主库统一防重，不补冻结单号/哈希列 | 同库单事务；餐饮建议「统一防重 + 业务唯一键」，因跨库改为后者 |
| V4 | 待清台取值 | `TO_CLEAN`（`service_state` 是 varchar(10)，`NEEDS_CLEANING` 放不下） | 设计取值；G-5 是否做由用户定 |
| V5 | `ord_visit_line` 有效归属唯一键 | 加生成列 `active_key`（`detached_at IS NULL` 时为 `check_no|batch_no|food_line_no`）+ 唯一键；**.61 DDL 需用户批准** | 并发并台/转菜 |
| V7 | 到店单操作记录表 `ord_visit_operation`（`check_no`、`operation_no` 唯一、`action`、`request_hash`、`result_version`、时间） | 新增，补进 05-n_trade.sql；**.61 DDL 需用户批准** | 餐饮补做扫描要能按操作号读回结果（§2.3） |
| V6 | 设计 DDL 缺的三个索引（门店+营业日+状态、资源、预约号） | 补进 05-n_trade.sql；.61 DDL 需用户批准 | 字段文件已列 |

## §8 shop-core 与行业无关（12-04 用户定：shop-core 只放零售与基础）

### 8.1 主干端口规则（T6、T1、T2、T7、T0 都适用）

- `caller`、`sourceSystem`、`sourceType`、`industryCode`、支付业务类型都是**调用方传入的数据**：core 只校验非空与长度，原样存、原样回，不按值分支，不写行业常量或行业枚举。
- 行业特有的校验与语义（餐饮的资金来源证明、美业的服务执行与预约后付）放 `backend-plugins/shop-industry-*`，经端口或插件登记的钩子接入；core 只提供通用骨架。
- 「允许哪些行业码」这类集合由插件启动时登记，不写在 core 里。
- 需要两条数据一致（如父子单同一 `caller`）时，比较两者相等，不比较某个行业值。

### 8.2 现有命中归类（基线 `dff1f931b`，36 个文件）

守卫 `backend/shop-app/src/test/java/ai/neargo/shop/arch/CoreIndustryNeutralTest.java`：

- shop-core 不得 import `ai.neargo.shop.food|beauty`，pom 不得引行业构件：零容忍，当前为零。
- 去掉注释后的代码与资源里，行业词（`BEAUTY*`、`FOOD*`、`beauty…`、`dining…`、`BTY`、`FNB`，含 SQL 里的 `caller='BEAUTY'`）每个文件的个数不得超过已知清单 `backend/shop-app/src/test/resources/core-industry-neutral-baseline.txt`；收敛后要同步删减，清单只减不增。每行 `#` 后写着归类与归属。

| 归属 | 处理 | 文件 |
|---|---|---|
| 美业 API 对齐 R2c | 通用化：报价入口按调用方传入的行业码 | `CheckoutQuoteGuard`、`MpCheckoutController`、`CounterOrderPlacementPortImpl`、`OrderCreationRecoveryServiceImpl`、`OrderServiceImpl`、`BizOfflineReceiptController` |
| 美业服务执行 TDD（美业会话另写） | 搬插件；通用部分改走 T1 `reserveExecution`/`recordStarted` | `ServiceExecutionService(Impl)`、`ServiceExecutionMapper`、`ServiceExecutionSchemaVerifier`、`BizManualServiceAdmissionController`、`ManualAdmissionMapper`、`manual-service-execution-schema.json`、`ExecutionStockRetentionGuard`、`ExecutionStockRetentionSchemaVerifier` |
| r5-c6-tdd | 搬插件，经 T1「服务后付」开单 | `AppointmentPostpaidOrderStore` |
| 美业 API 对齐 | 搬插件：美业商品快照源由插件登记 | `GoodsSnapshotSources` |
| 交易域对齐 T0 | 通用化：行业码集合由插件登记 | `PricingConfigRequests`、`PricingQuoteCommands`、`PricingPublicationPolicy`、`PricingPreparationServiceImpl`、`PricingRuntimeConfigServiceImpl` |
| 交易域对齐 T0 定钩子，餐饮实现 | 搬插件：餐饮资金来源与证据规则 | `PricingFundingSourcePolicy`、`PricingManualPlanCompiler`、`PricingConfigEvidenceServiceImpl` |
| 交易域对齐 T1/T6 | 通用化：`sourceSystem` 只当数据；堂食 = 到店单 + 子订单 | `IndustryOrderService`、`IndustryOrderPortImpl`、`IndustryOrderServiceImpl`、`IndustryOrderAmendmentServiceImpl`、`IndustryFulfillmentServiceImpl` |
| 交易域对齐 T2 | 通用化：支付业务类型由调用方传 | `IndustryCheckoutServiceImpl` |
| 交易域对齐 | 通用化：父子单 `caller` 一致改成相等比较 | `MybatisStoreOrderReadStore` |
| 餐饮 | 通用化：报表来源与开关改参数 | `IndustryReportFactsPortAdapter` |
| 餐饮 + 美业 | 通用化：行业打印场景由插件登记，目录只留零售 | `print-scene-catalog.json`、`print-scene-examples.json`、`print-template-definitions.json` |

只在注释里出现行业词的文件（`OrdIndustryOrderSource`、`IndustryStockOwnerPolicy`、`IndustryReportFactsService`、`PricingTaxCalculationPortImpl`、`PricingConfigEvidencePortImpl`、`SpuStdVO` 等）不计入。

2026-12-23 收敛一轮（美业任务 3.1）：上表是当时的归类，现状以清单文件为准。

- 改成中性写法并从清单删掉：`OrderServiceImpl`、`IndustryCheckoutServiceImpl`。旧的支付业务类型统一问 `PaymentPort.legacyBizType(industry)`；「先付单能不能走门店统一退款」收进 `StoreOrderIndustryPolicy.prepayRefundable`；`StatusCasMapper` 的旧人工收款单只看受理方式，`StoreOrderProjectionMapper` 的堂食结帐单只看履约方式。
- 登记三个例外：`StoreOrderValues`（`caller` 列的取值域，等行业改由来源声明登记后一起搬走）、交易库 `V1`、`V4` 两份脚本（已执行，不能改）。

2026-12-24 又收一轮（餐饮清单 2.32）：11 个文件超出清单，6 个 Java 全部改成中性写法，5 份迁移脚本登记。对外接口、错误码、库表、配置键都没动。

| 文件 | 原来 | 现在 |
|---|---|---|
| `DineBatchCollections` | 变量名带行业 | 改名 |
| `PaymentExceptionNoticesImpl` | 写死餐饮的旧支付业务类型 | 问 `PaymentPort.legacyBizType` |
| `IndustryOrderServiceImpl` | 库存不能扣时写死回餐饮的错误码 | 由来源声明 `IndustrySourceDeclaration.stockUnsupported` 给。餐饮仍是 80145；美业只收到店服务，走不到这一步 |
| `SubOrderBuyerPortImpl` | 按 `caller` 是不是餐饮判断结帐单 | 问策略表 `StoreOrderIndustryPolicy.announcedBeforeBill`：餐饮是，美业、零售不是，与原来一样 |
| `DefaultPricingConfig` | 代码里另写了一份默认行业 | 默认值只留在 `application.yml`；没配这个键就启动失败，不会悄悄不建 |
| `NotificationConsumer` | 写死餐饮店长、收银员 | 收件角色放 `MerchantStaffPort.INDUSTRY_ORDER_ROLES`、`INDUSTRY_AFTER_SALE_ROLES`，与角色码在一处 |

`MybatisStoreOrderReadStore` 此前已收敛到 0，清单里漏删，这次一并删掉。登记的是交易库 `V19`、`V20`、`V22`、`V23`、`V24`。`V23` 除了一处索引名，还有四处是建单意图表检查约束里的行业值：新行业要走这张表建单，得另写迁移放宽。
