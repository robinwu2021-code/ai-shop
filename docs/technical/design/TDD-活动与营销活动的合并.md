# TDD · 活动与营销活动：两套并存怎么收

> 状态：**已确认（第②步）** · 2026-09-18 起草 · 2026-12-03 用户确认按本方案让老模型退场，先做第②步（见 §八）
> 起因：店主「活动和营销活动有重叠吧，重新梳理这部分的逻辑」
> 相关：[TDD-活动的逻辑重排](./TDD-活动的逻辑重排.md)、[TDD-团购从商品挪进活动](./TDD-团购从商品挪进活动.md)、
> `promotion` 包的 `package-info`

---

## 一、一句话

**不是「有重叠」，是同一件事有两份实现，而且两份同时在算价。**

老的叫「营销活动」（`mkt_campaign`），新的叫「活动」（`pmt_activity`）。
四种玩法**一一对应**，工作台上各有一个入口，商家两边都能建。

---

## 二、对应关系（读代码逐条对的）

| 玩法 | 老：`mkt_campaign.type` | 新：`pmt_activity` |
|---|---|---|
| 满减 | `FULL_CUT` | `AMOUNT × CUT` |
| 限时特价 | `FLASH` | `GOODS × PRICE` |
| 买赠 | `BUY_GIFT` | `QTY × GIFT` |
| 发券 | `COUPON` | `NONE × COUPON` |
| 团购 | —（老模型没有） | **`GROUP × PRICE`**（2026-09-18 新加） |

新模型比老的多一层**排期与受众**（长期/周期、非会员/沉睡/熟客），
老模型只有起止时间。**能力是新模型的超集**，没有一样老的做得到而新的做不到。

---

## 三、两套同时在算价，取更优

`CampaignPortRouter.autoDiscount`：**两边都算，逐商家取更优的那一边**（不是相加）。

后果说清楚：同一个店在两边各建一个满减，顾客只享其中一个，
**而商家在两个页面上看到的都是「进行中」**。他以为叠加，实际没有；
他想停掉其中一个，得知道去哪一页停。

限时特价那一条更隐蔽：老模型走 `CampaignPortImpl.flashPrices`，
新模型走 `ActivityPricingServiceImpl.flashPrices`，**两者都改商品展示价**，
同样是逐条取最低。

---

## 四、线上实况（2026-09-18 查得）

| 表 | 行数 |
|---|---:|
| `mkt_campaign` | **0** |
| `mkt_coupon` | **0** |
| `pmt_activity` | **1**（我昨天在真机上建的团购） |
| `pmt_coupon` | **0** |

**老模型一行都没有。** `package-info` 里写的「并存期按数据分流、P9 老表退场」
那套机制，今天保护的是一个空表。

---

## 五、方案：老模型现在就退场，不等 P9

### 5.1 为什么现在做比 P9 更便宜

`package-info` 当初的谨慎是对的 —— 它假设**存量券与存量活动同时在跑**，
切错一刀会让一整类券静默失效。**但那个假设今天不成立**：两张表都是 0。

拖到 P9 的代价反而在涨：
- 商家每天看到两个功能一样的入口（「活动」与「营销」），要猜去哪个;
- 每加一种玩法要问「加在哪一套」——团购这轮就问过一次；
- `CampaignPortRouter` 那段「逐商家取更优」的代码**没有任何测试覆盖真实分叉**
  （两边都空，永远走 `b.total()==0 → return a`）。

### 5.2 分四步，每步能单独上线

| 步 | 内容 | 能不能回滚 |
|---|---|---|
| ① | 工作台去掉「营销」入口；`marketing` 页保留但只留**券**与**活动**两个入口 | 改一行 |
| ② | `CampaignPortRouter` 只转发新模型，老的那一支下线（**代码留着**，加一句注释说明何时删） | 改一处 |
| ③ | `/biz/campaign` 三个端点下线（保留路径返回「已迁移」而不是 404） | 端点层 |
| ④ | 删 `marketing/campaign` 整个包与 `mkt_campaign` 表 | 迁移，不可逆 |

**①②③ 做完观察一个发布周期再做 ④。** 表是空的，但端点可能有老版本客户端在调。

### 5.3 「营销」这个名字怎么办

工作台现在三个入口：**活动 / 营销 / 团购**。合并之后：

| 入口 | 指向 | 说明 |
|---|---|---|
| **活动** | `pmt_activity` 列表 | 满减 / 特价 / 团购 / 买赠 |
| **优惠券** | `pmt_coupon` 列表 | 券是「作用在人上」，与活动作用在单上不同 |
| ~~营销~~ | 删 | 它今天只是一个装着另外两个入口的中转页 |
| **团购** | 商家团（开团、看团） | 它不是活动的重复 —— 活动定规则，这一页开的是**团**这个实体 |

**团购那个入口要留**：它与活动不重叠。活动里建的是「几人成团、成团价」，
商家团页开的是「这一团」，两者是规则与实例的关系。

---

## 六、待确认

1. **券要不要也升一级。** 今天在 营销 → 优惠券 第三层，营销页删掉之后它得有地方去。
   我倾向**提到工作台一级**，与活动并列。
2. **老端点 `/biz/campaign` 返回什么。** 直接 404 会让老版本客户端白屏；
   返回空列表会让商家以为活动被删了。我倾向**返回一个明确的错误码**，
   端上认得出来并提示「请更新到最新版」。
3. **④ 什么时候做。** 我建议 ①②③ 上线后观察一个发布周期；
   要更快也可以，但那时 `mkt_*` 就真的回不去了。

---

## 七、闸门

- `CampaignPortRouter` 只走新模型之后，**下单算价的金额与改之前逐分一致**
  （线上两表皆空，所以这条用测试数据验：老模型建一条、新模型建一条，
  改之前取更优、改之后只认新的 —— 消融要能看出差别）
- 工作台入口数：从三个变两个 + 团购，**不许有任何一页失去入口**
  （`store-categories` 那次「合并入口只合了名字，规格页从此没有门」的教训）
- `/biz/campaign` 下线后，端上没有任何一处还在调它（`check-ops-orphan` 同款扫描）

---

## 八、第②步实施（2026-12-03，用户确认）

**触发**：81（新库 n_base）建商品失败。保存后回读详情要算特价，`CampaignPortRouter.priceOffers` 先调老模型
`CampaignPortImpl.flashPrices`，读 `mkt_campaign`，新库按设计不建这张表（《TDD-会员营销库收敛》P6-C：
`mkt_campaign` → `pmt_activity`），整笔保存回滚。原库 `ai_shop_ume.mkt_campaign` 12-03 复查仍为 0 行。

**与 09-18 稿的差别**：09-18 之后，柜台（POS）优惠整条链路建在老模型上（柜台候选、柜台特价/买赠拒绝、
柜台提交、`mkt_counter_campaign_fence` 栅栏），新模型不支持柜台活动。**用户决定（12-03）：柜台一起切到新模型**，
柜台暂时没有活动，与今天零数据的效果相同；柜台活动迁到 `pmt_activity` 另写 TDD。

### §2 模块设计

| 文件 | 改动 |
|---|---|
| `shop-gateway/.../portal/port/CampaignPortRouter.java` | 去掉对 `CampaignPortImpl` 的依赖，所有方法只转发 `ActivityPricingService`；柜台求值改为「无活动」：用 `CounterCampaignContract` 规范化门店组与选择、生成封存（选中规则为空），显式选择任何活动都回 `ACTIVITY_CHOICE_UNAVAILABLE`；柜台复核、柜台提交只接受零优惠 |
| `shop-core/.../marketing/**` | **不动**（第④步再删）。`CampaignPortImpl` 仍是一个 `CampaignPort` Bean，但路由是 `@Primary`，业务注入拿到的都是路由 |
| 测试 | 老模型建活动后断言算价/柜台命中的用例，改为断言「老模型的活动不再生效」，或删除只测老算价的用例；新增路由不读老表的回归 |

不改端点、库表、权限码、i18n（第③步才动 `/biz/campaign`）。

### §5 验收

| AC | 测试 |
|---|---|
| 商品保存/详情不读 `mkt_campaign` | 路由不再持有老模型（编译期保证）+ 81 复测 `POST /biz/goods/save` |
| 老模型建一条、新模型建一条，算价只认新的 | 见 §六 实施记录 |
| 柜台单无活动时照常下单、复核封存一致 | 柜台相关场景测试 |

### §6 实施记录

**改动文件**：`CampaignPortRouter`（只依赖 `ActivityPricingService` 与 JSON，柜台无活动）；测试 `CampaignRouterLegacyRetiredTest`（新增 4 条：柜台空封存可复核可提交、柜台显式选择不可用、柜台带优惠提交被拒、普通单选中非新模型活动被拒）、
`BookingCampaignScopeTest`（构造改为新签名，目录价只来自新模型）、`RetailItemBenefitFlowTest.aLegacyFlashNoLongerCompetesWithTheNewActivity`（§七闸门：老 600、新 700 → 成交 700、记新活动号、扣新活动额度）、
`CampaignDiscountFlowTest`（删 14 条老模型算价用例，换成一条「老表进行中的满减/买赠/特价不再改价、不出赠品行」；建券类活动的 4 条保留，属第③步）。

**验证（MySQL，12-03）**：`CampaignRouterLegacyRetiredTest` 4、`CampaignDiscountFlowTest` 5、`BookingCampaignScopeTest` 3、`RetailItemBenefitFlowTest` 9、`ActivityCutTriggerFlowTest` 7、`ComboActivityFlowTest` 3 全过；
同批跑过的 `ArchitectureTest`、`StoreCampaignFlowTest`、`CampaignGoodsOwnershipTest`、`OrderLineIntegrityFlowTest`、`OrderCreateStockFallbackFlowTest`、`RefundBenefitsAndHistoryFlowTest`、`M9bBizGoodsFlowTest`、`UnifiedActivity*Test` 无失败。
`ManualCounter{Discount,Identity,Privacy,Purchase}IT` 失败为环境前置（断言代码来源路径含 `/beauty-data/ai-shop-codex/`），`CounterCampaignFenceIT` 在 `CounterCampaignFence.validateSchema` 处失败（直接测老栅栏表结构，不经路由），均与本改动无关，未在 HEAD 上重跑对照。

**偏差**：无端点变化；`/biz/campaign` 仍可建老活动但不再生效，第③步处理。
