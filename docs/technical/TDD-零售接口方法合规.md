# TDD-零售接口方法合规

状态：已实现、待合入（2026-12-22，分支 `claude/retail-t6-methods-7f0248`，未合入 v2、未部署）
关联：[TDD-接口路径不带参数-全量](TDD-接口路径不带参数-全量.md) §0 规范与待办 O-1、O-2 · [零售-任务清单](零售-任务清单.md) T6.2、T6.4、T6.5 · [零售-接口库表代码评审](零售-接口库表代码评审.md) A2、A3、A4、A6、A10
创建：2026-12-22

零售商户端有 38 个接口的路径已经固定，但方法或分流方式不合 12-22 的规范。本篇给每一个补上合规写法，旧写法留着。只改后端，运营端和 Pocket 之后再切。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 26 个路径没有参数、方法是 PUT、DELETE、PATCH 的接口，各有一个 POST 写法 | 23 个在控制器里加处理方法，3 个（收银口令）在映射表加行，见 §2.1 |
| AC2 | 7 个有固定 URL、方法仍是 PUT 的接口，各有一个 POST 写法 | 映射表追加 5 行，1 行原来就有，见 §2.2 |
| AC3 | 5 个用 POST 做的查询，各有一个 GET + 查询串写法 | 2 个加处理方法，3 个在映射表加行，见 §2.3 |
| AC4 | 先实测：`model=unified` 放在请求体而不在查询串时，请求落到哪个处理器 | `RetailMethodPairsFlowTest#model_in_the_json_body_lands_on_the_old_handler`，结论见 §1 |
| AC5 | 活动新模型有一组独立的固定地址，不靠查询串分流 | `BizVersionedActivityController` 加 5 个处理方法，见 §2.4 |
| AC6 | 新写法的门店准入、权限码、业务结果与旧写法相同 | 准入两处登记；`RetailMethodPairsTest` 逐对核对；`RetailMethodPairsFlowTest` 逐对请求 |
| AC7 | 旧写法照常可用，标 `@Deprecated` 并写明替代地址 | 旧处理方法不删 |

孤立项：没有。

## §1 现状与影响面

**为什么分两种做法。** 路径里没有参数的接口，映射表原来收不了（表只收带 `{参数}` 的模板），所以在控制器里加处理方法。路径里还带参数的接口，控制器要等总 TDD 的第三阶段才改，现在只在映射表里加行。

**收银口令 3 个为什么不加处理方法。** 它们用 `@apiActionGuard.check()` 判权，守卫按「方法 + 路径 + 处理方法名」三样去冻结表 `biz-p0-legacy.tsv` 和库里 `V763` 登记的数据里找规则，找不到就拒绝。加一个新处理方法要同时改冻结表、库里的数据、`check-biz-p0.py` 写死的 95 条与 113 条、`P0-接口迁移与对比.tsv` 的 145 行。这些归总 TDD 的 C-8。所以这 3 个走映射表：网关把 `POST …/update` 改写成原来的 PUT，守卫看到的还是原来那一条。为此映射表放开一种行：模板不带参数、只改方法。

**AC4 实测结论。** `model` 放在 JSON 请求体时，四个地址全部落到旧模型的 `BizActivityController`。Spring 的 `params` 条件只看查询串和表单参数，不读 JSON。保存接口最危险：新模型的请求体被旧处理器按旧结构解析，不认识的字段被忽略，请求不会报「地址不对」。评审 A6 的推断成立。

**按路径写的规则有哪几处，本次怎么处理。**

| 位置 | 作用 | 本次 |
|---|---|---|
| `CommerceRoutePolicy` | 账号级、管理空间、门店收款设置的准入 | 登记 8 条新路径 |
| `ShopStoreMemberRoutes` | 门店成员即可进的经营接口 | 登记 14 条新路径；其余落在已有的按族登记里 |
| `BizEndpointPermTest` 的权限表 | 每个 `/biz` 路径要什么权限码 | 新路径逐条登记，码与旧路径相同 |
| `BizResourceAuthorization` | 管理空间接口的授权证据 | 6 个新处理方法逐条登记 |
| `biz-p0-legacy.tsv`、库里 `V763` | 守卫的冻结规则 | 不动（见上） |

**顺带发现的旧缺口（不在本次范围，没有改）。** 两个旧写法在新模型门店上本来就过不了准入，会回 70006。`PUT /biz/invoices/buyer-preferences` 没有登记，它的新写法落在已有的 `/biz/invoices` 按族登记里，能过（对照表里标 `OLD_DENIED`）。`/biz/pricing-tax-settings` 的 GET 和 PUT 都没有登记，本次新写法也没有登记，新旧都被拒，保持一致，留给归属会话决定。

不受影响：运营端、Pocket、H5；库表；权限码；i18n；配置项。

## §2 方案

### 契约变更

- 端点：新增 41 个写法（30 个处理方法 + 映射表 11 行），旧写法不变。
- 库表、权限码、i18n、配置项：没有。

命名只有三条：PUT、PATCH 改成原路径加 `/update`；DELETE 改成原路径加 `/delete`；POST 查询改成 GET，路径取资源的单数。不为个别接口另起动作词（动作词表在任务清单 T6.7 待定）。

### 2.1 路径没有参数、方法待改（26 个）

| 旧写法 | 新写法 | 权限 | 做法 |
|---|---|---|---|
| `PUT /biz/payment/store-method` | `POST /biz/payment/store-method/update` | `mch:pay:store-method` | 处理方法 |
| `PUT /biz/payment/store-method-preference` | `POST /biz/payment/store-method-preference/update` | 同上 | 处理方法 |
| `PUT /biz/payment/qr-code/disabled` | `POST /biz/payment/qr-code/disabled/update` | `mch:pay:qr` | 处理方法 |
| `PUT /biz/store/pay-setting` | `POST /biz/store/pay-setting/update` | `biz:store:admin` | 处理方法 |
| `PUT /biz/brand` | `POST /biz/brand/update` | 管理空间授权 | 处理方法 |
| `PUT /biz/brand/legal-entity` | `POST /biz/brand/legal-entity/update` | 管理空间授权 | 处理方法 |
| `PUT /biz/chain` | `POST /biz/chain/update` | 管理空间授权 | 处理方法 |
| `PATCH /biz/chain/franchise` | `POST /biz/chain/franchise/update` | 管理空间授权 | 处理方法 |
| `PUT /biz/chain/store-groups` | `POST /biz/chain/store-groups/update` | 管理空间授权 | 处理方法 |
| `PUT /biz/auth/pos-pin` | `POST /biz/auth/pos-pin/update` | 守卫 | 映射表 |
| `PUT /biz/auth/pos-pin/policy` | `POST /biz/auth/pos-pin/policy/update` | 守卫 | 映射表 |
| `PUT /biz/auth/pos-pin/recovery` | `POST /biz/auth/pos-pin/recovery/update` | 守卫 | 映射表 |
| `PUT /biz/pricing-tax-settings` | `POST /biz/pricing-tax-settings/update` | `biz:pricing-tax:update` | 处理方法 |
| `PUT /biz/invoice-setup/profile` | `POST /biz/invoice-setup/profile/update` | `biz:invoice:setup` | 处理方法 |
| `PUT /biz/invoice-setup/store-settings` | `POST /biz/invoice-setup/store-settings/update` | `biz:invoice:setup` | 处理方法 |
| `PUT /biz/invoices/buyer-preferences` | `POST /biz/invoices/buyer-preferences/update` | `biz:invoice:issue` | 处理方法 |
| `PUT /biz/member-settings` | `POST /biz/member-settings/update` | `biz:store:admin` | 处理方法 |
| `PUT /biz/inventory/safety-stock` | `POST /biz/inventory/safety-stock/update` | `biz:stock` | 处理方法 |
| `DELETE /biz/devices/current` | `POST /biz/devices/current/delete` | 商家账号 | 处理方法 |
| `PUT /biz/notify/email` | `POST /biz/notify/email/update` | 登录即可（控制器内判） | 处理方法 |
| `PUT /biz/notify/setting` | `POST /biz/notify/setting/update` | 登录即可（控制器内判） | 处理方法 |
| `PUT /biz/notify/sms-phones` | `POST /biz/notify/sms-phones/update` | 登录即可（控制器内判） | 处理方法 |
| `PUT /biz/notify/wecom` | `POST /biz/notify/wecom/update` | 登录即可（控制器内判） | 处理方法 |
| `DELETE /biz/space/grant` | `POST /biz/space/grant/delete` | 管理空间授权 | 处理方法 |
| `PUT /biz/store/fulfillment` | `POST /biz/store/fulfillment/update` | `biz:store` | 处理方法 |
| `PUT /biz/store/ship-setting` | `POST /biz/store/ship-setting/update` | `biz:store:admin` | 处理方法 |

请求体与旧写法相同。唯一的例外是 `POST /biz/space/grant/delete`：旧写法的四个参数在查询串，新写法放 JSON 请求体，字段名不变（`managementNo` 可不传，`grantNo`、`expectedRevision`、`reason` 必传）。

### 2.2 有固定 URL、方法仍是 PUT（7 个，6 个地址）

控制器的路径还带参数，映射表里已有 `PUT 固定 URL` 的行。本次各追加一行 `POST …/update`，改写到同一个现有端点。原来的 PUT 行不动。

| 旧写法 | 新写法 |
|---|---|
| `PUT /biz/activity/status` | `POST /biz/activity/status/update`（旧模型；新模型见 §2.4） |
| `PUT /biz/coupon/status` | `POST /biz/coupon/status/update` |
| `PUT /biz/goods/skus/pricing-policy` | `POST /biz/goods/skus/pricing-policy/update` |
| `PUT /biz/inventory/count/lines` | `POST /biz/inventory/count/lines/update` |
| `PUT /biz/member-tag` | `POST /biz/member-tag/update` |
| `PUT /biz/store-order/invoice-data` | `POST /biz/store-order/invoice-data/update`（12-14 已有，本次没有动） |

编号放请求体，字段名与原来 PUT 行的查询参数相同（`activityNo`、`couponNo`、`goodsNo` 与 `skuNo`、`countNo`、`tagNo`、`storeOrderNo`）。

### 2.3 用 POST 做的查询（5 个）

| 旧写法 | 新写法 | 做法 |
|---|---|---|
| `POST /biz/store-order/terminal-payment/list` | `GET /biz/store-order/terminal-payments?storeOrderNo=` | 映射表 |
| `POST /biz/store-order/terminal-payment/get` | `GET /biz/store-order/terminal-payment?storeOrderNo=&attemptNo=&refresh=` | 映射表 |
| `POST /biz/store-order/terminal-refund/get` | `GET /biz/store-order/terminal-refund?storeOrderNo=&refundAttemptNo=` | 映射表 |
| `POST /biz/store-orders/refunds/get` | `GET /biz/store-orders/refund?storeOrderNo=&refundNo=` | 处理方法（商家账号 + 控制器内判，与旧写法同） |
| `POST /biz/store-orders/split-plans/get` | `GET /biz/store-orders/split-plan?storeOrderNo=` | 处理方法 |

前三个的 POST 行本来就在映射表里，改写到同一个 GET 端点，不用标弃用也删不掉，等 Pocket 切换后删行。后两个的旧处理方法标 `@Deprecated`。

### 2.4 活动新模型的独立地址（5 个，都在 `/biz/unified-activity` 一个前缀下）

| 用途 | 旧写法 | 新写法 |
|---|---|---|
| 列表 | `GET /biz/activities?model=unified` | `GET /biz/unified-activity/list` |
| 保存草稿 | `POST /biz/activities?model=unified` | `POST /biz/unified-activity/update` |
| 详情 | `GET /biz/activity?activityNo=&model=unified` | `GET /biz/unified-activity/get?activityNo=` |
| 改状态 | `PUT /biz/activity/status?model=unified` | `POST /biz/unified-activity/status/update`，`activityNo` 放请求体 |
| 发布 | `POST /biz/activity/publish` | `POST /biz/unified-activity/publish`，`activityNo` 放请求体 |

前四个旧写法靠查询串分流；发布只有新模型有，旧地址在映射表里。旧模型的四个地址不变。五个新模型的旧写法标 `@Deprecated`。

**12-22 按 URL 命名四条规则改过一次名**（[java.md §4.1](../../.claude/skills/ai-shop-dev-standards/references/java.md)，同一资源只留一个单数前缀、动作词一套）。初版是 `GET/POST /biz/unified-activities`、`GET /biz/unified-activity`，发布留在 `/biz/activity/publish`；当时还没有端在调，直接改名，没有留旧的新写法。保存草稿是有则改、无则建，所以叫 `update`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-gateway/…/portal/biz/` 下 10 个控制器 | 收款、品牌、连锁 3 个、管理空间、设备、会员、配送、新模型活动、分帐 |
| 修改 | `backend/shop-merchant/…/api/biz/BizStorePayController`、`BizStoreShipController` | |
| 修改 | `backend/shop-core/…/BizPricingTaxSettingController`、`BizNotifySettingController`、`BizStoreOrderRefundController` | |
| 修改 | `backend/invoice/invoice-domain/…/api/biz/` 下 3 个控制器 | |
| 修改 | `backend/shop-inventory/…/BizStockController` | |
| 修改 | `backend/shop-gateway/…/gateway/biz/NoIdPathAliasFilter` | 放开「模板不带参数、只改方法」的行 |
| 修改 | `backend/shop-gateway/…/gateway/biz-noid-aliases.tsv` | 追加 11 行，既有行不动 |
| 修改 | `CommerceRoutePolicy`、`ShopStoreMemberRoutes` | 登记新路径 |
| 修改 | `BizEndpointPermTest`、`BizResourceAuthorization`、`NoIdPathAliasFilterTest` | 权限表、授权证据、过滤器测试 |
| 新增 | `backend/shop-app/src/test/resources/retail-method-pairs.tsv` | 新旧写法对照，约束测试的唯一数据源 |
| 新增 | `RetailMethodPairsTest`、`RetailMethodPairsFlowTest` | 见 §5 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC2、AC3 | `RetailMethodPairsTest#every_new_form_is_served`：对照表的每一对，新旧写法都有处理方法或映射行 |
| AC1 | `NoIdPathAliasFilterTest#a_row_without_parameters_only_changes_the_method` |
| AC4 | `RetailMethodPairsFlowTest#model_in_the_json_body_lands_on_the_old_handler` |
| AC5 | `RetailMethodPairsFlowTest#unified_addresses_reach_the_new_model_without_a_query_string` |
| AC6 | `RetailMethodPairsTest#admission_is_the_same_on_both_forms`、`#permission_is_the_same_on_both_forms`；`RetailMethodPairsFlowTest#both_forms_answer_the_same`、`#writes_through_the_new_form_are_read_back_through_the_old_one` |
| AC7 | `RetailMethodPairsTest#old_handlers_are_deprecated_and_name_the_replacement` |

跑过的结果见 §6。

## §6 对账二 · 设计 → 实现

实现记录（2026-12-22）：

- 新增处理方法 30 个，映射表追加 11 行，合计 41 个新写法；加上原有的 `POST /biz/store-order/invoice-data/update`，对照表共 42 对。（12-22 补：活动新模型的发布加了 `POST /biz/unified-activity/publish`，另外三个地址按命名规则改名，见 §2.4。）
- 权限列以代码为准：`RetailMethodPairsTest#permission_is_the_same_on_both_forms` 逐对比较 `@PreAuthorize`，上表只作阅读用。
- 前端待接入登记：`docs/api/backend-ui-delivery-retail-method-compliance.json`，契约 `docs/api/biz-retail-method-compliance.openapi.json`。
- 已跑通过：`RetailMethodPairsTest` 4、`NoIdPathAliasFilterTest` 15、`BizEndpointPermTest` 13、`BizP0PolicyTest` 3、`ApiActionGuardTest` 4、B 端资源索引 5、`StoreScopedDailyRoutesFlowTest` 32、`ChainManagementAdmissionFlowTest` 4、`DeviceStoreSwitchTest` 3、`PocketRoutesAdmissionTest` 1、`ManagementAccountRoutePolicyTest` 5、`PricingTaxSettingApiTest` 5、`NoIdPathAliasFlowTest` 6、`BizNoIdPathAliasTest` 2、`ManagementOrganizationHttpFlowTest` 1。
- `RetailMethodPairsFlowTest` 4/4 通过（逐对等价、新写旧读、AC4、AC5）。入参校验失败时全局异常处理回的是 HTTP 200 加业务错误码，所以「缺必填参数」一项核对的是新旧写法回的状态与业务码相同且不是成功。
- `ArchitectureTest` 有 3 条失败，都在本次没有碰的类上（`paybridge.StoreOrder*`、`marketing → promotion`、`OnlinePaymentService`），是基线上的旧问题。
- 闸门：`check-no-id-paths.py --check` 通过；`check-app-backend-orphan.py --check` 里本次的 29 条已登记，剩 3 条 `realtime` 不是本次引入。`gen-api-catalog.py --check` 提示清单过期，按约定没有重出。`packages/shared/tests/api-path-naming.test.ts` 6/6 通过。
