# TDD-餐饮上菜后回报零售的补报（X55）

> 状态：已实现 · 2026-12-24 · 只进 v2，不进首店包

## §1 问题

店员点「已上」（`KitchenTaskServiceImpl#handover`）分两步：

1. 餐饮记交接，提交；
2. 调零售 `IndustryFulfillmentPort#fulfill`，报每行累计上了几份。

第 2 步没成时，第 1 步已经提交。最后一道菜碰上这种情况，零售那张单停在待履约，之后没有动作会再碰它。

现在能补上的只有两种：店员端用同一个请求键重试；零售已经记下命令、只差出库的（零售自己的 `recover`）。
没有重试、零售那边也没有记录的，没人补。

**影响**：先付单走不到完成；记库存的菜少出库。钱不受影响。

第 2 步会失败的情形：零售不通、超时；同一张单两个「已上」同时报，后一个版本对不上；单上占着没处理完的售后，或有没处理完的改单。
最后一种要等那件事处理完才报得进去，所以补报要能一直试，不能试几次就放弃。
餐饮退菜、订单页退款走零售的统一退款，不占售后号，不会挡住上菜回报。

## §2 做法

**记一笔「已报到哪次交接」**，不改表：行业库 `fnb_operation_receipt`，`object_type=ORDER_BATCH`、`object_no=批次号`、
`action=HANDOVER_REPORTED`、`request_no=交接号`（`FHOV…`）。零售回了结果且不是未决，就写这一行；写不成不影响上菜，下一轮再补。

**找谁没报**：有零售订单、履约方式是堂食或配送的批次，有 `CUSTODY_HANDOVER` 没有对应的那一行，且最后一次交接过了 1 分钟。
外带不在里面，它在核码时才报。`stock_status` 有值的批次也不在里面，出库由餐饮自己补。

**报什么**：到这次交接为止，每道菜累计上了几份，前面漏掉的菜一起报。页面当场报和后台补报用同一段代码。

- 零售已经记够的行不送；全都记够了（店员重试成功过）只写记录，不再报。
- 后付单按退菜后剩下的份数封顶（`KeptDishes`），零售不收比剩下更多的；先付单按买的份数收，不封顶。
- 报成了，这次和更早没记的交接都记上。

**怎么补**：

1. 用固定的键（由最后的交接号算出）调零售 `query`，拿到每行已记的份数和最新版本。
2. 还有没记够的，用同一个键 `fulfill`，操作人用原来点「已上」的那位（零售查询时核对操作人）。
3. 单已经取消或整单退完的，零售不会再收：不报，记一笔就了结。页面当场报的不走这一条，照旧由零售拒绝。
4. 报错、未决都留到下一轮。一批失败不挡别的批次。

跨库不开事务：先报零售，再写自己的记录；中间断了，下一轮发现零售已记够，只补记录。

**谁来跑**：现有的 `food-transaction-recovery`（每 2 分钟），加一段，每轮最多 50 批；多出来的每轮换一段，
一直报不进去的不会占住名额。不新增任务、开关、接口、表。

**一直补不进去的**：交接超过 30 分钟还没报成的，批次号写进这个任务的说明（最多列 5 个，另写总数），每次失败记一条 WARN。
任务不因此算失败，批数同时写进任务结果的 `backlog`，按积压条数配的告警看这个数；没有就是 0。没有记进订单异常：店员处理不了，Pocket 也不认得新的异常种类。
待补超过 50 批时，说明里只有这一轮试过的那些。

**并发**：零售按版本号拒绝过期的请求；页面与补报撞上时后一个失败，下一轮再来。

| 文件 | 改动 |
|---|---|
| `KitchenTaskServiceImpl` | 第 2 步搬去 `HandoverReports`，页面与补报共用 |
| 新 `service/support/HandoverReports` | 报零售、写记录、补报 |
| `CustodyFulfillmentPolicy#unreported` | 算每行该记几份 |
| `OrderBatchMapper#unreportedHandovers` | 找没报的批次（行业库内联表） |
| `DiningTransactionRecoveryServiceImpl#recoverDue` | 每轮末尾调用补报（和补停作废外带的菜同一处） |
| `DiningTransactionRecoveryService.Report`、`DiningTransactionRecoveryJob` | 多带一列批次号，写进任务说明与 `backlog` |
| `TableRecords#served` | 跳过 `HANDOVER_REPORTED`：它不是店员的操作，不进整桌操作记录 |

## §3 旧数据

上线前的交接都没有这一行，第一轮会把它们全当成没报。只扫最近 7 天受理的批次；这些零售大多已记够，只多几行记录。
更早还停着的单要另外列清单处理，不自动改。
报了 7 天还没报成的也不再扫，任务说明里不再出现，要在那之前处理掉。

## §4 确认过的

- 退菜与上菜交错：先付单累计交接数比剩下的多，零售照收，单走得到完成；后付单封顶后也走得到完成。两种都有整链用例。
- 收款之后才退菜的后付单，报上去也走不到完成，那是[另一件](零售-后付外带收款后退菜走不到完成.md)，这里补不了。

**会少报的一种**：后付单退菜刚把菜标成报损、厨房那一步还没做成时，正好轮到回报，封顶按已经退掉算，会少报那几份。
要两步之间恰好撞上，窗口很窄，没有处理。

## §5 验收

整链在一次性 MySQL 上跑，三库分开、首店开关：先付 12 条、后付 7 条全过。单测 `HandoverReportsTest` 11 条全过。

| AC | 测试 |
|---|---|
| 最后一次「已上」时零售不通，恢复后一轮内订单完成，再跑不多出库存 | `FoodPrepayCompletionNativeIT`、`FoodPostpayCompletionNativeIT` 的 `aReportRetailMissedIsSentByTheNextRecoveryRound` |
| 占着没处理完的售后时一直留着，处理完自动报上 | `FoodPrepayCompletionNativeIT#aReportWaitsForTheOpenAfterSale`（售后号由用例直接写进订单，没走真实的售后申请） |
| 上过的没报成就退掉，再上别的，单照样完成 | `FoodPrepayCompletionNativeIT#aDishReturnedAfterItsMissedReportStillCompletes`、`FoodPostpayCompletionNativeIT#aDishReturnedAfterItsMissedReportIsLeftOut` |
| 店员先重试成功，补报不再报第二次 | `HandoverReportsTest#theStaffRetryAlreadyReportedItSoItIsOnlyRecorded` |
| 中间一次没报、最后一次报成了，两次的菜都有 | `HandoverReportsTest#aMissedHandoverOfAnotherDishIsReportedWithTheNextOne` |
| 一批失败不挡别的批次，超过 30 分钟的列出批次号 | `HandoverReportsTest#oneFailureDoesNotStopTheOthersAndIsNamedAfterHalfAnHour`、`DiningTransactionRecoveryJobTest` |
| 漏报后整单退款、取消的补报时了结，不再重试 | `HandoverReportsTest#aMissedReportEndsOnceTheOrderIsRefundedOrCancelled` |
| 报成的记录不出现在整桌操作记录里 | `TableRecordsTest#postpaidPickupIsReadAloneWithItsCollectionTime` |
| 一直失败的不占住整轮名额 | `HandoverReportsTest#stuckBatchesDoNotHoldTheWholeRound` |
| 外带、库存自己占的、没有零售订单的批次不被扫到 | `HandoverReportsTest#onlyBatchesThatReportOnServingAreScanned` |

## §6 与原稿不同的地方

- 原稿只报最后一次交接。现有的算法只算那一次的菜，之前漏报的别的菜补不上，改成报所有交接过的菜。
- 原稿写报之前再查一次最后的交接号。零售的版本号已经挡得住过期请求，不做。
- 原稿把没处理完的退款算作挡住回报的原因，实际只有占着售后号的才挡。
