# TDD-建商品带门店预设税别

状态：已实现（只进 v2，没有上线）
关联需求：餐饮任务清单 2.49（用户第 95 项，2026-12-25）
创建：2026-12-25 · 最后更新：2026-12-25

店长没有设商品税别的权限，建好的菜没有税别，不能试算，也就上不了架。门店预设税别早就有（老板在发票设定里设），这次让新规格建出来就带上它。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | Given 门店设了预设税别 When 店长建商品 Then 新规格带上对应税别，可参加优惠为是，不用再设就能试算 | `GoodsSkuWriter` 写新规格的本市场行：`tax_class`、`promotion_eligible=1`、`version=1` |
| AC2 | Given 门店没设预设，或读不到发票设定 When 建商品 Then 商品照样存，税别留空，由老板设 | `GoodsTaxPreset` 返回空；读失败记一条警告 |
| AC3 | Given 一次保存里有旧规格也有新规格 When 保存 Then 只有新规格带税别；旧规格原来是空就还是空，设过的也不变 | 只在请求里没有 `skuNo` 的规格上填 |
| AC4 | Given 在售商品的草稿里加了规格 When 发布（免审直接发布，或运营过审换版） Then 新规格同样带税别 | `publishDraft`、`OpsGoodsAuditServiceImpl#audit` 也取预设，经 `GoodsDraftSwap` 传下去 |
| AC5 | 读发票库时不握着商品库连接 | 预设在商品事务开始之前读 |
| AC6 | 老板之后照旧能改这个规格的税别 | 对外版本从 1 起，税别接口的 `expectedVersion` 带 1 |

**不做**

- 已有但没税别的规格不回头补（主会话 2026-12-25 同意），由老板设。
- 店长不能自己选税别，写税别的权限不变。
- 老板改预设，已经建好的规格不跟着变。

**沿用现状的一条**：新规格默认可参加优惠。Pocket 现在写税别时，菜品（`DishData.kt:297`）与零售商品（`RemoteGoods.kt:82`）没有旧值都填「可参加」，这里只是改由后端填。美业的服务也走同一个保存入口，走试算的门店里新服务会参加自动活动；用户没有对美业单独表态，美业要「服务预设不参加」时另提。

**孤立项**：无。

## §1 现状与影响面

- 门店预设税别：发票库 `ivc_store_setting.default_tax_type`，经 `InvoicePort.storeSettings` 读。原来只在开单时给没税别的订单行用。
- 商品税别：`prd_sku.tax_class` 与 `promotion_eligible`，写在本市场那一行，两列都有才算设好（`GoodsPricingPolicyServiceImpl`）。没设好的规格试算回 `PRICING_OWNER_UNSUPPORTED`。
- 设好的规格版本号必须大于等于 1（`GoodsPricingPolicyFacts.freeze`），而新行原来是 0。只填税别不改版本，一试算就被拒。
- 会受影响：所有走 `POST /biz/goods/save` 与草稿发布的商品，零售、餐饮都是。
- 美业（2026-12-25 问过美业会话）：插件不直接写 `prd_sku`；服务、产品、次卡引用的商品都由零售商品页走 `POST /biz/goods/save` 建，所以也会带上。插件没有靠「税别为空」或「版本号为 0」判断的地方。
- 不走试算的门店零售单：原来建单时取门店预设，现在取建商品时存下的税别，订单行的 `invoice_data_source` 由门店默认变成商品。预设没改过时税别一样。
- 不受影响：没有新规格的编辑（不读发票库）、开单时给订单行补税别、税别接口。

## §2 方案

### 契约变更

- 端点：不加。`POST /biz/goods/save`、草稿发布、运营过审的请求与返回都不变；变的是新规格存下来就带税别，`GET` 税别接口对它不再回 10404，而是回版本 1。
- 库表、权限码、词条、配置项：都不动。
- 端上：Pocket 建菜后读到已有税别就跳过，不用改。发票设定页要每次都送出预设税别（现在选「应税」可能没送），由主会话转给 Pocket。

### 模块设计

| 动作 | 路径（`backend/` 下） | 说明 |
|---|---|---|
| 修改 | `shop-base/.../common/pricing/TaxClass.java` | 加 `ofTaxType`：发票口径换成商品口径，全仓只此一份 |
| 修改 | `shop-core/.../trade/policy/InvoiceReadinessPolicy.java` | `taxClass` 改为转调 `TaxClass.ofTaxType`。商品域不能依赖交易域，所以对照表下沉到共用层 |
| 新增 | `shop-core/.../product/service/impl/GoodsTaxPreset.java` | 事务外读门店预设 |
| 修改 | `shop-core/.../product/service/impl/MerchantGoodsEditServiceImpl.java` | `save`、`publishDraft` 先取预设再开事务 |
| 修改 | `shop-core/.../product/service/impl/OpsGoodsAuditServiceImpl.java` | `audit` 同上 |
| 修改 | `GoodsSaveEngine`、`GoodsDraftSwap`、`GoodsSkuWriter`、`GoodsSaveSupport`（同目录） | 把预设往下传；写新规格时填；归属门店的取法抽成一个方法共用 |

草稿取换版那一刻的预设，不是存草稿时的。门店取商品的归属门店，不看审核人的上下文：新商品是这次请求作用的店，已有商品看它自己的 `store_no`。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 跑过 |
|---|---|---|
| AC1 AC5 | `GoodsSaveTaxPresetFlowTest#newSkuTakesTheStorePreset`（三种税别，建完直接试算取税别）；整链 `FoodNewStoreNativeIT`（真发票库：老板设预设，建菜后直接点单收款） | ✓ |
| AC2 | `#withoutPresetTheTaxStaysEmpty` | ✓ |
| AC3 | `#onlyTheNewSkuIsFilled`、`#editingLeavesTheTaxAlone` | ✓ |
| AC4 AC5 | `#publishedDraftFillsTheNewSku`（运营过审换版、免审直接发布各一次） | ✓ |
| AC6 | `#ownerCanStillChangeIt` | ✓ |

店长写税别接口仍被拒，由 `BizEndpointPermTest` 的权限清单守着，这次没动。先跑过没改主代码的一次：6 条红 5 条，只有「没设预设就留空」是绿的。

**没验到的**：上表各条在 H2 与本机 MySQL 整链上跑，没连正式环境；没设发票库的部署只按「没有发票模块」留空处理，没单独测。首店上线前要看一眼 `ivc_store_setting.default_tax_type` 有没有值，空的话请老板存一次。

## §6 对账二 · 设计 → 实现

与 §2 的模块表一致，另有两处只动测试：

| 文件 | 说明 |
|---|---|
| `ProductOwnershipWriteBarrierTest` | 构造函数多两个参数 |
| `FoodNewStoreNativeIT` | 改成老板设预设、不再逐个规格设税别；查库存时「还没建档」改为接着等，去掉那次请求后第一家店会查得太早 |
