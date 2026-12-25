# TDD-扫码付款与退款统一（开发计划）

状态：**已确认**（2026-12-16 用户确认 AC 并开工 M1；D3 已定稿为 [ADR-070](./ADR/ADR-070-终端只管密钥与安全校验渠道归门店.md)；D1 已定稿为 [ADR-071](./ADR/ADR-071-门店收款尝试统一一张表.md)）
关联需求：
- [PRD-支付域](../requirements/PRD-支付域.md) S2 收单（AC-2.1、2.5、2.6）、S5 退款（AC-5.1）
- PRD 没有覆盖扫码付款的具体行为，本篇按规范在 §0.1 补了临时验收标准
设计依据（已提交 `4bea789a7`）：
- [扫码付款-端到端流程与渠道适配方案](扫码付款-端到端流程与渠道适配方案-2026-12-16.md)，下文简称「扫码篇」，问题编号 G1–G16
- [退款逻辑抽象与渠道适配方案](退款逻辑抽象与渠道适配方案-2026-12-16.md)，下文简称「退款篇」
- [收款方式缺口-现状对齐与修复方案](收款方式缺口-现状对齐与修复方案-2026-12-16.md)
对照的代码版本：ai-shop `origin/main` = `19973b3f5`，near-pay `origin/main` = `010578222`，Pocket `origin/main` = `aa252a8f`（2026-12-16 重新拉取，三个仓库都没有新提交）
创建：2026-12-16 · 最后更新：2026-12-16

档位：**2**（跨 ai-shop、near-pay、Pocket 三端；动库表、事件结构、端点）。
- 本篇是三端的总计划。
- near-pay、Pocket 的任务要同步登记到各自仓库的任务文档（near-pay `docs/database/v2/剩余开发任务-*.md`，Pocket `docs/订单开发任务-*.md`），在那里按各自的规范落 TDD。
- 不可逆的两项选型拍板后另开 ADR：D3 已定（ADR-070，终端只管密钥与安全校验，渠道归门店）；D1 已定（ADR-071，收款尝试统一一张表）。

路径缩写：
- `AS-core` = `backend/shop-core/src/main/java/ai/neargo/shop/`
- `AS-gw` = `backend/shop-gateway/src/main/java/ai/neargo/shop/`
- `NP-D` = near-pay `backend/pay/pay-domain/src/main/java/ai/neargo/shop/pay/`
- `NP-C` = near-pay `backend/pay/pay-channel/src/main/java/ai/neargo/shop/pay/channel/`
- `PK` = pocket `android/`

---

## §0 对账一 · 需求 → 设计

### 0.1 临时验收标准（PRD 未覆盖，待确认）

| AC | Given | When | Then（可写成断言） |
|---|---|---|---|
| AC1 | 门店订单待付款，终端可用 LINE POS 产品 | 店员在 Pocket 扫顾客的 LINE 付款码 | near-pay 收款成功；ai-shop 子单入账；收款尝试的 `payment_method=LINE_PAY` |
| AC2 | 同上，第一次请求网络超时 | Pocket 用**同一个 requestNo、同一个付款码**重发 | 只有一笔付款尝试，只扣一次款，返回当前结果 |
| AC3 | 同上 | 同一个 requestNo 换了付款码 | 返回 409 冲突，不发往渠道 |
| AC4 | 收款码已被作废（VOIDED），或已重新出码（REVOKED） | 顾客在旧页面发起 Apple Pay 授权或查询结果 | 拒绝，不新建付款尝试 |
| AC5 | 终端单（TPA）在订单取消后才付成功 | 迟到款自动退回任务运行 | 不处理这笔款；终端异常单显示「待退回」 |
| AC6 | 「＋收款」带订单号，付款后挂到订单上 | 这笔款原路退款成功 | 子单记账里出现这笔退款 |
| AC7 | LINE 线上、LINE POS、TWQR 付款成功 | near-pay 发 `PAYMENT_SUCCEEDED` / `MERCHANT_COLLECTION` 事件 | 事件里 `paymentMethod`、`payEntry`、`platformProduct` 都不为空 |
| AC8 | 一笔 LINE POS 扫码单 | 店员发起退款 | 走终端退款；终端不要求读卡；退款成功后子单记账 |
| AC9 | LINE POS 扫码单，当天付款，未退过款 | 发起全额退款（kind=AUTO） | near-pay 选择 REFUND，不选 VOID |
| AC10 | LINE POS 退款时，LINE 返回 1163 / 1164 / 1150 / 1115 / 2042 | 退款应答处理 | 退款置为 FAILED，预占额度释放，ai-shop 显示原因；其他非 0000 的码 → 结果未知 |
| AC11 | 门店的 POS 场景绑了蓝新和 LINE Pay 两个渠道；终端已激活 | 店员扫 LINE 码；另一单刷卡 | 扫码走门店绑定的 LINE 账户，刷卡走蓝新账户；两笔都核过终端、门店（刷卡另核密钥） |
| AC12 | Pocket 正在轮询收款码 | 码被作废或被取消 | 停止轮询，提示「此码已失效」 |
| AC13 | LINE 线上：顾客已付款但没有跳回收银页 | near-pay 查询任务运行 | 服务端补发 confirm，订单成功（**依赖未核实项 U1**） |
| AC14 | 门店订单待付款（M6a） | 店员出收款码 | ai-shop 收款尝试表多一行 `entry=COLLECT_QR`、`terminal_no` 为空；同一请求键重放回同一行 |
| AC15 | 子单有待付的收款码（M6a，Q1） | 店员「换一组码」 | 旧行 `REPLACED`、新行 PENDING；若旧码已发往渠道，near-pay 拒绝，新行 FAILED、旧行仍 PENDING |
| AC16 | 子单有待付的收款码（M6a，Q2） | 店员改用刷卡 | 自动撤回收款码后建终端尝试；顾客正在付款（已发往渠道）时拒绝并提示 |
| AC17 | 收款码已付但推送丢失（M6a） | 合并后的对账任务运行 | 按尝试表回查 near-pay 入账，子单付清 |
| AC18 | 存量终端尝试（M6a 迁移） | 执行 n_trade V3 | `product_code` 空 → `TERMINAL_READER`，`WALLET_QR` → `TERMINAL_WALLET_QR`，`entry` 无空值 |
| AC19 | 开放应用对终端单发起退款（M6b） | 调 `OpenRefundEntry` | 拒绝，与 B 端、内部入口同一个原因 |
| AC20 | 退款命中复核规则（M6b，Q7） | 任一入口发起退款 | 进入 `PENDING_FIRST`，不直接派发 |
| AC21 | B 端退款不带单号（M6b，Q5） | 调 B 端退款 | 400，不建退款 |
| AC22 | 渠道没有退款查询，或查满 6 次仍不明（M6c，Q4、Q6） | 退款探测 | 退款转 `MANUAL_CONFIRM`、停止探测、建工单；ai-shop 显示「处理中 · 待人工确认」；工单结论回来后按同一条出结果路径定案 |
| AC23 | 收款码已过期或已作废（渠道当时没有结果），之后又付成，而推送没送到（X77） | 对账任务运行 | 了结后 24 小时内仍回查，查到付成就入账：订单已收齐记重复收款进「异常收款」待办，已取消记晚到自动退，还没收钱的付清；同一笔只记一次 |

### 0.2 AC → 落点

| AC | 关联 PRD | 落点（任务号见 §2.3） |
|---|---|---|
| AC1 | AC-2.1 | PK-3（扫码并进 CardCollect）、NP-1、NP-4、AS-4 |
| AC2 / AC3 | AC-2.4 精神（幂等） | NP-1（`TerminalPresentedPayment`） |
| AC4 | — | NP-2（`AcqCheckoutService.session`） |
| AC5 | AC-5.1 | AS-1（`OfflinePaymentMapper.lateCollections`） |
| AC6 | AC-2.6 | AS-2（`OrderPaymentResultServiceImpl.refunded`） |
| AC7 | AC-2.6 | NP-4（事件、`PaymentMethodNames`） |
| AC8 | AC-5.1 | NP-8（LINE POS 退款）、PK-4（不读卡只认 needCard） |
| AC9 | AC-5.1 | NP-9（撤销看渠道能力） |
| AC10 | — | NP-8（LINE 错误码表） |
| AC11 | AC-2.1 | NP-6（终端单按门店 POS 绑定选账户，ADR-070） |
| AC12 | — | PK-1 |
| AC13 | AC-2.5 | NP-11（依赖 U1） |
| AC14 | — | AS-6、AS-8 |
| AC15 / AC16 | — | AS-9（Q1、Q2） |
| AC17 | AC-5.1 | AS-11 |
| AC18 | — | n_trade V3 |
| AC19 / AC20 | — | NP-13、NP-14（`RefundPolicy` 第 2、7 步） |
| AC21 | — | NP-17、b-app 退款带单号 |
| AC22 | — | NP-20、NP-21、AS-15、PK-6 |
| AC23 | AC-5.1 | `CollectionAttempts.recheckEnded` |

**孤立项**
- 没有落点的 AC：无。
- 挂不上 AC 的设计：AS-3（退款状态映射合一）、M6d 删列。这两项是「一处改动一处改」的重构，不改变行为，以回归测试代替。
- M6a–M6c 会改行为（收款码与终端双向互斥、退款准入提前拦截、人工确认），见 AC14–AC22。

---

## §1 现状与影响面

- **相关模块**：扫码篇第 3 节已逐条给出入口与行号。本篇只列要改的文件（§2.3）。
- **可直接复用**
  - near-pay：刷卡入口的 `TerminalSameRequest`、`requireRetryable`、同号并发处理（`NP-D/acq/app/entry/TerminalOrderEntry.java:82-158`）。
  - Pocket：`CardCollect` 的收款状态机，包括先记 requestNo、挂起复核、接管和释放。
  - ai-shop：终端付款的 `apply / settle` 核对逻辑。
- **会被改到的已上线功能**
  - 终端刷卡（共用骨架，需回归）；
  - 终端钱包码；
  - C4 收款码和付款链接；
  - 「＋收款」退款记账；
  - 迟到款自动退回；
  - 终端退款。
- **明确不受影响**
  - 平台商城的退款（`ZeroOnlyPlatformPaymentPort`）；
  - 售后退款（`RefundFinancialOwnerServiceImpl`）；
  - 储值退款；
  - 开放 API 的建单和退款。
- **库表的落地方式（关键）：数据库变更统一通过 Flyway**（2026-12-10 规则，2026-12-16 用户重申）
  - 本计划里所有建表、改列、目录数据变更，**只以模块 Flyway 迁移交付**。设计 DDL 只作为目标文档同步修改，由 `scripts/check-ddl-vs-migration.py` 闸门比对；不再交付 `deploy/ume` 或 `db/v2/migration` 下的手工增量脚本。
  - **两个前置缺口**（v2 评审 R1 已登记）：
    - ai-shop `n_trade`（含 `ord_terminal_payment`、`ord_payment`）目前**没有模块 Flyway 序列**，库是靠设计 DDL 加 `deploy/ume` 手工包建起来的；
    - near-pay 的 `acq_*` / `mer_*`（`n_pay_acquiring`）也一样，现在靠设计 DDL 加 `db/v2/migration/*_v2_incremental.sql`，Flyway 只管旧的 `pay_*` 表（`db/pay` V1–V144）和 `db/n_pay` V1。
    - 所以 M2、M3 的改表要先补任务 **FW-1 / FW-2**（§2.3 M2 前置）：为这两个库建 Flyway 基线（V1 = 当前线上结构，对存量库用 `baselineOnMigrate` 标记），之后的变更才能以 V2 起的迁移交付。
  - 旧的 `pay_*` 目录表（如 `pay_channel_product`）沿用 near-pay `db/pay` 序列，从 V145 起编号。
  - 166 上的存量库首次接入 Flyway 时要由 root 执行 baseline，交接时标出来；之后由应用启动时迁移。
  - **M1 不改库表**，不受这两个前置缺口影响。

---

## §2 方案

### 2.1 契约变更

| 类型 | 变更 | 所属里程碑 | 兼容性 |
|---|---|---|---|
| 端点 | near-pay `POST /terminal/pay/v1/payment/code`：requestNo 用作幂等键；重放返回当前结果，换码返回 409 `REQUEST_MISMATCH` | M1 | 行为收紧，Pocket 还没有调用方，无存量影响 |
| 端点 | near-pay `/checkout/v1/sessions/{t}/*`：REVOKED / VOIDED 返回 410 `PAY_CHECKOUT_EXPIRED` | M1 | 行为收紧 |
| 端点 | near-pay `POST /internal/pay/v2/payments/query` 增加 `refresh` 参数 | M5 | 加字段 |
| 事件 | `ShopResultEvents`、`MerchantCollectionEvents`、`ShopLifecycleEvents` 加 `paymentMethod`、`payEntry`、`platformProduct`、`terminalNo`（已有的不重复加） | M2 | 只加字段 |
| 事件 | `paymentMethod` 取值扩为统一枚举：CARD / CARD_WEB / APPLE_PAY / GOOGLE_PAY / LINE_PAY / TWQR / JKO_PAY / PI_WALLET / ICASH_PAY / PAYBY | M2 | ai-shop 白名单同步放宽 |
| 库表 · ai-shop | `n_trade` 建 Flyway 基线（FW-1），然后 `ord_payment` 加 `pay_entry`；`method` 改为按事件填写 | M2 | 加列；Flyway 迁移 |
| 库表 · ai-shop | `ord_terminal_payment.payment_method` 允许统一枚举的值（varchar(16) 够用，只改注释和代码白名单） | M2 | 不改列 |
| 库表 · near-pay | `n_pay_acquiring` 建 Flyway 基线（FW-2），然后 Flyway 迁移按存量终端账户回填门店 `mer_store_binding`（scene=POS） | M3 | 只加数据，不改表；同店多台终端账户不一致的列出冲突，不猜 |
| 库表 · near-pay | 旧目录 `pay_channel_product`：`LINEPAY_POS_SCAN` 的 refund_mode 改为 PARTIAL（`db/pay` V145）；运行时目录 `mer_product_catalog` 的同一改动走 FW-2 之后的 Flyway 迁移 | M4 | 数据 |
| 库表 | D1 收款尝试表通用化：n_trade V3 加 `entry`、`present_as`，`terminal_no` 可空并回填；V4 删 `product_code` | M6a / M6d | 已定（ADR-071）；DDL，166 由 root 执行 |
| 端点 | ai-shop `GET/POST /biz/store-orders/{no}/terminal-payments*` 覆盖收款码、链接；`POST /biz/store-orders/collections` 应答加 `attemptNo` | M6a | 加字段、放宽 |
| 状态 | near-pay 退款状态加 `MANUAL_CONFIRM`；ai-shop 归「处理中」并带原因 | M6c | Q4 已定：暴露为子原因 |
| 错误码 / i18n | 拒退原因（账户停用、超出窗口、只能全额、次数或间隔）三语 | M6b | 新词条 |
| 错误码 / i18n | ai-shop：`SCAN_CODE_CONFLICT`、`CHECKOUT_REVOKED`、LINE 退款拒绝原因 5 条（三语） | M1 / M4 | 新词条，过 `BackendI18nParityTest` |
| 权限码 | 无 | — | — |
| 配置项 | 无新增；LINE `deviceProfileId` 从账户配置迁到终端产品（账户值保留作兜底） | M3 | 兼容 |

### 2.2 里程碑

| 里程碑 | 目标 | 依赖 | 动契约 | 估时（人日） |
|---|---|---|---|---|
| **M0 环境核对** | 166 和 .81 上 5 个产品的目录、账户、终端行，以及运行版本，汇成一张矩阵 | — | 否 | 0.5 |
| **M1 止血** | 修掉会实际出错的问题：扫码重复扣款风险、作废后仍可付款、迟到款两处同时退、「＋收款」退款丢账、收款码轮询不停 | — | 只收紧行为 | 4 |
| **M2 付款方式统一** | 三端用同一套付款方式和入口字段，ai-shop / Pocket 不再按字符串猜 | — | 加字段 | 4 |
| **M3 店员扫码** | Pocket 扫码接入；终端单按门店 POS 绑定选渠道（ADR-070），终端只做安全校验 | M1（NP-1）、M2 | 加数据 | 6 |
| **M4 扫码退款** | LINE POS 退款上线；撤销看渠道能力；扫码单退款不读卡 | M3 | 数据 | 4 |
| **M5 蓝新与 LINE 线上口径** | LINE 线上补确认（依赖 U1）；蓝新请款前部分退款在 prepare 阶段提示；钱包退款查询核对付款方式；会话 EXPIRED 写入库；ai-shop 查询可刷新 | M2 | 加参数 | 5 |
| **M6 结构收敛** | M6a 收款尝试通用化；M6b 退款准入合一；M6c 渠道退款规格与人工确认；M6d 删 `product_code`（§2.3） | M1–M5；Q1–Q7 已拍板 | 是 | 约 17 |

**上线顺序**：M0 → M1 → M2 → M3 + M4 同时上线（LINE POS 不能退款就不开放收款）→ M5 → M6。

M1、M2 不依赖拍板事项，可以马上开始。

### 2.3 模块设计（任务清单）

#### M1 止血

| 任务 | 仓库 | 动作 | 路径 | 说明 | 测试 |
|---|---|---|---|---|---|
| **NP-1** | near-pay | 新增 | `NP-D/acq/app/entry/TerminalPresentedPayment.java` | 从 `card()` 抽出公共骨架：`TerminalSameRequest` 重放 / 冲突、`requireRetryable`、终端锁、同号并发（`RACE`）、凭证不合格立刻放弃。凭证用 `SecondStepInput.EncryptedCard` 或 `PresentedCode`，付款形态用 `CARD_PRESENT` 或 `MERCHANT_SCAN` | `TerminalPresentedPaymentTest`：重放、换码冲突、并发、不可重试 |
| | | 修改 | `NP-D/acq/app/entry/TerminalOrderEntry.java:82-171` | `card()` 和 `code()` 改为调用上面的骨架；`code()` 的 product 保持选填 | 原有刷卡测试全部回归（刷卡行为不变） |
| | | 修改 | `NP-D/acq/app/entry/TerminalSameRequest.java` | 输入摘要支持付款码，用 `InputDigest`，不落付款码明文 | 同上 |
| **NP-2** | near-pay | 修改 | `NP-D/acq/checkout/AcqCheckoutService.java:345` `session()` | 拒绝 REVOKED / VOIDED；`CheckoutWallets` 的 merchant-session、authorize 以及 `/result` 都经过这里 | `AcqCheckoutServiceTest`：作废后授权被拒、重出码后旧 token 被拒 |
| | | 修改 | `NP-D/acq/checkout/AcqBizCollectService.java:151` `reopen` | 有进行中的付款尝试时不撤会话，返回 409，与 `TerminalWalletEntry` 一致 | `AcqBizCollectServiceTest` |
| **AS-1** | ai-shop | 修改 | `AS-core/trade/mapper/OfflinePaymentMapper.java:243-252` `lateCollections` | 用 `NOT EXISTS` 排除 `ord_terminal_payment` 里 pay_order_no 相同的行（终端单迟到款归终端异常单负责） | `LateCollectionReturnJobTest`：TPA 迟到款不进自动退回 |
| | | 修改 | `AS-gw/paybridge/LateCollectionReturnJob.java:7` | 注释与行为对齐 | — |
| **AS-2** | ai-shop | 修改 | `AS-gw/paybridge/impl/OrderPaymentResultServiceImpl.java:129` | 对 `BIZ_COLLECT` 也调用 `recordCollectionRefund`（按 pay_order_no 找挂单的收款行；找不到时维持送达即可） | `OrderPaymentResultServiceImplTest`：挂单的「＋收款」退款要记账，没挂单的不记 |
| **AS-3** | ai-shop | 新增 / 修改 | `backend/pay/pay-api/.../RefundStatus.java`；`StoreOrderCollectionRefunds`、`StoreTerminalRefundServiceImpl`、`AcquiringRefundPort`、`LateCollectionReturnJob`、`StoreOrderRefundServiceImpl` | 远端状态 → SUCCEEDED / FAILED / PROCESSING 的映射只保留一份（退款篇 S1） | 映射表单测；原有测试回归 |
| **PK-1** | Pocket | 修改 | `PK/feature/sale/.../RemotePayments.kt:128-202` | 收到 VOIDED / CANCELLED 就停止轮询；付款链接改为低频轮询；改掉过期注释 `:31-32`（另有 `PK/core/n5pos/.../Wallet.kt:41`） | `RemotePaymentsTest` |

#### M2 付款方式统一

| 任务 | 仓库 | 动作 | 路径 | 说明 | 测试 |
|---|---|---|---|---|---|
| **NP-4** | near-pay | 修改 | `NP-D/acq/core/PaymentMethodNames.java:15-19` | 按目录的 `PaymentMethod` 映射全部产品；多值产品（JKO POS）取主方式 | 约束测试：目录里每个启用的产品都能映射到非空值 |
| | | 修改 | `NP-D/acq/core/ShopResultEvents.java`、`MerchantCollectionEvents.java`、`ShopLifecycleEvents.java` | 补上四个字段 | 事件快照测试 |
| | | 修改 | `NP-D/acq/core/PayEntries.java` | 扫码单发起付款尝试时就写 `SCAN_CUSTOMER`；`derive` 与新建时的规则一致 | `PayEntriesTest` |
| | | 修改 | `InternalOrderViews`、`TerminalPayViews`、`AcqBizPaymentRows` | 查询结果的口径与事件一致 | 视图测试 |
| **AS-4** | ai-shop | 修改 | `backend/pay/pay-api/...` 结果 DTO、`AS-gw/paybridge/impl/OrderPaymentResultServiceImpl.java` | 读取新字段 | 契约测试 |
| | | 修改 | `AS-core/trade/service/impl/StoreTerminalPaymentServiceImpl.java` `CardFacts.PAYMENT_METHODS` | 换成统一枚举（新建 `PaymentMethods` 常量类，按记忆「状态值走枚举」） | `StoreTerminalPaymentServiceImplTest`：LINE_PAY 能落库 |
| | | 修改 | `AS-core/trade/service/impl/StoreOrderSettlementServiceImpl.java:188-237` `attachCollection`；`OfflinePaymentMapper` `insertTerminalRefund`（写死 `'CARD'`） | `ord_payment.method` 和 `pay_entry` 按事件填写；退款行沿用原收款行的方式 | 记账测试 |
| | | 迁移 | n_trade 模块 Flyway `V2__ord_payment_pay_entry.sql`（FW-1 之后）；同步设计 DDL | `ord_payment` 加 `pay_entry` | `scripts/check-ddl-vs-migration.py` 闸门 |
| **PK-2** | Pocket | 修改 | `PK/feature/orders/.../RemoteOrders.kt:382-396,509-514` | `method()` 只读 paymentMethod / payEntry，删掉子串猜测；`terminal()` 改为「带终端号」（详情接口已返回则读，否则按 payEntry 判断） | `WalletOrderMethodTest` 扩充 |

#### M2 前置：Flyway 基线（数据库变更统一通过 Flyway）

| 任务 | 仓库 | 动作 | 说明 |
|---|---|---|---|
| **FW-1** | ai-shop | 新增 n_trade 模块 Flyway 序列 | V1 基线 = 设计 DDL `05-n_trade.sql`（M0：与 .81 在用的 `n_trade_full` 逐列一致，线上另有 23 张设计 DDL 没收的表，归属见 §6 M0）；存量库 `baselineOnMigrate`。v2 评审 R1 已列为待办 |
| **FW-2** | near-pay | 新增 n_pay_acquiring 模块 Flyway 序列 | V1 基线 = 设计 DDL `ddl2/n_pay_acquiring.sql`（M0：与 166 在用的库逐列一致，只差 12-15 增量脚本待删的 3 张表和 `acq_refund.manager_grant_no`）；此后不再新增手工增量脚本；`AcqSchemaStartupCheck` 保留作为兜底 |

#### M3 店员扫码

| 任务 | 仓库 | 动作 | 路径 | 说明 | 测试 |
|---|---|---|---|---|---|
| **NP-6** | near-pay | 迁移 | n_pay_acquiring 模块 Flyway `V2__store_pos_binding_backfill.sql`（FW-2 之后） | 每个「门店 × 渠道 × 测试槽」在没有 POS 绑定、且该店终端账户一致时，按终端账户补一条 `mer_store_binding`（scene=POS，bound_by=`MIGRATION`）；不一致的不建 | 迁移测试：一致的补上、不一致的跳过、已有绑定不动 |
| | | 修改 | `NP-D/acq/app/support/TerminalFilter.java`、`RouteSelector.sources` | 终端单的路由来源改为门店当前 `POS` 绑定（全部渠道），`TerminalFilter` 只留安全校验（可收单、门店 / 商户 / 币种一致、测试槽）；门店没有 POS 绑定时退回终端账户并告警（过渡） | `RouteSelectorTest`：门店绑蓝新 + LINE，刷卡选蓝新、扫码选 LINE；无绑定退回终端账户 |
| | | 核对 | 运营端门店绑定（near-pay 已支持 scene=POS；界面所在仓库待确认，见 U3） | 能建、换绑 `POS` 场景的绑定；终端配置不再有选账户 | 控制器测试（已有则补 POS 用例） |
| **NP-7** | near-pay | 修改 | `NP-C/linepay/PosPayment.java`、`LinePayChannel.java` | deviceProfileId 取账户设置（渠道归门店，ADR-070；不按终端配）；付款明确拒绝的码判 FAILED（与 NP-8 共用错误码表） | `LinePayPosTest` 补用例 |
| **PK-3** | Pocket | 修改 | `PK/core/n5pos/.../CardCollect.kt`（`CardAttempt.method` 加 `SCAN`）、`TerminalV1.kt:398`（不传 product） | 扫码复用刷卡全套：接管或新建 CARD 类尝试 → 先记 requestNo → `/payment/code` → 轮询 → 结果不明时挂起复核 → 放弃时释放 | `CardCollectTest`：扫码成功、超时后同号重发、换码冲突、挂起 |
| | | 删除 / 修改 | `PK/feature/sale/.../PayControllers.kt:38-60`、`RemotePayments.kt:53`、`PK/app/.../nav/PosNavHost.kt:936-939` | 删 `ScanPayController` 和 `scanCode` 的空实现；`ScanPayRoute` 改为进入 CardCollect 的扫码分支，外面加 `P3AccessGate` | 导航测试 |

ai-shop 在 M3 **不改代码**：扫码用 CARD 类终端付款尝试（扫码篇 3.4 节），只需要 M2 的 AS-4 白名单放宽。

#### M4 扫码退款

| 任务 | 仓库 | 动作 | 路径 | 说明 | 测试 |
|---|---|---|---|---|---|
| **NP-8** | near-pay | 新增 / 修改 | `NP-C/linepay/PosRefund.java`（草稿，在分支 `claude/linepay-pos-refund`）、`LinePayDetail.java`、`LinePayChannel.java`、新增 `LinePayReplyPolicy.java`、`OnlineRefund.java` | v4 POS 退款；设备号冻结；LINE 错误码表（线上和 POS 共用）；改类注释 | `LinePayPosRefundTest`（已有 6 个）+ 错误码表用例 |
| | | 修改 | `NP-D/catalog/ConfiguredChannelProducts.java:39`、`NP-C/linepay/LinePayForms.java`、`NP-C/adapter/AdapterRegistry.java` LINEPAY POS_SCAN | 放开校验；能力声明里加 REFUND | `ConfiguredChannelProductsTest`、`LinePayPosCatalogMigrationTest` |
| | | 迁移 | n_pay_acquiring 模块 Flyway（FW-2 之后）改 `mer_product_catalog` 的 `LINEPAY_POS_SCAN`（M0：v2 运行时目录在收单库，`db/pay` 是旧 n_pay，不再加） | refund_mode=PARTIAL；refund_interval_seconds ≥ 60（LINE 没有退款单号，靠间隔防止并发重复退款） | 迁移测试 |
| **NP-9** | near-pay | 修改 | `NP-D/acq/app/entry/TerminalRefundPrepare.java:72-74,128` | kind=AUTO 时，产品不支持撤销（`Product.cancel == null` 且没有退款路由的备用分支）就选 REFUND | `TerminalRefundPrepareTest`：LINE POS 当天全额 → REFUND |
| **PK-4** | Pocket | 修改 | `PK/core/n5pos/.../CardRefund.kt:170,228-240` | 不读卡只看 near-pay 返回的 `needCard`，不再看 `method == WALLET_QR`；本地对撤销的预测只用于展示 | `CardRefundTest`：扫码单退款不读卡 |

ai-shop 在 M4 不改代码：扫码单在 `ord_terminal_payment` 里有记录，C8 的 `kindOf` 会把它判为 CARD 腿（终端退款），这已经是正确的路径。

#### M5 蓝新与 LINE 线上口径

| 任务 | 仓库 | 路径 | 说明 |
|---|---|---|---|
| **NP-10** | near-pay | `NP-D/acq/app/entry/TerminalRefundPrepare.java`；`NP-C/newebpay/CreditCardCalls.java:45-70` | prepare 阶段调一次只读的原单查询，请款前的部分退款直接返回 `PARTIAL_BEFORE_CAPTURE`；实际动作（CANCEL / CLOSE）写入操作明细 |
| | | `NP-C/newebpay/RefundStatusQuery.java` | 钱包产品的退款查询核对 PaymentMethod |
| | | `NewebPayWalletTest`、`NewebPayPosCardTest` | 补钱包和 POS 刷卡的退款、撤销、部分退款用例 |
| **NP-11** | near-pay | `NP-C/linepay/*` 的查询映射、`NP-D/acq/channel/ProbeDispatcher.java`、`CheckoutReturns.java` | LINE 线上「已授权、未确认」时由服务端补 confirm（**先完成 U1**）；处理 checkout-h5 里多余的 `/linepay/confirm|cancel` 路由 |
| **NP-12** | near-pay | 新增 `CheckoutSessionExpiryJob`；`InternalOrderEntry.queryOrder:147` | 会话 EXPIRED 写入库；ai-shop 查询支持 `refresh=true`（复用 `PendingAttemptPolicy` 限流） |
| **AS-5** | ai-shop | `AS-gw/payclient/port/AcquiringStoreTerminalPaymentPort.java` 查询 | 对账任务查询时带 `refresh=true` |

#### M6 结构收敛（2026-12-16 拍板，按推荐）

对照代码：ai-shop `main` = `534061e43`，near-pay `main` = `efb424af5`，Pocket `main` = `75222196`。
M6 拆成四段，每段可以单独上线；M6a 与 M6b、M6c 互不依赖，可以并行。

| 段 | 内容 | 仓库 | 动契约 | 库表 | 估时（人日） |
|---|---|---|---|---|---|
| **M6a 收款尝试通用化** | ADR-071 第 1–4 条：收款码、付款链接落进收款尝试表，四种入口同一套互斥与对账 | ai-shop、Pocket | 是（加字段、放宽端点） | n_trade V3 | 6 |
| **M6b 退款准入合一** | 退款篇第 2 期 + 第 1 期剩下的两项（错误翻译合一、B 端退款单号必传） | near-pay（ai-shop 加词条） | 新增拒退错误码 | 无 | 5 |
| **M6c 渠道退款规格与人工确认** | 退款篇第 3 期：`RefundSpec`、`ReplyPolicy` 通用化、`MANUAL_CONFIRM` | near-pay、ai-shop、Pocket | 新退款状态 | 见 Q6 | 5 |
| **M6d 删 `product_code`** | ADR-071 第 5 条「稳定后再删」：M6a 上线、对账跑满一个周期后 | ai-shop | 否 | n_trade V4 | 0.5 |

退款篇第 6 期（ai-shop `RefundRouter`、订单详情带 `refundRoute`、Pocket 按它分支）不在 M6：它要 M6a 先把 `terminal_no` 落进所有收款尝试，留作 M7。

##### M6a 收款尝试通用化（ADR-071）

现状（已核对）：
- `ord_terminal_payment`：`terminal_no` NOT NULL；`product_code` 只有两种值（空 = 刷卡/扫码，`WALLET_QR`）；`active_key` 只在终端入口之间互斥。
- 收款码、付款链接：`StoreOrderCollectionService.create` 只校验后直接调 near-pay，本地不落行；单号 `SOC` + 哈希（`outOrderNo`），「＋收款」是 `BZK` + 哈希（`RemoteBizPaymentAppService:133`），两份复制。
- 互斥是单向的：建收款码时查 `terminal.hasActive` 会拦，终端收款不看收款码（扫码篇 G7）。
- 两个对账任务：`StoreTerminalPaymentReconcileJob`（自带定时器和开关 `shop.store-terminal-payment.reconcile.enabled`，因为 .81 没开 `shop.job.enabled`），`StoreOrderCollectionReconcileJob`（跟 `shop.job.enabled`，向 near-pay 列出 `STORE_ORDER` / `BIZ_COLLECT` 收款单补入账）。
- Pocket 把收款码放在内存（`RemotePayments` 的 `qrs`、`qrOrders`、`storeOrders`），进程被杀就丢。

迁移 n_trade `V3__collection_attempt_entry.sql`（**DDL，166 要 root 先执行**）：

```sql
ALTER TABLE ord_terminal_payment
  ADD COLUMN entry varchar(24) NULL COMMENT '收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR / COLLECT_QR / COLLECT_LINK' AFTER terminal_no,
  ADD COLUMN present_as varchar(8) NULL COMMENT '出示形式：QR / LINK；终端读取型为空' AFTER entry,
  MODIFY COLUMN terminal_no varchar(64) COLLATE utf8mb4_bin NULL COMMENT 'near-pay 终端号；收款码、付款链接为空';
UPDATE ord_terminal_payment SET entry = CASE WHEN product_code = 'WALLET_QR' THEN 'TERMINAL_WALLET_QR' ELSE 'TERMINAL_READER' END WHERE entry IS NULL;
ALTER TABLE ord_terminal_payment MODIFY COLUMN entry varchar(24) NOT NULL COMMENT '…同上…';
```

- 表名、`attempt_no`、唯一键都不改；`active_key` 的生成式不变，于是互斥自动覆盖四种入口。
- `product_code` 这一段只停写（代码改读 `entry`），列留到 M6d 删。166 存量 29 行（M0），回填在同一个迁移里。
- 设计 DDL（`gen-retail-ddl.py`）与实体同步改，过 `gen-trade-entities.py --check` 与 `TradeSchemaMysqlTest`。

任务：

| 编号 | 仓库 | 落点 | 内容 |
|---|---|---|---|
| **AS-6** | ai-shop | `AS-core/.../StoreTerminalPaymentServiceImpl`、实体 `OrdTerminalPayment` | 读写 `entry`，不再读写 `product_code`；收款方式常量放进一个 `CollectionEntry` 常量类（状态值走常量） |
| **AS-7** | ai-shop | 新增 `paybridge/CollectionAttemptNumbers`；`StoreOrderCollectionService`、`RemoteBizPaymentAppService` | SOC / BZK 哈希收成一个单号生成器，规则不变（ADR-071 第 3 条） |
| **AS-8** | ai-shop | `StoreOrderCollectionService.create` | 先写尝试（CREATING，`entry`=COLLECT_QR/LINK，`attempt_no`=SOC 号，`terminal_no` 空），再调 near-pay，成功改 PENDING 并记 `pay_order_no`、`expire_at`；明确拒绝 FAILED，结果不明 UNKNOWN 交对账。同一请求键重放回同一行（`idem_key` = 请求键） |
| **AS-9** | ai-shop | 同上 + `StoreTerminalPaymentServiceImpl.start` | 换码与切换入口，见 Q1、Q2 |
| **AS-10** | ai-shop | `RemoteBizPaymentAppService.collect*` | 「＋收款」带门店订单号时同 AS-8 落行；不带订单号的不是门店订单收款，不落（`store_order_no` NOT NULL），仍由 near-pay 列表补账，见 Q3 |
| **AS-11** | ai-shop | 合并成 `StoreOrderPaymentReconcileJob` | 按尝试表的未决状态回查 near-pay（同一个 `apply`），沿用终端任务的自带定时器与开关；原收款码任务的「向 near-pay 列收款单」保留一个版本作兜底（接住 V3 之前建的 SOC、以及不带订单号的 BZK），M6d 再定去留 |
| **AS-12** | ai-shop | `BizStoreOrderTerminalPaymentController` | `GET …/terminal-payments` 列表返回全部入口（多 `entry`、`presentAs`、`checkoutUrl`）；`POST …/{attemptNo}/cancel` 对收款码、链接也有效（调 near-pay 撤销会话；已发往渠道的照 NP-2 拒绝）。路径不改名（ADR-071 第 5 条） |
| **AS-13** | ai-shop | `POST /biz/store-orders/collections` 应答 | 多回 `attemptNo`（只加字段） |
| **PK-5** | Pocket | `feature/sale/RemotePayments.kt` | 收款码、付款链接改读 ai-shop 的收款尝试（AS-12）：进页先查进行中的尝试并接着等，不再放内存；`Wallet.kt:41`、`StoreQrController`（写的是 SSE，实为轮询）注释顺手改 |
| **T-6a** | ai-shop | `StoreOrderMysqlTest`、`TradeSchemaMysqlTest`、新 `TradeFlywayV3MysqlTest` | 回填（空 → READER、WALLET_QR → WALLET_QR）；收款码与终端双向互斥；换码；对账收尾收款码；重放 |

##### M6b 退款准入合一（退款篇第 2 期）

现状（已核对 near-pay `main`）：
- 可退判断分散：`TerminalRefundPrepare:70`、`AcqBizRefundService.refundable`、`InternalOrderEntry:200`、`OpenRefundEntry` 各写一份；终端单拦截 `rejectTerminalOrder` 两处调用，`OpenRefundEntry` 没拦。
- `RefundReviewRules` 只被运营端规则页和 Bean 配置引用，**退款路径从没调用过**（复核阈值配了不生效）。
- 冲突翻译在四个入口里各写一份（`PAY_ORDER_CONFLICT` / `REQUEST_MISMATCH`，grep 到 6 处）；B 端退款缺单号时随机生成 `BZR…`（`AcqBizRefundService:78`），同一次点击重发会建两笔。
- 账户状态 `REFUND_ONLY` / `SUSPENDED` / `CLOSED` 在退款时不检查；目录 `refund_mode`、窗口天数只在派发时由渠道拒。

| 编号 | 仓库 | 落点 | 内容 |
|---|---|---|---|
| **NP-13** | near-pay | 新增 `acq/core/refund/RefundPolicy`、`RefundAsk`、`RefundDecision` | 退款篇 §2.3 八步；结论 APPROVE / REVIEW / HOLD(kind, needCard) / REJECT(code, args) |
| **NP-14** | near-pay | 四个入口（`AcqBizRefundService`、`InternalOrderEntry`、`OpenRefundEntry`、`TerminalRefundPrepare`） | 删各自的可退、终端单、限额判断，改调 NP-13；`OpenRefundEntry` 随之补上终端单拦截；NP-10 的渠道预判挪进第 5 步 |
| **NP-15** | near-pay | 新增 `acq/core/refund/RefundLimit` | 合并 `TerminalRefundLimit` 与 `OpenRefundEntry.checkDailyLimit` |
| **NP-16** | near-pay | 新增 `acq/core/refund/RefundErrors` | 冲突翻译收成一处；B 端仍映射 `PAY_ORDER_CONFLICT` |
| **NP-17** | near-pay | `AcqBizRefundService`、`RefundCommands` | 退款单号必传（ai-shop 一直会送，见 Q5）；幂等摘要改为 `(payOrderNo, amount, kind)`，不含 reason |
| **AS-14** | ai-shop | `ErrorCode`、三语词条 | 新拒退原因：账户停用、超出退款窗口、只能全额、退款次数或间隔（码号与 70200 段相邻） |
| **T-6b** | near-pay | 新 `RefundPolicyTest`（入口 × 规则矩阵）；约束测试 | 除 `RefundPolicy` 外不得再出现 `refundableMinor()` 比较与 `rejectTerminalOrder` |

上线前要核对目录：第 4 步让 `refund_mode`、窗口天数在退款时就生效，配错的产品会拦住现在能退的单。先导出 166、.81 的 `mer_product_catalog` 逐项核（退款篇 §7-②，只读）。

##### M6c 渠道退款规格与人工确认（退款篇第 3 期）

现状：渠道层只有 LINE 有 `LinePayReplyPolicy`（M3–M4 已做）；蓝新的拒绝码散在 `CreditCardCalls`；退款结果不明时 `ProbeDispatcher` 每 30 分钟退避（`UNSUPPORTED_BACKOFF`）无限重查；`acq_refund.status` 没有 CHECK 约束（加状态不用改表）。

| 编号 | 仓库 | 落点 | 内容 |
|---|---|---|---|
| **NP-18** | near-pay | `pay-channel/spi/RefundSpec`、`ReplyPolicy`；`Product`、`ProductBuilder` | 退款篇 §2.4：产品只声明一处；`LinePayReplyPolicy` 变成 `ReplyPolicy` 的 LINE 实现，新增蓝新的 |
| **NP-19** | near-pay | `ChannelCapabilities`、`*Forms`、`AdapterRegistry`；`ConfiguredChannelProducts` | 由规格推出或用约束测试对账（`RefundSpecConstraintTest`）；目录校验 `refund_mode` 与规格一致 |
| **NP-20** | near-pay | `RefundRecord`、`RefundRepository`、`ProbeDispatcher`、`StalledOperationSweep` | 新状态 `MANUAL_CONFIRM`：无查询接口，或查满 N 次（默认 6 次 ≈ 3 小时）仍不明 → 停止探测 |
| **NP-21** | near-pay | 人工判定入口，见 Q6 | 判成功 / 失败要带凭证、记审计，走 `RefundOutcomeApplier` 同一条出结果路径；事件 `kind` 取实际动作 |
| **AS-15** | ai-shop | `RemoteRefundOutcome`、三语词条 | 远端 `MANUAL_CONFIRM` 仍归「处理中」，但带原因，显示「处理中 · 待人工确认」（Q4） |
| **PK-6** | Pocket | `CardRefund`、退款结果页 | 同上的提示 |

##### 已拍板（2026-12-16，用户：Q1–Q7 都按推荐）

| # | 问题 | 结论（= 推荐） | 未采纳 |
|---|---|---|---|
| Q1 | **换码**：同一张子单已有待付收款码，店员按「换一组码」 | 同一事务把旧行改成新终态 `REPLACED`（新状态值，走常量；不占 `active_key`）并插入新行；near-pay 拒绝（旧码已发往渠道，NP-2）时新行 FAILED、旧行按版本号改回 PENDING | 旧行保持进行中，先等 near-pay 撤销确认再建新行（多一次往返，店员要等） |
| Q2 | **切换入口**：有待付收款码时店员改刷卡 | 终端发起时自动撤回同单待付的收款码（与 Q1 同一套撤回）；已发往渠道的照旧拒绝，提示「顾客正在付款」 | 直接拒绝，要店员先手动「撤回收款码」 |
| Q3 | **不带订单号的「＋收款」（BZK）** | 不进尝试表（它不是门店订单收款），保留 near-pay 列表补账 | 另给 `store_order_no` 放空，进同一张表（要改唯一键与互斥） |
| Q4 | **`MANUAL_CONFIRM` 要不要暴露给 ai-shop** | 暴露为「处理中」的子原因（退款篇 §7-④ 的推荐），三值结论不变 | 完全内部，ai-shop 只看到处理中 |
| Q5 | **B 端退款单号必传** | 缺单号回 400（ai-shop 的调用都带；有没有别的调用方不带，开工前要查 166 的 near-pay 请求日志） | ai-shop 用请求键派生，near-pay 仍兼容缺省 |
| Q6 | **人工确认放哪** | 按「审核用独立服务」：near-pay 置 `MANUAL_CONFIRM` 后建一张工单，工单结论回调 near-pay 定案；near-pay 只在 `acq_refund` 记结论来源（工单号），不建审批表 | near-pay 运营端自建「待人工确认」列表与判定页（退款篇原方案，要加列记判定人与凭证） |
| Q7 | **复核规则**（退款篇 §7-①） | 在 NP-13 第 7 步生效；规则页与阈值表已在 | 删掉从没生效的复核链路 |

估时合计约 17 人日（M6a 6、M6b 5、M6c 5、M6d 0.5，另加 Q6 若走工单服务的对接约 1）。

### 2.4 关键接口

```java
// NP-1（已实现，M1）：刷卡、扫码共用的终端出示凭证付款，TerminalOrderEntry 的私有方法
private PaymentView presented(Terminal t, TerminalStaff s, PayOrderRecord order,
                              SecondStepInput input,            // EncryptedCard | PresentedCode
                              RouteSelector.Preference preference,
                              PayPattern want,                  // CARD_PRESENT | MERCHANT_SCAN
                              Function<String, PaymentView> send);
// 安全校验在它之前完成（ADR-070）：终端（readerCollectable、TerminalLease）、门店（STORE_MISMATCH）、
// 密钥（刷卡：CARD_KEY_STALE + AAD）。账户由 RouteSelector 按门店 POS 绑定选，不经终端传入。
```

```
// NP-4：事件新增字段（同名字段已存在的不重复加）
paymentMethod   : CARD | CARD_WEB | APPLE_PAY | GOOGLE_PAY | LINE_PAY | TWQR | JKO_PAY | PI_WALLET | ICASH_PAY | PAYBY
payEntry        : CARD_TERMINAL | SCAN_CUSTOMER | SHOW_QR | PAY_LINK | STATIC_QR | ONLINE_CHECKOUT   // 沿用 acq_pay_order.pay_entry
platformProduct : 产品码
terminalNo      : 终端号，非终端单为空
```

---

## §3 选型

| 决策 | 方案 | 结论 |
|---|---|---|
| 店员扫码怎么接入 | A：ai-shop 加 `SCAN_CODE` 收款方式，单独一条链路 / B：作为刷卡的一个分支，三端共用骨架 | ✅ B（扫码篇 3.4）：ai-shop 不改契约，near-pay 和 Pocket 复用已验证的幂等与恢复机制 |
| 扫码幂等放在哪一端 | A：Pocket 保证「不重送」 / B：near-pay 按 requestNo 幂等 | ✅ B：服务端保证，客户端可以放心重试 |
| D3 终端与渠道的关系 | A：`mer_terminal_product` 加 `account_no` / B：新建 `mer_terminal_account` 表 / C：终端只管密钥与安全校验，渠道归门店（`mer_store_binding` scene=POS） | ✅ C（2026-12-16 用户定，[ADR-070](./ADR/ADR-070-终端只管密钥与安全校验渠道归门店.md)） |
| D1 收款尝试表 | A：扩 `ord_terminal_payment` 为通用表 / B：收款码另建一张表 | ✅ A（2026-12-16 用户确认，[ADR-071](./ADR/ADR-071-门店收款尝试统一一张表.md)） |
| LINE POS 收款与退款 | 同时上线 / 先开放收款 | ✅ 同时上线（M3 + M4） |

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| NP-1 抽出公共骨架后影响刷卡 | 已上线的刷卡出错 | 刷卡原有测试全部回归；先在 .81 上验证刷卡，再开扫码 |
| LINE 没有退款单号，也没有退款查询 | 并发重复退款；结果未知时只能人工处理 | 目录设置退款间隔 ≥ 60 秒，加原单行锁；明确拒绝的码判 FAILED；其余结果未知的转人工（M6 的 MANUAL_CONFIRM 上线之前沿用现有的退避重试） |
| 门店 POS 绑定回填（NP-6）遇到同店多台终端账户不一致 | 这些门店没有 POS 绑定，扫码选不到 LINE | 迁移不猜、只跳过并列出；过渡期退回终端账户（刷卡不受影响）并告警；运营确认后建绑定，再删退回分支 |
| 存量库首次接入 Flyway（FW-1 / FW-2） | 基线与线上结构不一致时，后续迁移失败或漏列 | 基线 V1 先在 166 / .81 的结构导出上比对一致再定稿；root 执行 baseline；之后由应用启动迁移 |
| M0 发现环境目录缺行或处于 DISABLED | 付款方式不显示、不能退款 | M0 结果作为 M3、M4 上线的前置条件，缺的行用部署脚本补齐 |
| 事件加字段后，旧版 ai-shop 不认识新字段 | 无（只加字段）。但 ai-shop 白名单没放宽时，付款方式会被丢弃 | AS-4 与 NP-4 同一批发版 |

### 未核实（开工前要先完成）

- **U1**：LINE v3 Details 里是否有「已授权、未确认」的状态字段。NP-11 / AC13 依赖这一项。
- **U2**：重出码之后，用旧页面发起 Apple Pay 授权的实际结果（沙箱验证；决定 NP-2 的优先级）。
- **U3**：near-pay 运营端的终端配置界面在哪个仓库（ai-shop `ops-web` 的支付中心，还是 near-pay 自己的界面）。
- ~~**U4**：166 和 .81 的目录、终端、版本（即 M0）。~~ 2026-12-16 已核对，见 §6「M0」。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 | 有效性证据 |
|---|---|---|---|
| AC1 | `CardCollectTest#scan_line_code_succeeds`、`RouteSelectorTest#terminal_order_routes_by_store_pos_bindings` | | |
| AC2 | near-pay `TerminalScanSameRequestTest`（同码重送回视图、在途换码 `PAY_ORDER_STATE`、同码并发等对方、按 PAY 操作请求摘要认码）；刷卡回归 `AcqTerminalSameRequestHttpTest` | 2026-12-16 ✓（4；pay-svc 494） | 改前 `code()` 不调 `requireRetryable`、无重放判断，前三条必红；`scannedBefore`/`requestHash` 改前不存在（编译红） |
| AC3 | 同上 `aNewCodeWhileTheLastAttemptIsWithTheChannelIsRefused`（见 §6 偏差 2：付款码无 requestNo，按码认，换码回 `PAY_ORDER_STATE`） | 2026-12-16 ✓ | 同上 |
| AC4 | near-pay `AcqBizStoreOrderCollectTest#revokedOrVoidedTokensAreExpired`、`#replayAndReissueAreRefusedWhileAnAttemptIsWithTheChannel` | 2026-12-16 ✓（8） | 先红后绿（两条都 “Expecting code to raise a throwable”） |
| AC5 | ai-shop `StoreOrderMysqlTest#lateTerminalPaymentIsLeftToTheTerminalReturnNotTheAutoReturnJob`（真 MySQL 9） | 2026-12-16 ✓（类 75） | 先红后绿（“终端单不走原路退”） |
| AC6 | ai-shop `OrderPaymentResultServiceTest#bizCollectRefundIsBookedWhenTheCollectionWasAttachedToAnOrder` | 2026-12-16 ✓（类 19） | 先红后绿（expected APPLIED） |
| AC7 | `PaymentMethodNamesTest#every_enabled_product_maps`、事件快照测试 | | |
| AC8 | `CardRefundTest#scan_refund_needs_no_card`、`LinePayPosRefundTest#*` | | |
| AC9 | `TerminalRefundPrepareTest#auto_picks_refund_when_channel_cannot_void` | | |
| AC10 | `LinePayReplyPolicyTest#definitive_codes_fail_others_unknown` | | |
| AC11 | `RouteSelectorTest#terminal_order_routes_by_store_pos_bindings`、`StorePosBindingBackfillTest` | | |
| AC12 | Pocket `StoreOrdersTest#qrWaitEndsWhenTheCollectionIsVoidedOrCancelled` | 2026-12-16 ✓（feature:sale 200，app 全过） | 先红后绿（改前轮询不止，`UncompletedCoroutinesError`） |
| AC13 | `LinePayOnlineProbeTest#authorized_unconfirmed_is_confirmed`（U1 之后） | | |
| AC14 / AC16 | ai-shop `StoreOrderMysqlTest#collectionCodesShareTheAttemptTableAndExcludeTerminalPayments`；`StoreOrderCollectionServiceTest#theCollectionIsRecordedAsAnAttemptBeforeNearPayIsCalled` | 2026-12-16 ✓（类 79 / 7） | 与实现同批写成，无先红证据；断言落在库里的行（`entry`、`terminal_no` 空、状态）与错误码 |
| AC15 | `StoreOrderMysqlTest#replacingACodeRetiresTheOldOneAndARefusalPutsItBack` | 2026-12-16 ✓ | 同上 |
| AC17 | `StoreOrderMysqlTest#theMergedReconcileSettlesCollectionCodes` | 2026-12-16 ✓ | 同上；near-pay 现状用测试替身（`FakeCollectionStatuses`），网关实现 `StoreOrderCollectionStatuses` 未连真 near-pay |
| AC19 | near-pay `RefundPolicyTest#step2TerminalOrdersOnlyThroughTheTerminalAndBack`（三个普通入口同一个原因）；`AcqInternalPaymentHttpTest#merchantAppRefundOnTheAcquiringDatabase`（B 端，HTTP） | 2026-12-16 ✓（11 / 8） | 与实现同批写成；开放入口原来不拦终端单（退款篇 §1.2），改前这条在开放入口上必然不成立 |
| AC20 | `RefundPolicyTest#step7ReviewRulesSendTheRefundToReview`、`#step7TheTerminalPrepareIsNotSentToReview` | 2026-12-16 ✓ | 同上；改前 `RefundReviewRules` 在退款路径上零调用 |
| AC21 | `AcqInternalPaymentHttpTest#merchantAppRefundOnTheAcquiringDatabase`（缺单号 400、库里没有 `BZR…`） | 2026-12-16 ✓ | 改前同一请求回 200 并建 `BZR…` 退款 |
| AC22 | near-pay `MockpayAdapterTest#refundStillUnknownAfterThreeHoursIsParkedForManualConfirmation`、`#parkedRefundIsConcludedByManualConfirmation`、`RecoveryTemplateTest#parkedOperationLeavesTheProbeScanButStaysOpen`、`AcqInternalPaymentHttpTest`（`pendingReason`）；Pocket `CardRefundTest#processingThatNearPayHandedToManualConfirmationSaysSo` | 2026-12-16 ✓ | 与实现同批写成；改前同一笔退款每 30 分钟无限重查、没有人工定案入口 |
| AC23 | `StoreOrderMysqlTest#anExpiredCodePaidAfterCashWasTakenIsFoundWithoutAPush`、`#aRevokedCodeThatWasPaidAnywayIsFoundWithoutAPush`、`#endedCodesAreAskedAboutLessAndLessOften` | 2026-12-25 ✓ | 先红后绿；near-pay 现状用测试替身，没连真的 near-pay |
| AC18 | `TradeSchemaMysqlTest#emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined`（存量库带两行旧数据跑 V2、V3） | 2026-12-16 ✓ | 断言回填值与 `entry` NOT NULL、`terminal_no` 可空 |

## §6 对账二 · 设计 → 实现（实现完再填）

（每个里程碑完成后，贴各仓库 `git show --stat` 的结果，与 §2.3 逐行对比）

### M0（2026-12-16，只读核对 .61:3307，用户同意）

**谁连哪个库**：166 `nearpay-test`（release `authgo-v75`）→ `n_pay_acquiring`、`n_pay_settle`；.81 ai-shop（账号 `shop80_retail_45f2`）→ `n_trade_full`、`n_base`、`n_member`、`n_service`。两个库都**没有** Flyway 历史表。

| 项 | 现状 | 影响 |
|---|---|---|
| 目录 | 启用：`NEWEBPAY_POS_CARD_ONETIME`、`NEWEBPAY_CARD_ONETIME`、`NEWEBPAY_APPLEPAY_WEB`、`LINEPAY_ONLINE`；**`LINEPAY_POS_SCAN` 为 DISABLED**；JKO、iCash 停用 | M3 扫 LINE 码要等 M4 的目录迁移（NP-8）一起开；M3、M4 同批上线不变 |
| 渠道账户 | 蓝新、LINE 各一正式一测试（`CANWP1121PR01/SB01`、`CALNP1121PR01/SB01`） | — |
| LINE 账户设置 | 两个 LINE 账户都**没有** `deviceProfileId` | NP-7 上线前要在账户设置里配，否则 POS 请求不带设备号 |
| 门店绑定 | 3 家门店正式槽 ONLINE、POS 都绑了蓝新和 LINE；测试槽只有 1 家门店的 ONLINE | ADR-070 的路由在正式槽已可用 |
| 终端 | 4 台蓝新：3 台在 `ST2611210W463ZZ12A`、用测试账户、已激活；1 台在 `STUME12517541085359112192`、正式账户，与门店 POS 绑定一致；获准产品全是 `NEWEBPAY_POS_CARD_ONETIME` | NP-6 回填只有一条：`ST2611210W463ZZ12A` 测试槽 POS → `CANWP1121SB01`；**无冲突** |
| 支付单 | 共 70 笔；没有 `SCAN_CUSTOMER`；门店订单走终端 2 笔 | 扫码没有存量数据要迁 |
| 收款尝试 `ord_terminal_payment` | 29 行，28 行 `payment_method` 为空、1 行 `CARD` | AS-4 不回填历史（空值按「未知」展示），只管新数据 |
| 结构 · 收单库 | 与设计 DDL 逐表逐列一致；线上多 `acq_manager_grant`、`mer_staff_credential`、`mer_terminal_credential` 与 `acq_refund.manager_grant_no`（12-15 增量已定删除，`deploy/nearpay/unused-tables-166` 未执行） | FW-2 基线直接用设计 DDL；那 4 项留给删除脚本，不进基线 |
| 结构 · 交易库 | 设计 DDL 的表全部在、逐列一致（含 `ord_terminal_payment`、`ord_terminal_refund`）；线上多 23 张：结账（`ord_checkout_*`）、预约与美业（`ord_appointment*`、`rsv_*`、`bty_appointment_operation`、`ord_industry_order_source`、`ord_manual_service_admission*`）、`ord_payment_resolution`、`ord_create_intent`、`ord_status_log` | FW-1 基线用设计 DDL；这 23 张由各自模块的序列负责（美业插件已有 `db/n_trade`），本 TDD 不收；v2 评审已记 `ord_payment_resolution`、`ord_create_intent` 缺在设计 DDL |

### M1（2026-12-16，三仓库分支 `claude/scan-pay-m1`，未推送）

| 任务 | 仓库 / 提交 | 落点 | 与 §2.3 |
|---|---|---|---|
| AS-1 | ai-shop `0a5181616` | `OfflinePaymentMapper.lateCollections` 加 `NOT EXISTS ord_terminal_payment`；`LateCollectionReturnJob` 注释 | 一致；测试放在 `StoreOrderMysqlTest`（真库），不另建 `LateCollectionReturnJobTest` |
| AS-2 | ai-shop `80ab5f7b8` | `OrderPaymentResultServiceImpl.refunded` 对 `BIZ_COLLECT` 也交 `recordCollectionRefund` | 一致 |
| AS-3 | ai-shop `43285abf8` | 新增 `pay-api …/client/RemoteRefundOutcome`；`StoreOrderCollectionRefunds`、`AcquiringRefundPort`、`LateCollectionReturnJob` 改用 | 偏差 1 |
| NP-2 | near-pay `8525db294` | `CheckoutSessionScope.expired` 认 REVOKED / VOIDED；`AcqCheckoutRepository.revokeOpenSessions` 有已发往渠道的尝试时拒绝；`reissue` 先撤再延期；删未用的 `sessionOfOrder` | 偏差 3 |
| NP-1 | near-pay `2e00c5f04` | `TerminalOrderEntry.presented`（刷卡、扫码共用）；`TerminalSameRequest` 收 `SecondStepInput`；`TerminalOrders.scannedBefore`；`SecondPhaseCommands.requestHash` | 偏差 2 |
| PK-1 | Pocket `522ec63a` | `RemotePaymentApi.ENDED`（等待与放弃共用）；类头注释；API 清单重生成 | 偏差 4 |

偏差：

1. **AS-3 名称与范围**：类名 `RemoteRefundOutcome`（不是 `RefundStatus`）。`StoreTerminalRefundServiceImpl.REMOTE` 与 `StoreOrderRefundServiceImpl.terminalState` 映射到本地行状态（含 PREPARED、EXPIRED），不是三值结论，未并入。
2. **NP-1 结构与 AC3 口径**：没有单独的 `TerminalPresentedPayment` 类，是 `TerminalOrderEntry` 里的私有方法 `presented`。付款码没有自己的 requestNo，重放只能按码（PAY 操作请求摘要）认；「同 requestNo 换码」与「新 requestNo 换码」都在开尝试前回 `PAY_ORDER_STATE`，而非刷卡那样的 `CONFLICT`。
3. **NP-2 落点**：会话检查放在 `CheckoutSessionScope.expired`（`session()` 唯一调用处），拒绝换码放在 `revokeOpenSessions`（三个调用方共用一处），错误码沿用 `PAY_ORDER_STATE`（不新增 shop-base 错误码）。测试放在现有 `AcqBizStoreOrderCollectTest`。
4. **PK-1 付款连结低频轮询未做**：`RemotePaymentApi.link` 建好即回「待付款」，结果由订单页看，本类没有连结轮询可降频；`Wallet.kt:41` 注释核对后仍准确，未改。

测试环境备注：near-pay `origin/main` 固定 `shop-base 0.1.1`，Nexus 与本机仓库都没有这个版本；本次用 ai-shop 当前 `shop-base` 装到临时仓库（`-Dmaven.repo.local=<临时> -Dmaven.repo.local.tail=~/.m2/repository -Dshop-base.version=0.1.0-SNAPSHOT`）跑。near-pay `CodeShapeGuardTest` 在 `main` 上已红（`AcqBizPaymentQueryService` 310→328、`search`=39），与 M1 无关。

### M2–M4（2026-12-16，未推送）

分支：ai-shop `claude/scan-pay-m1`（接在 M1 之后）；near-pay `claude/scan-pay-m2`（基于 `origin/main` `2e00c5f04`）；Pocket `claude/scan-pay-m2`（基于 `origin/main` `4e1b05f9`）。

| 任务 | 仓库 / 提交 | 落点 | 与 §2.3 |
|---|---|---|---|
| FW-1 | ai-shop `5196464cc` | `shop-core …/db/n_trade/V1__trade_baseline.sql`（= 设计 DDL）；`TradeSchemaConfig`（`shop.trade.flyway.enabled`，默认关，历史表 `ord_flyway_history`） | 一致 |
| FW-2 | near-pay `325b70914` | `pay-domain …/db/n_pay_acquiring/V1__acquiring_baseline.sql`；`AcqFlyway`（`near-pay.acquiring.flyway.enabled`，历史表 `acq_flyway_history`） | 一致 |
| NP-4 | near-pay `93f0caa6a` | `PaymentFacts`（事件带 paymentMethod / payEntry / platformProduct / terminalNo）；`PaymentMethodNames` 按目录生成；`PayEntries.onAttempt` 在发起时改写入口 | 一致 |
| AS-4 | ai-shop `1c386e712` | `shop-base PaymentMethods`；`PaidCollection`、`PaidFacts` 加字段；`ord_payment.pay_entry`（n_trade V2）；终端退款行沿用原收款行的 method / pay_entry | 一致 |
| PK-2 | Pocket `15e8bd79` | `RemoteOrders.method()` 先看 paymentMethod、payEntry | 偏差 5 |
| NP-6 | near-pay `986b3d9c2` | `RouteSelector.sources`：终端单先过 `TerminalFilter`，再用门店 POS 绑定（终端测试槽）；没有绑定退回终端账户并告警；n_pay_acquiring V2 回填 | 偏差 6 |
| NP-7 | near-pay `535b2e1cd` | 设备号只取账户设置；新增 `LinePayReplyPolicy`，付款明确拒绝的码判 FAILED | 一致 |
| PK-3 | Pocket `540258d2` | `CardCheckout.collectScanned`；`CardCollect` 刷卡、扫码共用 `collectWith`，只在送凭证一步分开（`scanAndSubmit`）；`TerminalV1.code` 不传 product | 偏差 7 |
| NP-8 / NP-9 | near-pay `b9d53f4ca` | 草稿 `PosRefund` 并入；退款码表并入 `LinePayReplyPolicy`（线上、POS 共用）；`LinePayForms`、`AdapterRegistry` 声明 REFUND；删 `ConfiguredChannelProducts` 的 LINE POS 限制；n_pay_acquiring V3；`Product.voids()` 决定 AUTO 能否撤销 | 偏差 8 |
| PK-4 | Pocket `94f2ad2d` | `CardRefund.submit` 读不读卡只看 `needCard`；没有 needCard 的旧台账才按收款方式 | 一致 |

偏差与未完成：

5. **PK-2 保留了旧资料的推断**：两个字段都没有的旧行仍按渠道、方式字串推；`decodeSubOrder.terminal()` 没改（ai-shop 子单详情的付款项还不带 payEntry，扫码单有 paymentMethod，已能判成终端收款）。
6. **NP-6 的测试与回填范围**：用 `AcqTerminalHttpTest`（门店 POS 绑定换账户后终端单走绑定账户）与 `AcqFlywayMysqlTest`（回填：一致的补、不一致的跳过、已有与退役的不动）代替单独的迁移测试类。终端单在绑定分支不再受 `mer_terminal_product` 限制（ADR-070）；退回分支仍用终端账户与获准产品。
7. **PK-3 只到收款流程**：还没有画面调用 `collectScanned`（相机扫码入口待定）。付款码不进台账；送码前台账就记「已提交」，重启后只查不撤。
8. **NP-8 / NP-9**：迁移只改 `LINEPAY_POS_SCAN` 的退款规则（PARTIAL、间隔 ≥ 60 秒），**不改启停**——由运营在给 LINE 账户配好 `deviceProfileId` 后再启用。NP-9 的判断落在渠道产品声明 `Product.voids()`（有撤销调用或「先查原交易再选退法」），测试在 `LinePayPosRefundTest`、`NewebPayPosCardTest`，终端预建退款的刷卡与钱包撤销由 pay-svc 原有用例回归；没有另建 LINE POS 的 `TerminalRefundPrepareTest`。
9. **未做**：ai-shop 显示「LINE 退款拒绝原因 5 条（三语）」——near-pay 退款视图还不带渠道码（`REFUND:1163`），ai-shop 远端失败只记状态值；要先在 near-pay 退款视图带出渠道码，再加词条。

上线前（交接）：

- 166 / .81 的 `n_trade`、`n_pay_acquiring` 都没有 Flyway 历史表：先由 root 执行基线（打开 `shop.trade.flyway.enabled`、`near-pay.acquiring.flyway.enabled` 会自动记基线），再跑 V2 起的迁移。166 应用库账号没有 DDL 权限，ai-shop n_trade V2（加 `ord_payment.pay_entry`）要 root 先执行。
- near-pay V2（回填一条门店 POS 绑定）、V3（LINE POS 退款规则）是数据迁移。
- LINE 两个账户要先配 `deviceProfileId`，再启用 `LINEPAY_POS_SCAN`（M3、M4 同批上线）。

测试：ai-shop `StoreOrderMysqlTest` 等 164 个通过；near-pay pay-channel 全过、pay-svc 496 个全过、pay-domain 只有主干原有的 `CodeShapeGuardTest` 与 `DdlInvariantsMysqlTest`（`invariants.tsv` 257 行、断言写 253）红；Pocket `core:n5pos` 146 个、`feature:orders`、`feature:sale`、`app` 单测通过。

### M5（2026-12-16，未推送）

分支同 M2–M4（ai-shop `claude/scan-pay-m1`，near-pay `claude/scan-pay-m2`）。

| 任务 | 仓库 / 提交 | 落点 | 与 §2.3 |
|---|---|---|---|
| NP-12 | near-pay `09581a50c` | 新增 `CheckoutSessionExpiry`（SQL）与 `CheckoutSessionExpiryJob`：到期仍 OPEN 的会话分批写 EXPIRED，PAYING 的不动；与过期关单共用 `near-pay.acq.expiry.*` 开关与节奏。`InternalOrderPort.OrderQuery` 加可选 `refresh`：未付的单先经 `QueryPaymentUseCase` 补查未决尝试（同一节流） | 偏差 10 |
| AS-5 | ai-shop `df5d83064` | `AcquiringOrderApi.OrderQuery` 加可选 `refresh`（空不发）；`StoreTerminalPaymentPort.query(…, refresh)` 默认方法；`StoreTerminalPaymentServiceImpl.reconcile` 带 refresh，推送与用户操作仍只读 | 一致 |
| NP-10 | near-pay `a5d32fc8d` | `RefundStatusQuery.of(type, method, …)`：Apple Pay 退款补查要 `PaymentMethod=APPLEPAY`（与付款补查同一口径，Google Pay 不核对） | 偏差 11 |
| NP-10 | near-pay `d8872c710` | `RefundHooks.refusal`（与派发同一查询、同一选择规则）→ `ChannelAdapter.refundRefusal` → `ChannelAdapters` / `RouteSelector`；`TerminalRefundPrepare` 对部分退款预判，渠道会拒就回 `PAY_ORDER_STATE`，参数是拒绝码（`PARTIAL_BEFORE_CAPTURE` / `CAPTURE_IN_PROGRESS`），不预占；查不通照常预建。预建 / 查退款端点的拒绝也带上参数（与订单端点共用一处） | 偏差 11 |
| NP-11 | near-pay `19a647f3a` | U1 由 LINE v3 文档定案：`GET /v3/payments/requests/{transactionId}/check` 回 0110 = 已授权、待确认。`PaymentChannel.confirmCheck`（LINE 线上声明）→ `ConfirmChecks` / `ChannelAdapter.awaitingConfirm`（按冻结路由发、记出站报文）；新增 `RedirectConfirmJob`（随 `near-pay.acq.probe.enabled`）：REDIRECT_CONFIRM 产品发出 2–30 分钟仍未决的尝试，0110 就经浏览器回跳同一个 `ContinuePaymentUseCase` 补 confirm，其余码不定案。checkout-h5 删掉冻结的 `/linepay/confirm|cancel` 路由与 `POST …/linepay/confirm` 调用（后端已无此端点，回跳由 `/checkout/v1/return` 确认）；请求日志对旧路径的脱敏规则保留 | 偏差 12 |
| 拒绝原因 | near-pay `efb424af5`；ai-shop `4b9f65d46`；Pocket `c48ec88b` | near-pay 终端退款视图加 `failCode`（失败 / 被拒时最近一条观察的渠道状态，如 `REFUND:1163`、`PARTIAL_BEFORE_CAPTURE`）。ai-shop 终端退款预建：`PAY_ORDER_STATE` 带 `PARTIAL_BEFORE_CAPTURE` / `CAPTURE_IN_PROGRESS` 时转成新错误码 `PAY_REFUND_BEFORE_CAPTURE`（70200）/ `PAY_REFUND_CAPTURE_IN_PROGRESS`（70201），简中 / 英 / 阿三语词条，术语表重生成。Pocket `CardRefund.CHANNEL_REFUSAL_TEXT`：LINE 5 个退款拒绝码与蓝新两个本地拒绝码给店员看得懂的繁中提示 | 偏差 13 |
| PK-3 画面 | Pocket `66b362f1` | `CardCheckout.scansCodes`（P3 `CardCollect` 为真）；H08 扫码页在 P3 上把扫到的码经 `ScannedPayCode`（只在内存、取走即清）交给收款页，`N5CardScreen` 调 `collectScanned`，与刷卡共用台账、查询、挂起复核；失败后重试回扫码页重扫 | 偏差 14 |

偏差：

10. **NP-12 落点**：`AcqCheckoutRepository` 已在代码形状白名单（只许减），过期 SQL 单独成类；ai-shop 查询的 `refresh` 只在补偿对账带（AS-5），没给用户操作的查询加。
11. **NP-10 范围**：预判只对部分退款做（全额退款当天可撤销，派发时按路由选）；用的是现有错误码 `PAY_ORDER_STATE` + 参数，没有新增 shop-base 错误码与三语词条——ai-shop 与 Pocket 要按参数显示「请款前不能部分退款」时再加。「实际动作写入操作明细」无需改：出站报文的 `api` 已记 `NEWEBPAY_CANCEL` / `NEWEBPAY_CLOSE`，取消授权的渠道状态带 `CANCEL:` 前缀。

12. **NP-11 落点**：没有改 `ProbeDispatcher`、`CheckoutReturns`——补查只读、不推进；补 confirm 是独立的定时任务，复用回跳的 `ContinuePaymentUseCase`（同一条幂等与状态机）。LINE 文档没说 confirm 的截止时间，窗口先定 30 分钟（`RedirectConfirmJob.Settings`）。
13. **拒绝原因的三语**：ai-shop 的三语是服务端词条（简中 / 英 / 阿，与现有 `messages*.properties` 一致）；Pocket 是台湾店员用的繁中固定文案（与 `CardRefund` 其余提示同一口径）。ai-shop 终端退款行的 `fail_code` 仍记错误码名（现在可以是 `PAY_REFUND_BEFORE_CAPTURE`），执行后的远端失败仍只记状态值；LINE 的 5 条拒绝原因由 Pocket 直接读 near-pay 视图显示。
14. **PK-3 画面不是相机**：用的是 P3 侧边扫描键（`OnScan`，与其余扫码页同一个来源）；没在模拟器上点过，只有单测与编译。

测试：near-pay pay-channel 208、pay-svc 497 全过（之后 `AcqH5LinePayReturnHttpTest` 2、`AcqTerminalRefundPrepareHttpTest` 12、`LinePayChannelTest` 9 通过；checkout-h5 tsc、vitest 265、构建、体积 96.9 KB / 102 KB 通过），pay-domain 只有主干原有的 `CodeShapeGuardTest` 红；ai-shop `StoreOrderMysqlTest` 76、`AcquiringStoreTerminalPaymentPortTest` 15、`AcquiringStoreTerminalRefundPortTest` 5、`BackendI18nParityTest`、`ErrorCodeUniqueTest` 通过；Pocket `core:n5pos`（`CardRefundTest` 31、`CardCollectTest` 53）、`feature:sale`、`feature:orders`、`app` 单测通过（`api-catalog.json` 行号已重生成）。

### M6（M6a、M6b 已上 main；M6c 已实现未推送；M6d 等 M6a 上线跑满对账周期）

方案见 §2.3「M6 结构收敛」；Q1–Q7 已按推荐拍板，AC14–AC22 补进 §0.1。

#### M6a（2026-12-16，ai-shop 分支 `claude/scan-pay-m1`，未推送）

落点：
- 迁移 `shop-core/.../db/n_trade/V3__collection_attempt_entry.sql`（**DDL，166 要 root 先执行**）；设计 DDL 四份副本手工同步（本机没有 ai-shop-slim，`gen-retail-ddl.py` 跑不了）；实体 `OrdTerminalPayment` 由 `gen-trade-entities.py` 重生成。
- `CollectionEntry`（四种入口常量）、`CollectionAttempts` / `CollectionAttemptsImpl`（收款码、付款链接的占位、建成、拒绝、不明、撤回、对账）；`StoreTerminalPaymentServiceImpl` 改写 `entry`、终端发起前 `revokeActive`（Q2）、`apply` 不碰收款码行、`reconcile` 顺带收尾收款码。
- `spi/pay/CollectionStatusPort` + 网关实现 `paybridge/StoreOrderCollectionStatuses`（`receipts` 取现状、`voidLink` 作废）。
- `paybridge/CollectionNumbers`：SOC / BZK 单号一处生成（AS-7）。
- `StoreOrderCollectionService.create`：先 `begin` 再调 near-pay；`StoreOrderServiceImpl.cancel` 先撤回尝试表里的收款码再整单作废。
- 新错误码 `STORE_ORDER_COLLECTION_IN_PROGRESS`（20035，三语）。

偏差：
1. **PK-5、AS-13 不做**：Q1 换码让「Pocket 丢了内存里的码」不再是问题——重新出码就是新请求键，旧码自动 REPLACED；Pocket 不需要读回尝试，应答也不必加 `attemptNo`。
2. **AS-11 没有新建合并任务类**：沿用 `StoreTerminalPaymentReconcileJob`（自带定时器与开关），由 `StoreTerminalPaymentServiceImpl.reconcile` 调 `CollectionAttempts.reconcile`。按收款单列表补账的 `StoreOrderCollectionReconcileJob` 原样保留作兜底（V3 之前的 SOC、不带单号的 BZK），M6d 再定去留。
3. **AS-10 未做**：「＋收款」带门店订单号的 BZK 仍不落行，由兜底任务补账。
4. **AS-12 只做了一半**：列表已含收款码行（多 `entry`、`presentAs`），撤回对收款码行有效；`checkoutUrl` 不存表，列表里没有。
5. `REPLACED` 行不进对账：旧码在 near-pay 由「换一组码」作废，万一顾客已付，由兜底任务按收款单列表补账。
6. 没有支付单号的占位行（建单前崩溃）过了 `expire_at` + 5 分钟记 `EXPIRED|NOT_CONFIRMED` 放开子单。
7. **过期、作废的码再查一天（X77，2026-12-25）**：near-pay 在渠道没出结果时不关单，过了有效期却回 `EXPIRED`，这边因此放开了子单，之后付成又丢了推送就没人发现。`StoreTerminalPaymentReconcileJob` 每轮多查一批：`EXPIRED` / `CANCELLED`、有支付单号、了结不到 24 小时、`ord_payment` 里还没有这笔。不加列，用 `updated_at` 记上次查的时间，间隔随了结时长加倍、最多一小时（每张码一天约 30 次）。快捷支付自动取消因此改看 `settled_at`，不会被复查推迟。`EXPIRED` 仍算不占子单，否则渠道没结果时店员收不了现金。
8. 架构测试 `implsMustLiveInDedicatedPackage` 多一条 `StoreOrderCollectionStatuses`（与同包的 `StoreOrderOpenCollections`、`StoreOrderCollectionRefunds` 同样的既有违例，主干本来就红）。

测试：ai-shop `StoreOrderMysqlTest` 79、`StoreOrderCollectionServiceTest` 7、`TradeSchemaMysqlTest`、`BackendI18nParityTest`、`ErrorCodeUniqueTest`、`AcquiringStoreTerminalPaymentPortTest`、`PaymentCollection*` 等共 226 通过；`gen-mysql-test-schema --check`、术语表 `--check` 通过；`gen-trade-entities --check` 只剩主干原有的 4 个实体。较大一轮（315）里 8 条红全是主干既有（marketing→promotion 依赖、`ManualAdmissionMapper` 旧表 SQL、`StockPort.restore`、美业两条 IT 的库类型断言、上条 7）。

#### M6b（2026-12-16，near-pay 分支 `claude/scan-pay-m2`、ai-shop 分支 `claude/scan-pay-m1`，未推送）

落点（near-pay）：
- 新包 `acq/app/refund`：`RefundPolicy`（八步）、`CatalogRefundRule`（第 4 步）、`RefundAsk`、`RefundDecision`、`RefundLimit`（开放应用、终端日额度同一条规则）、`RefundErrors`（冲突翻译一处）。
- `RefundCommands.request(base, lockFirst, admit)`：事务第一条语句先锁额度维度，再判重放，新请求才过准入；摘要改 `(payOrderNo, amount, kind)`，旧摘要重放照认。
- 四个入口改调准入：`AcqBizRefundService`（退款单号必传，删随机 `BZR…`）、`InternalOrderEntry`、`OpenRefundEntry`（补上终端单拦截）、`TerminalRefundPrepare`（撤销 / 退款、读卡、额度移入准入；反向规则：没有终端号的单不能预建）。
- `RefundRepository.historyOf` / `storeRequestedSince`，`RouteSelector.refundRule` / `accountStatus`。
- 约束测试 `RefundAdmissionGuardTest`：除准入外不得再比 `refundableMinor()`、自拦终端单、自写冲突翻译。

落点（ai-shop，AS-14）：错误码 70202–70207（账户停用、不支持退款、只能全额、超过可退天数、次数用完、间隔太近）三语；`payclient/PayRefusals` 一处把 near-pay 的 `PAY_ORDER_STATE[原因]` 翻成这些码，B 端收款单退款（`RemoteBizPaymentAppService.unwrap`）与终端预建（`AcquiringStoreTerminalRefundPort`，原 `CHANNEL_REFUSALS` 并入）共用；`POST /biz/payment/refund` 的 `outRefundNo` 改必填（`@NotBlank`）；b-app 收款流水页退款每次确认生成一个 `outRefundNo`。

偏差：
1. **准入放在 `acq/app/refund`，不是 `acq/core/refund`**：要用目录与账户（`RouteSelector`），而 `LayerGuardTest` 不许核心依赖 `acq.app`。
2. **新原因不加 near-pay 错误码**：near-pay 用 ai-shop 发布的 shop-base 固定版本（0.1.1），沿用 NP-10 的做法放在 `PAY_ORDER_STATE` 参数里，由 ai-shop 翻译（AS-14）。
3. **第 5 步（渠道预判）只在终端预建时问**：立即派发的入口由派发时的退款路由（`RefundHooks`）做同一个判断，准入再问就是对同一笔原交易查两次渠道。
4. **终端预建不进复核**（AC20 只覆盖三个普通入口）：预建退款要 `review_status = APPROVED` 才能由终端执行，复核通过后 `approve` 会直接开渠道操作，与「等终端执行」冲突；要支持得另设「待复核的预建」状态，留 M6c 之后再定。
5. **Q5 前提不成立**：「ai-shop 的调用都带单号」——Pocket 带，b-app 收款流水页（`pay-flow/index.vue`）**不带**。已改 b-app 并把 ai-shop 端点改必填；**上线顺序：b-app 新包先于（或同时于）near-pay**，否则旧包退款回 400。开工前要查的 166 请求日志**未查**（需要连 166，未获授权），上线前须查有没有别的调用方不带单号。
6. **测试种子改了**：`MerAccountSeed.openProduct` 的目录行原来写 `FULL_ONLY`（从没生效），第 4 步生效后拦住了部分退款用例；改为 `PARTIAL`，与正式目录蓝新一次付清（`V18`）一致。
7. 异常款退回（`requestException`）没并进准入（退款篇 §2.3 末条），也还不能重放；留 M6c。
8. 开放 API 的 HTTP 用例原先用「超可退余额且超日额度」的金额测额度；准入先判可退（第 1 步）后判额度（第 6 步），该用例改断言超额，额度由 `RefundPolicyTest#step6…` 覆盖。

上线前（沿用 §2.3）：导出 166、.81 的 `mer_product_catalog` 逐项核 `refund_mode`、`max_partial_refunds`、`refund_interval_seconds`、`refund_window_days`——第 4 步让它们在申请时生效，配错的产品会拦住现在能退的单（本地测试种子就是一例）。

测试：near-pay pay-domain 916（只有主干原有的 `CodeShapeGuardTest` 红：`AcqBizPaymentQueryService` 两条，与本期无关；本期新增的方法超长已拆掉）、pay-svc 498、pay-portal 146 全过，`RefundPolicyTest` 11、`RefundAdmissionGuardTest` 通过；ai-shop `PayRefusalsTest`、`AcquiringStoreTerminalRefundPortTest`、`RemoteBizPaymentAppServiceTest`、`BackendI18nParityTest`、`ErrorCodeUniqueTest` 等通过（`BizEndpointPermTest` 两条红是 `/biz/print/*`，主干既有）；b-app `vue-tsc` 4 条错误都在 `print-templates`、`utils/slug.ts`（缺 `pinyin-pro`），本期文件无错。

#### M6c（2026-12-16，near-pay、ai-shop、Pocket 本地提交，未推送）

落点：
- **NP-20 转人工**：`ProbeResult.Park`（新的补查结论）；`ProbeDispatcher` 对退款——产品没有退款查询 → 立即 `MANUAL:NO_REFUND_QUERY`；发出满 3 小时（30 分钟一次，约 6 次）仍不明 → `MANUAL:PROBE_EXHAUSTED`。`ChannelOperationRepository.park`：清空 `next_probe_at`、`recovery_path = MANUAL`、原因写 `last_result`；操作留在等待态，不再进补查扫描，运营手动补查仍可再查。
- **NP-21 人工定案**：`acq/ops/RefundManualConfirmations`（待人工确认列表按数据范围；判成功要带渠道退款号）经 `RecoveryTemplate.concludeReviewed` 记复核观察，走与渠道回调同一条结案路径。运营端 `GET /refund-confirmations`、`POST /refund-confirmations/confirm`（`pay:order:view` / `pay:order:compensate`，进审计 PAY_REFUND）。已切到审核与工单服务时（`RefundManualConfirmOpsKitSubject`，三级）只送审，通过后才定案，审批单号记在审计。
- **NP-18 应答码口径**：`spi/ReplyPolicy`（只列「明确不受理、钱没动」的码，表外一律不明）；`LinePayReplyPolicy` 改为它的实现；新增 `NewebPayReplyPolicy`（NDNF-1.2.6 §5 錯誤代碼表），蓝新 Close / Cancel 的非 SUCCESS 不再一律判拒绝。
- **AS-15 / PK-6 显示**：near-pay B 端退款列表（`AcqBizRefundService.recent`）与终端 `RefundView` 加 `pendingReason`（`MANUAL_CONFIRM`），状态仍是处理中；ai-shop `PayBizFacade.RefundView` 透传，b-app 收款流水「退款中 · 待人工确认」三语；Pocket `TerminalRefund.pendingReason`，处理中时向 near-pay 查一次，提示改为「處理中 · 待人工確認」。

偏差：
1. **没有新增退款状态 `MANUAL_CONFIRM`**：`acq_refund.status` 实际有 CHECK（`ck_acq_refund_8`，计划里「没有 CHECK」不对），加状态要 DDL；而操作表已有 `recovery_path`、`next_probe_at` 正好表达「停探、转人工」。退款保持 PROCESSING，「待人工确认」是由操作推出的子原因——与 Q4「处理中的子原因、三值结论不变」一致，所有按 PROCESSING 判的调用方不用改，也不用 DDL。
2. **工单不是 near-pay 自动建的**：审批出口要求提交人是运营员工号，系统身份不能送审；所以是运营在待人工确认列表里提出结论时建审批单（与「人工确认到账」同一套 `PendingActionSubject`），通过后回调定案。未切到审核服务的部署当场定案并记审计。
3. **「查满 6 次」按时长算**（发出后 3 小时，补查间隔 30 分钟）：操作表没有补查次数列，按时长不用加列。运营对已停的单手动补查时也会因时长直接停住（不真查）——要再查得先定案或改间隔，留作后续。
4. **NP-18 只做了应答码口径**：`RefundSpec` 的 Key / Partial / VoidSupport / frozenDetail 重组没有做——现有 `Product` 已集中声明退款调用、查询、路由并由 `ProductBuilder` 校验；蓝新实际已是 `VIA_ORIGINAL_HISTORY` 且有退款查询（计划里「蓝新改 VIA_PAYMENT_QUERY」不需要）。**NP-19（目录 `refund_mode` 与产品声明对账）未做**：目录行散在旧支付库与收单库两套迁移里，对账要先定以哪套为准，留到库表收敛。
5. **蓝新口径变化是行为变更**：表外的码（如 TRA10045「退款中或退款失败」、TRA10051「取消授权失败」、NOR1001 连线异常）原来判拒绝、立即释放预占，现在判不明 → 查原单退款状态，仍不明 3 小时后转人工。原来的做法可能把已在退的款判成失败、让店员再退一次。
6. **AS-15 只覆盖 B 端收款流水的退款列表**：支付单详情里的退款行（`AcqBizPaymentQueryService`）没加——该类已超代码形状上限（主干既有 310 → 328），再加会让闸门更红；门店订单的终端退款（ai-shop 本地表）也没带子原因，Pocket 直接问 near-pay。
7. **运营端页面没做**：接口已有，ops-web 的「待人工确认」列表与判定表单另起。

测试：near-pay pay-channel 209、pay-domain 919（只有主干既有的 `CodeShapeGuardTest` 红）、pay-svc 498、pay-portal 146；ai-shop 相关 17；Pocket `:core:n5pos:test` 150 + 新增 1；b-app `vue-tsc` 无新增错误。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-16 | 草稿：对照三个仓库的 `origin/main` 制定计划，等待确认 AC 以及 D1、D3 |
| 2026-12-16 | 用户确认 AC，开工 M1。三个仓库各开分支 `claude/scan-pay-m1`（ai-shop 基于 `9d635d3af`，near-pay 基于 `010578222`，Pocket 基于 `0c48171c`；ai-shop、Pocket 主分支在计划之后又各有新提交，已核对不影响 M1 范围） |
| 2026-12-16 | M1 六项完成并提交（各仓库 `claude/scan-pay-m1`，未推送），见 §6 |
| 2026-12-16 | D3 定稿：终端只管密钥与安全校验（终端、门店、密钥），渠道归门店（ADR-070）；M3 的 NP-6、NP-7 随之改写 |
| 2026-12-16 | D1 定稿（ADR-071）；用户同意只读访问 166、.81 做 M0 与 Flyway 基线比对 |
| 2026-12-16 | M0 完成（§6）：LINE POS 产品停用、LINE 账户缺设备号、NP-6 只需回填一条、两库结构与设计 DDL 一致；FW-1/FW-2 基线改为直接用设计 DDL |
| 2026-12-16 | M2、M3、M4 完成并提交（三个仓库，未推送），见 §6；NP-11 待 U1；M5 其余与 M6 未开始 |
| 2026-12-16 | M5 完成 NP-10、NP-12、AS-5（未推送），见 §6；NP-11 仍待 U1；M6 待拍板 |
| 2026-12-16 | U1 定案；NP-11、拒绝原因（三仓库）、PK-3 扫码画面完成，见 §6 M5；M6 未开始，待另起 TDD 段落拍板 |
| 2026-12-16 | M0–M5 三个仓库合并进 main 并推送；M6 方案草稿写入 §2.3（拆 M6a–M6d，待拍板 Q1–Q7） |
| 2026-12-16 | 用户拍板 Q1–Q7 都按推荐；补 AC14–AC22；开工 M6a |
| 2026-12-16 | M6a 实现并本地提交（偏差见 §6 M6a：PK-5、AS-13 不做，AS-10 未做，AS-12 半做） |
| 2026-12-16 | M6b 实现并本地提交（near-pay 与 ai-shop）；Q5 前提不成立（b-app 不带单号，已改，见 §6 M6b 偏差 5） |
| 2026-12-16 | M6a、M6b 推上 main；M6c 实现并本地提交（三个仓库；偏差见 §6 M6c，NP-19 未做）；M6d 等 M6a 上线跑满对账周期 |
| 2026-12-25 | 补 AC23：过期、作废的收款码了结后一天内继续回查（X77，偏差见 §6 M6a 第 7 条） |
