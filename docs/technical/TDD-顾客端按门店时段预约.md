# TDD-顾客端按门店时段预约

状态：已实现（未部署）
档位：1（一个顾客端接口的返回结构、下单对时段号的判断、词条；库表、权限码、配置项都不动）
关联：[TDD-顾客端预约按门店时区](./TDD-顾客端预约按门店时区.md) §8、[TDD-线下支付与预约排期](./TDD-线下支付与预约排期.md)
创建：2026-12-26 · 最后更新：2026-12-26

用户口径：让顾客端真正能按门店开的时段预约；不碰美业自己的预约；不改库表；不部署。

## §0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 门店开了排期：商品详情与确认订单只列还有名额的时段，下单带时段号，占到名额 | `GET /mp/store/appointment-slots`、`appointment-choices.ts`、`order-confirm` |
| AC2 | 门店没开排期：沿用每天几个整点，详情页可以立即购买和加购 | 同上，接口的 `scheduled=false` |
| AC3 | 可选范围是门店时区的今天起 `appointmentWindowDays` 天，全部列出，分天展示 | `loadSchedule`、`biz-appointment-picker` |
| AC4 | 开了排期但近 7 天没有名额：说明原因，不退回整点 | `whyNoOpenSlot` |
| AC5 | 时段被抢完、过期、停约或改动：提示重选并刷新时段，地址、券、备注等不丢 | `loseSlot`；后端 `tryBook`、`requireAppointmentWhenNeeded` |
| AC6 | 时段取不到：说明原因，点一下重试 | `whyNoSchedule` |
| AC7 | 一次结算有多家店、其中有店开了排期：提示分开下单 | `whySlotSeparate` |

孤立项：无。

## §1 现状与影响面

背景三点已复核，属实：

1. `GoodsVO` 没有 `slots`，类型注释也写着「后端从不下发」；`goods/index.vue` 却要求先选到时段才能买，所以接真后端时买不了。
2. `requireAppointmentWhenNeeded`：门店有 `OPEN` 时段而没带 `appointmentSlotNo` 就报 80015；c-app 的入参类型有这个字段，但没有地方赋值。
3. `pickSlot` 有 `.slice(0, 12)`，每天 5 档，约两天半。

复核时另外发现后端两处，都会让 AC5 不成立：

4. `tryBook` 不看时间，已经开始的时段照样能占。
5. 顾客选好时段后，门店把**最后一个**时段停掉：门店变成「没开排期」，下单忽略时段号、按顾客传的时刻放行，等于约到了停约的时段。

- 直接复用：`/mp/stores/{storeNo}/appointment-slots`（游客可访问，只列可约且没满的，此前没有任何端调用）；下单占位与取消释放；错误码 80014、80015。
- 不受影响：商家端排期页与 `/biz` 接口；美业预约；Pocket（不调 `/mp/**`）；库表。

## §2 方案

### 契约变更

- 时段接口（控制器 `GET /mp/stores/{storeNo}/appointment-slots`，顾客端走已有的固定 URL `GET /mp/store/appointment-slots?storeNo&from&to`）返回由 `SlotVO[]` 改为 `{ scheduled, slots }`。
  - 只有列表时，「没开排期」与「都约满了」都是空数组，而两者处理相反。`scheduled` 与下单用同一个判断（`hasOpenSlots`）。
  - 这个接口此前没有调用方，不留旧结构。
- `POST /mp/order`：字段不变。带了 `appointmentSlotNo` 就一定按时段判断，不再因为门店此刻没有开着的时段而忽略；已开始的时段报 80015。
- 类型：删掉后端从不下发的 `Goods.slots` 与 `AppointmentDaySlots`。
- 词条：`confirm.*`、`goods.*` 若干，三语。
- 库表、权限码、配置项：不动。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `backend/shop-merchant/…/AppointmentSlotMapper.java`、`AppointmentSlotPortImpl.java` | 占位条件加「还没开始」 |
| 修改 | `…/AppointmentSlotService.java`、`…Impl.java` | 加 `bookable`，返回 `scheduled` 与时段 |
| 修改 | `backend/shop-gateway/…/MpStoreController.java` | 返回新结构 |
| 修改 | `backend/shop-core/…/OrderServiceImpl.java`、`OrderService.java` | 带了时段号就按时段判断 |
| 修改 | `packages/shared/src/types/{fulfillment,product}.ts`、`mock/db.ts` | 类型与 mock |
| 新增 | `c-app/src/shared/appointment-choices.ts` | 取排期、算可选项，两页共用 |
| 新增 | `c-app/src/components/biz/biz-appointment-picker.vue` | 按天选时段，两页共用（从商品详情抽出） |
| 修改 | `c-app/src/pages/{goods,order-confirm}/index.vue` | 接上 |
| 修改 | `c-app/src/api/`、`c-app/src/i18n/locale/` | 端点、mock、词条 |
| 修改 | `scripts/check-app-contract.py` | 两道契约闸认固定 URL 映射表 |

### 行为约定

1. **以确认订单为准。** 时段号由商品详情带过去，确认订单按试算给出的门店重新取一次；对不上（换了店、被抢完、停约）就清掉并提示重选。
2. **重选只清时刻与时段号**，然后重新取时段。
3. **列表是快照，不是承诺**，能不能约以下单占位为准。
4. **详情页与确认订单取不到时段时都不猜**，不会当成「没开排期」，否则顾客选了整点，下单必被拒。
5. **上线顺序：先后端、后小程序**，与上一份 TDD 相同。

## §5 对账三 · 实现 → 需求（测试）

前端用例在 `c-app/tests/appointment-store-time.test.ts`「门店开了排期」（手机时区固定为纽约），后端用例在 `AppointmentSlotFlowTest`。

| AC | 测试 |
|---|---|
| AC1 | 「确认订单：问的是门店今天起 7 天……带时段号提交」「商品详情：选了门店的时段才能买，时段号带到确认订单」；`orderBooksAndCancelReleases`、`guestReadsScheduleByFixedUrl` |
| AC2 | 同文件「商品详情」台北、迪拜两例；`goods-page.test.ts`；`storeWithoutSlotsKeepsOldPath` |
| AC3 | 「问的是门店今天起 7 天，只列门店的时段，按天分开」 |
| AC4 | 「都约满了：两页都说明原因，不退回整点」；`bookableTellsUnscheduledFromFull` |
| AC5 | 「页面放着时时段开始了：不提交，提示重选」与被抢完、停约各例；`startedSlotCannotBeBooked`、`closingTheLastSlotStillRejectsTheChosenOne` |
| AC6 | 「时段取不到：不当成没开排期，点一下重试」 |
| AC7 | 「几家店一起结算、有店开了排期：提示分开下单」 |

H5 连本机真后端走过（手机时区迪拜，门店台北）：选时段 → 提交时被别人约满 → 提示重选、备注与地址还在 → 改选 → 建单，
时段占用数加一；没开排期的门店按整点下单；都约满的门店显示原因。这一遍走的是带编号的旧地址，
之后顾客端改走固定 URL，由 `guestReadsScheduleByFixedUrl` 验证。没有在微信开发者工具或真机上看过。

## §6 偏差与对账二

改动文件与 §2 一致，另有跟随改动：

- `known-app-backend-orphan.txt`：删掉时段接口那一行，端上已接。
- `c-app/scripts/gen-openapi.mjs`：登记时段接口的返回类型。
- `c-app/tests/goods-page.test.ts`：夹具补门店时区与时段接口。
- 生成物：`docs/api/`、`docs/technical/README.md`、`ui-lib.json`、`规范-*.md`、`docs/technical/reference/` 下几份。

## §7 商家端开时段（2026-12-26 补）

用户口径：商家端按门店时区开时段。只改 b-app 排期页，加三条词条；后端、库表、顾客端、`currentOffset()` 的全局退回规则都不动。

原来的缺口：`currentOffset()` 拿不到门店时区时退回本机的市场设置，而排期页不等时区、也不检查。
冷启动直接进这页、时区接口失败、换店后时区还没到，都会照东八区开出去：迪拜门店选 9 点，开成当地凌晨 5 点。

| AC | 要求 | 落点 | 测试（`b-app/tests/store-timezone.test.ts`「排期页：不知道门店时区就不许开」） |
|---|---|---|---|
| M1 | 时区没到之前不许开、不显示时刻；到了按门店时间 | `schedule/index.vue` 直接用 `merchant.storeOffsetMinutes`，不经 `currentOffset()` | 「时区接口慢」 |
| M2 | 取不到就说明原因，可重试 | `sh-scaffold` 的 `failed` + `retry` | 「时区取不到」 |
| M3 | 换店后按新店的时区；上一家的时段不留在页面上 | `watch(storeNo)` 清空重拉 | 「换店后新店时区还没到」 |
| M4 | 提交途中换店，A 店的时刻不会开到 B 店 | `open()` 开头一起取定门店号与时刻 | 「提交途中换店」 |
| M5 | 开之前看得到将开在门店当地哪天几点，显示的就是提交的 | `startsText` 与 `open()` 共用 `startAt` | 「时区接口慢」 |
| M6 | 小时填 25、留空，时长或名额为 0 等，不提交 | `inputOk` | 「填得不对就不提交」 |

跟随改动：mock 的 `mMyStores` 补 `timeZone`（后端本来就给）；`b-app/vitest.config.mts` 内联 pinia，
否则测试里 pinia 与组件各用一份 Vue，换店后页面不刷新，测不出 M1、M3。

### §7.1 工作台入口（2026-12-26 补）

用户口径（2026-12-26）：入口放工作台「发货设置」紧后面，本店有上门服务商品时才显示；同意为此新增一个只读接口。

现有接口判断不了：商品列表不能按履约方式筛，也没有这个计数，权限还是 `biz:stock`；
`/biz/stores/{storeNo}/fulfillment/{channel}/impact` 只认自提、配送、快递四种，传 `APPOINTMENT` 恒为空。

**契约变更**：新增 `GET /biz/appointment-slot/entry?storeNo=`，权限 `biz:store`，`storeNo` 不传取所选门店。
返回 `{ hasAppointmentGoods, hasSlots }`，任一为真就显示。库表、权限码、配置项、词条都不动（标题复用 `schedule.title`）。

| AC | 要求 | 落点 | 测试 |
|---|---|---|---|
| E1 | 本店有上门服务商品（履约方式含 `APPOINTMENT`）才显示。没上架的、待审的、草稿也算，因为通常先开好时段再上架；删掉的、只能到店核销的不算 | `GoodsQueryPort.hasAppointmentGoods` | `StoreLevelAccessFlowTest.appointmentEntryIsStoreScoped` |
| E2 | 开过时段的店照样显示，停约、过期的也算，否则找不回自己开的时段 | `AppointmentSlotService.entry` | `appointmentEntryRemembersClosedAndExpiredSlots` |
| E3 | 紧跟在发货设置后面，点了进排期页；没有 `biz:store` 权限不显示、不发请求 | `home/index.vue` 的 `entries` | `b-app/tests/home-schedule-entry.test.ts` |
| E4 | 换店后按新店重新判断，上一家的结果不留 | `scheduleStore` 记的是门店号 | 同上「换店」 |
| E5 | 查询慢或失败不挡工作台其他内容；同一家店已经显示的不撤 | `loadScheduleEntry` 单独取 | 同上「查询失败」 |
| E6 | 新模型门店能调这个接口，不被 70006 拦 | `ShopStoreMemberRoutes` 登记 | `StoreScopedDailyRoutesFlowTest.appointmentEntryPassesAdmission` |

已上架商品改了履约方式但还没发布的，以线上版本为准。没有归属门店的老商品，主体的每家店都算有，与商品列表同一口径。

上线顺序：先后端、后商家端。后端没有这个接口时按查询失败处理，不显示入口。

跟随改动：`known-orphan-pages.txt` 删掉排期页那一条；`ui-catalog.json` 等生成物。

## §8 待定

1. ~~门店开过的时段全部过期、又没新开时，要不要退回整点~~ **已定（用户 2026-12-26）**：维持不能约，不改代码，等门店开新时段才能约。
2. 商家停掉所有时段后，顾客又能按整点约。沿用原判断。
3. 加购前仍要选时段，但购物车不保存它，到确认订单还得再选一次。原来就这样。
4. 未登录时试算失败，确认订单里选不了时段，要先登录。原来就这样。
5. ~~商家端开时段按手机时区算日期~~ **原说法不准确，已更正并修复，见 §7**：商家端用的是门店时区，不读手机时区；
   问题只在拿不到门店时区时，会退回本机的市场设置（默认东八区）照样能开。
