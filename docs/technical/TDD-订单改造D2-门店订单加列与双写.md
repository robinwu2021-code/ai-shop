# TDD · 订单改造第 2 波：D2 门店订单加列与双写、D3 状态列放宽、D4 索引（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-wave2`，基于 `v2` `f438ea612`）。依据：Pocket 仓 `docs/订单单店多店兼容方案-2026-12-15.md` §2.1、§4 M1；`订单状态机-2026-12-15.md` §1.1a、§2、§3；`订单表设计-ER与字段-2026-12-15.md` §3.1；`订单调用链与查询方案-2026-12-15.md` §6；`订单开发任务-2026-12-15.md` D2–D4、§12.2（P4 结果）。

## 1. 目标

门店订单 `ord_store_order` 自己带上付款、渠道、履约这几类信息，订单页（Q1）只读这一张表。合并支付单 `ord_pay_group` 照写不误（单店不再建它是 K3 的事），这一波只做**加列、回填、双写、放宽状态列、建索引**。

## 2. D2 加的列（`ord_store_order`）

| 列 | 定义 | 来源 |
|---|---|---|
| `order_channel` | `varchar(16) NOT NULL DEFAULT 'STORE'` | 新：STORE / ONLINE / PLATFORM，建单时写定（`StoreOrderChannel`） |
| `pay_state` | `varchar(20) NOT NULL DEFAULT 'UNPAID'` | 新：投影（§4） |
| `pay_stage` | `varchar(16) NOT NULL DEFAULT 'NONE'` | 新：投影（§4） |
| `progress` | `varchar(20) NOT NULL DEFAULT 'NONE'` | 新：投影（§4） |
| `pay_summary` | `varchar(64) DEFAULT NULL` | 新：付款方式摘要，**本波不写**，K2 落帐时算（要 near-pay 的入口分组） |
| `checkout_at` | `datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)` | 新：启动结帐时间；新单取插入时间，历史单取 `created_at` |
| `ready_at` | `datetime(3) DEFAULT NULL` | 新：已备好时间，本波只加列（O3b 在 K1） |
| `currency`、`paid_at`、`pay_deadline_at`、`payable_sealed_at`、`pay_scene`、`receipt_provenance`、`offline_confirmed_by`、`offline_confirmed_at`、`client_order_no`、`invoice_timing`、`points_integrated` | 与 `ord_pay_group` 同名列定义相同 | 从合并支付单抄 |
| `replaces_store_order_no` | `varchar(32) COLLATE utf8mb4_bin DEFAULT NULL` | 合并支付单 `replaces_pay_group_no` 指向的那张单下的门店订单号（ER 文档写作 `replaces_order_no`；按 D1a 的命名规则带上 `store_`）。新单本波不写，K3 收银端改传门店订单号时写 |

改到的地方：设计 DDL `05-n_trade.sql` 与生成器 `scripts/gen-retail-ddl.py` 的 `ADD_COLUMNS`（键用改名前的 `ord_sub_order`）、美业测试副本 `V1__trade_design.sql`、生成实体 `OrdStoreOrder`、旧实体 `OrdSubOrder`、H2 `schema-test.sql` 与由它生成的两份 MySQL 测试结构、旧库 Flyway `V757`。

## 3. D2 回填（`.61` 脚本 42；旧库 V757）

1. `caller`：`POS` → `RETAIL`（两张表；P4：.61 上 57 单全是 `POS`）。建单代码同时改写 `RETAIL`（`StoreOrderServiceImpl.CALLER`）；代码和 Pocket 都不读 `caller='POS'`（已查）。旧库两条约束 `ck_counter_order_party`、`ck_counter_sub_party` 原来只认 `POS`，V757 改成认 `POS`、`RETAIL` 两个值（交易库没有这两条约束）。
2. `order_channel`：`admission_kind='CHANNEL'` → PLATFORM；`admission_kind` ∈ STORE_SALE、MANUAL_OFFLINE，或 `fulfillment` 为空、DINE_IN、APPOINTMENT → STORE；其余 → ONLINE。
   - 建单时还多一条（2026-12-24，X45）：店员代下的自取（`STORE_PICKUP`）→ STORE，顾客自己下的自取仍是 ONLINE。「店员代下」由行业建单核对过来源（`POS`、`WAITER`）后传进来，库里没有单独一列；到店核销、商家配送不变。加列回填时还没有这种单，所以上面的回填不用改。
   - 门店订单列表默认不列行业点菜单（`DINE_BATCH`）：店员下的后付外带由结帐单代表，不重复列；没结帐前在餐饮的待收清单里看。
3. `checkout_at` = `created_at`。2、3 只在脚本本次刚加列时做，重跑不覆盖新包写的值。
4. `replaces_store_order_no`：被替代的合并支付单下只有一张门店订单时才填（多张时说不清是哪张，留空）。
5. `ord_payment.store_order_no`：`biz_type='SUB_ORDER'` 的取 `biz_no`；挂在合并支付单上、而那张单只有一张门店订单的取那一张。其余（订金挂预约单、到店单）留空，脚本末尾按 `biz_type`、`purpose` 列出仍为空的行数。
6. 其余列：整表执行一次 §4 的刷新语句。
7. 回填都写 `updated_at = updated_at`，不改更新时间。

## 4. 刷新语句（双写的做法）

`StoreOrderProjectionSql.SET`：一条单表 `UPDATE ord_store_order s SET …`（相关子查询，MySQL 与 H2 都能跑），`StoreOrderProjectionMapper` 按门店订单号、合并支付单号、或「最近改过」限定：

- **抄**：11 列取 `ord_pay_group` 里 `pay_group_no = s.pay_group_no` 那一行；没有合并支付单的门店订单保持原值。
- **`pay_stage`**：`status` 是 WAIT_PAY（或短写 TO_PAY）时，合并支付单是 `WAIT_OFFLINE_PAY`/`TO_OFF_PAY` → OFFLINE，`POINTS_PENDING`/`TO_POINTS` → POINTS_PENDING，否则 NONE；其他状态一律 NONE。
- **`pay_state`**（状态机 §2，自上而下）：PLATFORM 且未取消未退完 → PLATFORM_PAID；待付款 → UNPAID；已取消且 `refunded_minor=0` → CANCELLED；`status=REFUNDED` → REFUNDED；`refunded_minor=0` → PAID；`refunded_minor < pay_amount` → PARTIAL_REFUNDED；否则 REFUNDED。
  堂食点菜单（`order_kind=DINE_BATCH`）例外：没单独收过款就是 UNPAID，结帐单付清时跟着变 PAID（2026-12-17，见 TDD-订单改造V2V3-餐饮结帐与先付）。
  **与状态机文档的差别**：「已收」暂用 `pay_amount`（付清的单已收 = 应付），不按 `ord_payment` 求和——线上单的收款不全在 `ord_payment`；K2 落帐服务接手后按收款纪录算。
- **`progress`**（状态机 §3）：STORE → NONE；已取消（或未完成就全退）→ CANCELLED；已完成 → DONE；待付款 → NEW；配送类履约中 → DELIVERING；有 `ready_at` 时按履约方式 → READY_PICKUP / READY_COURIER / READY_SHIP；其余 PREPARING。平台单「待接单」要看 `chn_order`，本波不看（K1）。

发布脚本 42 与 V757 用的是同一段（V757 去掉 `payable_sealed_at` 一项：旧库的合并支付单没有这一列）；`StoreOrderProjectionTest.scriptsUseSameStatement` 核对。

**什么时候刷新**（`StoreOrderProjection`）：

1. 五条建单路径插入门店订单后，同时写定 `order_channel`：零售收银 `StoreOrderServiceImpl`、线上 `OrderServiceImpl`、行业 `IndustryOrderServiceImpl`、下单端口 `OrderPlacementPortImpl`、平台单 `IndustryChannelOrderCommitter`。
2. 状态写入之后：`TradeStatusWriter.payment()`、`order()` 状态有变化时；零售付清 `StoreOrderSettlementServiceImpl`。
3. **兜底**：`StoreOrderProjectionJob` 每分钟一次（第 30 秒），刷新门店订单或其合并支付单在上一轮开始前 1 分钟之后改过的行（进程刚起时看前 10 分钟）。值没变的行 MySQL 不改写，不会自己触发下一轮。线下申报（`ManualAdmissionMapper`）、退款合计等没有直接调刷新的写入点靠它，最多晚一分钟对上。

注入用可选的 setter（`@Autowired(required = false)`），测试里手工构造这些类时不用改。K2 把这些写入收进落帐服务后，刷新改为同一事务里做，兜底任务可以去掉。

## 5. D3 状态列放宽、只写长名（`.61` 脚本 43）

- 设计 DDL 里两张表的 `status` 是 `varchar(10)`，长名 `WAIT_OFFLINE_PAY`（16）、`POINTS_PENDING`（14）、`WAIT_FULFILL`（12）放不下，所以 `TradeStates` 一直写短写 `TO_OFF_PAY`、`TO_POINTS`、`TO_FULFILL`。
- 本波：两列放宽到 `varchar(24)`（生成器 `REPLACE_COLUMNS`，注释改列长名、注明旧行的短写同义）；`TradeStates` 改写长名。其余写入方本来就写长名（实体常量）。
- 旧行（状态机 D8）：脚本 43 放宽后把 `TO_PAY`、`TO_FULFILL`、`TO_OFF_PAY`、`TO_POINTS` 一次改成长名，不动 `version`、`updated_at`；V757 对旧库做同样的事。读的一方仍两种都认（`TradeStates.TO_FULFILL` 等集合、`LegacyOrderStatusView`），旧包照常能读；旧包正拿着短写做条件写的那一笔会冲突一次，所以放在停写窗口或低峰跑。
- **与任务单的差别**：任务单 D3 还要把合并支付单的 `WAIT_OFFLINE_PAY`、`POINTS_PENDING` 改成 `WAIT_PAY` 加 `pay_stage`、`WAIT_CHANNEL_PAY` 改成 `WAIT_FULFILL`。这要改支付状态机（`PaymentMachine` 里这两个是真状态），放到 K1；P4 查过 .61 上没有这几种行，本波 `pay_stage` 由投影从合并支付单的状态算出（§4）。
- 接口影响：`PaymentPort`、下单端口返回的状态从短写变成长名（`QuoteToPlacementTest`、`PaymentServiceTest` 跟着改）。主代码与插件里没有按短写判断的地方（已查 Java、XML、SQL）；Pocket 不读这两个值。
- **顺序**：脚本 43 必须在新包上线前跑。utf8mb4 下 10→24 仍在 1 字节长度前缀以内，`ALGORITHM=INPLACE, LOCK=NONE` 只改元数据。

## 6. D4 索引（`.61` 脚本 44）

| # | 表 | 索引 |
|---|---|---|
| I1 | `ord_store_order` | `idx_store_channel_time (tenant_no, store_no, order_channel, checkout_at, id)` |
| I2 | | `idx_store_channel_paystate (tenant_no, store_no, order_channel, pay_state, checkout_at, id)` |
| I3 | | `idx_store_progress (tenant_no, store_no, progress, created_at, id)` |
| I5 | `ord_payment` | `idx_payment_store_order (tenant_no, store_order_no)` |
| I6 | | `idx_payment_store_method_time (tenant_no, store_no, method, received_at, id)` |
| I7 | `payment_collection_receipt` | `idx_collection_store (entity_no, store_no, created_at)`（只在脚本里；这张表不在交易库设计 DDL） |
| I11 | `fnb_settlement_item` | `idx_fsi_store_order (store_order_no)`（同上，在餐饮表所在的库跑） |

- **I4 不建**：`idx_store_operation (tenant_no, store_no, operation_no)` 要门店订单上有 `operation_no`，现在只有 `source_operation_no`（已有唯一键 `uk_sub_checkout_operation`）；等 K3 把结账操作号落到门店订单上再建。
- **旧索引不删**：`idx_sub_order_store`、`idx_entity_status` 要先确认报表不用（列在 README 待确认）。
- 脚本每步先看本库有没有这张表、这些列、这个索引，没有表就打印 skipped，所以同一份脚本可以对交易库、平台库各跑一遍。

## 7. 不做的（与任务单的差别）

- `ord_payment.store_order_no` 改必填：订金挂预约单、到店单时没有门店订单，硬改会让这类写入失败。只回填（§3 第 5 条），改必填放到 K2 确认订金路径之后。
- `ord_payment.method`：列已存在（取值 WECHAT、ALIPAY…）；新取值（CARD、QR、LINK…取自 near-pay 入口分组）在 C 段写入时改。
- `pay_summary`：见 §2。
- I4、删旧索引：见 §6。

## 8. 核对

- 脚本 42、43、44 在本机 MySQL 9.7 上：建库用 v2 的设计 DDL（39、40 之后的结构）加 6 张门店订单、5 张合并支付单、4 条收款纪录；连跑两遍都 rc=0，第二遍每步打印 skipped；回填结果逐条与预期一致，`updated_at` 不变；跑完的结构与新设计 DDL 逐表相同（不计列、键的顺序）。
- V757 去掉两条旧库约束语句后，在同样的数据上跑：rc=0，结果与脚本 42 一致。
- 加 2 万行后 `EXPLAIN`：订单标签列表、按付款状态、计数、线上订单按履约状态、单笔已收、现金标签都走对应的新索引，没有 filesort。
- `StoreOrderProjectionTest`（H2）：抄列、待线下付款、付款状态、履约状态、兜底扫描、渠道规则、脚本与代码同一段语句。
- 全量测试与 v2 基线比，失败的用例相同。
- **没做**：`gen-retail-ddl.py --check`（本机没有基础 DDL 仓）；.61 / .81 上的任何执行。
