# TDD-平台补贴随结算单补给商家

状态：本仓库部分已实现（未部署，送账开关默认关闭），支付服务那一项待做 · 2026-12-22

依据：[会员营销任务清单](会员营销-任务清单.md) 功能-22、功能-21（用户 12-22「都按建议」：平台出的那部分优惠随结算单一起补，支付那边的账单加一项；做完之前平台活动不开放报名）；
[PRD-营销-活动统一模型](../requirements/PRD-营销-活动统一模型.md) §4.5.5 与 AC-16。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 付清后，这一单平台出了多少、哪个活动出的，各记一行，合计等于子单的 `discount_platform` | `PlatformSubsidyServiceImpl` |
| AC2 | 部分退按累计已退货款的比例冲回，运费不参与；退完或取消时正好冲到 0 | 同上 |
| AC3 | 已经送去结算的单再退，另记一行负数，进后面的结算单，不改已送的那行 | 同上 |
| AC4 | 事件重复、先退款后付清、并发处理，结果都一样 | 锁这一单的明细 + 唯一键 |
| AC5 | 线下收款的单不随结算单补，但留账可查 | 状态 `HELD` |
| AC6 | 任意一单可以重新核对并补齐，做几次都一样 | `POST /ops/promotion/platform-subsidy/reconcile` |
| AC7 | 送给支付服务的一步有开关，默认关闭；没接通时报错、不标已送 | `PlatformSubsidyDispatchJob` |
| AC8 | 商家、运营查得到明细；商家只看得到自己的、自己有权限的门店 | 两个 `list` 端点 |
| AC9 | 平台活动报名默认关闭，报名时明确说「暂未开放」（三语） | `ENROLLMENT_NOT_OPEN` |

**孤立项**：没有。
**不做**：near-pay 的改动（见[对接说明](对接说明-near-pay结算单平台补贴项.md)）；Pocket 与运营端页面（功能-21、功能-23）。

## §1 现状

- 金额已经有了：下单时子单记 `discount_platform`（平台活动按出资比例向下取整的那份，加平台券）。只有线上下单会有；柜台单、行业单恒为 0。
- 哪个活动出的也有：`ent_usage` 里 `funder = PLATFORM` 的行。
- **没有补给商家**：付清时调的 `StandaloneSettlePort#generateForOrder` 直接报「能力未接通」；`SettleSourcePort` 能给出补贴金额，但没有人读。
- **商家现在能报名**：`POST /biz/platform-activity/{activityNo}/enrollment` 没有任何开关，Pocket 没页面但接口是通的。
- near-pay 的清算项按 `(source_type, source_no)` 防重，`source_type` 预留了调整类，还没实现。

**影响面**：付清、退款、取消事件各多一个消费者；平台活动报名；不改订单、售后、收款代码。

## §2 方案

![平台补贴从下单到结算单](diagrams/平台补贴-明细到结算单.svg)

### 2.1 已有规则，直接沿用

| 问题 | 规则 | 出处 |
|---|---|---|
| 金额什么时候定 | 下单时定死在子单上，付清时入账；完成与否只影响什么时候能结 | [资金链路](design/资金链路-数据库方案.md) ② 支付成功时把账算定、钱不动 |
| 怎么进结算单 | 作为一项随常规结算单，同一周期，不月末另补。PRD 的「不单独打款」只适用于钱先到平台的收款方式；钱直接进商家账户的，2026-12-23 用户定为全额另外打款 | PRD-营销-活动统一模型 §4.5.5、AC-16；§4 第 1 项 |
| 部分退怎么分 | 累计已退货款 ÷ 商品实付（实付 − 运费），按累计值向下取整，退完正好归零 | [TDD-订单状态机](TDD-订单状态机.md) AC24–AC27 |
| 整单退、付清后取消 | 全部冲回 | 同上 |
| 线下单 | 不能用平台出资的优惠，下单就拒（`PLATFORM_COUPON_OFFLINE_FORBIDDEN`） | [PRD-支付方式与预约预定](../requirements/PRD-支付方式与预约预定.md) §4 |
| 支付服务收什么 | 只收支付层的费用；补贴这类订单级的项由 ai-shop 算好，发给结算库记一条清算项 | near-pay `docs/database/v2/结算模型新旧对比-2026-12-03.md` 裁定 1(a) |

### 2.2 核对（唯一的写入路径）

`reconcile(门店订单号)` 做四步，付清、退款、取消事件和人工重算都走它：

1. 读这一单现在的样子：平台出资、商品实付、累计已退货款、是否已退完或取消、是否线下收款。没付清或平台没出钱就结束。
2. 锁住这一单已有的明细。
3. 没有「应补」就按活动各记一行；`discount_platform` 减去活动合计的差额是平台券，记一行 `COUPON`。
4. 每行「应补」算出现在该冲回多少，减去已冲回的，有差额才记一行负数。

事件只当触发，不取里面的金额，所以重复投递差额是 0，先收到退款也会先补出「应补」再冲。两个线程同时首次入账时，唯一键让后到的失败重试。

### 2.3 状态

| 状态 | 含义 |
|---|---|
| `PENDING` | 待送支付服务 |
| `SENT` | 支付服务已收下 |
| `HELD` | 线下收款，不随结算单。正常不会出现；出现说明下单时的拦截被绕过，要人处理 |

已送的行不改；之后的退款另记一行负数，进后面的结算单。这和支付服务处理「结过又退」的方式一样（退款是一条新的负数清算项）。

### 契约变更

**库表**：会员营销库 `n_member` 新增 `pmt_platform_subsidy`，迁移 `V20__platform_subsidy.sql`（V2–V12 已分给别的线）。

| 列 | 说明 |
|---|---|
| `entry_no` | 明细号，也是送支付服务的幂等键 |
| `entry_kind` | `ACCRUAL` 应补 / `REVERSAL` 冲回 |
| `store_order_no`、`pay_group_no`、`entity_no`、`store_no` | 哪一单、哪家店 |
| `source_type`、`source_no`、`title` | `ACTIVITY` + 活动号，或 `COUPON`（活动号为空串） |
| `seq_no` | 同一单同一来源的第几行，0 是应补。唯一键：租户 + 单号 + 来源 + 序号 |
| `refund_no` | 触发冲回的退款单号；人工核对补出的为空 |
| `subsidy_amount`、`currency` | 金额，冲回为负 |
| `occurred_at`、`status`、`sent_at` | 付清或冲回时间（UTC）、状态、送达时间 |

**端点**

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/biz/platform-subsidy/list` | `biz:finance` | 本商家的明细，按门店权限收窄 |
| GET | `/ops/promotion/platform-subsidy/list` | `marketing:campaign:read` | 可按商家、单号、活动、状态筛 |
| POST | `/ops/promotion/platform-subsidy/reconcile` | `marketing:campaign:update` | body `{storeOrderNo}`，核对并补齐，返回这一单的明细 |

**错误码**：`ENROLLMENT_NOT_OPEN(40036)`，三语文案。

**配置**

| 键 | 默认 | 说明 |
|---|---|---|
| `shop.promotion.platform-enrollment.enabled` | false | 商家能不能报名平台活动 |
| `shop.promotion.platform-subsidy-settlement.enabled` | false | 要不要把明细送给支付服务 |

**任务**：`platform-subsidy-dispatch`，每 10 分钟，默认停用，由任务系统按 HTTP 触发。清单 §9.4 原来写「不另起任务」，这里需要一个：明细在会员营销库、清算项在支付服务，两边不在一个事务里，要有人负责送和重试。

**端口**：`PlatformSubsidyOrderPort`（交易提供订单现状）、`PlatformSubsidySettlementPort`（送支付服务；现在的实现报「能力未接通」）。

### 模块设计

- `promotion/service/PlatformSubsidyService`：核对、查询、送账。
- `promotion/service/impl/PlatformSubsidyEventConsumer`：四种订单事件 → 核对。
- `promotion/job/PlatformSubsidyDispatchJob`：开关打开时，每轮送一批；同一单前一行没送成，后面的先不送，免得冲回先到。
- 实现放 `shop-core`，端点放 `shop-gateway`，端口放 `shop-base` 的 spi。

## §3 在哪里看

- 商家：结算那一组下的「平台补贴」，每单多少、哪个活动、有没有进结算单。Pocket 页面待做。
- 运营：营销下按商家、活动查；页面随功能-23。
- 结算单上的合计由支付服务给出。

## §4 要用户确认的事

| # | 问题 | 建议 | 理由 |
|---|---|---|---|
| 1 | 钱直接进商家账户的收款方式（台湾主要是这种），补贴怎么给 | **已定（用户 2026-12-23）：全额另外打款**，不抵平台费 | 平台费照常收，两笔钱分开，账好对 |
| 1a | 这笔打款走哪条渠道、多久打一次 | 每期结算单放行后打一次；渠道由财务定 | 仍随结算单列出、同一周期，与 PRD「不月末另补」一致 |
| 2 | 补贴收不收通道费、佣金 | 都不收 | 补贴没有经过通道；near-pay 的佣金按实收算。旧模型曾把补贴算进佣金基数，两边不一样，所以要定 |
| 3 | 平台券也一起补吗 | 一起补 | 同样是平台出的钱，也记在同一个金额里 |
| 4 | 什么时候能结 | 付清入账，过了结算延迟期再进单，与收款同一口径 | 不用另设一套「完成后才结」 |
| 5 | 线下单 | 维持不参与 | 已有规则 |

1、2、4 都不影响本仓库的代码：明细只记金额，怎么打款、收不收费、何时进单都在支付服务。第 3 项若定为不补，送账时跳过 `COUPON` 行即可。

## §5 测试

| AC | 测试 |
|---|---|
| AC1–AC5、AC7 | `PlatformSubsidyFlowTest`：付清、部分退、整单退、已送后退、重复事件、先退后付、线下单、送账 |
| AC3、AC7 | `PlatformSubsidyDispatchJobTest`：开关关闭不送、失败不标已送 |
| AC6、AC8 | `PlatformSubsidyFlowTest`：重算、商家只看自己的 |
| AC9 | `PlatformEnrollmentSwitchTest`；`PlatformActivityFlowTest`、`PlatformActivityReleaseTest` 打开开关后照旧 |

测试已写、已编译，**没有跑**（用户要求最后统一跑）。

## §6 对账二 · 怎么对

| 对什么 | 怎么对 | 对不上 |
|---|---|---|
| 订单 ↔ 明细 | 每单「应补」合计 = 子单 `discount_platform`；退完的单合计 = 0 | 对这一单调 `reconcile` |
| 明细 ↔ 支付服务 | 已送的明细号与清算项来源号一一对应，金额、币种相同 | 按明细号重送，支付服务防重 |
| 明细 ↔ 平台预算 | 按活动汇总应补，与活动已用预算比 | 差额应等于已付清后退款的部分，其余查占用台账 |

## §7 遗留

- 用了平台补贴的单，现在的售后策略只允许整单退（`BasicRefundPolicy` 拒绝部分退）。部分退的冲回已经写好，等售后放开就生效。归零售退款那条线。
- 报名开关只拦新报名。现场若已有待审或已通过的报名，仍会生效，开放前要先查一遍。
- 发版前先在会员营销库执行 `V20`（应用账号没有建表权限的环境由 root 执行）。没执行时，只有带平台补贴的单会处理失败并重试，其余单不受影响。
