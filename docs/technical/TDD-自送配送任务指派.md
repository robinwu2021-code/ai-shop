# TDD-自送配送任务指派

状态：后端已实现（2026-12-23，分支 `claude/retail-c5-delivery-8669b4`，未合入 v2、未部署），待 Pocket 接入
关联：[泛零售-场景清单](../requirements/泛零售-场景清单.md) GS-23 · 差距 D28 · 任务 G23
创建：2026-12-23

商家自己送的线上单，店长要能指派给本店一位店员，店员开始配送、送到后回报，订单跟着变。本篇只管商家自己送；第三方承运、运单、上门取件归物流，不在这里。只改后端，Pocket 与运营端以后要接什么写在 §2.7。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 付清、待履约的自送单，能指派给本店一位能配送的店员，生成一条配送任务 | `POST /biz/order/delivery-task/assign`，`CourierTaskService#assign` |
| AC2 | 店员看得到指给自己的任务；开始配送后任务转交付中，订单转履约中，顾客看到配送中并收到通知 | `POST /biz/order/delivery-task/start`，`MerchantOrderService#startDelivery` |
| AC3 | 送到后回报，任务转已交付，订单转已完成 | 沿用 `POST /biz/order/delivery-completions` |
| AC4 | 能改派、能取消指派；原来的人立刻看不到也完成不了；历史留得住 | `assign` 带 `replaceTaskNo`；`POST /biz/order/delivery-task/cancel` |
| AC5 | 店长能看全店的配送任务，进行中的和已完成的都有 | `GET /biz/order/store-delivery-task/list` |
| AC6 | 店长能知道可以指派给谁 | `GET /biz/order/delivery-task/courier/list` |
| AC7 | 不该派的单派不了：别店的单、非自送、行业单、已完成或已取消的单、有没结的售后的单、已经派给别人的单、派给没有配送权限的人 | `MerchantOrderService#lockForDelivery` 与 `CourierTaskService#assign` 的检查 |
| AC8 | 订单从别的路收尾（店员直接点送达、自动确认收货、退款、改成快递），任务不再出现在待办里 | 查询时按订单状态推导，见 §2.4 |

孤立项：没有。

## §1 现状重核

以代码为准，2026-12-23 读 v2（`48afd97bd`）。

**D28 属实。** 主代码里没有往 `ord_fulfillment` 插入的语句。这张表唯一的读写者是 `CourierTaskMapper`：查 `DOING` 的任务、把它写成 `DELIVERED`。所以「我的配送任务」一直是空的。

**D28 有一处不准。** `ord_fulfillment_unit` 不是没人用：`OrderPlacementPortImpl` 往里插入，`PaymentPortImpl` 回写支付单号，是行业下单走的那条路，与自送无关。

**另外查到一处清单没写的断点：「开始配送」现在走不通。** `POST /biz/order/{subOrderNo}/ship` 对自送单也硬性要快递公司和运单号，自送没有这两样。所以自送单付清后停在 `WAIT_FULFILL`，商家唯一能做的是直接点「送达」，中间的「配送中」从来没有出现过，顾客也收不到开始配送的通知。

**再查到一处现成的缺陷：商家点「备货」会报 500，老板和店员都一样。** 备货要出拣货单，出单的代码按商家会话的数据域去读订单，读到的是「买家是我」的单，于是「Print source order missing」，备货整个回滚。已有的 `PhaseOneOrderEndToEndFlowTest` 在改动前的代码上就红在这一步。配送交接单走的是同一段，不修「开始配送」也走不通。修在出单取数那一处（`OrderPrintFactServiceImpl#record`），备货与开始配送一起好；归属校验仍由各入口先做。

| 事 | 现状 |
|---|---|
| 履约方式取值 | `ai.neargo.shop.common.Fulfillments`；自送是 `MERCHANT_DELIVERY`，写在 `ord_store_order.fulfillment` |
| 履约单的类型取值 | `ord_fulfillment.fulfillment_kind`，自送是 `SELF_DELIVERY`；这是履约单自己的列，订单上不写这个值 |
| 商家端动作 | 备货（只记时刻）、发货（自送走不通）、送达、改履约方式（只在待履约时，自送与快递互换） |
| 顾客端 | `FULFILLING` 的自送单显示「配送中」；`SubOrderShipped` 发开始配送通知，`SubOrderCompleted` 发已送达通知 |
| 自动收尾 | 有「商家发货」流水的单满期自动确认收货，自送单开始配送后同样适用 |
| 行业插件 | 餐饮外送只存地址，没有派工；行业单的履约走 `ord_industry_fulfillment`，通用的送达接口本来就拒绝行业单；美业没有上门派工代码。没有重复建设 |

**GS-23 每一步对到代码**：

| 步 | 接口 | 服务 | 改前 | 本篇后 |
|---|---|---|---|---|
| 1 看单、备货 | `GET /biz/order`、`POST /biz/order/{subOrderNo}/prepare` | `MerchantOrderService#list`、`#prepare` | 看单有；备货报 500 | 都能用 |
| 2 指派 | `POST /biz/order/delivery-task/assign` | `CourierTaskService#assign` | 没有 | 有 |
| 3 看自己的任务 | `GET /biz/order/delivery-tasks` | `CourierTaskService#tasks` | 有，永远为空 | 有数据 |
| 3a 开始配送 | `POST /biz/order/delivery-task/start` | `CourierTaskService#start` | 没有 | 有 |
| 4 回报送达 | `POST /biz/order/delivery-completions` | `CourierTaskService#complete` | 有，无单可完成 | 能用 |
| 5 订单完成 | 第 4 步同一事务里 | `MerchantOrderService#delivered` | 有 | 不变 |

明确不受影响的：快递发货、自提核销、行业单、`delivered` 与 `ship` 两个接口的行为、结算与售后规则。

## §2 方案

### 2.1 任务的状态

一张自送单同一时间最多一条进行中的任务。任务就是 `ord_fulfillment` 的一行，现有的列够用，不加列、不加表。

| 状态 | 含义 | 怎么来 |
|---|---|---|
| `PENDING` | 已指派，还没出发 | 指派 |
| `DOING` | 配送中 | 店员开始配送 |
| `DELIVERED` | 已送达 | 店员回报 |
| `CANCELLED` | 指派被取消，或改派给了别人 | 取消、改派 |
| `CLOSED` | 任务没走完，订单已从别的路收尾。只在查询结果里出现，不写库 | 见 §2.4 |

取值、类型、骑手引用前缀都放在 `DeliveryTaskCodes`，注解 SQL 拼常量。

| 列 | 写什么 |
|---|---|
| `fulfillment_no` | `BizKey.next(BizKey.DELIVERY_TASK)`，对外叫 `taskNo` |
| `source_system`、`source_type`、`source_no` | `SELF`、`SUB_ORDER`、门店订单号 |
| `fulfillment_kind` | `SELF_DELIVERY` |
| `rider_ref` | `MCH_ACTOR:` + 店员号（`mch_account_no`），沿用已有的读法 |
| `stage` | `RIDER_ASSIGNED`、`PICKED`、`DELIVERED`，用列注释里已有的取值 |
| `actor_no` | 开始配送或送达的人 |
| `created_by`、`created_at` | 谁指派、什么时候指派 |

### 2.2 接口与权限

不新增权限码。`biz:ship`（发货与标记送达）管指派、改派、取消、看全店；`biz:delivery:self`（本人配送任务）管自己的任务。

| 接口 | 权限 | 参数 | 返回 |
|---|---|---|---|
| `POST /biz/order/delivery-task/assign` | `biz:ship` | `storeOrderNo`、`courierNo`、`replaceTaskNo`（改派时给） | 任务 |
| `POST /biz/order/delivery-task/cancel` | `biz:ship` | `storeOrderNo` | 无 |
| `GET /biz/order/store-delivery-task/list` | `biz:ship` | `storeOrderNo`、`status`、`page`、`size`，都可不传 | 分页的任务 |
| `GET /biz/order/delivery-task/courier/list` | `biz:ship` | 无 | 店员号与显示名 |
| `POST /biz/order/delivery-task/start` | `biz:delivery:self` | `storeOrderNo` | 无 |
| `GET /biz/order/delivery-tasks`（已有） | `biz:delivery:self` | 无 | 多了 `taskStatus` |
| `POST /biz/order/delivery-completions`（已有） | `biz:delivery:self` | `storeOrderNo` | 不变 |

任务的字段：`taskNo`、`storeOrderNo`、`courierNo`、`courierName`、`status`、`assignedBy`、`assignedAt`、`deliveredAt`（时间是毫秒时间戳）。

错误码都用现有的：

| 情况 | 错误码 |
|---|---|
| 单不存在或不是本店的 | `NOT_FOUND` |
| 不是自送、行业单、状态不是待履约或履约中 | `ORDER_STATE_ILLEGAL` |
| 有没结的售后；已经派给别人；`replaceTaskNo` 不是当前那条 | `CONFLICT` |
| 被指派的人不是本店能配送的店员；店员动别人的任务 | `FORBIDDEN` |
| 取消时没有进行中的任务 | `NOT_FOUND` |

「我的配送任务」里原有的 `status` 继续固定给 `FULFILLING`：Pocket 靠它决定出不出「确认送达」按钮。任务自己的状态放在新字段 `taskStatus`。这样现在的 Pocket 不改就能用，店员没点「开始配送」也能直接回报送达（状态机本来允许待履约直接到已完成）。

### 2.3 流程

锁的顺序一律是先锁订单行（`StatusCasMapper#lockOrder`），再动任务。「一单一条进行中」靠这把锁保证，表上没有对应的唯一约束。`complete` 原来是一条联表语句同时锁两行，也改成先锁订单。

- **指派**：查这个人是不是本店能配送的店员 → 锁订单并检查能不能派 → 有进行中的任务时：同一个人直接返回原任务；换人则 `replaceTaskNo` 必须等于当前任务号，旧任务写 `CANCELLED` → 插入新任务。
- **开始配送**：锁订单 → 锁自己的任务 → 任务转 `DOING` → 订单还在待履约时走 `SHIP_BY_MERCHANT` 到履约中，出配送交接单、报微信发货、发 `SubOrderShipped`。改派后订单已在履约中，只改任务。重复点不报错。
- **送达**：锁订单 → 锁自己的任务 → 任务转 `DELIVERED` → `MerchantOrderService#delivered`。
- **取消**：任务转 `CANCELLED`，订单状态不退回。有没结的售后时也能取消，因为这时正需要把人叫回来。

改派不改原来那一行，而是取消旧的、新开一条，所以谁派过谁都查得到，不需要另建历史表。

`replaceTaskNo` 是防两个店长同时派单：后点的人看到的任务号已经不是当前的，就会被拒，而不是悄悄把前一个人的安排盖掉。

店员身份统一用 `StaffOperatorPort` 换成 `mch_account_no`：员工会话换出来与现在相同，老板会话原来是登录号，换成老板自己的店员号，这样老板也能派给自己。

### 2.4 订单从别的路收尾

店员直接点「送达」、自动确认收货、退款、取消、改成快递，都会让任务没有必要再做。做法是查询时推导：任务是 `PENDING` 或 `DOING`，但订单已不是「自送且待履约或履约中」，就显示 `CLOSED`，也不再出现在店员的待办里。

没有选「订单收尾时顺手关任务」：订单状态的唯一写入口 `TradeStatusWriter` 服务所有订单，往里加一条配送表的写入，等于让每一张自提单、柜台单的完成都依赖这张表。代价是库里会留着 `PENDING`、`DOING` 的旧行，按任务做统计时要用同一个推导条件，不能直接数状态列。

已知的边角：待履约的自送单派了人之后改成快递、又改回自送，原来的任务会重新出现。人还是那个人，店长可以取消。

### 2.5 迁移

- 门店交易库：没有。
- 主库 `V781__delivery_task_actions.sql`：只有数据，登记 5 个新接口的资源与权限规则。规则要求权限码有已实现的功能点：`biz:delivery:self` 在 V768 登记过；`biz:ship` 原来只由上线脚本 `05-seed-biz-roles.sql` 登记，这里补一条，已有就跳过。

### 2.6 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `shop-core/.../trade/service/DeliveryTaskCodes.java` | 取值 |
| 修改 | `shop-core/.../trade/service/CourierTaskService.java` 与实现 | 指派、取消、开始、全店列表、可派的人 |
| 修改 | `shop-core/.../trade/mapper/CourierTaskMapper.java` | 对应 SQL |
| 修改 | `shop-core/.../trade/service/MerchantOrderService.java` 与实现 | `lockForDelivery`、`startDelivery`；发货与开始配送共用 `handOver` |
| 修改 | `shop-core/.../trade/order/printing/service/impl/OrderPrintFactServiceImpl.java` | 商家会话出单报错，见 §1 |
| 新增 | `shop-core/.../trade/api/biz/BizDeliveryTaskController.java` | 店长用的 4 个接口 |
| 修改 | `shop-core/.../trade/api/biz/BizCourierController.java` | 店员开始配送；身份换算 |
| 新增 | `shop-base/.../spi/merchant/StoreStaffPort.java` 与 `shop-merchant` 的实现 | 本店持有某个权限的在职店员 |
| 修改 | `shop-base/.../common/BizKey.java` | 任务号前缀 |
| 登记 | `V781`、`biz-p0-legacy.tsv`、P0 两份清单、测试里的条数 | |

### 2.7 各端以后要接什么（本次不改）

- **Pocket**：订单详情加「指派配送」（选人、改派、取消）；「我的配送任务」加「开始配送」按钮，按 `taskStatus` 显示待出发、配送中；店长的全店配送列表。
- **运营端**：不需要接。要看的话只读展示任务即可，没有排期。
- **待用户定**：只有「本人配送任务」权限的店员现在看不到收货地址和电话，待办里只有单号（原设计如此）。有「看订单」权限的人，待办里已带收货人、电话、地址（2026-12-24，[TDD-Pocket只读数据补充](TDD-Pocket只读数据补充.md) §2.8）。真去送货需要地址，给不给、电话要不要打码，要先定口径再开。
- **顾客端**：不用改，订单进履约中后自然显示配送中。

### 2.8 以后怎么扩

- **一单多次、部分配送**：放开「一单一条进行中」，每条任务用 `command_snapshot`（列注释就是「交付哪些行、多少数量」）写清送哪些行；订单要等全部行送完才转已完成。那时 `delivered` 不能再由单条任务直接触发，要先算剩余。
- **送达凭证**：`evidence_json` 已有，放照片或签收人。
- **送不到**：`FAILED` 与 `error_code` 已有，本次没有「配送失败」的动作，店长用取消或改派处理。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 |
|---|---|
| AC1–AC3 | `DeliveryTaskFlowTest#paidOrderIsAssignedStartedAndDelivered`（下单、付款、指派、开始、送达、顾客端状态、通知与交接单各一次）、`#courierMayCompleteWithoutStarting`、`#ownerCanDeliverPersonally`；`DeliveryTaskMysqlTest#aTaskIsWrittenStartedAndDelivered` |
| AC4 | `DeliveryTaskFlowTest#reassignmentReplacesTheNamedTaskAndKeepsHistory`、`#cancelledAssignmentLeavesTheOrderAndAllowsAnother`；`DeliveryTaskMysqlTest#twoManagersAssigningAtOnceLeaveExactlyOneOpenTask` |
| AC5、AC6 | `DeliveryTaskFlowTest` 各条里的全店列表与可派名单断言 |
| AC7 | `DeliveryTaskFlowTest#ordersThatCannotBeDeliveredAreRejected`、`#onlyEligibleStaffAndOnlyTheirOwnTasks` |
| AC8 | `DeliveryTaskFlowTest#taskIsClosedWhenTheOrderEndsAnotherWay`；`DeliveryTaskMysqlTest#anUnfinishedTaskShowsAsClosedOnceItsOrderEnds` |
| §1 备货缺陷 | `DeliveryTaskFlowTest#staffWithShipPermissionPreparesTheOrder`；`PhaseOneOrderEndToEndFlowTest`（老板备货那一步） |
| 权限登记 | `BizEndpointPermTest`、`BizP0PolicyTest`、`BizResourceIndexTest` |

`DeliveryTaskFlowTest` 跑整个应用加自己的 H2 库；`DeliveryTaskMysqlTest` 用模块迁移 `db/n_trade` 从零建 MySQL 库，跑真实 SQL 与行锁。没有在真机、Pocket 或任何部署环境上验证。

## §6 对账二 · 设计 → 实现

拿提交里的文件逐个对 §2.6，设计里列的全部落地，没有落空的。设计之外多改的：

| 文件 | 为什么 |
|---|---|
| `docs/api/delivery-task.openapi.json`、`docs/api/backend-ui-delivery-delivery-task.json` | 新接口的契约，以及「前端在 Pocket 接，本仓库旧 b-app 不接」的登记，闸门要求 |
| `backend/scripts/gen-trade-design-test-overlay.py`、三份测试库结构 | 测试库原来没有 `ord_fulfillment`；H2 的约束名全库唯一，与 `ord_industry_fulfillment` 撞名时改加表名前缀 |
| `CourierTaskTest`、`OrderJourneyFixture` | 前者跟随构造参数，后者多给一个取老板令牌的方法 |
| 网关接口清单、权限矩阵、术语表、分层清单等生成物 | 生成器重出 |
