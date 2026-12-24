# TDD-次卡定义售卖扣次退次

状态：已实现，未部署 · 2026-12-23 · 档 2（动了库表、端点、错误码）

依据：[会员营销任务清单](会员营销-任务清单.md) 功能-20、功能-16；用户已定：旧权益接口删掉后，次卡按卡券对象重做，不接旧接口；只做原来有的功能，不新增（2026-12-23，见 §7）。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 商家定义次卡：次数、有效期、适用项目或商品、适用门店；售价就是所卖规格的价格 | `TimesCardTemplateService` |
| AC2 | 次卡当商品卖，走零售建单与付清；付清后发卡，重复的付清事件只发一次 | `TimesCardSaleServiceImpl`、`CouponGrantService#syncSold` |
| AC3 | 没有会员的单买不了次卡；停售、已结束的次卡卖不出去 | `TimesCardSalePort#requireSellable` |
| AC4 | 整单退、退掉其中几张，没用过的卡自动收回；先收到退款再收到付清也不会多发 | `syncSold` |
| AC5 | 用过的卡默认不自动退：退款前就拒绝，并说明怎么办 | `TimesCardSalePort#requireRefundable` |
| AC6 | 先查再扣；同一请求只扣一次；并发不超扣 | `CouponUseServiceImpl#redeem` |
| AC7 | 只能在适用门店、对适用项目扣 | 同上 |
| AC8 | 总量上限、每人限购：建单时就拒绝，收钱之前生效；并发抢最后一张不超卖 | `TimesCardSalePort#hold`、`CouponGrantService#holdSold` |
| AC9 | 没付款就取消、建单没成的，名额放开 | `syncSold`、`releaseSold` |
| AC10 | 到期前提醒持卡人 | 并入 `coupon-expiry-reminder` |
| AC12 | 付清了没发出去的，商家看得到原因，能重试 | `TimesCardIssueService`，§8.1 |
| AC13 | 付清、退款事件丢了，也会补发、收回；重复跑不多发 | `TimesCardReissueJob`，§8.2 |
| AC14 | 次卡商品没设次卡不能上架 | `ListingGate`，§8.3 |
| AC11 | 旧的售卡流程与 `card-sale-recovery` 去掉 | §3 |

**不做**：前端页面；美业、餐饮的接入（§4）；用过的卡怎么折算退款（§6 待用户定）。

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

- 总量上限 `totalCount`、每人限购 `perUserLimit` 存在 `pmt_quota` 的总量行，与券同一处；空 = 不限。上限不能改到已卖出加占住的以下，限购不能改到已有人买到的张数以下。

除 `sale_sku_no` 外不加列、不加表。`ent_grant` 另加索引 `ix_grant_source`（租户、来源、来源单号）：每笔退款都要按订单找它发出去的卡。

### 2.2 售卖与发卡

**先占名额再收钱。** 建单事务里、订单行落库之后占名额；占不到就整单拒绝。线上、柜台同一个方法。

| 时刻 | 名额（`pmt_quota` 总量行与每人行） | 预留（`pmt_reservation`，类型 `ENT_SALE`，一个订单行一条） |
|---|---|---|
| 建单 | 占用 +n；先锁总量行再判两个上限，所以不超卖 | 新建 `RESERVED`，记下按哪一版卖 |
| 建单事务回滚 | 占用 −n | `RELEASED` |
| 没付款就取消（含超时） | 占用 −n | `RELEASED` |
| 付清发卡 | 占用 −n，已用 +n | `MOVED`，记发放号 |
| 发卡后退款、收卡 | **不变** | 不变 |

- 最后一行照旧实现：上限管的是一共发过多少张，发出去再退的也算，改版也不清零。
- 付清时不再判上限：钱已经收了。上线前建的、没占过名额的单照常发卡并计数。
- 会员营销库与订单不在一个事务里。进程死在两步之间的，占满 30 分钟后由 `activity-reservation-recovery` 问订单：订单不在就放开；已付清、已取消的按订单补做；还没付款的继续占着。

付清、取消、退款、售后退款四种事件都只当触发，统一走一步：读这一单现在的样子，算出每一行该有几张卡，多退少补。

```
该有几张 = 已付清 且 没退完、没取消 ? 行数量 − 已退数量 : 0
没发过 且 该有 > 0      → 发卡
发过   且 现有 > 该有   → 收回多出来的，先收没用过的
```

- 发放号由「订单号 + 行号」算出，先锁这张次卡的额度行再查，所以重复事件、并发事件都只发一次。
- 按占名额时那一版发，付清前改了定义不影响这一单。
- 退款先到、付清后到：那时订单已经是退完，该有 0 张，不发。
- 退过一次再也不补发：发放号还在。

### 2.3 退款

| 情形 | 处理 |
|---|---|
| 整单退或按行退，这几张没用过 | 放行，退成后卡自动收回 |
| 整单退或按行退，要退的张数多于没用过的张数 | 拒绝 `TIMES_CARD_USED`，提示按金额退 |
| 柜台按金额退 | 放行：金额由商家自己定，这就是用过的卡的人工处理办法；退到 0 时卡收回 |
| 系统因交易不成立退款 | 放行，卡收回 |

退款从发起到到账之间，卡理论上还能被扣。这时收回剩余次数，并在日志里留一条告警。

### 2.4 扣次

店员扫码或手输核销码，与到店兑换券同一个入口：

1. 锁卡这一行。
2. 请求键算出的使用意图已存在，就返回那一次的结果。没带键时沿用「3 秒内重复点击算同一次」。
3. 判：已收回、已用完、已过期、不在适用门店、不是适用项目、剩余次数不够。
4. 写使用意图、使用记录、流水，扣次数，同一个事务。

- 次卡限了不止一种商品时，扣次必须说明用在哪个商品；只限一种时可以不填。
- 扣了就不能撤销，与兑换券、与旧实现一致。
- 门店判断对所有到店券一起生效：以前指定门店的兑换券在柜台列表里看不到，但扫码仍能核销，两处口径不一致。

### 契约变更

**库表**（会员营销库 `V9__times_card.sql`）：`ent_template` 加 `sale_sku_no varchar(32)` 与索引 `ix_template_sale_sku (tenant_no, sale_sku_no)`。

**端点**

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/biz/times-card/list` | `biz:campaign` | `includeEnded`；返回两个上限、`soldCount`（退款收回的也算）、`heldCount`（未付款占住的） |
| GET | `/biz/times-card/get` | `biz:campaign` | `cardNo` |
| POST | `/biz/times-card/create` | `biz:campaign` | 新建；可选 `totalCount`、`perUserLimit` |
| POST | `/biz/times-card/update` | `biz:campaign` | 整张改，规格不能换；两个上限不传就是不限 |
| POST | `/biz/times-card/status/update` | `biz:campaign` | `ACTIVE` / `PAUSED` / `ENDED`，结束后不能恢复 |
| GET | `/biz/times-card/issue-failure/list` | `biz:campaign` | 付清了没发出去的次卡，只列自己能管的店，新的在前，最多 200 条。`reason`：`NO_BUYER` 没选会员 / `NO_CARD` 没设次卡 / `ISSUE_FAILED` 发放出错 |
| POST | `/biz/times-card/issue-failure/retry` | `biz:campaign` | `issueNo`。按订单现状再发一次，返回处理后的 `status`：`EXCEPTION` 还是没发出去 / `COMMITTED` 已补发 / `ABORTED` 已退款不用发 |
| GET | `/biz/coupon-redeem/{code}` | `biz:verify` | 已有。返回多了 `kind`、`goodsNos` |
| POST | `/biz/coupon-redeem` | `biz:verify` | 已有。入参多了可选的 `units`、`goodsNo`、`requestKey` |

**端口**：`TimesCardSalePort`（能不能上架给商品；能不能卖、占名额、能不能退给交易）；`TimesCardOrderPort`（订单现状、按付清时间分批列出含卡的单，交易提供）。

**错误码**（三语）：`TIMES_CARD_USED(40037)`、`TIMES_CARD_GOODS_MISMATCH(40038)`、`TIMES_CARD_NOT_ON_SALE(40039)`、`TIMES_CARD_BUYER_REQUIRED(40043)`、`COUPON_STORE_MISMATCH(40044)`、`TIMES_CARD_SKU_TAKEN(40045)`、`TIMES_CARD_SKU_INVALID(40046)`、`TIMES_CARD_SOLD_OUT(40047)`、`TIMES_CARD_USER_LIMIT(40048)`、`TIMES_CARD_NOT_DEFINED(40049)`。

**任务**：`times-card-reissue`，每小时第 20 分，默认停用（§8.2）。

**配置**：删掉 `shop.trade.paid-card-sale.enabled`。

## §3 去掉旧的售卡流程

旧流程：建单时把「权益绑定」拍成快照 → 付款前去 near-pay 预占 → 付清后去 near-pay 确认 → 每分钟恢复一次。新流程的占名额与发卡都在会员营销库（§2.2），靠发放号防重，失败由事件重投；恢复并进已有的 `activity-reservation-recovery`，不另设任务。

删除 `CardSaleCoordinator`、`CardSaleRecoveryJob`、`CardSaleRecoveryService`、`CardSaleSnapshotService`、`CardSaleGrantSourcePortImpl`、`PaidCardPaymentGatePortImpl` 及它们专用的端口与测试。

- `ord_card_sale_snapshot` 表留着不读不写，等现场确认没有数据再删。
- 没有绑定次卡定义的 `CARD` 类商品不能上架（§8.3）。以前已经上架的，建单时还没有拦，由零售做（[交接设计](TDD-付清后按商品种类交接.md) 步骤 1）；卖出去的会留下「没发出去」的记录。

## §4 美业与餐饮怎么接

以后再定。现在没有调用方，不预留端口。

## §5 测试与对账二

| AC | 测试 |
|---|---|
| AC1、AC3 | `TimesCardFlowTest`：建、改、停售；重复绑定规格；没有会员 |
| AC2、AC4 | `TimesCardFlowTest`：重复付清、先退后付、整单退、退其中一张 |
| AC5 | `TimesCardFlowTest`：用过的拒绝退 |
| AC6、AC7 | `TimesCardFlowTest`：同键只扣一次、并发不超扣、跨店、项目不符 |
| AC8、AC9 | `TimesCardFlowTest`：占满拒绝、每人限购、十人抢三张、取消放开、退款不放开、回滚放开、恢复、改上限 |
| AC10 | `CouponExpiryReminderFlowTest` 加次卡 |
| AC12 | `TimesCardIssueFlowTest`：三种原因各留一条、重复不多留、重试发出去、退款后终止、门店和主体范围；一行出错别的行照发 |
| AC13 | `TimesCardIssueFlowTest`：丢事件后补发和收回、重复跑、坏单不挡别的、按付清时间列单；`TimesCardReissueJobTest` |
| AC14 | `TimesCardIssueFlowTest`：没设、漏一个规格、停用的规格、停售、已结束、换版草稿、普通商品 |

2026-12-23 跑过：`TimesCardIssueFlowTest`、`TimesCardReissueJobTest`、`BizEndpointPermTest`，全部通过。其余已写、已编译，**没有跑**（用户要求最后统一跑）。

| 对什么 | 怎么对 |
|---|---|
| 订单 ↔ 卡 | 每个次卡行：未收回的卡张数 = 数量 − 已退数量；退完的单 = 0 |
| 名额 ↔ 预留 | 总量行的占用 = 该卡 `RESERVED` 预留的张数之和 = 各人占用之和 |
| 卡 ↔ 流水 | 剩余次数 = 该卡流水增减之和 |
| 卡 ↔ 使用记录 | 总次数 − 剩余 = 未回补的使用次数（未收回的卡） |

## §6 要用户确认的事

| # | 问题 | 建议 | 理由 |
|---|---|---|---|
| 1 | 用过的次卡怎么退 | 已用次数按单次原价扣，剩下的退；扣完不足 0 就不退。上线前由财务、法务看过 | 与 2026-08-28 评审 A2 的倾向一致，该项当时注明要复核。现在先拒绝，商家可以按金额手工退 |
| 2 | 转让、延期、冻结 | 先不做 | 没有需求来源 |

## §7 与原功能对照后的去留（用户 2026-12-23 定）

- 去掉：撤销已扣的次数；行业端口与按业务单退回次数。原来都没有。
- 保留：退款时查卡、退成后收卡；到店券核销查门店；柜台单卖次卡并发卡（须先选会员）。
- 补回：总量上限、每人限购（§2.2）。
- 有商家要用再补：每日限次、首次使用起算、自然月有效期、一件多张、冻结与解冻、扣次前顾客确认、草稿。

## §8 没发出去的、补发、上架拦截

来自[交接设计](TDD-付清后按商品种类交接.md) §2.8 的 M2、M3、M4。零售付清就完成，下面都是营销自己的事。

### 8.1 没发出去的留记录

`sync` 发现该发而发不出去时，在 `ent_grant` 留一行，状态 `EXCEPTION`，原因写 `reason_code`。**不加表、不加列**：发放记录本来就有异常状态、原因码和按状态恢复的索引。

- 发放号与真正发放的是同一个，所以一个订单行最多一条，补发成功就把这一条转为 `COMMITTED`，清空原因。
- 订单行号和规格号存在 `source_snapshot`。
- 一单有几行次卡时逐行处理：一行出错，先记下来，别的行照发，最后仍把错误抛出去，由事件重投。
- 没买家、没设次卡不算出错，重投也没用，所以不抛。
- 之后订单退完或取消，记录转 `ABORTED`，不再列出来。
- 写记录前锁住主体。`uk_grant` 在正式库是普通索引，不能靠它挡住同一行写两条。

商家看列表、点重试（§2 契约表）。重试就是再走一次 `sync`。

**没有做**，因为原来没有这两种功能，要不要由用户定：

- 给没买家的单指定一位会员再发。
- 卖出去之后才设的次卡，用到以前的单上（现在按下单那一刻的设置找，找不到）。

这两种现在按金额退款处理。退到 0 时记录自动终止。

### 8.2 补发

任务 `times-card-reissue`，一轮做两件事，各最多 200 单：

1. 往回看 7 天内付清、含卡的单，找出没对齐的（该发没发，或退了没收），逐单调 `sync`。付清不到 5 分钟的留给事件。
2. 以前没发出去的，按最近一次尝试的先后轮着重试。5 分钟内试过的不试；总发不出去的会排到后面，不挡别的。

- 不另记处理到哪：处理过的每一行都有发放记录，下一轮不会再挑出来。
- 停久了再开，手动跑一次，把参数 `days` 给大。
- 有出错的单时任务报 `FAILED`，明细看 §8.1 的列表。
- 按付清时间列单在交易库上没有合适的索引，现在是整表走一遍。单量大了要给 `ord_store_order`、`ord_pay_group` 的付清时间加索引，由零售定。

### 8.3 上架拦截

所有让商品上架的路径都经过 `ListingGate`，只在这里加一处：类型是 `CARD` 的，每个没停用的规格都要设过次卡，否则 `TIMES_CARD_NOT_DEFINED`。

- 停售的次卡算设过（商家主动停的，建单时会拒绝）；已结束的不算。
- 设次卡不要求商品已上架，所以顺序是：建商品 → 设次卡 → 上架。
- 审核通过时自动上架被拦的，商品保持下架，商家自己点上架时看到原因，与类目资质的处理一致。
- 在架的次卡商品要加规格：先下架，加好规格、设好次卡，再上架。
