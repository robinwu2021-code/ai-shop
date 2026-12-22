# 对接说明：near-pay 结算单加「平台补贴」一项

状态：待 near-pay 实施 · 2026-12-22 · 对方仓库 `near-pay`（本次只读，没有改动）

ai-shop 一侧的设计与规则见 [TDD-平台补贴随结算单补给商家](TDD-平台补贴随结算单补给商家.md)。本文只写 near-pay 要加什么，可以直接照做。
依据 near-pay `docs/database/v2/结算模型新旧对比-2026-12-03.md` 裁定 1(a)：订单级的项由 ai-shop 算好发过来，结算库记一条清算项。
类名、表名按本机 near-pay 的 v2 分支写，本地比远端落后 9 个提交，开工前先核一遍。

## 1 要达到什么

顾客付 80，平台补 20，商家应得 100（再减支付费用）。现在结算单里只有 80。加上之后：

- ai-shop 每发来一条补贴明细，结算库记一条清算项，与收款、退款一起进结算单；
- 退款冲回是另一条负数，进当前或后面的结算单，不改已经锁定的单；
- 同一条重复发，只记一次。

## 2 接口

`POST /internal/pay/v2/platform-subsidies/submit`，服务间调用，鉴权与现有 `/internal/pay/v2/*` 相同（`InternalGuard`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `tenantNo` | string(32) | 是 | 租户 |
| `entryNo` | string(64) | 是 | 明细号，**幂等键** |
| `payGroupNo` | string(64) | 是 | 合并支付单号，就是收款时登记的业务单号；按它找原收款 |
| `storeOrderNo` | string(64) | 是 | 门店订单号。一次支付可能含几家店，对账用它 |
| `entityNo`、`storeNo` | string(32) | 是 / 否 | 商家主体号、门店号；换成平台商户号走现有映射 |
| `amount` | long | 是 | 最小货币单位，不为 0。补贴为正，冲回为负 |
| `currency` | char(3) | 是 | 必须与原收款一致 |
| `occurredAt` | datetime(3)，UTC | 是 | 付清或冲回的时间，账期按它归 |
| `sourceType` | string(16) | 是 | `ACTIVITY` 平台活动 / `COUPON` 平台券 |
| `sourceNo`、`title` | string | 否 | 活动号、活动名，结算单明细里显示 |
| `refundNo` | string(64) | 否 | 冲回时对应的退款单号 |

| 返回 | 什么时候 | ai-shop 怎么做 |
|---|---|---|
| 成功，带清算项号 | 新记了，或同一明细号、内容一致，之前已记过 | 标已送 |
| 冲突 | 同一明细号但金额、币种、单号或商家不同 | 不标已送，报警，人工查 |
| 原收款还没入账 | 按 `payGroupNo` 找不到收款清算项 | 下一轮重试 |
| 参数不对 | 金额为 0、币种与原收款不一致 | 不标已送，报警 |

返回成功必须表示已经落库。ai-shop 收不到成功就会再发，所以不能「先回成功再慢慢处理」。

## 3 落库

`stl_clearing_item` 不加列，`source_type` 新增一个取值：

| 列 | 取值 |
|---|---|
| `source_type` | `PLATFORM_SUBSIDY`（列注释补上；不用 `FEE_ADJUST`，否则对账时和别的调整分不开） |
| `source_no` | `entryNo`，现有唯一键 `(source_type, source_no)` 直接防重 |
| `merchant_no`、`store_no`、`account_no`、`funds_path` | 取自原收款的清算项（按 `payGroupNo` 找到支付单） |
| `gross_minor`、`net_minor` | 都等于 `amount`（可为负） |
| `fee_minor`、`commission_minor` | 0：补贴没经过通道，也不收佣金（待用户确认，见 §7） |
| `out_trade_no`、`channel_trade_no` | 空，不参加渠道对账 |
| `occurred_at` / `settleable_at` | `occurredAt` / `occurredAt` + 现有的结算延迟 |

`storeOrderNo`、`sourceType`、`sourceNo`、`title`、`refundNo` 现有表放不下。加一张 `stl_platform_subsidy`，
`entry_no` 唯一，存接口原样字段和清算项号，与清算项同一个事务写入；判断重复内容是否一致也用它。

## 4 记账

科目表未定稿（DEC09），下面按现有示意科目，新增一个「平台营销费用」（费用类，借方）。

| 场景 | 借 | 贷 |
|---|---|---|
| 补贴 | 平台营销费用 | 应付商户 `MERCHANT_PAYABLE` |
| 冲回 | 应付商户 | 平台营销费用 |

凭证来源键同样用 `PLATFORM_SUBSIDY` + `entryNo`。

## 5 结算单

`BillTotals` 加 `subsidyMinor`，等于单内补贴清算项的合计。`grossMinor` 只算收款与退款，不含补贴，否则和渠道账单对不上；`netMinor` 含补贴。

| 资金路径 | 怎么补 |
|---|---|
| `AGGREGATED`（钱先到平台） | 净额直接含补贴，随出款打给商家，不用另做 |
| `DIRECT`（钱直接进商家账户） | 补贴全额由平台另外打给商家，**不抵平台费**（用户 2026-12-23 定） |

`DIRECT` 要做的：

- 平台费应收照旧，`SettlementService#lock` 的判断不改。
- 结算单上分开列两笔：「商家应付平台费」和「平台应付补贴」，不相减。
- 单放行后，按 `subsidyMinor` 给商家出一笔打款，记 借 应付商户 / 贷 平台银行存款。一张单只打一次，用结算单号防重。
- `release` 现在把单内清算项直接标 `SETTLED`。补贴项要改成打款成功后再标；没打成时单上显示「补贴待打款」，不能显示已结清。
- 打款走哪条渠道还没定（§7）。定之前允许人工登记打款结果，带凭证号。

**已经结过又退**：冲回的清算项没有入过单，下一次出单自然带上，结果可能是整张单为负。`AGGREGATED` 为负时不出款，结转到下一期；`DIRECT` 的补贴合计为负时不打款，负数结转到下一期补贴里扣，也不加进平台费应收。已锁定的单不改。

## 6 对账

提供 `GET /internal/pay/v2/platform-subsidies/list?tenantNo=&from=&to=&page=&size=`，按 `occurredAt` 返回：明细号、门店订单号、金额、币种、清算项号、清算项状态、结算单号。

| 核对 | 判据 |
|---|---|
| 条数与金额 | ai-shop 标「已送」的明细，与这里按明细号一一对应，金额和币种相同 |
| 两边都有、状态 | 有结算单号的，结算单里能找到同一条 |
| 合计 | 每张结算单的 `subsidyMinor` = 单内补贴清算项之和 |

## 7 等用户确认

1. `DIRECT` 路径的补贴打款走哪条渠道、多久一次。全额另外打款已定；建议每期结算单放行后打一次，渠道由财务定。
2. 补贴收不收佣金。建议不收。定为要收时，由 ai-shop 在接口里另给佣金金额，near-pay 不自己算。

## 8 验收

| # | 场景 | 期望 |
|---|---|---|
| 1 | 收款 80、补贴 20，平台费 2，`AGGREGATED` | 结算单毛额 80、补贴 20、净额 98 |
| 2 | 同上，`DIRECT` | 平台费应收 2，另外打款 20，两笔不相抵；打款成功前补贴项不标已结清 |
| 3 | 同一条发两次 | 一条清算项、一张凭证，两次都回成功且清算项号相同 |
| 4 | 同一明细号改了金额再发 | 冲突，库里不变 |
| 5 | 未出单时退一半：补贴 20，再发 −10 | 同一张单里补贴合计 10 |
| 6 | 单已锁定后整单退，发 −20 | 原单不变；下一张单补贴 −20，合计为负则不打款、结转下一期 |
| 6a | `DIRECT` 同一张单重复放行或重复触发打款 | 只打一次 |
| 7 | 补贴比收款事件先到 | 回「原收款还没入账」；收款入账后重发成功 |
| 8 | 一次支付含两家店，各一条补贴 | 各进各的商家，不串 |
| 9 | 币种与原收款不同 | 拒绝，不落库 |
| 10 | 渠道对账 | 补贴清算项不产生差异 |

## 9 两边怎么切

1. near-pay 上线接口，用测试商户跑完验收。
2. ai-shop 把 `StandalonePlatformSubsidyPort` 换成远程调用并发版。
3. 打开 `SHOP_PLATFORM_SUBSIDY_SETTLEMENT_ENABLED`，再启用任务 `platform-subsidy-dispatch`。之前攒下的待送明细会按先后补送。
4. 对过一期账，再打开 `SHOP_PLATFORM_ENROLLMENT_ENABLED`，平台活动开放报名。
