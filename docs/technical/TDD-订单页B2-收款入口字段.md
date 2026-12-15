# TDD-订单页B2-收款入口字段

状态：已实现（分支 `claude/order-page-b2`，基于 `claude/order-page-b1`）
关联需求：Pocket 仓 `docs/订单页完整方案-2026-12-14.md` §7 N01、N02、N04、N06、N08、N09，§9 B2（改动主体在 near-pay 仓同名分支；本仓只做契约透传）
创建：2026-12-15 · 最后更新：2026-12-15

档位：1 · 依据：订单页完整方案 §7、订单维度代码定义 §6、§8 · 产出：本文件（契约加字段：收款列表行、代客收款请求）

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1（N01、N04、N06、N08、N09） | 支付单列表直接给 `payEntry`、`TO_CONFIRM`、卡末四码、收银员；带业务单号的收款单有 `bizRef` | near-pay 收款列表每行加 `payEntry`、`payState`、`operatorNo`，填 `cardLast4`、`terminalLabel`；本仓 `MerchantPaymentQueryService.PaymentRow` 加同名三个字段，原样转给商家端 |
| AC2（N02） | 收款单分「显示收款码」和「付款链接」 | `POST /biz/payment/collection` 请求体加可选 `presentAs`（`QR`／`LINK`），经 `BizPaymentAppService#collect` → `PayBizInternalApi.CollectReq` 透传给 near-pay；near-pay 记进收银会话，列表据此回 `SHOW_QR`／`PAY_LINK` |

**孤立项**：
- 没落点的 AC：无（本仓）。near-pay 侧 N04 的新事件 `PAYMENT_UNKNOWN` 没做，见 §6。
- 挂不上 AC 的设计：无。

## §1 现状与影响面

- **本仓只是传话**：商家端收款 Tab（`/biz/payment/orders` 等）由 `PaymentReadRouter` 调 near-pay `PayBizInternalApi`，响应反序列化成本仓 `pay-api` 的 `PaymentRow` 再原样回给商家端。字段不加，near-pay 新给的值会在这里被丢掉。
- **会被改到的**：收款列表、快速查找、详情里的 `row`（多三个字段）；代客收款请求体（多一个可选字段）。
- **兼容**：
  - near-pay 没升级时，三个新字段为 `null`，商家端照旧。
  - 本仓发给 near-pay 的 `CollectReq` 仍是 `NON_NULL`，不传 `presentAs` 时请求体与以前一字不差；传了而 near-pay 未升级时，对方忽略未知字段。
  - `PaymentRow`、`CollectReq` 都保留加字段前的构造器（测试、旧调用处不用改）。
- **明确不受影响的**：沙箱读（`SandboxPaymentReadApi`）同一个类型，自动带上新字段；发票桥 `PayOrderInvoiceSourcePortImpl` 只读原有字段。

## §2 方案

### 契约变更
- 端点 `GET /biz/payment/orders`（及查找、详情的 `row`）：行末加
  - `payEntry`：`CARD_TERMINAL`／`SCAN_CUSTOMER`／`SHOW_QR`／`STATIC_QR`／`PAY_LINK`／`ONLINE_CHECKOUT`
  - `payState`：`UNPAID`／`TO_CONFIRM`／`PAID`／`PARTIAL_REFUNDED`／`REFUNDED`／`EXPIRED`／`VOIDED`／`CANCELLED`
  - `operatorNo`：建单员工
  - 值＝订单维度代码；旧字段 `source`、`status` 不变。
- 端点 `POST /biz/payment/collection`：请求体加可选 `presentAs`（`QR`／`LINK`，不传按 `LINK`；其他值 near-pay 回 400）。
- 库、权限码、i18n、配置：无。

### 模块设计
| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `pay/pay-api/.../acquiring/service/MerchantPaymentQueryService.java` | `PaymentRow` 加 `payEntry`、`payState`、`operatorNo`，保留旧构造 |
| 修改 | `pay/pay-api/.../client/PayBizInternalApi.java` | `CollectReq` 加 `presentAs`，保留旧构造 |
| 修改 | `shop-gateway/.../payclient/BizPaymentAppService.java`、`impl/RemoteBizPaymentAppService.java` | `collect` 多一个 `presentAs` 参数，透传 |
| 修改 | `shop-gateway/.../portal/biz/pay/BizPaymentController.java` | 请求体 `CollectReq` 加 `presentAs` |

near-pay 侧（同名分支）：`AcqBizPayEntry`（入口、状态换算）、`AcqBizPaymentRows`（行上事实：结果不明的尝试、第一个收银会话、刷卡授权快照、终端名）、`AcqBizCollectService`（记 `presentAs`，再次分享沿用）、`AcqBizPaymentSources#bizRef`（收款单）。

## §5 对账三 · 实现 → 需求

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | near-pay `AcqBizPayEntryTest`（每种入口、TO_CONFIRM、卡末四码、终端名、收银员、收款单 bizRef）；`AcqInternalPaymentHttpTest#merchantAppPaymentTabOnTheAcquiringDatabase`（JSON 字段顺序：新字段在末尾）；本仓 `SandboxPaymentReadHttpTest`、`PaymentReadRouterTest`、`PayOrderInvoiceSourcePortImplTest` | 全过 |
| AC2 | near-pay `AcqBizPayEntryTest#presentAsOutsideQrOrLinkIsRejected`、`#everyRowCarriesItsPayEntry`（`presentAs=QR` → `SHOW_QR`，旧单 → `PAY_LINK`）；本仓 `RemoteBizPaymentAppServiceTest` | 全过 |

本仓 `BizEndpointPermTest` 有 2 条失败，都是 `/biz/print/*` 的权限登记；本批没碰打印相关代码。

## §6 偏差说明

- **N04 的新事件 `PAYMENT_UNKNOWN` 没做**：列表已能直接回 `TO_CONFIRM`。事件要等索引表（B3）消费，并入 B3 的 N07（事件补全）一起做。
- **N06 的 `payerMasked` 仍为空**：新链路没有付款人脱敏信息的来源。`cardLast4` 取刷卡授权快照，`terminalLabel` 取终端名称（没名称用 SN），详情的 `payer.cardBrand`、`source.terminalSn` 一并填上。
- **收款单建单即列出**（near-pay）：收款列表原本排除「一次尝试都没有」的单。方案 §1 定「建收款单即启动结帐」，所以 `BIZ_COLLECT` 例外，店员建了收款码、链接，顾客还没扫也能在列表看到。门店固定码（`CHECKOUT_QR`）仍是有尝试才列出。
- **`payEntry`、`payState` 只回不筛**：按这两个维度筛选放在 B3 的 `/biz/order-index`，本批不给收款列表加筛选参数。
- **Pocket 未改**：Pocket 读这三个字段、建收款单时传 `presentAs`，在 B4 的后续里做。
