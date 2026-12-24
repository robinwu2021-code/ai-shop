# TDD · 餐饮首店小修（Y3、Y4、Y8）

> 状态：已实现｜档位 1（厨房任务与桌台占用的内容变了；不加端点、不改库）｜2026-12-24
> 来源：Pocket 逐页实测。从 `claude/food-table-fees` 的 `aa366e20e5` 单独摘出，基线 `v2` `19ba16add8`；附加费、先付折扣、Y5、Y6、换桌后的占台时间都没带。
> 那条分支里的《TDD-餐饮Pocket实测修正》是八条的全版，合进来以后以它为准，本文可删；§1 的「付清就转」是这里新加的，要并过去。

## 0 触发条件与落点

| 编号 | 什么时候碰到 | 后果 | 落点 |
|---|---|---|---|
| Y3 | 先吃后付，整道菜没做就退掉，再结帐 | 门店订单多一行 0 元、数量 1 的菜 | `DiningPostpayCheckout#lines` |
| Y4 | 菜设了打包工序，内用下单 | 厨房多一张打包任务，没人点完就不能上菜。App 会自己补点，H5、接口、厨显不会 | `KitchenTaskServiceImpl#withoutPacking` |
| Y8 | 先付的店，预约或候位的客人入座，再点单付款 | 入座时开的帐单一直空着，挡清台和日结 | `PrepayTableOccupancy#takeSeat`、`CheckServiceImpl#closeEmpty`、`DiningCheckoutServiceImpl#accepted` |

Y3、Y4 的测试先在没改的 `v2` 上跑过，都是红的。Y8 在 `v2` 上是读代码确认的：先付单不挂帐单，也没有别处会关掉它。

## 1 规则

- **Y3**：退光、又不收钱的菜不列。还收钱的照列。
- **Y4**：内用的菜只要还有别的工序，就不建打包任务；内用套餐由里面的菜各自做好，套餐本身也不打包。只设了打包这一道的照建，不然没有任务可做。外带、外送不变。已经进了厨房的旧任务不动。
- **Y8**：付清时马上作废空帐单，同一段占用改由先付单接着占，坐下的时间不变。
  - 没付款之前不动：付不成时桌还是他们的。
  - 先作废帐单（交易库），再改占用（行业库）。中断了由 `food-table-recovery` 接着做；十分钟内，收尾扫描不会把它当成客人走了。
  - 帐单占着几张桌、或同桌拼了别的帐单时不转，仍要店员处理。

## 2 Pocket 要知道的

1. 内用不再有 `taskRole=PACK` 的任务，代为补齐打包的那段可以留着。
2. 预约、候位入座的先付桌付款后，桌上不再有帐单，按「先付用餐中」显示；预约、候位单上的 `checkNo` 还在，指向一张 `VOIDED` 的帐单。

## 5 测试

| 编号 | 测试 |
|---|---|
| Y3 | `DiningPostpayCheckoutTest#aDishReturnedWholeIsNotOnTheStoreOrder` |
| Y4 | `PaidReturnRefundTest#onlyOrdersThatLeaveTheStoreGetAPackingTask`；`FoodNewStoreNativeIT` 两家新店只做、不打包就能上菜 |
| Y8 | `CheckServiceTest#aPaidOrderTakesOverTheSeatOfAnEmptyPrepayCheck`（含中断后补做）、`#onlyEmptyPrepayChecksAreClosed`；`DiningCheckoutServiceTest#retailPaidAtTheCounterAcceptsTheBatchCancelsUntouchedSettlementsAndClosesTheCart`（付清就核对桌）；`FoodNewStoreNativeIT#queuedPrepayGuestsLeaveNoEmptyCheckBehind`（取号、叫号、入座、付款、上菜） |

`aa366e20e5` 原来只在下单时和后台扫描时核对桌，付清时不核对：没开定时任务时空帐单永远不会关。整链第一次跑就红在这里，已补上。
