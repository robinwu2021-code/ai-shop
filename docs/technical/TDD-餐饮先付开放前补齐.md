# TDD-餐饮先付开放前补齐（T12）

状态：已实现
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 的 T12、[先付后吃流程核对](design/餐饮先付后吃-流程核对-2026-12-22.md) G1–G10
上游设计：[TDD-餐饮先付堂食](TDD-餐饮先付堂食.md)、[TDD-餐饮付款后退菜退款](TDD-餐饮付款后退菜退款.md)
创建：2026-12-22 · 最后更新：2026-12-22

档位 1：两个新端点，几处返回加可空字段，一个内部端点。不动库表。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 登录顾客扫桌码，带着会话能下先付堂食单；没登录、带别人的登录身份、其他履约方式照旧拒 | 零售 `IndustryOrderServiceImpl#validate`；`DiningOrderServiceImpl#customerPlace` |
| AC2 | 同桌一人建车，另一人提交，也能下单 | `customerPlace` 按提交人的会话取价格依据 |
| AC3 | 店员能撤掉代客开的未付先付单；别店的单撤不了；已付的不撤 | `IndustryOrderPort#cancelUnpaidForStore` |
| AC4 | 店员先付单建单结果不明时能恢复 | `IndustryOrderServiceImpl#queryOriginal`、`#recoverOriginal` |
| AC5 | 自提先付单撤单或超时后，批次作废、限量放回 | `DiningOrderServiceImpl`、`OrderBatchMapper` |
| AC6 | 先付店的店员能开外带单，当面收款后进厨房 | `DiningOrderServiceImpl#staffPlace`、零售 `placeForStore` |
| AC7 | 先付店的菜单不出现套餐和加料；必选项因此选不了的菜整道不出现；后付店不变 | `CatalogServiceImpl#readAt` |
| AC8 | 平台能给一家店打开或关掉先付，别的店不变；关掉后新单不能先付，已付的照常完成 | `/ops/x/food/store-capability/*` |
| AC9 | 商家改门店设定时，不会把平台打开的开关清掉，也不能自己打开 | `StoreOperationServiceImpl#publish` |
| AC10 | 批次列表与详情看得到桌号、金额、菜品 | `DiningBatchSummaryVO`、`DiningOrderBatchVO` |

**孤立项**：无。
**这次不做**：先付外送、只收现金的先付店、没登录的先付。ops-web 页面后来已补。宿主端整链测试（F5）后来已补，见 §7。

## §1 现状与影响面

- 先付的代码大半已有，但零售拒收会话凭证，顾客扫桌码走不到付款；店员撤单要求操作人是顾客本人，也走不通。
- 餐饮这边的测试用零售替身，所以没发现。这次零售的改动都用真的零售实现测。
- 独立部署时，餐饮调零售的那一层连顾客撤未付单都没接，一起补上。

**不受影响**：后付堂食、配送、已付的先付单、T10 的退菜退款。
**所有门店都没打开先付堂食**，这次也不替任何门店打开。

## §2 方案

### 契约变更

| 端点 | 权限 | 说明 |
|---|---|---|
| `POST /ops/x/food/store-capability/get` | `SYSTEM_INDUSTRY_READ` | 新增。入参 `entityNo`、`storeNo` |
| `POST /ops/x/food/store-capability/update` | `SYSTEM_INDUSTRY_UPDATE`，要 `Idempotency-Key` | 新增。入参再加 `prepayDineIn`、`prepayDiningMinutes`（1–1440）、`postpayDeferRetailOrder`、`version` |
| `POST /biz/x/food/batch/create` | 不变 | 先付店可以送外带车；不收 `tableNo` |
| `POST /biz/x/food/batch/list`、`/get`，顾客端批次返回 | 不变 | 多 `tableNo`、`items[{title, quantity}]`；列表另多 `quotedAmountMinor`、`currency`，是下单时的金额，不是还欠多少。没有就不带 |
| `POST /biz/x/food/batch/get`（店员） | 不变 | 每道菜再多 `foodLineNo`、`goodsNo`、`skuNo`、`options`、`kitchenStatus`，取值同 `check/lines`；申请退菜用 `foodLineNo`。还没受理的批次、列表与顾客端没有这几项 |

两个平台端点都返回当前三项设定、商家设的 `payPolicy`（只读）与 `version`。门店还没有营业设定时回 404：时区、日切这些要商家先设，平台不代填。

**错误码、权限码、库表、配置**：不变。能力仍存在 `ind_store_policy.capabilities`。
**内部接口**：`/internal/trade/industry-orders` 增加顾客撤未付与店员撤未付；餐饮内部增加平台保存能力（`/internal/food/store-policy/trading-options/save`）。

### 零售：谁能带会话

`place`、`cancel` 照旧，先付带会话一律拒。只有 `placeForService` 且同时满足下面几条才放行：

- 履约是堂食，付款方式是先付；
- 不是店员，也不是散客；
- 会话里的登录顾客就是下单人。

### 店员撤单

新方法按门店核对订单归属，只收先付、待付的单，复用现有关单，关完再读一次。读到已付就按已付处理，不作废批次。
餐饮按批次的操作人身份选择：顾客下的走顾客撤单，店员下的走店员撤单。

### 自提未付

撤单、超时扫描都从「先付堂食」改成「先付堂食或自提」。店员代下的外带当面收清后从同一条补做受理；顾客自己下的自提付清后仍由结帐单收尾，因为要等零售扣到库存。
自提车在下单成功时已经关了，作废后**不重新打开**，顾客重新点。堂食桌车照旧解锁。

### 先付店的菜单

- 不出现套餐。
- 选项组去掉加料，只留规格口味；去完变空的组不挂在菜上。
- 组的最少份数靠剩下的选项凑不够时，整道菜不出现。
- 菜单引用的版本与哈希不变，所以报价核对不受影响。旧购物车里带加料的，报价时会被拒，要重新选。

### 能力的归属

能力分两类：入桌两项归商家，交易三项归平台。两边各写各的，保存时在同一行锁里保留对方的值。
商家提交里带着已打开的交易能力可以通过（旧客户端会原样送回），带没打开的回 403。

### 模块与文件

| 模块 | 文件 |
|---|---|
| shop-base | `IndustryOrderPort`、`IndustryOrderInternalApi` |
| shop-core | `IndustryOrderService`、`IndustryOrderServiceImpl`、`IndustryOrderPortImpl` |
| shop-app | `InternalIndustryOrderEndpoint` |
| food-api | `StoreOperationService`、能力入参与返回、`StoreTradingOptions`、两个批次 VO、内部接口 |
| food-core | `DiningOrderServiceImpl`、`DiningCheckoutServiceImpl`、`CatalogServiceImpl`、`StoreOperationServiceImpl`、批次查询、`FoodMappers` |
| food-web / food-server / food-channel | 平台控制器、远端客户端与内部端点、`CoreIndustryOrderPortImpl` |

### 回退

不建表、不改数据，回退代码即可。已打开的门店先在平台关掉，再回退。

## §5 对账三 · 测试

| AC | 测试类 |
|---|---|
| AC1、AC3、AC4、AC6 | `IndustryOrderServiceTest`（真零售实现）、内部端点与 food-channel 端口测试 |
| AC2、AC3、AC5、AC6 | `DiningOrderServiceTest`、`DiningCheckoutServiceTest`、`DiningTransactionRecoveryServiceTest` |
| AC7 | `CatalogServiceTest` |
| AC8、AC9 | `StorePolicyPublicationTest`、平台控制器测试、`InternalPolicyApiTest` |
| AC10 | `DiningBatchQueryServiceTest`、`DiningBatchQueryApiTest`、`PocketContractShapeTest` |

只跑上面这些和架构检查，不跑全量。

## §6 对账二 · 设计 → 实现

开发期间，v2 先合进了同样三处修正（`a33c567f6`：扫桌码放行会话、店员撤未付单、自提未付放限量）。合并时以那份为准，去掉重复的测试，只保留它没有的部分：店员外带先付、同桌别人提交、店员外带当面收清后受理。

| 设计 | 实现 |
|---|---|
| 平台开关 | `OpsStoreCapabilityController`、`OpsStoreScope`（和异常单查询共用范围核对）、`StoreOperationServiceImpl#saveTradingOptions`、内部端点与远端客户端 |
| 商家与平台各管各的能力 | `StoreTradingOptions#owns`、`StoreOperationServiceImpl#publish` |
| 先付店菜单 | `PrepayCatalog`、`CatalogServiceImpl#readAt` |
| 列表与详情字段 | `OrderedSummary`、`DiningBatchItemVO`、两个批次 VO、`DiningBatchQueryMapper` |
| 店员外带先付 | `DiningOrderServiceImpl#staffPlace`、`IndustryOrderServiceImpl#placeForStore` |

**偏差**：列表金额叫 `quotedAmountMinor`，不叫 `amountMinor`。列表读的是下单时冻结的内容，叫应收会被当成现在还欠的钱。

**测试结果**（只跑直接相关的类，没跑全量）：

- 宿主（MySQL）：`IndustryOrderServiceTest` 39 条、`InternalDiningRoomOrderEndpointTest` 与 `FoodPrepayCounterCollectionTest` 8 条，全部通过。
- 餐饮：food-core 117 条、food-channel 3 条、food-web 63 条，全部通过，跳过 3 条；food-server 的内部接口测试通过。
- `FoodArchitectureTest` 有 1 条没过，指的是 `DiningPostpayCheckout`，这次没改它，之前就这样。

**整条流程**（F5，12-22 补）：接真零售与真库存服务跑通，见 §7。

**没有验证**：真实付款、真机打印。

**还剩**：顾客自己下的自提单若由店员当面收款，批次不会受理（流程核对 G11）。运营端页面已补，见 [整体开发](TDD-餐饮先付后吃-整体开发.md)。

## §7 接真零售的整条流程（F5，12-22）

### 7.1 跑了什么、修了什么

起整个应用，连本机 MySQL 与独立进程的库存服务。支付服务用假的：渠道收到钱、原路退成。

| 测试 | 走了什么 |
|---|---|
| `FoodPrepayFlowNativeIT` | 店员代下、当面收款；顾客扫码、线上付款；两条都到受理、进厨房、开工、退一道菜、退款。另一条是没付就撤单 |
| `FoodPostpayFlowNativeIT` | 开台、顾客入桌、下单、进厨房、按配方扣料、退一道菜、结帐、收款、关单、收回顾客会话。会员桌与散客桌各一条 |

散客桌那条先在测试库执行 T25 的 53 号脚本，执行后能走完，说明脚本够用。

**跑出来并修好的**（单元测试不带登录人、零售用替身，所以之前没发现）：

| 问题 | 修法 |
|---|---|
| 登录的顾客看不到菜单，报价、下单、建结帐单都失败 | 菜单版本、门店策略、零售绑定三处查询被登录人的数据范围挡成空；按商家与门店取，不再叠加这层过滤 |
| 店员撤未付的先付单从来没成功过 | 同上，合并支付单对店员查不到 |
| 店员当面收清后，库存锁定没有确认，15 分钟到期会退回，已付的菜又能再卖 | 收清时按合并支付单号确认，与线上付款一致 |
| 店员代客先付建不了购物车 | 先付店允许不挂桌单、没有会话的车；顾客自己的外带车店员仍改不了 |

**手机端联调报来、随后修好的**：

| 问题 | 修法 |
|---|---|
| 先付单没有桌单，手机端拿不到菜品行号，退不了菜 | 店员看单个批次时每道菜带行号与出品状态 |
| 固定网址的 GET 带编号，餐饮接口回 10400 | 已拼进路径的编号不再列在参数表里；门店、商家编号的范围核对改为按名字取，照旧生效 |
| 结完帐的桌退不了菜，回 10409 | 读订单行时点名读来源批次；整条流程加了「结完帐退一道菜并退款」 |
| 收款资料取自 near-pay 时，先付单全部下不了，回 40190 | near-pay 不回支付方式；改为再看有没有已生效的收款通道，一个都没有才拒绝。只用单元测试验过，没有连 near-pay 验 |

### 7.2 打开前还差的

| 事项 | 影响 | 谁来做 |
|---|---|---|
| `shop.pay.acquiring.mode=v2` 下行业单线上付款 | 代码已补（[TDD-餐饮先付接收单v2](TDD-餐饮先付接收单v2.md)）；部署并配好那份文档 §2 的几项之前，.81 上顾客扫码自己付仍会失败 | 打开前按清单配置，再用真实渠道验一笔 |
| 库存服务给本店开的能力只有 `RESERVATION`，缺 `PRODUCTION`（`deploy/ume/inventory-svc-shop/profile-shop.json`、`03-onboard-81.sh`） | 带配方的菜，先吃后付时下不了单（10403） | 部署时加，要你批准 |
| 顾客自己先付，门店要先开通至少一个收款通道 | 没有就回 20042；店员代下、当面收现金不需要（见 [零售行业端口放开](TDD-零售行业端口放开.md)） | 门店 |
| 先付单只扣成品库存，不按配方扣原料（记为 `BLOCKED` / `FINISHED_SKU_STOCK_PLAN`） | 先付店的原料库存不会减少 | 要你决定 |
| 店员代客先付要给会员号 | 匿名散客不能由店员代下先付 | 要你决定 |

先付单要不要按配方扣原料、匿名散客能不能由店员代下先付，这两件要你决定；建议前者打开前补上，后者先不做。
