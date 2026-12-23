# TDD-按码找商品

状态：已实现，未合入
关联需求：`docs/technical/零售-任务清单.md` G01；出处 `泛零售-领域对象-商品域.md` 差距 D01、D02
创建：2026-12-23 · 最后更新：2026-12-23

给一个码和一家门店，回答「这是哪件商品的哪个规格、在这家店卖多少钱、能不能卖、一个码代表几件」。同时让一个 SKU 能有多个条码：单品码、箱码、供应商换包装后的新码。

## 验收标准

- AC1：Given 一个 SKU 有主码、副码和箱码 When 用其中任意一个码查 Then 都找到这个 SKU，并带回包装层级与换算数量（单品码是 1，箱码是绑定时填的数）。
- AC2：Given 一个码 When 它是条码、商家货号或 SKU 编号 Then 同一个接口都认得，并说明认出的是哪一种。
- AC3：Given 查不到、对上多个、商品不在这家店卖 When 查码 Then 分别回 `NOT_FOUND`、`MULTIPLE`、`NOT_SOLD_HERE`，都是正常响应，不是错误码。
- AC4：Given 同一主体两家店各卖一件同码的商品 When 在 A 店查 Then 只看到 A 店那件；只有别家店有的码回 `NOT_SOLD_HERE` 且不带商品。
- AC5：查码返回的售价、库存、在售状态与收银商品列表（`/biz/register/products`）一致。
- AC6：Given 任一条写入路径（建品、编辑、草稿换版、批量导入、绑定、解绑、设主码） When 写完 Then `prd_sku.barcode` 等于 `prd_sku_barcode` 里的在用主码，没有主码时为空。
- AC7：Given 本店另一件商品正在用这个码 When 绑定、导入、保存商品 Then 拒绝并说明是哪个码；Given 码没有改 When 保存 Then 不因存量重复被拦。
- AC8：Given 重复提交同一个绑定或解绑 Then 都是成功。
- AC9：Given 存量库 `prd_sku.barcode` 已有值 When 跑模块迁移 Then 每个 SKU 有一行主码；空库同样能建出来。
- AC10：主代码里写 `prd_sku.barcode` 与 `prd_sku_barcode` 的地方由约束测试守住，新增写入点会变红。

不做：不解析秤码（§3 只写建议与待定项）；不改渠道来单、收银下单、库存数量；不改 Pocket、b-app 页面；不改 `/biz/inventory/items/by-barcode`。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点（模块 / 接口 / 表） |
|---|---|---|
| AC1、AC2、AC3、AC4、AC5 | 一个读端口加一个读接口 | `SkuCodeLookupPort`、`SkuCodeLookupPortImpl`；`GET /biz/sku-identity/lookup` |
| AC1、AC8 | 绑定、解绑、设主码 | `SkuIdentityService`；`POST /biz/sku-identity/barcode`、`…/barcode/delete`、`…/barcode/primary/update`；`GET …/barcode/list` |
| AC6 | 两处怎么保持一致 | `SkuBarcodeBook` |
| AC7 | 一家店里一个码只对一件商品 | `SkuBarcodeBook#requireFree`；错误码 `GOODS_BARCODE_TAKEN` |
| AC9 | 存量数据 | `db/n_trade/V13__sku_barcode_per_sku.sql` |
| AC10 | 一处写 | `SkuBarcodeSingleWriterTest` |

**孤立项**：没有。

## §1 现状与影响面

以代码为准重核的结果。

| 差距 | 结论 | 说明 |
|---|---|---|
| D01 多条码表没人用 | 属实，写入方说漏了 | `prd_sku_barcode` 有实体和 Mapper，没有一处读写。写 `prd_sku.barcode` 的不止绑定接口，还有建品与编辑（`GoodsSkuWriter`）和批量导入（`SkuIdentityServiceImpl`），后两条不查条码重复 |
| D02 没有按码找商品 | 商品域属实 | 库存侧有 `GET /biz/inventory/items/by-barcode`：要库存权限，只认主条码，只回库存余额，没有售价与在售状态。`/biz/spu-std` 按条码搜的是平台标准品，不是商家的 SKU |

- **货号**：商家自编码在 `prd_sku.merchant_sku_code`（同一主体内唯一），SKU 编号在 `prd_sku.sku_no`。没条码的商品，Pocket 用 SKU 编号当码，价签上印的也是它。
- **一个 SKU 多行**：`prd_sku` 按市场分行，识别信息以本市场那一行为准。
- **商品属于门店**（ADR-031）：`prd_goods.store_no`。同一主体两家店卖同一瓶水，是两件商品、两个 SKU、同一个国际码。
- **收银现在怎么按码找**：`/biz/register/products` 整页下发，Pocket 在本机商品表里按码匹配；找不到就提示查无此码。
- **秤码**：后端没有约定。Pocket 的 `BarcodeRules` 认 18 位称重码，见 §3。
- **渠道来单**：餐饮渠道单直接带 `skuNo`。`chn_resource_mapping` 有实体没有业务代码读写；`PRD-统一销售渠道接入` AC05 写明「名称和条码不作猜测映射」。所以渠道不会自动按码对商品，这个端口可以给「人工配对时先按码找候选」用。

会被改到的：绑定、导入、保存商品三条写入路径。明确不受影响的：`SkuUpserted` 事件的形状（仍只带主条码）、库存侧投影、收银商品列表、网关路由（`/biz/sku-identity/**` 已登记）。

## §2 方案

### 2.1 表结构：唯一键改成按 SKU

`prd_sku_barcode` 的列够用，不加列。但现有唯一键是「主体 + 条码」，与商品属于门店冲突：第二家店的同码商品存不进去，而现在保存商品是允许的。所以迁移 **`V13__sku_barcode_per_sku.sql`**（带 DDL，交易库模块 Flyway）做两件事：

1. 唯一键从 `(entity_no, barcode)` 改为 `(sku_no, barcode)`，另建普通索引 `(entity_no, barcode)` 给查码用。
2. 把 `prd_sku.barcode` 的存量回填成主码。每个 SKU 取编号最小的在用行，那是写入时最先落的本市场行。

「一家店里一个码只对一件商品」由应用在码变化时检查。两个人同时把同一个码绑到两件商品，都会成功，之后查码回 `MULTIPLE`，解绑其中一个即可；不为它加锁。

### 2.2 写入：以条码表为准，主条码是冗余

`prd_sku_barcode` 是事实。`prd_sku.barcode` 只存在用主码，给列表、快照和库存投影用。两张表的写入都走 `SkuBarcodeBook`：

| 动作 | 条码表 | `prd_sku.barcode` |
|---|---|---|
| 建品、编辑、导入改了条码 | 旧主码停用，新码成为主码 | 新码 |
| 编辑清空、导入写 `-` | 主码停用，副码保留 | 空 |
| 绑定，设为主码 | 新码成为主码，旧主码降为副码 | 新码 |
| 绑定，不设主码 | 加一行副码 | 不变 |
| 设主码 | 目标升为主码，旧主码降为副码 | 目标码 |
| 解绑副码 | 停用 | 不变 |
| 解绑主码 | 停用，不自动挑下一个 | 空 |

- 编辑里改码按「填错了，改正」处理，所以旧码停用；绑定是「又多了一个码」，所以旧码保留。
- 主码只能是单品码：库存投影与价签都按一件算。
- 停用用 `status = DISABLED`，不删行；重新绑定时复用那一行。
- SKU 退役后不改它的码：查码与查重都只认还在的 SKU 与商品。
- 码没有改就不查重，存量里已经重复的商品仍能改标题、改价。

### 2.3 查码的规则

1. 在本主体内按三种方式找：在用条码、商家货号、SKU 编号。同一个 SKU 被多种方式命中只算一次，按条码、货号、SKU 编号的顺序取第一种。
2. 只留本店的商品；没有归属门店的老商品算每家店都有。
3. 其中有在售的，就只看在售的。

| 结果 `result` | 什么时候 | `items` |
|---|---|---|
| `FOUND` | 恰好一个在售 | 那一个 |
| `MULTIPLE` | 两个以上在售 | 全部，条码命中的排前面，由收银员挑 |
| `NOT_SOLD_HERE` | 主体里有，但本店没有在售的 | 本店的未在售商品（收货、盘点可用）；只有别家店有时为空 |
| `NOT_FOUND` | 主体里没有 | 空 |

售价取本店门店价，没有门店价取 SKU 价，与收银商品列表同一处读法（`GoodsDetailReader`）。它是目录价；会员价、活动、整单优惠仍由 `/biz/store-order/quote/create` 算。

### 契约变更

- **端点**

| 方法与路径 | 权限 | 说明 |
|---|---|---|
| `GET /biz/sku-identity/lookup?code=` | 本店成员，且有 `biz:order:create`、`biz:goods`、`biz:stock` 之一 | 新增。`X-Store-No` 必填 |
| `GET /biz/sku-identity/barcode/list?skuNo=` | `biz:goods` | 新增。一个 SKU 的在用条码，主码在前 |
| `POST /biz/sku-identity/barcode` | `biz:goods`（不变） | 请求体新增可选 `barcodeType`、`packLevel`、`packQty`、`primary`。都不传时与原来一样成为主码，区别是旧主码保留为副码 |
| `POST /biz/sku-identity/barcode/delete` | `biz:goods` | 新增。解绑 |
| `POST /biz/sku-identity/barcode/primary/update` | `biz:goods` | 新增。设主码 |

- **库表**：V13，见 2.1。
- **权限码**：不新增。权限写在接口注解上，不走 `@apiActionGuard`，所以不需要平台库登记迁移。
- **错误码**：新增 `GOODS_BARCODE_TAKEN`（80025，中、英、阿三语），保存商品时用。绑定接口撞码仍回 `CONFLICT`，契约不变。
- **行为变化**：保存商品、导入时把条码改成本店另一件商品正在用的码，以前静默成功，现在拒绝。绑定的查重范围从整个主体收窄到本店。

查码返回：

```json
{"code":"14710088000014","result":"FOUND","items":[{
  "codeKind":"BARCODE","barcodeType":"ITF14","packLevel":"CASE","packQty":24,"primary":false,
  "skuNo":"SKU1","goodsNo":"G1","title":"矿泉水","cover":"…","type":"NORMAL","optionValues":[],
  "saleUnit":"瓶","weighed":false,"price":2000,"stock":96,"onSale":true,"status":"ON_SALE"}]}
```

`price` 是一个 SKU 计量单位的价；箱码的金额由调用方按 `packQty` 加购后得出。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-core/…/db/n_trade/V13__sku_barcode_per_sku.sql` | 唯一键与回填 |
| 新增 | `backend/shop-base/…/spi/product/SkuCodeLookupPort.java` | 端口与返回结构 |
| 新增 | `backend/shop-core/…/product/port/SkuCodeLookupPortImpl.java` | 查码 |
| 新增 | `backend/shop-core/…/product/api/biz/BizSkuBarcodeController.java` | 查码、条码列表、解绑、设主码 |
| 新增 | `backend/shop-core/…/product/service/impl/SkuBarcodeBook.java` | 条码表唯一写入点、查重 |
| 新增 | `backend/shop-core/…/product/mapper/SkuBarcodeSqlMapper.java` | 码 → 在用的 SKU 与归属门店 |
| 新增 | `backend/shop-core/…/product/policy/SkuBarcodes.java` | 状态、包装层级、码制、来源的常量 |
| 修改 | `SkuIdentityService`、`SkuIdentityServiceImpl`、`BizSkuIdentityController` | 绑定扩字段、解绑、设主码、列表、导入查重 |
| 修改 | `GoodsSkuWriter`、`GoodsSaveEngine` | 保存后同步条码表；草稿提交时先查重 |
| 修改 | `ErrorCode` 与三份 `messages*.properties` | 80025 |
| 修改 | `scripts/gen-retail-ddl.py`、`ddl/`、`ddl-target/`、字段文档、四份测试建表脚本 | 唯一键 |
| 新增 | `docs/api/sku-code.openapi.json`、`docs/api/backend-ui-delivery-sku-code.json` | 契约与「端上待接」登记 |

## §3 秤码：建议与待定，本篇不实现

Pocket 已有一种 18 位称重码：`2` + 商品码 6 位 + 金额 5 位（元）+ 重量 5 位（克）+ 校验 1 位。建议后端就按它解析：先判秤码，再用商品码找 SKU，返回里加 `codeKind = SCALE` 和 `scaleWeightGram`、`scaleAmount` 两个字段。现有字段不变，所以是只增。

要用户定的：

1. 前缀与总位数：只认 18 位，还是也认市面常见的 13 位（`2` + 商品码 + 金额或重量 5 位 + 校验）。
2. 13 位时后 5 位是金额还是重量，按门店配置还是全平台一种。
3. 商品码对什么：建议对 `prd_sku_barcode.barcode_type = PLU` 的码。Pocket 现在是拿后 4 位比 SKU 编号的结尾，可能撞。
4. 金额与重量不一致时信哪个：建议信重量，按本店现价重算。
5. 金额单位：18 位码里是元，台湾没有小数，其他币别要不要小数。

## §4 别的端怎么接

- **Pocket 收银**：先在本机商品表按码找，找不到再调查码接口，联网时能认出副码、箱码和没翻到的商品。`packQty` 大于 1 就按数量加购；`MULTIPLE` 弹出选择；`NOT_SOLD_HERE` 与 `NOT_FOUND` 分开提示。价签上补成 13 位的店内码，先用现有规则还原再查。离线时本机仍只认主条码，要离线认副码得让商品快照带上全部条码，是另一件事。
- **Pocket 商品编辑**：用列表、绑定、解绑、设主码四个接口做「多条码」一栏。
- **渠道**：注入 `SkuCodeLookupPort`，在配对页按外部条码找候选，由人确认；不自动写映射。
- **外部数据导入**：直接往 `prd_sku` 灌数据的脚本（如 `scripts/migrate-product-to-n-trade.py`）不经过服务，灌完要按 V13 的回填语句补一次，否则按码找不到。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `SkuCodeLookupFlowTest#everyCodeOfASkuFindsIt` | ✅ |
| AC2 | 同上 `#barcodeItemCodeAndSkuNoShareOneEntry`、`#theSameSkuHitTwiceIsOneMatch` | ✅ |
| AC3 | `#missesOffShelfAndAmbiguityHaveTheirOwnOutcome` | ✅ |
| AC4 | `#eachStoreSeesItsOwnGoods`、`#anotherMerchantsCodeIsNotFound` | ✅ |
| AC5 | `#priceAndStockMatchTheRegisterList` | ✅ |
| AC6 | `#everyWritePathKeepsBothPlacesTheSame`、`#publishingADraftMovesBothPlaces`、`#aCodeCanMoveBetweenSkusInOneSave` | ✅ |
| AC7 | `#aCodeInUseHereIsRefusedEverywhere`、`#aDraftIsCheckedWhenSaved`、`#duplicateCodesInsideOneFileAreReported` | ✅ |
| AC8 | `#bindingAndUnbindingAreIdempotent` | ✅ |
| AC9 | `TradeSchemaMysqlTest`（真 MySQL：空库与存量库建出的表逐项相同，回填结果逐行核对） | ✅ |
| AC10 | `SkuBarcodeSingleWriterTest` | ✅ |
| 入参 | `SkuCodeLookupFlowTest#invalidBindingsAreRefused` | ✅ |
| 权限登记 | `BizEndpointPermTest`、`BizResourceIndexTest` | ✅ |

流程测试默认跑在 H2 上；另用 `SHOP_TEST_DB=mysql` 在真 MySQL 9.7 上跑过 `SkuCodeLookupFlowTest` 15 条、`SkuIdentityImportFlowTest` 9 条和 `MapperSqlPrepareMysqlTest`，都过。条码只有大小写不同的情形（H2 分、MySQL 不分）没有专门的用例。

相关测试改动前 404 条：380 过、14 红、10 跳过。改动后 420 条：396 过、14 红、10 跳过，14 条红与改动前是同一批，没有新增红。多出的 16 条是本篇新加的。`BizResourceIndexTest` 的「留给方法判」名单补了查码接口：它要核对请求头里的门店，网关提前判不了，和 `/biz/register/products` 一样；补名单之前它是红的，补完单独重跑通过，上面的数字已计入。

## §6 对账二 · 设计 → 实现

改到的文件与 §2 模块设计一致，另有生成物随之重出：`docs/api/网关接口清单*.md`、`docs/technical/reference/` 下七份对照表、`docs/technical/README.md`。

### 偏差与留意

- **草稿覆盖绑定**：在售商品改动先存草稿。草稿保存之后、换版之前又绑了新主码，换版时按草稿里的条码写回，新绑的那个会被停用。以前也是整列覆盖，本篇没有改这个先后关系。
- **并发**：同一家店两个人同时把同一个码绑到两件商品，都会成功，查码回 `MULTIPLE`。
- **UPC**：有的扫码枪把 12 位 UPC 补成 13 位（前面加 0）。服务端按原样比，不做互认。
- **EAN-8**：码制列没有这个取值，绑定时不填 `barcodeType` 即可，不影响查码。
- **迁移编号**：V11（集单、求团、专题）与 V12（储值）在会员营销那边的分支上，本篇用 V13。没有开乱序执行，V11、V12 要先于或同时于 V13 上到同一个库。
- **上线**：V13 带 DDL。换包后由模块 Flyway 执行，库账号要有建索引的权限。
