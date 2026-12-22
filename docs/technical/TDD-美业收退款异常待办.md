# TDD-美业收退款异常待办

状态：已实现，未合入、未部署（ai-shop 与 Pocket 都在分支 `claude/beauty-trade-exception`）
关联：[美业-任务清单](美业-任务清单.md) 2.5 后半、[美业-功能接口库表对齐](美业-功能接口库表对齐.md) Q18、[TDD-美业只退一项作废对应任务](TDD-美业只退一项作废对应任务.md)
创建：2026-12-22 · 最后更新：2026-12-22

有两种情况系统自己收不了尾，以前只写日志：收了钱却没对应到服务，退了款时段还占着。现在系统先自己重试，仍不成的列在美业首页，店里看得到、知道找谁。

## §0 对账一 · 需求 → 设计

原需求是 Q18 的一句话：「绑不上的单取消被拒、退款后时段放不掉、工单已冻结时订单被取消，只写日志，店里看不到」。读代码后有三处要更正，见 §1。验收条件按更正后的写。

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 门店订单已付，但没有对应到任何服务，列为「收了款没用上」；点进去是那张订单，可以退款 | 查询 `selectPaidUnused` |
| AC2 | 线上付过的预约被门店取消、款还没退，同样列出 | 同上 |
| AC3 | 绑不上、又还没付的单，系统一直取消到成功，不用人管 | `abandon` 记 `CANCELLING`，沿用现有的重试取消 |
| AC4 | 整单退款的通知丢了或没处理成，系统自己补上：工单开着的隔 5 分钟查一次，还没到店的隔 30 分钟；补上之前那一项开不了工 | 恢复任务与开工前都先向零售查一次状态 |
| AC5 | 时段放不掉时，退款和任务作废照样记下 | 记账与收尾拆成两个事务 |
| AC6 | 时段没放出来的，系统每 5 分钟重试；没成之前列为「退了款没收尾」 | 查询 `selectRefundUnsettled`，恢复任务与列表共用 |
| AC7 | 退了款、收了尾，那一条自己消失，不用人点「已处理」 | 待办由现有状态查出来，不存 |
| AC8 | 只看得到本店的；没有查看订单权限的人看不到 | `ServiceSubmissionAccess#authorize` |
| AC9 | Pocket 美业首页显示条数，点开是列表；没有就不显示 | Pocket B10、B26 |

**孤立项**：「工单已冻结时订单被取消」不做，理由见 §1 第 3 条。

## §1 现状与影响面

以下写的是改之前的情况。第 1、2 条已用会失败的用例复现（`RefundSettlementIT`，改之前 9 条里 8 条失败）；第 3 条是读代码得出的。

1. **绑不上的单取消被拒**会真的发生。例如建单结果不明，期间店员改了工单，那张零售单又被付掉了（`StoreSaleCheckout#abandon`）。
   - 已付的：送审行记 `PAID`，没有任何绑定。打开那张工单的账单能看到它和已付金额，但「已付未用」是空的（绑定事务整个回滚，没有留下仲裁行），店员看不出这笔款没用上。
   - 它一直占着那几项服务：再送审会被当成重复，撤单会提示已付。退款之后才解开。
   - 还没付的：送审行记 `AWAITING_PAYMENT`，之后只查状态，不再取消，顾客仍可能把它付掉。
2. **退款后时段放不掉**，主要不是日志里那几句。
   - 占用引擎放不掉时抛异常，整个退款事务回滚：送审行还是 `PAID`，任务也没作废。
   - 退款通知是提交后通知，失败不重投。恢复任务对已付的行只查「按项退了几份」，不查整单状态；整单按金额退不记份数，所以查不出来，会一直停在 `PAID`。
   - 开工前对已付的单同样只查份数，因此整单退掉的服务仍能开工。
   - 线上付、还没到店的预约不在复查范围内，通知丢了就一直保留预约。
3. **工单已冻结时订单被取消**，现有代码走不到。工单只在任务全部完成或作废时冻结，那时已没有「待开工」的任务。日志保留作防御，不列待办。

不受影响：餐饮、零售自己的单、按项退的规则、到店撤单（它放不掉时段就整笔回滚，店员当场看到失败）、记履约。

## §2 方案

### 选择

- **不建表，由现有状态查出来。** 是不是还没处理，看送审行、预约、工单和占用就知道；另存一份会和事实对不上，还要人去点「已处理」。
- **先让系统自己补，补不上才列。** 第 1 种里没付的、第 2 种里通知丢了的，重试就能好，不该让店里操心。
- **不做「再处理一次」按钮。** 系统每 5 分钟重试同一段代码，店员点一次结果一样。一直不成说明占用数据有问题，页面请店里联系客服。
- **线上付过又爽约的不列。** 店里可能按规则不退；列出来，不退的就永远消不掉。
- **已退过一部分的不列。** 说明店里处理过，剩下的是有意留的。

### 契约变更

新增一个接口，`/biz/x/beauty/.+` 已放行，不用加规则。权限用已有的查看订单 `BizPerms.ORDER_VIEW`，在服务内判。

`GET /biz/x/beauty/trade-exception/list` → `List<TradeExceptionVO>`，新的在前，最多 100 条：

| 字段 | 说明 |
|---|---|
| `kind` | `PAID_UNUSED` 收了款没用上；`REFUND_UNSETTLED` 退了款没收尾 |
| `storeOrderNo` | 门店订单号，两种都有 |
| `appointmentNo`、`workOrderNo` | 有才给 |
| `currency`、`paidMinor`、`refundedMinor` | 取自零售那张单；零售暂时查不到时为空，这一条照样列出 |
| `slotStartAt`、`slotEndAt` | 还占着的时段；只有 `REFUND_UNSETTLED` 且时段没放出来时有 |
| `observedAt` | 系统最近一次核对的时刻 |

库表、权限码、词条、配置：无变更，不用执行脚本。送审行多两条允许的前进：`PLACING → CANCELLING`、`UNKNOWN → CANCELLING`，取值本身已在库表约束里。

### 规则

1. **收了款没用上**：送审行是 `PAID`，它的门店订单没有任何绑定行，并且满足其一：
   - 送审来自工单；
   - 预约线上付，已经挂到工单上，却一项都没对上；
   - 预约线上付，预约已取消。

   还没到店的预约、刚开单等着补绑的（现有恢复每 5 分钟补一次）都不算。
2. **退了款没收尾**，满足其一：
   - 送审行 `REFUNDED`、没有工单，预约还是 `CONFIRMED`；
   - 送审行对应的工单还开着，任务却已全部完成或作废；
   - 绑在这张单上的任务已作废，它的占用单元还没放，且时段还没过。时段过了就不再列，已经不影响排班。
3. **绑不上又没付的**：`abandon` 取消被拒时，零售是待付就记 `CANCELLING`，是已付就记 `PAID`。`CANCELLING` 的重试取消、付掉后转 `PAID` 都是现成的。
4. **退款分两步记**：
   - 第一个事务：送审行记 `REFUNDED`，没开工的任务作废。
   - 第二个事务：锁住预约、工单、任务，按当时的状态收尾（放时段、作废工单、取消预约）。失败只记日志，留给规则 2 查出来。
   - 按项退（`voidRefundedLines`）同样拆开。收尾仍是 `settleVoided` 一段，到店撤单继续在自己的事务里调它。
   - 收尾可以重复执行：已放掉的单元跳过，已作废的工单、已取消的预约不动。
5. **恢复任务**：
   - 复查已付的行时，先 `refresh` 查整单状态，再查按项退的份数。
   - 复查范围加上「线上付、还没到店」的预约，每 30 分钟一次，免得远期预约太多时频繁查零售。
   - 工单开出超过 3 天的照旧不再复查，由开工前那次查询兜底。
   - 新增一步：用规则 2 的同一个查询挑出没收尾的，每 5 分钟重试一次。先记观察时刻再做，做不成也隔 5 分钟。
6. **开工前**：已付的单也先查整单状态。零售查不到时照旧放行，只记日志。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-api/.../service/TradeExceptionService.java`、`dto/TradeExceptionVO.java` | 接口与返回；两种 `kind` 是常量 |
| 新增 | `beauty-core/.../service/impl/TradeExceptionServiceImpl.java` | 鉴权、两个查询、逐单向零售取金额 |
| 新增 | `beauty-web/.../api/biz/BizTradeExceptionController.java` | 只取当前门店，写法同其他控制器 |
| 修改 | `beauty-core/.../mapper/BeautyMappers.java` | `selectPaidUnused`、`selectRefundUnsettled`；复查范围加未到店预约 |
| 修改 | `beauty-core/.../entity/BtyServiceSubmission.java` | 两条允许的前进 |
| 修改 | `beauty-core/.../service/impl/StoreSaleCheckout.java` | 规则 3、4、5 |
| 修改 | `beauty-core/.../service/impl/ServiceTaskWorkflowServiceImpl.java` | 规则 6：查整单状态放进它本来就调的 `voidRefundedLines`，这里只改注释 |
| 修改 | Pocket `feature/beauty`：`HomeScreens`、`TradeExceptions`（B26）、`RemoteBeauty`；`app` 的 `BeautyGlue`；`PageIndex` 登记 B26 | 见下 |

**索引**：绑定行按来源单号查（`idx_bty_trade_binding_1`），占用单元按占用号查（`idx_booking_hold_unit_2`），都已有。送审行没有「门店 + 交易进度」的索引，要扫本店的送审行。一家店一年约一两万行。实测两万行时每个查询 120 毫秒以内（§5），没到 200 毫秒，不加索引。

### Pocket

- **B10 美业首页**：统计条下面一行「待處理 N 筆」，点进 B26。没有待办、没有权限或查询失败都不显示，不挡首页。
- **B26 待處理**：两组，文案如下。

| 组 | 每条显示 | 说明 | 点开 |
|---|---|---|---|
| 收了款沒用上 | 订单号、金额 | 这笔款没有对应到服务，请退款 | 订单详情，现有退款入口 |
| 退了款沒收尾 | 订单号、还占着的时段 | 系统会自动重试；一直在的话请联系客服 | 预约或服务单 |

### 不做

- 推送、短信提醒；跨店汇总。
- 线上付的预约有一两项没对上、其余对上的：工单账单已显示「已付未用」。
- 建单一直没结果的列表：恢复任务每 30 秒在推，另有「查詢並繼續」（2.5 前半）。
- 修复占用数据的工具：真出现时按现场处理。

### 实施顺序

1. 后端规则 3–6：先写会失败的用例，再改。不依赖接口，单独就有用。
2. 后端查询与接口，量一次耗时。
3. Pocket 首页与 B26。
4. 更新 Q18、节点清单 F10-02 与 F11-01、功能清单 T04、美业接口清单。

后端先上、Pocket 后上；旧版 Pocket 不受影响。上线后已经卡住的单会被恢复任务自动挑出来，不用修数据。

## §5 对账三 · 实现 → 需求（测试）

规则 3–6 在 `RefundSettlementIT`，列表与权限在 `TradeExceptionIT`，都连本机 MySQL、零售用受控的假端口。

| AC | 测试 |
|---|---|
| AC1 | `paidOrderBoundToNothingIsListedUntilRefunded`、`partlyRefundedIsNotListedAndUnreachableRetailStillLists` |
| AC2 | `paidAppointmentCancelledByTheStoreIsListed`；不该列的：`ordersInNormalUseAreNotListed`、`paidNoShowIsNotListed` |
| AC3 | `unpaidOrderNobodyOwnsIsCancelledUntilRetailAgrees`、`orphanPaidWhileBeingCancelledBecomesPaid`；试算单取消后能再试算：`PricedCheckoutIT#pricedOrderCancelledLaterYieldsTheWorkOrderVersion` |
| AC4 | `recoveryPicksUpAFullRefundWhoseNoticeIsLost`、`recoveryPicksUpAFullRefundBeforeArrival`、`fullyRefundedTaskCannotStartEvenWithoutTheNotice`；零售查不到照常开工：`paidTaskStillStartsWhileRetailIsUnreachable` |
| AC5 | `fullRefundIsRecordedAndSettledLaterWhenTheSlotCannotBeReleased`、`lineRefundIsRecordedAndItsSlotReleasedLater`、`refundBeforeArrivalIsSettledLater` |
| AC6 | `refundedLineStillHoldingItsSlotIsListedUntilSettled`、`refundedAppointmentStillStandingIsListed` |
| AC7 | 上面列出的各条，处理完后都断言列表为空 |
| AC8 | `onlyThisStoreAndOnlyWithOrderPermission`；路径与换店：`BeautyNoIdPathTest#trade_exceptions_come_from_the_current_store_only` |
| AC9 | Pocket `ReceptionUiTest#homeShowsTradeExceptions`、`RemoteBeautyTest#tradeExceptionsAreRead` |

结果（2026-12-22，本机）：

- 美业插件的场景测试（连 MySQL）与单元测试全部通过；插件闸门 `check-beauty-plugin.sh` 通过，含宿主两种装配。
- Pocket `feature:beauty`、`core:common`、`app` 三个模块的测试通过，正式包源码能编译。
- 耗时：送审、预约、工单各两万行，任务与绑定各四万行，占用单元二十四万行，其中两千项已作废。各查五次，最慢的一次：收了款没用上 114 毫秒，退了款没收尾（单店）88 毫秒、（全部主体，恢复任务用）118 毫秒，已付复查 79 毫秒。
- **没有验证**：没连真实零售与 .81，没在真机或模拟器上走过。

不变的行为由现有用例守住：`refundIsRecordedEvenWhenTheHoldIsGone`、`unstartedWorkOrderStaysWithItsAppointmentWhenTheHoldCannotBeReleased`、`cancelRollsBackWhenTheHoldCannotBeReleased`、`refundingOneLineVoidsOnlyItsTask`。

## §6 对账二 · 设计 → 实现

与设计不同的三处，契约没有变：

- **没做 `beauty-channel`、`beauty-server`。** 同类的门店接口（房间班表、排班报表）都没有远程实现，现在也只有嵌入部署；要独立部署时一起补。
- **取消掉没人认的试算单时，顺带让出工单版本。** 不让出的话，那张工单之后无法再试算。只有启用零售试算的门店会遇到。
- **Pocket 签到页改成按预约号读。** 原来只在「今天起三天」的看板里找，从待办点进更远的预约会是空页。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-22 | 建档 | 任务 2.5 后半 |
| 2026-12-22 | 实现；§1、§2 索引、§5、§6 按结果更新 | 用户确认开始实现 |
