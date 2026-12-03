# TDD-美业本机联调后端修复：班表、签到、服务提交

状态：已实现
关联需求：[联调发现](../../deploy/local/beauty-pocket-68/README.md)「后端 / Pocket 发现」2、4、6；
[预约工作台设计](design/美业系统-预约工作台与日历API设计.md) §排班/封锁；[美业后端 TDD](TDD-美业系统-后端开发计划.md) §2.14、Task55
创建：2026-12-03 · 最后更新：2026-12-03

档位：1（新增错误码与 i18n 词条、读 DTO 加字段；无表、无端点、无权限码）

## §0 对账一 · 需求 → 设计

| AC | 需求原文（一句话） | 落点 |
|---|---|---|
| AC1 | 已结束的预约（未释放的爽约、未结账的到店）不拦改班 | `RsvResourceCreateStore#requireNoScheduleWork`、`#futureBookingUnits`（只取 `end_at > now`） |
| AC2 | 改班不移动已有预约；未来预约仍在新班表内就允许保存 | `ScheduleServiceImpl#requireBookingsInside` + `ScheduleBookingCoverage#outside` |
| AC3 | 未来预约落到班外时给出具体原因与笔数，不再报「资料已被别人改过」 | 新错误码 `SCHEDULE_BOOKINGS_OUTSIDE(80024)` |

**孤立项**：无。

## §1 现状与影响面

- 改班走 `ScheduleServiceImpl.saveReservationRule`（`shop.booking.rsv-create.enabled=true` 时）。原来调 `RsvResourceCreateStore.requireNoWork(row,false)`：
  资源上**任一**未释放 booking unit、任一 held/confirmed 计数非零的时段桶都抛 `CONFLICT(10409)`，不看时间。联调技师有 11-30～12-01 遗留 36 个 CONFIRMED 单元，班表永远存不下去。
- 设计依据：预约工作台设计「班表外不开放预约，已有安排仍显示并标冲突……不静默删除原预约」；B 端功能矩阵 15-14「改班后落在班外的预约先列出来」。
  §2.14 的「保守影响守卫」是 P1 过渡，目的是不让已接受的预约在不知情时落到班外；它没有要求已结束的预约永远占着资源（实际占用细化设计亦写「Valid ended history is not work」）。
- 不受影响：`requireNoWork` 本身（资源停用、改容量、人员任职仍用它，未改）；旧 `mch_*` 写路径的 `fence`（未启用 rsv 时）未改。
- `currentWindows` 读平台表走主库是既有欠账（PlatformTableAccessTest 已登记），本次只复用、不新增该模式。

## §2 方案

### 2.1 改班（发现 2）

契约变更：i18n `err.schedule.bookings_outside`（三语，带 `{0}` 笔数）；`ErrorCode.SCHEDULE_BOOKINGS_OUTSIDE(80024)`。

规则（同一资源根锁内，顺序不变）：

1. 仍拦：主体有在途预约命令（SENT/BOUND/PERMITTED）、资源 `open_occupation_no`、未结束的实际服务段或未完成清洁、**未结束**时段桶上 occupied/cleaning 非零 —— 这些是实际在用，回 `CONFLICT`。
2. 取本店该资源 `end_at > now` 的未释放、未核销 booking unit（≤10000，超出拒绝）。已结束的不取，也不再看 held/confirmed 计数。
3. 写规则（停旧、写新、整段校验）后，按 31 天分片取**新**工作窗口，相邻窗口合并；任一单元不在窗口并集内 → 按 hold 去重计数，抛 `SCHEDULE_BOOKINGS_OUTSIDE`，整笔回滚。
4. 全部在班内 → 保存，预约原样保留（不移动、不释放）。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-merchant/.../booking/impl/RsvResourceCreateStore.java` | 新增 `requireNoScheduleWork`、`futureBookingUnits`、`BookedUnit` |
| 新增 | `backend/shop-merchant/.../booking/impl/ScheduleBookingCoverage.java` | 纯函数：哪些预约落在窗口外 |
| 修改 | `backend/shop-merchant/.../booking/impl/ScheduleServiceImpl.java` | `saveReservationRule` 改用上面两步 + `requireBookingsInside` |
| 修改 | `backend/shop-base/.../common/ErrorCode.java`、`shop-app/.../i18n/messages*.properties` | 新码与三语文案 |

Pocket：10409 仍表示并发（`expectedRevision` 过期，重新 `GET /biz/schedules` 取 `resourceRevisions`）；80024 表示有 `{0}` 笔未来预约会落到班外，提示先改约/取消，不要自动重试。

### 2.2 免留联络方式的预约签到（发现 4）

设计依据：Task55 设计「未有公共记录的匿名 BTG 不凭字符串充凭证，明确 IDENTITY_REQUIRED」（[后端 TDD](TDD-美业系统-后端开发计划.md) Task55 第 2 条、
`.superpowers/sdd/beauty-backend/task-55-design.md` §5.1）；临客登记可不留联系方式（[功能清单对齐](美业-功能清单与交易库行业库对齐.md)「无联系方式可以登记」）。
即：**先登记临客再预约**，不是「员工凭预约号免身份签到」。原实现在 DTO 构造时就因 `identityProof` 为空回 10400，前台看不出该换流程。

契约变更：`ErrorCode.BEAUTY_IDENTITY_REQUIRED(80108)` + 三语 `err.beauty.identity_required`；`CheckInReq.identityProof` 由 DTO 必填改为服务端判定（JSON 结构不变）。

规则（`ReceptionCoordinator#checkIn`，在同键重放之后、身份核验之前）：预约 `customer_ref` 为空且 `guest_ref` 为空或是 `BTG` 占位 → `BEAUTY_IDENTITY_REQUIRED`（不论带没带证明）；
其余预约不带 `identityProof` → 仍 `BAD_REQUEST`；带了照旧核验。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend-plugins/shop-industry-beauty/beauty-api/.../dto/CheckInReq.java` | 去掉 `identityProof` 非空校验 |
| 修改 | `backend-plugins/shop-industry-beauty/beauty-core/.../service/impl/ReceptionCoordinator.java` | 匿名预约明确报 80108 |
| 修改 | `ErrorCode.java`、`messages*.properties` | 新码与三语文案 |

Pocket 顺序（无联系方式的散客预约）：

1. `POST /biz/x/beauty/guest-registrations`（`Idempotency-Key`）body `{"consent":true}`（`contact`/`displayName` 可省）→ 存下 `guestNo`、`claimToken`（凭据，不写日志；丢了用同一键重放取回）。
2. `POST /biz/x/beauty/appointments/previews` 带 `guestNo`，不带 `customerRef`。
3. `POST /biz/x/beauty/appointments` body `{previewNo, guestNo, sourceRefs:[]}`。
4. 签到 `POST /biz/x/beauty/arrivals` body `{appointmentNo, expectedRevision, identityProof:{guestNo, claimToken}}`。

已存在的匿名预约收到 80108：取消（`POST /appointment/cancellations`）后登记临客，走 `POST /biz/x/beauty/walk-ins`（`guestNo`）直客接待。Pocket 不应再对匿名预约显示「簽到並開始」。

### 2.3 服务提交的任务版本（发现 6）

现状：`ServiceSubmissionServiceImpl` 比对两种行版本：工单 `bty_work_order.version == expectedRevision`，每个所选任务 `bty_service_task.version == tasks[].expectedRevision`（备料 `expectedTaskRevision` 同理）。
但 `GET /biz/x/beauty/work-order`（及 C 端工单读）只给 `scopeRevision`、`bindingRevision`，两种行版本客户端都拿不到；工单版本有 5 条更新路径会推进，刚开单时恰为 0 才让「传 0」偶尔过得去。
提交响应 `SubmissionTaskVO` 已用 `taskRevision` 命名任务行版本。

决定：读 DTO 追加字段，不改提交语义（`scopeRevision` 是工单范围修订，提交已另有 `expectedScopeRevision` 比它）。

契约变更（JSON 只增不减，端点不变；API 清单只列端点、网关清单按端点，均不受影响）：

- `WorkOrderTaskVO` 末尾追加 `long taskRevision`（= `bty_service_task.version`）；
- `WorkOrderVO` 末尾追加 `long revision`（= `bty_work_order.version`）。只有工单详情读给当前值；开单/直客的冻结结果重放为 0，不能拿来提交。
- 两者都保留旧构造（新字段取 0）给既有调用方与已落库的冻结结果。

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend-plugins/shop-industry-beauty/beauty-api/.../dto/WorkOrderTaskVO.java` | 追加 `taskRevision` |
| 修改 | `backend-plugins/shop-industry-beauty/beauty-api/.../dto/WorkOrderVO.java` | 追加 `revision` |
| 修改 | `backend-plugins/shop-industry-beauty/beauty-core/.../service/impl/WorkOrderQuery.java` | 填 `task.getVersion()`、`root.getVersion()` |
| 修改 | `docs/technical/design/美业系统-Java类与方法清单.md` | 两个 VO 字段行 |

Pocket 字段对应（`POST /biz/x/beauty/work-order/service-submissions`，body 带 `workOrderNo`）：

| 提交字段 | 取自 `GET /biz/x/beauty/work-order?workOrderNo=` |
|---|---|
| `expectedRevision`（工单） | `workOrder.revision`（**新**） |
| `expectedScopeRevision` | `workOrder.scopeRevision` |
| `tasks[].taskNo` | `tasks[].taskNo` |
| `tasks[].expectedRevision` | `tasks[].taskRevision`（**新**，不是 `scopeRevision`） |
| `tasks[].expectedBindingRevision` | `tasks[].bindingRevision` |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1 | `RsvResourceCreateStoreTest#scheduleEditIgnoresEndedBookingsButStillSeesFutureOnesAndActualUse` | 通过（H2，4/4） |
| AC2、AC3 | `ScheduleBookingCoverageTest#onlyBookingsLeftOutsideTheNewWindowsAreReported` | 通过 |
| §2.2 | `ReceptionBusinessIT#anonymousAppointmentNamesTheMissingIdentityInsteadOfBadRequest` | 通过（MySQL 9；同类 23 项中仅既有的 `reassignsCheckedInWithFrozenRules` 时区失败） |
| §2.3 | `WorkOrderScopeIT#scopedReadsRejectDeletedAndForeignParents`（改行版本后回读 `taskRevision`/`revision`） | 通过；全类 30 项中仅既有的 `legacyContextIsReadOnlyUnknownAndReceiptOwnershipIsScoped`（`getMyWorkOrder` NOT_FOUND）失败 |
| §2.3 兼容 | `BeautyBm04IngressTest`（52）、`BeautyReceptionResponsesTest`（3，远程反序列化） | 通过 |

## §6 对账二 · 设计 → 实现

见各提交 `git show --stat`；文件与 §2 各表一致。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-03 | §2.1 实现 |
| 2026-12-03 | §2.2 实现 |
| 2026-12-03 | §2.3 实现 |
