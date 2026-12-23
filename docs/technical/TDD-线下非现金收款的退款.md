# TDD-线下非现金收款的退款

状态：收款方式字段（§2.1）已实现，在分支 `claude/retail-c13-offline-refund-c392f9`，待合入；退款（§2.2）只有设计，待用户定 §3 的权限后再实现
关联：[零售-任务清单](./零售-任务清单.md) §45.7；[TDD-线上单当面收款与备注取消](./TDD-线上单当面收款与备注取消.md) §2.9；[TDD-商家统一鉴权全量执行计划](./TDD-商家统一鉴权全量执行计划.md) §4；[TDD-汇总切日不随时区变](./TDD-汇总切日不随时区变.md) §2.5
创建：2026-12-23 · 最后更新：2026-12-23

柜台单用银行转账、店里自己的刷卡机、其他方式收的款，现在不能退；订单列表也分不出「外接刷卡机」与「收款终端刷卡」。

档位 1：列表行多一个返回字段。不动端点、库表、权限码、错误码、配置。

## 验收标准

收款方式字段（已实现）：

- AC1：Given 一张单用外接刷卡机收 When 看订单列表 Then `paymentMethods` 是 `["EXTERNAL_POS"]`；用收款终端刷卡收的是 `["CARD"]`。
- AC2：Given 银行转账 When 看列表 Then 给 `BANK_TRANSFER`，与订单详情的 `paymentMethod` 同一个词。
- AC3：Given 一张单分几次、用几种方式收 When 看列表 Then 每种列一次；两种刷卡都有时两个都列。
- AC4：Given 已装机的 App 只读 `paySummary` When 升级后端 Then `paySummary` 的取值与现在一字不差。
- AC5：Given 没收款、收款已作废、只有退款行、收款没记方式 When 看列表 Then `paymentMethods` 是空数组。

退款现状（用测试固定下来，放开时改预期）：

- AC6：Given 转账、外接刷卡机、其他收的单 When 退款或预览 Then 回 20024，不留计划也不记流水；同样金额的现金单能退。
- AC7：Given 最近一笔收现金、之前一笔收转账 When 退的金额在现金那笔之内 Then 可以退；超过它，或按全额预览 Then 回 20024。
- AC7a：Given 单上有一笔转账、一笔能原路退的收款 When 售后要退 Then 现在整张登记成失败（§1.1 的连带缺陷）；转账换成现金就正常。

退款放开后（未实现）：

- AC8：Given 有权限的店员 When 退一笔转账收的款 Then 记一行负数，方式沿用原收款；订单转部分退或全退；不调支付通道。
- AC9：Given 同一次退款 When 看班次与日结 Then 应有现金不变；When 看收款统计 Then 退款计在原收款的同一种方式下。
- AC10：Given 同一个请求号再送 When 退款 Then 不再记；可退额、部分退、混合单分到哪一笔，与现金退款同一段代码。

不做：Pocket 的改动；发票冲红；线上单当面收款的退款（走售后，不走这里）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1–AC5 | §2.1：`OpsStoreOrderMapper#receivedMethods`、`OrderPageQueryServiceImpl#rows`、`OrderPageQueryService.Row` |
| AC6、AC7、AC7a | §1.1；只加测试，不改代码 |
| AC8–AC10 | §2.2，未实现 |

## §1 现状（以代码为准，2026-12-23 重核）

### 1.1 退款在哪里被拒

收款都记在 `ord_payment`，线下的 `source=OFFLINE`，`method` 用库里的词：

| 收款方式 | 库里 `method` | 对外的词 |
|---|---|---|
| 现金 | `CASH` | `CASH` |
| 银行转账 | `TRANSFER` | `BANK_TRANSFER` |
| 外接刷卡机 | `CARD` | `EXTERNAL_POS` |
| 其他 | `OTHER` | `OTHER` |

`POST /biz/store-orders/refunds` 与 `/refunds/preview` 都进 `StoreOrderRefundServiceImpl#allocate`，从最近一笔收款往前分；分到线下且不是现金的那笔时，`kindOf` 抛 `STORE_ORDER_STATE_INVALID`（20024）。

- 混合单只在分到那笔时才拒：退得少能退，退得多整笔拒。
- 打开退款页时预览不带金额，等于按全额问，所以含这种收款的单一律预览失败，端上拿不到可退额。
- 旧入口 `POST /biz/payment/offline-records/{recordNo}/refund` 也只收现金，同一个错误码。
- **连带缺陷**：售后定退款计划时先挑「能原路退的收款」，这一步也调 `kindOf`。单上只要有一笔转账、外接刷卡机或其他，整张售后的退款就登记成失败，哪怕另一笔线上收款足够退。现金收款会被正常跳过。这条与权限无关，可以先单独修（跳过即可）。

### 1.2 这是有意收紧的，不是漏做

| 时间与出处 | 内容 |
|---|---|
| 2026-12-15 `bb82aff541`（统一退款） | 所有线下收款都按退现金处理，转账也能退 |
| 2026-12-16 `341516e0a2`（商家岗位授权） | 加上「不是现金就拒」 |
| [12-商家岗位P0](./三组账号与权限/12-商家岗位P0实施与模拟器验收.md)、[13-权限控制方案](./三组账号与权限/13-商家与Pocket权限控制方案.md) | 「外部非现金线下退款暂拒绝」 |
| [统一鉴权执行计划](./TDD-商家统一鉴权全量执行计划.md) 第四单元 | 「未支持的外部退款保持拒绝」 |
| 同上 §4 | 候选权限码 `mch:pay:external:refund` 待评审，「未批准前不新增默认授权」 |

收款那边已经分了权：现金要 `pay:cash:receive`，转账、刷卡机、其他要 `mch:pay:offline:record`。退款那边只有 `mch:pay:cash:refund`（名称是「原现金单退款」）。直接放开，等于把现金退款的人自动扩成能退转账。没有找到之后批准过的记录。

**所以退款这部分先不实现**，由用户定 §3。

### 1.3 现金退款现在影响什么，非现金应当怎样

| 地方 | 现金退款 | 非现金线下退款（放开后） |
|---|---|---|
| `ord_payment` | 一行负数，`purpose=REFUND`、`method=CASH`，指回原收款 | 一样，`method` 沿用原收款 |
| 班次、日结 | 减应有现金（`CashShiftMapper` 只认 `method='CASH'`） | 不进。收款时也没进，日结单没有非现金一栏，两头对称 |
| 收款统计（`MoneySummaryMapper#payments`） | 计在现金的退款 | 计在同一种方式的退款；外接刷卡机与终端刷卡在这里仍并在 `CARD`，收与退都是 |
| 日报的退款 | 计入，不分方式 | 一样 |
| 活动销售报表 | 统一退款不改原收款行的状态，报表只认旧入口的整单现金退 | 与统一现金退款一样，不多一种情况 |
| 退款小票 | 渠道印 `CASH`，原因印 `CASH` | 要印对外的词，否则外接刷卡机印成 `CARD` |
| 订单动态 | 「退款成功」，不分方式 | 一样 |
| 订单状态日志 | 「现金退款」（线下来源写死） | 改成「线下退款」 |
| 发票 | 发 `SUB_ORDER_REFUNDED`，由 `InvoiceRefundAdjustConsumer` 处理；开关 `shop.invoice.refund-adjust.enabled` 默认关，关着时要人工作废或折让 | 一样，它不看退款方式 |

### 1.4 `paySummary` 谁写、谁读

- `ord_store_order.pay_summary` 这一列从没有代码写过。列表是读的时候按本页单号查 `ord_payment`，把 `method` 去重后用 `+` 连起来。外接刷卡机与终端刷卡库里都是 `CARD`，所以分不开。
- 出口两个：`GET /biz/order`（带 `orderChannel`）与 `GET /ops/store-orders`，用同一种行。
- 读者只有 Pocket。ops-web、b-app、c-app、报表都不读。
- 如果直接让 `paySummary` 给出 `EXTERNAL_POS`：12-23 之后的 Pocket 认识；之前的版本不认识，列表只写「已付款」、丢掉方式，报表里从「刷卡」掉进「付款連結、儲值金、分次」那组。不会崩，但显示错。**所以不动它，另加字段。**

## §2 设计

### 2.1 列表行加 `paymentMethods`（已实现）

`Row` 末尾加 `paymentMethods`，字符串数组，两个出口一起带出。取值与订单详情的 `paymentMethod` 相同：

- 线下收款给 `CASH`、`BANK_TRANSFER`、`EXTERNAL_POS`、`OTHER`（`OfflineReceiptCodes`，与详情共用一处换词）。
- 收款终端、收款码、线上付的原样给，例如 `CARD`。
- 只算已入账、没作废的收款；去重；没记方式的（钱包、扫码只记了渠道）不列。

`paySummary` 与它由同一次查询得出，取值不变。查询从「只查没存摘要的单」变成「查本页所有单」；因为那一列从没写过，实际查的单与以前一样多，仍是一页一次。

用数组不用 `+` 连接：端上不必自己拆，也不会被 `contains("CASH")` 这类写法误判。

契约：[order-page.openapi.json](../api/order-page.openapi.json)。

| 文件 | 改动 |
|---|---|
| `trade/mapper/OpsStoreOrderMapper.java` | `paymentSummaries` 换成 `receivedMethods`，多给来源 |
| `trade/service/OrderPageQueryService.java` | `Row` 加字段 |
| `trade/service/impl/OrderPageQueryServiceImpl.java` | 拼旧摘要、给新字段 |
| `docs/api/order-page.openapi.json` | 新；这个接口原来没有契约文件 |
| `docs/technical/TDD-订单改造Q1Q3Q4-订单页查询.md` | 行字段补一项 |

### 2.2 退款（未实现，等 §3）

店员当面把钱退给顾客，系统只登记。全部在现有的统一退款里改，不另起接口，不动库表。

1. **分笔不变。** `allocate` 仍从最近一笔往前分，不为非现金另起规则。`kindOf` 不再拒绝线下非现金。
2. **记帐共用现金那一段。** `execute` 里现金分支的 `method` 改成取原收款行的 `method`（计划查询 `legs` 已经带出），现金单的结果不变。可退额、部分退、请求号去重、锁单都在这一段之前，自然共用。
3. **退款时间**用同一句 `OrderPaymentTimes.utc(clock.instant())`，存 UTC。
4. **退款行的 `note`** 加一个取值「线下退款」，定义在 `OrderPaymentCodes.RefundKind`；`CASH` 只留给现金。
5. **返回**：`paymentMethod` 对线下收款换成对外的词。`route`、`outcome`、`nextStep` 沿用 `CASH`、`CASH_TO_RETURN`、`RETURN_CASH`，含义扩成「店员当面退」。不给新值，因为 Pocket 把不认识的 `outcome` 当处理中，会一直等。旧版会写「请退现金」，所以 Pocket 要先跟上再放开。
6. **小票**的退款渠道走 `OfflineReceiptCodes.shownMethod`。
7. **售后自动退**不受影响：没有支付单号的收款仍不由系统替退。`kindOf` 不再抛错之后，§1.1 的连带缺陷也一起消失：跳过这一笔，只用能原路退的收款。
8. **餐饮退菜**走同一服务，会跟着放开。它的权限在行业侧给定，现在是现金、通道、储值都放行，放开前要与餐饮确认。

权限按 §3 的结论二选一：

- **方案甲**：非现金的 `kind` 也记 `CASH`，验 `mch:pay:cash:refund`。改动最小。
- **方案乙**：`kind` 记一个新值，`requireLeg` 验新权限码 `mch:pay:external:refund`；混合单要同时有几种权限，规则与现在一样。要加权限码（`BizPerms`、权限库种子、Pocket 权限对账、登记表）。对外的 `kind` 仍给 `CASH`。

## §3 待用户定

**非现金线下收款放不放开退款，用哪个权限？**

| | 方案甲：沿用现金退款权限 | 方案乙：单独一个权限码 |
|---|---|---|
| 谁能退 | 现在能退现金的人，自动也能退转账、刷卡机 | 店主默认能退；其他岗位要另外授权 |
| 与收款那边 | 收款分两个权限，退款合成一个 | 两边都分 |
| 与已有权限方案 | 推翻「暂拒绝」和「不把旧码扩成新码」 | 就是方案里的候选码，等于批准它 |
| 代价 | 小 | 多一个权限码，三处登记加 Pocket |

**建议方案乙。** 钱箱里的现金有班次盯着，退多了交班就露出来；转账与外接刷卡机的退款不进班次，系统也核对不了钱真的退了没有，风险更高，不该顺带放开。

选甲或乙之后，都要同时改掉 §1.2 列的几处「暂拒绝」。

## §4 上线

- §2.1 只加字段，后端先上，Pocket 后跟，旧版不受影响。
- §2.2 放开时，Pocket 先能显示「当面退款」，后端再放开。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `OrderListPaymentMethodsTest#theStoresOwnCardMachineIsToldApartFromTheTerminal`、`#aTerminalCardPaymentStaysCard` |
| AC2 | `#aTransferUsesTheWordTheDetailUses` |
| AC3 | `#bothCardMachinesOnOneOrderAreBothListed`、`#repeatedMethodsAreListedOnceAndTheSummaryKeepsItsOrder` |
| AC4 | 上面各条都同时断言 `paySummary`；另有 `#aStoredSummaryIsKept` |
| AC5 | `#onlyConfirmedReceiptsWithAKnownMethodCount`、`#anUnpaidOrderHasNone` |
| AC6 | `OfflineNonCashRefundTest#aNonCashOfflineReceiptIsRefused`、`#theSameReceiptInCashCanBeReturned` |
| AC7 | `OfflineNonCashRefundTest#aMixedOrderIsRefusedOnlyOnceTheRefundReachesTheNonCashReceipt` |
| AC7a | `OfflineNonCashRefundTest#anAfterSaleOnAMixedOrderFailsEvenWhenTheOnlinePartCoversIt`、`#anAfterSaleSkipsACashReceipt` |
| AC8–AC10 | 未实现，没有测试 |

结果（2026-12-23）：新写的两个类 15 条全过；连同相关类与约束测试共 13 个类 105 条，失败 0、跳过 1（`ArchitectureTest` 原有的一条）。

```
OrderListPaymentMethodsTest  tests=8   failures=0
OfflineNonCashRefundTest     tests=7   failures=0
```

`OrderListPaymentMethodsTest` 的收款行走 H2 的真 SQL。真 MySQL 与带 Spring 上下文的场景测试按约定没跑。

## §6 对账二 · 设计 → 实现

§2.1 表里的五个文件都动了，另有两个新测试类与文档索引，没有表外的文件。退款服务一行没改。

**偏差**：无。
