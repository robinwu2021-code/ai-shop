# TDD-多收付款通知接收

状态：已实现（用户 2026-12-23 同意建表）；建表脚本**待独立审查，没有在共享库执行**
关联：[TDD-收款事实与异常收款统一](TDD-收款事实与异常收款统一.md) §2.4；[审查单](审查单-交易库-多收付款通知表-2026-12-23.md)；nearpay 仓库 `docs/pay/关单后到账与重复付款处理方案-2026-12-23.md` §5.4
创建：2026-12-23 · 最后更新：2026-12-23

支付单关了才到账、同一支付单又付成一笔，这两种钱 nearpay 没有算进支付单，由 nearpay 运营人工原路退回（用户 2026-12-23 定）。
nearpay 会发两种通知让商城知道。商城只登记、只显示，不改订单金额和状态，不发起退款。

用户 2026-12-23 定：通知存进交易库新表 `ord_payment_exception_notice`，§2.4「支付侧的异常不抄进交易库」相应放宽为「只抄通知，供显示，不参与任何金额计算」。

## 0 需求对应

| AC | 要求 | 落点 | 状态 |
|---|---|---|---|
| AC1 | 认得两种通知，格式不对的拒绝 | `OrderPaymentResultServiceImpl.paymentException` | 已做 |
| AC2 | 不认识的类型明确拒绝，不当成付款成功 | `OrderPaymentResultServiceImpl.receive` | 已做 |
| AC3 | MQ 绑定新路由键 | `PaymentCollectionProperties`、`PaymentResultMqConsumer` | 已做 |
| AC4 | 没有留下记录就不回 `APPLIED` | 同 AC1：登记服务没装回 503，写库失败照抛 | 已做 |
| AC5 | 重发只记一次；先收到处理完那条也能登记，之后不能改回待处理 | `PaymentExceptionNoticesImpl.record`（§4.2） | 已做 |
| AC6 | 店家和运营在订单上看到多收多少、原因、处理结果 | 三个订单详情加 `paymentExceptions`（§4.3） | 接口已做，页面在别的仓库 |
| AC7 | 订单金额、状态、可退额不变 | 不写订单和收款表 | 已测 |

## 1 现状

- HTTP 与 MQ 都进 `OrderPaymentResultServiceImpl.receive()`。原来不认识的类型会走付款成功那条路，靠里面的类型检查挡下，回 400。
- 没有不带 `eventType` 的老消息在用这条路：从第一版（`6ddea7f2c9`）起，类型不是 `PAYMENT_SUCCEEDED` 就回 400；nearpay 的付款结果也一直带这个字段。
- nearpay 没有可用的查询接口：内部的异常列表已停用（`InternalPayOpsEndpoint.exceptions` 直接抛「已下线」），运营端那个只给能看全部商户的人，也不能按订单查。

## 2 识别与拒绝

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-gateway/…/paybridge/impl/OrderPaymentResultServiceImpl.java` | 五种类型各走各的，其余回 400。两种通知先核格式，再登记（§4.2） |
| 修改 | `backend/shop-gateway/…/paybridge/PaymentCollectionProperties.java` | 默认多订 4 个键：`MALL.`、`STORE_ORDER.` 各两个 |
| 修改 | `backend/shop-gateway/…/paybridge/PaymentResultMqConsumer.java` | 部署配置漏写时自动补上这 4 个键 |
| 替换 | `backend/shop-app/src/test/resources/contract/near-pay-contract.json` | 与 nearpay `f9e63543` 逐字相同 |

**没登记成就不回执**。`APPLIED`、`DUPLICATE`、`IGNORED` 都算送达，nearpay 不会再发，这笔多收的钱商城就再也不知道了。
所以写库失败直接报错：HTTP 由 nearpay 重发；MQ 重投 5 次后进死信，消息还在。
HTTP 也有上限：nearpay 默认投 12 次，之后标为 `GIVEN_UP`，要在 nearpay 人工重投。

**`FOOD.` 路由键没有绑**。约定清单里没有它，商城现在连 `FOOD.PAYMENT_SUCCEEDED` 也不收。
餐饮的通知走 HTTP 时能处理（`bizType=FOOD_CHECK` 认得）；线上收款统一开关 `shop.order.online-pay.unified` 打开后，餐饮单改走 `STORE_ORDER.`，也能处理。
只有旧口径加 MQ 会送不到，付款成功的通知同样如此。要支持就得两边一起改约定清单。

## 3 存放位置：三种做法

| | 甲：打开订单时向 nearpay 查 | 乙：存进现有的表 | 丙：新建小表（**采用**） |
|---|---|---|---|
| 改表 | 不用 | 不用建表，但要改现有约束或含义 | 交易库加一张 |
| 改 §2.4 | 不用 | 要 | 要，只放宽一句 |
| 改 nearpay | 要加查询接口 | 不用 | 不用 |
| nearpay 停了 | 订单上看不到，页面还会变慢 | 不受影响 | 不受影响 |
| 收到的通知 | 没有用处，只能回 `IGNORED`，等于白做 | 有用 | 有用 |
| 影响金额的风险 | 没有 | **高** | 没有，不参与任何计算 |

乙的三张候选表都不合适：

| 表 | 为什么不行 |
|---|---|
| `ord_payment` 收款记录 | 唯一键是「支付单号＋订单号」，重复付款与原来那笔撞号，存不进去。存进去的会被算成实收，还可能被现有任务再退一次 |
| `ord_refund_obligation` 退款义务 | 表示「商城要退的钱」，会算进订单的退款占用；这笔钱不由商城退 |
| `payment_collection_receipt` 到账回执 | 一张支付单只能有一条，同样撞号；写进去还会当成到账播报，而且在主库，不在交易库 |

**采用丙**。通知本来就是「nearpay 告诉我们的一件事」，单独放最清楚，也不会碰到钱。
§2.4 原来的理由是避免两边各记一笔账。新表不是账：不参与实收、可退、汇总，也没有处理按钮，正本仍在 nearpay。

§2.4 已改成：

> 支付侧的异常不进交易库的收款与退款记录。nearpay 发来的多收通知另存一张表，只供订单上显示，不参与任何金额计算，处理仍在支付侧。

## 4 存放与显示

### 4.1 表

库：`n_trade_full`。模块迁移 `V19__payment_exception_notice.sql`；现场执行 `deploy/ume/v2-166-release/54-trade-payment-exception-notice.sql`，内容相同，独立审查后才能执行。

```sql
CREATE TABLE IF NOT EXISTS `ord_payment_exception_notice` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键，自增',
  `tenant_no` varchar(32) COLLATE utf8mb4_bin NOT NULL DEFAULT 'MAIN' COMMENT '租户编号',
  `exception_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '支付侧的异常号，一笔多收一个',
  `kind` varchar(16) COLLATE utf8mb4_bin NOT NULL COMMENT '原因：LATE 支付单关闭后才到账、DUPLICATE 同一支付单又付成一笔',
  `store_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '门店编号',
  `biz_type` varchar(16) COLLATE utf8mb4_bin NOT NULL COMMENT '支付单的业务类型：STORE_ORDER 门店订单、MALL_ORDER 商城单、PAY_GROUP 合并支付、FOOD_CHECK 餐饮先付、BIZ_COLLECT 直接收款',
  `biz_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '业务单号：STORE_ORDER 是门店订单号，BIZ_COLLECT 是收款单号，其余是合并支付单号',
  `pay_order_no` varchar(100) COLLATE utf8mb4_bin NOT NULL COMMENT '支付单号',
  `payment_no` varchar(64) COLLATE utf8mb4_bin NOT NULL COMMENT '多收的那一笔付款号',
  `exception_amount` bigint NOT NULL COMMENT '多收的这一笔金额（最小货币单位），不是订单金额；只供显示',
  `currency` char(3) COLLATE utf8mb4_bin NOT NULL COMMENT '币种',
  `detected_at` datetime(3) NOT NULL COMMENT '支付侧发现的时间（UTC）',
  `result` varchar(16) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '处理结果：空 待处理、RETURNED 已原路退回、IGNORED 核对后不退',
  `refund_no` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '支付侧退款单号，已退回才有',
  `closed_at` datetime(3) DEFAULT NULL COMMENT '处理完的时间（UTC）',
  `deleted` tinyint NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 正常、1 已删除',
  `version` bigint NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
  `created_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '创建人',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
  `updated_by` varchar(64) COLLATE utf8mb4_bin DEFAULT NULL COMMENT '更新人',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_payment_exception_no` (`tenant_no`, `exception_no`),
  KEY `idx_payment_exception_biz` (`tenant_no`, `biz_no`),
  KEY `idx_payment_exception_pay_order` (`tenant_no`, `pay_order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='多收付款通知：支付侧告知的多收付款与处理结果，只供订单上显示';
```

### 4.2 写入与应答

| 收到 | 表里没有 | 待处理 | 已处理完 |
|---|---|---|---|
| `PAYMENT_EXCEPTION` | 登记为待处理，`APPLIED` | `DUPLICATE` | 不改，`DUPLICATE` |
| `PAYMENT_EXCEPTION_CLOSED` | 直接登记为已处理，`APPLIED` | 补上结果，`APPLIED` | 不改，`DUPLICATE` |

- 靠唯一键和「结果为空才更新」保证重发、同时到达都只记一次。
- 找不到订单也登记，回 `APPLIED`，免得漏掉。
- 库写不进去就抛错，由对方重发。

### 4.3 显示

按业务单号找，业务类型也要对得上：`STORE_ORDER` 对门店订单号；`MALL_ORDER`、`PAY_GROUP`、`FOOD_CHECK` 对合并支付单号；
`BIZ_COLLECT`（「＋收款」）的单号不是订单号，按支付单号从这张订单的收款记录找，没挂到订单上的不显示。

| 谁看 | 接口 | 页面在哪 |
|---|---|---|
| 运营 | `POST /ops/store-order/detail` 加 `paymentExceptions` | nearpay 仓库的运营端「门店订单」 |
| 运营 | `GET /ops/orders/{orderNo}` 加同名字段（线上单，上一个接口只查门店单） | 本仓库运营端没有单独的订单详情页 |
| 店家 | `GET /biz/order/{subOrderNo}/full` 加同名字段 | Pocket 的订单详情 |

- 每条给出：`amountMinor`、`currency`、`reason`、`result`（空是待处理）、`refundNo`、`detectedAt`、`closedAt`（毫秒）。没有的给空数组。
- 合并付款涉及几家店时，单店看不到，只有能看全部门店的运营看得到。沿用异常收款现有规则，免得看到别家的金额。
- 页面要另外改，都不在本仓库。配送员那一档不给看。

### 4.4 已知的一种不一致

运营选「不退」以后，之前那笔退回又被渠道确认退成，商城仍显示「不退」。nearpay 每种通知只发一次，会在自己的运营端登记「可能退了两次」。

## 5 测试

| AC | 测试 |
|---|---|
| AC1、AC4、AC7 | `OrderPaymentResultServiceTest#paymentExceptionNoticesAreRecordedAndAcknowledged`、`#paymentExceptionNoticesAreNotAcknowledgedWhenNotStored`、`#malformedPaymentExceptionNoticesAreBadRequests` |
| AC2 | `OrderPaymentResultServiceTest#unknownOrMissingEventTypeIsRejected` |
| AC3 | `PaymentResultMqConsumerTest` 的绑定与 `#paymentExceptionNoticesGoToTheOrderReceiverAndAreRequeuedWhenNotStored`；`NearPayContractTest#eventsWeSubscribeToAndRead` |
| AC5 | `PaymentExceptionNoticeMysqlTest`：重发、倒序、四条同时到达、找不到订单也登记 |
| AC6 | 同上：合并付款涉及两家店时只有看得全的人看得到、「＋收款」按支付单号找；`OrderDetailProgressTest`：三个详情都带出 |
| AC7 | 同上 `#ordersAndMoneyRecordsStayUntouched`：登记前后订单、合并支付、收款、退款四张表逐行不变 |

MySQL 的几条要设 `COMMERCE_MYSQL_URL/USER/PASSWORD` 指向本机测试库，没设会跳过。

## 6 上线顺序

1. 独立审查 54 号脚本，在 `n_trade_full` 建表。**先建表再上包**，否则订单详情会报错。
2. ai-shop 上线，确认队列已绑上 4 个新键。
3. 最后才打开 nearpay 的 `near-pay.acq.shop-events.exception.enabled`。打开后看一眼死信和 `GIVEN_UP`。

要回退时倒着来：先关 nearpay 开关，再退旧包，最后跑 54 的回退脚本。旧包不认识这两种通知，会回 400。

开关关着期间发生的多收，nearpay 以后不会补发。
