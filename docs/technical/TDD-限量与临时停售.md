# TDD-限量与临时停售

状态：零售部分已实现（2026-12-23 已合入 v2，未部署）；餐饮并入是第 2 步，未做
关联需求：`docs/technical/零售-任务清单.md` G04；出处 `泛零售-领域对象-商品域.md` 差距 D05、对象 GO-P20
创建：2026-12-23 · 最后更新：2026-12-23

门店能给一件商品（SKU）设「临时停售」或「今日限量」，能解除，到时刻自动失效，四条建单路径都拦得住。规则和计数放在门店交易库已有的 `prd_sales_quota`，每张单占了多少放在已有的 `prd_stock_lock`，不加新表。

## 验收标准

- AC1：Given 本店一个 SKU 设了停售 When 线上、柜台、行业按来源建单、渠道接单里任何一条要卖它 Then 拒绝，错误码 20038，带商品名；别的门店不受影响。
- AC2：Given 停售带了到期时刻 When 过了这个时刻 Then 不用任何任务就能卖；不带到期时刻的一直停到手动解除。
- AC3：Given 今日限量 10 件、已卖 8 件 When 一张单要 3 件 Then 拒绝，错误码 20039，带商品名与剩余 2；要 2 件则成功，剩余 0。
- AC4：Given 剩 1 件 When 两张单同时各买 1 件 Then 只有一张成功。
- AC5：Given 一张占了限量的单没付款就取消或超时关闭 Then 占用还回去，重复的取消事件不重复还。
- AC6：Given 离线卖出的单晚到 When 商品此刻停售或限量已满 Then 照收，按成交时刻那天的限量计数，可以超过总量。
- AC6a：Given 服务单里既有服务又有随单买的商品 When 商品停售或限量不够 Then 整张不建，回 20038、20039；停售、卖满的是服务时照收，只计数。
- AC7：Given 设了限量 When 改数量 Then 已卖的保留；改到低于已卖时剩余显示 0，不报错。
- AC8：Given 建单事务回滚 Then 限量计数与占用一起回滚。
- AC9：商家商品列表、商品详情、按码找商品的 SKU 上带「停售中」与「限量剩几件」。
- AC10：Given 从 V1 建出的库或停在上一版的存量库 When 跑模块迁移 Then 同店同 SKU 同类同日生效的规则至多一条，由唯一键保证。

不做：不迁存量数据；不改 Pocket、H5、运营端；不改售后退款；不建定时任务；餐饮这一轮不切过来（§2.8）。

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点（模块 / 接口 / 表） |
|---|---|---|
| AC1、AC3 | 四条路径都拦得住 | 端口 `SaleRestrictionPort#sell`、`#requireSellable`；四处调用见 §2.4 |
| AC2 | 到期自动失效 | 读的时候按时刻判：`starts_at <= 时刻 < expires_at` |
| AC4、AC8 | 不超卖、同进退 | `SaleRestrictionBook#sell`：带条件的 UPDATE，加入下单事务 |
| AC5 | 没付款就还 | `SaleRestrictionOrderConsumer` 消费 `STORE_ORDER_CANCELLED` |
| AC6 | 离线晚到 | 每行 `Line.enforce=false`、`Sale.soldAt=成交时刻` |
| AC6a | 同一张单按行分 | `StoreOrderServiceImpl#registerSale` 按 `StoreOrderIndustryPolicy#coreStock` 定每行的 `Line.enforce` |
| AC7 | 改数量 | `POST /biz/sale-restriction/limit/update` |
| AC9 | 读端带出来 | `GoodsVO.SkuVO`、`SkuCodeLookupPort.Item` 只加字段 |
| AC10 | 至多一条 | V16：`prd_sales_quota.active_key` 与唯一键 |

**孤立项**：没有。

## §1 现状（以代码为准，2026-12-23 重核）

### 1.1 存在哪

| 位置 | 表 | 谁写 | 谁读 |
|---|---|---|---|
| 宿主，门店交易库 | `prd_sales_quota` | 没有 | 没有；`SalesQuotaMapper` 生成后没人用 |
| 宿主，门店交易库 | `prd_stock_lock` | 库存锁，只写 `SELLABLE` 那一种 | 库存；`lock_type='QUOTA'`、`restriction_no`、`batch_no`、`claim_no` 是给限量占用留的列，没人写 |
| 餐饮插件，主库 | `fnb_sales_restriction` | `SalesRestrictionServiceImpl` | 菜单、报价、收银机离线快照（只带沽清） |
| 餐饮插件，主库 | `fnb_sales_quota_claim` | `SalesQuotaClaimServiceImpl` | 恢复作业 |

D05 说「表在、宿主没人用」是准的。它没写到的是：餐饮在自己的表里有一套完整的，而且与宿主这张表几乎逐列相同。

### 1.2 餐饮现在怎么做

- 设置：`POST /biz/x/food/stores/{storeNo}/sales-restrictions`，方式 `SOLD_OUT`、`QUOTA`、`PREORDER_LIMIT`，`CLEAR` 解除。带版本号、幂等键、操作日志，权限 `biz:goods`。
- 下单：先写批次，再占限量，受理后转成消耗，批次作废则释放。按「规则 + 批次」防重；占了没了结的由恢复作业补做。
- 到期：读的时候按时刻判，不改库里的状态。营业日按门店策略的切日分钟算。
- 停售时只回通用的冲突码，不带菜名；限量不足也不回剩几份。

**缺口**：餐饮的沽清只在餐饮自己的下单里查。同一个 SKU 从普通线上下单或柜台卖，拦不住。

### 1.3 是不是同一件事

是。两张表的列、方式、时间窗、已占与已售都一样，区别只在占用的单位（餐饮按批次，零售按订单）和切日口径，都能用参数表达。`数据库设计/04-餐饮78张表去向.tsv` 第 38、39 行早已定了去向：`fnb_sales_restriction → prd_sales_quota`，`fnb_sales_quota_claim → prd_stock_lock`。所以宿主按这个去向建，餐饮后续并进来，不另起一套。

### 1.4 端上怎么显示

| 端 | 现状 |
|---|---|
| Pocket | 餐饮有「已沽清」与剩几份，沽清支持离线草稿补传；零售注释写明「没有沽清，缺货只提示」 |
| H5（`checkout-h5`） | 只有结账与收款页，没有商品列表，没有沽清或停售的显示 |
| 运营端 | 没有门店限量或停售的页面 |

### 1.5 四条建单路径各在哪里校验可售

| 路径 | 可售校验 | 写单的事务 |
|---|---|---|
| 线上 | `OrderServiceImpl#split`（预览与下单共用） | `#doCreate` |
| 柜台、挂单转单、离线补传、行业结帐 | `StoreOrderServiceImpl#plan` | `#insert` |
| 行业按来源建单 | `IndustryOrderServiceImpl#guards` | `#persist` |
| 渠道接单 | `IndustryChannelOrderServiceImpl#eligibility`（准备与确认都调） | `IndustryChannelOrderCommitter#commit` |

`SellableKinds` 是只看种类的静态判断，可以放在事务外。限量要扣数，必须和写单在同一个事务里，所以挂在右边一列。商品句柄与交易句柄部署时必须绑同一个数据源名（`ModuleDataSources.PRODUCT` 的约定），端口实现加入下单事务，扣数和写单同进退。

## §2 方案

### 2.1 库表：只补键，不加表

`V16__sale_restriction_keys.sql`：

- `prd_sales_quota` 加生成列 `active_key`：生效中的行 = 方式 + 门店 + SKU + 营业日 + 来源 + 履约，解除后为空；唯一键 `uk_prd_sales_quota_active_key`。同一家店同一个 SKU 同一类规则至多一条在生效，并发设置时后到的撞键。
- `prd_sales_quota` 加索引（门店、SKU、状态）：下单和商品列表按它取。
- `prd_stock_lock` 加索引（批次号）：取消时按订单号找占用。现在只有「规则 + 批次」这个联合键，按批次号查用不上。
- 改几列注释：时间按 UTC 存；`batch_no` 零售放门店订单号；`status` 没有代码写 `EXPIRED`。

限量占用行的 `lock_no` 与 `fulfillment_ref` 必须留空。库存按这两列找自己的锁行，不看 `lock_type`，填了会把限量占用当成库存去扣和放。SKU 退役预检按 SKU 读全部锁行，只在意 `LOCKED` 与 `ALLOCATED`；零售的占用直接写 `CONFIRMED`，不会误拦。

### 2.2 规则与计数

| 规则 | `mode` | 时间窗 | 每店每 SKU |
|---|---|---|---|
| 停售 | `SOLD_OUT` | 设置时刻起，到指定时刻；不指定就一直停 | 一条 |
| 限量 | `QUOTA` | 设置时刻与当天零点取晚的，到次日零点 | 每个自然日一条 |

- 剩余 = 总量 − 已占 − 已售，小于 0 按 0。
- 限量最少 1 件；一件都不卖用停售。
- 再次设置改原来那一行；停售已过期的，等于重新开始。解除把状态改成 `CLEARED`，之后再设是新的一行，从 0 数。
- 状态、方式的取值在 `SaleRestrictions`，不写字面量。
- 时间用 `BusinessCalendar`，日界是业务时区零点。

### 2.3 下单登记

`SaleRestrictionPort`（`shop-base` 的 `spi.product`）：

| 方法 | 做什么 |
|---|---|
| `sell(Sale)` | 登记一张门店订单卖了什么。每行带 `enforce`：为真先判停售、再扣限量，不够就整张拒；为假只计数 |
| `requireSellable(storeNo, lines)` | 只读检查，不扣 |
| `release(storeOrderNo)` | 把这张单占的还回去；重复调用不重复还 |
| `states(storeNo, skuNos)` | 此刻的停售与剩余，给读端 |

扣数是一条带条件的 UPDATE（已占 + 已售 + 本次 ≤ 总量），改到 0 行就是不够，再加锁读一次剩余数回给调用方。同一 SKU 的多行先合并，按 SKU 排序后逐条扣，两张单不会互相等。先扣限量、后锁库存，四条路径同序。

不用「按订单行现算已售」：可重复读的快照看不到刚提交的单，会超卖。

### 2.4 四条路径各在哪里调

| 路径 | 调用点 | 方式 |
|---|---|---|
| 线上 | `OrderServiceImpl#doCreate`，锁库存之前，每张门店订单一次 | 拦 |
| 柜台试算（2026-12-23 补，含带挂单的） | `CounterQuoteServiceImpl#create`，算优惠之前 | 只读检查，拒掉的不出报价 |
| 柜台、挂单转单 | `StoreOrderServiceImpl#insert`，锁库存之前 | 拦 |
| 离线补传 | 同上 | 只计，按成交时刻 |
| 行业结帐，按门店现价：服务行 | 同上 | 只计：服务可能已经做完，不能因为停售收不了钱 |
| 行业结帐，按门店现价：随单买的实物行 | 同上 | 拦：东西还没交出去。哪些行是实物看 `StoreOrderIndustryPolicy#coreStock`，与锁库存同一个判断 |
| 行业结帐，行业自己报价 | 同上 | 不判不计：点单时已经由行业判过 |
| 行业按来源建单 | `IndustryOrderServiceImpl#persist` | 拦。来源声明了 `ownsSaleLimit` 的（现在只有餐饮）不判不扣：它送单时已按批次判过、占过 |
| 渠道接单 | `IndustryChannelOrderServiceImpl#prepare` 第一次准备时 | 只读检查，拒掉的不接 |
| 渠道接单 | `IndustryChannelOrderCommitter#commit` | 只计：平台已经成交 |

渠道是两处，因为能拒绝的时刻（准备）与成交的时刻（确认）不在一个事务里。

行业按来源建单时库存已在外面先占；登记不过，走现有的恢复流程放掉，与同一步的其他失败一样。

### 2.5 口径（都是暂定，按业务逻辑先定，等用户确认）

| # | 口径 | 理由 |
|---|---|---|
| K1 | 按门店 + SKU | 一店缺料不影响别店；大杯没了小杯还能卖 |
| K2 | 限量按自然日，日界是业务时区零点 | 零售没有切日概念；行业要营业日，自己传时间窗 |
| K3 | 从设定那一刻开始数，不倒算当天已卖 | 店员设限量时看的是手上还剩几件 |
| K4 | 下单就占；没付款就取消或超时的还回去 | 不占会让付款时才发现没货 |
| K5 | 付款之后退款的不还 | 限量代表当天能供多少，做出来退掉的不会变回一份；要多卖就把数量调高 |
| K6 | 可以改到低于已卖，剩余显示 0 | 店员的意思是「不再卖了」，报错只会挡住他 |
| K7 | 停售可以不带到期时刻 | 不知道什么时候到货很常见 |
| K8 | 离线照收，可以超限量 | 与离线对库存的口径一致：货已经拿走，钱已经收了 |
| K9 | 线上赠品不计入限量 | 赠品不够时会自动不送，不该因此挡住整张单 |
| K10 | 预约、预售单计入下单当天 | 限量管的是今天接多少 |

因为 K6、K8，「已占加已售不超过总量」只对拦的那几条路径成立，不能写成库里的约束。

### 2.6 接口（商家端）

门店取请求头 `X-Store-No`。契约：`docs/api/sale-restriction.openapi.json`。

| 接口 | 做什么 | 权限 |
|---|---|---|
| `GET /biz/sale-restriction/list` | 本店没过期的停售与限量，含之后几天的 | `biz:goods`、`biz:stock`、`biz:order:create` 有其一 |
| `POST /biz/sale-restriction/pause/update` | 设停售：`skuNo`、可选 `expiresAt`、`reason` | `biz:goods` |
| `POST /biz/sale-restriction/pause/cancel` | 解除停售；本来没停也成功 | `biz:goods` |
| `POST /biz/sale-restriction/limit/update` | 设限量：`skuNo`、`quantity`、可选 `businessDate`（默认今天）、`reason` | `biz:goods` |
| `POST /biz/sale-restriction/limit/cancel` | 解除某天的限量 | `biz:goods` |

不新增权限码。沿用现有权限码，所以主库没有新迁移。

错误码：

| 码 | 名字 | 文案参数 | `data` |
|---|---|---|---|
| 20038 | `GOODS_SALE_PAUSED` | 商品名 | `skuNo`、`title`、`unsellable` |
| 20039 | `GOODS_SALE_LIMIT_SHORT` | 商品名、剩余数 | `skuNo`、`title`、`left`、`unsellable` |

`unsellable` 列出这一单里全部卖不了的商品（2026-12-23 补），结构与口径见 [TDD-收银读端补字段与小修](TDD-收银读端补字段与小修.md) §2.9。

### 2.7 读端

`GoodsVO.SkuVO` 与 `SkuCodeLookupPort.Item` 加两个字段：`salePaused`（停售中为真）、`saleLimitLeft`（没有限量为空）。只在商家侧带值，带着门店才有。

各端以后要改什么：

| 端 | 要改 |
|---|---|
| Pocket | 商品列表与扫码结果显示「停售中」「剩 N 件」；商品页加设停售、设限量；收 20038、20039 时在购物车标出那一件；离线卖不拦 |
| Pocket 美业服务单 | 已做：加停售的商品当场提示（20038）；结账被拒时按 `GOODS_SALE_PAUSED`、`GOODS_SALE_LIMIT_SHORT` 提示撤掉或减量 |
| H5 | 结账页收 20038、20039 时说清是哪件、剩几件。买家侧商品详情现在不带这两个字段，买家要到下单才知道，做买家商品页时一起加 |
| 运营端 | 不需要；这是门店自己的事 |

### 2.8 餐饮并入：第 2 步

应该合，这一轮没有合。原因：

1. 餐饮的规则与占用在主库的事务里写，宿主在门店交易库。直接换过去，批次受理和限量消耗会变成两个库，中间断掉要有补偿；现有恢复作业只认自己的占用表。
2. 不迁数据就切代码，正在生效的沽清会全部消失，已沽清的菜会重新能卖。迁数据要停写窗口，这次不执行。
3. 餐饮支持单独部署，端口还要一套内部接口。

第 2 步要做的：

- 端口加「占用 / 转消耗 / 释放」三段，占用单位由调用方给，来源与履约范围作为参数。库里的列都已经有。
- `SalesRestrictionServiceImpl`、`SalesQuotaClaimServiceImpl` 改成调端口，两张 `fnb_` 表停写；餐饮接口与报文不变。
- 防重复计：餐饮点单已按批次占过，同一批次再经行业按来源建单时跳过。**已做（2026-12-23）**：来源声明加 `ownsSaleLimit`，餐饮为真。取消时零售的释放按门店单号找占用，餐饮的占用记的是批次号，找不到就什么都不做，由餐饮自己放。
- 渠道接单（`IndustryChannelOrderCommitter#commit`）对餐饮同样会多计一次。外卖平台现在关着，还没改。
- 宿主的停售对餐饮点单也生效，缺口（§1.2）随之补上。在那之前两边互不知道：在餐饮里设的沽清拦不住零售这几条路径，在零售里设的停售拦不住餐饮自己的点单。

迁移语句（**不执行**，停写窗口内由人跑，两库在同一实例）：

```sql
INSERT INTO n_trade_full.prd_sales_quota
  (tenant_no, entity_no, restriction_no, store_no, sku_no, mode, business_date, starts_at, expires_at,
   quota_qty, reserved_qty, consumed_qty, order_source, fulfillment, status, reason, version, created_by, updated_by)
SELECT tenant_no, entity_no, restriction_no, store_no, sku_no, mode, business_date, starts_at, expires_at,
   quota_qty, reserved_qty, consumed_qty, order_source, fulfillment, status, reason, version, created_by, updated_by
FROM <主库>.fnb_sales_restriction
WHERE deleted = 0 AND status = 'ACTIVE' AND (expires_at IS NULL OR expires_at > UTC_TIMESTAMP(3));
```

占用只迁还没了结的，列对应关系在写第 2 步时按当时的代码核。

### 2.9 计划

| # | 任务 | 验证 |
|---|---|---|
| 1 | 规则与计数：`SaleRestrictions`、`SaleRestrictionBook` | `SaleRestrictionBookTest` |
| 2 | 设置与查询：`SaleRestrictionServiceImpl`、控制器 | `SaleRestrictionServiceImplTest` |
| 3 | 取消事件：`SaleRestrictionOrderConsumer` | `SaleRestrictionOrderConsumerTest` |
| 4 | 四条路径接上 | `StoreOrderServiceImplIndustryCallerTest`、`IndustryChannelGoodsKindTest` 加用例；线上与行业按来源建单手工装配不起来，用 `SaleRestrictionCallSiteTest` 按源码核 |
| 5 | 读端字段 | `MerchantGoodsViewTest` |
| 6 | V16、设计 DDL、字段文档、测试建表脚本、契约 | URL 闸门、生成文档闸门 |

## §3 存量

`prd_sales_quota` 没有写入方，`active_key` 对已有行直接生效。正式库若有手工写进去的重复生效行，加唯一键会失败，上线前先跑：

```sql
SELECT mode, store_no, sku_no, business_date, COUNT(*) FROM prd_sales_quota
WHERE status = 'ACTIVE' AND deleted = 0 GROUP BY 1, 2, 3, 4 HAVING COUNT(*) > 1;
```

有结果就先人工解除多余的。回滚：旧代码不读这两张表的新列，直接退包即可。

## §4 对账二 · 设计 → 代码

| 设计 | 代码 |
|---|---|
| §2.1 | `backend/shop-core/src/main/resources/db/n_trade/V16__sale_restriction_keys.sql` |
| §2.2 | `product/policy/SaleRestrictions`、`product/service/impl/SaleRestrictionServiceImpl` |
| §2.3 | `spi/product/SaleRestrictionPort`、`product/port/SaleRestrictionBook` |
| §2.4 | 上表列出的五个方法 |
| §2.5 K4 | `product/event/SaleRestrictionOrderConsumer` |
| §2.6 | `product/api/biz/BizSaleRestrictionController`、`ErrorCode` |
| §2.7 | `GoodsVO.SkuVO`、`MerchantGoodsView`、`SkuCodeLookupPortImpl` |

## §5 对账三 · 验收 → 测试

| AC | 测试 | 跑没跑 |
|---|---|---|
| AC1–AC3、AC6、AC7 | `SaleRestrictionBookTest`、`SaleRestrictionServiceImplTest`、四条路径的单元测试类 | 见 §6 |
| AC4、AC8、AC10 | `SaleRestrictionMysqlTest`（真 MySQL，十个连接并发）、`TradeSchemaMysqlTest`（空库与存量库结构一致） | 没跑，留到统一完整测试 |
| AC6a | `SaleRestrictionBookTest#eachLineDecidesWhetherItCanStillBeRefused`、`StoreOrderServiceImplIndustryCallerTest#saleRestrictionsFollowWhoStillCanRefuse` | 见 §6 |
| AC5 | `SaleRestrictionOrderConsumerTest`、`SaleRestrictionBookTest` | 见 §6 |
| AC9 | `MerchantGoodsViewTest` | 见 §6 |

## §6 结果

2026-12-23，本机：

| 测试类 | 结果 |
|---|---|
| `SaleRestrictionBookTest` | 11 个通过；真 SQL 跑在内存库（H2）上，不含并发 |
| `SaleRestrictionServiceImplTest` | 6 个通过 |
| `SaleRestrictionOrderConsumerTest` | 1 个通过 |
| `SaleRestrictionCallSiteTest` | 4 个通过；按源码核调用位置，不是跑出来的行为 |
| `StoreOrderServiceImplIndustryCallerTest` | 10 个通过 |
| `IndustryChannelGoodsKindTest` | 7 个通过 |
| `MerchantGoodsViewTest` | 1 个通过 |
| `BizEndpointPermTest` | 13 个通过 |

写好没跑，留到统一完整测试：`SaleRestrictionMysqlTest`、`TradeSchemaMysqlTest`（加了 V16 断言）。V16 还没有在真 MySQL 上执行过。

没验证：线上与行业按来源建单两条路径的真实下单；接口经 HTTP 的调用。这两项要等带全量上下文的场景测试。
