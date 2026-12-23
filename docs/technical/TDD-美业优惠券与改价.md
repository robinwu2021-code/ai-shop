# TDD-美业优惠、券与改价

状态：用户已批准（2026-12-23），§2.9 第 0–3 步代码已写好，在分支 `claude/beauty-benefit-design-e466d5` 与 Pocket `claude/beauty-checkout-benefit`；没有合并、推送、换包，没有上真机
档位：1（加一个端点、送审加两个字段、零售端口加一个字段；不动库表）
关联：[美业-任务清单](美业-任务清单.md) 2.21、3.25 · [审查单-行业履约与定价五张表](审查单-交易库-行业履约与定价五张表-2026-12-23.md) · [TDD-行业结账用活动和券](TDD-行业结账用活动和券.md) · [TDD-试算与报价统一](TDD-试算与报价统一.md)（下称 G30）
创建：2026-12-23 · 核对基线：ai-shop `60f6029c1e`、Pocket main `237eefa9`、.81 现包 `7e271b7e8`

## 结论

1. **活动和券其实已经接好了一半。** 送审能带活动号和券号，Pocket B05 也能选，两边代码都在主线上。缺三样：收款前先看应收、改价、按门店开关。
2. **算价全部由零售做。** 美业只传「选了什么」，走已有的门店订单端口。
3. **不需要补那五张表。** 它们属于另一条结账路（行业试算单），那条路没有门店启用，而且不算活动和券。逐表理由见审查单。
4. **有一个比本方案更急的缺陷。** 美业每次送审都会先读一张正式主库里没有的表，照代码看 .81 上送审会报错。见 §1.3，建议先单独修。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 结账能选活动、选券 | 已有：送审 `source.benefit`、Pocket `SettleBenefitCard` |
| AC2 | 收款前看到每项减多少、应收多少 | 新端点 `POST /biz/x/beauty/service-submission/quote` → `IndustryStoreOrderPort.quote` |
| AC3 | 顾客确认的应收变了就不建单 | 送审带 `expectedTotalMinor`，沿用零售的 `PRICE_CHANGED` |
| AC4 | 有权限的店员能改价，必须写原因，事后查得到 | 送审带 `manual`；权限 `biz:order:reprice`；`BeautyAudit` 加一个动作 |
| AC5 | 美业不另算优惠 | 改价的金额换算也在零售；插件只有一处把选择交给零售 |
| AC6 | 名额用完、券失效、加项减项后重算 | §2.4，都落到「被拒 → 重新试算」 |
| AC7 | 退款时券和名额怎么还 | 沿用零售，不加代码 |
| AC8 | 按门店开关，没开的门店不变 | `ind_store_policy.capabilities` 加能力码，§2.6 |

**孤立项**：§1.3 的缺陷不属于 2.21，但不修它，2.21 上线也用不了。

## §1 现状与影响面

### 1.1 美业有两条结账路

| | 路 A：门店订单 | 路 B：行业试算单 |
|---|---|---|
| 端口 | `IndustryStoreOrderPort` | `PricingCheckoutPort`、`IndustryOrderPort`、`IndustryFulfillmentPort` |
| 谁在用 | 设计上所有门店 | 没有门店启用 |
| 活动、券 | 支持 | 拒绝，回 `CHECKOUT_UNSUPPORTED_SELECTION` |
| 随单买的商品 | 支持 | 拒绝 |
| 改价 | 端口收减额，美业固定传 0 | 有提议与审批 |
| 要不要新表 | 不要 | 要，远不止 3.25 那五张 |

**选路 A。** 路 B 先冻结，不删也不启用，等 G30 第 6 步把它并进同一个算价入口。

### 1.2 路 A 逐段对照

| 环节 | 状态 | 位置 |
|---|---|---|
| 零售按「活动 → 券 → 整单优惠」算价、核对应收、占用、建单 | 已有 | `shop-core/…/IndustryBenefitOrderServiceImpl`、`StoreOrderBenefitPricing` |
| 零售只读试算 | 已有，没有人调 | `IndustryStoreOrderPort.quote` |
| 付清确认、取消放回、整单退完退券 | 已有 | `StoreOrderSettlementServiceImpl`、`StoreOrderServiceImpl.cancel`、`StoreOrderBenefitReturnConsumer` |
| 送审带活动、券，冻结进 `frozen_command` | 已有 | `SubmitServicesReq.BenefitChoice`、`StoreSaleCheckout#createCommand` |
| 送审核对应收 | **没接** | `createCommand` 传 `null` |
| 改价 | **没接** | `createCommand` 的 `discountMinor` 固定 0；端口把名字写死为「整单优惠」，带不了原因 |
| 结账前试算的端点 | **没有** | — |
| Pocket 选会员、券、活动 | 已有 | `core/ui/SettleBenefit.kt`、`app/…/SettleBenefits.kt`、`ServiceOrderScreens.kt` 的 B05 |
| 会员名下的券 | 已有 | `GET /biz/member/coupon/list` |
| Pocket 显示应收 | **没接** | 选了优惠只显示「優惠前金額」，建完单才知道减了多少 |
| Pocket 自己算的「金卡 95 折」 | **要删** | `BeautyRules.settle`；后端没有这个折扣，显示会比实收少 |

这几处的功能测试写了但按安排还没统一跑，真机也没走过。

### 1.3 先要修的缺陷：送审读一张不存在的表

- 每次送审都先问「这家店启用试算没有」：`ServiceSubmissionServiceImpl#terms` → `PricedCheckout#enabled` → `PricingRuntimeConfigServiceImpl#active`，查 `ord_store_pricing_config`。
- 这个查询走**主库 `n_base`**，不是交易库，中间没有兜底。
- [非餐饮-交接清单](非餐饮-交接清单-2026-12-23.md) 按现场结构列过，`n_base` 没有这张表；换包脚本也没有加。
- 换包前的比对只看「新包比旧包多缺什么」。这个查询类旧包里就有，只是美业没调用，所以比对会漏掉它。

推断：.81 上美业**一送审就报错**，与带不带优惠无关。**这是读代码和已有记录得出的，没有连现场验证。**

建议的修法：把 `ord_store_pricing_config` 加进 `AbsentTables` 名单，没建时读作空表，也就是「没启用」。这个名单正好装在主库上，只改一处。不要为此建表：3.25 说的是建在交易库，建了代码也读不到。

### 1.4 影响面

- 会改到：`shop-base` 与 `shop-core` 的门店订单端口；美业 api、core、web；Pocket B05。
- 不受影响：餐饮（端口新字段可空）、零售柜台、美业 H5 预约线上付、售后。

## §2 方案

### 2.1 流程

![美业结账：活动、券与改价](diagrams/beauty-checkout-benefit.svg)

1. 店员在 B05 选活动、券；有权限的可以改价并写原因。每次变动都重新试算。
2. 试算只读：不建单、不占名额、不占券、不推进工单版本。
3. 顾客看过应收后，店员按「結帳並收款」。送审带上同一份选择和看到的应收。
4. 零售重算一遍。一样，就在同一个事务里占用优惠并建单；不一样，回 `PRICE_CHANGED`，不建单，任务仍未结，页面重新试算。
5. 之后收款、付清、开工、退款都走现有的路。

「顾客确认」是店员给顾客看屏幕后点结账，不做顾客端确认。

### 2.2 谁做什么

| 事 | 归谁 |
|---|---|
| 活动规则、名额、预算、券的状态 | 会员营销（`n_member`） |
| 叠加顺序、减额、取整、摊到行、应收、占用时机 | 零售 |
| 收款、退款 | 零售 |
| 选了哪些任务、带哪些商品、选择的冻结与重放、门店开关 | 美业 |
| 改价权限检查与操作纪录 | 美业用平台现成的权限端口和审计口子 |

叠加顺序沿用零售现行：单品活动（一行至多一个）→ 整单活动（至多一个，只算没被单品活动减过的行）→ 券（一张）→ 改价。改价排最后。台币减额取到元。

### 2.3 契约变更

**端点**（新增一个）

`POST /biz/x/beauty/service-submission/quote`。用 POST 是因为要带一组任务和选择；它不写库，也不要求幂等键。权限与送审相同；带了改价还要改价权限。

请求体与送审相同：`workOrderNo`、`expectedRevision`、`expectedScopeRevision`、`tasks`、`source`（含 `counterCustomer`、`benefit`、`manual`）。

返回：

| 字段 | 说明 |
|---|---|
| `currency` | 币种 |
| `goodsMinor` | 优惠前合计，服务加商品 |
| `discounts[]` | `kind`（`ACTIVITY` / `COUPON` / `MANUAL`）、`refNo`、`name`、`amountMinor` |
| `totalMinor` | 应收，送审时原样带回 |
| `benefitEnabled` | 门店开没开这个能力，页面据此显示优惠与改价 |

**送审** `POST /biz/x/beauty/service-submission/create` 的 `source` 加两个可空字段 `expectedTotalMinor` 和 `manual`：

| 字段 | 说明 |
|---|---|
| `expectedTotalMinor` | 试算给的应收。带活动、券或改价时必填 |
| `manual.kind` | `AMOUNT` 减固定金额，`PERCENT` 按实付比例 |
| `manual.amountMinor` / `manual.payableRateBp` | 二选一；比例用万分比，九折是 9000 |
| `manual.reason` | 必填，1–64 字 |

`manual` 的写法与零售柜台报价相同。两个字段为空时不写进请求摘要和 `frozen_command`，旧请求的重放不受影响。

接口字段沿用零售端口的 `…Minor`；以 `_amount` 结尾的规则管的是库表列，本方案不加列。

**端口** `IndustryStoreOrderPort.Benefit` 末尾加可空 `manual`（同上四项）。放在 `Benefit` 里而不是 `CreateCommand` 里：两处入口（试算、建单）本来就都带它，端口实现不用改。比例换算复用柜台报价的同一段算法。与 `discountMinor` 同时给就拒绝。`Benefit.expectedTotalMinor` 已有，直接用。只改价、没选活动和券时，传 `activityMode=NONE`，这样也会核对应收。餐饮继续用 `discountMinor`，不变。

**错误码**（全部沿用，不新增）

| 错误码 | 什么时候 | 页面怎么办 |
|---|---|---|
| `PRICE_CHANGED` | 应收或门店价变了 | 换幂等键，重新试算，请顾客再确认 |
| `ACTIVITY_CHOICE_UNAVAILABLE` | 点名的活动用不上或名额没了 | 去掉这个活动，重新试算 |
| `COUPON_NOT_APPLICABLE` | 券失效、已用、被别的单占着 | 去掉券，重新试算 |
| `STORE_ORDER_TOTAL_INVALID` | 减得比应收还多，或减到 0 | 改小 |
| `BIZ_ROLE_FORBIDDEN` | 没有改价权限 | 不显示改价入口 |
| `CHECKOUT_UNSUPPORTED_SELECTION` | 门店没开这个开关 | 不显示优惠与改价 |
| `CONFLICT` | 工单改过 | 重读工单 |

**账单** `GET /biz/x/beauty/work-order/bill` 的来源加可空 `discountMinor`，B03 用它显示优惠。

**库表、迁移、权限码、配置项**：无。**词条**：无，动作的中文名写在 `BeautyAudit` 里。

### 2.4 各种变化怎么处理

| 情况 | 处理 |
|---|---|
| 试算放久了 | 试算不落库，没有编号也没有有效期。靠送审时核对应收把关：金额没变就继续，变了就拒绝 |
| 试算后活动名额或预算用完 | 自动带出的：重算后应收变了，回 `PRICE_CHANGED`。点名的：回 `ACTIVITY_CHOICE_UNAVAILABLE` |
| 券失效，或被另一张单占着 | 回 `COUPON_NOT_APPLICABLE`。不悄悄去掉券照收 |
| 没付，要加项、减项、改商品件数 | 沿用现有流程：先取消未付的门店订单，名额和券放回；改完重新试算、重新送审 |
| 没付，要换活动、换券、改价 | 同上，先取消那张未付的单。Pocket 现在只提示「優惠沒有用上」，要补一个「取消後重新結帳」 |
| 取消的单占着活动最后一份 | 名额退回，但活动已经结束，不会恢复（用户 12-23 已确认）。重新试算就没有这个活动 |
| 已付清后加项 | 新项另送审一张单，单独算优惠。已付的单不重算；同一张券不能再用 |
| 送审超时、结果不明 | 用同一个幂等键再送。选择已冻结，不会重算成另一个价，也不会占两次 |
| 只退一项 | 按这一行实付退；券和名额不退 |
| 整单退完 | 券和名额按零售现行规则退回，已结束的活动不恢复 |
| 做了一部分再退 | 建议金额按行实付乘没做的比例，走现有售后，不改 |
| 减到 0 元 | 试算和送审都拒绝。门店订单没有 0 元结清的入口，建出来付不清也开不了工。**现有的券也能减到 0，同一处一起挡住** |

散客可以用活动和改价，不能用券；选券前先认会员。

美业送审时按门店价核对行价，改价只作用在整单上，不改单个项目的价。

### 2.5 改价的权限、原因与审计

- **权限**：沿用 `biz:order:reprice`（「收銀時改成交價」），按当前门店判。试算和送审各判一次；重放不重判，以冻结的为准。
- **原因**：必填。作为这笔优惠的名字写进门店订单和报价记录。
- **审计**：`BeautyAudit` 加 `BEAUTY_CHECKOUT_REPRICE`，高危。在受理送审的事务里记，带原因、改价方式、顾客确认的应收、服务单号。它表示「送审时改了价」；零售拒绝建单时这条仍在，成没成看送审状态。试算不记。
- **不做审批和额度**：与零售柜台现在一致。G30 Q8 要给柜台加限额与审批，等它定下来，在零售一处加，美业跟着有。路 B 的审批表不启用。

### 2.6 门店开关

- 放在行业库已有的 `ind_store_policy.capabilities`（门店能力码集合，餐饮已在用），能力码 `CHECKOUT_BENEFIT`。美业实体补上这个字段，**不加列**。
- 没开时：带活动、券或改价回 `CHECKOUT_UNSUPPORTED_SELECTION`；不带的照旧。`GET /biz/x/beauty/store-policy` 多返回 `capabilities`，Pocket 据此不显示入口。
- 没开的门店行为不变，指按门店价结账不变。例外是现在代码允许任何门店带券送审，上线后没开的会被拒；Pocket 还没发版，没有人在用。
- 谁来开：`POST /biz/x/beauty/store-policy/publish` 的 `policy` 加可空 `capabilities`，不带表示不改。沿用这个端点现有的权限。
- 库表第二批正在另一个会话改美业库。本方案不加列，不占迁移号。

### 2.7 Pocket

| 页面 | 改什么 |
|---|---|
| B05 | 选择变动后调试算，显示优惠前合计、每项减额、应收；「結帳並收款」带上应收。选了优惠或改价时，试算没回来或失败就不能结账；什么都没选的不受影响，照旧由送审核对门店价 |
| B05 | 有改价权限的显示「改價」：减金额或打折、必填原因 |
| B05 | 门店订单已建好但没付时，提供「取消後重新結帳」 |
| B05、B03 | 删掉本机算的「金卡 95 折」，B03 用后端返回的优惠 |
| 门店设置 | 加开关，店长能开 |

与会员营销清单的分工：

| 谁 | 做什么 |
|---|---|
| 会员营销 功能-09、批次 P3 | 共用的选择抽屉 `SettleBenefit*`、餐饮 F21 的试算显示、错误说明文字。美业要改抽屉时先和它对 |
| 会员营销 功能-19 | 美业用储值付款。储值是付款，不是优惠，本方案不碰 |
| 美业 2.21 | 上表五项，只动 `feature/beauty` |

### 2.8 不做

- 0 元免单、单个项目改价、改价审批与额度。
- 美业 H5 预约线上付用券：等 H5 页面（1.21）。
- 会员价、等级折扣：零售 T2.2，做好后自动进试算。
- 定金、储值、疗程卡抵扣。
- 启用或删除路 B。

### 2.9 分步

| 步 | 做什么 | 验证什么 | 谁 |
|---|---|---|---|
| 0 | 修 §1.3 的缺陷，单独合入、单独换包 | 库里没有那张表时能送审；在 .81 送审一笔不带优惠的 | 宿主 |
| 1 | 零售端口加 `manual`，抽出柜台的比例换算；0 元拒绝 | 柜台与端口同一输入同一结果；餐饮旧调用不变 | 零售 |
| 2 | 美业试算端点、送审两个字段、权限、审计、开关 | 试算与建单金额一致；应收变了不建单；没开关的照旧；同键重放一张单 | 插件 |
| 3 | Pocket B05 与开关 | 单元测试；B05 不再有本机折扣 | Pocket |
| 4 | 合并后统一跑完整测试，再换包 | 一家测试店打开开关：活动、券、改价各结一单，再取消一单、只退一项、整单退一单 | 现场 |

第 1、2 步可以同一个包上。后端先上，Pocket 后发：旧 Pocket 带优惠送审会因为没有 `expectedTotalMinor` 被拒，但开关没开之前本来就用不了；开开关前先确认店里都已升级。

出问题时关掉门店开关即可，已建的单照常收款和退款。

## §5 对账三 · 实现 → 需求（测试）

开发期只跑基本单元测试；标「集成」的等全部做完再统一跑。

| AC | 场景 | 测试 | 结果 |
|---|---|---|---|
| AC1 | 带活动、券送审 | `StoreSaleBenefitIT`、`SubmitServicesBenefitTest` | 通过 |
| AC2 | 试算逐项减额；不写库；与建单的行和选择是同一份 | `StoreSaleBenefitIT.quoteAsksRetailAndWritesNothing` | 通过 |
| AC3 | 带优惠没带应收被拒；被拒后能换键再送 | `StoreSaleBenefitIT` | 通过。应收变了由零售拒绝，用例在 `IndustryBenefitOrderServiceTest` |
| AC4 | 没权限、没原因、比例越界都拒；审计一条 | `CheckoutBenefitsTest`、`StoreSaleBenefitIT`、`IndustryBenefitOrderServiceTest` | 通过。重放后审计仍是一条，没有单独断言 |
| AC5 | 端口与柜台用同一段换算 | `IndustryBenefitOrderServiceTest`、`CounterQuoteServiceTest` | 通过。没有另加架构测试 |
| AC6 | 最后一份名额被抢、券被占、加项后重算 | `IndustryBenefitOrderScenarioTest` | **没跑**，等统一完整测试 |
| AC7 | 只退一项不退券，整单退完退券 | 同上 | **没跑** |
| AC8 | 没开关时带优惠被拒、不带照旧；旧请求 JSON 不变；能力不带就不改 | `CheckoutBenefitsTest`、`SubmitServicesBenefitTest`、`BeautyPolicyPublicationIT` | 通过 |
| — | 减到 0 元被拒，券和改价各一例；没用优惠的 0 元单照旧 | `IndustryBenefitOrderServiceTest` | 通过 |
| — | 没有定价配置表时送审按门店价走（第 0 步） | `AbsentTablesTest` | 通过 |
| — | Pocket：试算、改价、取消重结、开关、本机不再打折 | `BeautyControllersTest`、`RemoteBeautyTest`、`BeautyRulesTest` | 通过 |

标 IT 的用例连的是本机 MySQL 临时库，用完即删。

## §7 要用户定的

| # | 问题 | 建议 |
|---|---|---|
| 1 | .81 送审读不存在的表，要不要先单独修、单独换包 | **要，排在最前**。换包另行批准 |
| 2 | 优惠、券、改价走门店订单这条路，行业试算单冻结不启用 | 同意。3.25 从 2.21 的前置里去掉 |
| 3 | 五张表都不在交易库补建 | 同意。逐表理由见审查单 |
| 4 | 改价只要有 `biz:order:reprice` 权限加原因，不设额度、不审批 | 同意，与零售柜台现在一致；以后随 G30 Q8 一起加 |
| 5 | 减到 0 元先不允许 | 同意。要做免单得先让零售支持 0 元结清 |
| 6 | 开关由店长在 Pocket 开，默认关 | 同意 |
