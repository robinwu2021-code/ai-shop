# TDD-结账报价收口（R2c：共享结账改存 `ord_price_quote`）

状态：进行中（R2c-1 起）
关联：[结账与报价-需求重整与清单](结账与报价-需求重整与清单.md)（需求、表映射、服务划分、D1–D5）·
[交易开发清单 §2、§3.1 T0](交易开发清单/README.md) · [TDD-零售域对齐门店交易库 §2.12.1](TDD-零售域对齐门店交易库.md)
创建：2026-12-03 · 最后更新：2026-12-03

## §0 对账一 · 需求 → 设计

来源：用户 12-01「都按照建议」（D1–D5）；12-03「用设计方案进行」。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 共享结账（美业 BM04 内部端点、柜台、手工受理、下单恢复）不再读写 `ord_checkout_operation/_quote/_confirmation/_line`；报价、确认、操作状态落 `ord_price_quote(_line)`，走交易句柄 | §2.2 结账账本 |
| AC2 | 报价存取单一入口 `PriceQuoteService`（`PricingQuoteService` 改名） | §2.1 |
| AC3 | 对外契约不变：`CheckoutPort`、`ManualServiceAdmissionPort`、`PricingCheckoutPort`、`IndustryCheckoutPort` 方法与 DTO、内部端点、错误码都不变 | 现有流程测试原样通过 |
| AC4 | 防重按 D3：统一防重 + 交易库业务唯一键兜底（报价号由操作号确定性生成，重复首写撞 `uk_ord_price_quote_no`） | §2.2 |
| AC5 | 确认人身份按 D2 冻结进 `facts_snapshot`，不加列 | §2.2 |
| AC6 | 下单意图 `ord_create_intent` 按 D1 补进交易库设计 | §2.4 DDL |
| AC7 | `CheckoutServiceImpl` 按清单 §4.3 拆成报价、确认、下单三个服务；`CheckoutQuoteGuard` → `CheckoutPriceSeal`；柜台下单并入下单服务 | R2c-2、R2c-4 |
| AC8 | 收款请求 `ord_checkout_payment_request` → `ord_payment` | 不在本 TDD，随 R3（T2） |

**孤立项**：无。

## §1 现状与影响面

- 旧表 5 张（不在 `n_trade_full`，`CheckoutMappers` 未标句柄落主库）：拆库部署（.81）上 BM04 结账必然失败。
- 直接用旧 Mapper 的类：`CheckoutServiceImpl`、`CheckoutQuoteGuard`、`CounterOrderPlacementServiceImpl`、`CheckoutPaymentServiceImpl`（操作）、`ManualServiceAdmissionServiceImpl`、`ManualExecutionSourceReader`、`OfflineReceiptServiceImpl`、`ServiceExecutionServiceImpl`、`OrderCreationRecoveryServiceImpl`。
- 手写 SQL 联旧表：`ManualAdmissionMapper`（操作、结账行、收款请求）、`ServiceExecutionMapper`（结账行、操作）、`StoreRelinkHostFactsPortImpl`（表名清单）。
- 不受影响：端点、DTO、权限码、i18n、三端。

## §2 方案

### 契约变更

- 端点、权限码、i18n：无。
- 库表（.61 `n_trade_full` 执行前须用户批准，SQL 先给）：
  1. `ord_price_quote` 加索引 `idx_ord_price_quote_operation (tenant_no, caller, operation_no)`（按操作号取报价）。
  2. `ord_create_intent` 按 D1 补进交易库设计（结构照主库现表）。
- 设计 DDL `docs/technical/design/schema/ddl/05-n_trade.sql` 与 `deploy/ume/v2-166-release/10-trade-full-create.sql` 同步。

### 2.1 R2c-1 报价单一入口

`PricingQuoteService/Impl` → `PriceQuoteService/Impl`（纯改名，调用方与测试同改）。结账账本不经它的 `Context`/防重 API，而是同包直接用 `PriceQuoteMapper`（账本自身就是报价存储的一部分）。

### 2.2 结账账本 `CheckoutQuoteLedger`（R2c-3 的核心，先于拆分做）

把旧 Mapper 的读写收在一个组件后面，调用方先只换依赖、不改流程；账本内部存 `ord_price_quote(_line)`：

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

### 2.3 拆分与收尾（R2c-2、R2c-4）

账本到位、流程测试全绿后再按清单 §4.3 拆 `CheckoutServiceImpl`（存储已不在里面，拆分只是搬方法）；`CheckoutQuoteGuard` → `CheckoutPriceSeal`；`CounterOrderPlacementServiceImpl` 并入下单服务。

**顺序偏差**：清单 §8 原序是「先拆后换存储」。改为「先收账本换存储、再拆」：账本把存储与流程隔开后，换存储只改一个类、能直接修 .81 缺陷；拆分随后对着已收口的代码做，审阅面更小。

### 2.4 手写 SQL

`ManualAdmissionMapper`、`ServiceExecutionMapper` 里联 `ord_checkout_operation/_line` 的查询改联 `ord_price_quote(_line)`（`caller`、`operation_no`、`retained_ref`）；收款请求部分随 R3 不动。

### 计划

① R2c-1 改名 → ② 账本接口 + 旧表实现（行为不变，调用方换依赖，流程测试绿）→ ③ 账本 `ord_price_quote` 实现的失败测试 → ④ 实现、切换、删旧 Mapper 与实体 → ⑤ 手写 SQL → ⑥ R2c-2 拆分 → ⑦ R2c-4 → ⑧ DDL 交付与 .61 执行（批准后）。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `CheckoutQuoteLedgerTest`（新）；`TradeMapperPrepareNativeTest` 不再出现旧表 |
| AC2 | 编译 + `PricingQuote*` 既有测试 |
| AC3 | `Checkout*FlowTest`、`CheckoutHttpFlowTest`、`Manual*IT`、`BeautyBm04EmbeddedHttpIT`、餐饮 `DiningCheckoutServiceTest` |
| AC4 | 账本并发首写测试 |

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
