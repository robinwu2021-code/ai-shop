# TDD · 餐饮营业日历查询与改设定

> 状态：已实现（未部署） · 2026-12-25 · 主清单 2.27 的营业日历部分（X58）

档位：2（新增三个接口、删一个旧接口；不动库表、权限、配置）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 公休与特殊日期页看得到平常营业时间和今天起设过的日子 | §2.1 |
| AC2 | 能加、能改一天：公休，或改短营业时间 | §2.2 |
| AC3 | 能把一天改回「照平常营业」，之后还能再加同一天 | §2.3 |
| AC4 | 网址不带编号，参数放请求体；门店取自登录身份，看不到、改不到别的店 | §2 |
| AC5 | 旧网址没人用就删掉 | §2.4 |

## §1 现状

- 只有保存，没有查询：`PUT /biz/x/food/stores/{storeNo}/calendar/{localDate}`。
- 保存之后没有办法拿掉。表 `fnb_service_calendar` 上「门店加日期」唯一，每天一行。
- 设过的日子早就在生效：顾客菜单和营业时间判断会读这张表，只会比平常营业时间短，不会延长。
- 画面照 Pocket 原型 `fscal`、`calday`（`afc1b539`）。

## §2 方案

三个接口都是 POST，都要「门店管理」权限（`biz:store`），餐饮店长有。没上架目录的店也能先设。
保存与拿掉的请求体只认列出的字段，多带（包括 `storeNo`）回 10400。
门店还没有餐饮营业设定时回 10404。

### 2.1 查询 `POST /biz/x/food/calendar/list`

请求体传 `{}`。返回：

| 字段 | 类型 | 说明 |
|---|---|---|
| `openHours` | 文字，可空 | 门店平常的营业时间，如 `11:00-21:00`；没填、或店还没上架目录时为空 |
| `today` | 日期 | 门店现在的营业日，按门店时区与切日算 |
| `days[]` | 数组 | 今天起设过的日子，按日期排；没有就是空数组 |
| `days[].localDate` | 日期 | 哪一天，如 `2026-12-31` |
| `days[].mode` | 文字 | `CLOSED` 公休，`OPEN` 改营业时间 |
| `days[].intervals` | 文字数组 | 营业时段，如 `["11:00-15:00"]`；公休是空数组 |
| `days[].version` | 整数 | 改或拿掉这一天时要带回来 |

### 2.2 加或改一天 `POST /biz/x/food/calendar/update`

请求头带 `Idempotency-Key`。请求体：`localDate`、`mode`、`intervals`、`version`。
新加的日子 `version` 传 0，改的传查到的版本。公休时 `intervals` 传空数组，改营业时间时至少一段。
时段超出平常营业时间不报错，但超出的部分不会营业，所以画面要自己先挡。

### 2.3 照平常营业 `POST /biz/x/food/calendar/delete`

请求头带 `Idempotency-Key`。请求体：`localDate`、`version`。

后端把那一行整行删掉。不用逻辑删除：那天的位置仍被占着，之后就加不回来。谁在什么时候拿掉的，
记在操作记录里（`REMOVE_CALENDAR`），照样发营业日历变更事件。拿掉后再加，`version` 从 0 开始。

### 2.4 旧网址

三端、脚本和 Pocket 各分支都没有调用，直接删，网关里指向它的两条固定网址
（`store/calendar/update`、`calendar/update`）一起拿掉。`calendar/update` 现在是正式接口。

### 2.5 错误码

| 码 | 什么时候 |
|---|---|
| 10400 | 日期或时段格式不对、公休却带时段、缺防重键、带了不认识的字段 |
| 10403 / 70006 | 不是自己的店 / 没有门店管理权限 |
| 10404 | 门店没有餐饮营业设定，或要拿掉的那天没设过 |
| 10409 | 别人先改过，重新查一次再改 |

## §3 不在本件

关帐后补记另写一份。已经订位的客人不会自动收到通知，画面上已有说明。

## §4 需求 → 测试

| AC | 测试 |
|---|---|
| AC1 | `ServiceCalendarServiceTest#listsUpcomingDaysOnlyForThisStore`、`FoodServiceCalendarApiTest#listsUsualHoursTodayAndUpcomingDays`、`#aStoreOutsideTheDirectoryStillLists` |
| AC2 | `ServiceCalendarServiceTest#savesReplaysAndUpdatesOneCalendarWithRealAuditAndEvents`、`FoodServiceCalendarApiTest#savesAndRemovesWithOriginalIdentityAndResponseEnvelope` |
| AC3 | `ServiceCalendarServiceTest#removesADayReplaysAndLetsItBeAddedAgain` |
| AC4 | `FoodServiceCalendarApiTest#deniesForeignStoreHeaderAndInsufficientPermission`、`#rejectsBadDateMissingKeyAndUnknownFields` |
| AC5 | `FoodServiceCalendarApiTest#theNumberedUrlIsGone` |
| 独立部署 | `RemoteStoreOperationServiceTest`、`InternalPolicyApiTest#calendarListsAndRemovesOverInternalPaths` |
