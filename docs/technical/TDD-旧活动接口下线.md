# TDD-旧活动接口下线

状态：已实现，已合入本地 v2（2026-12-22，`9ad43e80c`），未部署；第④步与 §2.6 的后续事项未做
关联：[零售-任务清单](零售-任务清单.md) T8.10、§14 第 15 项 · [零售-接口库表代码评审](零售-接口库表代码评审.md) C21、C22 · [TDD-活动与营销活动的合并](design/TDD-活动与营销活动的合并.md) 第③步
创建：2026-12-22

旧活动（`mkt_campaign`）的管理接口还开着，但算价 12-03 起只读新模型（`pmt_activity`）。在旧接口建的活动下单不生效，新库上没有这张表，一调就报错。本篇把商户端和运营端的旧活动管理接口删掉，运营端「活动」页改读新模型。券的四路分流、会员模型合并不在本篇。

本篇是《活动与营销活动的合并》的第③步。那一篇第③步原写「保留路径返回已迁移」，本篇改为直接删除，理由见 §1「为什么直接删」。第④步（删旧算价端口、柜台栅栏和表）不在本篇，见 §2.6。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 商户端旧活动接口不再存在：`GET /biz/campaign`、`POST /biz/campaign`、`POST /biz/campaign/{campaignNo}/toggle` 和它的固定地址 `POST /biz/campaign/toggle` | `BizCampaignController` 删三个处理方法；映射表删 1 行；见 §2.1 |
| AC2 | 运营端旧活动接口不再存在：`GET /ops/campaigns`、`POST /ops/campaigns/{campaignNo}/toggle`、`…/archive`、`…/unarchive` 和三条固定地址 | `OpsMarketingController` 删四个处理方法；映射表删 3 行；见 §2.1 |
| AC3 | 只为旧接口服务的代码一并删：`CampaignService`、`CampaignServiceImpl`、`CampaignVO`、归档服务里的活动一项 | 见 §2.2 |
| AC4 | 运营端「活动」页列出新模型的商家活动，能按关键字、类型、状态筛 | `campaigns-tab.tsx` 改读 `listOpsPromoActivities`；见 §2.4 |
| AC5 | 运营端「活动」页能停止进行中或已暂停的活动，原因必填、至少四个字，不够不提交 | `campaigns-tab.tsx` 调 `stopOpsActivity`；见 §2.4 |
| AC6 | `GET /ops/promotion/activities` 每行带门店号、起止时间、圈定的商品数与类目数 | `OpsActivityVO` 加五个字段；见 §2.3 |
| AC7 | 全仓没有对已删接口的调用；Pocket 没有调用 | ops-web、b-app 的接口定义与 mock 一并删；见 §1 调用方表 |
| AC8 | 运营端新增与改动的文案简体、繁体、英文齐全 | `app/marketing/copy.ts`、`lib/i18n/messages/*`；见 §2.5 |
| AC9 | 架构基线只减不增 | `backend/known-domain-deps.txt` 等删去对应行；见 §2.2 |

孤立项：没有。

## §1 现状与影响面

### 旧接口的调用方

| 旧接口 | 运营端 | 立牌 H5 | Pocket | b-app（12-17 起不算在用前端） | 后端别的类 | 后端测试 |
|---|---|---|---|---|---|---|
| `GET /biz/campaign` | 无 | 无 | 无 | `api/endpoints.ts` 有定义，页面没有调用 | 无 | `MerchantRoleFlowTest`、`BizDashboardAndReviewFlowTest` |
| `POST /biz/campaign` | 无 | 无 | 无 | 同上 | 无 | `StoreCampaignFlowTest`、`StoreLevelAccessFlowTest`、`CampaignDiscountFlowTest`、`BizDashboardAndReviewFlowTest` |
| `POST /biz/campaign/{campaignNo}/toggle` | 无 | 无 | 无 | 同上 | 无 | `StoreCampaignFlowTest`、`CampaignDiscountFlowTest`、`BizDashboardAndReviewFlowTest` |
| `GET /ops/campaigns` | `lib/api/https/marketing.ts` → `app/marketing/campaigns-tab.tsx` | — | — | — | 无 | 无 |
| `POST /ops/campaigns/{campaignNo}/toggle`、`archive`、`unarchive` | 同上，走固定地址 `/ops/campaign/toggle` 等 | — | — | — | 无 | 无 |

Pocket 是只读核对：`/Users/workingowl/work/pocket` 提交 `531c9f00`，排除它自己的工作树和构建产物后，全仓搜不到 `biz/campaign`、`ops/campaign`。Pocket 的活动功能调的是新模型的 `/biz/activities`、`/biz/activity-conflicts`。

登记这些接口的地方：

| 位置 | 内容 | 本次 |
|---|---|---|
| `backend/shop-gateway/.../gateway/biz-noid-aliases.tsv` | 固定地址到带参数地址的映射，4 行 | 删 |
| `known-id-paths.txt` | 带参数路径的基线，4 行 | 删 |
| `BizEndpointPermTest` 的权限表 | `/biz/campaign`、`/biz/campaign/{campaignNo}/toggle` 两行 | 删 |
| `scripts/perm-endpoint-map.mjs` | `/ops/campaigns` 的两条规则 | 删 |
| `packages/shared/tests/fixtures/ops-role-endpoint-matrix.json`、`docs/api/*`、`docs/technical/API清单/*`、`docs/technical/reference/运营端-*.md` | 生成物 | 用各自的生成器重出 |
| 库里的功能点表 `sys_function_point` | 按菜单地址和权限码登记，不登记接口 | 不动，不需要迁移 |

### 旧活动类型在新模型里的对应

| 旧 `mkt_campaign.type` | 新 `pmt_activity` | 差别 |
|---|---|---|
| `FULL_CUT` 满减，可限定一家门店 | 触发 `AMOUNT` × 优惠 `CUT`，`store_no` 可填 | 无 |
| `FLASH` 限时特价，只接受单规格商品 | 触发 `GOODS` × 优惠 `PRICE` | 无 |
| `BUY_GIFT` 买赠，赠品只能同款 | 触发 `QTY` × 优惠 `GIFT` | 无 |
| `COUPON` 店铺券，保存活动时自动建一张券、每人限领 1 张 | 触发 `NONE` × 优惠 `COUPON`，`benefit_ref` 指向一张已有的券 | 不再自动建券，商家先建券、再在活动里引用 |

对应关系取自《活动与营销活动的合并》§二（09-18 读代码逐条对过），这次只核了新模型的这些取值仍在 `PmtActivity` 里，没有重新逐条跑算价。新模型另有排期、受众、限量、预算、团购、截单、组合、裂变，是旧模型的超集。**没有新模型表达不了的旧活动类型。**

### 存量数据

不连库，只读仓库里的记录：

| 库 | `mkt_campaign` | 依据 |
|---|---|---|
| 线上原库 `ai_shop_ume` | 0 行（09-18 查，12-03 复查） | 《活动与营销活动的合并》§四、§八；该库 11-28 起作废、只读 |
| 拆库清单 | 行数 0，去向「并入 `pmt_activity`」 | `docs/technical/design/schema/db-split-manifest.csv` 第 491 行 |
| 新库（166 的 `n_trade_v2`、.81、.61） | 没有这张表 | `deploy/ume/v2-166-release/代码与61库差异-明细.tsv` 第 2176 行；`docs/handoff/pocket81-performance-2026-12-01/README.md` |
| 本机库、测试库 | 没查 | — |

**没有需要迁到新模型的存量活动。**

### 为什么直接删，不留「已迁移」的应答

《活动与营销活动的合并》§六第 2 条担心老版本客户端调到 404 白屏。现在三端里没有一端调这些接口（上表），b-app 12-17 起不算在用前端，所以不留占位。

### 会被改到的

- 运营端「活动」页（`/marketing?tab=campaigns`）：数据来源、列、操作都变，见 §2.4。
- `GET /ops/promotion/activities` 的应答多五个字段，「活动敞口」页用同一个接口，多出的字段它不读。

### 明确不受影响的

- 算价：`CampaignPortRouter` 12-03 起不读旧表，本篇不动它。
- 商家团：`BizCampaignController` 里 `/biz/groups`、`/biz/group/*` 五个接口留着，类名不改（入口类归位是 T8.1）。
- 拼团、裂变、运营发券：留在旧 `marketing` 包，不动。
- 运营端「券模板」「发放记录」「活动敞口」「平台活动」「报名审核」「首页推荐」「会员权益」各页。
- 权限码 `biz:campaign`、`marketing:campaign:read`、`marketing:campaign:update`：新模型的接口还在用，不删。

## §2 方案

### 2.1 删除的端点

| 方法 | 路径 | 固定地址 | 处理方法 |
|---|---|---|---|
| GET | `/biz/campaign` | — | `BizCampaignController#list` |
| POST | `/biz/campaign` | — | `BizCampaignController#save` |
| POST | `/biz/campaign/{campaignNo}/toggle` | `/biz/campaign/toggle` | `BizCampaignController#toggle` |
| GET | `/ops/campaigns` | — | `OpsMarketingController#campaigns` |
| POST | `/ops/campaigns/{campaignNo}/toggle` | `/ops/campaign/toggle` | `OpsMarketingController#toggleCampaign` |
| POST | `/ops/campaigns/{campaignNo}/archive` | `/ops/campaign/archive` | `OpsMarketingController#archiveCampaign` |
| POST | `/ops/campaigns/{campaignNo}/unarchive` | `/ops/campaign/unarchive` | `OpsMarketingController#unarchiveCampaign` |

评审记的「`toggle` 和列表不按门店裁」随接口一起消失。

### 2.2 后端模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `shop-core/.../marketing/api/biz/BizCampaignController.java` | 删 `list`、`save`、`toggle`、`requireScope`、`SaveReq`、`ToggleReq`，去掉对 `CampaignService` 的依赖 |
| 修改 | `shop-core/.../marketing/api/ops/OpsMarketingController.java` | 删四个活动处理方法和 `ToggleReq`，去掉对 `CampaignService`、`ArchiveService` 的依赖 |
| 删除 | `shop-core/.../marketing/campaign/CampaignService.java`、`impl/CampaignServiceImpl.java`、`dto/CampaignVO.java` | 删完接口后没有调用方 |
| 修改 | `shop-core/.../marketing/campaign/mapper/CampaignMappers.java` | 删没有调用方的 `tryTake` |
| 修改 | `shop-store-mybatis/.../archive/ArchiveService.java`、`impl/ArchiveServiceImpl.java` | 删 `Kind.CAMPAIGN` |
| 修改 | `shop-gateway/.../gateway/biz-noid-aliases.tsv` | 删 4 行 |
| 修改 | `known-id-paths.txt` | 删 4 行 |
| 修改 | `backend/known-domain-deps.txt`、`known-domain-imports.txt`、`known-fully-qualified-refs.txt` | 删 `CampaignServiceImpl` 的行 |
| 修改 | `scripts/perm-endpoint-map.mjs` | 删 `/ops/campaigns` 两条规则 |
| 修改 | `shop-core/.../promotion/dto/OpsPromotionVOs.java`、`service/impl/OpsPromotionServiceImpl.java` | `OpsActivityVO` 加五个字段，见 §2.3；去掉没有调用方的 `withDocumentNo` 和旧的短构造器 |
| 修改 | `shop-core/.../marketing/port/CampaignPortImpl.java`、`coupon/dto/CouponSaveCmd.java`、`product/port/GoodsQueryPortImpl.java` | 只改指向已删类的注释 |

测试的去留：

| 测试 | 处理 | 原因 |
|---|---|---|
| `StoreCampaignFlowTest`（2 条） | 整个删 | 两条都通过旧接口建活动。「旧表的活动不再改价」由 `CampaignDiscountFlowTest#legacyCampaignsNoLongerPrice` 用直接写表的办法继续测 |
| `CampaignDiscountFlowTest` | 留 `legacyCampaignsNoLongerPrice`；删 `creatingFlashOnMultiSkuGoodsIsRejected`、`merchantCouponCampaignBecomesReceivableCoupon`、`savingTwiceDoesNotDuplicateCoupon`、`pausingCampaignStopsIssuing` | 四条测的是旧接口建活动的校验和同步券。同步券的方法 `CouponTemplateService#syncCampaign` 自己的测试在 `MerchantCouponTemplateFlowTest`，不动 |
| `StoreLevelAccessFlowTest#campaignScopeIsStoreScoped` | 删这一条 | 测的是旧建活动接口的门店核对 |
| `MerchantRoleFlowTest` 第 371 行 | 探测接口换成 `GET /biz/activities` | 同一个权限码 `biz:campaign` |
| `BizDashboardAndReviewFlowTest` 的营销活动四条（`campaignTimeWindowMustBeValid`、`campaignTypeIsImmutable`、`campaignToggleFlow`、`cannotTouchAnotherMerchantsCampaign`） | 删 | 测旧接口的时间校验、类型不可改、启停、跨商家拦截 |
| `CampaignGoodsOwnershipTest#legacyFlashOnForeignGoodsIsRejected` | 删这一条 | 测旧服务的建活动校验；另两条测新模型和算价，留 |
| `LegacyCampaignNumberingTest` 第一条 | 删这一条 | 直接 new 旧服务；第二条测裂变单号，留 |
| `BizEndpointPermTest` | 删两行登记 | 接口没了 |
| `OpsActivityGovernanceFlowTest`（新增，2 条） | 一条扫全部路由，断言没有 `/biz/campaign*`、`/ops/campaign*`；一条建活动后查列表的新字段，再测停止的原因长度与终态 | AC1、AC2、AC5、AC6。原计划在 `OpsMemberScopeTest` 里加断言，改为单独一个类，那个类没动 |

### 2.3 运营侧新模型接口

运营端要的三样里两样已经有，一样补字段，不新增接口：

| 需要 | 接口 | 状态 |
|---|---|---|
| 列表 | `GET /ops/promotion/activities?entityNo=` | 已有。带数据域；不含平台活动；常驻无门槛直减置顶 |
| 停止 | `POST /ops/promotion/activity/stop`，请求体 `{activityNo, reason}`（映射到 `/ops/promotion/activities/{activityNo}/stop`） | 已有。原因少于四个字回 10400；已结束的回「已结束不可改」 |
| 列表里的门店、起止、商品数 | 同上列表 | **补**：`OpsActivityVO` 加 `storeNo`、`startAt`、`endAt`、`goodsCount`、`categoryCount` |
| 详情、审核 | — | 旧页面没有，不做。平台活动的报名审核已有独立的页 |

`OpsActivityVO` 新字段：

| 字段 | 类型 | 含义 |
|---|---|---|
| `storeNo` | string，可空 | 只对这家门店生效；空表示全主体 |
| `startAt` | number，可空 | 开始时间（毫秒）；长期活动为空 |
| `endAt` | number，可空 | 结束时间（毫秒）；长期活动为空 |
| `goodsCount` | number | 圈定的商品条数 |
| `categoryCount` | number | 圈定的类目条数；与 `goodsCount` 都是 0 表示不限商品 |

两个数用 `MerchantActivityScopes#goods` 一次查出全部活动的范围行，再按活动号和范围类型数，不逐个活动查。方案阶段只列了 `goodsCount`，实现时发现活动可以只圈类目，只给商品数会把「圈了两个类目」显示成「全部商品」，所以加了 `categoryCount`。

### 2.4 运营端「活动」页的功能对照

| 原来能做的 | 现在 |
|---|---|
| 看全部商家的旧活动，服务端按状态筛、分页 | 看全部商家的新模型活动。一次取全，页面上筛，不分页（与「活动敞口」同一个接口、同一种取法） |
| 关键字、类型筛选。旧接口其实不认这两个参数，只有 mock 下有效 | 页面上按活动编号、名称、商家名筛关键字，按类型筛。接真后端也有效 |
| 按状态筛 | 页面上筛：草稿、进行中、已暂停、已结束 |
| 列：活动编号、名称、商家号、类型、起止、商品数、状态 | 列：活动编号、名称、商家名、类型、时间、适用商品、状态、操作。适用商品：圈了商品写「n 件商品」，圈了类目写「n 个类目」，都没圈写「全部商品」。类型由「触发 × 优惠」得出：满减、满件减、直减、限时特价、买赠、发券、团购、截单预售、组合、裂变，认不出的显示原值。时间：有起止显示起止，否则显示排期（长期、周期） |
| 暂停进行中的活动，理由必填 | **停止**：活动变成已结束，原因至少四个字，商家看得见。进行中和已暂停的都能停 |
| 恢复已暂停的活动 | **不提供**。见下面「新模型没有的两样」 |
| 归档、恢复归档、显示已归档 | **不提供**。见下面 |
| 菜单「会员营销 → 活动」，权限 `marketing:campaign:update`；操作判 `marketing:campaign:update` | 不变 |

新模型没有的两样，都不补：

1. **平台恢复活动。** 旧模型里平台和商家共用一个状态字段，平台暂停后商家自己能点恢复，平台也能把商家暂停的活动恢复。新模型里平台的动作是「强制停止」：终态、要写原因、商家看得见（`OpsPromotionService#stop`）。停错了由商家重新建一个。这是新模型有意的设计，不是缺口。
2. **归档。** 新模型的 `pmt_activity.archived_at` 不只是从列表收起：算价会跳过已归档的活动（`ActivityPricingServiceImpl`）。给运营一个「归档」按钮等于一个不用写原因的停止。已结束的活动用状态筛选收起。

「活动」和「活动敞口」现在读同一个接口。前者按编号、类型、状态找活动，后者按风险标记排。要不要并成一页留给用户定，本篇不并。

运营端模块设计：

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `ops-web/app/marketing/campaigns-tab.tsx` | 改读 `listOpsPromoActivities`，操作只有停止 |
| 修改 | `ops-web/app/marketing/page.tsx` | 传参名 `canEdit` 改 `canStop` |
| 修改 | `ops-web/app/marketing/copy.ts` | 文案，见 §2.5 |
| 修改 | `ops-web/lib/api/https/marketing.ts`、`contracts/marketing.ts`、`mocks/marketing.ts`、`query.ts` | 删 `listCampaigns`、`toggleCampaign`、`archiveCampaign`、`unarchiveCampaign`、`CampaignQ` |
| 修改 | `ops-web/lib/types/marketing.ts`、`lib/types/index.ts` | 删 `MerchantCampaign`、`MerchantCampaignType`；`OpsPromoActivity` 加五个字段；新增显示用的 `OpsActivityType` |
| 新增 | `ops-web/lib/ops-activity-type.ts` | `opsActivityTypeOf`：由「触发 × 优惠」换算显示用的类型。合入 v2 时从 `lib/types/index.ts` 搬出来（`09b23d25a`），因为类型文件里的导出会被接口文档生成器当成契约字段 |
| 修改 | `ops-web/lib/mock/db/marketing.ts`、`lib/mock/db/index.ts`、`lib/mock/db/member.ts` | 删 `merchantCampaigns`；新模型的 mock 行补新字段 |
| 修改 | `ops-web/components/status.tsx` | 旧类型、状态两张表换成新模型的 |
| 修改 | `ops-web/lib/i18n/messages/zh.ts`、`zh-TW.ts`、`en.ts` | 见 §2.5 |
| 修改 | `ops-web/lib/marketing-service-actions-ui.test.ts`、`lib/document-number-display.test.ts` | 旧页签的用例改测新页签 |
| 修改 | `b-app/src/api/endpoints.ts`、`contract.ts`、`http.ts`、`requests.ts`、`mocks/marketing.ts`、`b-app/scripts/gen-openapi.mjs` | 删三个没有页面调用的旧接口定义，连同请求体类型和接口文档生成脚本里的登记 |
| 修改 | `packages/shared/src/contract/enum-registry.ts` | `MerchantCampaignType` 的登记换成 `OpsActivityType` |
| 重新生成 | `packages/shared/tests/fixtures/ops-role-endpoint-matrix.json`、`docs/api/*`、网关接口清单、权限矩阵、词条清单等 | 夹具随实现提交；其余 17 份在合入 v2 时重出（`aed004c07`、`61db7256c`、`09b23d25a`）。`ui-catalog.json` 重跑后没有变化（菜单和页面标题没动） |

### 2.5 i18n 词条

框架层词条（`lib/i18n/messages`，简体、繁体、英文各一份）：

| 键 | 变化 |
|---|---|
| `merchantCampaignType.*`（COUPON、FULL_CUT、FLASH、BUY_GIFT） | 删 |
| `merchantCampaignStatus.*` | 删 |
| `opsActivityType.*`（FULL_CUT、QTY_CUT、DIRECT_CUT、FLASH、BUY_GIFT、COUPON、GROUP、CUTOFF、COMBO、FISSION） | 新增 |
| `opsActivityStatus.*`（DRAFT、RUNNING、PAUSED、ENDED） | 新增 |
| `opsActivitySchedule.*`（ONE_OFF、ALWAYS_ON、RECURRING） | 新增 |

页面文案（`app/marketing/copy.ts`，简体和英文，繁体由简体转换）：删 `pauseCampaignTitle`、`resumeCampaignTitle`、`toastCampaignToggled`、`entityCampaign`、`colSkuCount`；`campaignNotice`、`searchCampaigns`、`emptyCampaigns`、`colRange` 改写；新增 `colScope`（适用商品）、`scopeAllGoods`（全部商品）、`scopeGoodsCount`（{n} 件商品）、`scopeCategoryCount`（{n} 个类目）。停止的标题、原因提示、完成提示沿用「活动敞口」已有的 `exposureStop*`。

后端错误码 `FLASH_MULTI_SKU_UNSUPPORTED`（70004）、`CAMPAIGN_STORE_UNSUPPORTED`（70005）删完后没有抛出方。它们在共用的 `ErrorCode` 和三语文案里，留到第④步一起删。

### 2.6 不在本篇的

- **第④步**：`marketing.port.CampaignPortImpl`、柜台栅栏（`CounterCampaignFence`、`CounterCampaignRules`、`mkt_counter_campaign_fence`）、实体 `MktCampaign`、`CampaignMapper`、`CampaignJson`。`CampaignPortImpl` 仍是一个读 `mkt_campaign` 的组件（没有业务注入它，路由是 `@Primary`），所以实体和 Mapper 还有读方，这次不删。另有 5 个测试直接用实体写旧表来证明「旧活动不再生效」。
- `CouponTemplateService#syncCampaign`：旧「店铺券」活动同步券用的，删完后主代码没有调用方。它在券的链路上，归券迁移。
- `paybridge.LegacyCouponFenceMapper` 里读 `mkt_campaign` 的那句 SQL：券的四路分流，不动。
- `DataScopeRegistration` 里 `mkt_campaign` 的登记、`known-legacy-table-names.txt` 的行：表还在，留着。

后续事项（实现时发现，本篇不修）：

- **新模型 `POST /biz/activities` 不核对 `storeNo`。** `BizActivityController#save` 不查 `draft.storeNo` 是不是调用者能管的门店（读代码所得，没有实测）。T8.4 给旧建活动接口加过门店核对，随旧接口一起没了；新模型上同类问题还在。
- 菜单「活动」挂的权限是 `marketing:campaign:update`，只有读权限的人看不到这一页，而列表接口只要求 `marketing:campaign:read`。本篇没改菜单。
- 错误码 70004、70005 与 `BizKey.CAMPAIGN` 已没有抛出方或使用方，留到第④步。
- `packages/shared/tests/ops-endpoint-exists.test.ts` 的已知缺口里有一条 `POST /ops/campaigns`（平台场次，刻意不做）。它登记的是一个从没存在过的接口，与本篇删的不是一回事，没动。
- 强制停止弹窗的原因输入框沿用通用确认框的示例文字「例如：面额配置有误，暂停排查」，说的是券。「活动敞口」页同样如此，本篇没改。
- 没有随本篇重出的生成物见 §5 的 AC7。

### 2.7 回退

- 代码：本篇不带迁移，不改库。回退就是把本分支的提交 revert，旧接口和旧页面原样回来。
- 上线顺序：运营端先发（改读新模型的接口本来就在线上），后端后发。反过来的话，旧运营端的「活动」页会拿到 404。
- 数据：没有写入、没有删除，不需要回退数据。

## §5 对账三 · 实现 → 需求（测试）

后端这一轮是 `mvn -o -pl shop-app -am test -Dtest=…`（16 个类，141 条）。它跑在删 `withDocumentNo` 之前；删完只重新编译过（`mvn -o -q -pl shop-core -am compile`，退出码 0），没有重跑测试。再之后后端只改过 `CampaignPortImpl` 里一句注释。

| AC | 测试 | 输出 |
|---|---|---|
| AC1、AC2 | `OpsActivityGovernanceFlowTest#legacyCampaignEndpointsAreGone`：扫 `RequestMappingHandlerMapping` 的全部路由 | `Tests run: 2, Failures: 0, Errors: 0, Skipped: 0 -- in ai.neargo.shop.scenario.OpsActivityGovernanceFlowTest` |
| AC1、AC2 的固定地址 | `NoIdPathAliasFilterTest`、`NoIdPathAliasFlowTest`、`BizNoIdPathAliasTest`；`python3 scripts/check-no-id-paths.py --check` | `Tests run: 15 / 6 / 2`，都是 `Failures: 0`；`✓ 带编号的路径 865 条，都在基线里（只准变短）` |
| AC1 的权限登记 | `BizEndpointPermTest` | `Tests run: 13, Failures: 0, Errors: 0, Skipped: 0` |
| AC3 | 删类后编译通过；`CampaignDiscountFlowTest`（剩 1 条）、`CampaignGoodsOwnershipTest`（剩 2 条）、`CampaignRouterLegacyRetiredTest`（4 条）、`LegacyCampaignNumberingTest`（剩 1 条）、`StoreLevelAccessFlowTest`（6 条）、`MerchantRoleFlowTest`（12 条） | 都是 `Failures: 0, Errors: 0` |
| AC4 | `lib/marketing-service-actions-ui.test.ts`「商家活动读新模型…」：断言「全部商品」「2 件商品」出现；`lib/document-number-display.test.ts` 断言单号列。浏览器里按类型、状态、关键字各筛一次（见下） | `Test Files  4 passed (4)`、`Tests  183 passed (183)`（连同 `page-copy.test.ts`、`nav.test.ts`） |
| AC5 | 同一条前端用例：两行里只有进行中的那行有「更多」；原因「太短」不调接口，够四个字后 `stopOpsActivity("A1", "规则写错了")` 调一次。后端 `OpsActivityGovernanceFlowTest#listCarriesScheduleAndGoodsScopeAndStopEndsTheActivity`：原因太短回 10400，够了回 0 且状态 `ENDED`、原因 `MANUAL`，再停一次不是 0 | 同上两行 |
| AC6 | `OpsActivityGovernanceFlowTest` 第二条：建一个圈了 1 件商品的活动，列表里 `startAt`、`endAt` 等于建时的值，`goodsCount=1`、`categoryCount=0`、`storeNo` 为空 | 同 AC1 那一行 |
| AC7 | 全仓搜，见下 | 代码里没有调用 |
| AC8 | `lib/page-copy.test.ts`（简体与英文的键齐平、英文不留汉字）；`node scripts/check-i18n-orphan.mjs --check`；浏览器里三种语言各切一次 | `词条对账：用了但没有 0｜有了但没人用 0（已知欠账 0）` |
| AC9 | `ArchitectureTest` | `Tests run: 35, Failures: 2, Errors: 0, Skipped: 1`。两条红是 `implsMustLiveInDedicatedPackage`（`paybridge` 三个类）和 `serviceMustBeInterface`（`OnlinePaymentService`），实现前就有；三份基线共删 6 行，没有加行 |

这一轮里另有一条红：`BizDashboardAndReviewFlowTest#reviewAcceptsTheSubOrderNoCEndActuallyHas`，断言子单号是 14 位数字，实际发号是 12 位（`OS261222000010`）。合入方确认它在 v2 上本来就红，与本篇无关。

其余检查：

| 检查 | 结果 |
|---|---|
| `cd ops-web && npx tsc --noEmit` | 退出码 0 |
| `cd ops-web && npx vitest run`（全量，实现当时） | 1592 条里红 1 条，是本篇新写的那条用例（确认按钮的文字取错了）；改后只重跑了相关文件，全量没有再跑 |
| `python3 scripts/gen-ui-catalog.py --check` | `✓ 界面清单是最新的（345 个界面）` |
| `node scripts/check-ops-contract.mjs --check`、`check-ops-orphan.mjs --check` | 退出码都是 0 |
| `python3 scripts/check-app-contract.py --check` | `✓ 没有基线之外的契约缺口` |
| `cd b-app && npx vue-tsc --noEmit` | 4 条报错，在 `pages/print-templates/index.vue` 和 `utils/slug.ts`（缺 `pinyin-pro`），不在本篇改的文件里 |
| `packages/shared` 的 `enum-registry.test.ts`、`ops-endpoint-exists.test.ts` | 各红一条：`ops-web:LoginStep` 没登记、73 个运营端调用后端没有。列表里没有活动相关的项 |

**AC7 的搜索**（合入 v2 之后，`git grep` 搜 `biz/campaign`、`ops/campaign`、`ops/campaigns` 和旧方法名）：

- 代码里没有调用方。命中只有三处，都不是调用：`OpsActivityGovernanceFlowTest`（断言这些路径不存在）、`ops-endpoint-exists.test.ts` 的 `POST /ops/campaigns` 已知缺口（见 §2.6）、`type-alignment.test.ts` 里一段说明文字。
- 生成物里还留着这 7 个接口的，没有随本篇重出：
  - `docs/technical/交易开发清单/02-API/api.tsv`、`10-关联/交易链路.tsv`、`10-关联/零售.md`、`10-关联/运营端.md`、`10-关联/B端.md`（`backend/scripts/trade-dev-inventory.py`）
  - `docs/technical/基础功能域清单/12-全部端点-表.tsv`（`backend/scripts/gen-base-chain.py`）
  - `docs/technical/reference/三端功能点矩阵.md`（`scripts/gen-tri-end-matrix.mjs`，上次生成是 10-18，没挂闸门）
- 其余命中是有日期的评审快照、归档文档、设计文档和 `零售-*.md`，记的是当时的情况，不改。

**浏览器里验的**（本机 `ops-web-mock`，3105 端口，mock 数据，不连后端）：

- `/marketing?tab=campaigns` 列出 6 行，列是活动编号、名称、商家、类型、时间、适用商品、状态、操作；长期活动的时间列显示「长期」。
- 类型选「限时特价」剩 1 行，状态选「已暂停」剩 1 行，搜「老张」剩 3 行。
- 已结束的行没有「更多」按钮；已暂停的行有，菜单里只有「强制停止」。
- 弹窗里原因为空时按钮不可点；填「太短」后点，提示「停止原因（商家看得见，至少四个字）」，弹窗不关、状态不变；补到四个字以上再点，提示「已停止」，那一行变「已结束」、「更多」按钮消失。
- 切繁体、英文，表头、筛选项、说明文字都有对应文字。
- 没有连真实后端验过；控制台里的 404 是 `/ops/stream` 和 `/oms-api/pay-ops/v2/me/access`，mock 模式下每一页都有，不是这一页发的。

## §6 对账二 · 设计 → 实现

依据 `git show --stat 9b87da88c`（实现，53 个文件，+423 −1490）和合入方的 `09b23d25a`（7 个文件）。

| §2 的条目 | 实现 |
|---|---|
| §2.1 删 7 个端点 | `BizCampaignController.java`（−68）、`OpsMarketingController.java`（−63） |
| §2.2 删三个类 | `CampaignService.java`（−63）、`CampaignServiceImpl.java`（−331）、`CampaignVO.java`（−55） |
| §2.2 `CampaignMappers`、归档 | `CampaignMappers.java`、`ArchiveService.java`、`ArchiveServiceImpl.java` |
| §2.2 映射表、基线 | `biz-noid-aliases.tsv`（−4）、`known-id-paths.txt`（−4）、`known-domain-deps.txt`（−4）、`known-domain-imports.txt`（−1）、`known-fully-qualified-refs.txt`（−1）、`perm-endpoint-map.mjs`（−2） |
| §2.2 测试 | 删 `StoreCampaignFlowTest.java`；改 `CampaignDiscountFlowTest`、`StoreLevelAccessFlowTest`、`BizDashboardAndReviewFlowTest`、`MerchantRoleFlowTest`、`CampaignGoodsOwnershipTest`、`LegacyCampaignNumberingTest`、`BizEndpointPermTest`；新增 `OpsActivityGovernanceFlowTest.java`（+139） |
| §2.3 `OpsActivityVO` | `OpsPromotionVOs.java`、`OpsPromotionServiceImpl.java` |
| §2.4 运营端 | `campaigns-tab.tsx`、`page.tsx`、`copy.ts`、`components/status.tsx`、`lib/api/{contracts,https,mocks}/marketing.ts`、`lib/api/query.ts`、`lib/types/{index,marketing}.ts`、`lib/mock/db/{index,marketing,member}.ts`、`lib/marketing-service-actions-ui.test.ts`；`lib/ops-activity-type.ts` 在 `09b23d25a` |
| §2.4 b-app、shared | `b-app/src/api/{endpoints,contract,http,requests}.ts`、`mocks/marketing.ts`、`b-app/scripts/gen-openapi.mjs`；`enum-registry.ts`、`ops-role-endpoint-matrix.json` |
| §2.5 词条 | `lib/i18n/messages/{zh,zh-TW,en}.ts` |

与方案不一样的地方：

| 偏差 | 原因 |
|---|---|
| 字段加了五个，方案写四个 | 活动可以只圈类目，见 §2.3 |
| 新字段的断言写在新类 `OpsActivityGovernanceFlowTest`，没有加进 `OpsMemberScopeTest` | 「旧接口一个不剩」也要一条测试，两条放一起 |
| `BizDashboardAndReviewFlowTest` 删了四条，方案写三条 | 漏数了「跨商家不能动别人的活动」那条，它也走旧接口 |
| `lib/document-number-display.test.ts` 没改 | 新页签的单号列写法与旧的一样，原断言直接通过 |
| `enum-registry.ts` 是换登记，不是删 | 新增的 `OpsActivityType` 也是具名枚举，守卫要求登记 |
| `opsActivityTypeOf` 最后在 `lib/ops-activity-type.ts` | 合入时搬的，原因见 §2.4 |
| 多改了 `b-app/src/api/requests.ts`、`b-app/scripts/gen-openapi.mjs` | 删接口后请求体类型和生成脚本里的登记成了无主的 |
| 多删了 `OpsActivityVO#withDocumentNo` 和旧的短构造器 | 字段直接进构造器后没有调用方 |
| 接口清单类生成物不在实现提交里 | 基点上这些文件本来就有与本篇无关的漂移，合入 v2 时统一重出 |
| 英文「n 件商品」「n 个类目」写成 `Products: {n}`、`Categories: {n}` | 浏览器里看到 `1 products`，改成不分单复数的写法 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-22 | 用户定：旧活动接口下线，运营端改调新模型（任务清单 §14 第 15 项）；起草本篇（`e598da63a`） |
| 2026-12-22 | 实现提交 `9b87da88c`（分支 `claude/retail-b2-campaign-a752b3`） |
| 2026-12-22 | 合入本地 v2（`9ad43e80c`）：重出 17 份生成物，换算函数搬出类型文件（`09b23d25a`） |
| 2026-12-22 | 回填 §5、§6，本机 mock 预览里验过「活动」页；未连真实后端验，未部署 |
