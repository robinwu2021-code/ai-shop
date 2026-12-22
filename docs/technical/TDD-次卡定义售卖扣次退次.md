# TDD-次卡定义售卖扣次退次

状态：已实现，未部署 · 2026-12-23 · 档 2（动了库表、端点、错误码）

依据：[会员营销任务清单](会员营销-任务清单.md) 功能-20、功能-16；用户已定：旧权益接口删掉后，次卡按卡券对象重做，不接旧接口。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 商家定义次卡：次数、有效期、适用项目或商品、适用门店；售价就是所卖规格的价格 | `TimesCardTemplateService` |
| AC2 | 次卡当商品卖，走零售建单与付清；付清后发卡，重复的付清事件只发一次 | `TimesCardSaleServiceImpl`、`CouponGrantService#syncSold` |
| AC3 | 没有会员的单买不了次卡；停售、已结束的次卡卖不出去 | `TimesCardSalePort#requireSellable` |
| AC4 | 整单退、退掉其中几张，没用过的卡自动收回；先收到退款再收到付清也不会多发 | `syncSold` |
| AC5 | 用过的卡默认不自动退：退款前就拒绝，并说明怎么办 | `TimesCardSalePort#requireRefundable` |
| AC6 | 先查再扣；同一请求只扣一次；并发不超扣 | `CouponUseServiceImpl#consume` |
| AC7 | 只能在适用门店、对适用项目扣 | 同上 |
| AC8 | 撤销扣次、业务单取消后退回次数，做几次都一样 | `cancelUse`、`TimesCardPort#giveBack` |
| AC9 | 零售柜台与美业用同一个入口 | `spi/marketing/TimesCardPort` |
| AC10 | 到期前提醒持卡人 | 并入 `coupon-expiry-reminder` |
| AC11 | 旧的售卡流程与 `card-sale-recovery` 去掉 | §3 |

**不做**：前端页面；美业、餐饮执行库的改动（§4 只写方案）；用过的卡怎么折算退款（§6 待用户定）。

## §1 现状

- `ent_template` / `ent_instance` / `ent_usage` 的列早就给次卡留好了位置：类别 `PAID_CARD`、权益 `SERVICE_UNITS`、发放方式 `PAID_ORDER`、`total_units`。代码里还没有用。
- 到店兑换券已经有「按码查、按码核销」（`CouponRedeemService`），一次扣一次，不看门店，也不能撤销。
- 旧的售卡流程（`CardSaleCoordinator` 一组）把卡发到 near-pay 的权益账上。绑定次卡的接口已经删掉，售卖开关默认关闭，代码里没有任何入口能让一个规格变成「可售的卡」。它不再服务任何人。

**影响面**：零售建单、线上下单各加一处「能不能卖」；柜台退款、售后各加一处「能不能退」；付清、退款事件多一个消费者；券包、柜台券列表多出次卡。

## §2 方案

### 2.1 定义

一张次卡是 `ent_template` 的一行（每改一次一版），指向一个规格：`sale_sku_no`。

- **售价不另存**：就是那个规格的价格，在商品里改。存两份迟早对不上。
- 规格所属商品的类型必须是 `CARD`；同一个规格同时只能卖一种次卡。
- 有效期两种：付款后 N 天；固定起止。
- 适用范围写在 `pmt_activity_scope`：门店若干行、商品若干行，都不填就是全店全部商品。
- 改定义只影响之后卖出的卡，已发出的按当时的规则快照执行。

除 `sale_sku_no` 外不加列、不加表。`ent_grant` 另加索引 `ix_grant_source`（租户、来源、来源单号）：每笔退款都要按订单找它发出去的卡。

### 2.2 售卖与发卡

付清、退款、售后退款三种事件都只当触发，统一走一步：读这一单现在的样子，算出每一行该有几张卡，多退少补。

```
该有几张 = 已付清 且 没退完、没取消 ? 行数量 − 已退数量 : 0
没发过 且 该有 > 0      → 发卡
发过   且 现有 > 该有   → 收回多出来的，先收没用过的
```

- 发放号由「订单号 + 行号」算出，先锁这张次卡的额度行再查，所以重复事件、并发事件都只发一次。
- 按下单那一刻生效的那一版发，付清前改了定义不影响这一单。
- 退款先到、付清后到：那时订单已经是退完，该有 0 张，不发。
- 退过一次再也不补发：发放号还在。

### 2.3 退款

| 情形 | 处理 |
|---|---|
| 整单退或按行退，这几张没用过 | 放行，退成后卡自动收回 |
| 整单退或按行退，要退的张数多于没用过的张数 | 拒绝 `TIMES_CARD_USED`，提示先撤销扣次 |
| 柜台按金额退 | 放行：金额由商家自己定，这就是用过的卡的人工处理办法；退到 0 时卡收回 |
| 系统因交易不成立退款 | 放行，卡收回 |

退款从发起到到账之间，卡理论上还能被扣。这时收回剩余次数，并在日志里留一条告警。

### 2.4 扣次与退次

一个核心方法，三个入口（店员扫码、行业端口按卡号、业务单退回）：

1. 锁卡这一行。
2. 请求键算出的使用意图已存在，就返回那一次的结果。没带键时沿用「3 秒内重复点击算同一次」。
3. 判：已收回、已用完、已过期、不在适用门店、不是适用项目、剩余次数不够。
4. 写使用意图、使用记录、流水，扣次数，同一个事务。

- 次卡限了不止一种商品时，扣次必须说明用在哪个商品；只限一种时可以不填。
- 撤销：按使用记录号撤销，次数加回，原记录标已回补。到店兑换券仍不可撤销（东西已经给出去了）。
- 来源写成订单号的扣次，订单取消或整单退时随券一起自动退回；写成服务单号的，由行业调 `giveBack`。
- 门店判断对所有到店券一起生效：以前指定门店的兑换券在柜台列表里看不到，但扫码仍能核销，两处口径不一致。

### 契约变更

**库表**（会员营销库 `V9__times_card.sql`）：`ent_template` 加 `sale_sku_no varchar(32)` 与索引 `ix_template_sale_sku (tenant_no, sale_sku_no)`。

**端点**

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/biz/times-card/list` | `biz:campaign` | `includeEnded` |
| GET | `/biz/times-card/get` | `biz:campaign` | `cardNo` |
| POST | `/biz/times-card/create` | `biz:campaign` | 新建 |
| POST | `/biz/times-card/update` | `biz:campaign` | 整张改，规格不能换 |
| POST | `/biz/times-card/status/update` | `biz:campaign` | `ACTIVE` / `PAUSED` / `ENDED`，结束后不能恢复 |
| POST | `/biz/times-card/usage/cancel` | `biz:verify` | `{usageNo}`，撤销一次扣次 |
| GET | `/biz/coupon-redeem/{code}` | `biz:verify` | 已有。返回多了 `kind`、`goodsNos` |
| POST | `/biz/coupon-redeem` | `biz:verify` | 已有。入参多了可选的 `units`、`goodsNo`、`requestKey`；返回多了 `usageNo` |

**端口**：`TimesCardPort`（查、扣、退，给零售与行业）；`TimesCardSalePort`（能不能卖、能不能退，给交易）；`TimesCardOrderPort`（订单现状，交易提供）。

**错误码**（三语）：`TIMES_CARD_USED(40037)`、`TIMES_CARD_GOODS_MISMATCH(40038)`、`TIMES_CARD_NOT_ON_SALE(40039)`、`TIMES_CARD_BUYER_REQUIRED(40043)`、`COUPON_STORE_MISMATCH(40044)`、`TIMES_CARD_SKU_TAKEN(40045)`、`TIMES_CARD_SKU_INVALID(40046)`。

**配置**：删掉 `shop.trade.paid-card-sale.enabled`。

## §3 去掉旧的售卡流程

旧流程：建单时把「权益绑定」拍成快照 → 付款前去 near-pay 预占 → 付清后去 near-pay 确认 → 每分钟恢复一次。新流程付清后直接在会员营销库发卡，靠发放号防重，失败由事件重投，不需要预占，也不需要恢复任务。

删除 `CardSaleCoordinator`、`CardSaleRecoveryJob`、`CardSaleRecoveryService`、`CardSaleSnapshotService`、`CardSaleGrantSourcePortImpl`、`PaidCardPaymentGatePortImpl` 及它们专用的端口与测试。

- `ord_card_sale_snapshot` 表留着不读不写，等现场确认没有数据再删。
- 没有绑定次卡定义的 `CARD` 类商品照旧能卖，只是不发卡（以前也是这样）。

## §4 美业与餐饮怎么接（只写方案，不动手）

- 美业：服务完成时按服务单调 `TimesCardPort.consume`，来源 `SERVICE`、来源号用服务单号、请求键用「服务单号 + 行号」；服务单撤销时调 `giveBack`。执行库需要在服务明细上记一列「抵扣的使用记录号」，由美业那条线加。
- 被次卡抵掉的项目在结账单上怎么显示金额、提成按什么基数算，美业还没有规则，接入前要先定。
- 餐饮：暂无场景。

## §5 测试与对账二

| AC | 测试 |
|---|---|
| AC1、AC3 | `TimesCardFlowTest`：建、改、停售；重复绑定规格；没有会员 |
| AC2、AC4 | `TimesCardFlowTest`：重复付清、先退后付、整单退、退其中一张 |
| AC5 | `TimesCardFlowTest`：用过的拒绝退、撤销后可退 |
| AC6–AC8 | `TimesCardFlowTest`：同键只扣一次、并发只成功一次、跨店、项目不符、撤销两次、按来源退回 |
| AC10 | `CouponExpiryReminderFlowTest` 加次卡 |

测试已写、已编译，**没有跑**（用户要求最后统一跑）。

| 对什么 | 怎么对 |
|---|---|
| 订单 ↔ 卡 | 每个次卡行：未收回的卡张数 = 数量 − 已退数量；退完的单 = 0 |
| 卡 ↔ 流水 | 剩余次数 = 该卡流水增减之和 |
| 卡 ↔ 使用记录 | 总次数 − 剩余 = 未回补的使用次数（未收回的卡） |

## §6 要用户确认的事

| # | 问题 | 建议 | 理由 |
|---|---|---|---|
| 1 | 用过的次卡怎么退 | 已用次数按单次原价扣，剩下的退；扣完不足 0 就不退。上线前由财务、法务看过 | 与 2026-08-28 评审 A2 的倾向一致，该项当时注明要复核。现在先拒绝，商家可以按金额手工退 |
| 2 | 转让、延期、冻结 | 先不做 | 没有需求来源 |
