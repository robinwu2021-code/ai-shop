# TDD · 餐饮外带叫号与播报改用收件箱

> 状态：已确认（任务清单 §1.4 第 3 项，原 C5.1 后半、CODE17）。档位：1 档。创建：2026-12-23。
> 范围：餐饮提醒、工位语音改投通用收件箱；外带备齐自动叫号与再叫一次。
> 不动库表，不改零售代码；不含排队取号、打印、H5、收银端页面。

## 0 验收与现状

### 现状（对着代码核过，基线 `5bcb08d7bf`）

| 事 | 现在怎样 | 缺什么 |
|---|---|---|
| 门店提醒 | 事件按规则写 `fnb_notice_delivery`，发 `FOOD_NOTICE` 唤醒；设备调 `notice/claim` 领、`notice/acknowledge` 确认。30 秒租约，10 分钟过期，来源加目标唯一 | 内容不随推送来，要多一次领取；断线靠每 30 秒轮询 |
| 工位语音 | 工位 `CALL` 写 `fnb_kds_voice_command`，发 `FOOD_VOICE` 唤醒；厨显调 `voice:claim` 一次领一条。没人领就一直排着 | 同上；没有过期时间 |
| Pocket 用了哪些 | 只用 `notice/claim`、`notice/acknowledge` 与 `/biz/realtime/stream`（只订 `FOOD_NOTICE`）。没有找到 `voice:claim` 的调用 | — |
| 通用收件箱 `rt_inbox` | 能按设备、用户、全店每台、全店任一台投递；去重、租约、断线补发、确认、过期都有 | 没有「某工位任一台」；业务不能同步落箱、不能领取、不能撤回；推送连不上时没有拉取口 |
| 外带做好 | 没有叫号。`READY` 的默认提醒遇到没有桌的单直接不播 | 全部 |

### 验收

| AC | 要求 | 测试 |
|---|---|---|
| A1 | 收件箱开着时，提醒落 `rt_inbox`，不再写 `fnb_notice_delivery`；没开时与现在完全一样 | `FoodNoticeInboxTest`、`FoodNoticeServiceTest`（原样通过） |
| A2 | 同一条提醒，新推送与旧 `notice/claim` 只有一边拿得到；播完两边都不再给 | `FoodNoticeInboxTest` |
| A3 | 旧接口的字段、凭证规则、重复确认与冲突不变；切换前已在旧表里的照常领完，重投不多生成 | 同上 |
| A4 | 指定工位的消息，只有订了该工位的厨显收到，且只有一台播 | `RealtimeInboxAccessTest`、`RealtimeHubTest` |
| A5 | 推送连不上时能拉取，与推送共用租约 | `RealtimeInboxAccessTest` |
| A6 | 工位语音同时进收件箱；新旧两边只播一次 | `FoodStationVoiceInboxTest` |
| B1 | 外带单全部做好自动叫一次；还差一道不叫；重复事件不再叫 | `FoodPickupCallTest` |
| B2 | 两台设备各收一份；断线期间叫的，连上补到；播过的不再来 | `FoodPickupCallTest`、`RealtimeHubTest` |
| B3 | 已取走、已取消的不再叫，还没播的撤回 | `FoodPickupCallTest` |
| B4 | 退掉没做的、退掉做好的，剩下的都好了照样叫 | 同上 |
| B5 | 店员可以再叫；同一请求键重复只算一次；不能叫时说明原因 | 同上 |
| B6 | 念称呼或取餐号，不出现电话、核销码；台港澳用繁体 | 同上 |

## 1 契约

**业务码**（登记表 `realtime-registry.json`，都是 MESSAGE 类，归属 FOOD，600 秒）

| 业务码 | 端 | 目标 | 用途 |
|---|---|---|---|
| `FOOD_REMINDER` | 收银机、服务员机、厨显、叫号屏 | `DEVICE`、`STATION`、`STORE_ANY` | 门店提醒 |
| `FOOD_STATION_CALL` | 厨显 | `DEVICE` | 工位语音 |
| `FOOD_PICKUP_CALL` | 收银机、服务员机、叫号屏 | `DEVICE`、`STORE` | 外带叫号 |

载荷：`text`（必填，最长 255）、`voiceText`（有才念）、`eventType`、`action`、`audience`、`targetRef`、`callName`、`callNo`、`refs`。
`FOOD_NOTICE`、`FOOD_VOICE` 照发，留给没换版的端。

**MESSAGE 增加目标 `STATION`**：订了该工位的任一台厨显。没订任何工位的厨显收不到（刷新类仍是没报工位按全店）。

**接口**（POST 加固定路径，门店取自 `X-Store-No`，权限 `biz:receive`）

| 路径 | 请求 | 返回 |
|---|---|---|
| `/biz/realtime/inbox/claim`（新） | `clientCode`、`deviceNo`、`bizCodes`（必填，1～20 个） | `{messages:[…]}`，每条与推送的 `message` 帧相同；一次最多 10 条，30 秒租约 |
| `/biz/realtime/ack` | 不变 | 不变 |
| `/biz/x/food/batch/pickup-call/send`（新） | `batchNo`；请求头 `Idempotency-Key` | `{batchNo, called, reason, callName, callNo}` |
| `notice/claim`、`notice/acknowledge`、`voice:claim`、`voice:acknowledge` | 不变 | 不变；Pocket 换完再删 |

`reason`：`NOT_READY` 还没做好、`COLLECTED` 已取走、`CANCELLED` 已取消或全退、`INBOX_OFF` 收件箱没开。`called=true` 时为空。

**规则**：`notice-rule` 多一种事件 `PICKUP_CALL`，动作 `READY`。目标可选收银机、服务员机（不填设备号即这类每台都叫）；不能选工位。
模板字段 `{callName}`、`{callNo}`。停用后不自动叫，店员仍可手动叫。没设过就叫给收银机、服务员机、叫号屏每一台。

**不改**：库表、错误码、权限码。`V45` 与 `12-…` 脚本不需要。

## 2 方案

### 2.1 通用模块（`notify-realtime`）

- `realtime-api` 新增 `RealtimeMailbox`：`enabled`、`post`、`claim`、`ack`、`find`、`ofNotice`、`withdraw`、`exists`。业务只依赖它，架构测试不变。
- `realtime-core` 的 `RealtimeInboxAccess` 实现它。`post` 同步落表，失败抛出，由发件箱重试；落完经原有 MQ 广播触发推送，MQ 不通时各实例 30 秒兜底照推。
- 领取的行匹配沿用推送的判断，两条路抢同一个租约。租约凭证是「收件箱号:第几次领」，重新领过旧凭证就失效。
- 撤回：按通知号前缀把没确认的置为 `EXPIRED`，`result=WITHDRAWN`。

### 2.2 提醒

- 收件箱开着：每条规则一条通知，通知号 = `FN:` + 来源哈希 + 目标哈希，重投不多出。没开、或独立部署的餐饮服务里没有收件箱：走原表。
- 投递前查旧表有没有同来源同目标的行，避免切换那一刻的重投多播。
- 旧 `claim` 先领旧表剩的，再从收件箱领 `FOOD_REMINDER`，不领叫号和工位语音。确认按编号找旧表，没有再找收件箱；`NOT_PLAYED` 记成 `FAILED`。
- 异常处理完：旧表与收件箱一起撤回。

### 2.3 工位语音

指令表仍是工位操作的记录。`CALL` 提交后另投收件箱，通知号 `KCMD:<指令号>`，投递失败只记日志，旧路径照常。
同键重放时，还排着的指令再投一次（补上回没投进去的）；旧接口已经发出的不补，免得再播。
旧 `voice:claim` 发出前先到收件箱领同一条：领到才发；别人正拿着就先不发；已播过就把指令记成已播，接着看下一条；曾经发出但过期没回执的记 `UNKNOWN`。

### 2.4 外带叫号

- **何时判断**：`food-notice-v1` 收到自取批次的出品事件、订单变更事件时，按当前状态重算，不靠事件里的数量。
- **做好了**：制作单上每个任务，`有效做好数 ≥ 还要的数`，且至少有一项还要。打包任务也算。
  有效做好数 = 做好 − 做好后报损 + 补做的。还要的数 = `min(份数 − 停做, 按退菜后剩余份数折算)`。
- **退菜先后**：报损事件会早于退菜定案到达。退菜处理方式在做厨房动作前就已写下，所以报损类只看处理方式，不等定案；停做类等定案，之前由停做数量体现。
- **已取走**：每个任务的交餐数 ≥ 还要的数。**已取消**：未收款作废，或没有还要的。这两种都撤回没播的。
- **只叫一次**：通知号 `PC:<批次>:A:…`，先天唯一。已经手动叫过的，不再自动叫。做好后又报损、补做再做好，不会再自动叫，由店员手动叫。
- **再叫一次**：先撤回这单没播的，再投新的一条，通知号带请求键的哈希。
- **叫什么**：先用下单时填的称呼；没有称呼、或称呼像电话（连续 5 位以上数字，忽略空格与横线），用门店订单号末四位当取餐号，语音逐位念。6 位取餐码是核销凭证，不出现在任何字段。

## 3 已知限制

- 收件箱要 `SHOP_REALTIME_ENABLED=true` 且服务库有 `rt_inbox`；没开时没有外带叫号，提醒仍走旧路。
- 餐饮独立部署（`shop.food.deployment=standalone`）时没有收件箱，提醒走旧路，叫号不可用。现在正式环境是嵌入部署。
- 开着收件箱再关掉，箱里没播的几条不会回到旧表，最多丢 10 分钟内的提醒。
- 店员代下外带还没开放（X7、X10），叫号用替身数据验证，没有走过真实收款。

## 4 Pocket 怎么接

1. `/biz/realtime/stream` 的 `bizCodes` 加 `FOOD_REMINDER`、`FOOD_PICKUP_CALL`。去掉 `FOOD_NOTICE` 与 `notice/claim` 轮询。
2. 收到 `message` 帧：有 `voiceText` 就念，没有只显示；念完调 `/biz/realtime/ack`，结果 `PLAYED`，念不出来报 `FAILED`。30 秒内不确认会再来。
3. 按 `inboxNo` 去重。静音的设备不要订 `FOOD_REMINDER`，否则会占住别台的那一条。
4. 推送连不上时，每 30 秒调一次 `/biz/realtime/inbox/claim`，内容与处理同上。
5. 「叫號」按钮调 `/biz/x/food/batch/pickup-call/send`，每次点击换新的请求键，网络重试用同一个。
6. 换版期间新旧设备可以混用。

## 5 测试结果（2026-12-23）

看的都是 surefire 报告文件。没有连 .61、.81、166。

| 范围 | 结果 |
|---|---|
| 新增：`FoodNoticeInboxTest` 5、`FoodStationVoiceInboxTest` 6（含继承 2）、`FoodPickupCallTest` 7、`RealtimeInboxAccessTest` 5 | 全过 |
| 整链 `FoodPickupCallNativeIT`：真宿主、本机 MySQL（`food_host_smoke_callout`）、真下单与厨房动作 | 2 条全过（含继承的启动 1 条）。没打包不叫；打包后叫一次；两台各收一份；再叫一次；交餐后不再叫、没播的撤回 |
| 原有外带整链 `FoodTakeawayPostpayNativeIT` | 3 条全过 |
| 基础能力整链（合入 `51cb304964` 后）：`FoodPrepayBaseCapabilityNativeIT` 11、`FoodPostpayBaseCapabilityNativeIT` 9，三库分开 | 全过。默认提醒的领取、确认、到期清理，收件箱关、开各验一遍 |
| 提醒、推送、出品、接口：`FoodNotice*`、`FoodStation*`、`Kitchen*`、`FoodRealtimeTest`、`CheckApiTest`、`InternalFoodNoticeApiTest`、`FoodTableSyncTest`、`FoodWebIsolationTest`、`Realtime*` 等 | 156 条里 151 过、5 跳过 |
| `ArchitectureTest`（默认形态）36、`BizEndpointPermTest` 13 | 全过，架构测试 1 条本来就跳过 |

- 跳过的 5 条是 `FoodStationRuntimePersistenceTest`。它要在 MySQL 自建 `food_guard_it_*` 库，不符合本次约定的库名，没有跑。
- 基础能力整链本来就开着 `shop.realtime.enabled`，所以提醒会进收件箱，原来直接查待播表的两处断言会红。已改：默认提醒那条先关收件箱、按原断言验待播表，另加一条验收件箱；异常提醒改查收件箱。
- 这两个类要分开跑。同一个 JVM 里连跑会共用应用上下文，后一个类拿到前一个类的收款方案。
- `FoodPickupCallNativeIT` 里的事件由用例逐条投给消费者，发件箱的定时投递在那里是关的。
- 真实的 SSE 长连接没有起进程实测，断线重连由 `RealtimeHubTest` 验证。

## 6 设计与实现对账

| 设计 | 实现 |
|---|---|
| §2.1 通用收件箱接口 | `RealtimeMailbox`，实现 `RealtimeInboxAccess`；原定名带 `Port`，架构规则把这个后缀留给跨域契约，所以改名 |
| §2.1 拉取 | `BizRealtimeController#claim` |
| §2.2 提醒 | `NoticeInbox`，接入点在 `FoodNoticeServiceImpl` 的 `toInbox`、`claim`、`acknowledge`、`withdraw` |
| §2.3 工位语音 | `StationCallInbox`，接入点在 `FoodStationRuntimeServiceImpl` 的 `control`、`next`、`acknowledge` |
| §2.4 何时能叫 | `PickupReadiness`；报损数量查 `ReturnItemMapper#lossMainQtys` |
| §2.4 叫号 | `FoodPickupCallServiceImpl`；作废外带时由 `UnpaidPickupServiceImpl` 撤回 |
| §1 叫号接口 | `BizFoodPickupCallController`；地址末段按命名规范要动作词，定为 `pickup-call/send` |

任务单没提、一并做的：无。没有做的：删旧接口（等 Pocket 换完）。
