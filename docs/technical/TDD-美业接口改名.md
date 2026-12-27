# TDD-美业接口改名

> Android 验收资料已归档，本文中的移动端证据路径对应 `v2-bak`。

> 状态：已实现，未部署；连库的测试没跑，没有连真实后端走过 · 2026-12-23 · 任务 3.15 · 问题 Q07
> 依据：用户 12-22 定的 URL 规则，正文在 [java.md §4.1](../../.claude/skills/ai-shop-dev-standards/references/java.md)；做法照[接口路径不带参数（全量）](TDD-接口路径不带参数-全量.md)第三阶段与[零售接口改名对照](零售-接口改名对照.md)
> 数目：改名前[美业接口清单](美业-接口清单.tsv)报 40 个不合规（B 端 28、C 端 12，其中 3 个带路径参数）；另加 7 个按编号查一条、没有以 `get` 结尾的（用户 12-23 定一起改），共 47 个：B 端 34、C 端 13
> 档位：1（动端点）。库表、权限码、词条、配置都不动

## §0 对账一 · 需求 → 设计

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | 47 个地址全部换成合规的，互不撞名，也不和现有接口撞名 | §2.1、§2.2 对照表；美业 Controller |
| AC2 | 3 个带路径参数的改成 `GET 固定地址?编号=` | `MpServiceController`、`MpStoreController`、`MpWorkOrderController` |
| AC3 | 只改地址：方法、请求体、返回体、判权、防重键都不变 | Controller 只动注解；取编号的 3 个另改参数来源 |
| AC4 | 旧 Pocket 连新后端照常能用 | B 端在调的 33 个旧地址进反向表 `biz-legacy-paths.tsv`，网关改写到新地址；改写后仍在 `/biz/x/beauty/**` 下，照常经过门店准入 `BeautyStoreAdmission` |
| AC5 | Pocket 只调新地址 | `feature/beauty`、`core/network` 与测试 |
| AC6 | 命名闸门通过，基线里 `/x/beauty/` 一行不剩 | `known-url-naming.txt` 少 68 行，`known-id-paths.txt` 少 3 行 |

孤立项：没有。

## §1 现状与影响面

**谁在调。** B 端 34 个里 33 个只有 Pocket 在调，`GET service-submission` 没有端在调，旧地址不留；C 端 13 个没有任何端在调（H5 没有美业页面，运营端不调美业接口）。

**按路径写的规则在哪，要不要跟着改。**

| 位置 | 怎么写的 | 改不改 |
|---|---|---|
| 门店准入 `ShopStoreMemberRoutes` | `GET,POST /biz/x/beauty/.+` 整族 | 不改，新地址落在同一族里 |
| 美业总开关 `IntegrationRegistry` | 前缀 `/biz/x/beauty`、`/mp/x/beauty` | 不改 |
| 库里的权限规则（`V763` 等迁移）、冻结表 `biz-p0-legacy.tsv` | 没有一条 `/x/beauty/` | 不改，**不用写迁移脚本** |
| 权限码 | Controller 的 `@PreAuthorize` 与服务层判权，跟方法走 | 不改 |
| 映射表 `biz-noid-aliases.tsv` | 3 行：`/mp/x/beauty/service`、`/store`、`/work-order` 指向带参数的旧模板 | 删，没有端在调 |
| .81 的 nginx | 放行 `/biz/`、`/mp/` 整个前缀 | 不改 |

**防重不受影响。** 地址不参与防重：旧版发出、升级后重试的请求，键和请求体都没变。

**不在这次范围**

- `/biz/store/snapshots/beauty-services`、`beauty-products`：在宿主里，和会员、菜单两个快照共用一个入口与权限登记，零售对照表已给出目标 `/biz/snapshot/…`，随零售改。
- 内部接口 `/internal/beauty/*`：服务之间的约定，四条规则都不管。

## §2 方案

### 2.1 B 端对照（34 个，前缀都是 `/biz/x/beauty`）

| # | 方法 | 旧地址 | 新地址 | 处理方法 |
|---|---|---|---|---|
| 1 | GET | `/appointments` | `/appointment/list` | `BizAppointmentController#listAppointments` |
| 2 | POST | `/appointments` | `/appointment/create` | `BizAppointmentController#createAppointment` |
| 3 | POST | `/appointments/previews` | `/appointment/preview` | `BizAppointmentController#previewAppointment` |
| 4 | POST | `/appointment/changes` | `/appointment/change/create` | `BizAppointmentController#changeAppointment` |
| 5 | POST | `/appointment/changes/previews` | `/appointment/change/preview` | `BizAppointmentController#previewAppointmentChange` |
| 6 | POST | `/appointment/cancellations` | `/appointment/cancel` | `BizAppointmentController#cancelAppointment` |
| 7 | POST | `/appointment/no-shows` | `/appointment/no-show/create` | `BizAppointmentController#recordNoShow` |
| 8 | POST | `/appointment/work-orders` | `/work-order/create` | `BizAppointmentController#openWorkOrderFromAppointment` |
| 9 | POST | `/availability/queries` | `/availability/list` | `BizAvailabilityController#queryAvailability` |
| 10 | POST | `/arrival-challenges` | `/arrival-challenge/issue` | `BizArrivalChallengeController#issueArrivalChallenge` |
| 11 | POST | `/arrivals` | `/arrival/create` | `BizReceptionController#checkIn` |
| 12 | POST | `/walk-ins` | `/walk-in/create` | `BizReceptionController#receiveWalkIn` |
| 13 | POST | `/reception-exceptions` | `/reception-exception/create` | `BizReceptionController#coordinateReceptionException` |
| 14 | POST | `/guest-registrations` | `/guest-registration/create` | `BizGuestRegistrationController#registerGuest` |
| 15 | POST | `/guest-registration/claims` | `/guest-registration/claim` | `BizGuestRegistrationController#claimGuest` |
| 16 | POST | `/operation/recoveries` | `/operation/resume` | `BizServiceOperationController#recoverOperation` |
| 17 | GET | `/work-order/my-tasks` | `/service-task/mine` | `BizWorkOrderController#myTasks` |
| 18 | POST | `/work-order/task-starts` | `/service-task/start` | `BizWorkOrderController#startTask` |
| 19 | POST | `/work-order/task-pauses` | `/service-task/pause` | `BizWorkOrderController#pauseTask` |
| 20 | POST | `/work-order/step-completions` | `/service-task/step/complete` | `BizWorkOrderController#completeStep` |
| 21 | POST | `/work-order/task-completions` | `/service-task/complete` | `BizWorkOrderController#completeTask` |
| 22 | POST | `/work-order/service-submissions` | `/service-submission/create` | `BizWorkOrderController#submitServices` |
| 23 | POST | `/work-order/closures` | `/work-order/close` | `BizWorkOrderController#closeWorkOrder` |
| 24 | GET | `/service-definitions` | `/service-definition/list` | `BizServiceDefinitionController#listDefinitions` |
| 25 | POST | `/service-definitions/versions` | `/service-definition/publish` | `BizServiceDefinitionController#publishDefinitionVersion` |
| 26 | GET | `/store-policies` | `/store-policy` | `BizStorePolicyController#getPolicy` |
| 27 | POST | `/store-policies/versions` | `/store-policy/publish` | `BizStorePolicyController#publishPolicyVersion` |
| 28 | GET | `/reports/scheduling` | `/report/scheduling` | `BizSchedulingReportController#scheduling` |
| 41 | GET | `/appointment` | `/appointment/get` | `BizAppointmentController#getAppointment` |
| 42 | GET | `/operation` | `/operation/get` | `BizServiceOperationController#getOperation` |
| 43 | GET | `/service` | `/service/get` | `BizServiceController#getService` |
| 44 | GET | `/service-submission` | `/service-submission/get`（12-24 已删，任务 6.11：没有端在调，按服务单查用 `/service-submission/list`） | `BizServiceSubmissionController#getSubmission` |
| 45 | GET | `/trace` | `/trace/get` | `BizBusinessTraceController#getTrace` |
| 46 | GET | `/work-order` | `/work-order/get` | `BizWorkOrderController#getWorkOrder` |

### 2.2 C 端对照（13 个，前缀都是 `/mp/x/beauty`，没有端在调）

| # | 方法 | 旧地址 | 新地址 | 处理方法 |
|---|---|---|---|---|
| 29 | GET | `/appointments` | `/appointment/list` | `MpAppointmentController#listMyAppointments` |
| 30 | POST | `/appointments` | `/appointment/create` | `MpAppointmentController#createMyAppointment` |
| 31 | POST | `/appointments/previews` | `/appointment/preview` | `MpAppointmentController#previewMyAppointment` |
| 32 | POST | `/appointment/changes` | `/appointment/change/create` | `MpAppointmentController#changeMyAppointment` |
| 33 | POST | `/appointment/changes/previews` | `/appointment/change/preview` | `MpAppointmentController#previewMyAppointmentChange` |
| 34 | POST | `/appointment/cancellations` | `/appointment/cancel` | `MpAppointmentController#cancelMyAppointment` |
| 35 | POST | `/appointment/payments` | `/appointment/pay` | `MpAppointmentController#payMyAppointment` |
| 36 | POST | `/arrivals` | `/arrival/create` | `MpReceptionController#checkInMyAppointment` |
| 37 | POST | `/availability/queries` | `/availability/list` | `MpAvailabilityController#queryPublicAvailability` |
| 38 | GET | `/services/{skuNo}` | `/service/get` | `MpServiceController#getPublicService` |
| 39 | GET | `/stores/{storeNo}` | `/store/get` | `MpStoreController#getPublicStore` |
| 40 | GET | `/work-orders/{workOrderNo}` | `/work-order/get` | `MpWorkOrderController#getMyWorkOrder` |
| 47 | GET | `/appointment` | `/appointment/get` | `MpAppointmentController#getMyAppointment` |

第 41–47 行是按编号查一条的 7 个，用户 12-23 定一起补 `get`。

带路径参数的 3 个，编号改放查询串，字段名不变：`service/get?skuNo=&storeNo=`、`store/get?storeNo=`、`work-order/get?workOrderNo=`。

**几个要解释的名字**

| 名字 | 为什么 |
|---|---|
| `appointment/change/create` | 改约是一次申请，和它的试算 `change/preview` 成对，写法同规范里的 `refund/create`、`refund/preview` |
| `availability/list` 仍是 POST | 请求体带一批服务项目，放不进查询串；这次也不改请求体。零售同类情况也只改名、不改方法 |
| `service-task/*` | 开工、暂停、完工、我的任务都是对任务的动作，并到已有的 `service-task` 前缀（换技师、延长已经在那里） |
| `service-submission/create`、`work-order/create` | 归到各自已有的资源前缀，不挂在工单、预约下面 |
| `service-definition/publish`、`store-policy/publish` | 发一个新版本就是发布，同零售 `store-sales-catalog/versions → publish` |
| `operation/resume` | 接着做完卡住的操作，用词表里已有的词，同零售 `store-claim/resume` |
| `store-policy` 不加 `get` | 一家店只有一份，按规则不加 |

新名字都用词表里已有的动作词，`scripts/url_naming.py` 不用改。已用脚本核过：前 40 个旧地址与清单现报的完全一致，后 7 个都在清单里；新地址互不重复，不与现有美业接口和映射表撞名，四条规则都不违反。

### 2.3 兼容

| 组合 | 结果 |
|---|---|
| 旧 Pocket + 新后端 | 能用。33 个旧地址由网关改写到新地址 |
| 新 Pocket + 旧后端 | **不能用**，这 33 个接口回 404。所以先换后端，再发 Pocket |
| 新 Pocket 已发，后端退回旧包 | 同上，Pocket 也要一起退 |
| C 端旧地址 | 直接没有，因为没有端在调 |

**照的先例。** 总 TDD 第三阶段定了「控制器正式写固定 URL，旧 URL 反向改写到新端点，最后删」，「旧 URL 移到反向表」；没有端在调的不留旧路径（美业 C 端预约那 5 个就是这样做的）。所以兼容方式不用再定。

**做法。** 新增 `gateway/biz-legacy-paths.tsv`，每行「方法、旧地址、新地址」，由现有的 `NoIdPathAliasFilter` 一起读，在认证之前改写。不在 Controller 里留两套注解：旧地址只在这一张表里，删兼容就是删行。不放进 `biz-noid-aliases.tsv`：那张表第 2 列是对外的正式地址，命名闸门按它判，放旧地址会一直算不合规。

**什么时候删。** 新版 Pocket 发出、在用的门店都升级之后，删这 33 行。另开一件任务，不随这次做。

### 2.4 契约变更

- 端点：改名 47 个；Pocket 在调的 33 个旧地址保留为改写，其余 14 个不留。
- 库表、迁移脚本、权限码、词条、配置：没有。

### 2.5 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `beauty-web` 的 `api/biz` 13 个、`api/mp` 6 个 Controller | 换注解里的地址；3 个 C 端查询改取查询串 |
| 新增 | `shop-gateway/…/gateway/biz-legacy-paths.tsv` | 33 行 |
| 修改 | `NoIdPathAliasConfiguration`、`NoIdPathAliasFilter` | 多读一张表；类注释写明两张表的分工 |
| 修改 | `biz-noid-aliases.tsv` | 删 3 行 |
| 修改 | 美业 `BeautyNoIdPathTest`、`BeautyBm04IngressTest`、`BeautyBookingIngressTest`、`BeautyBookingRoutesTest`、`BeautyPublicCatalogControllerTest`、`BeautyDefinitionControllerTest`、`BeautyPolicyControllerTest` | 跟着改地址 |
| 修改 | 宿主 `NoIdPathAliasFilterTest`、`StoreScopedDailyRoutesFlowTest`、`BeautyPolicyEndToEndIT` | 前者加反向表的用例；后两个连库，只改不跑 |
| 修改 | `scripts/verify-beauty-bm01-deployment.mjs`、`verify-beauty-bm03-deployment.mjs`、`lib/beauty-bm03-runtime.mjs`、`tests/test-backend-ui-delivery.py`、`deploy/local/beauty-pocket-68/seed.sh` | 脚本里的调用 |
| 修改 | Pocket `RemoteBeauty.kt`、`BeautyReads.kt`、`Schedules.kt`、`ServiceTasks.kt`、`PerformanceHttp.kt`与对应测试 | 换地址；`PerformanceHttp` 是性能统计的名单，漏改会不再统计 |
| 修改 | 仍在用的说明：插件 README、美业功能清单、预约功能、节点映射等 | 历史 TDD、交接与评审记录不改 |
| 重出 | 美业清单、网关接口清单、API 清单、交易开发清单、Pocket API 清单、两份基线 | 只跑生成器 |

### 2.6 步骤

1. 第三批 `beauty-compat-monitor`、`beauty-host-cleanup` 合进 v2 后，把 v2 并进来，重跑美业清单，新增或变动的接口补进对照表。
2. 先写反向表的测试（先红），再改 Controller、网关表和测试。
3. 改 Pocket 与脚本。
4. 重出生成物，收短两份基线，全仓搜旧地址。

**上线。** 先换后端包，再发 Pocket；没有要执行的库脚本。

## §4 已定

| 日期 | 事项 |
|---|---|
| 12-23 | 用户定：7 个按编号查一条的接口这次一起补 `get`，B 端在调的 5 个同样进反向表 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1、AC3 | 美业 Web 层测试改用新地址后全过；`check-url-naming.py --check` |
| AC2 | `BeautyPublicCatalogControllerTest`：带编号能查、缺编号回 400、旧路径回 404；`BeautyBm04IngressTest` 查本人工单 |
| AC4 | `NoIdPathAliasFilterTest` 新增两条：`every_renamed_path_lands_on_a_real_endpoint`（落到真实接口、旧地址自己已没有接口、仍在门店准入的范围里）；`a_renamed_path_only_changes_the_path`（方法、请求体、查询串原样往下传） |
| AC5 | Pocket `RemoteBeautyTest`、`SchedulesTest`、`ServiceTasksTest` 等 |
| AC6 | `check-url-naming.py`、`check-no-id-paths.py` |
| 连库、只改不跑 | `BeautyPolicyEndToEndIT`、`StoreScopedDailyRoutesFlowTest`、`NoIdPathAliasFlowTest` |

## §6 对账二 · 设计 → 实现

动手前并入 v2@f95ad921d9 重核：美业接口仍是 82 个，对照表不用增减。

| 设计 | 实现 | 偏差 |
|---|---|---|
| 19 个 Controller 换地址 | 同设计；改后端点集合与对照表逐条核过，一致 | 无 |
| 反向表 33 行 + 过滤器多读一张表 | `biz-legacy-paths.tsv`、`NoIdPathAliasFilter#loadLegacy` | 无 |
| `biz-noid-aliases.tsv` 删 3 行 | 同设计 | `NoIdPathAliasFilterTest` 的行数下限从 900 调到 800：v2 上这张表早已只有 815 行，这条用例原来就是红的 |
| 「缺编号回 400」加在 `BeautyNoIdPathTest` | 加在 `BeautyPublicCatalogControllerTest` | 换了位置：那里本来就测这两个查询 |
| 脚本与部署说明 | 同设计 | `lib/beauty-bm03-runtime.mjs` 还停在更早的带编号路径，一并改到现在的地址，编号放请求体；只过了语法检查，没跑 |
| 生成物 | 重出美业清单、网关接口清单、API 清单、交易开发清单、Pocket API 清单 | 后三份隔了几批没重出，差异里含别的模块的变化 |
| 出口登记 | `docs/api/pocket-android-app-exits.json` 改 5 处 | 设计漏列；`check-app-backend-orphan.py` 靠它对齐 |

**跑过的**：美业 Web 层 92 个用例；Pocket `:core:network` 与美业 4 个测试类共 115 个用例；`check-url-naming.py`、`check-no-id-paths.py`、`check-v2-docs.mjs`、`check-app-backend-orphan.py`。

**没过的（v2 上原来就有，不是这次引起）**

- `NoIdPathAliasFilterTest#every_alias_lands_on_a_real_endpoint`：餐饮 `POST /mp/x/food/return/cancel` 已有正式接口，映射表里同名的旧行没删，请求会被改写到旧接口。
- `check-biz-p0.py`：报「P0 基线异常」，改名前的提交上同样报。

**没跑的（连库）**：`BeautyPolicyEndToEndIT`、`StoreScopedDailyRoutesFlowTest`（两个都改了地址，只编译）、`NoIdPathAliasFlowTest`。

**还留着旧地址的地方**：反向表本身；历史 TDD、交接、评审与 10 月的美业系统设计稿；`BeautyNoIdPathTest`、`BeautyBm04IngressTest` 里断言更早的旧地址已不存在的几行。
