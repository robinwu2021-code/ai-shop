# TDD-收银读端补字段与小修

状态：已实现（2026-12-23 已合入 v2，未部署；§2.8 同日补，已合入；§2.9 同日补，已合入 v2，Q1、Q2 用户已定，其余口径待确认；§2.10、§2.11 同日补，未合入；§2.12 于 2026-12-24 补，用户已选做法，未合入；§2.15 于 2026-12-24 补，后端已实现，未合入；§2.16 于 2026-12-25 补，已实现，未合入；§2.17、§2.18 于 2026-12-25 补，已实现，未合入）
关联需求：[零售-任务清单](./零售-任务清单.md)；Pocket 仓库的 `docs/NearShop-Pocket按码找商品-2026-12-23.md` §10、`NearShop-Pocket停售与限量-2026-12-23.md` §11、`NearShop-Pocket挂单按报价建单-2026-12-23.md` §10
创建：2026-12-23 · 最后更新：2026-12-25

Pocket 把收银接到服务端后列出的几条读端小项，加上合入核对时记下的两处小缺陷。只加返回字段、收紧两处入参长度、修并发丢改、把停售与限量的拒绝提前到试算；除 §2.15、§2.17 各加一个查询接口外，不加接口、迁移、权限码、错误码。

## 验收标准

- AC1：Given 本店一个 SKU 停售，另一个限量剩 3 件 When 收银员读 `/biz/register/products` Then 两个 SKU 分别带 `salePaused=true` 与 `saleLimitLeft=3`，与 `/biz/goods` 的同名字段相同。
- AC2：Given 一件称重商品，单位是斤 When 读收银商品清单 Then 商品带 `weighed=true`，SKU 带 `saleUnit=斤`，与商家商品详情、按码找商品相同。
- AC3：Given 一个 SKU 有主码、副码和箱码 When 读 `/biz/goods` 或收银商品清单 Then `barcodes` 三个都在、主码在前，箱码带包装数量；停用的码不在。一页只多查一次条码表。
- AC4：Given 门店所属市场的时区是 `Asia/Taipei` When Pocket 进店 Then 它本来就读的两个接口都带 `timeZone=Asia/Taipei`。
- AC5：Given 认领对不上 When 认领、放回、试算、建单、旧现金入口回 10409 Then `data.reason` 分得出租约到期、别处正领着、已经结账、整张过期。
- AC6：When 挂单、认领、列表 Then 返回带挂单失效时间；本人正领着的还带租约到期时间。
- AC7：Given 取消原因超过流水列放得下的长度 When 从柜台、运营端代客、顾客端取消 Then 回 10400，不会走到写库才失败。
- AC8：Given 运营读出 SKU 之后有人买了预售 When 保存预售设置，或合并规格值 Then 回 10409，不再静默丢掉改动。
- AC9：Given 一个 SKU 填过商家货号 When 没有商品权限的收银员读 `/biz/register/products` Then SKU 带 `merchantSkuCode`，与 `/biz/goods` 的同名字段相同；没填过为空。
- AC10：Given 购物车（或认领到的挂单）里一件停售、一件限量只剩 2 件却要 3 件 When 柜台试算 Then 不出报价，回 20038，`data.unsellable` 列出这两件、各自的原因，限量那件带还能卖几件；什么都没占。
- AC11：Given 试算通过之后限量被别人卖完 When 按报价建单 Then 照旧被拒，`data` 与试算被拒时同一个结构。
- AC12：Given 同一个 SKU 在一单里分成几行 When 试算 Then 按合计件数判，清单里只列一次。
- AC13：Given 建单成功但收银机没收到回应，最后一件正是这张单占掉的 When 报价过期后用同一个 `clientOrderNo` 再试算 Then 照常出报价，确认时拿回原单。
- AC14：Given 柜台单用了活动、券和人工优惠 When 读 `/biz/order/full` Then `order.discountLines` 逐条给出种类、名称、金额，合计等于优惠总额；每行带行优惠与行实付，实付合计等于应付。
- AC15：When 查 `/biz/store-order` Then 带优惠总额，每行带行优惠与行实付。
- AC16：Given 没走报价建的单，或没存过行实付的旧单 When 读这两个接口 Then 明细为空表、行上的两个数不给，其余照旧，不报错。
- AC17：Given 店员点名的活动用不上 When 柜台试算 Then 仍回 40035，`data` 列出每一个用不上的活动与原因；差门槛的带差多少；分不清的是 `UNKNOWN`。
- AC18：Given 试算之后名额被别人用完，或活动规则改了 When 按报价建单 Then 仍回 40035，`data` 与试算被拒时同一个结构。
- AC19：When 自动带出 Then 用不上的活动照旧跳过，返回与以前相同，也不多查一次。
- AC20：Given 本店货架把「蔬菜」改名「本地时鲜」、「饮料」没改名 When 没有商品权限的收银员读 `/biz/register/products` Then 两类商品分别带「本地时鲜」「饮料」和店主排的顺序，与 `/biz/store/categories` 的名字相同；不在本店货架上的只带类目号。
- AC21：Given 送出一笔收款、没收到回应 When 用同一把收款键查 Then 记上了的回 `RECORDED`，带记录号、单号、份额、金额、方式、时刻；分开付的一份、只收了一部分的单同样答得出；查多少次都不写库。
- AC22：Given 这把键没记上 When 查并带上门店订单号 Then 回 `NOT_RECORDED`，带这张单现在的状态、应收与已收，App 据此决定用原单再收还是另建。
- AC23：Given 那一笔记上后被作废或退款 When 查 Then 作废的回 `VOIDED`；退款的仍是 `RECORDED`，`record.status=REFUNDED`。
- AC24：Given 键是别的门店用过的，或没有任何收款权限 When 查 Then 前者回 `NOT_RECORDED`、不透露别店有这笔；后者回 70006。
- AC25：Given 店员备货、发货、取消、收款或退款过的单 When 读 `/biz/order/full` Then `operations[]` 每行带 `operatorName`；顾客、平台、系统做的，查不到、没填过姓名的为空，不报错。
- AC26：Given 收款终端刷卡、收款码、付款链接收的单 When 读 `/biz/order/full` Then `payments[]` 那一行带发起收款的店员 `operatorNo`、`operatorName`；顾客线上自己付的两项都为空。整张单只取一次姓名。

- AC27：Given 建单送出后断线、没收到回应 When 用同一个端上单号查 Then 建成了的回 `CREATED`，带门店订单号、状态、应收、已收；已付、已取消的单同样查得到；查多少次都不写库。
- AC28：Given 这个端上单号没建成过，或只在别的门店、别的商家用过 When 查 Then 回 `NOT_CREATED`、`order` 为空，不报错，也看不出别家有没有。
- AC29：Given 有看订单或建单两个权限中的任一个 When 查 Then 照常回答，只有建单权限的收银员也查得到；两个都没有的回 70006；单号为空或格式不对回 10400。
- AC30：Given 柜台单用收款终端刷卡、收款码、付款链接收成 When 读 `/biz/order/full` Then `operations[]` 的「收款成功」那行带发起收款的店员 `operatorNo`、`operatorName`，与 `payments[]` 同一个人；现金的不变；顾客扫立牌自己付的、没有店员在场的付款链接为空；退款、异常收款各行不变。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1、AC2 | §2.1、§2.2 `BizRegisterController` |
| AC3 | §2.3 `SkuBarcodeBook#active(Collection)`、`MerchantGoodsView`、`GoodsVO.SkuVO` |
| AC4 | §2.4 不用改代码 |
| AC5、AC6 | §2.5 `PosHoldRefusal`、`PosHoldServiceImpl`、`PosHoldMapper` |
| AC7 | §2.6 三个控制器的入参 |
| AC8 | §2.7 `PlatformProductServiceImpl`、`SpecLibraryServiceImpl` |
| AC9 | §2.8 `BizRegisterController` |
| AC10 到 AC13 | §2.9 `SaleRestrictionBook`、`CounterQuoteServiceImpl#create` |
| AC14 到 AC16 | §2.10 `StoreSaleDiscounts`、`MerchantOrderServiceImpl`、`StoreOrderServiceImpl#view` |
| AC17 到 AC19 | §2.11 `ActivityRefusal`、`OrderBenefitPortImpl` |
| AC20 | §2.12 `RegisterShelves`、`BizRegisterController` |
| AC21 到 AC24 | §2.15 `CollectOutcomeService`、`BizCollectOutcomeController` |
| AC25、AC26 | §2.16 `StoreOrderReceipts#named`、`OfflinePaymentMapper#storeSalePayments` |
| AC27 到 AC29 | §2.17 `StoreOrderService#byClientOrderNo`、`BizStoreOrderController#outcome` |
| AC30 | §2.18 `OfflinePaymentMapper#storeSaleEvents`、`StoreSaleDetail#operations` |

**孤立项**：没有。

## §1 现状与影响面

| 条 | 以代码为准的现状 |
|---|---|
| 1 | `/biz/register/products` 与 `/biz/goods` 用同一个 `MerchantGoodsListService`，停售与限量早已算好在 `GoodsVO.SkuVO` 上，收银清单投影时没带出来 |
| 2 | 称重是商品级的 `prd_goods.weighed`（1 称重、0 计件、空 = 没填过）；单位是 SKU 级的 `prd_sku.sale_unit`（件、斤、kg、份）。两个都已在商家商品详情与按码找商品里 |
| 3 | 后端没有单独的「商品快照」接口。Pocket 的快照是把 `/biz/goods` 翻页取完后原样存下来（`RemoteGoodsSnapshot`）；没有商品权限的收银员，内存里的清单来自 `/biz/register/products` |
| 4 | **已经有了**，见 §2.4 |
| 5 | 五处拒绝都回不带详情的 10409；认领与列表都不带时间 |
| 6 | 过长的那一列是 `ord_status_log.label varchar(64)`，在主库 V1，见 §2.6 |
| 7 | 两处都用 `updateById`，带版本条件，但不看返回的行数 |
| 8 | 柜台试算不看停售与限量，建单时才由 `SaleRestrictionBook#sell` 拒，而且只说第一件，见 §2.9 |
| 9 | `/biz/order/full` 的柜台单有优惠总额，`discountLines` 恒为空（它按合并支付单号查，柜台单没有），行上只有原金额；`/biz/store-order` 连优惠总额也没有，见 §2.10 |
| 10 | 点名的活动用不上，一律回不带 `data` 的 40035。会员营销内部判了十几种情况，都折成「空」，见 §2.11 |
| 11 | 收银清单不带分类；`/biz/store/categories` 要店铺装修权限，Pocket 因此没替收银员调，分类表是空的，商品全归「其他」，见 §2.12 |

不受影响的：挂单的状态机与租约长度、限量怎么扣、金额怎么算、b-app 与 H5 的请求。

## §2 方案

### 2.1 收银商品清单带停售与限量

`RegisterSku` 加 `salePaused`、`saleLimitLeft`，直接取 `GoodsVO.SkuVO` 上的同名值。判断仍只在 `SaleRestrictionBook#states` 一处，这里不另查。

### 2.2 收银商品清单带是否称重与单位

`RegisterProduct` 加 `weighed`（空 = 没填过，按计件处理），`RegisterSku` 加 `saleUnit`。`price` 是一个 `saleUnit` 的价，单位不一定是公斤，端上不要假定。

只带事实，不做称重计价，那是 G02。

### 2.3 商品清单带全部条码

`GoodsVO.SkuVO` 加 `barcodes`，每个元素与 `GET /biz/sku-identity/barcode/list` 的元素同一个形状：`barcode`、`barcodeType`、`packLevel`、`packQty`、`primary`。`RegisterSku` 也带。

- 只列在用的（`prd_sku_barcode.status = ACTIVE`），主码在前，与在线查码认得的条码一致。`packQty` 是一个此码代表几个计量单位。
- 只在商家侧带着门店时有值，与停售、限量一样；运营端和买家端为空。没有条码是空列表。
- 整页一条 SQL 查一次，按 SKU 走 V13 建的唯一键。
- 原有的 `barcode`（主码）不变。

**体积**：一个码约 105 字节（未压缩的 JSON）。Pocket 最多取 40 页、每页 50 件商品。

| 门店 | 多出来 |
|---|---|
| 500 个 SKU，三成有箱码 | 约 66 KB |
| 2000 个 SKU，三成有箱码 | 约 270 KB |
| 2000 个 SKU，全部有箱码 | 约 410 KB |

这是按字段长度造数据算的，不是现场量的。SKU 自身的字段每个约 300 字节，加上之后这一部分大约多四成；分到每页是 7 KB 到 10 KB，可以接受，所以不另做增量接口。

### 2.4 门店时区

不用改。Pocket 进店时本来就读的两个接口都已经带 `timeZone`：

| 接口 | 位置 |
|---|---|
| `GET /biz/stores/mine?view=selection` | `stores[].timeZone` |
| `GET /biz/store/context` | `timeZone` |

两处都取门店所属主体的市场 `sys_market.time_zone`，与 `StoreCalendars` 同一个来源，限量「今天」的起止用的也是它。Pocket 目前没有读这个字段。

有一处不同：主体没有市场时，`StoreCalendars` 退回平台业务时区（`shop.business-zone`，默认 `+08:00`），这两个接口返回空。它们的约定是「取不到就为空，不编造」，`currency` 等字段也是这样，所以不动。Pocket 读到空时继续用它现在的台湾时间。

### 2.5 挂单：拒绝原因与到期时间

**原因**：10409 改用 `BizDetailedException`，`data.reason` 取值集中在 `PosHoldRefusal`：

| `reason` | 什么时候 | 收银机怎么办 |
|---|---|---|
| `SETTLED` | 已建单或已收款 | 刷新清单 |
| `HOLD_EXPIRED` | 整张挂单过了 15 分钟 | 请挂单的人重新挂 |
| `TAKEN` | 此刻有另一次有效的认领：别人，或同一个人在另一台机器、重开 App 之前领的 | 等它放回或到期 |
| `LEASE_EXPIRED` | 这次认领已经不算数（租约到了，或已经放回），挂单在待取 | 用同一个令牌再认领一次 |

按表里从上到下的次序判，先命中的算。五个入口都带：认领、放回、试算、按报价建单、旧现金入口。币别或金额不符、同一个幂等键换了内容、`clientOrderNo` 已被别的单用掉，这些不是认领的问题，仍是不带 `reason` 的 10409。

**到期时间**：`Ticket` 加两个 UTC 时刻，挂单、认领、列表共用这个结构。

| 字段 | 含义 |
|---|---|
| `expiresAt` | 整张挂单的失效时间 |
| `leaseExpiresAt` | 当前认领的租约到期时间；待取时为空 |

库里两列是数据库会话时区的 `datetime(3)`，由写入它们的同一个库换算成时间戳，不受 JVM 时区影响。重复认领不延长租约，这一点没变。

### 2.6 取消原因的长度

原因写进 `ord_status_log.label`（64 宽）。有的入口会在前面加固定文字：

| 入口 | 写进流水的文字 | 原来的上限 | 改成 |
|---|---|---|---|
| `POST /biz/store-orders/{storeOrderNo}/cancel` 柜台 | 原因原样 | 100 | 64 |
| `POST /ops/orders/{orderNo}/proxy-cancel` 平台代客 | `平台代客取消：` + 原因 | 不限 | 50 |
| `POST /biz/order/cancel` 商家取消线上单 | `商家取消：` + 原因 | 50 | 不变 |
| `POST /mp/order/{orderNo}/cancel` 顾客 | 固定文字，原因不进流水，只进 `cancel_reason` | 不限 | 64 |
| `POST /ops/orders/{orderNo}/intervene` 人工干预 | `人工干预（` + 原状态 + ` → ` + 新状态 + `）：` + 备注 | 不限 | 35 |
| 行业内部接口 | 原因原样 | 先付单 64；其余不限，但调用方传的都是固定文字 | 不变 |

两个数放在 `CancelReasons`：`MAX = 64` 等于列宽，`MAX_WITH_PREFIX = 50` 给前缀留位置。校验用 `@Size`，超长回 10400。顾客那个入口原因最宽能放 255，跟柜台取同一个数，少一种规则；现有的端都不传原因。

人工干预的 35（2026-12-23 补）：固定文字 10 字，状态机只许改到履约中或已完成，最长的一对状态词 `FULFILLING`、`COMPLETED` 共 19 字，64 减去 29。文字与上限放在同一个类 `InterventionLabel`，改了文字就得重算上限。运营端两个输入框同步加了上限：代客取消 50 字，人工干预 35 字。

不加宽列：列在主库，流水只增不改；64 字作为时间线上的一句话够用。

### 2.7 并发更新没命中要报冲突

`setPresale`、`rewriteSnapshots` 的 `updateById` 返回不是 1 就抛 `CONFLICT`，与 `SkuBarcodeBook`、`StandardGoodsAdminServiceImpl` 的做法一致；事务整体回滚，运营重新提交即可。不自动重试：预售设置是运营看着旧数填的，应该让他看到新的再存；合并是低频操作。

同一次合并里的 `rewriteGoodsSnapshots` 是同一个毛病，一起改。只改一半的话，SKU 指向新编号、商品仍指向旧编号。

### 2.8 收银商品清单带商家货号

`RegisterSku` 加 `merchantSkuCode`，直接取 `GoodsVO.SkuVO` 上的同名值，名字与含义跟商家商品列表、详情一致；没填过为空。

在线查码依次认条码、货号、SKU 编号（[TDD-按码找商品](./TDD-按码找商品.md) §2.3），Pocket 离线也按这个次序认。有商品权限的帐号用 `/biz/goods` 的快照，本来就带货号；没有商品权限的收银员用的是这份清单，之前没有货号，断网时扫货号认不出来。

货号不是经营秘密一类的字段（成本价才是），本店成员可见；买家端仍然不下发。

### 2.9 试算时就说清哪几件卖不了

**改之前**：试算（`CounterQuoteServiceImpl#create`，含带挂单的）完全不看停售与限量。收银员按下收款、按报价建单时，才在 `StoreOrderServiceImpl#registerSale` 调 `SaleRestrictionBook#sell` 被拒，而且只说第一件，改完一件再收款又被第二件挡住。

**口径**：Q1、Q2 用户 2026-12-23 定（「拒绝出报价」）；Q3 到 Q6 按业务逻辑先定，待用户确认

| # | 口径 | 理由 |
|---|---|---|
| Q1 | 试算遇到卖不了的就拒绝，不出报价 | 报价是「可以照此收款」的凭据，含卖不了的货的报价没有意义 |
| Q2 | 一次列出全部卖不了的，不是只说第一件 | 收银员一次改完 |
| Q3 | 几件原因不同时，有停售的就回 20038，否则 20039 | 与建单原来的先后一致：停售的要拿掉，限量不够的改数量即可 |
| Q4 | 同一件又停售又超限，只说停售 | 停售时剩几件没有意义 |
| Q5 | 试算不占限量，占的时刻仍是建单 | 试算每改一次购物车就来一次。报价有效期内限量被别人卖完，建单照旧拒 |
| Q6 | 线上额度、现货库存不在试算里判 | 见下面「没有一起做的」 |

**错误里带什么**：错误码、文案、`skuNo`、`title`、`left` 都不变，说的是第一件；多一个 `unsellable`，列全：

```json
{
  "code": 20038,
  "msg": "「牛奶」暂时停售",
  "data": {
    "skuNo": "SK1",
    "title": "牛奶",
    "unsellable": [
      { "skuNo": "SK1", "title": "牛奶", "reason": "GOODS_SALE_PAUSED" },
      { "skuNo": "SK2", "title": "鸡蛋", "reason": "GOODS_SALE_LIMIT_SHORT", "left": 2 }
    ]
  }
}
```

- `reason` 用错误码的名字，不另设一套原因。`left` 只有限量不够时才有。
- 清单按 SKU 列，不按行：同一 SKU 分成几行时按合计判，端上按 `skuNo` 标出对应的每一行。
- 不读 `unsellable` 的端与现在一样。

**判定收在一处**：`SaleRestrictionBook` 里只有一个方法判断哪些卖不了，只读检查 `requireSellable` 与建单登记 `sell` 都用它，宿主里也只有这个类会给出这两个错误码（美业加商品时那次停售提示在插件里，读的是同一个类的 `states`）。试算调 `requireSellable`，在算优惠之前。`sell` 仍以带条件的 UPDATE 为准：前面扣成了的不再判，扣不成的那条换成加锁读到的数，和后面还没扣的一起判。清单里后面几件的 `left` 取自事务快照，可能旧一点；真正放不放行仍看 UPDATE。

因为都在这一处，线上下单、行业按来源建单、行业结账、渠道准备被拒时也带同样的清单，错误码不变。

**同一单号建过单的不再判**：建单的回应丢了、报价又过期时，Pocket 会用同一个 `clientOrderNo` 再试算一次，确认时拿回原单。最后一件可能正是被这张单占掉的，这时拒绝就会让收银员拿不回自己的单。所以这个单号已经有一张用掉的报价时跳过这一步，和建单对重送的处理一致。

**端上怎么用**：试算、确认报价回 20038、20039 时，读 `data.unsellable`，把购物车里每个 `skuNo` 相符的行标出来，并按 `reason` 与 `left` 提示拿掉或改成几件；挂单的行改不了，提示放回挂单。没有 `unsellable`（旧后端）时照旧用 `skuNo`、`left`。Pocket 现在试算失败时已经认这两个码，但只标第一件，它的 `flatten` 会丢掉数组。

**没有一起做的**

| 哪一种 | 现状 | 为什么不做 |
|---|---|---|
| 线上额度 | 柜台建单本来就不受它限制（[TDD-进销存为准时线上额度拦单](./TDD-进销存为准时线上额度拦单.md) AC4） | 试算若拒，会挡住本来能卖的单。那份规则是给到店顾客留货的 |
| 现货库存不够（20005） | 建单锁库存时拒，文案里列出全部缺货的货号，`data` 为空 | 不在这一件的范围。以进销存服务为准时要逐件远程查，每次改购物车都查一遍，要先定要不要 |
| 行业门店单的试算 | `IndustryBenefitOrderServiceImpl#quote` 不看停售与限量。建单时：美业随单买的实物会拒，服务只计数；餐饮不判不计 | 试算本来就没有这一段。现有 Pocket 美业页不认试算时的 20039，只会显示笼统的失败；送审被拒时反而说得清。要做就与 Pocket 一起改 |

**已知的边界**：取消未付款的单，占用随取消事件归还。取消之后立刻试算，可能还看到旧的剩余数，再试一次即可；建单原来就有这个情况。

### 2.10 柜台单带出优惠明细

只读建单时记下的数，不新算金额。

| 要什么 | 从哪里读 |
|---|---|
| 用了哪些优惠 | 收银员确认的那张报价 `ord_price_quote.result_snapshot` 里的 `discounts`。按 `source_no = clientOrderNo`、`retained_ref = 门店订单号`、已消费来找，走现有索引 |
| 优惠总额 | `ord_store_order.discount_amount` |
| 行实付 | `ord_item.paid_share_minor`；行优惠 = 行金额 − 行实付 |

**为什么名称从报价里读**：分摊表 `ord_price_quote_allocation` 只记活动号（`benefit_ref`），不记名称；按活动号去营销现查，改过名的就对不上当时小票。以后要瘦掉报价正文里的这一段，得先把名称存进分摊表。

**字段**

| 接口 | 加的字段 |
|---|---|
| `/biz/order/full`、`/biz/order/detail` | `order.discountLines[]` 对柜台单也有值，结构与线上单相同：`kind`、`name`、`amountMinor`、`funder`；`kind` 多一个 `MANUAL`（人工优惠与取整） |
| 同上，以及 `/biz/order` 列表 | `items[].discountMinor`、`items[].payableMinor`，只有门店销售单给 |
| `/biz/store-order` 及返回同一结构的建单、收款接口 | `discountMinor`；`lines[].discountMinor`、`lines[].payableMinor` |

- `MANUAL` 的 `name` 是店员填的原因，可能为空。
- 线上单不给行上的两个数：线上单的行实付还扣了积分，与行金额的差不只是优惠。
- 行实付合计对不上应付（旧单库里是 0）就整单不给，不现算一份来凑。
- 行业门店单（美业、餐饮）用的不是柜台报价，`discountLines` 仍为空表，行上的两个数照给。

### 2.11 点名的活动用不上时说清原因

**谁给原因**：会员营销。它判「能不能用」的那一段顺手给出原因，零售只透传，不重判。取值只登记在 `ActivityRefusal.Reason` 一处。

| `reason` | 什么时候 | 店员怎么办 |
|---|---|---|
| `ENDED` | 已结束或下架 | 去掉 |
| `NOT_RUNNING` | 暂停了，或还没发布 | 去掉 |
| `NOT_IN_PERIOD` | 还没开始，或不在每周的那几个时段里 | 去掉 |
| `QUOTA_USED_UP` | 名额用完。活动因此自动结束的也说这个 | 去掉 |
| `BUDGET_SHORT` | 预算不够这一单减的 | 去掉 |
| `MEMBER_REQUIRED` | 单上没有顾客，活动要看是谁 | 带上会员再试 |
| `CUSTOMER_NOT_ELIGIBLE` | 顾客不在活动的人群里 | 去掉 |
| `CUSTOMER_LIMIT_REACHED` | 顾客用满了每人的次数 | 去掉 |
| `STORE_NOT_INCLUDED` | 本店不参加 | 去掉 |
| `GOODS_NOT_ELIGIBLE` | 车里没有参加的货 | 去掉或加货 |
| `THRESHOLD_NOT_MET` | 没到门槛；带 `shortMinor` 或 `shortQty` | 告诉顾客还差多少 |
| `NO_REDUCTION` | 价已经不高于活动价，或减不到能收的最小一笔 | 去掉 |
| `LINES_REPRICED` | 参加的行店员都改过价（[TDD-试算与报价统一](./TDD-试算与报价统一.md) §9 Q10） | 去掉，或改回标价 |
| `LINES_HAVE_ITEM_OFFER` | 参加的行已享别的单品优惠；没到门槛时带还差多少 | 二选一 |
| `EXCLUSIVE` | 点了几个整单活动，只用减得最多的 | 二选一 |
| `AMOUNT_CHANGED` | 建单时：活动还能用，减的金额与报价时不同 | 重新试算 |
| `UNKNOWN` | 分不清 | 去掉再试 |

**错误里带什么**：错误码与文案不变。写法与 §2.9 相同，顶层说第一个，`unusable` 列全：

```json
{
  "code": 40035,
  "data": {
    "activityNo": "A1",
    "reason": "THRESHOLD_NOT_MET",
    "shortMinor": 1500,
    "unusable": [
      { "activityNo": "A1", "reason": "THRESHOLD_NOT_MET", "shortMinor": 1500 },
      { "activityNo": "A2", "reason": "EXCLUSIVE" }
    ]
  }
}
```

- 几种原因同时成立时只说一个：先说活动自己（名额、预算、状态），再说人，最后说货与门槛。新模型的整单活动先说货与门槛，再说人与名额。
- 不读 `data` 的端与现在一样。端上遇到不认识的取值按 `UNKNOWN` 处理。
- 名字叫 `unusable`，不叫 `unavailable`：报价出参里已经有一个 `unavailable[]`，字段不同。

**怎么保证与判定一致**：原因和「能不能用」出自同一段判断：`evaluate` 与 `refusal` 走同一个方法，前者取能减多少，后者取原因。平时只调 `evaluate`，店员点名被拒时才多问一次 `refusal`，自动带出不多查。

**建单时**：占用被拒后再问一次原因。问不出来（此刻看还能用）时，金额与报价不同就是 `AMOUNT_CHANGED`，金额也相同就是 `UNKNOWN`，多半是最后一份刚被别人抢走，不猜。

**说不清的（回 `UNKNOWN`）**：活动号不存在、不是商家活动、币种与门店对不上、送积分的组合、成团价、规则版本读不到、占名额时与别人撞上。

**没有一起做的**

| 哪一处 | 现状 |
|---|---|
| 线上下单（`CampaignPort`） | 仍是不带 `data` 的 40035，这一件不动线上 |
| 餐饮桌单 | 已补（餐饮插件）：原因原样带出，另加 `unavailableActivityNos` 列出该去掉哪几个。餐饮独立部署时仍只有错误码 |
| 餐饮渠道单（跨服务） | 内部接口只传错误码的名字，原因过不去 |
| 券用不上（40002） | 仍不带原因 |

### 2.12 收银商品清单带本店分类（D37）

零售核心链路验证 D37（2026-12-24）：收银员看到的商品分类只剩「其他」。`RegisterProduct` 加三个字段，不动任何权限，也不加端点：

| 字段 | 含义 |
|---|---|
| `categoryNo` | 商品的平台类目号，与 `/biz/goods` 的同名字段相同；没有为空 |
| `categoryName` | 本店货架上的名字：店主改过名用改的，没改用平台类目名。与 `/biz/store/categories` 的 `name` 同一个口径。**不在本店货架上为空**，收银端归「其他」，与有商品权限的人看到的一样 |
| `categorySort` | 店主排的顺序，小的在前；不在货架上为空 |

- 货架经 `StoreCategoryPort#shelvesOf` 读，平台类目名经 `CategoryUsagePort#nameOf` 读，都是已有的；只问这一页商品用到的、店主没改名的类目，归档了的类目也有名字。
- 收银端用整份清单里出现过的分类组成分类栏，所以没有在售商品的货架不会出现。
- 三个字段总会出现，没有值给 `null`，不省略：商品没有类目三个都是 `null`；有类目但不在本店货架上，只有 `categoryNo` 有值。归不归「其他」看 `categoryName` 是不是空。
- 收银端按 `categoryNo` 归组，不按名字：两个类目可以改成同一个名字。同一页里同一个类目号的名字和顺序一定相同；翻页途中店主改了货架，前后页可能不同，以后取到的那一页为准。
- 分类按 `categorySort` 从小到大排；数字相同的再按 `categoryNo` 排，免得每次载入次序不一样。「其他」排最后。
- 没选的做法：另开分类端点（多一条权限规则和迁移，商品上仍要补类目号）；放宽 `/biz/store/categories` 的权限；给收银员装修权限（会连配送规则一起放开）。

### 2.13 行业先付单的应付、行名与付款明细（X41，2026-12-24）

行业先付单指餐饮堂食 / 自取先付、美业到店服务先付：由行业端口建，不是门店销售单（`STORE_SALE`）。

| 接口 | 以前 | 现在 |
|---|---|---|
| `/biz/order/full` 等商家详情的 `amount.payableMinor` | 商品 + 运费 − 优惠 − 积分，漏了服务费 | 直接取单上记的应收 `pay_amount`；旧单没记的照旧相加 |
| 同上的 `payments[]`、`receipts[]` | 只有到店服务先付、且收齐后才读收款流水；堂食 / 自取当面收的只有一行汇总，方式与入口为空 | 行业先付单当面收的都读流水，每笔一行；还没收齐时也读，已收的部分看得到 |
| `/biz/store-orders` 详情的 `lines[].name` | 只给开票品名，先付单没填就是空 | 开票品名没填时给菜名、服务名；`frozen` 与「待补开票资料」仍只看开票品名 |

顾客端与运营端同一口径（2026-12-24 补）：

| 接口 | 以前 | 现在 |
|---|---|---|
| 顾客端订单列表、订单详情、付款页的 `amount.payableMinor` | 相加得出，漏了服务费：付款页显示的比实际扣的少 | 门店订单取自己的 `pay_amount`，付款页取整笔付款的 `pay_amount`；没记的旧单照旧相加 |
| 运营端查单列表的 `amount` | 应付同上；币种写死 `CNY` | 应付取 `pay_amount`；币种取单上的，没记的旧单才当 `CNY` |
| 运营端订单查询 `/ops/orders`、详情、兄弟单、异常单（2026-12-25 补） | 没有币种，页面一律当人民币显示，台币单也是 | 多返回 `currency`：取单上的，没记取整笔付款的，再没有按门店所在市场取；都取不到为空，不当成人民币。运营端订单查询、异常单、代客操作、门店抽屉的订单按它显示，为空时只显示数字 |

**不改的，口径如此**：先付单的行 `payableMinor` 为空（没有柜台报价给它分摊优惠）；线下收款的 `payEntry` 为空（没有入口可言）。顾客线上付的 `payEntry` 仍为空：near-pay 查单不回收款入口。

**顾客线上付的付款方式（P12，2026-12-25 补）**：near-pay 查单本来就回 `paymentMethod`，以前在查单端口那里丢掉了。

| 环节 | 以前 | 现在 |
|---|---|---|
| 查单结果 `OrdinaryPaymentPort.Attempt`、`SettlePort.PaymentReceipt` | 没有付款方式 | 多一项 `paymentMethod`，可空；旧支付接口不回，仍为空 |
| 收款流水 `ord_payment.method`（线上收款行） | 不写 | 写 near-pay 给的方式；没给或不认识的留空，不拿渠道码顶替。列早就有，不改表 |
| 商家详情 `payments[].paymentMethod`（线上付的） | 空 | 取流水上的，如 `LINE_PAY`、`CARD_WEB` |
| 订单列表 `paymentMethods`、运营端门店订单详情、餐饮与美业看到的付款方式 | 空，或显示渠道产品码 | 跟着流水显示同一套词 |

不变的：接口没有新增栏位，只是原来为空的有值；按日汇总、交班汇总里线上收款仍归 `ONLINE` 一行（旧的线上收款没有记方式，走旧售后退的也只能归这一行，拆开会收在一行、退在另一行）。
2026-12-25 之前付的单没有记，仍为空，不回填。先付款、后来才记成晚到异常的那一笔也不记方式。

**退款照原收款的方式记（2026-12-25 补）**：收款码、付款链接收的钱原路退时，退款行没有写方式，汇总里收款在 `LINE_PAY` 等那一行，退款却落在 `OTHER`。现在退款行抄原收款那一行的 `method`，原行没记过的仍为空。

| 哪里 | 以前 | 现在 |
|---|---|---|
| 按日汇总 `/biz/order/money-summary` 的 `money[]` | 这类退款、退回的重复款与多收款都在 `OTHER` | 在原收款的方式那一行；总额不变 |
| 交班汇总的各方式明细 | 同上（用同一条取方式的规则） | 同上；哪些退款算进哪个班不变 |
| 日结单、交班的现金数 | 只算现金 | 不变 |
| 运营端门店订单详情、退款列表里单独的退款流水 | 方式为空 | 有值 |
| 线上收款的退款行 | 方式为空 | 同样抄原收款的方式；两张汇总仍归 `ONLINE` 一行，数字不变 |

终端刷卡、扫码的退款以前就抄原行，不受影响。已经记下的退款行不回填，查以前的日子仍会看到它们在 `OTHER`。不改表，接口没有新增栏位。

### 2.14 台湾店看到繁体（X42，2026-12-24）

以前服务端只认简体、英文、阿文，`zh-Hant`、`zh-TW` 都落到简体。现在 `I18nConfig` 把 `zh-Hant*`、`zh-TW`、`zh-HK`、`zh-MO` 归到繁体，读 `messages_zh_TW.properties`；**没有繁体词条的回落简体**，这次只放了两组：

| 哪里 | 简体 | 繁体 |
|---|---|---|
| 登录身份名（`/biz/auth/identities` 等的 `role`） | 店主、店长、店员、理货员、配送员、客服 | 店主、**主管**、店員、理貨員、外送員、客服 |
| 券面 `benefitText`（顾客券包、到店核销、柜台可用券） | 减 20 元、8.5 折、兑换 …、次卡、免运费 | 折 20 元、8.5 折、兌換 …、次卡、免運費 |

- **店长的繁体是「主管」**：Pocket 按身份名认人，「店長」在它那边是老板。判断身份一律用 `roleCodes`，名称只给人看。
- 金额按券上币别的小数位，去掉多余的 0；早先没记币别的券按两位小数。
- 换语言是全局的：字典里已有繁体名的（如行业名）也跟着给繁体。运营端验证码、重置密码两封邮件没有繁体模板时，照旧回落默认语言。
- 错误提示 424 条还没有繁体，仍显示简体，要另立项翻译。

**补：平台内置岗位与附加费名（2026-12-24）**。上面只认 `MANAGER`、`CLERK` 等六个旧码，平台共享岗位的码是 `SYS_…`（餐饮三个是 `SYS_FNB_…`），没有覆盖到：

| 哪里 | 以前 | 现在 |
|---|---|---|
| 登录身份名（`/biz/auth/identities` 等的 `role`） | 显示角色码，如 `SYS_FNB_CASHIER` | 岗位名，按请求语言：餐饮收银员 / 餐飲收銀員 |
| `/biz/context` 的 `staffRoleNames`、`/biz/roles` 的 `name` | 内置岗位给库里的简体 | 按请求语言 |
| 附加费三项写进门店订单的名称 | 服务费、茶位费、低消补差 | 繁体：服務費、茶位費、低消補差（照结账那位店员的语言写入，之后不变） |

- 名称放在词条 `role.platform.*`（四种语言），简体要与 n_base 的岗位模板名一致。**库里的名称与简体词条相同才翻译**：运营改过名的、商家自己取的，原样返回。平台脚本起过的旧名（`PICKER` 的「仓管」）也照词条翻译（2026-12-26，见 [TDD-零售验证缺陷五-后端](TDD-零售验证缺陷五-后端.md)）。
- 登录身份里共享店长仍叫「主管」，与旧码同一个词：旧版 Pocket 按这段文字认人，「店長」在它那边是老板。同一个原因，商家自建的岗位在登录身份里仍给角色码，没有改成名称。`staffRoleNames`、`/biz/roles` 只供显示，用「店長」。
- 没有改的：券到期、生日等自动通知由定时任务发，没有请求语言，仍是简体。

### 2.15 按收款键查有没有记上（2026-12-24）

收银机送出一笔现金或其他付款后断网，不知道后端记了没有。以前只能重送，或拿整张单的已收去猜；分开付、收过一部分的单猜不出来。

`GET /biz/offline-record/outcome`，契约 `docs/api/collect-outcome.openapi.json`。

| 入参（查询串） | 说明 |
|---|---|
| `idempotencyKey` | 必填，≤128。记账时放在 `Idempotency-Key` 头里的那把键，一字不差；分几笔收的每笔各查各的 |
| `storeOrderNo` | 选填，≤64。这笔要记到哪张单。没记上时后端不知道是哪张，要看单的状态就得带 |

| 返回 | 说明 |
|---|---|
| `state` | `RECORDED` 记上了；`VOIDED` 记上过、后来作废了；`NOT_RECORDED` 没记上 |
| `record` | `recordNo`、`storeOrderNo`、`splitShareNo`、`amountMinor`、`currency`、`method`（`CASH` / `BANK_TRANSFER` / `EXTERNAL_POS` / `OTHER`）、`receivedAt` 实收时刻、`recordedAt` 记上的时刻（都带门店时区）、`status`（`RECORDED` / `VOIDED` / `REFUNDED`）。没记上为空 |
| `order` | `storeOrderNo`、`status`（`AWAITING_PAYMENT` / `PAID` / `CANCELLED` / `REFUNDED`，与 `/biz/store-order` 同一口径）、`currency`、`totalMinor`、`paidMinor`、`refundedMinor`。记上了取那笔实际记到的单，不看入参；那笔没挂单，或没记上又没带单号，为空 |

- **键在哪**：`ord_payment.request_key`，存的是键连同主体、门店的散列，唯一键 `uk_ord_payment_entity_no_source_request_key`。现成可查，不加列、不加表，收款的写入路径一行没改。
- **别的门店的键回 `NOT_RECORDED`，不回无权**：门店参与散列，同一把键在两家店算出来不一样，后端分不出「没有」和「别家的」；回无权也等于告诉对方别店有这笔。
- **单不是本店的、或不存在，回 10404**，与记账入口相同。只在没记上时才看这个单号。线上商城单不在内，它走 `/biz/order/offline-pay/confirm`，不用这把键。
- **`NOT_RECORDED` 是此刻没有**：迟到的请求仍可能到。再收时必须用同一把键、同一张单、同样的内容，迟到的那次才会被挡住；换新键就可能记两笔。只有单已取消，才另建单、换新键。
- `VOIDED` 的键不能再用：重送只会拿回那条作废的记录，要再收就换新键。
- 先读单、再查键：回 `NOT_RECORDED` 时，`order` 不会已经含着这一笔。
- **权限**：能收现金（`pay:cash:receive`）或能登记其他付款（`mch:pay:offline:record`）的就能查，不加权限码。同店另一位收银员也查得到：交接班后要能接着处理。
- 不包括：刷卡终端、收款码、付款链接（各有自己的查询）、储值、行业自己的结帐。

### 2.16 完整详情带操作人与收款人的姓名（2026-12-25）

`GET /biz/order/full` 只加三个可空的返回字段，原有字段一个不改，不加迁移。

| 字段 | 内容 |
|---|---|
| `operations[].operatorName` | `operatorNo` 在这家主体填的姓名（现名，改名后跟着变） |
| `payments[].operatorNo` | 收款人，意思与 `receipts[].operatorNo` 相同：线下收的是记账的人，与 `confirmedBy` 同值；终端刷卡、收款码、付款链接、储值是发起收款的人 |
| `payments[].operatorName` | 上面那个号的姓名 |

- **记录里存的是哪种号**：两种都有。经 `StaffOperatorPort` 写的是员工号（`mch_account_no`）；备货、送达、确认收款、处理售后在 2026-12-26 之前写的是商家号，之后都写员工号，旧行不回填（[TDD-零售验证缺陷五-后端](TDD-零售验证缺陷五-后端.md)）；更早的旧行可能是登录号或会员号。`MerchantQueryPort#staffDisplayNames` 三种人员号都认，且只在本主体内找，所以不用先分清；商家号对不上人，姓名为空。
- **只给店里的人取名**：`operatorType` 是 `USER`、`PLATFORM`、`SYSTEM` 的行不取。店主可能拿同一个号在自己店里下单，不挡的话顾客做的事会显示成店员的名字。柜台单的行没有 `operatorType`，都是店里做的，照取。
- **顾客线上付的没有收款人**：线上商城单的付款两项都为空，这是口径，不是漏了。扫立牌自己付的，`operatorNo` 是固定的系统标记 `STANDEE`（与 `receipts[]` 现状相同），姓名为空。
- **刷卡机**：收款终端刷卡时库里记了发起的店员（`ord_terminal_payment.operator_no`），以前详情没带出来。外接刷卡机是店员手工记的，本来就有 `confirmedBy`。
- `confirmedBy`、`confirmedByName` 不变，仍只有线下收款有；要显示收款人的，改读新的两项即可，不用分线上线下。
- 付款明细与操作纪录的人合在一起，一次取完姓名。
- 柜台单的「收款成功」那一行 `operations[]`，终端刷卡、收款码收的当时没有补，见 §2.18。

### 2.17 按端上单号查单建成没有（2026-12-25）

快捷支付送出建单后断线，店员改了金额或转离线现金，App 手里只有自己建单时带的 `clientOrderNo`，不知道后端建成了没有，原来那张就一直留在待付款。

`GET /biz/store-order/outcome`，契约在 `docs/api/store-order.openapi.json`。

| 入参（查询串） | 说明 |
|---|---|
| `clientOrderNo` | 必填，格式与建单相同（1 到 64 位字母、数字、`_.:-`），建单时送的那一个，一字不差 |

| 返回 | 说明 |
|---|---|
| `state` | `CREATED` 建成了；`NOT_CREATED` 此刻没有 |
| `order` | `storeOrderNo`、`status`（`AWAITING_PAYMENT` / `PAID` / `CANCELLED` / `REFUNDED`）、`currency`、`totalMinor`、`paidMinor`、`refundedMinor`，与 §2.15 的 `order` 同一个形状、同一口径。没建成为空 |

- **与建单防重同一个查法**：建单时按「商家 + 门店 + `client_order_no`」认重放，这里用同一条查询，两边不会答得不一样。直接建单、按报价确认、挂单、离线补传都写这一列，都查得到。列与唯一键（`uk_store_client_no`）早就有，不加迁移。
- **为什么不是重送建单**：重送也拿得回原单，但没建成时会当场建出一张，而店员这时已经不要它了。
- **隔离**：门店与商家取登录态与当前所选门店，不收参数。别家用过同一个号，回 `NOT_CREATED`，与从没用过一样。
- **`NOT_CREATED` 是此刻没有**：迟到的建单请求仍可能到。那样多出来的快捷支付单没人付，闲置满 30 分钟（默认值）由现有的自动取消收掉；普通柜台单没有自动取消，App 应隔一会儿再查一次。
- **App 怎么用**：`AWAITING_PAYMENT` 且 `paidMinor=0` 的才去取消（`POST /biz/store-order/cancel`，还有刷卡在进行中等情况由它拒绝）；已收过钱的不能当没发生；`CANCELLED` 的换新单号。
- **权限**：`biz:order:view` 或 `biz:order:create`，有其一即可（用户 2026-12-25 定），不新造码。预置「收银员」角色只有 `biz:order:create`：能建单的人就能查自己那张单建成没有，重送一次建单本来也看得到它。两个都没有回 70006。只放开这一个接口，`GET /biz/store-order` 看详情仍只认 `biz:order:view`。
- **不包括**：「＋收款」（`POST /biz/payment/collection`）建的单。它的端上单号由后端按 `requestKey` 算出，App 手里没有；那条路用同一个 `requestKey` 重送拿回原单。顾客线上单也不在内。

### 2.18 柜台单「收款成功」带操作人（2026-12-25）

`GET /biz/order/full` 柜台单 `operations[]` 的「收款成功」（`action=SALE_PAID`），终端刷卡、收款码、付款链接收的现在也带 `operatorNo`、`operatorName`。不加字段、不加迁移。

- **取谁**：先取记账的人，没有就取发起收款的人（`ord_terminal_payment.operator_no`），与 `payments[]`、`receipts[]` 同一口径。
- **不是员工的留空**：顾客扫立牌自己付（`STANDEE`）、没有店员在场的付款链接（`SYSTEM`）不当成操作人。`payments[]` 照旧给出标记；操作纪录没有名字时会直接显示号，写出标记反而像有这么个人。
- **只补这一行**：退款仍是办退款的人；「异常收款」「退回异常收款」不变，那是系统核对出来的，不是谁做的。

### 契约变更

- **端点**：§2.15 新增 `GET /biz/offline-record/outcome`，§2.17 新增 `GET /biz/store-order/outcome`；其余没有新增。`/biz/store-order/quote/create` 多了 20038、20039 两种拒绝；20038、20039 的 `data` 多 `unsellable`。`/biz/register/products`、`/biz/goods`、`/biz/goods/detail` 与三个挂单接口只加返回字段；§2.16 `/biz/order/full` 加三个返回字段；10409 的 `data` 多了 `reason`；§2.10 三组返回字段；§2.12 `/biz/register/products` 的商品加三个返回字段；§2.11 柜台与行业门店单的 40035 多了 `data`；两个取消入口的 `reason` 上限变小。
- **库表、迁移、权限码、配置项**：没有。**词条**：§2.14 的券面五条与内置岗位 `role.platform.*` 十四条，另加繁体词条文件。
- **接口文档**：新增 `docs/api/register.openapi.json`；`store-order.openapi.json` 的取消原因上限跟着改；`unsellable` 的结构登记在 `sale-restriction.openapi.json` 的 `SaleRefusal`，`counter-quote.openapi.json` 的试算与确认引用它；§2.10 的字段在 `online-order.openapi.json`（完整详情）与 `store-order.openapi.json`（`StoreSaleView`）；§2.11 的结构在 `counter-quote.openapi.json` 的 `ActivityRefusal`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/…/product/api/biz/BizRegisterController.java` | §2.1 到 §2.3、§2.8 的投影 |
| 修改 | `shop-core/…/product/dto/GoodsVO.java`、`service/impl/MerchantGoodsView.java`、`service/impl/SkuBarcodeBook.java` | 整页带条码 |
| 新增 | `shop-core/…/trade/service/PosHoldRefusal.java` | 拒绝原因 |
| 修改 | `shop-core/…/trade/service/PosHoldService.java`、`service/impl/PosHoldServiceImpl.java`、`mapper/PosHoldMapper.java` | §2.5 |
| 新增 | `shop-core/…/trade/policy/CancelReasons.java` | §2.6 的两个上限 |
| 新增 | `shop-core/…/trade/policy/InterventionLabel.java` | §2.6 人工干预的文字与上限 |
| 修改 | `BizStoreOrderController`、`BizOrderController`、`OpsOrderController`、`MpTradeController` | 入参上限 |
| 修改 | `ops-web/app/orders/proxy-cancel-drawer.tsx`、`intervene-dialog.tsx` | 输入框上限 |
| 修改 | `PlatformProductServiceImpl`、`SpecLibraryServiceImpl` | §2.7 |
| 修改 | `shop-base/…/spi/product/SaleRestrictionPort.java`、`shop-core/…/product/port/SaleRestrictionBook.java` | §2.9 清单与判定 |
| 修改 | `shop-core/…/trade/service/impl/CounterQuoteServiceImpl.java` | §2.9 试算时问 |
| 新增 | `shop-core/…/trade/service/impl/StoreSaleDiscounts.java` | §2.10 读优惠明细与行实付，两个读端共用 |
| 新增 | `shop-merchant/…/merchant/service/impl/PlatformRoleNames.java` | §2.14 补：内置岗位名按语言给 |
| 修改 | `shop-base/…/common/Messages.java`、`StoreRoleGrants.java`、`MerchantRoleServiceImpl.java`、`LoginIdentityServiceImpl.java`、`messages*.properties` | §2.14 补 |
| 修改 | `OrderVO.java`、`StoreOrderService.java`、`MerchantOrderServiceImpl.java`、`StoreOrderServiceImpl.java` | §2.10 加字段 |
| 新增 | `shop-base/…/spi/marketing/ActivityRefusal.java` | §2.11 原因与差多少，取值只在这里登记 |
| 修改 | `PosActivityPort.java`、`ActivityPricingServiceImpl.java`、`UnifiedOrderActivityPricingServiceImpl.java`、`PmtActivity.java` | §2.11 判断的同时给原因 |
| 修改 | `shop-core/…/promotion/port/OrderBenefitPortImpl.java` | §2.11 收齐原因，组成 `data` |
| 新增 | `shop-core/…/product/service/RegisterShelves.java` | §2.12 这一页商品在本店叫什么分类、排第几 |
| 修改 | `shop-core/…/product/api/biz/BizRegisterController.java` | §2.12 投影加三个字段 |
| 新增 | `shop-core/…/trade/service/CollectOutcomeService.java`、`service/impl/CollectOutcomeServiceImpl.java`、`api/biz/BizCollectOutcomeController.java` | §2.15 |
| 修改 | `OfflineRecordService(Impl)`、`OfflinePaymentMapper`、`OfflineReceipt`、`ShopStoreMemberRoutes` | §2.15 按键读一笔、带份额；新路径进门店准入表 |
| 修改 | `MerchantOrderFullVO.java`、`StoreOrderReceipts.java`、`StoreSaleDetail.java`、`MerchantOrderServiceImpl.java`、`OfflinePaymentMapper.java` | §2.16 三个字段，一次取名 |
| 修改 | `StoreOrderService(Impl).java`、`BizStoreOrderController.java`、`CollectOutcomeService(Impl).java`、`ShopStoreMemberRoutes.java` | §2.17 按端上单号查；单的样子与 §2.15 共用；新路径进门店准入表 |
| 修改 | `OfflinePaymentMapper.java`、`StoreSaleDetail.java`、`CollectionEntry.java`、`StandeeOrderService.java`、`StoreOrderCollectionService.java` | §2.18 流水带发起人；两个不是员工的标记收到一处 |

## §3 没做的，各自先要定什么

- **试算时也说现货不够、美业试算也说停售与限量**：见 §2.9「没有一起做的」。
- **订单取消后挂单回不回待取**：先定要不要回；回的话，时限重新算还是接着原来的 15 分钟。
- **秤码规则**：先定 [TDD-按码找商品](./TDD-按码找商品.md) §3 的五项，再定称重商品按什么单位和小数位计价（G02）。
- **配送指派相关**：不在这一件里，要先定的看 [TDD-自送配送任务指派](./TDD-自送配送任务指派.md)。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1、AC2 | `RegisterProductTest#registerCarriesTheSameSaleFactsAsTheMerchantList` | ✅ |
| AC3 | `MerchantGoodsViewTest` 整页那条（主码在前、箱码带数量、条码表只查一次）、`#without_a_store_the_counter_only_fields_stay_empty`；「停用的不在」由查询条件保证，没有连库验证 | ✅ |
| AC4 | 原有的 `HostStoreContextTest`，本篇没有改这一段代码 | 没重跑 |
| AC5 | `PosHoldOrderTest#theClaimSaysWhyItWasRefused`、`#puttingBackAHoldThatIsNoLongerMineSaysWhy`，试算、建单、旧现金入口的断言在原有各条里 | ✅ |
| AC6 | `PosHoldOrderTest#ticketsCarryWhenTheHoldAndTheClaimEnd` | ✅ |
| AC6 的 SQL | `PosHoldSchemaMysqlTest`（要真 MySQL；H2 没有 `DATE_ADD`，跑不了挂单的 SQL） | 只编译，没跑 |
| AC7 | `CancelReasonLimitTest` 四条 | ✅ |
| AC9 | `RegisterProductTest#registerCarriesTheSameSaleFactsAsTheMerchantList`、`#registerProjectionUsesStorePriceAndExcludesManagementFields`（字段名单） | ✅ |
| AC8 | `StaleUpdateConflictTest#presale_settings_saved_over_a_concurrent_sale_are_a_conflict`、`#merging_spec_values_over_a_concurrent_change_is_a_conflict`，修之前这两条是红的 | ✅ |
| AC10 | `CounterQuoteServiceTest#unsellableItemsRefuseTheQuoteAndNothingIsStored`（含挂单）、`SaleRestrictionBookTest#everyUnsellableItemIsListedTheSameWayForQuoteAndOrder`、`#refusalAsJson` | ✅ |
| AC11 | `SaleRestrictionBookTest#everyUnsellableItemIsListedTheSameWayForQuoteAndOrder`；试算与建单问同一处由 `SaleRestrictionCallSiteTest#counterQuote`、`#onlyTheBookRefuses` 守住 | ✅ |
| AC12 | 同上，B 分两行各 3 件、限量 5 | ✅ |
| AC13 | `CounterQuoteServiceTest#aClientOrderNoThatAlreadyBecameAnOrderIsNotRefusedByItsOwnSale` | ✅ |
| AC14 | `StoreOrderOneQuoteTest#theFullDetailListsEveryDiscountAndWhatEachLinePaid`、`#anOrderWithoutDiscountsHasNoDiscountLines` | ✅ |
| AC15 | `StoreOrderOneQuoteTest#theStoreOrderCarriesItsDiscountTotalAndLines` | ✅ |
| AC16 | `StoreOrderOneQuoteTest#ordersFromBeforeLeaveTheNewFieldsEmpty` | ✅ |
| AC17 | `ActivityRefusalTest` 七条（每条都核对给原因时求值为空）；`OrderBenefitPortTest#everyNamedActivityThatFailsSaysWhy`、`#theSmallerOrderActivityIsExclusive`、`#linesTakenByAnItemOffer`、`#repricedLinesAreNamedAsTheReason` | ✅ |
| AC18 | `OrderBenefitPortTest#occupyingSaysWhyToo`、`StoreOrderOneQuoteTest#theLastPieceGoneBetweenQuoteAndOrderIsRefused` | ✅ |
| AC19 | `OrderBenefitPortTest#theSmallerOrderActivityIsExclusive` | ✅ |
| AC20 | `RegisterShelvesTest`、`RegisterProductTest#registerProductsCarryTheirShelf` | ✅ |
| §2.13 | `FoodPrepayCounterCollectionTest#merchantDetailShowsTheFeeAndEveryCounterReceipt`、`#storeOrderLinesFallBackToTheDishName`，修之前这两条是红的 | ✅ H2 与 MySQL 9.7 |
| §2.13 顾客端与运营端 | `FoodPrepayCounterCollectionTest#customerAndPlatformSeeTheSameDue`，修之前是红的 | ✅ H2 |
| §2.14 | `TraditionalChineseTest`、`CouponBenefitTextTest`、`M6bCouponFlowTest#benefitTextFollowsTheRequestLanguage`、`BackendI18nParityTest#traditionalChineseEntriesMatchTheBase`，修之前都是红的 | ✅ |
| AC21 | `CollectOutcomeTest#aRecordedPartOfTheOrderIsFoundByItsKey`、`#eachShareAnswersForItself`、`#aReceiptWithoutAnOrderHasNoOrderPart` | ✅ |
| AC22 | `CollectOutcomeTest#anUnknownKeyTellsHowTheOrderStands` | ✅ |
| AC23 | `CollectOutcomeTest#aVoidedReceiptIsNotReportedAsRecorded`、`#aRefundedReceiptWasStillRecorded` | ✅ |
| AC24 | `CollectOutcomeTest#anotherStoresKeyLooksUnused`、`#aColleagueSeesItAndTheReceiptsOwnOrderWins`；`BizCollectOutcomeTest`（两个权限码、门店准入表）；`BizEndpointPermTest` 守住注解真的在 | ✅ |
| AC25 | `OnlineOrderDeskTest#fullNamesTheStaffInOneLookup` | ✅ |
| AC26 | `StoreOrderReceiptsTest#paymentLinesNameTheSameCollector`（直接跑 SQL，H2）、`StoreSalePaymentsTest#offlinePaymentsSayHowTheyWerePaid`、`OnlineOrderDeskTest#anOnlinePaymentHasNoCollector`、`#fullNamesTheStaffInOneLookup`（只查一次） | ✅ |
| AC27 | `StoreOrderByClientNoTest#theOrderIsFoundByTheNumberItWasCreatedWith`、`#paidAndCancelledOrdersAreStillFound` | ✅ |
| AC28 | `StoreOrderByClientNoTest#anotherStoreOrMerchantLooksUnused`；`BizStoreOrderOutcomeTest#notCreatedIsAnAnswerNotAnError` | ✅ |
| AC29 | `BizStoreOrderOutcomeTest#whoeverMayCreateOrdersMayAsk`、`#withNeitherPermissionItIsRefused`（经方法鉴权真的判）、`#theNumberHasTheSameShapeAsWhenCreating`、`#storeMembersAreAdmitted`；`BizEndpointPermTest` | ✅ |
| AC30 | `StoreOrderReceiptsTest#theCollectedLineSaysWhoStartedIt`（直接跑 SQL，H2） | ✅ |
| §2.13 退款的方式 | `StoreOrderMysqlTest#refundsOfACollectionStayOnTheLineOfItsPaymentMethod`、`#lateSuccessOfAnOnlineOrderRefundIsBookedFromThePush`，修之前都是红的 | ✅ MySQL 9.7 |
| §2.13 运营端两张详情 | `FoodPrepayCounterCollectionTest#bothOpsDetailsShowTheFeeTheDishAndHowItWasPaid`，没有改代码，钉住现状 | ✅ |
| §2.14 补 | `StoreEmployeeLoginFlowTest#platformRoleNamesFollowTheLanguage`，修之前是红的 | ✅ |

## §6 对账二 · 设计 → 实现

改到的文件与 §2 模块设计一致。另外：`SkuIdentityServiceImpl` 的条码转换并到 `SkuBarcodeBook#view`，两个接口的条码才是同一个写法；`counter-quote.openapi.json` 补了 `data.reason` 的说明；`docs/technical/reference/` 下三份对照表随新常量重出。

§2.9（2026-12-23）改到的文件与模块设计一致。`StoreOrderOneQuoteTest`、`StoreSalePlacementTest` 只跟着改了构造参数，钉住的金额一个没变。没有验证：真 MySQL 上两台收银机同时抢最后一件时清单是否列全（`SaleRestrictionMysqlTest` 没跑）、经 HTTP 的真实响应、与 Pocket 联调。

§2.10、§2.11（2026-12-23）改到的文件与模块设计一致。没有验证：两台收银机同时抢最后一份时 40035 的原因、经 HTTP 的真实响应、真 MySQL、与 Pocket 联调。

§2.12（2026-12-24）改到的文件与模块设计一致。没有验证：经 HTTP 的真实响应、真 MySQL、与 Pocket 联调。Pocket 要改成用这三个字段组成分类栏，改之前仍显示「其他」。

§2.15（2026-12-24）改到的文件与模块设计一致。没有验证：没权限时真的回 70006（单测只核对注解里的两个码）、真 MySQL、经 HTTP 的真实响应、与 Pocket 联调。

§2.16（2026-12-25）改到的文件与模块设计一致，另把 `StatusLogStore#params` 的入参由整行换成那一列的文字，运营端也用它。没有验证：真 MySQL、经 HTTP 的真实响应、与 Pocket 联调。

§2.17、§2.18（2026-12-25）改到的文件与模块设计一致。随新端点重出了网关接口清单、权限矩阵与对照表。编译与单测在 Spring Boot 4.2.1、框架 4.0.0-SNAPSHOT 下通过。没有验证：真 MySQL、经 HTTP 的真实响应、与 Pocket 联调。

§2.17 的权限同日改为「看单或建单有其一」：改 `BizStoreOrderController` 的注解，`BizEndpointPermTest` 把它移到「任一权限即可」那张表，重出权限矩阵、对照表与网关接口清单。单测里方法鉴权真的执行：只有建单权限能查，两个都没有回 70006。
