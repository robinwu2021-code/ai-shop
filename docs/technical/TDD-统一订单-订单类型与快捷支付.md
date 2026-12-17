# TDD-统一订单：订单类型与快捷支付

状态：**开发完成，未上线**（2026-12-16）
关联需求：PRD 没有覆盖，本篇在 §0 补临时验收标准。上层方案与任务编号在 near-pay 仓库 `docs/pay/订单领域开发方案-2026-12-16.md`（第 2 期）和 `订单领域开发任务清单-2026-12-16.md`。
对照的代码版本：ai-shop `167bf7f82`，near-pay `46589424`，Pocket `67c70c43`
创建：2026-12-16 · 最后更新：2026-12-16

档位：**2**（跨 ai-shop、Pocket、near-pay 运营端三处；动库表、端点）。

## §0 对账一 · 需求 → 设计

| AC | Given / When | Then | 落点 |
|---|---|---|---|
| AC1 | 建门店订单 | `order_kind` 必填；快捷支付只收手输金额行 | C1、C2、N4 |
| AC2 | Pocket 快捷收银，或「＋收款」 | 都先有一张 `QUICK_PAY` 订单，再收款；在「快捷支付」里看得到 | C4、C10、N2 |
| AC3 | 查业务订单列表（不传类型） | 不含快捷支付 | C7 |
| AC4 | 按入口、单号、支付单号、卡号末四码、金额搜索 | 命中对应订单 | N5 |
| AC5 | 查金额统计 | 卖、收、退分开，等于付款记录之和；重复款的退回单列 | N1 |
| AC6 | 快捷支付没付，收款已关闭，闲置 30 分钟 | 订单自动取消；收到过钱的不取消 | N6 |
| AC7 | 「＋收款」付成 | 照常播报；同一笔只播一次 | F5、N3 |
| AC8 | 付清后又到一笔（DUPLICATE） | 进待办；普通退款不动它 | A4 |
| AC9 | 待办点「退回」两次 | 渠道只退一次，订单已退金额不变 | A4、G9 |
| AC10 | 现金收了一部分，又整额付了码（AMOUNT_MISMATCH） | 只退超出部分，其余仍可按订单退款 | A4 |

## §1 现状与问题

- 「＋收款」只在支付服务建单，ai-shop 没有订单，列表和统计要拼两边。
- Pocket 的列表拿支付单当订单，快捷收银和业务订单混在一起。
- 重复款只做标记没人处理。**而且普通退款按「最近的先退」选来源，会先退到重复那笔上**：1000 元的订单全额退款，顾客收到 2000 元。用 `od6OrderRefundLeavesADuplicatePaymentAlone` 在改动前复现。

## §2 设计

### 2.1 数据

一张订单表 `ord_store_order`，用 `order_kind` 区分：`NORMAL` / `QUICK_PAY` / `DINE_BATCH`。没有新表。迁移 `n_trade` V4。

重复收款待办没有自己的表：

- 待退回 = `ord_payment` 里 `exception_reason` 是 `DUPLICATE` 或 `AMOUNT_MISMATCH`，且没有 `note='RETURN'` 的退款行指向它。
- 该退多少：重复款整笔；多收的只退到账当时超出应付的部分。只算到这一笔为止，后来再到的钱不改变它，重发时金额不变。
- 退款号 = `ABR` + 支付单号摘要，重复点都是同一笔。
- 不含两类：取消后才到的（`LATE`，由定时任务自动退）、刷卡机收的（走终端异常单，退回原终端）。

### 2.2 退款事件怎么分

支付服务的 `REFUND_SUCCEEDED` 只说退了多少，不说退的是订单还是异常款：

| 收款行 | 判定 |
|---|---|
| `LATE`、`DUPLICATE` | 一定是退回 |
| `AMOUNT_MISMATCH` | 金额正好等于超出额，且没有订单退款正在退它 → 退回；否则是订单退款 |
| 其他 | 订单退款 |

所以支付运营端直接退了重复款，待办也会自动消掉。

### 2.3 端点

| 端点 | 权限 | 说明 |
|---|---|---|
| `GET /biz/order`、`/biz/order/summary` | `ORDER_VIEW` | 新增 `orderKind`、`entry`、`q`；返回行加类型、备注、入口、收款状态、退款状态。不传 `orderKind` 时不给快捷支付，也不给堂食点菜单（2026-12-17，一桌只列结帐单；单独收过款的点菜单照给）；传了就照传的给 |
| `GET /biz/order/money-summary` | `PAY_STATEMENT` | 卖、收、退；可按类型和付款方式分 |
| `POST /biz/payment/collection` | 不变 | 先建快捷支付订单；新增 `presentAs`，返回 `storeOrderNo` |
| `GET /biz/store-orders/abnormal-payments` | `PAY_REFUND` | 本店待办，`status=PENDING / RETURNED` |
| `POST /biz/store-orders/abnormal-payments/return` | `PAY_REFUND` | 单号放请求体 |
| `GET /ops/abnormal-payments` | `PAY_ORDER_VIEW` | 全平台；页面在支付运营端「重复收款」（TR10） |
| `POST /ops/abnormal-payments/return` | `PAY_ORDER_COMPENSATE` | 记高危审计 |
| `GET /ops/store-orders` | `PAY_ORDER_VIEW` | 2026-12-17 加。全平台门店订单，按类型、入口等筛选；页面在支付运营端「门店订单」（TR11） |
| `POST /ops/store-order/detail` | `PAY_ORDER_VIEW` | 详情：商品、收款尝试、付款流水、退款、状态日志 |

### 2.4 税别

自订行不写死应税，留空由门店默认课税别决定；门店没设就是待补。

## §3 上线顺序

1. ai-shop（含 V4 迁移）。
2. 紧接着发新版 Pocket。旧版 Pocket 的收款列表会过滤掉挂了订单的支付单，服务端先上线期间，付成的「＋收款」在旧版列表里看不到（钱和订单都在）。
3. near-pay 运营端。它依赖第 1 步的接口。

## §5 测试

| 测试 | 结果（2026-12-16） |
|---|---|
| `StoreOrderMysqlTest`（MySQL 9） | 95 通过；od1–od6 对应 AC1–AC6、AC8–AC10 |
| 订单、收款、退款、统计、报表相关 260 个 | 通过；除 `MerchantOrderPrepareTest` 1 个失败、17 个跳过 |
| 架构与权限守卫 | 7 个失败，没有本次新增的条目 |
| Pocket `feature:sale`、`feature:orders`、`core:common`、`app` 单元测试 | 通过 |
| near-pay `ops-web` vitest 全量 | 501 通过、1 跳过；浏览器里用模拟数据走过退回 |

`MerchantOrderPrepareTest`（Print source order missing）和 `MapperSmokeTest`（打印、话题 3 个 mapper）在干净的 `167bf7f82` 上同样失败。

没测：全量套件（发版前跑）、真实 near-pay、真机、真实渠道退款。

## §6 偏差与遗留

- 待办的 B 端接口已有，Pocket 还没有入口，门店暂时由支付运营端处理。
- 渠道明确拒绝退款后，再点仍回同一结果（退款号固定）。要换方式退，在支付运营端对那笔支付单退款，待办会自动消掉。
- 支付运营端的待办看全平台，不受那边的「数据权限」范围限制（数据在 ai-shop，ai-shop 运营接口没有这个范围）。
- 付款链接没有存库，别的手机看不到没付的链接，等用户决定。
