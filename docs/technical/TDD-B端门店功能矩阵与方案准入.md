# TDD · B 端门店功能矩阵与方案准入

状态：已实现（待运营发布权益码） · 档位：1（新增 2 个端点；数据迁移 V640 补预置角色授权；不新增表、权限码、i18n 词条与配置项）
关联需求：[注册开店与行业 Plan 商城-API 清单](../api/门店行业Plan商城-API清单.md) §2–§3、[三端角色权限功能对齐清单](../requirements/三端角色权限功能对齐清单.md)、商户 App 交接文档模块 3/7/11–19
创建：2026-11-09 · 最后更新：2026-12-24（加 §8：线上订单功能码）

## 背景

门店建好（或收款开通）后，每家店都应**默认能收款**；餐饮、零售、服务业各自的作业功能则要门店选了对应 Plan 才开放。
现在端上要自己拼三处数据才能决定一个入口显示什么：`/biz/context` 的权限码、`/biz/stores/{storeNo}/context` 的权益、
`/biz/payment/collect-status` 的收款开通状态。三处各推一遍，迟早出现「看得见但点了报错」或「买了却没入口」。

本设计给出一张**功能矩阵**（功能 × 方案档 × 角色），并提供两个只读接口，由服务端一次算好：

1. `GET /biz/business-types/{typeCode}/feature-matrix`：某个经营类型的三档方案分别包含哪些功能、默认角色能用到哪一级。用于开店选方案、方案比较页。
2. `GET /biz/stores/{storeNo}/features`：**当前用户在当前门店**每个功能的状态与下一步。用于工作台入口裁剪、锁定态与引导。

## §0 对账一 · 需求 → 设计

| AC | 需求（Given / When / Then） | 落点 |
|---|---|---|
| AC1 | Given 经营类型已发布三档方案，When 读 feature-matrix，Then 返回每个功能在 FREE/PRO/CHAIN 是否包含、最低档 `minTier`、6 个预置角色的 `NONE/USE/MANAGE`；功能所需权益码不在该类型任何一档方案里的，不返回 | `StoreFeatureMatrix#forBusinessType` · `BizStoreFeatureController#matrix` |
| AC2 | Given 新店只有 FREE 且收款已开通，When 店主读 features，Then 基础功能（收款等）`AVAILABLE`；行业功能 `NEED_PLAN`，带 `requiredTier`，`nextAction=VIEW_SUBSCRIPTION` | `StoreFeatureMatrix#forStore` |
| AC3 | Given 同上但读的人没有采购权（店长、店员），Then 行业功能 `NEED_PLAN` + `nextAction=CONTACT_OWNER` | 同上（沿用 `AccessDecision.nextActionFor(status, canProcure)`） |
| AC4 | Given 门店收款未开通，Then 依赖收款的功能 `NEED_PAY_ACTIVATION`，有 `biz:finance` 的人 `nextAction=APPLY_PAYMENT`，否则 `CONTACT_OWNER`；收款状态读取失败时为 `CHECK_UNAVAILABLE` + `RETRY_CHECK`，不当成未开通 | 同上 |
| AC5 | Given 方案已含该功能，但当前用户角色没有它的任一使用权限码，Then `NO_PERMISSION` + `CONTACT_OWNER`；`canManage` 按管理权限码单独判；自定义角色以 `BizContext#effectivePerms` 为准 | 同上 |
| AC6 | Given 权益已过期 / 未开始 / 被撤销，Then 分别为 `PLAN_EXPIRED` / `NOT_STARTED` / `REVOKED`，下一步与端准入一致，并带 `effectiveUntil` | 同上 |
| AC7 | Given 旧模型门店（`commerceModel=LEGACY`），Then 不做方案拦截：只按角色与收款开通判，`currentTier=null` | 同上 |
| AC8 | 两个端点都在路由策略里登记（账号通道 / 门店引导通道），权限表达式登记在 `BizEndpointPermTest` | `CommerceRoutePolicy#match` · `BizEndpointPermTest` |

**孤立项**：无。功能名称不在服务端本地化（端上按 `featureCode` 翻译），因此不新增 i18n 词条。

## §1 现状与影响面

- **方案与权益已有**（commerce 模块）：经营类型 → 三档方案（`PlanTier` FREE/PRO/CHAIN，每档一组 `entitlementCodes`）→ 门店权益（`FoundationQueryFacade#store` 的 `Entitlements.items[]`，含 `commercialStatus`）。运营在「经营类型、业务端与 Plan」里发布，FREE 必含 `END_BIZ_APP`。
- **角色已有**：`BizPerms` 6 个预置角色（OWNER 为 `*`），自定义角色经 `BizContext#effectivePerms` 生效。
- **收款开通已有**：`BizPaymentAppService#collectStatus(storeNo)`（本地或远程 pay-svc）。
- **可复用**：`AccessDecision.nextActionFor(status, canProcure)`（下一步动作同一套词）；`ShopCommerceActorAdapter.current()`；`HostStoreContext` 的取数方式。
- **会被改到**：`CommerceRoutePolicy#match`（两条登记）；`BizEndpointPermTest`（两条登记）；预置角色店长、店员的授权（V640，§4-1 / §4-1a）。
- **明确不受影响**：现有端点的入参、出参不变；鉴权只有 V640 带来的预置角色授权变化，商家自定义角色不动；**本次只给端上展示用，不在服务端新增按功能拦截**（服务端拦截仍是各接口自己的权限码 + 业务端准入，见 §4 后续）。

## §2 方案

### 功能矩阵（建议发布配置）

功能的**权益码**写在代码里（`StoreFeature`），某个经营类型的**哪一档包含哪个权益码**由运营发布的方案决定 —— 下面「档位」列是建议发布值，接口返回的是实际发布数据。

权益码约定（运营在「业务端」目录登记，`scope=STORE`，`allowedBusinessTypes` 填适用的经营类型）：

| 权益码 | 含义 | 适用经营类型（建议） | 建议档位 |
|---|---|---|---|
| `END_BIZ_APP`（已有） | 商户 App 基础：收款、商品、订单、门店、员工、列印、评价、方案 | 全部 | FREE 起（必含） |
| `END_APP_POS`（已有） | 感应收款 / POS | 全部 | PRO 起 |
| `END_RETAIL` | 零售进阶：进销存、团购、线上订单 | 零售 | PRO 起 |
| `END_FNB` | 餐饮作业：点餐单、菜单、桌台、出品看板、餐饮报表 | 餐饮 | PRO 起 |
| `END_SERVICE` | 服务业作业：预约、服务项目、排班技师、服务报表 | 服务业 | PRO 起 |
| `END_MARKETING` | 会员与营销 | 全部 | PRO 起 |
| `END_CHAIN` | 连锁：跨店管理、考勤工资 | 全部 | CHAIN |

功能 × 档位 × 角色（`U`=能用，`M`=能管理，`-`=默认没有；OWNER 恒为 M；「收款前置」=要先开通收款）：

| featureCode | 功能 | 分组 | 权益码 | 收款前置 | 使用权限（任一） | 管理权限（任一） | FREE | PRO | CHAIN | 店长 | 店员 | 理货 | 配送 | 客服 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `COLLECT` | 收款记录、查找、详情 | BASE | END_BIZ_APP | ✓ | `mch:pay:order:view` | `mch:pay:refund` | ✓ | ✓ | ✓ | U | U | - | - | - |
| `COLLECT_QR` | 本店收款码 | BASE | END_BIZ_APP | ✓ | `mch:pay:qr` | `mch:pay:qr` | ✓ | ✓ | ✓ | - | - | - | - | - |
| `CASHIER` | 收银台、付款链接 | BASE | END_BIZ_APP | ✓ | `mch:pay:collect` | `mch:pay:collect` | ✓ | ✓ | ✓ | M | - | - | - | - |
| `PAY_STATEMENT` | 收款汇总、资金 | BASE | END_BIZ_APP | ✓ | `mch:pay:statement` | — | ✓ | ✓ | ✓ | - | - | - | - | - |
| `PAY_ACTIVATION` | 开通收款 | BASE | END_BIZ_APP |  | `biz:finance` | `biz:finance` | ✓ | ✓ | ✓ | - | - | - | - | - |
| `STORE_PROFILE` | 门店资料 | BASE | END_BIZ_APP |  | `biz:store` | `biz:store:admin` | ✓ | ✓ | ✓ | U | - | - | - | - |
| `STAFF` | 员工与角色 | BASE | END_BIZ_APP |  | `biz:store:admin` | `biz:store:admin` | ✓ | ✓ | ✓ | - | - | - | - | - |
| `SUBSCRIPTION` | 方案、商城采购 | BASE | END_BIZ_APP |  | （门店成员） | `biz:store:admin` | ✓ | ✓ | ✓ | U | U | U | U | U |
| `PRINT` | 列印 | BASE | END_BIZ_APP |  | `biz:print:read` | `biz:print:config` | ✓ | ✓ | ✓ | M | U | - | - | - |
| `REVIEW` | 评价 | BASE | END_BIZ_APP |  | `biz:review` | `biz:review` | ✓ | ✓ | ✓ | M | - | - | - | M |
| `GOODS` | 商品 | BASE | END_BIZ_APP |  | `biz:goods` `biz:stock` | `biz:goods` | ✓ | ✓ | ✓ | M | U | U | - | - |
| `ORDERS` | 订单与履约 | BASE | END_BIZ_APP |  | `biz:order:view` `biz:receive` `biz:verify` `biz:ship` | `biz:aftersale` | ✓ | ✓ | ✓ | M | U | U | U | M |
| `SOFTPOS` | 感应收款 | POS | END_APP_POS | ✓ | `biz:receive` | — | - | ✓ | ✓ | U | U | U | - | - |
| `INVENTORY` | 进销存 | RETAIL | END_RETAIL |  | `biz:stock` | `biz:goods` | - | ✓ | ✓ | M | U | U | - | - |
| `GROUP_BUY` | 团购 | RETAIL | END_RETAIL |  | `biz:campaign` | `biz:campaign` | - | ✓ | ✓ | M | - | - | - | - |
| `ONLINE_ORDER` | 线上订单、线上售后、配送任务（§8） | RETAIL | END_RETAIL |  | 同 `ORDERS` | 同 `ORDERS` | - | ✓ | ✓ | 同 `ORDERS` | | | | |
| `FNB_ORDERING` | 点餐单、排队叫号、入座 | FNB | END_FNB |  | `biz:order:view` `biz:verify` | `biz:aftersale` | - | ✓ | ✓ | M | U | - | U | M |
| `FNB_MENU` | 菜单、沽清、剩余份数 | FNB | END_FNB |  | `biz:order:view` `biz:goods` | `biz:goods` | - | ✓ | ✓ | M | U | - | U | U |
| `FNB_TABLES` | 桌台与桌码 | FNB | END_FNB |  | `biz:verify` `biz:store` | `biz:store` | - | ✓ | ✓ | M | U | - | - | - |
| `FNB_KITCHEN` | 出品看板 | FNB | END_FNB |  | `biz:receive` | `biz:aftersale` | - | ✓ | ✓ | M | U | U | - | - |
| `FNB_REPORT` | 营业日报、日结 | FNB | END_FNB |  | `biz:order:view` | `biz:finance` `biz:store` | - | ✓ | ✓ | U | U | - | U | U |
| `SVC_BOOKING` | 预约、签到、改约、结账 | SERVICE | END_SERVICE |  | `biz:booking:view` `biz:booking:manage` | `biz:booking:manage` | - | ✓ | ✓ | M | U | - | - | - |
| `SVC_CATALOG` | 服务项目、门店政策 | SERVICE | END_SERVICE |  | `biz:store` | `biz:store` | - | ✓ | ✓ | M | - | - | - | - |
| `SVC_SCHEDULE` | 技师、资源、排班 | SERVICE | END_SERVICE |  | `biz:store` `biz:store:admin` | `biz:store:admin` | - | ✓ | ✓ | - | - | - | - | - |
| `SVC_REPORT` | 服务业报表 | SERVICE | END_SERVICE |  | `biz:customer` | — | - | ✓ | ✓ | U | - | - | - | - |
| `MEMBERS` | 会员 | MARKETING | END_MARKETING |  | `biz:customer` | `biz:customer` | - | ✓ | ✓ | M | - | - | - | - |
| `CAMPAIGN` | 营销活动 | MARKETING | END_MARKETING |  | `biz:campaign` | `biz:campaign` | - | ✓ | ✓ | M | - | - | - | - |
| `CHAIN_OPS` | 连锁跨店管理 | CHAIN | END_CHAIN |  | `biz:store:admin` | `biz:store:admin` | - | - | ✓ | - | - | - | - | - |
| `HR` | 考勤与工资 | CHAIN | END_CHAIN |  | `biz:store:admin` | `biz:store:admin` | - | - | ✓ | - | - | - | - | - |

角色列是从 `BizPerms` 预置角色**算出来**的（接口也是现算），不是另一份手写表。值得产品留意的几处：

- `SVC_BOOKING`：店长看与管、店员只看，由 V640 写进预置角色（§4-1）。
- `SVC_CATALOG`、`SVC_SCHEDULE`：按美业接口实际判权对齐（开发计划 B2 审计）。服务项目与门店政策是 `biz:store`；房间、班次、技能、请假是 `biz:store`；技师建档与登录账号是 `biz:store:admin`。所以 `SVC_SCHEDULE` 有任一个就能用，`biz:store:admin` 才算能管（2026-12-25，逐条接口见 [TDD-店长预约权限](TDD-店长预约权限.md) §2.1）。预置店长两个都没有，要店主另外给。
- `COLLECT`、`CASHIER`：店长、店员的收款权限 `BizPerms` 早有，但库里一直没有（判权读库），V640 一并补齐（§4-1）。
- `COLLECT_QR`、`PAY_STATEMENT`：沿用「店长也碰不了钱」的既有规则，默认只有店主。
- 餐饮权限码取自已实现的 `/biz/x/food/*`（`food-system-design.json`），服务业取自 `beauty-api-design.json`（读 = view 或 manage，写 = manage）；不另造专用码（§4-3）。

### 状态与下一步

`/features` 每个功能按下面顺序判，**第一条不满足的就是它的状态**：

| 顺序 | 判什么 | 不满足时 `status` | `nextAction` |
|---|---|---|---|
| 1 | 该经营类型的方案里有没有这个权益码 | （不返回该功能） | — |
| 2 | 门店该权益码的商业状态（旧模型门店跳过） | `NEED_PLAN` / `PLAN_EXPIRED` / `NOT_STARTED` / `REVOKED` | 有采购权 `VIEW_SUBSCRIPTION`，否则 `CONTACT_OWNER`；未开始 `WAIT_FOR_START`；撤销 `CONTACT_ADMIN` |
| 3 | 当前用户有没有任一使用权限码 | `NO_PERMISSION` | `CONTACT_OWNER` |
| 4 | 需要收款前置的，门店收款是否已开通 | `NEED_PAY_ACTIVATION`（读失败为 `CHECK_UNAVAILABLE`） | 有 `biz:finance` 为 `APPLY_PAYMENT`，否则 `CONTACT_OWNER`；读失败 `RETRY_CHECK` |
| — | 全部满足 | `AVAILABLE` | `ENTER` |

先判商业、再判角色：店员看到「需要升级方案」比看到「没有权限」更接近事实，也与端准入（`EndAccessFacade`）的先后一致。

### 契约变更

- 端点：
  - `GET /biz/business-types/{typeCode}/feature-matrix` —— `@perm.merchantAccount()`，账号通道（与 `/plans` 同）。
  - `GET /biz/stores/{storeNo}/features` —— `@perm.memberOfSelectedStore(#storeNo)`，门店引导通道（与 `/context` 同）。
- 库表 / 迁移：`V640__default_role_perms_booking_and_pay.sql`（只改预置角色数据，不改表结构；166 的应用账号可直接执行）。
- 权限码：无新增；预置角色授权变化见 §4-1、§4-1a。
- i18n：无（`featureCode`、`status`、`nextAction` 都是机器码，端上翻译）。
- 配置项：无。权益码 `END_RETAIL` / `END_FNB` / `END_SERVICE` / `END_MARKETING` / `END_CHAIN` 是**目录数据约定**，由运营登记与发布；没登记的码，对应功能不出现在两个接口里。

### 关键接口

```
GET /biz/business-types/{typeCode}/feature-matrix
Accept-Language: zh-Hant
→ {
  "businessTypeCode": "FNB", "catalogVersion": 12, "status": "PUBLISHED",
  "tiers":  [{"tier": "FREE", "planNo": "…", "displayName": "免費版", "purchaseAvailable": false}, …],
  "roles":  ["OWNER", "MANAGER", "CLERK", "PICKER", "COURIER", "CS"],
  "features": [{
    "featureCode": "FNB_ORDERING", "group": "FNB", "entitlementCode": "END_FNB",
    "requiresPayActivation": false, "minTier": "PRO",
    "tiers": {"FREE": false, "PRO": true, "CHAIN": true},
    "usePerms": ["biz:order:view"], "managePerms": ["biz:aftersale"],
    "roles": {"OWNER": "MANAGE", "MANAGER": "MANAGE", "CLERK": "USE", "PICKER": "NONE", "COURIER": "USE", "CS": "MANAGE"}
  }, …]
}

GET /biz/stores/{storeNo}/features
→ {
  "storeNo": "S…", "businessTypeCode": "FNB", "commerceModel": "STORE_V1",
  "currentTier": "FREE", "entitlementVersion": 7, "serverNow": 1762650000000, "nextBoundaryAt": null,
  "payActivation": "ACTIVE",            // ACTIVE | NOT_ACTIVE | UNKNOWN
  "features": [
    {"featureCode": "COLLECT", "group": "BASE", "entitlementCode": "END_BIZ_APP",
     "status": "AVAILABLE", "nextAction": "ENTER", "requiredTier": "FREE",
     "effectiveUntil": null, "canUse": true, "canManage": true},
    {"featureCode": "FNB_ORDERING", "group": "FNB", "entitlementCode": "END_FNB",
     "status": "NEED_PLAN", "nextAction": "VIEW_SUBSCRIPTION", "requiredTier": "PRO",
     "effectiveUntil": null, "canUse": false, "canManage": false}
  ]
}
```

- `features` 顺序固定（按 `StoreFeature` 声明顺序），端上可直接渲染。
- `canUse` = `status == AVAILABLE`；`canManage` = `canUse` 且有任一管理权限码（无管理码的功能恒为 false）。
- `requiredTier`：该类型已发布方案里包含此权益码的最低档；旧模型门店为 null。
- `effectiveUntil`：该权益码当前连续有效期的结束（毫秒，null = 长期或未生效）。
- 端上应在切店、购买/续费完成、`serverNow ≥ nextBoundaryAt` 时重读。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-app/src/main/java/ai/neargo/shop/portal/biz/feature/StoreFeature.java` | 功能注册表：featureCode、分组、权益码、收款前置、使用/管理权限码 |
| 新增 | `backend/shop-app/src/main/java/ai/neargo/shop/portal/biz/feature/StoreFeatureMatrix.java` | 纯函数：由方案目录 + 预置角色算矩阵；由门店上下文 + 有效权限 + 收款状态算门店功能态 |
| 新增 | `backend/shop-app/src/main/java/ai/neargo/shop/portal/biz/BizStoreFeatureController.java` | 两个端点，取数后交给 `StoreFeatureMatrix` |
| 修改 | `backend/commerce/commerce-spring-boot-starter/src/main/java/ai/neargo/commerce/starter/security/CommerceRoutePolicy.java` | 账号通道加 `feature-matrix`；门店引导读加 `features` |
| 修改 | `backend/shop-app/src/test/java/ai/neargo/shop/arch/BizEndpointPermTest.java` | 登记两个端点的权限表达式 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/portal/biz/feature/StoreFeatureMatrixTest.java` | AC1–AC7 |
| 新增 | `backend/commerce/commerce-spring-boot-starter/src/test/java/ai/neargo/commerce/starter/security/StoreFeatureRoutePolicyTest.java` | AC8 |
| 修改 | `backend/shop-base-auth/src/main/java/ai/neargo/shop/auth/BizPerms.java` | 店长加预约看/管，店员加预约看（§4-1） |
| 新增 | `backend/shop-app/src/main/resources/db/migration/V640__default_role_perms_booking_and_pay.sql` | 预置角色补授预约与收款（§4-1、§4-1a） |

### 实施计划

1. 先写 `StoreFeatureMatrixTest`（红）→ `StoreFeature` + `StoreFeatureMatrix`（绿）。
2. 先写 `StoreFeatureRoutePolicyTest`（红）→ 改 `CommerceRoutePolicy`（绿）。
3. `BizStoreFeatureController` + `BizEndpointPermTest` 登记；跑 `ArchitectureTest`、`BizEndpointPermTest`。
4. 消融：注掉「收款前置」与「商业状态」两处判断，对应测试必须变红。

## §4 决定与执行（2026-11-09）

后续开发计划（合流、App 接入、各行业上线、服务端拦截）见 [B端门店功能矩阵-开发计划-2026-11-09](./B端门店功能矩阵-开发计划-2026-11-09.md)。

| # | 原待决 | 决定 | 执行 |
|---|---|---|---|
| 1 | 预约权限要不要默认给店长、店员 | **给**：店长 `biz:booking:view` + `biz:booking:manage`，店员 `biz:booking:view`；理货、配送、客服不给 | `BizPerms.ROLE_PERMS` + `V640__default_role_perms_booking_and_pay.sql`；`BizRoleSeedTest` 对账 |
| 1a | （实施中发现）店长、店员的收款权限只在 Java 表里、库里没有 | **补齐**：店长 `mch:pay:order:view` + `mch:pay:collect`，店员 `mch:pay:order:view`，与 `BizPerms` 早已写明的意图一致 | 同上 V640。此前 `BizRoleSeedTest#seedMatchesBizPerms` 在基线上就是红的，现在转绿 |
| 1b | （部署后发现，执行方案 D1 / W1.1）166 的 `mch_role` 没有 `entity_no='*'` 的预置行，V637、V640 的补授只改到 0 行，店长店员登录后 `perms` 为空 | **补齐缺失行**：按「V71 初始数据 + 之后所有补授」写入六个预置角色；已有行一律不动 | `V642__builtin_role_backfill.sql`（逐行 `INSERT IGNORE`，只写数据、无 DDL，可重复执行）；`BizRoleSeedTest#backfillMatchesTheSeedStateBeforeIt` 对账。是否真缺仍以 W0.4 在 166 上查询为准，不缺时它是空操作 |
| 2 | 零售的商品、订单进不进 PRO | **不进**：商品、订单是各行业都要的卖货基础，归 `END_BIZ_APP`（FREE 即有）；零售 PRO 只收进销存、团购 | `StoreFeature` 中 `GOODS`、`ORDERS` 改归 `BASE` |
| 3 | 餐饮、服务业要不要专用权限码 | **不要**：后端已实现的 `/biz/x/food/*` 用的就是 `biz:order:view / verify / receive / aftersale / finance`，美业设计用 `biz:booking:*`；功能矩阵对齐它们 | `StoreFeature` 餐饮 5 行、`SVC_BOOKING` 改权限码 |
| 4 | 服务端按功能拦截 | **现在不加逐请求拦截**，见下 | 本次只做展示判定；拦截按下面的方案在 App 接入业务端会话时落地 |
| 5 | 新权益码谁来登记 | **运营在运营端发布**，不用 SQL 硬塞（发布器要校验端验收、三档超集、FREE 必含端） | 见下「运营发布手册」 |

### 4-4 服务端拦截为什么不现在加

- 读门店权益要走 `FoundationQueryService#store`，它会锁订阅账户行（`mch_subscription_account`，`lockSubscriptionAccount`）。挂到进销存、出品看板这类高频接口上，同一家店的请求会被串行化。
- 框架里现成的拦截是业务端会话：`POST /biz/stores/{storeNo}/end-sessions` 换一张端上下文令牌，之后请求带令牌头，`CommerceRoutePolicy` 的 `END_PROTECTED` 通道验令牌，不再逐请求查库。这要求 App 先换令牌，现在的 App 还没接，直接把路由改成 `END_PROTECTED` 会让现有门店全部被拒。
- **落地方案**（App 接入时做，作为后续任务）：
  1. `CommerceRoutePolicy#endCode / entryPermissions` 认识 `END_RETAIL / END_FNB / END_SERVICE / END_MARKETING / END_CHAIN`（`END_RETAIL`、`END_FNB` 已认，后者见 [TDD-子行业与能力端验收](./TDD-子行业与能力端验收.md) A3）；
  2. 把 `/biz/inventory/**`、`/biz/group*`（零售）、`/biz/x/food/**`（餐饮）、预约与排班接口（服务业）、`/biz/member*` 与营销（营销）登记为 `END_PROTECTED` 并绑对应权益码；
  3. App 在 `/features` 返回某功能 `AVAILABLE` 时调 `end-sessions` 换令牌并缓存到 `nextBoundaryAt`；
  4. 旧模型门店不走这条通道，行为不变。
- 在此之前，商业限制靠界面（`/features` 的锁定态），授权限制仍由每个接口自己的权限码保证。

### 4-5 运营发布手册

运营端「经营类型、业务端与 Plan」页面操作，或直接调运营接口（需 `commerce:catalog:edit` / `commerce:catalog:publish`）：

1. **登记业务端**：`POST /ops/business-ends`，每个码一条，`scope=STORE`，`clientId` 填商户 App，`allowedBusinessTypes` 填适用类型：

   | code | entitlementCode | allowedBusinessTypes（按实际类型码填） |
   |---|---|---|
   | `RETAIL` | `END_RETAIL` | 零售类 |
   | `FNB` | `END_FNB` | 餐饮类 |
   | `SERVICE` | `END_SERVICE` | 服务业类 |
   | `MARKETING` | `END_MARKETING` | 全部 |
   | `CHAIN` | `END_CHAIN` | 全部 |

   端要走完验收（`releaseStatus=VERIFIED`，带验收记录引用）才会出现在门店权益里；未验收的端，两个功能接口都不返回对应功能。
2. **改方案版本**：每个经营类型 `POST /ops/industry-plans/{planNo}/versions`，PRO 加「行业码 + `END_MARKETING` + `END_APP_POS`」，CHAIN 在 PRO 基础上加 `END_CHAIN`；FREE 保持只有 `END_BIZ_APP`。
3. **整体发布**：`POST /ops/business-types/{typeCode}/plan-publications`（三档版本 + SKU 版本 + `expectedCatalogVersion`）。
4. **验证**：用店主账号调 `GET /biz/business-types/{typeCode}/feature-matrix`，确认行业功能 `minTier=PRO`、连锁 `minTier=CHAIN`；再对一家 FREE 门店调 `GET /biz/stores/{storeNo}/features`，确认行业功能为 `NEED_PLAN`。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 | 消融验证 |
|---|---|---|---|
| AC1 | `StoreFeatureMatrixTest#matrixForBusinessType` | ✅ | — |
| AC2 | `StoreFeatureMatrixTest#freeStoreOwner` | ✅ | 注掉商业状态判断 → 红 ✅ |
| AC3 | `StoreFeatureMatrixTest#freeStoreWithoutProcurement` | ✅ | 注掉商业状态判断 → 红 ✅ |
| AC4 | `StoreFeatureMatrixTest#payActivation` | ✅ | 注掉收款前置判断 → 红 ✅ |
| AC5 | `StoreFeatureMatrixTest#rolePermissions` | ✅ | — |
| AC6 | `StoreFeatureMatrixTest#entitlementLifecycle` | ✅ | 注掉商业状态判断 → 红 ✅ |
| AC7 | `StoreFeatureMatrixTest#legacyStore` | ✅ | — |
| AC8 | `StoreFeatureRoutePolicyTest`（2 个）· `BizEndpointPermTest` | ✅ | 改路由策略前先跑：2 个都红（`expected <ACCOUNT>/<BOOTSTRAP> but was <DENY>`）✅ |
| §4-1 / 4-1a | `BizRoleSeedTest#seedMatchesBizPerms` · `StoreFeatureMatrixTest#bookingDefaultRoles` | ✅ | 删掉 V640 里店员预约那行 → `BizRoleSeedTest` 红 ✅；改前基线上它因收款权限缺漏本就是红的 |
| §4-1b | `BizRoleSeedTest#backfillMatchesTheSeedStateBeforeIt`（六行齐全、权限 = V642 之前所有迁移叠加的结果、不含改写或删除语句）· `SchemaGeneratorTest`（H2 重放后仍为 V71 的六行） | ✅ | 先写测试、文件不存在时红 ✅；断言最初用子串匹配 `UPDATE` 误中列名 `updated_at`，改为只匹配行首语句 |
| §4-2 | `StoreFeatureMatrixTest#matrixForBusinessType` / `#freeStoreOwner`（商品、订单 FREE 可用） | ✅ | — |
| §4-3 | `StoreFeatureMatrixTest#foodPermissionsFollowFoodApis` | ✅ | — |

```
Tests run: 10, Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.portal.biz.feature.StoreFeatureMatrixTest
Tests run: 3,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.arch.BizRoleSeedTest
Tests run: 10, Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.scenario.BizPermsTest
Tests run: 7,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.scenario.BizPaymentLinkFlowTest
Tests run: 3,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.scenario.PersonnelOperatorProtocolTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.shop.portal.biz.HostStoreContextTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.commerce.starter.security.StoreFeatureRoutePolicyTest
Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.commerce.starter.security.MallRecoveryRoutePolicyTest
Tests run: 3,  Failures: 0, Errors: 0, Skipped: 0 | ai.neargo.commerce.starter.security.EndContextBindingTest
Tests run: 12, Failures: 1 | ai.neargo.shop.arch.BizEndpointPermTest      ← 存量，见下
Tests run: 10, Failures: 1 | ai.neargo.shop.scenario.MerchantRoleFlowTest ← 存量，见下
```

存量红（基线 `origin/codex/ai-shop-codex` fc070b2d4 就有，失败清单里没有本次的端点或类）：
`BizEndpointPermTest#everyBizEndpointHasADecision`（15 个 `/biz/inventory/food-*`、`/biz/personnel`、`/biz/service-orders/*` 等未登记）；
`ArchitectureTest` 5 条（Mapper、Port 包位、全限定名、定时任务锁、Service 接口化），均指向其他模块；
`MerchantRoleFlowTest#assignablePermsComeFromBackend`：可勾清单只读 `BizPerms.LABELS`（本次未改），钉死的期望没跟上 service-task、booking、cash 等早已加进 LABELS 的码。

`*IT` 结尾的美业 / 人员场景测试要真 MySQL，本次没跑。

控制器 `BizStoreFeatureController` 只取数并转交，没有单独的 MockMvc 测试；它的判权由 `BizEndpointPermTest` 登记核对。

## §6 对账二 · 设计 → 实现

两次提交：`4cced4691`（矩阵与接口）＋ 本次（§4 决定）。`git show --stat` 见各自提交；文件与 §2 模块设计一致，另有：

| 差异 | 说明 |
|---|---|
| TDD 里没有、实际改了的文件 | `openapi-b-onboarding.json` + `backend-ui-delivery-onboarding.json`：两个端点的调用方是 Flutter 商户 App（ai-shop-bapp），按仓库规矩登记进它的 OpenAPI 契约与分阶段交付清单；`schema-test.sql` 由 `gen-test-schema.py` 从 V640 生成；其余 `docs/technical/reference/*`、`README.md` 是生成器产物 |
| TDD 列了、实际没动的文件 | 无 |

### 偏差说明

实施计划第 1 步的测试与实现是同一轮写的，没有先单独跑红；用消融补证（见 §5）。
§4-1a（补收款权限）不在原设计里，是做 §4-1 时 `BizRoleSeedTest` 暴露的存量缺口；它直接决定矩阵里「收款」一行对店长店员是否属实，所以一并修。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-11-09 | §4 五项定案并执行：预约与收款预置授权（V640）、商品订单归基础、餐饮服务业权限码对齐既有接口；拦截方案与运营发布手册写入 §4-4 / §4-5 |
| 2026-11-09 | 草稿；实现完成，未提交。闸门：`check-app-backend-orphan` / `check-app-contract` / `check-controller-cohesion` / `check-generated-docs` / `check-i18n-orphan` / `gen-ui-catalog --check` 绿；`check-sql-portability` 红为存量（本次未改 SQL）。后端测试只跑了 shop-app 与 commerce starter 的上述类，没跑全量 |

## §8 线上订单功能码 `ONLINE_ORDER`（D32，2026-12-24）

状态：代码已实现，在分支上、未合入。来源：[零售-核心链路验证](零售-核心链路验证-2026-12-23.md) §10.4 的 D32。

**原因。** App 的功能清单只来自 `GET /biz/store/features`，由 `StoreFeature` 枚举算出，不在库里。枚举里没有 `ONLINE_ORDER`，任何门店都拿不到；Pocket 读到清单后，清单里没有的码一律算没开通，所以线上订单分页、线上售后、配送任务三个入口都不出现。后端没有等价的码：`ORDERS` 是全部订单的基础功能，各行业都有，不能区分有没有线上单。所以该补的是后端，Pocket 不用改。

**做法。** 在枚举里登记一条，其余照现有规则自动生效：

| 项 | 取值 | 为什么 |
|---|---|---|
| 权益码 | `END_RETAIL` | 与团购 `GROUP_BUY` 同类；App 只在零售门店显示这几个入口；不用新开业务端、不用重发方案 |
| 权限 | 与 `ORDERS` 相同 | 就是同一批订单接口；店主有全部，配送员看自己的任务走 `biz:delivery:self`，不经过这个码 |
| 收款前置 | 不要求 | 线上单有当面付，没开通线上收款也要能接单 |

**哪些门店会有。** 方案里含 `END_RETAIL` 的门店可用（建议发布值是专业版起，实际以运营发布的方案为准）；没买的零售门店返回 `NEED_PLAN` 并带最低档；方案目录里没有 `END_RETAIL` 的行业不返回这个码。旧模型门店照旧不看方案。

**与产品套餐清单的差别（待用户定）。** Pocket 的套餐清单把线上订单列在**成长版**，现在专业版也会有，因为后端分不出这两档：团购同样列在成长版、同样挂 `END_RETAIL`。要按成长版卖，得新开一个业务端权益码，由运营登记、验收并重发零售方案；重发之前所有门店都会没有线上订单。建议先照现在这样放开，和团购、储值等成长版功能一起分档。

**同类缺口。** Pocket 还在等五个码：`STORED_VALUE`、`MEMBER_REACH`、`REPORT_ADV`、`ONLINE_BOOKING`、`SCAN_ORDER`，后端都没有登记，对应入口同样进不去。不在本次范围。

**契约。** 接口结构不变，`features[]` 多一项；没有迁移、配置、权限码的变化。角色模板（`RoleTemplatePolicy`）按功能裁剪可授权限，新码的权限是 `ORDERS` 的同一组，裁剪结果不变。

**测试。** `StoreFeatureMatrixTest#onlineOrderFollowsTheRetailEnd`：登记之前因取不到这个码而失败，登记之后通过。
