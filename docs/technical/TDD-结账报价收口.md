# TDD-结账报价收口（R2c：共享结账改存 `ord_price_quote`）

状态：进行中（R2c-1 起）
关联：[结账与报价-需求重整与清单](结账与报价-需求重整与清单.md)（需求、表映射、服务划分、D1–D5）·
[交易开发清单 §2、§3.1 T0](交易开发清单/README.md) · [TDD-零售域对齐门店交易库 §2.12.1](TDD-零售域对齐门店交易库.md)
创建：2026-12-03 · 最后更新：2026-12-04

## §0 对账一 · 需求 → 设计

来源：用户 12-01「都按照建议」（D1–D5）；12-03「用设计方案进行」；**12-04「美业针对交易库的操作，尽可能的是调用零售的api。而不是自己操作交易库」**（下称「边界原则」）。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 共享结账（美业 BM04、柜台、手工受理、下单恢复）不再读写 `ord_checkout_operation/_quote/_confirmation/_line`；报价、确认、操作状态落 `ord_price_quote(_line)`，走交易句柄 | §2.2 |
| AC2 | 报价存取单一入口 `PriceQuoteService`：交易库里报价表**只有它**读写；零售内部的结账、柜台、手工受理、服务执行、线下收款也经它，不再直接用 Mapper 或联表 SQL | §2.1、§2.4 |
| AC3 | 对外契约不变：`CheckoutPort`、`ManualServiceAdmissionPort`、`ServiceExecution*Port`、`PricingCheckoutPort`、`IndustryCheckoutPort` 方法与 DTO、内部端点、错误码都不变 —— 它们就是美业调用的「零售 API」 | 现有流程测试原样通过 |
| AC4 | 防重按 D3：统一防重 + 交易库业务唯一键兜底（报价号由操作号确定性生成，重复首写撞 `uk_ord_price_quote_no`） | §2.2 |
| AC5 | 确认人身份按 D2 冻结进 `facts_snapshot`，不加列 | §2.2 |
| AC6 | 下单意图 `ord_create_intent` 按 D1 补进交易库设计 | §2.5 DDL |
| AC7 | `CheckoutServiceImpl` 按清单 §4.3 拆成报价、确认、下单三个服务；`CheckoutQuoteGuard` → `CheckoutPriceSeal`；柜台下单并入下单服务 | R2c-2、R2c-4 |
| AC8 | 收款请求 `ord_checkout_payment_request` → `ord_payment` | 不在本 TDD，随 R3（T2） |
| AC9 | 边界原则：美业插件（`backend-plugins/shop-industry-beauty`）不新增任何交易库读写；本期列清现有越界点与去向（§3），不在本期搬 | §3 |

**孤立项**：无。

## §1 现状与影响面

- 旧表 5 张（不在 `n_trade_full`，`CheckoutMappers` 未标句柄落主库）：拆库部署（.81）上 BM04 结账必然失败。
- 读写点（2026-12-04 盘点，约 270 处）：

| 类（全在零售侧 `shop-core/trade`） | 处数 | 用途 |
|---|---:|---|
| `CheckoutServiceImpl` | ~97 | 报价、确认、下单、来源事实 |
| `OrderServiceImpl` | 31 | 下单与标记已付时核对确认、报价 |
| `CounterOrderPlacementServiceImpl` | 28 | 柜台下单 |
| `ManualExecutionSourceReader` | 27 | 服务执行读结账来源 |
| `ManualServiceAdmissionServiceImpl` | 23 | 手工受理 |
| `CheckoutQuoteGuard` | 21 | 下单前核对报价 |
| `OfflineReceiptServiceImpl`、`CheckoutPaymentServiceImpl` | ~29 | 线下收款、收款操作 |
| `ServiceExecutionServiceImpl`、`OrderCreationRecoveryServiceImpl` | 少量 | |

- 手写联表 SQL：`ManualAdmissionMapper`（操作、结账行、收款请求）、`ServiceExecutionMapper`（结账行、操作）、`StoreRelinkHostFactsPortImpl`（表名清单）。
- **美业侧**：结账、手工受理、服务执行都已经经 `spi.trade.*` 端口调零售（`CheckoutPort` 10 处 import、`ManualServiceAdmissionPort` 7、`ServiceExecution*Port` 20+），**本期换存储美业零改动**。
- 不受影响：端点、DTO、权限码、i18n、三端。

## §2 方案

### 契约变更

- 端点、权限码、i18n：无。对外端口方法与 DTO：无。
- 零售内部：`PriceQuoteService` 增加结账用的读写方法（§2.2），是交易库报价表的唯一入口。
- 库表（.61 `n_trade_full` 执行前须用户批准，SQL 先给）：
  1. `ord_price_quote` 加索引 `idx_ord_price_quote_operation (tenant_no, caller, operation_no)`（按操作号取报价）。
  2. `ord_create_intent` 按 D1 补进交易库设计（结构照主库现表）。
- 设计 DDL `docs/technical/design/schema/ddl/05-n_trade.sql` 与 `deploy/ume/v2-166-release/10-trade-full-create.sql` 同步。

### 2.1 分层：谁能碰报价表

```
美业插件 ──(spi.trade.CheckoutPort / ManualServiceAdmissionPort / ServiceExecution*Port，进程内或内部 HTTP)──▶ 零售流程服务
零售流程服务（结账、柜台、手工受理、服务执行、线下收款、下单恢复）──▶ PriceQuoteService（报价单一入口）──▶ PriceQuoteMapper / PriceQuoteLineMapper ──▶ ord_price_quote(_line)
```

- R2c-1（已做，06c0edbfa）：`PricingQuoteService/Impl` → `PriceQuoteService/Impl`。
- 原方案里「结账账本 `CheckoutQuoteLedger` 同包直接用 `PriceQuoteMapper`」改为：账本是 `PriceQuoteService` 的一组方法（实现可拆成包内组件 `CheckoutQuoteStore`，但只经 `PriceQuoteService` 暴露）。理由：边界原则要求交易库每张表只有一个零售入口；两个入口同写一张表，以后 T0 收 `QuotePort` 时还得再收一次。

### 2.2 结账在 `PriceQuoteService` 上的读写（R2c-3 的核心，先于拆分做）

调用方先只把旧 Mapper 换成 `PriceQuoteService` 的方法、不改流程；`PriceQuoteService` 内部存 `ord_price_quote(_line)`：

| 旧 | 新（`ord_price_quote`） |
|---|---|
| 操作头一行 | 该操作**当前报价行**；操作级字段（命令、买家、操作人、授权方式、各类哈希、阶段、来源观察、下单键、`order_no/sub_order_no`、错误码）存 `facts_snapshot`（JSON，`schemaVersion=2`） |
| `operations.find/lock(caller, op)` | `WHERE caller=? AND operation_no=? AND superseded_by IS NULL [FOR UPDATE]` |
| `findForBuyer` | 同上 + 快照里 `buyerNo` 比对（Java 侧） |
| `findPrepareKey` | `request_hash` 存 prepare 键哈希，按 `(caller, entity_no, store_no, request_hash)` 查 |
| 报价修订 `revision` | 报价号 `CQ` + 摘要(caller, op, revision) 确定性生成；重报价写新行、旧行 `SUPERSEDED` + `superseded_by` |
| `quote_hash`/`pricing_json` | `economics_hash`/`result_snapshot` |
| 报价状态 `OPEN/CONFIRMED/EXPIRED/REVOKED` | `status` 存短值（≤10）；`CONFIRMED` 由 `confirmation_no` 非空表达 |
| 确认一行 | `confirmation_no/confirmed_at/confirmed_by` + 快照 `confirmation` 节（授权人身份、键哈希、金额、用途、`acceptedAt`、`consumedAt`，D2） |
| `order_no` | `retained_ref`，`status=CONSUMED` |
| 结账行 `ord_checkout_line` | `ord_price_quote_line`：`source_line_no`=原 `source_line_no`；`client_line_ref`、`order_item_id`、`sub_order_no` 等存 `source_snapshot` |

首写竞争：旧表靠 `uk(caller, operation_no)`；新表靠确定性报价号撞 `uk_ord_price_quote_no`，`DuplicateKeyException` 分支原样复用。

方法面（按用途，不按旧 Mapper 一一对应）：`findOperation / lockOperation / findOperationForBuyer / findByPrepareKey`、`openOperation`（首写）、`requote`（写新行、旧行作废）、`confirm`、`consume`（下单后记 `retained_ref`）、`lines(operation)`、`linesForSubOrder(subOrderNo)`（手工受理、服务执行用，§2.4）、`updateObservation`（来源观察与修订号）。返回零售内部的值对象 `CheckoutOperationView`，不再把实体交给调用方。

### 2.3 拆分与收尾（R2c-2、R2c-4）

存储收进 `PriceQuoteService`、流程测试全绿后，再按清单 §4.3 拆 `CheckoutServiceImpl`（存储已不在里面，拆分只是搬方法）；`CheckoutQuoteGuard` → `CheckoutPriceSeal`；`CounterOrderPlacementServiceImpl` 并入下单服务。

**顺序偏差**：清单 §8 原序是「先拆后换存储」。改为「先收口换存储、再拆」：存储与流程隔开后，换存储只改一处、能直接修 .81 缺陷；拆分随后对着已收口的代码做，审阅面更小。

### 2.4 手写联表 SQL：改成「先问报价入口，再查自己的表」

`ManualAdmissionMapper`、`ServiceExecutionMapper` 不再联报价表（新旧都不联）：

| 现 SQL | 改为 |
|---|---|
| `ManualAdmissionMapper` 按 `caller='BEAUTY'` 扫操作 | `PriceQuoteService.findOperation…`，结果再进手工受理自己的查询 |
| `ManualAdmissionMapper`、`ServiceExecutionMapper` 的 `ord_checkout_line l … EXISTS (ord_checkout_operation o …)` | `PriceQuoteService.linesForSubOrder(subOrderNo)` 一次取回，Java 侧按原条件过滤 |
| 收款请求部分（`ord_checkout_payment_request`） | 不动，随 R3 改经 `PaymentService` |

代价：每处多一次按主键/索引的查询（同一事务、同一句柄），换来报价表只有一个入口。

### 2.5 DDL

见「契约变更 · 库表」。

### 计划

① R2c-1 改名（已做）→ ② `PriceQuoteService` 加结账方法、内部先用旧表实现（行为不变），调用方换依赖，MySQL 上流程测试绿 → ③ 新存储的失败测试 `PriceQuoteCheckoutStoreTest` → ④ 实现、切换、删旧 Mapper 与实体 → ⑤ 手写 SQL 改经入口 → ⑥ R2c-2 拆分 → ⑦ R2c-4 → ⑧ DDL 交付与 .61 执行（批准后）。

## §3 边界原则：美业现有的交易库越界点（本期只列，不搬）

| 越界点 | 现状 | 去向 | 归属 |
|---|---|---|---|
| 预约单 `ord_appointment`、`_item`、`_revision`、`_command` | 美业 `BeautyMappers` 里 4 个 `TradeTableMapper`（`AppointmentMapper`、`AppointmentItemMapper`、`AppointmentArrangementMapper`、`AppointmentCommandMapper`）直接读写；`BeautyDataScopeRegistration` 注册这 4 张表 | 零售侧建 `AppointmentService` + `spi.trade.AppointmentPort`（清单 T6），美业改调端口，4 个 Mapper 移到基座 | 清单阶段二 T6 → B2；交易域对齐会话设计 T6 端口时按美业调用设计 |
| `bty_appointment_operation` | 美业 `AppointmentOperationMapper` 绑交易句柄 | 美业自己的操作记录 → 行业库 `n_industry`（不是交易数据） | 随 T6/B2 |
| 预约资源占用 `rsv_*`（`n_trade_full`） | 美业预约新路径同事务写主库 `sys_idempotent` + 交易库 `rsv_*` | 资源、班表、占位、回执放行业库；要动交易库的改调零售接口 | R5→C6 会话 `r5-c6-tdd` |
| 结账、手工受理、服务执行 | 已经经 `spi.trade.*` 端口 | 不变；B4 时改走 `QuotePort → OrderPlacementPort → PaymentPort` | 清单 B4 |

零售侧要补的接口（不在本期）：`AppointmentPort`（T6）、`QuotePort` / `OrderPlacementPort` / `PaymentPort`（T0/T1/T2，B4 用）。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `PriceQuoteCheckoutStoreTest`（新）；`TradeMapperPrepareNativeTest` 不再出现旧表 |
| AC2 | 编译 + `PricingQuote*` 既有测试；守卫：`trade` 包内除 `PriceQuoteService` 实现外不得注入 `PriceQuoteMapper/PriceQuoteLineMapper`，Mapper 注解 SQL 不得出现 `ord_price_quote` |
| AC3 | `Checkout*FlowTest`、`CheckoutHttpFlowTest`、`Manual*IT`、`BeautyBm04EmbeddedHttpIT`、餐饮 `DiningCheckoutServiceTest` |
| AC4 | 并发首写测试 |
| AC9 | 守卫：美业插件 `TradeTableMapper` 数量不增（现 5 个，棘轮） |

## §6 对账二 · 实现记录

### 护栏（2026-12-03）

结账流程测试须加 `-Dcheckout.test.native=true` 才跑；跑时须用干净 worktree + 私有 Maven 仓库（共享 `~/.m2` 常被其他分支的 jar 覆盖，会出现假的启动失败）。

| 用例（H2） | 修前 | 修后 |
|---|---|---|
| `Checkout*Test` 13 个类 | 114 红（几乎全是 FORBIDDEN） | 15 红 |

根因：`MerchantMappers.OperatorAccessMapper#selectAccess` 等 27 处 `CAST(x AS BINARY)` 在 H2 是 `BINARY(1)`，只比首字节，同首字母的主体/账号被当成同一个，查出 2 行即拒。改为 `BINARY(256)`（与储值代码一致）；MySQL 9.7 上核对语义不变（区分大小写、不同编号不等）。
`Manual*IT` 需 MySQL（`CHECKOUT_NATIVE_MYSQL_URL`/`MANUAL_INVENTORY_MYSQL_URL`），另行跑。

### 护栏续（2026-12-04，基线 `a6b6ffc56` 移除内嵌支付之后）

H2 下 22 红，分两类：

| 类 | 用例 | 处理 |
|---|---|---|
| 内嵌支付移除带进来的（该提交跑全量时没带 `-Dcheckout.test.native=true`） | `CheckoutSourceFactsFlowTest` 5、`CheckoutManagedLifecycleFlowTest` 1、`CheckoutRestartNativeTest` 1：夹具往 `stl_payment` 塞收款，而收款事实现在只从 near-pay 读 | 改在假 near-pay 上记收款（`CheckoutFlowFixture#nearPayPaid`；冲正用 `FakeNearPay#revoke`）；重启用例在第二个上下文补记（near-pay 是独立服务，不随主应用重启丢） |
| 同上 | `OfflineReceiptFlowTest` 9：线下收款确认在独立支付形态报 `PAY_STANDALONE_UNAVAILABLE` | 设计如此（[TDD-主应用对接near-pay-v2](TDD-主应用对接near-pay-v2.md) S5：near-pay `confirmOffline` 上线后接回）；整类 `@Disabled` 写明接回时打开，不删 |
| H2 与 MySQL 锁/方言差异 | `CheckoutNativeMysqlTest` 3（触发器、`DATE_SUB`）、`CheckoutOwnerBoundaryFlowTest` 1、`CheckoutPricingFlowTest` 2、`CheckoutSourceFactsFlowTest` 1（H2 误报死锁） | 不改；在 MySQL 上跑全绿 |

结果：`SHOP_TEST_DB=mysql`、4 进程，`Checkout*Test` + `OfflineReceiptFlowTest` 102 例除线下收款 9 例外全绿；`CheckoutRestartNativeTest` 不走测试上下文，要自建库后用环境变量跑（`CHECKOUT_NATIVE_MYSQL_URL`、`SPRING_DATASOURCE_*`、`SHOP_DATASOURCES_SERVICE_*` 指向 3499 上按 `schema-mysql-test.sql`/`schema-service-mysql-test.sql` 建的库），通过。
**以后结账测试一律 `SHOP_TEST_DB=mysql -Dcheckout.test.native=true` 跑**，H2 那 7 个红不代表问题。
`Manual*IT` 仍没跑：现有跑法（`scripts/verify-manual-service-admission.mjs`）用的是 V538 时的结构快照，已对不上；要另建夹具。

### R2c ②（2026-12-04）：结账存取收进 `PriceQuoteService`，仍落旧表

| 设计 | 实际 | 为什么 |
|---|---|---|
| `PriceQuoteService` 加结账方法 | 加 17 个（操作 7、报价 4、确认 4、行 2），实现交给包内 `CheckoutQuoteStore`（`PriceQuoteServiceImpl` 用 setter 注入，单测构造器不变） | 与 §2.1 一致 |
| 返回值对象 `CheckoutOperationView` | ② 仍返回 `OrdCheckout*` 实体，当作零售内部的领域记录；④ 换存储时实体去掉表映射、由入口映射到 `ord_price_quote(_line)` | 调用方 120 处在用实体的读写与 `updateById` 语义；先换依赖、后换存储，每步可单独验证 |
| — | `refundWork`（查 `ord_refund_obligation`、`ord_points_refund_execution`）从 `CheckoutMappers.LineMapper` 挪到 `RefundLedgerMapper` | 它查的是退款表、不是报价表；原来挂在未标句柄的 Mapper 上落主库，拆库部署读错库，挪到交易句柄顺带修掉 |
| — | 按确认号取确认统一带 `tenant_no='MAIN' AND deleted=0`（原 4 处里 1 处不带租户、2 处不带删除位） | 加锁查询本来就带这两个条件；同一事实一个口径 |

调用方：`CheckoutServiceImpl`、`CheckoutQuoteGuard`、`CounterOrderPlacementServiceImpl`、`ManualExecutionSourceReader`、`ManualServiceAdmissionServiceImpl`、`OrderCreationRecoveryServiceImpl`、`OrderServiceImpl`、`ServiceExecutionServiceImpl`、`CheckoutPaymentServiceImpl`、`OfflineReceiptServiceImpl` 全部只依赖 `PriceQuoteService`。守卫 `CheckoutQuoteSingleEntryTest`：除 `CheckoutQuoteStore` 外，主代码不得依赖结账的 4 个 Mapper。

测试（本机 MySQL，`SHOP_TEST_DB=mysql -Dcheckout.test.native=true`，4 进程）：

| 用例 | 结果 |
|---|---|
| `Checkout*Test`、`OfflineReceiptFlowTest`、`CanonicalRefundWorkFlowTest`、`ManagedServiceCompletionFlowTest`、`*Counter*Test`、`ManualService*Test`、`ServiceExecution*Test` | 116 例：115 过、线下收款 9 例 `@Disabled`；`CheckoutRestartNativeTest` 单独建库跑，过 |
| `CheckoutQuoteSingleEntryTest`、`ManualExecutionSourceReaderTest`、`OrderCoreTradeBindingTest` | 过 |
| `ArchitectureTest` | 2 红，均为他人已有（餐饮全限定写法、营销→促销跨域），与本次无关 |
| 餐饮 `DiningCheckoutServiceTest` | 11/11 |
| 美业插件 | 编译通过 |

