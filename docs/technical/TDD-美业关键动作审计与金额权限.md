# TDD-美业关键动作审计与金额权限

状态：已实现，未部署
档位：1（返回里的金额改成可空，动作写进平台审计；不加端点、不动库表）
关联：[美业-任务清单](美业-任务清单.md) 2.34、2.26 · [美业-功能清单](美业-功能清单.md) T02、C02 · [美业-节点清单与流程](美业-节点清单与流程.md)
创建：2026-12-23 · 最后更新：2026-12-23

店里谁换了技师、谁提前结束、谁撤了单、谁批了退款，事后要查得到。没有「看订单」权限的人看不到金额。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 换技师、提前结束、延长、加项、撤单撤项、改商品、关单，每做成一次记一条，带原因和操作人 | `BeautyAudit`；`ServiceTaskWorkflowServiceImpl`、`WorkOrderItemServiceImpl` |
| AC2 | 店员替顾客建约、改约、取消、记爽约，记下替的是哪位顾客；顾客自己操作的不记 | `AppointmentPreparation#prepareLocked` |
| AC3 | 散客认成会员，记下散客号与会员 | `GuestRegistrationServiceImpl#finishTransaction` |
| AC4 | 售后的申请、批准、不批、再退、已补做、不再处理各记一条，带金额 | `ServiceAftersaleServiceImpl#apply`、`#begin`、`#save` |
| AC5 | 同一个请求重发不多记；事务回滚不记；审计写不进去不影响业务 | 都在事务里、过了重放判断之后调；`AuditLogPort` 提交后才写 |
| AC6 | 只有预约权限的人看预约详情，看得到付没付，看不到金额 | `AppointmentServiceImpl#getAppointment` |
| AC7 | 售后列表与详情：能看订单的、能处理售后的、自己提的看得到金额，其他人看不到 | `ServiceAftersaleServiceImpl#view` |
| AC8 | 门店接口都核对当前门店，拿别的店的单号查不到 | 已满足，加约束测试 `BeautyStoreScopeTest` |

**孤立项**：无。

## §1 现状与影响面

- 平台有审计口子 `AuditLogPort`：提交后写、回滚不写、写失败只记日志。运营端的审计列表直接读它，写进去就能看。美业一处都没用。
- 美业自己的行上只有一部分事实：预约每一版带操作人，参与段带换人原因，售后审批单带批准人。撤单、延长、关单事后看不出是谁做的。
- 跨店：逐个看过 `api.biz` 下的接口，都先核当前门店，查询都带主体与门店，没有发现只看主体的。技能是跟人走的，一人一份，改之前先核他在本店任职。
- 金额：收退款待办、账单、送审、单据追踪已要「看订单」；服务历史没有这个权限就不给金额。漏了两处：预约详情的应付与已收，售后列表与详情的三个金额和退款明细。前台接待这个角色只有预约权限，现在都看得到。
- 价目表上的价格是公开的，不算金额权限。
- 不受影响：顾客自己看自己的预约（金额照给）、餐饮、零售。

## §2 方案

### 定下来的规则

1. **写进平台审计，美业不建表。** 美业只有一个写入类，动作码集中在一个枚举。
2. **审计对象**是服务单号；还没有服务单的是预约号。散客认领用散客号。同一次到店的动作按一个号就能翻出来；快照里两个号都带。
3. **说明**给人看，写做了什么和原因；**快照**是 JSON，放主体、门店、服务单、预约、任务、金额、顾客等编号，不放姓名、电话。
4. **记成高危的**：退款批准、再退、不再处理、撤单撤项、散客认领。运营端可以按高危筛。
5. **不记的**：开工、暂停、完成步骤、完工、到店核销，这些行上已有操作人和时刻；营业规则、服务规则和排班，每一版都带发布人；顾客自己的操作；恢复任务推进的结果。
6. **独立部署的美业没有这个口子**，不记，也不报错。现在是嵌入部署，有。
7. **金额按现成的权限判**：`biz:order:view` 能看；处理售后的（`biz:aftersale`）要批金额，也能看；自己提的售后看得到自己填的。都不满足时金额字段为空，不是 0，进度照给。申请前看的「还能退多少」不变，能申请的人要填金额。

不新增权限码。不做「把某人看金额的权限按额度分级」，没有这个需求。

### 动作码

| 码 | 什么时候 | 高危 |
|---|---|---|
| `BEAUTY_APPOINTMENT_CREATE`、`_CHANGE`、`_CANCEL`、`_NO_SHOW` | 店员代客建约、改约（含到店后改）、取消、记爽约 | |
| `BEAUTY_GUEST_CLAIM` | 散客认成会员 | 是 |
| `BEAUTY_TASK_ASSIGN`、`_STOP`、`_EXTEND` | 换技师、提前结束、延长 | |
| `BEAUTY_WORK_ORDER_ADD_ITEM`、`_GOODS`、`_CLOSE` | 加项、改商品件数、关单 | |
| `BEAUTY_WORK_ORDER_CANCEL` | 撤单、撤项 | 是 |
| `BEAUTY_AFTERSALE_APPLY`、`_REJECT`、`_REDO_DONE` | 申请、不批准、已补做 | |
| `BEAUTY_AFTERSALE_APPROVE`、`_RETRY`、`_CLOSE` | 批准、再退一次、不再处理 | 是 |

自己有权限、提了就生效的售后，记申请和批准两条，都是同一个人。

### 契约变更

- `GET /biz/x/beauty/appointment` 的 `payment.dueMinor`、`paidMinor`：没有 `biz:order:view` 时为空。类型不变（本来就可空）。
- `/biz/x/beauty/service-aftersale/*` 返回的 `appliedMinor`、`refundMinor`、`refundedMinor`：改成可空，看不了金额时为空，`refundLegs` 为空列表。
- 端点、库表、权限码、词条、配置：无。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `beauty-core/.../service/impl/BeautyAudit.java` | 动作枚举与写入。挂在 `AppointmentPersistence` 上：它就是这些服务共用的事务入口，不用每个服务多一个构造参数 |
| 修改 | `AppointmentPersistence`、`BeautyAppointmentConfiguration` | 带上 `BeautyAudit` |
| 修改 | `AppointmentPreparation`、`GuestRegistrationServiceImpl`、`ServiceTaskWorkflowServiceImpl`、`WorkOrderItemServiceImpl`、`ServiceAftersaleServiceImpl` | 事务里各记一条 |
| 修改 | `AppointmentPaymentVO`、`AppointmentServiceImpl` | 去掉金额 |
| 修改 | `ServiceAftersaleVO`、`ServiceAftersaleServiceImpl` | 金额可空 |
| 修改 | Pocket `ServiceAftersales`、`ServiceAftersaleScreens` | 金额为空时不显示那几行 |

售后由每个动作在写进度时带上自己的动作码；零售问回来的结果不带，因此不记。

## §5 测试

◌ 表示写了没跑。

| AC | 测试 |
|---|---|
| AC1 | `BeautyAuditTest`；◌ `ServiceTaskHandoverIT`（换技师）、`ServiceTaskStopIT`（提前结束、关单）、`WorkOrderItemIT`（加项、撤单）、`ServiceTaskExtensionIT`（延长）、`WorkOrderGoodsIT`（改件数） |
| AC2 | ◌ `WorkOrderItemIT#onlyStaffActionsOnAppointmentsAreAudited`（取消）；建约、改约、爽约走同一段，没有单独断言 |
| AC3 | 没有单独断言 |
| AC4 | ◌ `ServiceAftersaleIT#everyDecisionIsAuditedOnce` |
| AC5 | ◌ `ServiceAftersaleIT#everyDecisionIsAuditedOnce`、`WorkOrderItemIT`（同键重放只有一条）；回滚不写由平台的口子保证 |
| AC6 | `ServiceAftersaleRulesTest#appointmentPaymentKeepsOnlyTheState`；接到权限上那一步没有单独断言 |
| AC7 | `ServiceAftersaleRulesTest#amountsAreShownToThoseWhoMaySeeThemAndToTheApplicant`；◌ `ServiceAftersaleIT#amountsAreHiddenFromThoseWhoCannotSeeOrders`；Pocket `ServiceAftersalesTest#readsHiddenAmountsAndClosedReason` |
| AC8 | `BeautyStoreScopeTest`、`BeautyNoIdPathTest` |

结果（2026-12-23，本机）：美业五个模块编译通过，新增和改到的单元、装配、架构测试全过；Pocket `feature:beauty` 改到的四个测试类全过。带 ◌ 的一条都没跑，没连真后端，没在真机上看过界面。

## §6 对账二 · 设计 → 实现

与设计一致。售后「提了就生效」的退款，批准那一条的金额是同意退的数。

## §7 确认与完成

没有要用户拍板的，理由写在 §2。

## §9 遗留

- 店里查操作纪录的接口已有（[TDD-店内操作记录查询](TDD-店内操作记录查询.md)）；Pocket 还没有页面。
- 审计列表显示动作码，不显示中文动作名；说明里有中文。
- 散客认领的审计、预约详情按权限去金额，没有断言，完整测试时补。

## §10 上线

跟下一个后端包一起，不用执行库脚本。Pocket 先发后发都行：旧 Pocket 把空金额显示成 0。
