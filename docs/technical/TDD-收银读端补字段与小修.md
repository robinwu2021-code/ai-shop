# TDD-收银读端补字段与小修

状态：已实现（2026-12-23 已合入 v2，未部署；§2.8 同日补，待合入）
关联需求：[零售-任务清单](./零售-任务清单.md)；Pocket 仓库的 `docs/NearShop-Pocket按码找商品-2026-12-23.md` §10、`NearShop-Pocket停售与限量-2026-12-23.md` §11、`NearShop-Pocket挂单按报价建单-2026-12-23.md` §10
创建：2026-12-23 · 最后更新：2026-12-23

Pocket 把收银接到服务端后列出的几条读端小项，加上合入核对时记下的两处小缺陷。只加返回字段、收紧两处入参长度、修并发丢改；不加接口、迁移、权限码、错误码。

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

不受影响的：挂单的状态机与租约长度、限量的扣数、建单与算价的类、b-app 与 H5 的请求。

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

### 契约变更

- **端点**：没有新增。`/biz/register/products`、`/biz/goods`、`/biz/goods/detail` 与三个挂单接口只加返回字段；10409 的 `data` 多了 `reason`；两个取消入口的 `reason` 上限变小。
- **库表、迁移、权限码、词条、配置项**：没有。
- **接口文档**：新增 `docs/api/register.openapi.json`；`store-order.openapi.json` 的取消原因上限跟着改。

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

## §3 没做的，各自先要定什么

- **试算时带回哪些行卖不了**：要改算价的类，另一件正在改。先定试算遇到停售、限量不够时是照算并标出来，还是拒绝。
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

## §6 对账二 · 设计 → 实现

改到的文件与 §2 模块设计一致。另外：`SkuIdentityServiceImpl` 的条码转换并到 `SkuBarcodeBook#view`，两个接口的条码才是同一个写法；`counter-quote.openapi.json` 补了 `data.reason` 的说明；`docs/technical/reference/` 下三份对照表随新常量重出。
