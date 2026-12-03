# TDD-美业本机联调后端修复：班表、签到、服务提交

状态：已实现（§2.1）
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

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 结果 |
|---|---|---|
| AC1 | `RsvResourceCreateStoreTest#scheduleEditIgnoresEndedBookingsButStillSeesFutureOnesAndActualUse` | 通过（H2，4/4） |
| AC2、AC3 | `ScheduleBookingCoverageTest#onlyBookingsLeftOutsideTheNewWindowsAreReported` | 通过 |

## §6 对账二 · 设计 → 实现

见各提交 `git show --stat`；文件与 §2 各表一致。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-03 | §2.1 实现 |
