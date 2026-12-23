# TDD-美业加项撤单与排班维护

> 档位：1 · 依据：[美业功能接口库表对齐](美业-功能接口库表对齐.md) §一的前五个问题（Q03、Q01、Q13、Q14、Q04），用户 2026-12-22「按建议修前五个问题」；规则按该文 §七 的建议
> 产出：本文件 · 状态：已实现，未部署
> 范围：美业插件、`n_industry` 与 Pocket。**不动表结构、不加权限码、不加迁移**。

## 起因

| 问题 | 现在会怎样 |
|---|---|
| Q01 加项开不了工 | 送审时加的项目没有技师和时段，付了钱也开不了工，整张单收不了尾，只能退款 |
| Q03 出账后加的项丢了 | Pocket 见本机已有门店订单就按旧金额收，收完把本机加项清掉：做了没收钱 |
| Q13 到店后撤不掉 | 签到后不付钱就走，时段一直占到点，预约和工单永远挂着 |
| Q14 关单没接 | 后端有 `work-order/closures`，Pocket 从没调过，做完的单进不了「已完成」 |
| Q04 班表没有维护接口 | `rsv_resource`、`rsv_schedule_rule`、`rsv_personnel_skill` 只有读，新技师约不到 |

## 验收标准

| # | 验收 |
|---|---|
| AC1 | 加项时先排技师和时段：建出的任务带技师与时段，占用多出这一段；付清后本人能开工、完工，整张单能收尾 |
| AC2 | 排不出时段（或指定的技师排不出）时加不了，什么都不改 |
| AC3 | 已出账还没收款时加项：先取消那张未付的门店订单，原来的项目回到未结，再结账是连新项目一起的一张单。零售正在收款时不能加（`PAYMENT_IN_PROGRESS`） |
| AC4 | 送审不再接受现加的项目（`additions` 非空回 409 `ADD_ITEM_FIRST`），不会再有收了钱却开不了工的任务 |
| AC5 | 到店后没付的整单能撤：任务、工单作废，预约取消，占用释放；未付的门店订单先取消 |
| AC6 | 只撤一项时，其余项目照常；撤的那项立即放出时段；同一张未付单上的其余项目回到未结 |
| AC7 | 已付的（409 `ALREADY_PAID`，走退款）、已开工的（409 `TASK_STARTED`）、零售正在收款的（409 `PAYMENT_IN_PROGRESS`）撤不了，什么都不改 |
| AC8 | 到过店再撤的预约，报表算到店，不算取消 |
| AC9 | 店长能建、改、停用房间（座位、设备）；能按人或按房间改每周班表；能改技师会做的项目。改完可约时段随即变化 |
| AC10 | 已有的预约不会被维护动作弄成开不了工：停用、减容量、缩短班表、撤技能若碰到未完成的预约，整个动作拒绝（409 `BOOKINGS_AFFECTED`） |
| AC11 | Pocket：加项当场排人；结账每次重读工单与账单；能撤单撤项；服务完成的单能关；排班页恢复 |

不做：请假、调班等日期例外（引擎只读每周规则）；已付项目的撤销（走退款）；加项放进没有预约的现场单（没有占用可加，409 `RESOURCE_PLAN_REQUIRED`）；`POST /work-orders` 去留（Q17）。

## §0 对账一 · 需求 → 设计

| AC | 落点 |
|---|---|
| AC1、AC2 | `WorkOrderItemServiceImpl.addItem` → `AppointmentMatching.matchAddition` → `BeautyBooking.extend`；新一版 `bty_appointment_revision`、一行 `bty_appointment_item`、一行 `bty_service_task` |
| AC3 | `StoreSaleCheckout.reverseWorkOrder`（与预约取消共用 `reverse`） |
| AC4 | `ServiceSubmissionServiceImpl`：删 `appendScope`，`additions` 非空即拒 |
| AC5、AC6、AC7 | `WorkOrderItemServiceImpl.cancel` → `StoreSaleCheckout.reverseWorkOrder`、`StoreSaleCheckout.settleVoided`（从 `onRefunded` 抽出，退款与撤单同一段） |
| AC8 | `AppointmentMapper.reportStatusCounts` |
| AC9、AC10 | `StoreResourceServiceImpl` 写 `rsv_resource`、`rsv_schedule_rule`、`rsv_personnel_skill` |
| AC11 | Pocket `RemoteBeauty`、`ServiceOrderScreens`、`StaffingScreens` |

孤立项：无。

## §1 现状与影响面

- 可直接复用：引擎的准入 `admit` 与写桶写单元；匹配的「首个可用五分钟格」；全额退款那一段作废逻辑；预约取消里「先取消未付门店订单」那一段。
- 会被改到的：送审（去掉加项）、全额退款与预约取消（只抽公用方法，行为不变）、到店报表。
- 不受影响：预约、改约、H5、开工完工、关单接口本身、交易与库存。

## §2 方案

### 契约变更

端点都在 `/biz/x/beauty` 下，网关对这个前缀整段放行，不用另外登记。

| 端点 | 请求 | 权限 |
|---|---|---|
| `POST /work-order-item/create` | `{workOrderNo, expectedRevision, skuNo, personnelNo?, startAt?}` + `Idempotency-Key` | 预约管理 |
| `POST /work-order/cancel` | `{workOrderNo, expectedRevision, taskNos, reason}` + `Idempotency-Key`；`taskNos` 空 = 整单 | 预约管理 |
| `GET /resource/list` | — | 店铺管理 `biz:store` |
| `POST /resource/create` | `{type, name, capacity}` + `Idempotency-Key`；`type` = `ROOM`、`SEAT`、`DEVICE` | 同上 |
| `POST /resource/update` | `{resourceNo, expectedRevision, name, capacity, status}`；`status` = `ACTIVE`、`SUSPENDED` | 同上 |
| `GET /schedule/get` | `?personnelNo=` 或 `?resourceNo=`（二选一） | 同上 |
| `POST /schedule/update` | `{personnelNo 或 resourceNo, expectedRevision, rules:[{weekdays, start, end}]}`，整组覆盖 | 同上 |
| `GET /skill/list` | `?personnelNo=` | 同上 |
| `POST /skill/update` | `{personnelNo, expectedRevision, goodsNos}`，整组覆盖 | 同上 |

前两个返回工单详情。拒绝都是 10409，`data` 带原因：`TASK_STARTED`、`ALREADY_PAID`、`PAYMENT_IN_PROGRESS`、`TOO_MANY_ITEMS`（一张工单最多 10 项）、`RESOURCE_PLAN_REQUIRED`（排不出）、`BOOKINGS_AFFECTED`、`SCHEDULE_OVERLAP`、`ADD_ITEM_FIRST`。库表、权限码、i18n（后端）、配置：不变。

### 加项

1. 按请求键（修订行唯一键，动作 `ADD_ITEM`）找已受理的，有就直接回详情。
2. 事务外匹配一项：指定了技师就只看这位；没给开始时间就取「现在」与「还没做完的项目最晚占用结束」两者较晚之后的第一个五分钟格。排不出 → 409。
3. 有未付的门店订单先取消（AC3）。取消之后才失败的（时段刚好被占走），那张单不恢复，原来的项目回到未结，重新结账就行。
4. 一个行业库事务，锁序 预约 → 工单：引擎 `extend` 给当前占用追加单元；写新一版修订（计划、快照合并原有与新加），旧版标为被取代；写预约项目与带技师时段的任务；工单范围加一。

开工、完工都从**当前那一版修订**的计划里取自己那一项，所以新项目必须并进同一版。时区、价格不冻结：结账时照常现取。

### 撤单撤项

1. 目标任务 = 指定的，或整单没作废的全部。
2. 逐个核对没开工；盖着目标的未付门店订单先取消，付了的拒绝。
3. 一个行业库事务，锁序 预约 → 工单 → 任务：重新核对目标都是未结，作废，再走 `settleVoided`。退款那边遇到占用放不掉只记日志（钱已经退了）；撤单遇到则整笔回滚。
4. 全撤时原因记在预约上；请求键记在工单行（与关单同一列）。

### 资源、班表、技能

- 新建的房间、座位、设备默认全周全天可用；资源号由请求键算出，同一个键重试不会建两个。
- 技师的 `STAFF` 资源在第一次存班表或技能时自动建，不用单独建。
- 版本号用资源行的 `version`；班表、技能的写都锁资源行并加一，所以同一位技师的班表与技能共用一个版本号。没有资源行时版本为 0。
- 时区取主体所在市场（与币种同源），客户端不传。`end` 不晚于 `start` 表示到次日；都是 `00:00` 表示全天。
- 新规则从门店当地昨天起生效：跨夜班正在进行时不断档。
- 班表存完用引擎同一套展开核对：与别的门店重叠 → 409 `SCHEDULE_OVERLAP`；未完成的预约不再被盖住 → 409 `BOOKINGS_AFFECTED`，整笔回滚。
- 改容量时，还没过去的时段桶一起改（引擎要求桶与资源的容量相等）；桶里已占的超过新容量 → 409 `BOOKINGS_AFFECTED`。
- 技能按商品管，项目必须是本店已发布的服务。主体级的技能（`store_no` 空）也列出来，撤掉对全主体生效；新加的只对本店。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api` `WorkOrderItemService`、`StoreResourceService` 与请求、返回记录 | 只在嵌入部署提供，与 `ServiceTaskWorkflowService` 相同 |
| 新增 | `beauty-core` `WorkOrderItemServiceImpl`、`StoreResourceServiceImpl` | |
| 修改 | `beauty-core` `BeautyBooking(Service)`、`AppointmentMatching`、`StoreSaleCheckout`、`ServiceSubmissionServiceImpl`、`StorePrices`、Mapper、装配 | |
| 修改 | `beauty-web` `BizWorkOrderController` 加两个端点 | |
| 新增 | `beauty-web` `BizStoreResourceController` | |
| 修改 | Pocket `feature/beauty` | |

### 步骤

1. 写复现用例（Q01、Q13）并看到红。
2. 引擎 `extend`、匹配 `matchAddition`、抽公用方法，实现加项与撤单。
3. 资源、班表、技能。
4. Pocket：Q03、加项、撤单、关单、排班页。
5. 回归、更新美业几份文档并重出对齐明细。

## §5 对账三 · 实现 → 需求（测试）

`WorkOrderItemIT`、`StoreResourceIT`、`ServiceSubmissionIT` 在一次性 MySQL 上跑；Pocket 是 JVM 单元测试，后端用 MockWebServer 顶替。

| AC | 测试方法 | 跑过 | 改前是红的 |
|---|---|---|---|
| AC1 | `WorkOrderItemIT.addedItemIsScheduledPaidServedAndClosed`、`itemCanBeAddedWhileAnotherIsInService`、`sameKeyAddsOnce` | 是 | 是：旧送审加的项目开工回 `RESOURCE_PLAN_REQUIRED` |
| AC2 | `WorkOrderItemIT.itemThatDoesNotFitChangesNothing`、`workOrderWithoutAppointmentCannotTakeMoreItems` | 是 | 新接口 |
| AC3 | `WorkOrderItemIT.unpaidOrderIsReplacedByOneCoveringTheAddedItem`、`itemCannotBeAddedWhileRetailIsCollecting` | 是 | 新接口 |
| AC4 | `ServiceSubmissionIT.additionsAreRefusedBecauseTheyWouldHaveNoTechnician` | 是 | 旧代码照收；原来的加项用例改成这一条，没有单独跑红 |
| AC5 | `WorkOrderItemIT.arrivedCustomerWhoLeavesUnpaidIsCancelled`、`unpaidPrepayOrderIsCancelledWithTheVisit`、`cancelRollsBackWhenTheHoldCannotBeReleased` | 是 | 是：旧代码到店后取消一律拒绝 |
| AC6 | `WorkOrderItemIT.oneItemCanBeDroppedFromAnUnpaidOrder`、`droppingTheLastOpenItemFinishesTheWorkOrder` | 是 | 新接口 |
| AC7 | `WorkOrderItemIT.paidStartedOrCollectingItemsAreNotCancelled` | 是 | 新接口 |
| AC8 | `WorkOrderItemIT.arrivedCustomerWhoLeavesUnpaidIsCancelled`（同一条里核对排班报表） | 是 | 新口径 |
| AC9 | `StoreResourceIT.newTechnicianBecomesBookableOnceScheduledAndSkilled`、`scheduleIsReadInStoreTimeAndReplacesTheWholeSet`、`roomIsBookableAtOnceAndProtectedWhileBooked`、`idleRoomCanBeSuspended`、`unknownPeopleAndForeignRoomsAreNotFound` | 是 | 新接口 |
| AC10 | `StoreResourceIT.scheduleCannotUncoverALiveBooking`、`scheduleCannotOverlapAnotherStore`、`skillInUseCannotBeRevoked` | 是 | 新接口 |
| AC11 | Pocket `RemoteBeautyTest.itemAddedAfterBillingIsChargedOnNextCheckout`、`addingItemCarriesRevisionAndRepeatsWithSameKey`、`itemAddedAfterPaymentIsStillOwed`、`cancelsWholeOrderOrSingleItem`、`finishedOrderCanBeClosed`；`BeautyControllersTest.addServiceWithChosenTechDropsPendingCharge`、`cancelsPendingItemAndWholeOrder`；`SchedulesTest` 四条 | 是 | 第一条是：旧代码按旧金额收，新项目丢了 |
| 入参与权限 | `BeautyNoIdPathTest.work_order_items_are_added_and_cancelled_through_flat_bodies`、`store_resources_are_maintained_by_store_managers`；`StoreScopedDailyRoutesFlowTest.beautyAndStaffingRoutesPassAdmission` | 是 | 新接口 |

没有验证的：Pocket 连真实后端、真机。Pocket 的页面只在模拟器上用示范数据走过加项、撤项、班次与房间。
