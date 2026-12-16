# TDD-订单页B1-状态与行业修正

状态：已实现（分支 `claude/order-page-b1`）
关联需求：Pocket 仓 `docs/订单页完整方案-2026-12-14.md` §8 S03、S04、S10，§9 B1（near-pay 的 N03、N05 在 near-pay 仓同名分支）
创建：2026-12-14 · 最后更新：2026-12-14

档位：1 · 依据：订单页完整方案 §8 · 产出：本文件（端点行为变了：`/biz/order` 不认识的 `status` 改回 `BAD_REQUEST`；库数据：`caller` 补值）

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1（S03） | 餐饮单不混进零售：餐饮建单写 `caller=FOOD`，旧单回填 | `IndustryOrderServiceImpl#persist` 主单、子单写 `caller`（取 `command.source().sourceSystem()`，限 FOOD/BEAUTY/RETAIL）；回填脚本 `deploy/ume/v2-166-release/38-trade-order-caller-food.sql`（待批准） |
| AC2（S04） | 两套状态值（`WAIT_FULFILL`／`TO_FULFILL`、`WAIT_OFFLINE_PAY`／`TO_OFF_PAY`）并存期间，查询都认 | `TradeStates.TO_FULFILL/TO_OFF_PAY/TO_POINTS` 同义集合；`TradeStates.orderStatus/paymentStatus`、`OrderStatusProjector`、`LegacyOrderStatusView` 改用它们 |
| AC3（S10） | `/biz/order` 不认识的 `status` 回 400，不再当作不过滤 | `LegacyOrderStatusView#applyMerchantFilter` 抛 `BizDetailedException(BAD_REQUEST, {reason: ORDER_STATUS_UNKNOWN, status})` |

**孤立项**：
- 没落点的 AC：无。
- 挂不上 AC 的设计：`POINTS_PROCESSING` 筛选（主单积分待确认）。运营端类型里有这个值，S10 之后不认识就会回 400，所以一并支持；`WAIT_PAY` 筛选顺带排除积分待确认的单（此前会混进来）。
- 运营「人工干预」`MerchantOrderServiceImpl#intervene` 的目标状态改经 `TradeStates.orderStatus` 换算：`toStored` 现在返回两种写法，原来取第一个值直接 `OrderStatus.valueOf` 会对不上。

## §1 现状与影响面

- **两套状态值**：本仓 2026-11-26 已定「状态值不超过 10 个字符」（`零售域-状态短值换值表.md`，`TDD-零售域对齐门店交易库` §2.9）。`TradeStates`（T2 支付端口、T1 下单端口）已写短值 `TO_FULFILL`、`TO_OFF_PAY`、`TO_POINTS`；其余写库方和约 130 处读的代码仍用旧值 `WAIT_FULFILL`、`WAIT_OFFLINE_PAY`、`POINTS_PENDING`。全量换值是 R7「零售阶段收口」，**本批不做**，只让订单列表、契约投影、状态机两种写法都认。
- **餐饮 caller**：美业建单写 `caller=BEAUTY`；餐饮走 `IndustryOrderServiceImpl`，没写，`caller` 为空。`MerchantOrderServiceImpl#list` 的 `caller=RETAIL` 把空值也算零售（早于 V615 的单都是零售），于是餐饮单进了零售列表。方向与 `TDD-行业订单来源并入商家订单`（#77，定稿 v2）§2.2 一致：行业码记在 `ord_sub_order.caller`。
- **会被改到的**：`/biz/order` 的 `status` 筛选（商家端 b-app、Pocket 线上订单）；运营端订单干预。
- **核过的调用方**：b-app 订单页签只传 `WAIT_OFFLINE_PAY`、`PAID`、`FULFILLING`、`COMPLETED`；Pocket 不传 `status`；运营端类型多一个 `POINTS_PROCESSING`（已支持）。都不会撞上 400。
- **明确不受影响的**：`MybatisStoreOrderReadStore` 仍用 `toStored`，空集合照旧当作不过滤（本批只在 `applyMerchantFilter` 收紧）；GMV 口径 `OrdSubOrder.PAID` 等其余读旧值的地方留给 R7。

## §2 方案

### 契约变更
- 端点：`GET /biz/order?status=` 不认识的值 → `code=10400`（本仓 `BAD_REQUEST` 的统一信封，HTTP 200），`details.reason=ORDER_STATUS_UNKNOWN`、`details.status=<原值>`。新认 `POINTS_PROCESSING`；`PAID` 同时查 `TO_FULFILL`、`WAIT_FULFILL`；`WAIT_PAY` 同时查 `WAIT_PAY`、`TO_PAY`。
- 库数据：`ord_order.caller`、`ord_sub_order.caller` 餐饮单写 `FOOD`（列已在，注释本来就列了 FOOD）；旧行回填见 38 号脚本，**待用户批准执行**。
- 权限码、i18n、配置：无（沿用已有 `BAD_REQUEST` 文案）。

### 模块设计
| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../trade/state/TradeStates.java` | 新增同义集合 `TO_FULFILL`、`TO_OFF_PAY`、`TO_POINTS`；`orderStatus`、`paymentStatus` 认旧值 |
| 修改 | `shop-core/.../trade/order/projection/OrderStatusProjector.java` | 主单两种写法都认；子单 `TO_FULFILL`→`PAID`、`TO_PAY`→`WAIT_PAY` |
| 修改 | `shop-core/.../trade/order/policy/LegacyOrderStatusView.java` | 筛选两种写法都查；`POINTS_PROCESSING`；未知值抛 `BAD_REQUEST` |
| 修改 | `shop-core/.../trade/service/impl/IndustryOrderServiceImpl.java` | 主单、子单写 `caller` |
| 修改 | `shop-core/.../trade/service/impl/MerchantOrderServiceImpl.java` | 干预目标状态经 `TradeStates.orderStatus` 换算 |
| 新增 | `deploy/ume/v2-166-release/38-trade-order-caller-food.sql` | 回填堂食子单与其主单的 `caller=FOOD`；外带自取的餐饮旧单从交易库认不出，不补 |

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `IndustryOrderServiceTest#frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote`（加断言：主单、子单 `caller=FOOD`） | 29 条全过 |
| AC2 | `LegacyOrderStatusViewTest#paidMatchesBothSpellings`、`#offlineAndPointsReadBothSpellings`、`#bothSpellingsProjectAndParse`；`OrderStatusProjectorTest`、`OrderStatusProjectorEquivalenceTest` | 8 + 10 + 3 全过 |
| AC3 | `LegacyOrderStatusViewTest#unknownStatusIsBadRequest`、`#blankIsNoFilter`；`BizOrderFulfillFlowTest#shippedTabMovesTheOrder`（旧词 `SHIPPED` 改为 `FULFILLING`，并断言 `SHIPPED` 回 10400）、`#backendStateMachineIsTheAuthority` | 15 条全过 |

未跑：`PaymentServiceTest`、`QuoteToPlacementTest` 需要 `SHOP_TEST_DB=mysql`（写短值的路径），本机 H2 下自动跳过。

## §6 偏差说明

- 方案 S03 原写「`caller=RETAIL` 不再把空值算进来」。没改：空值还有早于 V615 的零售单，全量回填成 RETAIL 要先在库上核对，餐饮单写对 `caller` 后已经不会混进零售。
- 方案 S04 原写「选一套」。已有决定（短值），全量换值属于 R7，本批只做读的一侧。
