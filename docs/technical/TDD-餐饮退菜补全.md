# TDD-餐饮退菜补全

状态：已实现（代码与自动化测试；还没验证的见 §5）
关联需求：[餐饮系统功能清单与代码对齐](design/餐饮系统-功能清单与代码对齐.md) §6 的 T09
创建：2026-12-22 · 最后更新：2026-12-23

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 散客桌（没有会员号）的菜也能申请退菜 | `BusinessReturnServiceImpl#eligible` |
| AC2 | 店长能看到本店待处理的退菜 | `POST /biz/x/food/return/list` |
| AC3 | 店长能驳回；驳回后菜照做、应收不变、数量放回 | `POST /biz/x/food/return/reject` |
| AC4 | 还有退菜没定案的桌不能结账，并说明原因 | `DiningPostpayCheckout#freeze`，错误码 80109 |
| AC5 | 厨房缺货停做，自动生成一张待批准的退菜，不重复 | `ShortageReturnConsumer` → `BusinessReturnServiceImpl#shortage` |
| AC6 | 店员批准、撤回退菜走固定路径，编号放请求体；权限、防重键、错误码不变 | `POST /biz/x/food/return/approve`、`POST /biz/x/food/return/cancel` |
| AC7 | 还没换地址的 Pocket 照常能批准、撤回 | `gateway/biz-legacy-paths.tsv` |

**孤立项**：无。先付单的缺货退款不在这里，归清单 T10。

## §1 现状与影响面

- 退菜申请要求批次有会员号，散客桌被挡住。
- 只能按编号查一张退菜，没有列表；只能撤回，没有驳回。
- 结账只在「后付不建零售订单」时检查未定案的退菜；默认模式不检查，会按退菜前的金额收款。
- 厨房停做只改出品任务，账单不变，靠店员记得去补退菜。

**可直接复用**：撤回的幂等与审计写法、批次锁、批准后的改单流程、出品事件 `DINING_SERVICE_EVENT`。
**不受影响**：先付单、付款后的售后退款、已批准退菜的改单。

## §2 方案

### 契约变更

- **端点**：新增 `/biz/x/food/return/list`（权限 `ORDER_VIEW`）和 `/biz/x/food/return/reject`（权限 `AFTERSALE`，要 `Idempotency-Key`）。旧的申请端点不变；撤回、批准的地址后来改了，见 §6.2。
- **列表**：请求体 `checkNo`、`status`、`page`、`size` 都可不填；不填状态就是还没定案的。返回里的 `origin` 为 `STAFF`（店员申请）或 `SHORTAGE`（厨房缺货）。
  `portions[{foodLineNo, portionNo, qty}]`（12-23 补）是分到几桌的菜退的哪几份，审核中也有；都没分过时不带。
  哪一份在哪张桌单，对 `check/line/list` 的 `portions`。
- **错误码与词条**：新增 `80109 FOOD_RETURN_PENDING`，`err.food.return_pending` 三语。
- **发件箱**：`DINING_SERVICE_EVENT` 多一个下游 `food-shortage-return-v1`。
- **库表**：不变。退菜单的状态多用一个已有的取值 `REJECTED`。

### 缺货数量怎么算

要退的数量 =「这个任务累计停做的」减「已经按退菜停做掉的」，且不超过这次事件的数量。
这样厨房处理退菜时引起的停做，不会再生成一张。同一个事件重投，用同一个请求号，只有一张。

| 情况 | 处理 |
|---|---|
| 同一道菜还有申请等厨房处理 | 先不生成，稍后重试；分不清停的是不是它 |
| 这桌正在结账 | 稍后重试 |
| 先付单、没受理的批次 | 跳过，记日志 |
| 重做单停做 | 不生成；原来那份已经出过或报过损 |

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-api/.../BusinessReturnContracts.java`、`BusinessReturnService.java`、`BusinessReturnInternalApi.java` | 列表、驳回、缺货的请求与返回 |
| 修改 | `food-api/.../FoodOutboxRouting.java` | 登记新的下游 |
| 修改 | `food-core/.../BusinessReturnServiceImpl.java` | 五项规则；申请与缺货共用落单，撤回与驳回共用作废 |
| 修改 | `food-core/.../BusinessReturnDocuments.java`、`FnbReturn.java` | 认 `REJECTED`；未定案的状态集合 |
| 修改 | `food-core/.../DiningPostpayCheckout.java` | 结账前查未定案的退菜，拒绝时预点单回到开着 |
| 修改 | `food-server/.../InternalBusinessReturnController.java`、`InternalDiningCheckoutController.java` | 内部接口；80109 用 HTTP 423 传递 |
| 修改 | `food-web/.../BizBusinessReturnController.java`、`RemoteBusinessReturnService.java`、`RemoteDiningCheckoutService.java`、`FoodWebAutoConfiguration.java` | 对外接口、远端调用、装配 |
| 新建 | `food-web/.../event/ShortageReturnConsumer.java` | 收厨房停做事件 |
| 修改 | `shop-base/.../ErrorCode.java`、`shop-app/.../i18n/messages*.properties` | 错误码与三语文案 |

### 要知道的三点

- 重试次数有上限。用完后这条投递标为失败，要人工补一张退菜。
- 加料和主菜分开停做、且加料先停时，主菜那张会因数量重叠生成不了，同样要人工处理。
- 断网时收的现金在补传结账时，如果这桌有未定案的退菜，不会自动结账，会照原来的办法记日志、留给人处理。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1 | `BusinessReturnServiceTest#walkInBatchWithoutAMemberCanBeReturned` |
| AC2 | `BusinessReturnServiceTest#listShowsWhoAskedAndWhichDish`、`TradingHttpAcceptanceTest#returnListAndRejectUseFixedPathsAndKeepRoleAndStoreScope` |
| AC3 | `BusinessReturnServiceTest#rejectingKeepsTheDishAndReleasesItsQuantityOnce`、`#returnTheKitchenAlreadyHandledCannotBeRejected` |
| AC4 | `DiningPostpayCheckoutTest#undecidedReturnBlocksCheckoutAndGivesTheTableBack` |
| AC5 | `BusinessReturnServiceTest#shortageCreatesOneHandledReturnWaitingForApproval`、`#voidCausedByHandlingAReturnDoesNotCreateAnother`、`#shortageWaitsWhileAStaffRequestOnTheSameDishIsUndecided`、`#prepaidBatchesAndRemakesAreNotReturnedAutomatically`；`ShortageReturnConsumerTest` |
| AC6 | `TradingHttpAcceptanceTest#returnCancelUsesAFixedPathAndKeepsRoleStoreScopeAndIdempotencyKey`、`#businessReturnApprovalRejectsMissingKeyWrongRoleAndForeignStoreBeforeOwner`、`FoodRolePermissionTest` |
| AC7 | `NoIdPathAliasFilterTest#dining_return_decisions_reach_the_renamed_paths` |

**没有验证**：连 MySQL 的整条链（厨房停做 → 退菜 → 批准 → 结账）；独立部署时的跨服务调用只有契约与映射代码，没有实跑。

## §6 对账二 · 设计 → 实现

实现与 §2 一致。

### 6.1 补：内嵌部署里消费者没注册（12-22，Pocket 联调发现）

- **现象**：在 shop-app 里厨房缺货停做后不自动开退菜单，关桌后也不收回顾客会话。
- **原因**：`FoodWebAutoConfiguration` 的 `shortageReturnConsumer`、`checkClosedSessionConsumer` 以 `ObjectMapper` 为条件，却没写要排在 Jackson 的自动配置后面。自动配置默认按类名排，于是条件不成立，也不报错。原来的测试直接构造消费者，没有走装配。
- **改法**：以 `ObjectMapper` 为条件的十个餐饮自动配置都写明排在 `JacksonAutoConfiguration` 后面。其余九个各有自己的开关，不会因此打开。
- **测试**：`RemoteStoreOperationServiceTest#standaloneGateway…` 用真实的自动配置顺序确认两个消费者在（改之前失败）；`FoodArchitectureTest#autoConfigurationsConditionalOnObjectMapperRunAfterJackson` 防止再漏。

### 6.2 补：批准、撤回改成固定路径（12-23）

按「POST、固定路径、编号放请求体」的规则，把店员批准、撤回两个地址改到 `return/` 下，与 `return/list`、`return/reject` 一致。

| 动作 | 新地址 | 请求体 | 删掉的地址 |
|---|---|---|---|
| 批准 | `POST /biz/x/food/return/approve` | `returnNo`、`version`、`reason`、`replacementCartNo` | `POST /biz/x/food/business-returns/{returnNo}:approve` |
| 撤回 | `POST /biz/x/food/return/cancel` | `returnNo`、`version`、`reason` | `POST /biz/x/food/business-returns/{returnNo}:cancel` |

- **不变**：权限（`AFTERSALE`）、`Idempotency-Key`、错误码、返回体。没有库表改动。
- **带编号的地址为什么能直接删**：商家端、小程序、运营端和 H5 仓库都没有调。Pocket 只有几个旧分支用过，都已并入它的 main，main 不再用。
- **旧地址已删**：不带编号的 `POST /biz/x/food/business-return/approve`、`/business-return/cancel` 原来由网关转到新地址。Pocket 12-23 已换（它的提交 `73e269d9`，要和这一版一起上线），两行从 `biz-legacy-paths.tsv` 删掉。
- **存档的请求不变**：`ApproveReq` 会存库、`ApproveReq` 与 `CancelReq` 都算进防重指纹，所以对外另用 `DecideReq`、`WithdrawReq` 带编号，进服务前换回原来的两个。改名前后同一个防重键照样认得出是同一次。
- **没改的**：同组的申请（`batches/{batchNo}/business-returns`）、查询（`business-returns/{returnNo}`、`…/approval`）、关联换菜（`:link-replacement`）仍带编号，不在这次范围。
- **测试**：餐饮 H2 相关类 100 个、网关别名 24 个、门店准入 1 个通过。本机 MySQL 整链两条各自单独跑通过：`FoodPostpayFlowNativeIT#dishReturnedBeforeTheKitchenIsShownAsVoided`（含重放同一个防重键）、`FoodPrepayCompletionNativeIT#returnedThenTheRestServed`；两条放在同一次里跑时，第二条在建购物车就回 10400，没走到退菜，原因没查。撤回只有接口层测试，没有整链用例。
