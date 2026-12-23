# TDD-线下非现金收款的退款

状态：已实现，在分支 `claude/retail-c13-offline-refund-c392f9`，待合入、未部署；上线前先执行主库 V786，Pocket 先跟上再给岗位授权
关联：[零售-任务清单](./零售-任务清单.md) §45.7；[TDD-线上单当面收款与备注取消](./TDD-线上单当面收款与备注取消.md) §2.9；[TDD-商家统一鉴权全量执行计划](./TDD-商家统一鉴权全量执行计划.md) §4；[TDD-汇总切日不随时区变](./TDD-汇总切日不随时区变.md) §2.5
创建：2026-12-23 · 最后更新：2026-12-23

柜台单用银行转账、店里自己的刷卡机、其他方式收的款，现在不能退；订单列表也分不出「外接刷卡机」与「收款终端刷卡」。

档位 1：列表行多一个返回字段；加一个权限码；退款返回的 `kind` 多一个取值。不动端点、表结构、错误码、配置。

## 验收标准

收款方式字段：

- AC1：Given 一张单用外接刷卡机收 When 看订单列表 Then `paymentMethods` 是 `["EXTERNAL_POS"]`；用收款终端刷卡收的是 `["CARD"]`。
- AC2：Given 银行转账 When 看列表 Then 给 `BANK_TRANSFER`，与订单详情的 `paymentMethod` 同一个词。
- AC3：Given 一张单分几次、用几种方式收 When 看列表 Then 每种列一次；两种刷卡都有时两个都列。
- AC4：Given 已装机的 App 只读 `paySummary` When 升级后端 Then `paySummary` 的取值与现在一字不差。
- AC5：Given 没收款、收款已作废、只有退款行、收款没记方式 When 看列表 Then `paymentMethods` 是空数组。

退款：

- AC6：Given 转账、外接刷卡机、其他收的单，店员有 `mch:pay:external:refund` When 退款 Then 记一行负数，方式沿用原收款，时间存 UTC；不调支付通道。
- AC7：Given 店员只有现金退款权限 When 退这种单 Then 回 70006，不留计划也不记流水；反过来，只有新权限的人也退不了现金。
- AC8：Given 最近一笔收现金、之前一笔收转账 When 退的金额超过现金那笔 Then 先退现金、余下退转账，两种权限都要有。
- AC9：Given 一笔转账退款 When 看班次 Then 应有现金不变；When 看收款统计 Then 计在转账的退款里。
- AC10：Given 同一个请求号再送 When 退款 Then 不再记。
- AC11：Given 单上有一笔转账、一笔能原路退的收款 When 售后要退 Then 跳过转账，用能原路退的那笔。
- AC12：Given 餐饮、美业的单含这种收款 When 行业侧退 Then 与现在一样回「退不了」。
- AC13：Given 外接刷卡机收的单退了款 When 印退款小票 Then 渠道是 `EXTERNAL_POS`，不是 `CARD`。

不做：Pocket 的改动；发票冲红；线上单当面收款的退款（走售后，不走这里）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1–AC5 | §2.1：`OpsStoreOrderMapper#receivedMethods`、`OrderPageQueryServiceImpl#rows`、`OrderPageQueryService.Row` |
| AC6–AC8、AC10、AC11 | §2.2；`StoreOrderRefundServiceImpl` |
| AC7 | §2.3；`StoreOrderRefundService.Scope`、`BizStoreOrderRefundController` |
| AC9 | 不用改代码：`CashShiftMapper` 只认现金，`MoneySummaryMapper` 按方式分组 |
| AC12 | `IndustryOrderRefundPortImpl` |
| AC13 | `BusinessPrintFactServiceImpl#recordStoreRefund` |

## §1 现状（以代码为准，2026-12-23 重核）

### 1.1 退款在哪里被拒（改前）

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
- **连带缺陷**：售后定退款计划时先挑「能原路退的收款」，这一步也调 `kindOf`。单上只要有一笔转账、外接刷卡机或其他，整张售后的退款就登记成失败，哪怕另一笔线上收款足够退。现金收款会被正常跳过。已随 §2.2 修好。

### 1.2 这是有意收紧的，不是漏做

| 时间与出处 | 内容 |
|---|---|
| 2026-12-15 `bb82aff541`（统一退款） | 所有线下收款都按退现金处理，转账也能退 |
| 2026-12-16 `341516e0a2`（商家岗位授权） | 加上「不是现金就拒」 |
| [12-商家岗位P0](./三组账号与权限/12-商家岗位P0实施与模拟器验收.md)、[13-权限控制方案](./三组账号与权限/13-商家与Pocket权限控制方案.md) | 「外部非现金线下退款暂拒绝」 |
| [统一鉴权执行计划](./TDD-商家统一鉴权全量执行计划.md) 第四单元 | 「未支持的外部退款保持拒绝」 |
| 同上 §4 | 候选权限码 `mch:pay:external:refund` 待评审，「未批准前不新增默认授权」 |

收款那边已经分了权：现金要 `pay:cash:receive`，转账、刷卡机、其他要 `mch:pay:offline:record`。退款那边只有 `mch:pay:cash:refund`（名称是「原现金单退款」）。直接放开，等于把现金退款的人自动扩成能退转账。没有找到之后批准过的记录。

所以先停下来问了用户，结论在 §3。

### 1.3 现金退款影响什么，非现金怎样

| 地方 | 现金退款 | 非现金线下退款 |
|---|---|---|
| `ord_payment` | 一行负数，`purpose=REFUND`、`method=CASH`，指回原收款 | 一样，`method` 沿用原收款 |
| 班次、日结 | 减应有现金（`CashShiftMapper` 只认 `method='CASH'`） | 不进。收款时也没进，日结单没有非现金一栏，两头对称 |
| 收款统计（`MoneySummaryMapper#payments`） | 计在现金的退款 | 计在同一种方式的退款；外接刷卡机与终端刷卡在这里仍并在 `CARD`，收与退都是 |
| 日报的退款 | 计入，不分方式 | 一样 |
| 活动销售报表 | 统一退款不改原收款行的状态，报表只认旧入口的整单现金退 | 与统一现金退款一样，不多一种情况 |
| 退款小票 | 渠道印 `CASH`，原因印 `CASH` | 渠道印对外的词，原因印 `EXTERNAL` |
| 订单动态 | 「退款成功」，不分方式 | 一样 |
| 订单状态日志 | 「现金退款」 | 「线下退款」 |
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

### 2.2 退款（已实现）

店员当面把钱退给顾客，系统只登记。全部在现有的统一退款里改，不另起接口，不动表结构。

1. **分笔不变。** `allocate` 仍从最近一笔往前分。`kindOf` 对线下非现金给新的种类 `EXTERNAL`，不再拒绝。
2. **记帐共用现金那一段。** `execute` 里 `CASH` 与 `EXTERNAL` 走同一个分支，`method` 取原收款行的。可退额、部分退、请求号去重、锁单都在这之前，自然共用。
3. **退款时间**是同一句 `OrderPaymentTimes.utc(clock.instant())`，存 UTC。
4. **退款行的 `note`** 记 `EXTERNAL`（`OrderPaymentCodes.RefundKind`），`CASH` 只留给现金。
5. **返回**：
   - `kind` 给 `EXTERNAL`，`paymentMethod` 用对外的词（`BANK_TRANSFER`、`EXTERNAL_POS`、`OTHER`）。
   - `route`、`outcome`、`nextStep` 沿用 `CASH`、`CASH_TO_RETURN`、`RETURN_CASH`，含义是「店员当面退」。不给新值：Pocket 把不认识的 `outcome` 当处理中，店员会以为系统在退、不去退钱。
6. **小票**的退款渠道换成对外的词；状态日志写「线下退款」。
7. **售后自动退**：§1.1 的连带缺陷一起修好。转账那笔与现金一样被跳过，只用能原路退的收款。
8. **餐饮退菜、美业售后**走同一个服务，但**不跟着放开**：行业侧现在把退款权限整组给定，没有判过这个新权限。预览与退款照旧回「这张单退不了」，错误码不变。要放开另定。
9. **旧入口** `POST /biz/payment/offline-records/{recordNo}/refund` 仍只收现金。

### 2.3 权限码 `mch:pay:external:refund`

名称「线下收款退款（非现金）」。店主有全部权限，默认就能退；七个预置岗位都不给，由店主另外授权。混合单要同时有每一种的权限，规则与现在一样。

| 登记处 | 内容 |
|---|---|
| `BizPerms.EXTERNAL_REFUND` | 码与名称。先放进 `NO_APP_ENTRY`：Pocket 还没有入口，角色页暂不给勾，后端已认 |
| `V786__external_refund_perm.sql` | 主库功能点一行，只有数据，不建表、不给任何岗位授权 |
| `BizStoreOrderRefundController` | 有这个权限也能进退款接口 |
| `StoreFeatureMatrix` | 门店动作加 `order.refund.external` |
| `PrintActorFactory` | 能退的人也能看、能补打退款小票 |

`scripts/pocket-permissions.tsv` 这次不加：它与 Pocket 的 `PermCodes.kt` 逐字对账，要两边一起加。

| 其他文件 | 改动 |
|---|---|
| `StoreOrderRefundService`、`StoreOrderRefundServiceImpl` | 种类、权限、记帐、返回 |
| `StoreOrderSettlementServiceImpl`、`OrderPaymentCodes` | 日志措辞、`note` 取值 |
| `BusinessPrintFactServiceImpl`、`StoreRefundReceiptMapper` | 小票渠道 |
| `IndustryOrderRefundPortImpl` | 行业侧维持原样 |

## §3 结论

用户 2026-12-23 定：**单独一个权限**（方案乙）。

没选的方案甲是沿用 `mch:pay:cash:refund`。它改动小，但能退现金的人会自动也能退转账。钱箱里的现金有班次盯着，转账与外接刷卡机的退款不进班次，系统也核对不了钱真的退了没有。

## §4 上线

1. 主库先执行 V786。
2. 后端上线。旧版 Pocket 的店主从这时起就能退这种单，画面写「請退現金給顧客」，不会算进「要退的现金」合计。旧版按现金退款权限给按钮，所以只有现金权限的店员点了会被拒（70006）。
3. Pocket 跟上：退款按钮改看 `order.refund.external`，加权限码与 `kind=EXTERNAL`，按原方式写「请以银行转账退给顾客」。
4. Pocket 发版后，把新码移出 `NO_APP_ENTRY`、加进 `pocket-permissions.tsv`，店主才能在角色页授给别人。

## §5 对账三 · 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `OrderListPaymentMethodsTest#theStoresOwnCardMachineIsToldApartFromTheTerminal`、`#aTerminalCardPaymentStaysCard` |
| AC2 | `#aTransferUsesTheWordTheDetailUses` |
| AC3 | `#bothCardMachinesOnOneOrderAreBothListed`、`#repeatedMethodsAreListedOnceAndTheSummaryKeepsItsOrder` |
| AC4 | 上面各条都同时断言 `paySummary`；另有 `#aStoredSummaryIsKept` |
| AC5 | `#onlyConfirmedReceiptsWithAKnownMethodCount`、`#anUnpaidOrderHasNone` |
| AC6 | `OfflineNonCashRefundTest#aNonCashReceiptIsHandedBackInPerson`、`CashRefundShiftTest#aNonCashRefundIsBookedLikeCashButStaysOutOfTheShift` |
| AC7 | `OfflineNonCashRefundTest#itNeedsItsOwnPermission`；登记：`BizPermsTest`、`StoreFeatureMatrixTest`、`SchemaDriftTest` |
| AC8 | `OfflineNonCashRefundTest#aMixedOrderIsSplitFromTheLatestReceipt` |
| AC9、AC10 | `CashRefundShiftTest#aNonCashRefundIsBookedLikeCashButStaysOutOfTheShift` |
| AC11 | `OfflineNonCashRefundTest#anAfterSaleSkipsWhatHasToBeHandedBack` |
| AC12 | `OfflineNonCashRefundTest#theIndustrySideStillRefusesIt` |
| AC13 | `BusinessPrintFactServiceTest#aStoreRefundReceiptNamesTheChannelTheCustomerUsed` |

结果（2026-12-23）：相关类与约束测试共 32 个类 225 条，失败 1、跳过 1（`ArchitectureTest` 原有的一条）。失败的是 `MerchantP0Test#saleCannotDownloadMemberRoster`：`BizStoreSyncController` 在判权限前先回 `NOT_FOUND`，那个类这次没有改，与退款无关。

`CashRefundShiftTest`、`OrderListPaymentMethodsTest` 走 H2 的真 SQL。真 MySQL 与带 Spring 上下文的场景测试按约定没跑，其中与本次有关的是 `FoodPaidOrderRefundTest`、`IndustryServiceOrderMysqlTest`、`MerchantRoleFlowTest`、`RetailTicketPrintFlowTest`。

## §6 对账二 · 设计 → 实现

§2.1、§2.3 两张表里的文件都动了，另有测试类、测试库脚本与生成的清单，没有表外的文件。

**偏差**：无。
