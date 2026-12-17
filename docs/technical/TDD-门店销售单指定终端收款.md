# TDD-门店销售单指定终端收款

> 2026-12-15：单号字段统一为 `storeOrderNo`，终端收款固定 `STORE_ORDER`，以 [TDD-刷卡链路统一门店订单号](TDD-刷卡链路统一门店订单号-2026-12-15.md) 为准。

状态：草稿（方案已确认；交易库新表待审查批准后实现，见 [审查单](./审查单-交易库-ord_terminal_payment-2026-12-10.md)）
档位：1 · 依据：Pocket `docs/台湾进件收款发票/02-设计/12-P3刷卡服务端待办与验收.md` P0-2 / P0-3 / P0-6 · 产出：本文
关联：[方案-P3刷卡-ai-shop侧对接-2026-12-10](./方案-P3刷卡-ai-shop侧对接-2026-12-10.md)（选型与理由的全文；本文只写落地）· [TDD-订单支付改走near-pay收单v2](./TDD-订单支付改走near-pay收单v2.md)
创建：2026-12-10 · 最后更新：2026-12-13

契约变动：新增 4 个 `/biz` 端点、1 张交易库表、3 个错误码（含三语 i18n）、`AcquiringOrderApi.CreateOrder` 加可选字段 `terminalNo`、1 个配置项。对端 NearPay 的模型已有 `terminalNo`，HTTP 层漏传由 NearPay 会话修（方案 G-1～G-4）。

## 用户决定（2026-12-10，「按建议执行」）

| # | 决定 |
|---|---|
| J-1 | NearPay 改动落 main（166 现网），再合 v2 |
| J-2 | 一期 bizType 借用 `MALL_ORDER`，用尝试号 `TPA…` 分流；`STORE_SALE` 留二期 |
| J-3 | 权限复用 `mch:pay:collect` |
| J-4 | 一期只收剩余全额，不拆付 |
| J-5 | 新建交易库表 `ord_terminal_payment`，先出审查单 |
| J-7 | P3 单退款一期只在终端做 |
| J-8 | 先用沙箱/测试商户联调，真扣只做最终验收并逐笔批准 |
| J-9 | NearPay 改动另开会话（`nearpay-p3-terminal`） |
| J-6 | 蓝新 P3 规格对接人：**仍待用户指定** |

## 验收标准

- AC1：Given 本店 WAIT_PAY 的门店销售单、终端属本店，When `POST /biz/store-orders/{storeOrderNo}/terminal-payments`，Then 以剩余应收、主单币别在 NearPay 建单（带 terminalNo、bizType=STORE_ORDER、bizNo=门店订单号、outOrderNo=尝试号），返回 attemptNo + payOrderNo，尝试为 PENDING。
- AC2：Given 同一 Idempotency-Key 重放，Then 返回同一尝试、不再调 NearPay；同 key 不同请求体 → `CONFLICT`。
- AC3：Given 子单已有未决尝试，When 用另一个 key 再发起（含另一台终端），Then `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`。
- AC4：Given 别店单 / 已付 / 已取消 / 请求金额≠剩余应收 / 币别不符 / TWD 非整元，Then 分别 `NOT_FOUND` / `STORE_ORDER_STATE_INVALID` / `STORE_ORDER_STATE_INVALID` / `STORE_ORDER_AMOUNT_EXCEEDS_DUE` / `STORE_ORDER_CURRENCY_MISMATCH` / `BAD_REQUEST`，均不调 NearPay。
- AC5：Given NearPay 拒绝终端（错店、停用、币别）或渠道不可用，Then 尝试 FAILED，返回 `STORE_ORDER_TERMINAL_UNAVAILABLE` / `PAY_CHANNEL_UNAVAILABLE`。
- AC6：Given NearPay 推来该尝试的 `PAYMENT_SUCCEEDED`（`/internal/payment-results/orders`），When 回查确认成功且门店、币别、金额、bizNo 一致，Then 经 `attachCollection` 挂到子单，子单 COMPLETED、主单 PAID、发一次 ORDER_PAID；尝试 SUCCEEDED。
- AC7：Given 重复推送、或推送与 `refresh=true` 并发，Then 只入账一次，重复返回 `DUPLICATE`。
- AC8：Given 回查金额/门店/币别/bizNo 不符，或到账时子单已取消，Then 不改子单为已付，尝试 EXCEPTION 并记原因，推送回 200。
- AC9：Given 推送丢失或进程崩溃，When 补偿任务扫到超过 60 秒的 CREATING/PENDING/UNKNOWN/CLOSING 尝试，Then CREATING 用同一尝试号重建或回查，其余回查并按 AC6/AC8 应用；只有回查确认 near-pay 单已关闭/过期且未付才置 EXPIRED/CANCELLED。建单超时置 UNKNOWN，不置 FAILED。
- AC10：Given 商城单（outOrderNo 是订单号）推送，Then 行为与现在完全一致。
- AC11：Given 两个终端、两张同金额单，Then 每笔只入账到发起它的子单。
- AC12：Given 未决尝试，When 撤回，Then 置 CLOSING 并请 near-pay 关单，确认关单后 CANCELLED 才释放子单；已付则按 AC6 入账并返回 `STORE_ORDER_STATE_INVALID`。
- AC14：Given 子单有 EXCEPTION 尝试（已付但核对不过），When 再次发起，Then `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`，须人工处置后才能再发起。
- AC13：`AcquiringPaymentInitiationPort`（商城/行业单）发出的建单报文不含 `terminalNo` 键。

**不做**：拆付（J-4）；终端可用性接口（P1-1）、开票打印修补（P1-2）、退撤日结账差（P1-3）另开 TDD；Pocket 改动；NearPay 改动（另一会话）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1 | `BizStoreOrderTerminalPaymentController#create` → `StoreTerminalPaymentService#create` → `StoreTerminalPaymentPort#create`（`AcquiringStoreTerminalPaymentPort`）；表 `ord_terminal_payment` |
| AC2 | `uk_otp_idem` + `request_sha256` |
| AC3 | 子单行锁 + `uk_otp_active`（生成列 `active_key`） |
| AC4 | `StoreTerminalPaymentServiceImpl#create` 前置校验（复用 `StoreOrderSettlementService#paidMinor`）|
| AC5 | `AcquiringStoreTerminalPaymentPort` 错误映射 |
| AC6、AC8 | `OrderPaymentResultServiceImpl#receive` 分流 → `StoreTerminalPaymentService#applyResult` → `StoreOrderSettlementService#attachCollection` |
| AC7 | `applyResult` 锁尝试行 + `attachCollection` 按 `pay_order_no` 去重 |
| AC9 | `StoreTerminalPaymentReconcileJob`（配置 `shop.store-terminal-payment.reconcile.enabled`）|
| AC10 | 分流条件：`outOrderNo` 以 `TPA` 开头 |
| AC11 | 尝试绑定 terminalNo，入账按 payOrderNo→尝试→子单 |
| AC12 | `#cancel` → `StoreTerminalPaymentPort#close`（依赖 NearPay G-4）|
| AC13 | `CreateOrder` `@JsonInclude(NON_NULL)` |

| AC14 | `uk_otp_active`（EXCEPTION 计入占用）|

孤立项：AC12 依赖 NearPay G-4 上线；G-4 未就绪前撤回停在 CLOSING，由补偿任务在 near-pay 单过期后回查确认未付再置 EXPIRED（不本地提前释放，防重复收款）。

## §1 现状与影响面

现状逐条核对见方案 §1.1（基线 f15f4e046）。要点：

- 门店销售单只有「已到账」关联 `ord_payment`（`source=STORE_COLLECT`），没有支付尝试与终端关联。
- `OrderPaymentResultServiceImpl#receive` 对查不到 `ord_order` 的 outOrderNo 回 `IGNORED`（200）——**分流必须先于第一笔终端收款上线**。
- `AcquiringOrderApi.CreateOrder` 无 terminalNo；`AcquiringPaymentInitiationPort` 写死 MALL_ORDER、bizNo=outOrderNo=orderNo。

会被改到的：`AcquiringOrderApi`（加字段）、`OrderPaymentResultServiceImpl`（加分流）、`ErrorCode` + 三语 messages、`05-n_trade.sql`。
明确不受影响：商城/行业单发起与入账、BIZ_COLLECT 回写、现金记账、发票消费者（只是多了一种 ORDER_PAID 来源，事件形状不变）。

## §2 方案与实施计划

### 契约变更

- 端点（权限 `@perm.canBiz('mch:pay:collect')`，门店取 `X-Store-No`）：
  - `POST /biz/store-orders/{storeOrderNo}/terminal-payments`（头 `Idempotency-Key`）
  - `GET /biz/store-orders/{storeOrderNo}/terminal-payments`
  - `GET /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}?refresh=`
  - `POST /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/cancel`
- 库表：交易库新表 `ord_terminal_payment`（DDL 与落点见审查单 §1.1：`retail-ddl/terminal-payment-tables.sql` → `gen-retail-ddl.py` 生成 05；`gen-trade-entities.py` 分组；H2/MySQL 测试 schema；166 增量 `29-trade-terminal-payment.sql`）；交易库不走 Flyway。状态与占用规则见审查单 §5。
- 错误码：`STORE_ORDER_AMOUNT_EXCEEDS_DUE(20031)`、`STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS(20032)`、`STORE_ORDER_TERMINAL_UNAVAILABLE(20033)`，三语文案。其余复用 `NOT_FOUND`、`STORE_ORDER_STATE_INVALID`、`STORE_ORDER_CURRENCY_MISMATCH`、`CONFLICT`、`PAY_CHANNEL_UNAVAILABLE`、`BAD_REQUEST`。
- 对外 JSON：`AcquiringOrderApi.CreateOrder` 加 `terminalNo`（空不发）。
- 配置：`shop.store-terminal-payment.expire-minutes`（默认 10）、`shop.store-terminal-payment.reconcile.enabled`（默认 true，仅 `acquiring.mode=v2` 生效）。2026-12-11 起补偿任务**只看这个开关**，不再受 `shop.job.enabled` 牵连，另有 `.reconcile.limit`（每批，默认 200）、`.reconcile.interval-seconds`（默认 30），见 §2.1。

### 请求 / 响应

```json
// POST 请求（2026-12-11 S-5 起不收 productCode：near-pay 建单不按产品码路由，产品在终端刷卡时定；多送的字段被忽略）
{ "terminalNo": "T…", "amountMinor": 10000, "currency": "TWD", "method": "WALLET_QR" }  // method 2026-12-13 §2.2 起，可省 = CARD
// 响应（四个端点的单个尝试同形）
{ "attemptNo": "TPA…", "storeOrderNo": "OS…", "payOrderNo": "PYO…", "terminalNo": "T…",
  "amountMinor": 10000, "currency": "TWD", "status": "PENDING", "expireAt": "…", "failCode": null, "replayed": false,
  // 2026-12-11 S-6 起：
  "card": { "brand": "VISA", "last4": "3294", "entryMode": "CONTACTLESS" }, "authCode": "930412",
  "paidAt": "…", "refundedMinor": 0,
  // 2026-12-13 §2.2 起：建尝试时的方式；实际付款方式（付款成功后才有：CARD / APPLE_PAY / GOOGLE_PAY / CARD_WEB）。
  // card 只在 paymentMethod=CARD 时给
  "method": "CARD", "paymentMethod": "CARD",
  // 2026-12-14 AS-A3 起：发起人员工号（mch_account_no，§6.6；即 near-pay 支付单 operator），旧行可能为 null
  "operatorNo": "MA…" }
```

错误按本仓库约定一律 HTTP 200 + 信封 `code`：`NOT_FOUND`(10404) / `STORE_ORDER_STATE_INVALID`(20024，已付、已取消、撤回时已付) / `STORE_ORDER_CURRENCY_MISMATCH`(20030) / `STORE_ORDER_AMOUNT_EXCEEDS_DUE`(20031) / `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`(20032) / `STORE_ORDER_TERMINAL_UNAVAILABLE`(20033) / `CONFLICT`(10409，同键不同内容) / `PAY_CHANNEL_UNAVAILABLE`(70045) / `PAY_OPERATOR_REQUIRED`(70136，建单时找不到发起人的在职员工号，不建单不占位；2026-12-14 AS-A3) / `BAD_REQUEST`(10400，入参与请求头)。没有 `ORDER_ALREADY_PAID`、`IDEMPOTENCY_CONFLICT` 这类码（方案稿旧名）。

`amountMinor` 不传 = 剩余应收；传了必须等于剩余应收（J-4）。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/pay/pay-api/.../client/AcquiringOrderApi.java` | `CreateOrder` 加 `terminalNo` + 8 参便捷构造器；`@JsonInclude(NON_NULL)` |
| 新增 | `backend/shop-base/.../spi/settle/StoreTerminalPaymentPort.java` | `create / query / close` |
| 新增 | `backend/shop-gateway/.../payclient/port/AcquiringStoreTerminalPaymentPort.java` | v2 实现；bizType=MALL_ORDER；不调 `/start` |
| 新增（生成） | `backend/shop-store-mybatis/.../store/entity/OrdTerminalPayment.java`、`PaymentMappers.TerminalPaymentMapper` | MyBatis-Plus；`StoreMapperScanConfig` 在交易组未开时单独装配 |
| 新增 | `backend/shop-core/.../trade/service/StoreTerminalPaymentService.java` + `impl/...Impl.java` | 发起、读、撤回、`applyResult`；交易库事务 |
| 新增 | `backend/shop-core/.../trade/api/biz/BizStoreOrderTerminalPaymentController.java` | 四个端点 |
| 修改 | `backend/shop-gateway/.../paybridge/impl/OrderPaymentResultServiceImpl.java` | `TPA` 前缀分流到 `applyResult`（在查 `ord_order` 之前） |
| 新增 | `backend/shop-gateway/.../paybridge/StoreTerminalPaymentReconcileJob.java` | 补偿（每分钟第 30 秒） |
| 新增 | `backend/shop-base/.../spi/trade/StoreTerminalPaymentResultPort.java` + `shop-core/.../trade/port/StoreTerminalPaymentResultPortImpl.java` | 网关进交易域只走 spi |
| 修改 | `StoreOrderServiceImpl#cancel`、`ShopStoreMemberRoutes` | 有占用尝试时取消销售单回 20032；四个端点登记门店成员路由 |
| 修改 | `backend/shop-base/.../common/ErrorCode.java` + 三语 `messages*.properties` | 3 个码 |
| 新增/重新生成 | `docs/technical/design/schema/retail-ddl/terminal-payment-tables.sql`、`scripts/gen-retail-ddl.py`、`05-n_trade.sql`、`backend/scripts/gen-trade-entities.py`、H2 `schema-test*.sql` + `schema-mysql-test.sql`、`deploy/ume/v2-166-release/29-trade-terminal-payment.sql` | 用户批准审查单后 |

### 实施顺序

1. **P0-3（不依赖 DDL，先做）**：`CreateOrder.terminalNo`、`StoreTerminalPaymentPort` + v2 实现、契约测试（AC13 + 报文断言）。
2. 审查单独立审查 → 用户批准 → DDL 进设计库与测试库。
3. P0-2：实体、服务、控制器、错误码（AC1–AC5、AC11、AC12）。
4. P0-6：结果分流、`applyResult`、补偿任务（AC6–AC10）。
5. 本机端到端（依赖 NearPay G-1 在本机可跑）。

### §2.1 一期后续（2026-12-11，P3 刷卡任务书 S-3～S-8，分支 `claude/p3-terminal-followups-0e4e4a`）

| 项 | 改动 | 契约面 |
|---|---|---|
| S-3 补偿任务 | `StoreTerminalPaymentReconcileJob` 自带单线程定时器（应用就绪后起），每轮进 ShedLock 同名锁 `store-terminal-payment-recon`；只认 `reconcile.enabled`。扫描改为 `status IN 未决 AND created_at < 截止 AND updated_at < 截止 ORDER BY updated_at,id`，走既有 `idx_otp_reconcile(status, created_at)`，不加索引 | 配置 2 项 |
| S-4 撤回 | near-pay 拒绝关单（业务码）→ 退回撤回前状态并原样报错；不可达 → 留 CLOSING 等补偿；near-pay 查无此单且本地无 payOrderNo、已过建单宽限（2 分钟）→ CANCELLED `NOT_CREATED`；CLOSING 回查仍开着 → 补偿任务重发关单 | 无 |
| S-5 productCode | 请求体与 `CreateCmd` 去掉；旧客户端多送被忽略 | 请求体少一字段 |
| S-6 卡资料 | `ord_terminal_payment` 加 `auth_code`、`card_source`（QUERY/EVENT）、`paid_at`、`refunded_minor`（审查单 2026-12-11）；入账时回查优先、推送补缺（用了推送值则 `card_source=EVENT`）；末四码须四位数字，不存 BIN；收款口径显示「VISA **** 3294」；`AttemptView` 加 `card`、`authCode`、`paidAt`、`refundedMinor` | 库表 4 列、响应 4 字段 |
| S-8 关单 / 退款事件 | 同一结果入口按 `eventType` 分流：`PAYMENT_CLOSED` 回查确认后与补偿同一结果；`REFUND_SUCCEEDED` 先校验（尝试已收款、payOrderNo、币种、金额、推送累计 ≤ 实收）、再以回查为准（`PARTIALLY_REFUNDED`/`REFUNDED` 且已退累计不落后），按 `refundNo` 幂等，记负数 `ord_payment`（`purpose=REFUND`，不带 `order_no`/`pay_order_no`，`corrects_record_no` 指回原收款行），累加 `refunded_minor`，发 `SUB_ORDER_REFUNDED`；退完时子单 → `REFUNDED`。尝试仍是 `SUCCEEDED`，退款看 `refundedMinor` | 新事件 `SUB_ORDER_REFUNDED` |

### §2.2 钱包扫码付（2026-12-13，06 号契约 §7 定稿 v1，分支 `claude/wallet-qr`）

| 项 | 改动 | 契约面 |
|---|---|---|
| W-1 库表 | `ord_terminal_payment` 加 `payment_method varchar(16)`（可空，`pay_channel` 之后）；`product_code` 改注释为收款方式。[审查单](./审查单-交易库-ord_terminal_payment-付款方式-2026-12-13.md)，.61 脚本 34（🔒 用户批准后执行，须先于本包） | 库表 1 列 |
| W-2 建单收 `method` | 请求体加 `method`（`CARD` 缺省 / `WALLET_QR`，其余回 10400）；落 `product_code`（刷卡写空）；请求摘要末段（原 productCode，S-5 起恒空）放 `WALLET_QR`，所以同 key 换方式回 CONFLICT、旧尝试重放不变；`StoreTerminalPaymentPort.Create` 带 `method`；`AttemptView.method`。占用规则不变：撤回停在 CLOSING 时建钱包单回 20032 | 请求 1 字段、响应 1 字段 |
| W-2 收单端口 | 06 号契约 §7.9：`CreateOrder` 加可空 `terminalMethod`（`CARD`/`WALLET_QR`，空 = CARD，只与 `terminalNo` 同用）。刷卡不带（请求与之前逐字相同），钱包带 `WALLET_QR`。门店没开通 near-pay 回 70045，服务原样转 70045；同一 outOrderNo 换方式 near-pay 回 70084——本端尝试号一单一号、方式随尝试固定，重发只在 UNKNOWN 时用同一方式，不会触发。`OrderView` 另加 `terminalMethod`（只收，不用：本端以 `product_code` 为准） | `AcquiringOrderApi` 2 字段 |
| W-3 `paymentMethod` | near-pay 查单 `OrderView.paymentMethod` 与 `PAYMENT_SUCCEEDED` 事件的同名字段（回查优先、推送补缺）入账时写 `payment_method`，只收 `CARD`/`APPLE_PAY`/`GOOGLE_PAY`/`CARD_WEB`；`AttemptView.paymentMethod`；`card` 只在 `CARD` 时给。历史行（已付、`product_code` 空、`payment_method` 空）视图回 `CARD` | 响应 1 字段 |
| W-4 退款 | 不改代码；补钱包单 `needCard=false` 预建到成功的测试 | 无 |
| W-5 合入 main（2026-12-14） | 钱包没有新端点：建单仍是 `POST /biz/store-orders/{storeOrderNo}/terminal-payments`（D4 `POST /biz/store-order/terminal-payment/create`），门店准入已登记；AS-A3 的 `operatorNo` 与 70136 对钱包单同样生效。.61 增量脚本由 34 改为 `36-trade-terminal-payment-method.sql`（34 号已被 `34-trade-order-replaces.sql` 占用） | `StoreOrderMysqlTest.walletChargeCarriesTheOperatorAndIsRefusedWithoutAnActiveStaffNo`、`StoreScopedDailyRoutesFlowTest` 钱包建单新旧路径 |

**退款后的发票**（作废 / 折让）本期未接：`SUB_ORDER_REFUNDED` 是待办记录，发票侧消费另开任务。

**上线顺序**：.61 跑 `30-trade-terminal-payment-card-refund.sql` → .81 换含 S-6/S-8 的包，同次重启给 MQ 加绑 `MALL.PAYMENT_CLOSED`、`MALL.REFUND_SUCCEEDED`（NearPay 以 `mandatory` 发布，未绑定会退回重试）→ 才让 NearPay 推新事件。旧包收到 `PAYMENT_CLOSED` / `REFUND_SUCCEEDED` 会按成功事件校验回 400，near-pay 会一直重推。

### §2.2 刷卡方案对照 review 修复（2026-12-13，分支 `claude/p3-card-review-fixes`，清单：Pocket `20-P3刷卡方案-代码对照review-2026-12-13.md`）

| 项 | 改动 | 契约面 |
|---|---|---|
| A4 退款回查入账 | 终端退款申请（S-7）刷新或补偿回查到 near-pay 退款单 SUCCEEDED 时，按原收款尝试调 `StoreTerminalPaymentService.refunded`（与 `REFUND_SUCCEEDED` 推送同一事务体：子单行锁、按 `refundNo` 去重、累加 `refunded_minor`、`recordTerminalRefund`、退完子单 REFUNDED、发 `SUB_ORDER_REFUNDED` → 发票处理）。入了账或已入过才置 SUCCEEDED；原支付单回查未跟上记 `fail_code=BOOK_PENDING`、金额对不上记 `BOOK_EXCEPTION`，行仍占可退额、补偿不按过期收尾，下一轮再试。`refunded` 先按退款单号认重复，再核金额：推送与回查谁后到都回 DUPLICATE。事件开关关着也能入账 | 无（`fail_code` 多两个值） |
| B4 兜底时限 | 预建结果不明、事后查到 PREPARED/PROCESSING 的行写 `expire_at = created_at + 30 分钟`；补偿对 `expire_at` 为空的存量行按同一兜底判断。near-pay 查询应答只有单号与状态，没有 `expireAt/kind/needCard` 可写 | 无 |
| B7 列印事实读回 | `biz_print_fact.snapshot` 在交易库是 JSON 列，MySQL 读回格式会变；两处 `snapshot()` 读回先按同一口径规范化（键排序、紧凑），hash 才对得上。shop-core 只依赖 print-api，拿不到 `PrintJsonCodec`，新增 `PrintSnapshotJson` 同口径实现，测试里与 `PrintJsonCodec.freeze` 交叉核对 | 无 |
| 小票 tradeNo | `OfflinePaymentMapper.collections` 选上 `p.pay_order_no`，收银小票刷卡行的 `tradeNo` 有值 | 无 |
| 店长授权单 | 核销挪进原收款行锁内：先看同 key 是否已有行（并发首发的后到者回重放、不核销），再复核可退额，通过后才核销 | 无 |
| operatorNo | 找不到在职员工号时不再拿会话主体号顶替：收款留空；退款申请回 `PAY_REFUND_OPERATOR_REQUIRED`（70087，已登记），读不受影响 | 新增一种失败 |
| AS-A3 操作人（2026-12-14） | 收款尝试视图（建单、列表、单笔、撤回，新旧路径同形）加 `operatorNo`，取 `ord_terminal_payment.operator_no`；建单找不到在职员工号回 `PAY_OPERATOR_REQUIRED`（70136，新增），不再留空建单。near-pay 送渠道前核对 `X-Staff-No` 等于支付单 operator（Pocket `25-P3终端员工身份-加固方案` §3.1） | 应答加字段；新增一种失败 |

**B5 退回异常收款（2026-12-14 实现；用户「按方案做」）**

现状（修正 12-13 方案的一处判断）：EXCEPTION 的尝试钱已扣、子单被占着，`requirePaid` 只认 SUCCEEDED，没有处置入口。
其中 **OVERPAID / LATE_PAYMENT 已挂进订单**（`attachCollection` 写了 `ord_payment` 原收款行，只是子单不收款了）；
STORE / CURRENCY / BIZ_NO / AMOUNT / PAY_ORDER / TERMINAL_MISMATCH 与 ATTACH_REJECTED **没挂**。
不能直接放开现有退款：`recordTerminalRefund` 会按销售退款处理（可能置子单 REFUNDED、发 `SUB_ORDER_REFUNDED` 去作废 / 折让发票），而这笔不是本单的销售收入。

| 面 | 实现 |
|---|---|
| 端点 | `POST /biz/store-orders/{storeOrderNo}/terminal-payments/{attemptNo}/return`，头 `Idempotency-Key` 必填，体 `{reason?, grantNo?}`（**不收金额**，固定实收全额）。应答与之后的查询同退款申请（`RefundView`，`GET .../terminal-refunds/{refundAttemptNo}`）。权限与授权单同 S-7：有 `mch:pay:refund` 直接放行，否则凭 `mch:pay:refund` 的店长授权单，原收款行锁下、可退额复核通过后才核销 |
| 前置 | 只认本单 `status=EXCEPTION`、`paid_minor>0`、有支付单号的尝试；否则 70085 `PAY_ORDER_STATE`（带当前状态）；不是本单的尝试 10404 `NOT_FOUND`；已有一笔在退 70086 `PAY_REFUND_EXCEEDS`；申请人无员工号 70087 `PAY_REFUND_OPERATOR_REQUIRED`；同 key 不同请求 10409 `CONFLICT`。普通退款仍只认 SUCCEEDED |
| 库表 | **无 DDL**：复用 `ord_terminal_refund`，`kind_requested='RETURN'`（列宽 8 够），向 near-pay 按 `AUTO` 预建；收款尝试新终态 `RETURNED`（`status` 列宽 12 够），不在 `active_key` 生成列的占用集合里，置上即释放子单。两列的 COMMENT 取值说明待下次交易库 DDL 审查时一并补 |
| 入账分流 | `StoreTerminalPaymentService.refunded` 见到尝试是 EXCEPTION / RETURNED 转 `returned()`：只认整笔（本笔 = 累计 = 实收，否则 EXCEPTION 不处置、留人工），回查原单须 `REFUNDED` 且已退累计 ≥ 实收，否则 PENDING。子单、尝试两把锁下置 `RETURNED`、`refunded_minor = 实收`，`fail_code` 保留原异常原因。已挂进订单的那笔记一行负数流水抵掉（`recordTerminalReturn`：`purpose=REFUND`、`note=RETURN`、指回原收款行），**不改子单状态、不发 `SUB_ORDER_REFUNDED`**；没挂的不碰流水。推送与回查（A4）同一路径，谁后到都 DUPLICATE。RETURNED 后再到的收款推送回 DUPLICATE、不挂单 |
| 订单详情 | 退款行 `kind` 多一个值 `RETURN`，`invoiceAction` 恒为 `NONE` |
| 运营端 | `GET /ops/terminal-payments?status=EXCEPTION|RETURNED&limit=1..200`（默认 EXCEPTION、50），`pay:order:view`，只读：主体、门店、单号、支付单号、终端、实收、异常原因、卡组织与末四位、最近一次退回申请号与状态。运营端页面未做，已登记 `ops-web/known-orphan-endpoints.txt` |
| 人工退款 | NearPay 运营端人工整笔退款时，`REFUND_SUCCEEDED` 推送同样走 `returned()` 置 RETURNED；部分退款不处置 |

**要另两端配合**（契约面，已回报转达）：
- **Pocket**：收款尝试 `status` 多一个终态 `RETURNED`（已退回，子单已释放，可重新收款）；EXCEPTION 的尝试上加「退回顾客」入口，调上面的端点（无金额输入；没权限时走店长授权单），之后与退款同一套：按 `refundNo/needCard` 在终端执行、`GET .../terminal-refunds/{refundAttemptNo}?refresh=true` 跟状态。订单详情退款行 `kind=RETURN` 显示为「退回异常收款」、不显示发票处理。错误码均为既有，无新增：70006 无权限、70103 授权单无效、70085 尝试不是待退回、70086 已有一笔在退、70087 无员工号、70092 终端当日退款额度、10404 / 10409。
- **NearPay**：无新接口。退回就是对原支付单的一次普通预建退款（outRefundNo = TRA 尝试号，kind AUTO），走同一套 06 号契约 §6.11 与终端当日退款额度；退完须推 `REFUND_SUCCEEDED`（或查询可见 `REFUNDED`）。

**Pocket 对接确认（2026-12-14）**
- `GET /biz/payment/orders` 每行的 `refundedMinor`、`bizRef{kind,no}`，以及详情 `GET /biz/payment/orders/{payOrderNo}` 的 `amounts{paidMinor,refundedMinor,refundableMinor}`：ai-shop 原样转发 near-pay（`MerchantPaymentQueryService` 的 record 已声明这些字段，不会丢）。终端刷卡单在 near-pay 是 `bizType=MALL_ORDER`、`bizNo=子单号`，所以 `bizRef = {MALL_ORDER, OS…}`；`refundableMinor` = 实收 − 已退 − 预占。ai-shop 不需改。
- 异常收款在 near-pay 是一张普通的已付支付单：会出现在 `/biz/payment/orders`，`refundableMinor` = 实收。near-pay 不知道 ai-shop 的 EXCEPTION。要在 Pocket 里认出它，按 `bizRef.no`（OS…）读 `/biz/order/{OS}/full` 取主单号（`order.payOrderNo`，OD…，任何子单状态都返回），再读 `GET /biz/store-orders/{OD}/terminal-payments`，按 `payOrderNo` 对上那笔尝试：`status=EXCEPTION` 走退回，`RETURNED` 已退回。**不能**沿用一般退款「子单已付且金额相等」的条件：AMOUNT / TERMINAL 等核对不过的子单仍是待付款，LATE_PAYMENT 的子单已取消，金额也可能不等。
- 异常原因码共 9 个（`StoreTerminalPaymentService.EXCEPTION_REASONS`）：没挂进订单的 STORE_MISMATCH、CURRENCY_MISMATCH、BIZ_NO_MISMATCH、AMOUNT_MISMATCH、PAY_ORDER_MISMATCH、TERMINAL_MISMATCH、ATTACH_REJECTED；已挂进订单的 OVERPAID、LATE_PAYMENT。RETURNED 后保留原因码。端上不认识的码按「核对不过」兜底。

### §2.3 合并前完整方案（22 号，2026-12-14，分支 `claude/merge-card-auth-1214`，基线 `origin/main` 2a98c4a33）

依据：Pocket `04-执行计划/22-刷卡与权限-合并前完整方案-2026-12-14.md`（下称 22 号）§7.1 ai-shop 列。

**合入 review 修复（§7.1 第 2 步）**
- 与 main 的 b9ab1ec2a（终端退款同步子单 `refunded_minor` / `refund_progress`）冲突在 `recordTerminalRefund`：保留 `insertRefundRow`，投影改为**按子单下全部退款流水累计**（门店销售允许现金 + 多笔刷卡拆单付款，推送里的累计只是单笔收款的），「退完」= 累计已退 ≥ 子单实收（扣掉已退回的异常收款）；`SUB_ORDER_REFUNDED.full` 同口径。投影更新不到只告警、不抛（抛了会回滚已记的退款流水、回 503、near-pay 无限重推）。
- 完整详情（`StoreSaleDetail`，main 的 2c88ad0ad）：挂上的异常收款显示 `PAYMENT_EXCEPTION`「異常收款」，退回的负数行显示 `EXCEPTION_RETURNED`「退回異常收款」；没挂进流水的异常收款也从 `ord_terminal_payment` 列出（退回后再列一笔退回）。

**D2 保留原单另开新单（22 号 §4.3 第 8–9 条）**
- `POST /biz/store-orders` 请求体加可选 `replacesStoreOrderNo`（2026-12-15 起；之前叫 `replacesOrderNo`。原门店订单号 OS，`[A-Z0-9]{2,32}`）；原单须是本店门店销售单，否则 10404。记在新单 `ord_order.replaces_order_no`（新列，审查单 `审查单-交易库-ord_order-replaces_order_no-2026-12-14.md`，**待独立审查与用户批准**，.61 执行脚本 `deploy/ume/v2-166-release/34-trade-order-replaces.sql`）。
- 原单的终端收款之后才付成功、且本店有一张**未取消 / 未关闭**的新单声明替代了它：尝试置 `EXCEPTION`，原因码新增 **`DUPLICATE_AFTER_REORDER`**（`EXCEPTION_REASONS` 变 10 个），不挂原单、原单保持待付款（第 9 条），进 `GET /ops/terminal-payments` 异常列表，可走 B5 退回；也可由店员退新单。新单已取消的，原单照常入账。

**D8 权限小缺口（22 号 §6）**
- 储值金退款 `POST /biz/stored-value/consumptions/order/{orderNo}/refund` 请求体加可选 `grantNo`：有 `mch:pay:refund` 直接放行，没有时凭对应该权限的店长授权单（门店、权限码、申请人要对得上；按 `SVR:<orderNo>` 核销）。授权单核销改为「同一业务号重试仍放行」，别的业务号仍回 `USED`。缺权限且没带授权单回 70006；没有员工号回 70087。
- `biz:report:export` 移出「App 没有入口」，自订角色可勾选（`BizPerms.selectableCodes`）。

**D1 统一号码工具（22 号 §2.2–2.5、2.8 第 3 步；本轮只切 TPA、TRA、MGA、OD、OS）**
- 格式「前缀 + yyMMdd（业务时区，`shop.numbering.business-zone`）+ 6 位」，6 位按前缀全局计数（`sys_sequence` 键 `doc:<前缀>`，不含日期、不分日期行），满 999999 回到 000001。旧号原样保留；`DocumentNumberFormatter.isValid / dateOf` 新旧两种都认（新号 14/15 位，旧号 ≥16 位，不会撞）。
- 前缀注册表 `backend/shop-base/src/main/resources/numbering/prefix-registry.tsv`（§2.5 初稿，74 个前缀，三端共用）：`format` = SEQ6（新格式，本工具发号）/ LEGACY（单据号服务旧格式，待迁）/ PLANNED（只登记）；`step` 号段步长；`offline` = Y 开放离线号段。`DocumentType` 的前缀必须登记（启动校验）；CI：`scripts/check-number-prefixes.py`（pre-push）与 `NumberPrefixRegistryTest`，前缀重复即失败。
- 状态口径（2026-12-14 与 NearPay 定）：SEQ6 已由统一工具发号，本系统用工具发号的前缀（`PrefixSequences.ISSUED`：OD OS TPA TRA MGA L SH DE CM EX）启动时须为 SEQ6，否则启动失败；LEGACY 仍按旧格式或随机号发号，前缀已占用；PLANNED 只占前缀；RESERVED 外部或历史号，保留不再分配。NearPay PO/RQ/RF/RFV 为 SEQ6，会员号用 PMB。只支持单租户：加第二个租户前须先在号码里加租户段。
- 已知同名，待 BizKey 迁移时处理（22 号 §2.3 下一批：BizKey 底层换成统一工具，所有前缀进注册表，撞名的一起改名）：注册表里的 PO、CA、PA、PM（NearPay）与 SH、CM（Pocket 离线）在 BizKey 里另有含义（PAYOUT、COMMUNITY_APPLY、PROMO_APPLY、PAY_MERCHANT、SHIPMENT、CAMPAIGN）。BizKey 号是「前缀 + yyMMdd + 10 位 base32」，长度不同、不会重号，但同一前缀代表两种东西。0.1.1 按现状发布；为不改动已核对的 tsv 哈希，这条记在这里而不在注册表文件里。
- 统一工具 `SequenceNumbers`（shop-base SPI）/ `PrefixSequences`（shop-store-mybatis）：号段在独立短事务里领、内存缓存；领段时给 `cnt:<前缀>:<yyMMdd>` 加同样的数作「前缀 + 当天」出号量统计，超过 80 万告警（按领段计，略多于实际）；撞唯一键（回绕后）取下一个号，最多 3 次，仍撞就报错。
- OD、OS 经单据号服务（`SegmentDocumentNumberGenerator` 对 SEQ6 类型委托统一工具，撞号按登记表判）；TPA、TRA、MGA 改由统一工具发号（按各自表的唯一键判撞号）。其余 DocumentType 仍旧格式；BizKey 底层替换与其它前缀本轮不做。
- 离线号段 `POST /biz/number/segment/allocate` `{prefix, size(1..1000)}` → `{prefix, start, end}`（6 位序号闭区间）：只给注册表 offline=Y 的 L、SH、DE、CM、EX，其它回 10400；与在线出号同一计数器；号段不跨回绕点（可能少于 size）。登录到门店即可（`@perm.merchantAccount()` + 会话门店）。

**D4 第一批：接口路径不放编号、一律 POST（22 号 §3）**
- 新路径登记在网关别名表 `biz-noid-aliases.tsv` 末段，由 `NoIdPathAliasFilter` 在安全链之前改写到现有端点：`POST /biz/store-order/get`、`/invoice-data/update`、`/terminal-payment/list|create|get|cancel|return`、`/terminal-refund/create|get`，`POST /biz/order/full`，`POST /biz/payment/order/get|query`（`/biz/store-order/cancel` 早已在表里）。别名表加第 4 列「现有端点的方法」：POST 改写到 GET 时，body 里删掉编号后剩下的顶层字段变成查询参数（`refresh`），应答加 `Cache-Control: no-store`。
- 准入、权限码、`@PreAuthorize`、业务方法看到的仍是现有端点，新旧两条路径行为逐字一致；所以门店准入路由表（`ShopStoreMemberRoutes`）与网关资源索引不用重登。旧路径保留为弃用别名。
- `BizAccessDecider` 取资源号时，路径变量和查询参数都没有，再取请求体顶层同名字段：过滤器解析过一次 body，放在请求属性 `NoIdPathAliasFilter.BODY_FIELDS`，判定时不再读 body。
- CI：`scripts/check-no-id-paths.py`（pre-push）；规范 09-API设计 §0.6 改为「一律 POST」。
- 与 22 号 §3.4 的差异：方向仍是「新路径 → 现有处理器」（22 号写的是旧路径改写到新处理器）；旧路径命中计数未做。第二批起再翻转方向、补计数。


## §5 对账三 · 实现 → 需求（测试）

（实现后填写；测试在本机 MySQL：`SHOP_TEST_DB=mysql`，涉及支付加 `-Dcheckout.test.native=true`）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC13 | `AcquiringStoreTerminalPaymentPortTest#legacy_create_omits_terminal_no` | ✅ 2026-12-10 |
| AC1（端口部分） | `AcquiringStoreTerminalPaymentPortTest#create_sends_terminal_and_attempt_no`、`#query_maps_paid_order_with_channel_trade_no`、`#query_not_found_is_empty` | ✅ 2026-12-10 |
| AC5（端口部分） | `AcquiringStoreTerminalPaymentPortTest#terminal_rejection_is_returned_as_code`、`#non_whole_dollar_twd_is_rejected_without_calling_pay` | ✅ 2026-12-10 |
| AC1–AC3（服务） | `StoreOrderMysqlTest#terminalChargeCreatesOnePendingAttemptForTheRemainderAndReplaysByKey` | ✅ 2026-12-10 |
| AC4 | `StoreOrderMysqlTest#terminalChargeAmountMustEqualTheRemainderAndPartialCashCounts`（TWD 非整元在端口测试） | ✅ 2026-12-10 |
| AC5、AC9（建单超时→UNKNOWN→同号重建） | `StoreOrderMysqlTest#terminalRejectFailsAndReleasesWhileTimeoutStaysUnknownUntilQueried` | ✅ 2026-12-10 |
| AC6、AC7、AC11 | `StoreOrderMysqlTest#terminalPaidResultSettlesTheOrderOnceThroughTheCollectionPath` | ✅ 2026-12-10 |
| AC8、AC14 | `StoreOrderMysqlTest#terminalPaidButMismatchedOrLateIsAnExceptionThatKeepsTheSubOrderBlocked` | ✅ 2026-12-10 |
| AC9（补偿） | `StoreOrderMysqlTest#terminalReconcileExpiresClosedAttemptsAndLeavesFreshOnes` | ✅ 2026-12-10 |
| AC12 | `StoreOrderMysqlTest#terminalCancelClosesFirstAndOnlyThenFreesTheSubOrder`；端口 `AcquiringStoreTerminalPaymentPortTest#close_returns_closed_order_and_unknown_as_empty` | ✅ 2026-12-10 |
| B5（未挂单的整笔退回、释放子单、不写流水、运营列表） | `StoreOrderMysqlTest#terminalExceptionIsReturnedInFullWithoutTouchingTheOrderAndReleasesTheSubOrder` | ✅ 2026-12-14 |
| B5（已挂单 LATE_PAYMENT 抵销流水、授权单、回查入账） | `StoreOrderMysqlTest#terminalLatePaymentReturnedByQueryOffsetsTheCollectionWithoutARefundEvent` | ✅ 2026-12-14 |
| B5（端点入参与错误码） | `BizStoreOrderTerminalRefundControllerTest#returnTakesNoAmountAndCarriesTheSameScope` | ✅ 2026-12-14 |
| AC10、推送分流 | `OrderPaymentResultServiceTest`（7 项，含 `terminalAttemptIsRoutedBeforeTheOrderLookup`） | ✅ 2026-12-10 |
| 路由准入 | `StoreScopedDailyRoutesFlowTest#storeOrderRoutesPassAdmission`（30 项） | ✅ 2026-12-10 |

| S-3 | `StoreTerminalPaymentReconcileJobTest`（开关、锁）；`StoreOrderMysqlTest#terminalReconcileSettlesPaidPendingFinishesClosingAndHonoursTheBatchLimit`（含 EXPLAIN 走 `idx_otp_reconcile`） | ✅ 2026-12-11 |
| S-4 | `StoreOrderMysqlTest#terminalCancelOfAnAttemptNearPayNeverGotIsReleasedAfterTheCreateGrace`、`#terminalCancelRejectedByNearPayGoesBackInsteadOfStickingInClosing`、`#terminalCancelThatTurnsOutPaidSettlesEvenFromClosing`；端口 2 项 | ✅ 2026-12-11 |
| S-6 | `StoreOrderMysqlTest#terminalCardFactsComeFromTheQueryAndOnlyFallBackToThePushMarkedAsEvent`；`OrderPaymentResultServiceTest#terminalCardFactsFromTheContractPayloadAreHandedOver`；端口 `#query_carries_card_facts…` | ✅ 2026-12-11 |
| S-7 端点 | `BizStoreOrderTerminalPaymentControllerTest`（Idempotency-Key 必填/空白/超长、入参、各业务码 → 信封、权限码）；`BizEndpointPermTest` 登记三条路径 | ✅ 2026-12-11 |
| S-7 开票链 | `StoreOrderMysqlTest#terminalCardPaidOrderIsInvoicedOnPaidThroughTheRealOrderPaidEvent` | ✅ 2026-12-11 |
| AC11 双终端 | `StoreOrderMysqlTest#twoTerminalsChargingTheSameAmountNeverCrossPost` | ✅ 2026-12-11 |
| S-8 | `StoreOrderMysqlTest#terminalClosedEventReleasesOnlyAfterTheQueryConfirmsAndIsIdempotent`、`#terminalRefundEventsAreConfirmedByQueryIdempotentAndCloseTheSubOrderWhenFull`；`OrderPaymentResultServiceTest` 两项（契约 §3.2 载荷分流与 400） | ✅ 2026-12-11 |

| §2.2 A4 | `StoreOrderMysqlTest#terminalRefundSucceededByQueryIsBookedOnceWhetherTheQueryOrThePushComesFirst`（开关关着回查入账、可退额减少；推送后到 DUPLICATE；推送先到、补偿回查只改行；退完子单 REFUNDED，流水各一行） | ✅ 2026-12-13 |
| §2.2 B4 | `StoreOrderMysqlTest#terminalRefundFoundPreparedAfterUnknownGetsAFallbackDeadlineAndExpires` | ✅ 2026-12-13 |
| §2.2 B7 | `PrintSnapshotJsonMysqlTest`（真 MySQL JSON 列读回，与 `PrintJsonCodec` 交叉核对） | ✅ 2026-12-13 |
| §2.2 tradeNo、授权单、operatorNo | `StoreOrderMysqlTest#terminalCardFactsComeFromTheQueryAndOnlyFallBackToThePushMarkedAsEvent`（加 payOrderNo 断言）、`#terminalRefundWithoutThePermissionNeedsASingleUseManagerGrant`、两个终端控制器测试 | ✅ 2026-12-13 |

## §6 对账二 · 设计 → 实现

与 §2 一致，偏差如下：

1. **`05-n_trade.sql` 手工插入**：`gen-retail-ddl.py` 已加来源，但本机缺 ai-shop-slim 基础 DDL 跑不了；表按生成位置（`ord_payment` 之后）逐字插入，美业测试库 `V1__trade_design.sql` 同步。有基础 DDL 的机器重跑生成器应零差异。
2. **测试叠加层生成器**：`gen-trade-design-test-overlay.py` 增加 `ord_terminal_payment`（去掉 `STORED` 与反引号、保留唯一键），`schema-test-extra.sql` / `schema-mysql-test.sql` 由它生成。
3. **取消销售单的守卫**：§2 未列，补上 —— 有占用尝试（含 EXCEPTION）时 `POST /biz/store-orders/{no}/cancel` 回 `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`（20032）。Pocket 取消按钮须认这个码。
4. **端口加 `close` 与按尝试号查单**：依赖 NearPay G-4 `/internal/pay/v2/payments/close`（本机分支 `claude/p3-terminal-order`，未合未部署）。NearPay 未上线前撤回会停在 CLOSING 占住子单，待单过期由补偿任务回查释放。
5. **时间口径**：尝试表的时间与 `AuditMetaObjectHandler` 同用 JVM 时区（生产 `-Duser.timezone=UTC`），状态迁移显式写 `updated_at`，补偿任务按它判宽限期。
6. **服务测试并入 `StoreOrderMysqlTest`**：复用其 MySQL 夹具（真实挂单、outbox）；尝试表按设计 DDL 在随机库里建。本机需模板库 `store_order_template`（从 `SHOP_TEST_DB=mysql` 留下的 `shopt_*` 复制 15 张表）。
7. **一期后续（§2.1）**：退款流水不带 `order_no`，所以既有 `PaymentPortImpl`/冲正查询看不到它，也不与线下冲正混用；`refund_no` 列只放 ≤32 的退款号，全长放 `request_key`。补偿任务原依赖作业引擎，.81 不开 `shop.job.enabled` 时从未运行，故改为自带定时器（换包后 .81 会开始跑补偿，按开关可关）。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-10 | 方案经用户确认（「按建议执行」）；开始 P0-3；审查单待审 |
| 2026-12-10 | P0-3 完成：`AcquiringStoreTerminalPaymentPortTest` 6 项 + 既有 `AcquiringPaymentInitiationPortTest` 5 项、`AcquiringPaymentPortTest` 4 项通过（15/15）；`ArchitectureTest` 29 项仅 `svcModulesMustNotDependOnEachOther` 红，为既有 marketing→promotion 依赖，与本改动无关。审查单经独立审查修改，待用户批准 |
| 2026-12-10 | 用户批准审查单（「批准新表，繼續做」）。P0-2 / P0-6 完成：服务、四个端点、结果分流、补偿任务；MySQL 上 `StoreOrderMysqlTest` 35、`StoreScopedDailyRoutesFlowTest` 30、`OrderPaymentResultServiceTest` 7、终端端口 8、`BackendI18nParityTest` 通过；`ArchitectureTest` 仍只有既有 marketing→promotion 一条红。未做：本机端到端（等 NearPay G-1/G-4 合入）、.61 建表（另批） |
| 2026-12-11 | 上线验收环境：near-pay main `0db8deed` 部署 166:18083；.61 `n_trade_full` 建 `ord_terminal_payment`；ai-shop `12dbfea42`（以 .81 在跑的底 + P3 两提交）部署 .81。.81 未开定时任务，补偿任务不跑。记录见 `deploy/ume/v2-166-release/README.md` |
| 2026-12-11 | 一期后续 S-3～S-8 完成（§2.1），本地提交未推送、未部署；交易库 4 列审查单待用户批准，.61 脚本 30 未执行 |
