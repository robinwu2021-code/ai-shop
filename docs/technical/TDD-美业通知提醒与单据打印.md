# TDD-美业通知提醒与单据打印

状态：已实现（未部署）
关联：[美业-任务清单](美业-任务清单.md) 2.29–2.32；[美业-功能清单](美业-功能清单.md) R01–R03、S01–S03；[通知节点清单](reference/通知节点清单.md)；[TDD-美业全店排程与超时](TDD-美业全店排程与超时.md)；[TDD-美业换人接手与提前结束](TDD-美业换人接手与提前结束.md)；[TDD-美业收退款异常待办](TDD-美业收退款异常待办.md)
代码基线：ai-shop `52339e57b`，Pocket main `36a71122`
创建：2026-12-23 · 最后更新：2026-12-23

做之前，美业的预约、换人、超时、收退款都不发消息：顾客约好了收不到确认，接手的技师不知道多了一单，收款异常只有打开首页才看得到。服务单也只有一个「補印」按钮，点了没有东西出来。本文让美业把这些内容交给平台已有的通知和打印，自己不建渠道、不建打印任务、不加表。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 预约约好、改约、取消，顾客收到一条，写明门店和时间 | `AppointmentCoordinator#apply` → `BeautyNotices#appointmentChanged` |
| AC2 | 顾客自己约、改、取消，店里的人收到一条 | 同上，场景 `SERVICE_SCHEDULE_NOTICE` |
| AC3 | 开始前一天提醒顾客一次；取消了的不提醒，改约后按新时间提醒，刚约好的不提醒 | 定时任务 `beauty-appointment-reminder` |
| AC4 | 技师被排到、改时间、不用做了、顾客到店开单，本人都收到 | `appointmentChanged`、`tasksOpened` |
| AC5 | 换技师后，接手的人收到一条；「我的服務任務」看得到是谁转来的 | `BeautyNotices#handedOver`；`my-tasks` 加字段；Pocket |
| AC6 | 做超时，技师收到一条；压到下一位，店里收到一条 | 定时任务 `beauty-service-overdue` |
| AC7 | 「我的服務任務」标出「已超時」 | `my-tasks` 加 `expectedEndAt`、`overrun`；Pocket |
| AC8 | 登记请假、停约时，有预约受影响就通知店里 | `ScheduleExceptionServiceImpl#create` |
| AC9 | 付清、退款，顾客收到一条，写明金额 | `BeautyStoreOrderEventConsumer` |
| AC10 | 收了款没用上、退了款没收尾，通知店长；处理掉的不再发 | 定时任务 `beauty-trade-exception-notice` |
| AC11 | 同一件事对同一个人只发一次，任务重跑、消息重投都一样 | 稳定通知号；通知域现成的去重 |
| AC12 | 发不出去不影响预约、换人、收退款 | `BeautyNotices` 一处兜住；提交后才发 |
| AC13 | 服务单、任务单、消费凭条能打，58 和 80 毫米都有模板 | `BeautyPrintSourceFactsPortImpl`；打印目录三个场景 |
| AC14 | 同一张单据再打走补打，留原因和操作人；内容变了是新的一张 | 打印中心现成的补打；事实号带内容摘要 |
| AC15 | Pocket B03「補印服務單」真的送去门店打印机，失败说清原因 | Pocket `ServiceDocuments` |
| AC16 | 旧版 Pocket 不出错 | 只加字段，不改现有的 |

**没落点的**：顾客看通知、订阅提醒的页面等 H5（1.21）；微信订阅消息没有对应模板，不发；护理回访是 R04。

## §1 现状与影响面

- **通知域已有的**：站内信、App 推送、场景×通道总闸、门店分闸、按「事件号＋收件人」去重，都在 `NotificationConsumer` 一处。它按场景写死文案，行业没有入口可用。
- **店员受众**：`MerchantStaffPort#staffUserNos` 按角色给登录号，范围是整个商家。技师是「人员」，与登录账号的关联在 `mch_personnel.mch_account_no`，现在没有「人员号 → 登录号」的反查。
- **预约变更只有一个落地口**：新约、改约、到店改派、取消、爽约都经 `AppointmentCoordinator#apply`。例外是整单退款后的取消，在 `StoreSaleCheckout#cancelAppointment`。
- **打印中心已有的**：手动打印、补打、投递重试、回执，收银端接口 `/biz/print/ticket/list|print|reprint`。目录里有 `SERVICE_START`、`SERVICE_COMPLETE` 两个美业场景，但没有任何来源提供数据，从没打过；没有工单级的服务单。
- **`my-tasks`** 只给状态和步骤，不给预计结束，也看不出是不是别人转来的。

影响面：通知域多五个场景和一个分支，原有场景不变；打印目录改两个没用过的场景、加一个；美业在各触发点加一行调用。餐饮和零售不受影响。

## §2 方案

### 选择

- **加一个通用事件 `BusinessNotice`，不在通知域里写美业文案。** 行业给出场景、收件人、标题、正文，通知域只管送。以后别的行业也用它。备选是每件事一个事件加一个分支，通知域就得懂美业业务。
- **收件人给「人员号」，由商家域换成登录号。** 美业不碰账号关系。
- **提醒发没发过不另存。** 通知号由「预约号＋开始时间」这类业务事实推出，重复发由通知域去重挡住。改约后开始时间变了，自然是新的一条。
- **单据不存，用时现算。** 事实号带内容摘要：内容没变就是同一张，走补打；换了技师、撤了项目就是新的一张。已经打过的那份由打印中心冻结保存，补打用的是它。备选是像餐饮一样建一张打印事实表，这里不需要：没有必须逐次留底的厨房动作。
- **不做自动打印。** 三种单据都由店员按。自动打印要先定在哪台机、哪一步出，等门店真的装了再加。

### 通知一览

| 场景 | 给谁 | 什么时候 | 通知号由什么推出 |
|---|---|---|---|
| `SERVICE_APPOINTMENT_NOTICE` | 顾客 | 约好、改约、取消 | 预约号＋修订号 |
| 同上 | 顾客 | 还没到店就整单退款，预约随之取消 | 预约号 |
| 同上 | 顾客 | 开始前 24 小时 | 预约号＋开始时间 |
| `SERVICE_PAYMENT_NOTICE` | 顾客 | 付清 | 门店订单号 |
| 同上 | 顾客 | 退款落账，每个退款单一次 | 退款单号 |
| `SERVICE_TASK_NOTICE` | 技师本人 | 排到、改时间、不用做了 | 预约号＋修订号＋哪一种 |
| 同上 | 技师本人 | 顾客到店开单、到店后加项目 | 工单号＋任务号 |
| 同上 | 技师本人 | 没开工的项目因退款或撤单作废 | 工单号＋任务号 |
| 同上 | 接手的、被换下的技师 | 换技师提交 | 任务号＋任务版本 |
| 同上 | 技师本人 | 过了预计结束还没做完 | 预约项目号＋预计结束 |
| `SERVICE_SCHEDULE_NOTICE` | 店主、店长、店员 | 顾客自己约、改、取消 | 预约号＋修订号 |
| 同上 | 店主、店长、店员 | 超时压到下一位，下一位的占用开始了 | 被压的预约号＋它的开始时间 |
| 同上 | 店主、店长、店员 | 请假、停约影响到预约 | 请假规则号 |
| `SERVICE_TRADE_EXCEPTION` | 店主、店长 | 收了款没用上、退了款没收尾，最近一次核对已过 1 分钟 | 类别＋送审号 |

规则：

1. 散客没有登录号，不发。现场客人（预约来源 `WALK_IN`，现场开单时写上）人就在店里，不发预约确认、取消；到店提醒与「整单退款、预约取消」只对还没到店的发，现场开单一开就是已到店，正常走不到。派工、超时、收退款通知照发，那是给技师、前台的，或是收款凭据。爽约不通知顾客。
2. 顾客的预约通知一律发，不管是店里操作还是本人操作。店里的那条只在顾客自己操作时发，自己人改的不用再告诉自己。
3. 顾客通知的正文由通知域在前面加上店名。
4. 店员收款已有收款播报，这里不重复。
5. 站内信带业务类型和单号（`APPOINTMENT`、`WORK_ORDER`、`STORE_ORDER`、`SCHEDULE_EXCEPTION`），Pocket 以后做消息中心可以直接跳。现在没有落地页，`link` 为空。
6. 技师自己把活转出去的，不再告诉他「你的服務已換人」；店里换的才告诉。

### 契约变更

**事件** `BusinessNotice`（`shop-base`，`spi.notify`）：`eventType` 就是场景码；字段 `entityNo`、`storeNo`、`customerUserNo`、`personnelNos`、`staffRoles`、`title`、`body`、`bizType`、`bizNo`。只提交后投递，不进发件箱。

**端口** `MerchantStaffPort#personnelUserNos(entityNo, personnelNos)`：人员号换登录号。没关联账号、账号停用的不返回。

**接口** `GET /biz/x/beauty/work-order/my-tasks`，每行加字段，都可为空：

| 字段 | 说明 |
|---|---|
| `expectedEndAt` | 预计几点做完；只有服务中、暂停的有 |
| `overrun` | 过了预计结束还没做完；其余为 `false` |
| `handover` | 别人转给我的：`fromName` 谁转的（已离职或没有名字的为空），`reason` 原因，`at` 什么时候。不是转来的为空 |

转来的信息记在任务已有的执行快照 `execution_snapshot` 里，不加列。旧数据没有这一段，读出来为空。

**打印** 接口不变。`sourceNo` 传工单号，`scene` 取：

| 场景 | 单据 | 什么时候有 | 内容 |
|---|---|---|---|
| `SERVICE_ORDER`（新） | 服務單 | 工单有没作废的项目 | 工单号、顾客、预约时间、技师、每项服务、注意事项 |
| `SERVICE_START` | 任務單，一项一张 | 同上 | 工单号、任务号、顾客、技师、计划时间、注意事项 |
| `SERVICE_COMPLETE` | 消費憑條 | 工单服务完成或已关单 | 工单号、完成时间、顾客、实际技师、做了哪些、几份；写明不是付款凭证 |

来源类型依次是 `SERVICE_WORK_ORDER`（新）、`SERVICE_TASK`、`SERVICE_COMPLETION`，触发码是 `MANUAL_SERVICE_ORDER`、`MANUAL_SERVICE_TASK`、`MANUAL_SERVICE_COMPLETE`，都不能自动触发。单据号 32 个字符：类别 3 位（`BTO`、`BTT`、`BTC`）＋工单行号的 36 进制＋内容摘要，凭它就能找回工单，不用另存。姓名查不到的印「技師」，没有顾客资料的印「散客」。

门店要先在打印设置里启用这几个场景、配好打印机，否则回 `print.sceneDisabled`。

金额和付款方式在零售的收银小票上，消费凭条不印，免得两张纸对不上。

**任务**，都经 `POST /internal/job/{任务名}/run`：

| 任务名 | 间隔 | 扫什么 |
|---|---|---|
| `beauty-appointment-reminder` | 10 分钟 | 22–24 小时后开始、已确认的预约。窗口留 2 小时给停机补跑；这次的时间在 2 小时内才定的不提醒，确认通知刚发过 |
| `beauty-service-overdue` | 1 分钟 | 过去 12 小时内到点、还没做完的。过点 10 分钟内提醒技师；被压到的预约在自己的占用开始后 30 分钟内提醒前台 |
| `beauty-trade-exception-notice` | 10 分钟 | 与首页待办同一组查询，最近一次核对已过 1 分钟的 |

每个任务一次最多处理 500 条，多出的下一轮再处理。三个任务都要 `shop.job.enabled=true`，换包后要在任务系统里登记并启用。

**库**：美业库不加表、不加列。平台库一个种子脚本 `V783__service_notice_scenes.sql`，往 `notify_scene_channel` 写五个场景的站内信和推送。不执行它，站内信照发，推送不发。

**权限码、词条、配置**：不新增。通知正文是繁体中文，由美业写死。

### 并发、失败与重试

- 通知在业务事务提交后发。业务回滚就没有这条。
- 拼通知出错只记日志，不让预约或换人失败。
- 进程在提交后、发送前崩溃会丢这一条。提醒、超时、异常三类由任务补上；其余丢了看页面。
- 独立部署的美业服务没有平台的事件总线，不发通知，业务照常。现在都是与主站同进程部署。
- 打印中心在自己的事务里取内容，而人员姓名要求在事务外读，所以来源端口先挂起打印事务再读。
- 单据在「列出」与「打印」之间变了，这次打印报找不到，重新列出再打。

### 模块设计

| 动作 | 文件 | 说明 |
|---|---|---|
| 新增 | `shop-base` `spi/notify/BusinessNotice` | 事件与五个场景码 |
| 改 | `shop-base` `spi/user/MerchantStaffPort`；`shop-merchant` `MerchantStaffPortImpl` | `personnelUserNos` |
| 改 | `shop-core` `NotifyScene`、`NotificationConsumer` | 五个场景各一个分支，都走 `businessNotice`；店员投递循环抽成一处共用 |
| 新增 | `shop-app` `V783__service_notice_scenes.sql`；两份测试库结构同步种子 | |
| 改 | `ops-web/app/messages/copy.ts` | 五个场景的中英文名称 |
| 新增 | `beauty-core` `service/impl/BeautyNotices` | 美业所有通知的文案、收件人、通知号，只在这里 |
| 新增 | `beauty-core` `service/impl/BeautyNoticeScan`、`job/BeautyNoticeJob`、`config/BeautyNoticeJobConfiguration` | 三个任务的扫描与外壳 |
| 改 | `AppointmentCoordinator`、`WorkOrderCoordinator`、`WorkOrderItemServiceImpl`、`ServiceTaskWorkflowServiceImpl`、`TaskReassignment`、`ScheduleExceptionServiceImpl`、`BeautyStoreOrderEventConsumer`、`StoreSaleCheckout` | 触发点各加一次调用。`StoreSaleCheckout` 只动 `settleVoided`、`cancelAppointment` 两处，加一个 setter |
| 改 | `TradeExceptionServiceImpl`、`BeautyMappers`、`BookingMappers` | 全店扫描的查询 |
| 改 | `ServiceTaskWorkflowService.MyTask`、`WorkOrderCoordinator.TaskExecutionSnapshot` | 加字段 |
| 新增 | `beauty-core` `port/BeautyPrintSourceFactsPortImpl`、`config/BeautyPrintAutoConfiguration` | 三种单据；`shop.print.enabled=true` 才装配 |
| 改 | `print-core` 目录、模板、样例三份 JSON 及 `docs/technical/design/schema` 副本 | 加 `SERVICE_ORDER`；两个旧场景改繁体、去掉自动触发 |
| 改 | [TDD-美业与零售隔离](TDD-美业与零售隔离.md) §1.1、`BeautyArchitectureTest` | 白名单加 `GoodsCatalogQueryPort`，只读服务名称 |

Pocket：

| 动作 | 文件 | 说明 |
|---|---|---|
| 改 | `feature:beauty` `ServiceTasks.kt` | 读新字段，旧后端没有这些字段也能读 |
| 改 | `feature:staff` `WorkInbox.kt`；`app` `BeautyGlue.kt` | 「我的服務任務」显示「已超時」和「某某轉給你」 |
| 新增 | `feature:beauty` `ServiceDocuments.kt` | 用现成的 `PrintTicketApi`：没打过就打，打过走补打；结果不明时用同一个幂等键再送 |
| 改 | `feature:beauty` `ServiceOrderScreens.kt`、`Beauty.kt`、`BeautyData.kt` | B03「補印服務單」接上；失败说明原因 |

### 不做

- 微信订阅消息、短信：没有报备的模板。
- Pocket 消息中心：现有产品里没有这个页面。
- 自动打印、单据按门店自定义版式：打印中心已有模板配置，需要时在那边做。
- 技师的预约确认单、耗卡凭证（目录里的 `APPT_CONFIRM`、`CARD_BALANCE`）：任务没要。

### 实施顺序

1. 通知域：事件、端口、分支、种子。
2. 美业通知：`BeautyNotices` 与触发点，再做三个任务。
3. `my-tasks` 加字段。
4. 打印目录与来源端口。
5. Pocket 三项。
6. 生成物、对账。

## §5 对账三 · 验证

按 2026-12-23 的约定，开发中只跑单元测试；连数据库的写好、编译过，**没有跑**，等全部任务做完统一跑。

| AC | 单元测试（已通过） | 集成测试（没跑） |
|---|---|---|
| AC1、AC2 | `BeautyNoticesTest#customerBookingTellsCustomerFrontDeskAndTechnician`、`storeBookingDoesNotTellTheFrontDeskAndGuestsGetNothing`、`noShowDoesNotDisturbTheCustomer` | — |
| AC3 | `BeautyNoticeScanTest#remindsBookingsStartingInTwentyTwoToTwentyFourHoursThatWereSettledEarlier`、`BeautyNoticesTest#reminderNumberIsStableUntilTheStartMoves` | `ServiceTaskExtensionIT#noticeSweepsFindTheOverdueTaskAndTheUpcomingAppointment` |
| AC4 | `BeautyNoticesTest#changeTellsOnlyTechniciansWhoseWorkChanged`、`walkInIsAnnouncedOnlyWhenTheWorkOrderOpens`、`voidedTasksThatHadStartedAreNotAnnounced`；人员换登录号：`BizNotifyFlowTest#personnelResolveToTheirOwnLogins` | — |
| AC5 | `BeautyNoticesTest#handoverTellsTheReceiverAndTheReplacedOneUnlessHeHandedItOver`；Pocket `ServiceTasksTest`、`BeautyStaffTasksTest#alertsWhenOverrunOrHandedOver` | `ServiceTaskHandoverIT#runningTaskIsHandedOverAndFinishedByTheNext` |
| AC6 | `BeautyNoticeScanTest#technicianIsToldWithinTenMinutesAndTheNextCustomerOnceHisTimeComes`、`oneStoreFailingDoesNotStopTheRound` | 同 AC3 |
| AC7 | `MyTaskAssignmentTest#overrunStartsOnlyAfterTheExpectedEnd`；Pocket 同 AC5 | — |
| AC8 | `BeautyNoticesTest#leaveIsAnnouncedOnlyWhenItHitsBookings` | — |
| AC9 | `BeautyStoreOrderEventConsumerTest#customerIsToldAboutPaymentAndEachRefundOnlyForBeautySales`、`BeautyNoticesTest#moneyFollowsTheCurrencyAndGuestsGetNothing` | — |
| AC10 | `BeautyNoticeScanTest#exceptionsJustCheckedAreLeftForTheNextRound` | `TradeExceptionIT#sweepAcrossStoresSkipsRowsJustChecked` |
| AC11 | `BusinessNoticeDeliveryTest#staffNoticeReachesNamedPeopleAndRolesOnceEach`、`BeautyNoticesTest#overdueRepeatsOnlyAfterTheExpectedEndMoves` | — |
| AC12 | `BeautyNoticesTest#failureOrMissingBusNeverReachesTheBusiness` | — |
| AC13 | `BeautyPrintSourceFactsPortImplTest`、`BeautyTicketTemplateTest`（三个场景 × 58／80 毫米） | — |
| AC14 | `BeautyPrintSourceFactsPortImplTest#sameContentIsTheSameTicketAndAChangedTechnicianIsANewOne` | — |
| AC15 | Pocket `ServiceDocumentsTest`、`ReceptionUiTest#reprintGoesToTheStorePrinter` | — |
| AC16 | Pocket `ServiceTasksTest`（没有新字段时照常读） | — |

种子与场景对得上：`SceneChannelSeedTest`、`NotifySceneCoverageTest` 通过。

**没有验证**：没连真实推送、没用真打印机打过、没在真机上走过。

## §6 对账二 · 设计 → 实现

契约与 §2 一致。实现时定下来的几处：

- **通知没有入库再发。** 进程在提交后、发送前崩溃会丢一条，§2 已说明；没有为此建发件表。
- **三个任务都扫全部门店**，没有为它们加索引。现在的量不需要，预约和占用涨到几十万行再看执行计划。
- **任務單、消費憑條只有后端。** Pocket 现有页面只有「補印服務單」一个按钮，另两种能打，但还没有按钮。
- **「補印服務單」第一次按是初打**，之后才是补打，原因固定写「服務單補印」。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-23 | 建档 | 任务 2.29–2.32 |
| 2026-12-23 | 实现；§2 的时间窗口、单据号与文件按实现更新，补 §5、§6 | 代码完成 |
