# TDD-美业业绩归属与售后不再处理

状态：已实现，未部署
档位：1（新增一个端点、行业库加一列、两个返回加字段）
关联：[美业-任务清单](美业-任务清单.md) 2.28、2.42 · [美业-功能清单](美业-功能清单.md) O01、N01 · [TDD-美业售后与按量退](TDD-美业售后与按量退.md) · [TDD-美业关键动作审计与金额权限](TDD-美业关键动作审计与金额权限.md)
创建：2026-12-23 · 最后更新：2026-12-23

两件小事放一份：一项服务算谁做的，按实际做的人算；退款怎么都退不成的售后，能收尾。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 服务单详情说得清这一项谁做的、从几点到几点、是不是顾客指定 | `WorkOrderParticipationVO.designated` |
| AC2 | 一段时间里每人做完几项、其中几项是指定、做了多久；中途换过人的，两个人都算到 | `BeautyMappers#reportPersonnelWork`，`SchedulingReportVO.PersonnelCount` |
| AC3 | 换人后没动手就又交出的不算；暂停的时间不算；一点没做的不算 | 同上，只读参与段 |
| AC4 | 没退成的售后能标成「不再處理」，要写原因，申请人看得到 | `POST …/service-aftersale/close`，`bty_service_aftersale.close_reason` |
| AC5 | 标之前先问零售；其实已经退成或还在退的，不标，把真实进度记下来 | `ServiceAftersaleServiceImpl#close` |
| AC6 | 标了以后同一项还能再申请，额度只扣真正退掉的 | `BtyServiceAftersale#held`、`Sale#left` |
| AC7 | Pocket 能标、能看原因，和「不批准」分得开；业绩页的次数按实际做的算 | Pocket B32、B30、B18 |

**孤立项**：无。

## §1 现状与影响面

- 参与段（`ind_assignment`）已经记了每人从几点做到几点、是不是顾客指定；暂停、换人都会另起一段。缺的只是给出来：详情没带指定标记，报表的「每人做了几项」读的是预约安排，换过人的只算给后一位。
- 这个报表字段只有 Pocket B18 在用。
- 没退成的售后停在 `REFUND_FAILED`，一直算「待處理」。例如储值付的单不能只退一部分，怎么重试都不行。
- `CLOSED` 已经是「不再处理」的意思，现在只有不批准会到这里。它不占额度、不挡新申请。
- **顺带发现的缺口**：开了工一点没做的先按份退；零售是先记份数再退钱，没退成份数也不退回。于是同一项再申请时，会算出「还能退 0」。以前只能重试，碰不到；能收尾以后就碰得到，这里一起改。
- 不受影响：不批准、补做、恢复任务。

## §2 方案

### 业绩归属

1. **不落库，参与段现算。** 谁做、多久、是否指定都在参与段上，再存一份会对不上。
2. 只给事实：几项、几项指定、多少秒。**两个人合做一项各算多少，是分配规则，留给 O02。**
3. 一段时间按**做完的时刻**算，不按预约时刻：昨天约、今天做完的算今天。只算做完的（`DONE`），提前结束但做了一部分的也是 `DONE`；一点没做的是作废，不算。
4. 同一人在一项里有几段，算一项，时间相加。
5. 权限不变：看报表、看服务单详情都要预约查看。没有金额。退款以后业绩扣不扣，归 O04。

### 售后不再处理

6. 只有「处理售后」的人能标，和重试同一权限；自己提的也能标，它不花钱。
7. 只能从 `REFUND_FAILED` 标。原因必填，最多 200 字。
8. 有零售退款号的先查一次。零售说没退成才标；说退成了记 `REFUNDED`，说还在退记 `REFUNDING`，照实返回，不报错，原因不存。查询本身出错就报错，什么都不改。没有退款号的，是零售当场拒绝、一分没动，直接标。
9. 标了进 `CLOSED`，不能再重试；还要退就重新申请一笔。已经退掉的一部分照留。
10. `CLOSED` 有两种来路，看 `closeReason`：有值是「不再處理」，没有是「不批准」（原因在审批单上）。不加新的进度值，免得旧版 App 认不得。
11. 原因是业务数据，申请人要看，所以存在售后单上；审计里另有一条，那是给运营查的。
12. 同一项以前有退款没退成的，再申请时不看零售那一行剩多少，也不再按份退，一律按金额；仍受「这一项实付减已退」和「整张单还能退」两道限制。

### 契约变更

- 新增 `POST /biz/x/beauty/service-aftersale/close`，体 `{aftersaleNo, expectedRevision, reason}`，返回售后详情；要 `biz:aftersale`；进度或版本对不上回 10409。
- 售后的返回多 `closeReason`，列表和详情都有。
- `GET /biz/x/beauty/work-order` 及返回工单详情的写接口：`participations[]` 多 `designated`。
- `GET /biz/x/beauty/reports/scheduling`：`byPersonnel[]` 改按参与段算，多 `designated`、`seconds`。
- 库表：美业迁移 V7，`bty_service_aftersale` 加可空列 `close_reason varchar(200)`。
- 权限码、词条、配置：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-core/.../db/industry/beauty/V7__service_aftersale_close.sql` | 加列；只写不执行 |
| 新增 | `deploy/ume/beauty-aftersale-close-industry/README.md` | 执行说明 |
| 新增 | `beauty-api/.../CloseServiceAftersaleReq` | 契约 |
| 修改 | `BizServiceAftersaleController`、`ServiceAftersaleService(Impl)`、`BtyServiceAftersale`、`ServiceAftersaleVO`、`BeautyMappers` | 规则 6–12 |
| 修改 | `WorkOrderParticipationVO`、`WorkOrderQuery` | 带指定标记 |
| 修改 | `SchedulingReportVO`、`SchedulingReportServiceImpl`、`BeautyMappers` | 换掉读安排快照的那条 SQL |
| 修改 | `BeautySchemaCheck` | 最新版本改 7 |
| 修改 | Pocket `ServiceAftersales`、`ServiceAftersaleScreens`、`RemoteBeauty`、`ManageScreens`、`BeautyModels` | B30、B32、B18 |

## §5 测试

◌ 表示写了没跑。

| AC | 测试 |
|---|---|
| AC1 | ◌ `ServiceTaskHandoverIT#runningTaskIsHandedOverAndFinishedByTheNext`（换人后两段，指定只算前一位） |
| AC2 | ◌ `SchedulingReportIT#personnelWorkFollowsWhoActuallyServed`；Pocket `RemoteBeautyTest#schedulingReportDistinguishesMissingMoneyFromReportedZero` |
| AC3 | ◌ 同上：没做完的不算，时长只加参与段；暂停另起一段由 `ServiceTaskStopIT` 覆盖 |
| AC4 | `BeautyNoIdPathTest#service_aftersales_go_through_flat_bodies`（原因必填）；◌ `ServiceAftersaleIT#failedRefundIsClosedAndTheServiceCanBeAppliedAgain`、`#onlyHandlersCloseAndOnlyFailedRefunds` |
| AC5 | ◌ `ServiceAftersaleIT#refundThatMovedOnIsNotClosed`（已退成的；还在退的没有单独断言） |
| AC6 | `ServiceAftersaleRulesTest`（额度三条）；◌ `ServiceAftersaleIT#failedRefundIsClosedAndTheServiceCanBeAppliedAgain` |
| AC7 | Pocket `ServiceAftersalesTest#closesAFailedRefundWithAReason`、`#readsHiddenAmountsAndClosedReason`、`#writesWhatTheContractSays` |

结果（2026-12-23，本机）：美业五个模块编译通过，新增和改到的单元、装配、架构测试全过；Pocket `feature:beauty` 改到的四个测试类全过。`BeautySchemaMigrationIT`（V7 与设计表逐列比对）和带 ◌ 的一条都没跑；V7 没有执行；没在真机上看过界面。

## §6 对账二 · 设计 → 实现

| 处 | 设计 | 实现 |
|---|---|---|
| 查零售 | 只写了「不再处理」要先查 | 和「再退一次」共用同一段：先问零售，有变化就照实记录 |

## §7 确认与完成

没有要用户拍板的，理由写在 §2。

## §9 遗留

- 技师看自己做了多少没有做；B18 要预约查看权限。
- 标了不再处理之后，零售那笔又退成了，美业这边不会再更新已退金额；整张单还能退多少由零售把关，不会多退。
- 分配比例、提成、退款扣回：O02 到 O05。

## §10 上线

1. 先在 .61 执行 [V7](../../deploy/ume/beauty-aftersale-close-industry/README.md)（排在 V5、V6 之后），新包启动时会核对这一列。
2. 再换后端包，最后发 Pocket。先发 Pocket 的话，只有「不再處理」会报错。
