# TDD-美业顾客可约项目清单

状态：已实现，未部署（用户 2026-12-24 看过原型后定「先补后端」）
档位：1（新增一个端点；三个顾客返回加字段；加一条限流配置。不动库表、权限码、词条）
关联：[TDD-美业顾客网页预约](TDD-美业顾客网页预约.md) §4 G1、G2、G8 · [美业-任务清单](美业-任务清单.md) 1.21 · [TDD-免登录查询按IP限流](TDD-免登录查询按IP限流.md)
创建：2026-12-24 · 最后更新：2026-12-26

顾客预约页的第一屏要列出「这家店能约哪些项目」，现在没有接口；价格没有币种，时间没有门店时区。本文一起补上，并顺带给项目加上规格名。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 不登录，一次请求拿到门店、分组、可约项目（名称、规格、图、时长、价格、售卖时段） | `GET /mp/x/beauty/service/list` |
| AC2 | 清单里有的，单查 `service/get` 也查得到，价格与时长一致；查不到的不列：下架、没发布服务定义、定义停用、售卖目录里隐藏。标价 0 元的约不了，也不列（2026-12-26，单查仍查得到） | 价格同走 `GoodsQueryPort` 的预约报价；定义与目录的判断同一套 |
| AC3 | 有售卖时段的项目照样列出，带上时段（原为 `saleableNow`，随 [TDD-美业顾客预约原因与到店时段](TDD-美业顾客预约原因与到店时段.md) 改） | `windows` |
| AC4 | 顺序照售卖目录：先分组，再组内顺序；没分组的排最后；没配目录的照商品建立顺序 | `ServiceCatalogQueryServiceImpl` |
| AC5 | 门店带币种与时区，没配售卖目录也有 | `PublicStoreVO.currency / timezone` |
| AC6 | 我的预约带门店时区 | `MyBookingVO.timezone`，取下单时记在预约上的时区 |
| AC7 | 价格一次批量取，不按项目逐个问。服务定义沿用既有 `list`，每件商品仍要两条小查询，与技师名单相同 | `GoodsQueryPort#bookingSnapshots` |
| AC8 | 同一个 IP 不能一直刷 | 限流加一行，默认每分钟 60 次 |

**孤立项**：无。

## §1 现状与影响面

- 单查 `service/get` 逐个 SKU 问商品域。清单若逐个问，每个 SKU 要七八条查询，所以商品域要有一个批量口。
- `GoodsQueryPortImpl` 里取价本来就是批量的，`bookingSnapshot` 只是传一个 SKU 进去；改成传多个，价格口径不变。
- 币种、时区取主体所在市场（`StorePrices`），与收银、预约单同源。`catalog.timezone` 是售卖时段用的，两者可以不同，**页面显示时间用门店的 `timezone`**。
- `getPublicStore`、`getPublicService` 也被排预约时内部调用（`AppointmentMatching`）。加上币种时区后，每次多查一次市场。主体没有市场的门店，原来能打开门店页、到试排才失败，现在门店页就回 10404。
- 返回只加字段，不改名、不删。Pocket 用的 `GET /biz/x/beauty/service/get` 里嵌着同一个结构，会多出 `spec`、`currency`、`timezone`，不影响现有读法。

## §2 方案

### 契约变更

**新增** `GET /mp/x/beauty/service/list?storeNo=`，不用登录。

```json
{
  "store": { "storeNo": "…", "name": "…", "currency": "TWD", "timezone": "Asia/Taipei",
             "catalog": { "groups": [ { "key": "FACE", "title": "臉部", "position": 0, "visible": true } ] }, "…": "同 store/get" },
  "services": [ { "skuNo": "…", "goodsNo": "…", "title": "…", "spec": "60 分鐘", "cover": "…",
                  "priceMinor": 120000, "durationMin": 60, "groupKey": "FACE",
                  "windows": [ { "daysMask": "1111100", "startMin": 600, "endMin": 1020 } ] } ]
}
```

- `priceMinor` 是最小货币单位，币种看 `store.currency`。
- `spec`、`cover`、`groupKey` 可以为空。
- 门店没开放预约、停业或只读：10404。门店开着但没有可约项目：`services` 是空表。
- 没带 `storeNo` 回 400；超过 32 字回 10400。

**加字段**

| 返回 | 字段 | 说明 |
|---|---|---|
| `store/get`，以及各处嵌着的门店 | `currency`、`timezone` | 主体所在市场 |
| `service/get` | `spec` | 规格名，没有规格为空 |
| `appointment/list`、`appointment/get` 的 `booking` | `timezone` | 早期没记时区的预约不带这个字段，页面退回门店时区 |

**配置**：`SHOP_RATE_LIMIT_BEAUTY_SERVICE`，默认 `60`，对应 `/mp/x/beauty/service/list`。

**内部**：商品域加 `POST /internal/product/service-catalog/services`；独立部署的美业进程加 `POST /internal/beauty/catalog/public-services`。两边要一起发布：新美业配旧平台时，清单接口会失败，其余不受影响。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-base/…/spi/product/ServiceCatalogFactsPort.java`、`ServiceCatalogFactsInternalApi.java` | 加 `services(storeNo)`；`Service` 加 `spec` |
| 修改 | `shop-base/…/spi/product/GoodsQueryPort.java` | 加 `bookingSnapshots` |
| 修改 | `shop-core/…/product/port/GoodsQueryPortImpl.java`、`ServiceGoods.java`、`ServiceCatalogFactsPortImpl.java` | 批量报价；列本店在售服务的 SKU |
| 修改 | `shop-app/…/portal/internal/InternalServiceCatalogFactsController.java`、`application.yml` | 内部口；限流 |
| 新增 | `beauty-api/…/dto/PublicServiceListVO.java`、`PublicServiceBriefVO.java` | 清单与每一行 |
| 修改 | `beauty-api/…/dto/PublicStoreVO.java`、`PublicServiceVO.java`、`MyBookingVO.java` | 加字段 |
| 修改 | `beauty-api/…/service/ServiceCatalogQueryService.java`、`spi/BeautyCatalogInternalApi.java` | 加清单 |
| 修改 | `beauty-core/…/service/impl/ServiceCatalogQueryServiceImpl.java`、`StorePrices.java`、`AppointmentBoardReader.java`、`config/BeautyCatalogConfiguration.java` | 实现 |
| 修改 | `beauty-channel/…/RemoteServiceCatalogFactsPort.java`、`RemoteServiceCatalogQueryService.java`；`beauty-server/…/InternalBeautyCatalogController.java` | 独立部署 |
| 修改 | `beauty-web/…/api/mp/MpServiceController.java` | 端点 |

### 计划

1. 商品域批量口，先写 `ServiceCatalogFactsPortTest` 的失败用例。
2. 美业清单与新字段，先写 `PublicCatalogIT`、`CustomerBookingIT` 的失败用例。
3. 端点、独立部署、限流。
4. 一起编译，跑相关测试，更新接口清单。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `BeautyPublicCatalogControllerTest#anonymousPublicRoutesDoNotRequireOrAcceptMerchantScope`、`PublicCatalogIT#listedServicesNeedAPublishedDefinition`、`#storesThatCannotBeBookedHaveNoList` |
| AC2 | `ServiceCatalogFactsPortTest#listedServicesQuoteTheSameAsTheSingleLookup`、`#unsellableServicesAreNotListed`、`#configuredHiddenGroupCannotLeakThroughDirectSkuLookup`；`PublicCatalogIT#listedServicesNeedAPublishedDefinition`、`#eachVariantShowsItsOwnDuration` |
| AC3、AC4 | `PublicCatalogIT#salesCatalogDecidesOrderAndCarriesSaleHours` |
| AC5 | `PublicCatalogIT#publicStoreSelectsEffectivePolicyAndExcludesInternalEvidence` |
| AC6 | `CustomerBookingIT#listTellsWhatWasBookedAndWhatCanBeDone` |
| AC7 | 没有专门计数的测试；看代码，`services` 只调一次 `bookingSnapshots` |
| AC8 | `PathRateLimitFlowTest#onlyTheThreeBeautyQueriesAreLimitedByDefault` |
| 独立部署 | `BeautyCatalogTransportTest#listsServicesAcrossBothHops` |
| 内嵌装配 | `BeautyPolicyEndToEndIT`（`-Pbeauty-embedded`，美业自动配置整套起得来） |

2026-12-24 本机，一次性 MySQL，都通过：`ServiceCatalogFactsPortTest` 5、`ServiceDefinitionPortTest` 10、`ServiceProductFactsPortTest` 6、`PathRateLimitFlowTest` 2、`PathRateLimitOffTest` 1、`ArchitectureTest` 36（跳过 1）；报价共用同一入口的门店订单等六类 141；美业 `PublicCatalogIT` 9、`CustomerBookingIT` 8、`AppointmentBusinessIT` 24、排班两类 16、控制器两类 32、传输两类 5、装配与架构四类 32、`BeautyPolicyEndToEndIT` 1。

**没验证的**

- 没有启动整个后端实际请求，也没有用真实门店的数据看过。
- `BeautyStandaloneEndToEndIT` 起不来：它没给独立进程配行业库数据源（缺 `industrySqlSessionFactory`），与本次改动无关，没有修。独立部署只验了两段 HTTP 传输。
- `scripts/check-beauty-plugin.sh` 里的宿主装配测试 `BeautyEmbeddedWiringTest` 已在 `778f7bc4a5` 删掉，那一步现在一条都不跑却算成功。没有改，另外处理。

## §6 偏差说明

- 顺手补了 G8（规格名）：同一项目几种规格要靠它分开，与 G1 是同一处取数。
- `docs/technical/API清单` 与 `60-API到数据库` 只手工登记了新增的一条。这台电脑这个位置找不到 Pocket 仓库，整份重出会抹掉 Pocket 对照。
