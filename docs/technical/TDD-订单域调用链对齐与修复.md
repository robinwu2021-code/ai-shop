# TDD 订单域 · 调用链对齐与修复

> 状态：**已合入 main**（2026-12-18，交接见 [docs/handoff/order-domain-align-2026-12-18](../handoff/order-domain-align-2026-12-18/README.md)；批次一、二、三、四、六、八已提交，五核实后撤回，七核实后只做了两件小清理，见 §4）· 代码基线：`origin/main` @ `325106d34` · 分支：`claude/order-domain-align`
>
> 本篇三部分：§1 调用链（现状）、§2 待修复问题清单、§3 修复方案（对照 §1 的环节与 §2 的编号）。
> 路径缩写：`SC` = `backend/shop-core/src/main/java/ai/neargo/shop/trade`，`GW` = `backend/shop-gateway/src/main/java/ai/neargo/shop`。
> 前端范围（2026-12-17 用户确认）：只有 **Pocket**（代码在 `ai-shop-bapp`）、**H5**（`checkout-h5`）、**运营端**（`ops-web`）。本仓库的 `b-app`、`c-app` 不在范围内，它们调用的后端入口只作为「待清理的旧路径」列出。
> 标「已核实」的条目在主分支上读过代码；标「待核实」的来自 v2 上的调查，主干代码与主分支一致，但行号未逐一复核。

---

## 1 调用链（现状）

一张订单从建到看，经过五个环节：**入口 → 建单 → 收款 → 回写 → 列表**。下面按环节列。

### 1.1 入口 → 建单

表：门店订单 `ord_store_order`（实体 `OrdSubOrder`），合并支付单 `ord_pay_group`（实体 `OrdOrder`）。

| # | 入口 | 行业 | 端点 | 建单实现 | 写的表 | 类型 / 来源 |
|---|---|---|---|---|---|---|
| E1 | 立牌、固定码（H5 扫码） | 零售 | `POST /public/standee/order`（`GW/portal/pub/StandeeOrderController`） | `StandeeOrderService.order` → `StoreOrderCollectionService.quickOrder` → **建单甲** | 门店订单 | `QUICK_PAY` |
| E2 | 刷卡 | 零售 | `POST /biz/store-orders`，再 `POST /biz/store-orders/{no}/terminal-payments` | **建单甲**；收款只写 `ord_terminal_payment` | 门店订单 | 请求体 `orderKind` |
| E3 | 快捷支付「＋收款」 | 零售 | `POST /biz/payment/collection`（`GW/portal/biz/pay/BizPaymentController`） | `StoreOrderCollectionService.collect` → `quickOrder` → **建单甲** | 门店订单 | `QUICK_PAY`，行类型 `CUSTOM` |
| E4 | 收银开单、挂单后付款、断网补传 | 零售 | `/biz/store-orders`、`/biz/register/hold-payments`、`/biz/store-orders/offline-import` | **建单甲**（`create` / `withHeldSale` / `importOffline`） | 门店订单 | `NORMAL`，`STORE_SALE` |
| E5 | C 端商城下单（前端不在范围，后端入口仍在） | 零售（线上） | `POST /mp/order`（`SC/api/mp/MpTradeController`） | `OrderServiceImpl.create` → **建单乙** | 合并支付单 + 门店订单 | `order_kind` 走库默认，`LEGACY_FUNDED` |
| E6 | 美业顾客下单、柜台代客 | 美业 | `/mp/checkout/{op}/orders`、`/biz/service-orders/counter-quotes/{op}/orders` | `CheckoutServiceImpl` / `CounterOrderPlacementServiceImpl` → **建单乙** | 合并支付单 + 门店订单 | `caller=BEAUTY` |
| E7 | 餐饮点单（桌码、店员） | 餐饮 | `/mp/x/food/stores/{s}/batches`、`/biz/x/food/stores/{s}/batches` | `DiningOrderServiceImpl` → `IndustryOrderServiceImpl.place*` → **建单丙** | 合并支付单 + 门店订单 | 后付 `DINE_BATCH`；`admission_kind` 不赋值 |
| E8 | 餐饮后付整桌结帐 | 餐饮 | `POST /biz/x/food/checks/checkout` | `DiningPostpayCheckout` → `IndustryStoreOrderPort.create` → **建单甲** | 门店订单 | `caller=FOOD`，`DINE_IN` |
| E9 | 外部渠道单（外卖等） | 餐饮 | 无前端，插件推送 | `IndustryChannelOrderServiceImpl` → **建单丁** | 合并支付单 + 门店订单 | `CHANNEL`，`PLATFORM` |
| E10 | 平台商城（商户买方案） | — | `/biz/stores/{s}/mall/orders` | `MallForwarder` 转发给 platstore | 不进 `ord_*` | 不属于本域 |
| E11 | 卡项核销 | 美业 | `/biz/entitlement-uses` | — | `ord_ent_service_order` | 独立表 |

四套建单实现，各自直接 insert：

- **建单甲** `SC/service/impl/StoreOrderServiceImpl.create`
- **建单乙** `SC/service/impl/OrderServiceImpl.doCreate`
- **建单丙** `SC/.../IndustryOrderServiceImpl.persist`
- **建单丁** `SC/.../IndustryChannelOrderCommitter.commit`

### 1.2 收款

| 方式 | 发起 | 记在哪 |
|---|---|---|
| 刷卡（终端） | `BizStoreOrderTerminalPaymentController` → `StoreTerminalPaymentServiceImpl` → near-pay `AcquiringOrderApi` | 收款尝试 `ord_terminal_payment` |
| 出码、付款链接 | `StoreOrderCollectionService.collection`，单号 `SOC|门店|订单|requestKey` | near-pay 支付单 + 回执后 `ord_payment` |
| 现金、线下 | `OfflinePaymentMapper` | `ord_payment` |
| 商城线上支付 | `OrderServiceImpl`（合并支付单） | `ord_pay_group` |
| 餐饮先付（C7 开关关） | `IndustryCheckoutServiceImpl` 自建 `FOOD_CHECK` 支付单 | 不走门店订单收款 |

### 1.3 回执 → 订单状态

入口只有一个：`InternalOrderPaymentResultController` → `OrderPaymentResultServiceImpl.receive`，按事件类型分流。

- 刷卡：`StoreTerminalPaymentServiceImpl.apply` → `settle` → `StoreOrderSettlementServiceImpl.attachCollection` → `settle`
- 收款码：`storeOrderCollection` → `attachCollection` → `settle`
- 商城单：`succeeded` → `OrderRepairPortImpl.markPaid` → `OrderServiceImpl.markPaid` → `statusWriter`
- 晚到付款：`latePayment` → `recordLateOnline` → `LateCollectionReturnJob` 自动退

### 1.4 付清 → 回写行业单

- 餐饮：`DiningPaidEventConsumer`（在餐饮插件）订阅 `STORE_ORDER_PAID/CANCELLED`，只认 `caller=FOOD`；结帐单改 `SETTLED`、账单改 `CLOSED`；轮询兜底。
- 美业：`StoreOrderSettlementServiceImpl.settle` 内直接调 `admitStoreOrderPaid`；另有 `SC/job/BeautyStoreOrderPaidConsumer`（在核心模块）。
- 零售：没有行业单，不回写。

### 1.5 退款

门店订单统一入口 `StoreOrderRefundServiceImpl.refund`（`/biz/store-orders/refunds`）。并行的还有：商城售后 `AfterSaleServiceImpl`、终端退款 `BizStoreOrderTerminalRefundController`、支付页退款 `/biz/payment/refund`、运营端 `OpsPaymentResolutionController`、异常收款退回 `BizAbnormalPaymentController`。

### 1.6 列表

| 端 | 页面 | 端点 | 查询服务 | 状态口径 |
|---|---|---|---|---|
| Pocket（代码在 `ai-shop-bapp`） | — | `GET /biz/order`（带 `orderChannel`）、`/biz/order/summary` | `OrderPageQueryServiceImpl.page` | `pay_state` / `progress` |
| （旧路径，无在范围的前端调用） | — | `GET /biz/order`（不带 `orderChannel`） | `MerchantOrderServiceImpl`（旧） | 旧 `status` |
| 运营端 | `ops-web/app/orders/page.tsx` | `GET /ops/orders` | `MerchantOrderServiceImpl.opsList`（旧） | 旧 `status` |
| 运营端（near-pay 的 ops-web） | — | `GET /ops/store-orders` | `OrderPageQueryServiceImpl.opsPage` | `pay_state` / `progress` |

---

## 2 待修复问题清单

严重度：**高** = 线上会错或已经错；**中** = 行为不一致、容易出错；**低** = 维护成本。

### 2.1 缺陷

| 编号 | 环节 | 问题 | 严重度 | 核实 |
|---|---|---|---|---|
| B1 | 列表、回写 | 主分支没有 v2 上的三个堂食修复：列表与计数会列出点菜单（`20a511dbd`）；点菜单未结帐的付款状态、销量排行口径（`eb31012a3`，含迁移 V771）；断网整桌现金补传记不到结帐单（`629bea24c`） | 高 | 已核实：主分支 `OrderPageQueryServiceImpl` 无排除条件 |
| B2 | 收款 | `ManualAdmissionMapper.storeOrderMoney` 读 `ord_store_collection.sub_order_no`。这张表只在旧库 V695 建过，门店交易库基线 `n_trade/V1` 里没有；而收款实际写 `ord_payment`。该语句也不在 `known-trade-prepare-failures.txt` 里 | 高（待确认线上交易库有没有这张表） | 已核实代码；线上库未查 |
| B3 | 列表 | 运营端订单页传 `fulfillType`，`OpsOrderController` 的 `/ops/orders` 没有这个参数，筛选不生效 | 中 | 已核实 |
| B4 | 列表 | `/ops/orders` 不按订单类型过滤，点菜单、快捷支付单混在订单里 | 中 | 待核实 |

### 2.2 入口与建单

| 编号 | 问题 | 严重度 | 核实 |
|---|---|---|---|
| C1 | 四套建单实现各自 insert。订单行、状态初始化、渠道推导、投影回调各写四遍，改一处要动四处 | 中 | 待核实行号 |
| C2 | **撤回**（批次二核实）：这三处不是遗留代码。`OrderPlacementPort` 是 `TDD-主干挂接端口` §2.6 定的 T1 开单端口，只在 `shop.store.mappers.trade.enabled=true` 时装配，是三业开单的目标接缝；`PaymentPort` 在 `spi.pay`，`OnlinePaymentService` 在用；`CreateOrderHandler` 是订单服务 2.0 的下单主干。保留的问题只有一条：T1 的单号是 `SO/PO+hash`，与现行 `OS/OD` 号段规则不一致，接入前要对齐 | 低 | 已核实 |
| C3 | `StoreOrderCollectionService.collect` 在沙箱门店、顾客自填金额、带别的业务单号时只建 near-pay 支付单，本仓库没有订单。代码注释写明是有意为之 | 中（要决策） | 已核实 |
| C4 | 仓库内 `checkout-h5` 调 `/checkout/v1/codes/{code}/orders`，代理到 near-pay，不经 `/public/standee/order` | 中（要确认哪个在用） | 已核实代码；线上流量未查 |
| C5 | 来源、类型、准入方式是裸字符串：`caller`、`order_channel`、`admission_kind` 没有枚举；`order_kind` Java 里三个值，库注释多一个 `SERVICE_USE` | 中 | 待核实 |
| C6 | E5 的 `order_kind`、E7 的 `admission_kind` 不赋值，靠库默认值 | 低 | 待核实 |
| C8 | 美业顾客自助下单（E6 的 `/mp/checkout/{op}/orders`）不写 `caller`，只有柜台代客写 `BEAUTY`。这类单在列表里按零售算 | 中 | 已核实：`OrderServiceImpl.doCreate` 只在 `counter` 分支赋值 |
| C7 | 餐饮后付一桌两类单：点单建 `DINE_BATCH`，结帐再建一张门店订单。B1 的列表问题由此而来 | 中（设计如此，要有统一口径） | 待核实 |

### 2.3 状态与收款

| 编号 | 问题 | 严重度 | 核实 |
|---|---|---|---|
| S1 | 合并支付单的状态不经状态机：`StoreOrderSettlementServiceImpl.settle` 直接改 `PAID`；`StoreOrderServiceImpl` 取消时直接改 `CANCELLED`。两处都带了 `status=WAIT_PAY` 条件 | 中 | 已核实 |
| S2 | `GW/payclient/impl/SandboxSkuSettlement.completeRefund` 用 SQL 字面量把门店订单写成 `REFUNDED` | 中 | 已核实 |
| S3 | 收款尝试两处绕过 `CollectionAttemptStatus.move`：`StoreTerminalPaymentServiceImpl.update`、异常收款退回写 `RETURNED` | 中 | 已核实 |
| S4 | `PaymentStatus` 枚举没有 `OrdOrder.WAIT_CHANNEL_PAY`；旧图 `OrderStateMachine` 还在，与 `order/machine` 并存 | 低 | 待核实 |
| S5 | 核心模块认得行业：`settle` 里有 `beauty` 分支，`BeautyStoreOrderPaidConsumer` 放在 `SC/job`；餐饮的消费者却在餐饮插件。两个行业两种回写方式 | 中 | 已核实 |
| S6 | 餐饮先付在 C7 开关关闭时自建 `FOOD_CHECK` 支付单，不走门店订单收款 | 中 | 待核实 |

### 2.4 退款

| 编号 | 问题 | 严重度 | 核实 |
|---|---|---|---|
| R1 | 六条退款路径并行（§1.5），金额校验、状态回写、库存回补各有各的实现 | 中 | **已撤回**：落帐只有一处，见 §4 批次五 |

### 2.5 读侧

| 编号 | 问题 | 严重度 | 核实 |
|---|---|---|---|
| Q1 | 两套查询服务、两套状态口径（§1.6）。同一张单在 Pocket 与运营端看到的状态词可能不同；`/biz/order` 不带 `orderChannel` 的旧分支已没有在范围的前端调用 | 中 | 已核实入口 |
| Q2 | 订单详情的收款汇总（订单改造 Q4）没做 | 低 | 待核实 |

### 2.6 模型与库表

| 编号 | 问题 | 严重度 | 核实 |
|---|---|---|---|
| M1 | 合并支付单、门店订单、订单行、售后、报价各有两套实体（`SC/entity` 与 `shop-store-mybatis`），新的一套默认关闭 | 低 | 待核实 |
| M2 | D2 仍在双写：`StoreOrderProjection` 28 处调用加每分钟兜底任务 | 中 | 已核实：现为 10 处，按设计运行，见 §4 批次七 |
| M3 | 命名不统一：单号 `orderNo/subOrderNo` 对 `payGroupNo/storeOrderNo`；金额 `*Amount` 对 `*Minor`；类名还是 `OrdOrder/OrdSubOrder`；取值 `SUB_ORDER` 没改 | 低 | 待核实 |
| M4 | 订单代码还在 `shop-core` 的 `trade.*`，ADR-037 的目标包不存在；ADR-037「不重命名既有表」与 D1a 冲突 | 低 | 待核实 |

### 2.7 文档与接口

| 编号 | 问题 | 严重度 |
|---|---|---|
| D1 | `docs/api/store-order.openapi.json` 停在 11-24，缺退款、收款、终端收款、断网补传端点和 `caller` / `fulfillment` 字段 | 中 |
| D2 | `docs/technical/API清单/模块/订单.md` 停在 12-04，缺 `/biz/order/summary`、`/biz/order/money-summary`、`/ops/store-orders`、`/internal/trade/store-orders` | 中 |
| D3 | `docs/technical/README.md` 里订单改造各子项的状态过时；「C 系列」有两套编号 | 低 |

---

## 3 修复方案

原则：先止血，再收口。每批独立提交、独立可回退；后一批依赖前一批定下的口径。

| 批次 | 修哪些 | 落在调用链哪个环节 | 怎么修 | 档位 | 验证 |
|---|---|---|---|---|---|
| **一 止血** | B1 B2 B3 | 列表、收款 | B1：把 v2 的三个提交带到主分支（含 V771）。B2：先查线上交易库；没有那张表就删掉该子查询，同类收款已由 `ord_payment` 覆盖。B3：`/ops/orders` 加 `fulfillType` 参数，或前端去掉这个筛选 | 0（B3 加参数为 1） | 各提交自带的测试；`StoreOrderMysqlTest`；运营端页面实测筛选 |
| **二 建单收口** | C1 C2 C5 C6 | 入口 → 建单 | 抽一个门店订单写入点 `StoreOrderWriter`：补默认值、校验取值、推导渠道、写库、刷新投影；建单甲乙丙丁各自组装字段后调它。订单类型、受理方式、行业收进 `StoreOrderValues` 常量。加架构测试守住唯一写入点。四套流程合并成一套属于 T1 `OrderPlacementPort` 的范围（`TDD-主干挂接端口`），不在本批另起一套 | 2 | 新架构测试；四个入口各一条场景测试；`StoreOrderMysqlTest` |
| **三 状态收口** | S1 S2 S3 S4 | 收款 → 回执 | 合并支付单与门店订单的状态写入都走 `statusWriter`；收款尝试都走 `CollectionAttemptStatus.move`；沙箱退款改调统一退款。加架构测试：`status` 列只能由这两处写 | 1 | 架构测试；回执场景测试 |
| **四 回写统一** | S5 S6 C7 | 回写 | 付清只发 `STORE_ORDER_PAID` 事件，核心不再有 `beauty` 分支；美业消费者挪进美业插件，与餐饮同一做法。餐饮先付统一走门店订单收款后删 `FOOD_CHECK` 支付单。写明「点菜单 / 结帐单」哪一张算成交 | 2 | 美业柜台结帐、餐饮先付与后付各一条端到端场景 |
| **五 退款统一** | R1 | 退款 | 以 `StoreOrderRefundServiceImpl.refund` 为唯一执行点，其余五条路径改成调它的薄入口 | 1 | `P3-v89-退款回归` 清单；各入口退款场景 |
| **六 读侧统一** | Q1 Q2 B4 | 列表 | 运营端 `/ops/orders` 切到 `OrderPageQueryService`，与 Pocket 同一口径；统一默认过滤（不列点菜单、快捷支付单单独一类）与状态词；补详情收款汇总；`/biz/order` 的旧查询分支确认无调用后删除 | 1 | 运营端页面实测；Pocket 与运营端对同一批订单显示一致 |
| **七 模型收敛** | M1 M2 M3 M4 | 全链路 | 结束 D2 双写并删投影；两套实体留一套；类名、字段名、取值改到新名；更新 ADR-037 | 2 | 结构比对闸门；`TradeMapperPrepareNativeTest`，欠账清单只减不增 |
| **八 文档对账** | D1 D2 D3 | — | 重新生成 openapi 与 API 清单；更新 README 状态表 | 0 | `pre-push` 的生成文档闸门 |

依赖关系：一 独立，先做。二、三 可并行。四 依赖二（来源枚举）和三（状态写入点）。五 依赖三。六 依赖一（B1）和二（类型枚举）。七 最后做，改动面最大。八 跟在每批后面增量做，最后整体对一遍。

---

## 4 实施记录

### 批次一（2026-12-17）

档位：B1、B2 为 0 档（不动契约的缺陷修复）；B3 为 1 档（`GET /ops/orders` 新增查询参数 `fulfillType`）。

| 编号 | 做了什么 | 文件 |
|---|---|---|
| B1 | 把 v2 的 `629bea24c`、`eb31012a3`、`20a511dbd` 原样拣到本分支，无冲突。带来迁移 V771 与发布脚本 `52-trade-dine-batch-pay-state.sql` | 见三个提交 |
| B2 | 删掉 `storeOrderMoney` 里读 `ord_store_collection` 的子查询。依据：`deploy/ume/v2-166-release/数据库清单-逐表对账.tsv` 写明该表「仅旧库、并入 `ord_payment`」，门店交易库里没有；出码与链接收款现在由 `OfflinePaymentMapper.insertCollection` 写 `ord_payment`，已被第一个子查询数到。`LegacyTradeStorageSwitchTest.noSqlAgainstLegacyTradeTables` 本来就禁止这种 SQL | `SC/mapper/ManualAdmissionMapper.java` |
| B3 | `/ops/orders` 接 `fulfillType`，按 `ord_store_order.fulfillment` 等值过滤，空则不筛。运营端页面原本就在传这个参数，前端不用改 | `SC/api/ops/OpsOrderController.java`、`SC/service/MerchantOrderService.java`、`SC/service/impl/MerchantOrderServiceImpl.java` |

测试：`BizOrderFulfillFlowTest.opsListFiltersByFulfillType`（新增）、`LegacyTradeStorageSwitchTest`、`StoreOrderProjectionTest`。结果见提交说明。

B2 的「待确认 1」因此关闭：不需要查线上库，设计对账表已经给了答案。

### 批次二（2026-12-17）

档位：0 档。不动端点、库表、权限码；`ord_store_order` 三列的取值与列注释一致，只是把空值写成了注释里说的默认值。

| 编号 | 做了什么 | 文件 |
|---|---|---|
| C1 | 新增 `StoreOrderWriter.insert`，四处建单的「推导渠道 + insert + 刷新投影」三行改为调它。字段组装仍在各流程里 | `SC/order/StoreOrderWriter.java`；`SC/service/impl/` 下 `StoreOrderServiceImpl`、`OrderServiceImpl`、`IndustryOrderServiceImpl`、`IndustryChannelOrderCommitter` |
| C5 | 新增 `StoreOrderValues`（`Kind`、`Admission`、`Caller`）；`StoreOrderChannel`、`StoreOrderService.KIND_*` 和四处建单里的字面量改引用它。写入点拒绝未登记的取值 | `SC/order/StoreOrderValues.java`、`SC/order/projection/StoreOrderChannel.java`、`SC/service/StoreOrderService.java` |
| C6 | 不赋值的三列在写入点补成明确值：`order_kind=NORMAL`、`admission_kind=LEGACY_FUNDED`（与库默认相同），`caller=RETAIL`（原先是空，列表查询本来就把空当零售） | `SC/order/StoreOrderWriter.java` |
| C2 | 撤回，不删代码，见 §2.2 | — |

行为变化只有一处：以前 `caller` 为空的新单（C 端商城单、美业顾客自助单、来源不在三业内的行业单）现在写 `RETAIL`。存量空值不回填，列表查询里「空当零售」的条件保留。

没做的：`OrderPlacementPortImpl`（T1）用的是另一套实体 `OrdStoreOrder`，没有并进这个写入点，归 M1；C8 没修，要先定美业自助单的行业从哪里取。

测试：`StoreOrderWriteGateTest`（新增，2 条：唯一写入点扫描、默认值与取值校验）及四个入口的现有场景测试，结果见提交说明。

### 批次三（2026-12-17）

档位：0 档。不动契约，状态取值与允许的变化都不变。

| 编号 | 结论 | 说明 |
|---|---|---|
| S3 | 已修 | `StoreTerminalPaymentServiceImpl.update` 与异常收款整笔退回改走 `CollectionAttemptStatus`。新增 `settle`：允许表与 `move` 相同，收尾时间一律记上，保持终端回执原有的写法（异常收款也留到帐时刻）。同状态重送只更新回执资料，不算状态变化。新增测试守住「只有该类写 `status` 列」 |
| S1 | 不改 | 两处写的是 K3 之前旧单的 1:1 合并支付单，都带 `status=WAIT_PAY` 条件。`PaymentMachine` 没有为门店场景建模：`PAY_SUCCEEDED` 只许通道触发，现金收齐不是通道；`CANCEL` 只许买家或平台，店员取消不在内。硬套要么谎报执行者，要么为一条将被淘汰的分支改状态机。K3 之后的门店订单没有合并支付单，这条分支随批次七一起消失 |
| S2 | 不改，留待补测试 | `SandboxSkuSettlement.completeRefund` 用原生 SQL 把已完成改成已退款，带 `status='COMPLETED'` 条件。沙箱试卖整条链没有任何自动化测试，改写入方式无从验证；先补测试再改，归到批次五（退款统一） |
| S4 | 不改 | `PaymentStatus` 缺 `WAIT_CHANNEL_PAY`、旧图 `OrderStateMachine` 并存，属于模型收敛，归批次七 |

行为变化：终端回执遇到允许表以外的变化（例如已被换码替下的尝试收到刷卡成功）现在抛错重试，以前会直接写进去。终端尝试不会进入被替下状态，现有 115 条集成测试没有触发这种情况。

测试：`StoreOrderMysqlTest` 115/115（本机 MySQL，`store_order_template` 模板库；批次一、二的改动也在这一轮里一并验证了）、`CollectionAttemptStatusTest` 4/4（新增 2 条）、`BizStoreOrderTerminalPaymentControllerTest` 6/6、`StoreOrderCollectionServiceTest` 10/10、`StoreOrderWriteGateTest` 2/2。

### 批次四（2026-12-17）：原定改法撤回

读完两条回写链后，§3 里批次四的三项都不该按原计划做。只做了一处字面量清理。

| 编号 | 原计划 | 读代码后的结论 |
|---|---|---|
| S5 | 美业消费者挪进美业插件，核心不留 `beauty` 分支 | **撤回。** 两个行业的回写机制本来就一样：都订阅 `STORE_ORDER_PAID`、按 `caller` 过滤、提交后通知、另有任务兜底。`BeautyStoreOrderPaidConsumer` 放在核心是因为它驱动的 `ManualServiceAdmissionService`（`ord_manual_service_admission`，人工受理的服务单收款）本身是核心交易域的表和服务，不是美业插件的。挪进插件要为它新开一个端口，只换了文件位置。`settle` 里的 `beauty` 分支是四个真实差异：付清时同事务记一笔服务收款、订单转履约中而不是已完成、不确认零售库存、不发零售的 `ORDER_PAID`。这些差异跟着「人工受理的服务单」走，不跟着美业这个行业走 |
| S6 | 餐饮先付统一走门店订单收款，删 `FOOD_CHECK` 支付单 | **不是代码问题。** 由开关 `shop.order.online-pay.unified` 控制（`OnlinePaymentService`，默认关）。开关打开后三类线上单都按合并支付单收；旧分支要等各环境都开了才能删。这是上线决定 |
| C7 | 写明点菜单与结帐单哪一张算成交 | **已有口径。** 批次一带入的修复已经定了：列表、计数、销量只算结帐单，点菜单由投影在结帐单付清时一起标已付 |

做了的：`StoreOrderGate`、`BeautyStoreOrderPaidConsumer` 里的行业与受理方式字面量改引用 `StoreOrderValues`。

留下一个要定的设计问题（不在本批）：`settle` 的分支条件现在是「行业 = 美业 且 受理方式 = 人工线下」。如果以后别的行业也有先建单、后服务、柜台收款的单，这个条件要不要改成只看受理方式。交易域里这五个取值的字面量还有约 130 处、分布在 30 个文件，其中一部分是定价的行业码（同值不同域），不能一把替换，归批次七逐域处理。

测试：`BeautyStoreOrderPaidConsumerTest` 3/3、`StoreOrderMysqlTest` 115/115。`BeautyCounterStoreOrderIT` 没跑成：它要求原生 MySQL 模式（`SHOP_TEST_DB=mysql`），类注释指向的 `application-mysqldb.yml` 在主分支上找不到。

### 批次六（2026-12-17）

档位：0 档。`GET /ops/orders` 的参数和返回结构不变，只是默认少列两类单。

| 编号 | 结论 | 说明 |
|---|---|---|
| B4 | 已修 | `/ops/orders` 默认不列快捷支付单和堂食点菜单，条件与商家端旧列表用的是同一个（`WITHOUT_DINE_BATCHES`）。这两类单在「门店订单」页看 |
| Q1 | 撤回「把 `/ops/orders` 切到新查询」 | 运营端有两个订单页是有意分开的：**门店订单**页做在 near-pay 的运营端，调 `/ops/store-orders`，用的就是 `OrderPageQueryService`，与 Pocket 同一套查询和状态口径（`ops-web/known-orphan-endpoints.txt` 12-17 的登记写明本仓库运营端不再做支付类页面）；本仓库运营端的**订单管理**页管线上订单的干预、代客下单、掉单补偿，用履约状态。两页各看各的单，不是重复 |
| Q2 | 运营端已有，商家端仍缺 | `/ops/store-order/detail` 已返回收款尝试、收款流水、退款、时间线。商家端订单详情的收款汇总（订单改造 Q4）仍没做，要和 Pocket 一起定 |
| `/biz/order` 旧查询分支 | 不删 | `pocket-biz-routes.tsv` 登记了 Pocket 在调 `GET /biz/order`，从本仓库看不出它是否总带 `orderChannel`；要看 Pocket 仓库才能定 |

测试：`BizOrderFulfillFlowTest` 17/17（新增 `opsListLeavesOutQuickPayAndDineBatches`）、`ProxyOrderFlowTest` 10/10、`PaymentImpactFlowTest` 6/6、`TradeStatusGateFlowTest` 3/3、`MerchantPaymentResolutionVisibilityFlowTest` 2/2。运营端页面没有改，所以没有跑前端检查。

### 批次八（2026-12-17）

| 编号 | 结论 | 说明 |
|---|---|---|
| D3 | 已修 | 18 份订单改造、订单改名 TDD 的状态还写着「待推送」「本地提交」「待合入」。逐个核对了对应分支，都已是 `origin/main` 的祖先，状态改为「已合入 main」（没有改成「已上线」，上线情况以发布交接文档为准）。文档索引 `docs/technical/README.md` 用 `scripts/gen-doc-index.mjs` 重新生成，顺带补进了主分支上漏登记的 4 篇 P3 与扫码刷卡文档 |
| D2 | 没提交，另起任务 | `docs/technical/API清单` 由 `backend/scripts/gen-api-catalog.py` 生成，现有版本是 12-03 的，比它自己的上游输入（`交易开发清单/60-API到数据库/endpoints.tsv`，12-14）还旧。重新生成会改 34 个文件、端点数从 3271 变 2637，并报出「Pocket 在调、后端没有」134 条（原来 10 条）。这个数字我没有核实是真缺口还是路径对照规则没跟上 D4 改路径，所以没有提交生成结果。另外生成器按 `../pocket` 找 Pocket 仓库，只有在主目录 `ai-shop` 下跑才找得到 |
| D1 | 不改 | `docs/api/store-order.openapi.json` 是 `TDD-统一订单与开票资料` P1、P2 的定版契约（7 个路径，版本号 `2026-11-24-p2`），不是随代码更新的全量文档。退款、出码收款、终端收款、断网补传这些后来加的端点没有 OpenAPI 文档，只有 `biz-abnormal-payments.openapi.json` 覆盖了异常收款两个。要不要给它们补契约文档，取决于 Pocket 对接是否需要 |

生成文档闸门（`scripts/check-generated-docs.mjs --check`）在这条分支上报 11 份生成物过期。处理如下：

| 生成物 | 处理 | 原因 |
|---|---|---|
| `reference/静态常量清单.md`、`中英文对照-实体与字典.md`、`glossary.json` | 重新生成并提交 | 批次二、三加了 `StoreOrderValues`、`CollectionAttemptStatus.settle`；同时带进了主分支上别人没同步的常量（如 `AfterSaleStatus`） |
| `design/旧库调用清单.md` | 重新生成并提交 | 批次一删了对旧表 `ord_store_collection` 的读取，交易域旧表引用 41 → 40 |
| `docs/technical/README.md` | 重新生成并提交 | 见 D3 |
| `docs/api/网关接口清单*.md`、三份权限矩阵 | **没提交** | 差的是 B 端多一个端点 `/biz/payment/terminal-profile`，不是这条分支加的；权限矩阵里它的权限码生成成了 `undefined`，要由加这个端点的人看 |
| `shop-app/src/test/resources/schema-test.sql` | **没提交** | 重新生成会改一千多行（多出打印域 17 张表、少两张表），是测试用的建表脚本，不是这条分支的改动引起，没跑全量测试前不动 |

所以这条分支推送时，`pre-push` 的生成文档闸门仍会因后两行报红。

顺带核实了「待确认 5、6」里的一件事：Pocket 仓库在本机 `~/work/pocket`。它的线上订单列表在开关 `orderPage` 关闭时仍调 `GET /biz/order` 且不带 `orderChannel`（`RemoteOnlineOrders.kt` 的 `list()`），所以后端的旧查询分支还在用，不能删。

### 批次五（2026-12-17）：原定改法撤回，没有改代码

原定「以 `StoreOrderRefundServiceImpl.refund` 为唯一执行点，其余五条路径改成调它的薄入口」。逐条读了代码，这件事的服务端部分在订单改造 C8 里已经做完，剩下的入口各有留着的原因。

**R1 核实结果**：执行可以有多个入口，落帐只有一处。门店订单的退款最后都进 `StoreOrderSettlementServiceImpl`，其中部分退、原路退、终端退共用私有方法 `applyRefund`（改已退金额、退完经状态机转已退款、归还库存、发事件）。

| 入口 | 现状 | 能不能并 |
|---|---|---|
| 统一退款 `/biz/store-orders/refunds` | 定计划、逐笔执行，现金记负数流水，刷卡交终端退款服务，其余调 near-pay 原路退 | 本身就是目标 |
| 终端退款 `/biz/store-orders/{no}/terminal-refunds` | 统一退款的刷卡那一笔就是调它；单独的入口留给「凭店长授权单退刷卡」（统一退款要求操作人自己有退款权限）。落帐走 `recordTerminalRefund` → `applyRefund` | 不并。Pocket 在调 |
| 旧现金退款 `/biz/payment/offline-record/refund` | 只许整单、单笔现金、未退过；自己写已退金额并经状态机转已退款，原收款行改为已冲回并记一行负数。读收款流水的查询两种写法都认（`MoneySummaryMapper`、`OrderPageQueryServiceImpl` 都取 `CONFIRMED` 与 `REVERSED`） | C8 文档写明等 Pocket 改用新入口后删。Pocket 现在还有 3 处在调 |
| 支付页退款 `/biz/payment/refund` | 直接调 near-pay；退款结果经回执入口进 `recordCollectionRefund`，同样落帐。已有开关 `shop.pay.order-refund-only`（默认关），打开后属于门店订单的收款只能走统一退款 | 不用改代码，是开关何时打开的问题。12-17 的部署交接写明保持关闭 |
| 异常收款退回 | 收了但核对不过的钱整笔退回，进 `recordCollectionReturn` / `recordTerminalReturn`，不算订单退款 | 不并，语义不同 |
| 商城售后 `AfterSaleServiceImpl` | 线上订单的售后单 + `ord_refund_execution`，经 `RefundFinancialOwnerService` 找原支付退。有申请、审核、退货的流程 | 不并。和门店订单的即时退款是两种业务 |
| 运营端掉单处理 `/ops/order-payment-resolutions` | 运营人工核对线上合并支付单的原支付并退 | 不并 |

所以没有「六套各自的金额校验和回写」：门店订单一侧只有旧现金退款没走 `applyRefund`，它的前置条件很严（整单、单笔现金、未退过），和统一退款不会重复退。

**S2 不改**。`SandboxSkuSettlement` 是 Oscar 候选环境的试卖桥：类注释写明只做测试用，开关 `shop.pay.sandbox-sku.enabled` 默认关，只认一家门店、一个商品、固定金额 100，它的表 `sandbox_sku_sale` 不在迁移里（手工装，脚本在 `deploy/ume/qa/oscar-sandbox-sku.sql`）。它退款时用自己的幂等键归还库存，事后还有一条查询专门核对这次归还；改成调统一落帐会归还两次库存。给它补自动化测试要先在测试库里手工建这张表，投入和它的用途不相称。建议等 Oscar 验收结束后整块删掉，而不是改造。

**这一块真正剩下的事**，都不在本仓库的代码里：

1. Pocket 把旧现金退款、支付页退款改成只走统一退款；
2. 之后打开 `shop.pay.order-refund-only`，再删旧现金退款入口；
3. 沙箱试卖桥什么时候可以删。

### 批次七拆分与核实（2026-12-17）：没有改代码

原定「结束 D2 双写并删投影；两套实体留一套；类名、字段名、取值改到新名；更新 ADR-037」。逐项对照代码和各自的原方案后，四个大项都有主人和既定的先后顺序，不该在这条分支上做；能做的只有两件小事。

**不在这条分支做的**

| 编号 | 核实到的现状 | 结论 |
|---|---|---|
| M1 两套实体 | 旧实体仍是主体：`OrdSubOrder` 被 125 个生产文件引用、`OrdOrder` 75 个、`OrdAfterSale` 30 个；生成的新实体 `OrdStoreOrder`、`OrdPayGroup`、`OrdItem` 各只有 2–3 个文件在用，都在开关 `shop.store.mappers.trade.enabled`（默认关）后面的 T1、T2 端口里 | 合一就是把主干切到 T1 端口，那是 `TDD-主干挂接端口` 的工作（状态：实现中），不另起一套 |
| M2 双写 | 这里的「双写」不是写两张表，是门店订单上的付款状态、履约进度等几列由刷新语句从状态和合并支付单推出来。调用点现在是 10 处（原清单写 28 处，已过时），其中状态写入口 `TradeStatusWriter` 和建单写入点 `StoreOrderWriter` 各管一处，另有每分钟兜底任务 | 按 D2 方案的设计在运行。类注释写明「K2 落帐服务接手后改为同一事务里算」，结束它取决于那一步，不是单独能删的 |
| M3 命名 | 字段名 D1b 已改完。剩下的三样 D1b 方案明确写了不改及原因：类名与生成实体重名；接口和事件的 JSON 字段名要等所有端切换；取值 `SUB_ORDER` 跟契约一起放到 D7 | 等各端切换，不提前做 |
| M4 包与 ADR | ADR-037 自己的状态就是「实施中，尚未完成包迁移」，并写明包迁移单独提交。本分支新加的类放在 `trade.order` 下，与现状一致 | 不动 |
| S4 前半 | `PaymentStatus` 没有 `WAIT_CHANNEL_PAY` 是有意的，枚举注释写明外部渠道单的钱由外部平台收、不经这台状态机 | 撤回 |
| S1 | 全交易域里，绕过状态机直接改订单状态的只剩这两处，都只作用于 K3 之前旧单的合并支付单。其余的直接写状态要么是建单时的初值，要么写的是别的表（渠道导入、报价、资金来源） | 维持批次三的结论。什么时候能删这条旧分支，要看线上还有多少带合并支付单的待付款门店订单，本机查不到 |

**能做的两件小事**

| 编号 | 内容 | 规模 | 风险 |
|---|---|---|---|
| 7a | 受理方式的字面量改引用 `StoreOrderValues.Admission`。Java 代码里 `"MANUAL_OFFLINE"` 59 处、`"LEGACY_FUNDED"` 11 处，抽样看全部是受理方式这一个取值域 | 约 20 个文件，纯替换 | 低，值不变。其中一处参与摘要计算（`OrderServiceImpl` 里的 `CheckoutDigests.hash`），替换后字符串相同，摘要不变 |
| 7b | 删旧状态图的空壳类 `OrderStateMachine`。它只有 28 行，每个方法都转给 `LegacyOrderStateCompatibility`；调用方 5 处 | 4 个文件 | 低 |

**不建议替换的字面量**

- 行业码 `"BEAUTY"`、`"FOOD"`、`"RETAIL"` 共 73 处，只有 16 处是门店订单的行业列。其余大多是结帐操作的归属（`OperationRef("BEAUTY", …)`、`lockCheckoutOperation("BEAUTY", …)`）和定价的行业码，值相同但不是同一个取值域，不能指到 `StoreOrderValues.Caller`。
- 注解 SQL 里的取值还有 45 处。改成常量要把文本块拆成字符串拼接，SQL 可读性变差；这类由 `RetailStatusLiteralGuardTest` 的欠账清单管，随各表的改动逐步收。

### 批次七两件小清理（2026-12-17）

**7a 受理方式字面量改常量**。只改 `shop-core` 的生产代码：22 个文件、70 处 `"MANUAL_OFFLINE"` / `"LEGACY_FUNDED"` 改为引用 `StoreOrderValues.Admission`，值不变。

没有改的三处，原因各不相同：

| 位置 | 处数 | 为什么不改 |
|---|---|---|
| `shop-base` 的两个端口接口 | 2 | `shop-base` 在 `shop-core` 之下，引用不到这个常量类 |
| 美业插件（`beauty-api`、`beauty-core`） | 51 | 这些是美业自己表上的受理方式列（来源观察、交易绑定、分配守卫），插件不该为取一个常量去依赖订单域的内部类。要统一得先把常量下沉到 `shop-base`，那是另一件事 |
| 测试代码 | 13 个文件 | 测试里写字面量正好能验住常量的值没被改动 |

上一节写的「59 处 + 11 处、约 20 个文件」是当时的统计口径偏小，实际生产代码里共 123 处、34 个文件。

**7b 删旧状态图空壳类**。删除 `trade.service.OrderStateMachine`；`OrderTransitions`、`MerchantOrderServiceImpl`、`FulfillmentQueryPortImpl` 和两个测试改为直接调 `LegacyOrderStateCompatibility`。测试类 `OrderStateMachineTest` 保留原名（多份文档按这个名字引用它）。`backend/scripts/trade-dev-inventory.py` 里对应的一行、两份参考文档里的类名一并更新。

**验证**：`OrderStateMachineTest` 12/12、`FulfillmentDomainFlowTest`、`BizOrderFulfillFlowTest` 17/17、`ProxyOrderFlowTest` 10/10、`StoreOrderWriteGateTest` 2/2 通过。`ArchitectureTest` 仍是主分支原有的 3 条失败，违规明细里没有这次动到的两个类。美业插件未改，未跑。

**交易开发清单重新生成**（`python3 backend/scripts/trade-dev-inventory.py`）。空壳类的条目已去掉。差异远不止这一条，因为库里那份清单本身已经过期：

| 层 | 原来 | 现在 | 差在哪 |
|---|---:|---:|---|
| 入口 Controller | 462 | 410 | 原清单里还有 `pay.svc`、`ai.neargo.inventory.svc` 等包的类，这些源码 12-03、12-05 已从仓库移走 |
| 端点 | 2371 | 2041 | 同上 |
| 服务层类 | 1441 | 1085 | 同上 |
| Mapper | 640 | 462 | 同上 |
| Pocket 页面 / 调用点 | 212 / 356 | 227 / 398 | 按本机 Pocket 仓库当前代码（`22199d95`，落后远端 3 个提交）重扫 |

Pocket「服务端对不上」由 11 处升到 23 处，新增的大多在堂食模块，形如 `GET /biz/x/food/checks/{}{}`，是生成器解析不了那里的拼接写法，不是真缺接口；没有逐条核。生成器要读相邻的 `../pocket/android`，在独立工作目录下要临时接上才扫得到。

### 闸门报红核对（2026-12-17）

在 `origin/main`（`4747a39b3`）的干净副本上跑了同样的检查，与本分支对比：

| 检查 | 主分支 | 本分支 | 结论 |
|---|---|---|---|
| `ArchitectureTest` | 29 条里 3 条失败 | 同样 3 条 | 违规明细去掉行号后逐条比对，两边各 142 行，完全相同。本分支没有新增 |
| `RetailStatusLiteralGuardTest` | 1 条失败 | 同样 1 条 | 同上 |
| 生成文档闸门 | 10 份过期 | 6 份过期 | 本分支剩下的 6 份（网关接口清单 2 份、权限矩阵 3 份、`schema-test.sql`）都在主分支的 10 份之内；另外 4 份已在批次八补齐 |

这些报红都是主分支上已有的，不是这条分支引入的。`pre-push` 遇到第一处红就停，所以要等主分支修好，或者推送时跳过闸门（需用户同意）。

---

## 待确认

1. **B2**：线上门店交易库里有没有 `ord_store_collection`。有的话是历史遗留表，B2 降为低；没有的话美业柜台单的「已有收款」判断会报错。
2. **C3**：沙箱门店、顾客自填金额这两种「只收款不建单」是否保留。保留的话，这些收款在订单列表里永远看不到。
3. **C4**：线上固定码页现在走哪一条——仓库内的 `checkout-h5` 直连 near-pay，还是 near-pay 外部 H5 调 `/public/standee/order`。
4. **批次一的 B1**：直接把 v2 的三个提交拣到主分支，还是等 v2 整体合回。
5. **Pocket**：页面在 `ai-shop-bapp`，不在本仓库。本篇只改后端接口与运营端；Pocket 侧要不要跟着改、在哪个仓库改，需要另定。
6. **b-app / c-app 的后端入口**：E5（`POST /mp/order`）和 `/biz/order` 旧查询没有在范围的前端调用，是保留、冻结还是随批次二、六一起清理。
