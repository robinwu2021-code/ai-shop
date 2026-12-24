# TDD · 餐饮 Pocket 实测修正（Y1–Y8）

> 状态：已实现（Y7 两点待用户定）｜档位 1（接口返回的内容变了，不加端点、不改库）｜2026-12-24
> 来源：Pocket 逐页实测查出的八条。基线 `d54f389fe1`（含 2.11 附加费单列）。

## §0 逐条结论

| 编号 | 现象 | 结论 | 落点 |
|---|---|---|---|
| Y1 | 服务费摊进菜钱，打折、退菜都按含费金额算 | 2.11 已修好，这次用 Pocket 的数字加测试 | `DiningPostpayCheckout`、`TableFees` |
| Y2 | 退菜只扣菜钱、服务费留着 | 同上：服务费结帐时按剩下的菜现算 | 同上 |
| Y3 | 整道退掉的菜仍以 0 元、数量 1 进门店订单 | 已修 | `DiningPostpayCheckout#lines` |
| Y4 | 内用也建打包任务，不做完不能上菜 | 已修 | `KitchenTaskServiceImpl#withoutPacking` |
| Y5 | 操作记录里同一道菜按任务各记一笔 | 已修 | `TableRecords#oncePerDish` |
| Y6 | 帐单并到别桌，占用结束原因记成「客人先走」 | 已修，改记 `MOVED` | `TableOccupancyOperations#mergedAway` |
| Y7 | 预约不回联系人；要到时段结束才能标未到 | **没改，待用户定**，见 §3 | — |
| Y8 | 预约、候位入座的先付桌带着空帐单；换桌后占台时间重算 | 已修，多桌的除外 | `PrepayTableOccupancy#takeSeat`、`CheckServiceImpl#closeEmpty`、`#seatedSince` |

对应任务清单 2.12（Y3–Y8）：Y3、Y4、Y5、Y6、Y8 已做，Y7 的两点没做，要用户先定。留在 `claude/food-table-fees`，等首店冻结后再合。

已做的里面，这种少见的情形没有处理：

- Y8：先付客人占着几张桌，或同桌拼了别的帐单时，空帐单不会自动作废，要店员取消那张空帐单，否则挡清台和日结。

## §1 规则

- **Y4**：内用的菜，只要还有别的工序，就不建打包任务；内用套餐由里面的菜各自做好，套餐本身也不打包。只给菜设了打包这一道的照建，不然没有任务可做。外带、外送不变。已经送进厨房的旧任务不动。
- **Y5**：同一道菜的「开始」只留最早动手的任务，「做好」「上菜」只留最后完成的任务。重做另开一张单，单独算。报损、作废、等叫、叫起照旧逐笔记。
- **Y6**：并过去的帐单没有换桌操作，所以占用历史里 `endReason` 是 `MOVED`、`movedTo` 为空。改之前已经并过的不回填。并桌做到一半断了、由后台收尾的，也记 `MOVED`。
- **Y8 空帐单**：先付单不挂帐单，入座时开的那张会一直空着，还会挡清台和日结。现在客人付款后作废空帐单，同一段占用改由先付单接着占，坐下的时间不变。
  - 没付款之前不动：付不成时桌还是他们的。
  - 先作废帐单（交易库），再改占用（行业库）；中断了由后台扫描接着做，十分钟内收尾扫描不会把它当成客人走了。
  - 付清时马上核对这张桌（`DiningCheckoutServiceImpl#accepted`），不等后台扫描；没开定时任务也会关。
  - 帐单占着几张桌、或同桌拼了别的帐单时不转，照旧要店员处理。
- **Y8 时间**：`check/get` 的 `occupancies[].startedAt` 改成客人坐下的时间，换桌、加桌后不变。每张桌自己的起讫仍看占用历史。

## §2 Pocket 要知道的

1. 内用不再有 `taskRole=PACK` 的任务。App 代为补齐打包的那段可以留着，遇不到任务时什么也不做；上线前已进厨房的旧单还有。
2. 占用历史会出现 `MOVED` 而没有 `movedTo`，App 现在显示的是通用的「换走」，不用改。
3. 预约、候位入座的先付桌付款后，桌上不再有帐单，按「先付用餐中」显示；预约、候位单上的 `checkNo` 还在，指向一张 `VOIDED` 的帐单。
4. `occupancies[].startedAt` 换桌后不再重算，App 不必再拿第一道菜的时间去补。

## §3 待定（Y7）

- **联系人**：不返回是 M0 时写明的规则（`TDD-餐饮系统-M0基础工程与接入方案.md`「不返回联系人/buyer身份」），不是漏了。要改的话，建议只在预约详情与列表给有「查看订单」权限的店员。
- **何时能标未到**：现在要等预约时段结束，验收标准 TBL-020 也这样写。「保留 15 分钟」只是 Pocket 本地的预设值，服务端没有这一项；
  门店设定里的 `RESERVATION_HOLD_MINUTES` 是预约**之前**留桌多久，两回事。要改的话，建议过了预约时间 15 分钟就能标。

## §5 测试

| 编号 | 测试 |
|---|---|
| Y1 | `DiningPostpayCheckoutTest#theServiceChargeStaysOutOfTheDishes`：菜 270 元、费 27 元；八折 243 元；门店订单上菜的金额不含费，退一份即 108 元 |
| Y2 | `#returningADishTakesItsServiceChargeToo`：退后 132 元 |
| Y3 | `#aDishReturnedWholeIsNotOnTheStoreOrder` |
| Y4 | `PaidReturnRefundTest#onlyOrdersThatLeaveTheStoreGetAPackingTask` |
| Y5 | `TableRecordsTest#aDishMadeAtTwoStationsIsOneRecordPerStep` |
| Y6 | `CheckServiceTest#aMergedTableIsRecordedAsMoved`、`#aMergeFinishedInTheBackgroundIsRecordedAsMovedToo`、`DiningPostpayCheckoutTest#twoTablesBecomeOneBill` |
| Y8 | `CheckServiceTest#aPaidOrderTakesOverTheSeatOfAnEmptyPrepayCheck`（含中断后补做）、`#onlyEmptyPrepayChecksAreClosed`、`#movingKeepsTheTimeTheGuestsSatDown` |

Y3、Y4、Y5 与 Y8 的时间四条，改之前先跑过，都是红的。Y1、Y2 改之前就是绿的。

