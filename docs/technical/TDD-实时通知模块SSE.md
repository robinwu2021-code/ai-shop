# TDD-实时通知模块（SSE 服务端推送）

状态：第一步（模块本身，只走 MQ）与第二步（点餐接入）已实现并提交本地
档位：2 · 依据：用户口头需求（12-21，经 M10 会话转来）；同日两次补充：①「独立模块、按业务代码 × 端路由、整理端代码与业务代码」；
②「**先基于目前的 SSE 扩展，作为独立的内置模块；不考虑独立部署（将来另行规划）；只考虑经 MQ 接收消息，再经 SSE 推到 App**」；③「**保留基于 HTTP 和 service 的调用，统一封装发送接口与接收消息接口**」；④「默认 MQ 发送与接收，按门店所有设备 / 特定设备等粒度，整理目标代码与发送信息格式」；⑤（实现中）「**先简化，目前只支持基于 MQ 的方式**」，模块收成两个子模块。AC 见 §0 ·
产出：本文；确认后补 `docs/technical/ADR/ADR-实时通知统一SSE.md`
关联：`TDD-餐饮点餐事件与旁路.md`（P3 同步推送、P4 通知、E-1 多实例切 MQ）、`TDD-沙箱收款消息与SSE.md`（收款播报流）、
`基础能力库对齐-异步与通知清单.md` §〇（异步统一走 MQ 的分工）、ADR-067（`MessageBroker`）、`backend/shop-notify`（触达中台通道适配）、
Pocket《05-打印模块需求与设计》10.3（打印设备协议）
创建：2026-12-21 · 最后更新：2026-12-21

> **L1 定位**：现在仓库里有四套各写各的 SSE（厨显、同桌/POS、收款播报、运营端）和三套靠设备轮询的「待办」（门店通知、工位语音、打印代理）。
> 本文提议一个**内置的实时通知模块 `notify-realtime`**：以现有 SSE 实现（收款播报的连接写出、餐饮的信号与兜底）为底子抽出来扩展，
> 作为主程序里一个独立的 Maven 模块装配；业务方经**统一发送接口**把通知交给它（**本期只经 MQ**，12-21 用户定「先简化」），模块从 MQ 收下，按 **业务代码 × 端代码** 路由，
> 再用一条 SSE 连接推给收银 POS、服务员 POS（Pocket App）、顾客 H5 / 小程序、厨显与打印代理，范围含刷新、语音播报、打印唤醒与通知消息。
> 不引入 WebSocket / MQTT；**不做独立部署**（将来另行规划）。推送负责「快」，「不丢」由持久收件箱或业务租约负责。第一步（模块本身）已实现，见 §5、§6。

---

## L2 结构一览

![实时通知模块架构](./diagrams/realtime-notify-architecture.svg)

```
业务域（只依赖 realtime-api）── RealtimeNotifier.send（统一发送接口；校验 → 提交后发 → 从不抛）
        │  MQ：事件 REALTIME_NOTICE_REQUESTED（aggregateType REALTIME_STORE，aggregateId = storeNo）
        ▼
  每个实例一条广播订阅 realtime-fanout → RealtimeMqReceiver → RealtimeIngest（统一接收：校验登记表 → noticeId 去重）
        │
        ▼
  RealtimeHub（本实例连接表）：REFRESH / TASK 直接入匹配连接的队列；MESSAGE 先落收件箱 rt_inbox（唯一键幂等），抢租约后推
        │
        ▼
  RealtimeConnection（有界队列 + 虚拟线程写出 + 写超时 + 心跳 + 重核验，照收款播报的连接写法）
        │
  收银 POS · 服务员 POS · 厨显 · 叫号屏 · 商家 App（本步只开 /biz 入口；顾客端、打印代理入口随第二步及以后）
```

| 部分 | 职责 | 从哪儿来（基于现有 SSE 扩展） |
|---|---|---|
| 统一发送接口 `RealtimeNotifier` | 业务方唯一依赖；唯一实现 `MqRealtimeNotifier` | 餐饮 `BrokerFoodDeviceRefresh` 的发 MQ 写法 + `AfterCommit` 的「提交后发、从不抛」 |
| 统一接收 `RealtimeIngest` | MQ 收到后校验登记表、按 `noticeId` 去重、交 Hub | 新增 |
| 路由 `RealtimeRouter` | 业务代码 × 端代码 × 目标 → 哪些连接、什么帧 | 现在写死在两个餐饮 Transport 的过滤里，抽成登记表驱动 |
| 实例扇出 | 广播订阅，每实例一份，各投各的本地连接 | `BrokerFoodDeviceRefresh` 的广播订阅做法 |
| 连接中枢 Hub | 本实例连接表；鉴权、过滤、合并、每连接有界队列写出、心跳、兜底、重核验、限流 | `PaymentCollectionStream.Connection`（有界队列 + 虚拟线程写 + 写超时 + 心跳 + `access_revoked`）+ 餐饮 Transport 的「连上全量、30 秒兜底」 |
| 登记表 Registry | 端代码、业务代码、路由矩阵的唯一声明处（§2.3） | 新增 |
| 端上 SDK | 帧解析、重连、心跳看门狗、游标、去重、ack | Pocket `EventStream.kt` / `PaymentEventsFeed` 的规则；ops-web `lib/stream.ts` |

一句话的取舍：**一个内置模块、一个发送接口（只走 MQ）、一个接收入口、一条 SSE 连接多种业务代码；刷新与任务只推信号，消息与流水才推内容；至少一次靠持久收件箱 / 业务租约 + 端上 ack。**

---

## §0 对账一 · 需求 → 设计

需求没有现成 PRD（`docs/requirements/` 里搜「推送 / SSE / 播报」只有零散提及），按 SKILL 附录临时补 AC，确认后再往下。

| AC | 需求（Given / When / Then 的一句话） | 落点 |
|---|---|---|
| AC1 | Given 收银 POS 已登录选店并连上，When 本店任一桌的单、批次、结帐变化提交，Then 2 秒内（单实例 P95）收到一帧带 `refs` 的 `refresh`，拉视图后看到新状态 | 业务代码 `FOOD_TABLE`（REFRESH）× 端 `CASHIER_POS`；`POST /biz/realtime/stream` |
| AC2 | Given 服务员 POS 连着，When 命中本店通知规则的事件生成待播，Then 2 秒内收到 `task{biz:FOOD_NOTICE}`，调现有 `notice/claim` 领到、播报、`acknowledge` | `FOOD_NOTICE`（TASK）× `WAITER_POS`/`CASHIER_POS`/`KDS`；P4 契约不变 |
| AC3 | Given 设备断网 1 分钟后重连，When 连上，Then 先收 `ready`、每个 REFRESH 业务一帧全量、每个 TASK 业务一帧提醒、未确认的 MESSAGE 重发；断线期间未过期的待播 / 消息一条不少；同一业务键只播一次 | 连上即补齐；TASK 真源在业务表、MESSAGE 真源在收件箱；端上按业务键去重 |
| AC4 | Given 顾客在 H5 或微信小程序扫码入桌，When 同桌他人加菜 / 下单 / 结帐，Then 本人页面自动刷新；会话被撤销后 30 秒内收到 `access_revoked` 并断开 | `FOOD_TABLE` × `CUSTOMER_H5`/`CUSTOMER_MP`；`POST /mp/realtime/stream`，头 `X-Food-Session` |
| AC5 | Given 打印中心为某代理生成可领的 attempt，When 代理连着，Then 2 秒内收到 `task{biz:PRINT_JOB}` 立即 claim；断开时仍按原 15 秒节奏轮询 | `PRINT_JOB` × `PRINT_AGENT`；`POST /device/realtime/v1/stream` |
| AC6 | Given 两个主程序实例，When 通知经 MQ 发出而 POS 连在实例 B，Then POS 照样 2 秒内收到；「任一台」只有一个实例推出 | 每实例一条广播订阅；收件箱唯一键 + 租约 CAS |
| AC7 | Given 业务经统一发送接口发通知，When 端连着，Then 经 MQ 送达；同一 `noticeId` 重投只送一次；When 投递失败（MQ 不可用、没配 MQ），Then 业务提交不受影响，只记日志 | `MqRealtimeNotifier`（提交后发、从不抛）→ 广播 → `RealtimeIngest`（去重） |
| AC8 | Given 模块是主程序里的独立 Maven 模块，When 业务域要发实时通知，Then 只依赖 `realtime-api`；架构测试守住依赖方向 | `ArchitectureTest` 新增两条（§2.1） |
| AC9 | Given 一台 POS 网络很慢不读数据，When 本店通知持续产生，Then 它的写队列满或写超时 5 秒即被断开，不拖慢别的连接与 MQ 消费 | 每连接有界队列 + 独立写线程 + 写超时（沿用收款播报做法） |
| AC10 | Given 一条 MESSAGE 类通知（如「外卖新单」文本 + 语音）发给本店收银机，When 收银机收到后 ack，Then 不再重发；未 ack 时 30 秒后重发，10 分钟后过期 | 收件箱 `rt_inbox` + `POST /biz/realtime/ack` |
| AC11 | Given 旧客户端（Pocket 收款播报、P3/厨显旧流）不升级，When 新模块上线，Then 它们的端点、帧格式、行为不变 | 旧端点保留或改适配器（§2.11） |
| AC12 | Given 令牌不在 URL，When 任一端建连，Then 鉴权只经请求头与请求体，nginx 访问日志看不到令牌 | 新端点只收 POST、拒查询串 |
| AC13 | Given 登记表，When 新增一个端或业务，Then 只改登记表一处并有测试守住：未登记的业务代码被 Ingest 拒收、未登记的端代码不能建连、路由矩阵外的组合不送达 | `realtime-registry.json` + `RealtimeRegistryTest` |

**孤立项**：
- 没落点的 AC：无。
- 挂不上 AC 的设计：运营端 `/ops/stream`（§2.11「不迁」）；`MSG_UNREAD` 替 b-app 未读轮询（可选）；与触达中台「在线走实时、离线走个推」的联动（§2.14，只预留）。
- **明确不做**（12-21 用户定）：独立部署 / 独立 jar，将来另行规划。

## §1 现状与影响面（12-21 核对）

### 1.1 已有的四套 SSE

| 端点 | 实现 | 推什么 | 补齐 | 鉴权 | 写出 | 多实例 |
|---|---|---|---|---|---|---|
| `GET /biz/x/food/kitchen-stream?deviceNo=` | `FoodKdsStreamTransportImpl` | 信号 `refresh{kind, stationNos}` | 连上推 `ALL`；30 秒兜底 `ALL` 并重核验设备订阅 | Bearer + `biz:receive` + 设备在册 | **在发信号的线程里同步 `send`** | 核心侧可广播；网关侧进程内 |
| `POST /mp/x/food/table/stream`、`POST /biz/x/food/check/stream` | `FoodTableStreamTransportImpl` | 信号 `refresh{kind, refs}` | 同上；顾客会话 30 秒重核验 | 顾客 `X-Food-Session`；POS `biz:order:view` | 同上，同步 `send` | 进程内（E-1 未做） |
| `GET /biz/payment/events` | `PaymentCollectionStream`（shop-gateway） | **内容** `payment.succeeded`，`id` 为签名游标 | `Last-Event-ID` 续传；游标失效回 `resync_required` | Bearer；每轮按令牌重核验，失效发 `access_revoked` | 每连接有界队列 + 虚拟线程写；写超时 5 秒；心跳 15 秒 | 各实例自己每秒按店读回执表 |
| `GET /ops/stream` | `OpsStreamController`（ops 档） | 一条连接多种事件（未读数、任务状态） | 连上推快照 | Bearer | 服务端 3 秒轮询、变了才推 | 各实例各推各的 |

已有客户端：ops-web `lib/stream.ts`（fetch + ReadableStream，只支持单行 data）、Pocket `core/network/EventStream.kt`（OkHttp，完整 SSE 解析，目前只发 GET；
`PaymentEventsFeed` 只播报 `live` 且 120 秒内的事件，重放的只刷新列表不播报）。**b-app、c-app 都还没有 SSE 客户端，也还没有餐饮页面。**

### 1.2 靠轮询的「待办」

| 待办 | 真源 | 怎么取 | 节奏 |
|---|---|---|---|
| 门店通知（P4） | 行业库 `fnb_notice_delivery`，10 分钟过期 | `POST /biz/x/food/notice/claim` → 30 秒租约 → `/notice/acknowledge` | 端自定（未定） |
| 工位语音 | 行业库 `fnb_kds_voice_command` | `.../devices/{deviceNo}/voice:claim`、`:acknowledge`，30 秒租约 | 端自定 |
| 打印代理 | 打印库 attempt | `/device/print/v1/heartbeat` + `/claims`；租约续期、撤销、探测都在心跳里下发 | `AgentMain` 固定 15 秒 |
| b-app 站内信未读 | 消息表 | `startUnreadPolling` | 定时（`messages.ts` 注释：「WebSocket 四期再议」） |

### 1.3 触达中台与 MQ 口径（新模块要嵌进去的地方）

- `backend/shop-notify`：「触达中台 · 通道适配」——短信、邮件、微信订阅、个推 / FCM / APNs。pom 注释写明**只装通道适配器、不装业务判断**，领域 SPI 在 `shop-base` 的 `spi/notify`（`PushPort`、`UserPushPort`、`NotifyBizType` 等）。
- 编排在 `shop-core` 的 `message` 域：`NotificationConsumer`（经 MQ 收事件）、`NotifyScene`（场景码唯一声明处，对应 `msg_scene_channel.scene_code`）、站内信。
- 异步口径（`基础能力库对齐-异步与通知清单` §〇，11-27 用户定）：**异步一律经 MQ**；只有丢了有实际损失又没别的兜底的才先落发件箱再中转；消费者按事件号幂等；每个消费者一条仲裁队列。
- `MessageBroker`（ADR-067）：`publish` 同步、至少一次；普通订阅持久、竞争消费；`broadcast()` 订阅每实例一份、不持久、失败即丢。

**结论**：实时通知是触达中台缺的那一个「实时在线通道」。它不放进 `shop-notify` 那个 jar（那里只有无状态的通道适配器，而实时通道要持有连接、要能单独部署），
而是作为触达中台的兄弟模块（内置于主程序），业务代码的命名与 `NotifyScene` / `NotifyBizType` 同一套风格（大写常量、库里存的就是这个串）。

### 1.4 WebSocket / MQTT

全仓（含 Pocket）**没有一处在用**。只有两处注释：`b-app/src/stores/messages.ts`（「四期再议」）与网关 `HttpProxyInvoker`（「不支持文件上传、SSE、WebSocket，这三类继续写本进程入口」）。
所以「取代」的意思是**定下不引入它们**，而不是迁移。

### 1.5 现有实现里要一并解决的问题

1. **慢连接拖住业务线程**：两个餐饮 Transport 在 `FoodDeviceRefresh` 监听回调里同步 `emitter.send`，回调跑在发信号的线程（事务 `afterCommit` 或广播消费线程）。
2. **每个 Transport 一个单线程 ticker**，兜底时逐连接查库重核验，连接多了排队。
3. **网关侧刷新是进程内的**（P3 实现记录第 1 条）：多实例时只有 30 秒兜底，E-1 未做。
4. **POST 流可能被 `MediaHostRewriteFilter` 缓冲**：它按 `Accept: text/event-stream` 放行，fetch 不带这个头会被攒到结束——客户端必须带。
5. **厨显流用 GET + 查询串**：与「POST 固定路径、参数放 body」口径不一。

### 1.6 会改到 / 不受影响

- 会改到（分阶段，§2.15）：新模块 `realtime-api`、`realtime-client`、`realtime-core`；收款播报的连接写出类抽到模块里复用（`PaymentCollectionStream` 行为不变）；
  餐饮 `FoodDeviceRefresh` 的实现（改为经 `RealtimeNotifier` 发）、两个餐饮 Transport 与三个旧流端点（适配或退役）；
  `FoodNoticeServiceImpl.ingest`、工位语音生成处、打印 attempt 可领处（各加一次发送）；`print-agent`（收唤醒）；`packages/shared` 新 SDK；nginx 推送路径。
- 不受影响：P4 / 工位语音 / 打印协议的 claim、ack、租约契约与表；收款回执表与 `/biz/payment/events` 的行为；运营端 `/ops/stream`；`shop-notify` 现有通道；
  所有业务事务边界（发送永远在提交后、永远不抛进业务）。

---
## §2 方案（L3 详情）

### 2.1 模块与装配

| 子模块 | 内容 | 谁依赖它 |
|---|---|---|
| `backend/notify-realtime/realtime-api` | **统一发送接口** `RealtimeNotifier` 及其唯一实现 `MqRealtimeNotifier`（发送工具）；消息格式 `RealtimeNotice` / `RealtimeTarget`；端代码、目标代码、业务代码常量与登记表 `realtime-registry.json`（`RealtimeRegistry`）；发送与接收共用的校验 `RealtimeNoticeRules`；SPI `RealtimeAuthorizer`、`RealtimeDeviceVerifier`。依赖 `shop-base`、`shop-store-mybatis`（`MessageBroker`），不依赖任何业务域、不依赖 Spring Web | 所有要发实时通知的业务域；`realtime-core` |
| `realtime-core` | MQ 接收 `RealtimeMqReceiver`、统一接收 `RealtimeIngest`、路由 `RealtimeRouter`、连接中枢 `RealtimeHub`、连接 `RealtimeConnection`、收件箱 `RealtimeInbox`（`rt_inbox`）、鉴权 `RealtimeAccess`、端点 `BizRealtimeController`、配置 `RealtimeProperties` | 只有主程序 `shop-app` |

- **只有内置这一种形态**：主程序引入 `realtime-core`，与现在的收款播报、餐饮流同一个进程、同一条过滤链、同一个 `TokenStore`。不做独立部署（将来另行规划）。
- **为什么是两个子模块、不是一个发送工具**（12-21 用户问「是否只需要一个发送工具」）：业务方确实只拿一个发送工具（`realtime-api` 里的 `RealtimeNotifier`）；
  接收、路由、连接与收件箱要依赖鉴权、Web 与表，放进 `realtime-core` 只给主程序用，业务域拿不到，边界由架构测试守住。原方案的 `realtime-client`（让别的进程不带 core 也能发）本期用不到，已取消。
- 依赖方向：`realtime-api` ← 业务域、`realtime-core`；`realtime-core` 不依赖任何业务域（业务授权经 `RealtimeAuthorizer` SPI 由各域注册 bean）。
  ArchitectureTest 两条：业务代码不得依赖 `realtime.core`；`realtime` 包不得依赖业务域包。

### 2.2 统一的发送接口与接收接口；三种投递

业务方与模块之间只有一处契约：`realtime-api` 的发送接口与消息格式。

```java
/** 发送：业务方只认这一个。校验 → 提交后发出（没有事务立即发）→ 从不抛异常。 */
public interface RealtimeNotifier {
    void send(RealtimeNotice notice);
    default void sendAll(Collection<RealtimeNotice> notices) { notices.forEach(this::send); }
}

/** 一条通知 = MQ 载荷（§2.3.5）。 */
public record RealtimeNotice(int v, String noticeId, String bizCode, String source, String entityNo, String storeNo,
                             RealtimeTarget target, Map<String, Object> payload,
                             Instant occurredAt, Integer ttlSeconds, String level) { … }

public record RealtimeTarget(String kind, List<String> values, List<String> clientCodes) {
    static RealtimeTarget store(String... clientCodes); storeAny(…); devices(…); stations(…); users(…); refs(…);
}
```

业务方写法：

```java
realtime.send(RealtimeNotice.signal(eventNo + ":FOOD_TABLE", RealtimeBiz.FOOD_TABLE, "FOOD", entityNo, storeNo,
        RealtimeTarget.refs(List.of("CHECK:" + checkNo, "TABLE:" + tableNo))));          // 业务对象

realtime.send(RealtimeNotice.message(orderNo + ":NEW_DELIVERY", RealtimeBiz.STORE_MESSAGE, "FOOD", entityNo, storeNo,
        RealtimeTarget.storeAny(RealtimeClients.CASHIER_POS),                             // 门店任一台收银机
        Map.of("title", "外卖新单", "text", "美团 #18", "voiceText", "美团新订单十八号"), RealtimeNotice.LEVEL_RING));
```

**只走 MQ**（12-21 用户定「先简化」；原方案的 HTTP、本进程 service 两种投递与 `realtime-client` 取消，需要时再加）：

| 环节 | 实现 | 行为 |
|---|---|---|
| 发送 | `MqRealtimeNotifier`：`MessageBroker.publish`，事件类型 `REALTIME_NOTICE_REQUESTED`，`aggregateId = storeNo` | ① 补默认目标与有效期后按登记表校验，不合格记 warn 丢弃；② `AfterCommit.run` 提交后发（没有事务立即发）；③ 交出失败只记日志，**从不抛进业务** |
| 接收 | `RealtimeMqReceiver`：每实例一条**广播订阅** `realtime-fanout` → `RealtimeIngest.receive` | ① 再按登记表校验（不信任 MQ 上的东西），不合格记 warn 后确认；② `noticeId` 10 分钟去重；③ 交 `RealtimeHub`：REFRESH / TASK 投本地匹配连接，MESSAGE 落收件箱后抢租约推；读不懂的载荷记日志后确认，不重投 |
| 开关与 MQ 来源 | `RealtimeBrokerSource`（发送与接收共用） | `shop.realtime.enabled` **默认关**：不发、不订、建连 404、ticker 不碰库，主程序照常起，部署时按需打开（12-21 M10 会话转用户定）。打开后有 `MessageBroker`（`shop.events.transport=rabbitmq`）走真 MQ；没有则走**进程内 MQ 替身**（同一套发布 / 广播语义，单独虚拟线程投递，只支持单实例；本机与测试用）。替身不注册成 `MessageBroker` bean，免得别的模块误以为有中间件 |

**可靠性分级**（照 §1.3 口径）：REFRESH / TASK 提交后直发即可（丢了有 30 秒兜底与业务租约表）；MESSAGE 若丢了有实际损失，业务方把 MQ 消息放进**自己的发件箱**与业务同一事务落库、由中转发出，消息格式不变。

**为什么只有一跳广播**：原方案「普通订阅接收一次 → 再广播」两跳，是为了让幂等与落收件箱只做一次。实现时改为每个实例都收广播、都去落收件箱：
`notice_id + target_key` 唯一，重复插入直接让出；「任一台」靠租约 CAS 只让一个实例推出。少一条订阅、少一次转发，效果相同。

#### 端上的统一接收接口

端上也只有一个接收接口，TS（`packages/shared`）与 Kotlin（Pocket）同名同语义：

```ts
interface RealtimeListener {
  onReady?(r: Ready): void;                                    // 连上（含重连）：该全量刷新了
  onRefresh?(f: { biz: string; refs?: string[]; all?: boolean }): void;
  onTask?(f: { biz: string; count?: number }): void;           // 去调对应域的 claim
  onMessage?(m: RealtimeMessage): Promise<AckResult>;          // 返回结果后 SDK 自动 ack；重复的 SDK 先挡掉
  onFeed?(f: { biz: string; data: unknown }): void;
  onRevoked?(): void;                                          // 会话 / 权限没了：不重连
}
```

### 2.3 登记表：端代码、业务代码、路由矩阵

**唯一声明处**：`realtime-api/src/main/resources/realtime-registry.json`（照 `NotifyScene` 的理由：库里存的就是这些串，加一种要同时改的地方只能有一处）；
Java 常量 `RealtimeClients`、`RealtimeBiz` 由测试与它逐条对齐；本节表格是它的说明版，**以 JSON 为准**，改了 JSON 要同步改这里。

#### 2.3.1 端代码（谁在收）

| 端代码 | 说明 | 承载（12-21 判断，§8 Q1 待确认） | 设备类型（`ind_store_device`） | 入口端点 | 身份 | 读流方式 |
|---|---|---|---|---|---|---|
| `CASHIER_POS` | 收银 POS | Pocket 安卓（手持 / 台式收银） | `OFFLINE_POS` | `/biz/realtime/stream` | 店员 Bearer + `X-Store-No` + `deviceNo` | OkHttp |
| `WAITER_POS` | 服务员 POS / 点单屏 | Pocket 安卓手持；b-app（如承担） | `ORDER_SCREEN` | 同上 | 同上 | OkHttp / uni-app |
| `KDS` | 厨显 | 厨显设备 | `KDS` | 同上 | 同上 + 设备订阅的工位 | 视设备 |
| `CALL_SCREEN` | 叫号屏 | 叫号屏设备 | `CALL_SCREEN` | 同上 | 同上 | 视设备 |
| `MERCHANT_APP` | 商家 App（不绑设备） | b-app、Pocket 管理页 | — | 同上（不带 `deviceNo`） | 店员 Bearer + `X-Store-No` | uni-app / OkHttp |
| `CUSTOMER_H5` | 顾客 H5 | c-app H5 | — | `/mp/realtime/stream` | `X-Food-Session`（+ 可选会员 Bearer） | fetch 流 |
| `CUSTOMER_MP` | 顾客微信小程序 | c-app mp-weixin | — | 同上 | 同上 | `wx.request` 分块 |
| `PRINT_AGENT` | 打印代理 | `print-agent` 桌面程序 | — | `/device/realtime/v1/stream` | 打印设备协议凭证 | Java HttpClient |
| `OPS_WEB` | 运营端（**保留代码，不接入**） | ops-web | — | 仍用 `/ops/stream` | — | — |

端代码由客户端在建连请求体里声明，服务端**必须核实**：设备端代码要求 `deviceNo` 在册在用且设备类型对得上；`CUSTOMER_*` 只能从 `/mp` 入口来；`PRINT_AGENT` 只能从设备入口来。
运行平台（`ANDROID`、`IOS`、`H5`、`MP_WEIXIN`、`APP_PLUS`、`DESKTOP`）是另一维，由客户端头 `X-Client-Platform` 报上来，只用于选超时策略（§2.10）和统计，不参与路由。

#### 2.3.2 业务代码（推什么）

| 业务代码 | 归属域 | 投递类 | 说明 | 目标维度 | 载荷 | 替代 |
|---|---|---|---|---|---|---|
| `FOOD_KITCHEN` | 餐饮 | REFRESH | 出品单、制作任务、账单变化 | 工位 | 无 | kitchen-stream `KITCHEN` |
| `FOOD_STATION` | 餐饮 | REFRESH | 工位开停、语音指令变化 | 工位 | 无 | kitchen-stream `STATION` |
| `FOOD_QUEUE` | 餐饮 | REFRESH | 排号变化 | 门店 | 无 | kitchen-stream `QUEUE` |
| `FOOD_TABLE` | 餐饮 | REFRESH | 预点单、批次、结帐、入桌、购物车变化；自取、外送批次的变化 | `CHECK:` / `TABLE:` refs；自取、外送没有单和桌，发 `STORE` 并只给三个店员端 | 无 | table/check 两条流 |
| `FOOD_MENU` | 餐饮 | REFRESH | 沽清、限量设了或解除了，重新拉菜单 | 全店 | 无 | 新增（2026-12-23） |
| `FOOD_NOTICE` | 餐饮 | TASK | 门店通知待播可领（P4） | 设备号 / 设备类型 / 工位 | 无（领取走 P4） | P4 轮询 |
| `FOOD_VOICE` | 餐饮 | TASK | 工位语音指令可领 | 设备号 | 无 | 工位语音轮询 |
| `FOOD_REMINDER` | 餐饮 | MESSAGE | 门店提醒，带文字与语音（替 `FOOD_NOTICE` + `notice/claim`） | 设备号 / 工位任一台 / 端代码任一台 | 见 §2.3.5 | 新增（2026-12-23） |
| `FOOD_STATION_CALL` | 餐饮 | MESSAGE | 工位语音，带要念的话（替 `FOOD_VOICE` + `voice:claim`） | 设备号 | 同上 | 新增（2026-12-23） |
| `FOOD_PICKUP_CALL` | 餐饮 | MESSAGE | 外带做好叫顾客来取 | 端代码每一台 / 设备号 | 同上 | 新增（2026-12-23） |
| `PRINT_JOB` | 打印 | TASK | 有可领的打印 attempt | 代理名下打印机 | 无 | 代理 15 秒轮询（保留兜底） |
| `STORE_MESSAGE` | 通用（任一域发） | MESSAGE | 给门店端的通知消息（文本 + 可选语音），如「外卖新单」「顾客呼叫服务员」 | 设备号 / 端代码（任一台或每一台）/ 用户 | `{title, text, voice, link, level}` ≤ 4 KB | 新能力 |
| `PAY_COLLECTION` | 支付 | FEED | 收款播报（**保留代码，本期不迁**） | 门店 | 收款事实 | `/biz/payment/events` |
| `MSG_UNREAD` | 消息 | REFRESH | 站内信未读数变化（S6 可选） | 用户 | 无 | b-app 未读轮询 |

新增业务代码的规矩：名字 `<域>_<事>` 大写；先定投递类（§2.4 的判定）；登记归属域（授权由它的 `RealtimeAuthorizer` 负责）；补路由矩阵一行。

#### 2.3.3 路由矩阵（业务代码 × 端代码）

| 业务代码 ＼ 端 | CASHIER_POS | WAITER_POS | KDS | CALL_SCREEN | MERCHANT_APP | CUSTOMER_H5 / MP | PRINT_AGENT | 订阅所需 |
|---|---|---|---|---|---|---|---|---|
| `FOOD_KITCHEN` / `FOOD_STATION` | | | ✅ 订的工位 | | | | | `biz:receive` + 设备订阅 |
| `FOOD_QUEUE` | | | | ✅ | | | | `biz:receive` |
| `FOOD_TABLE` | ✅ 全店 | ✅ 全店 | | | ✅ 全店 | ✅ 本会话的单 / 桌 | | 店员 `biz:order:view`；顾客会话有效 |
| `FOOD_MENU` | ✅ 全店 | ✅ 全店 | | | ✅ 全店 | ✅ 全店 | | 同 `FOOD_TABLE` |
| `FOOD_NOTICE` | ✅ | ✅ | ✅ 工位 | | | | | `biz:receive` + 设备在册 |
| `FOOD_VOICE` | | | ✅ | | | | | `biz:receive` + 设备在册 |
| `FOOD_REMINDER` | ✅ | ✅ | ✅ 工位 | ✅ | | | | `biz:receive` + 设备在册 |
| `FOOD_STATION_CALL` | | | ✅ | | | | | `biz:receive` + 设备在册 |
| `FOOD_PICKUP_CALL` | ✅ | ✅ | | ✅ | | | | `biz:receive` + 设备在册 |
| `PRINT_JOB` | | | | | | | ✅ | 代理凭证 |
| `STORE_MESSAGE` | ✅ | ✅ | ✅ | ✅ | ✅ | | | 登录本店 |
| `MSG_UNREAD` | | | | | ✅ | | | 登录 |

**一条连接实际收什么** = 矩阵里该端代码那一列 ∩ 身份授权通过的 ∩ 请求体 `bizCodes`（可选，只能收窄）。生效的清单回在 `ready.bizCodes` 里。
**一条通知送给谁** = 业务代码那一行的端 ∩ 通知里可选的 `clientCodes`（只能收窄）∩ 主体 / 门店相同 ∩ 目标匹配（目标代码见 §2.3.4）。
矩阵外的组合：Ingest 拒收（发送方写了矩阵外的 `clientCodes`）、建连时剔除（端请求了矩阵外的业务），都记指标，AC13。

#### 2.3.4 目标代码（送给谁：粒度）

一条通知只有**一个目标**；要发给两种目标就发两条通知。目标永远在「主体 + 门店」之内（`STORE` 以外的目标也必须带 `storeNo`），不支持跨店、跨主体广播。

| 目标代码 | 粒度 | `target.values` | 匹配哪些连接 | 典型用途 |
|---|---|---|---|---|
| `STORE` | 门店**所有设备** | 空 | 本店所有连着、且端代码在该业务那一行的连接（可再用 `clientCodes` 收窄成「本店所有收银机」） | 全店刷新、全店广播消息 |
| `STORE_ANY` | 门店**任一台设备** | 空 | 同 `STORE` 的候选里**只一台**：MESSAGE 抢收件箱租约，抢到的那台收；TASK 不用它（TASK 本来就靠业务租约互斥） | 「外卖新单，任一台收银机播报一次」 |
| `DEVICE` | **特定设备** | 设备号 1–20 个 | 建连时核实过 `deviceNo` 的连接 | 指定那台收银机 / 厨显 / 打印代理 |
| `STATION` | 订了**特定工位**的设备 | 工位号 1–50 个 | 厨显连接里订阅工位与之相交的。MESSAGE 只给其中**一台**（抢收件箱租约），没订任何工位的厨显收不到；刷新类没报工位的仍按全店收 | 后厨刷新、工位提醒 |
| `USER` | **特定员工 / 用户** | 用户号 1–20 个 | 该用户登录的所有连接（不论设备） | 站内信未读、给某店员的消息 |
| `SESSION` | **特定顾客会话** | 会话号 1–20 个 | 顾客端连接 | 叫号到了、某人的车 |
| `REF` | **特定业务对象** | `CHECK:<no>`、`TABLE:<no>` 等 1–50 个 | 店员端：全店（再由端自己挑）；顾客端：授权范围（本会话的单 / 桌）与之相交的 | 桌面同步 |

粒度关系：`STORE` ⊇ `clientCodes` 收窄后的 `STORE` ⊇ `DEVICE`；`STORE_ANY` 是 `STORE` 候选里的一台。
每个业务代码在登记表里写明**允许的目标代码**（下表），发送方用了不允许的 → 接收接口回 `REJECTED(TARGET_NOT_ALLOWED)`。

| 业务代码 | 投递类 | 允许的目标 | 默认目标（发送方不写时） |
|---|---|---|---|
| `FOOD_KITCHEN`、`FOOD_STATION` | REFRESH | `STATION`、`STORE` | `STORE` |
| `FOOD_QUEUE` | REFRESH | `STORE` | `STORE` |
| `FOOD_TABLE` | REFRESH | `REF`、`STORE` | — （必填，`REF`） |
| `FOOD_MENU` | REFRESH | `STORE` | `STORE` |
| `FOOD_NOTICE` | TASK | `DEVICE`、`STATION`、`STORE` | `STORE` |
| `FOOD_VOICE` | TASK | `DEVICE` | — （必填） |
| `FOOD_REMINDER` | MESSAGE | `DEVICE`、`STATION`、`STORE_ANY` | — （必填） |
| `FOOD_STATION_CALL` | MESSAGE | `DEVICE` | — （必填） |
| `FOOD_PICKUP_CALL` | MESSAGE | `DEVICE`、`STORE` | — （必填） |
| `PRINT_JOB` | TASK | `DEVICE`（代理号） | — （必填） |
| `STORE_MESSAGE` | MESSAGE | `STORE`、`STORE_ANY`、`DEVICE`、`USER` | — （必填） |
| `MSG_UNREAD` | REFRESH | `USER` | — （必填） |
| `PAY_COLLECTION` | FEED | （保留，本期不经本模块） | — |

#### 2.3.5 发送信息格式（v1）

**MQ（默认）**：`MessageBroker.publish(BrokerMessage)`，信封字段：

| 字段 | 值 |
|---|---|
| `eventId` | `BizKey.next(EVENT)`（MQ 层去重用；**业务幂等看载荷里的 `noticeId`**） |
| `aggregateType` | `REALTIME_STORE` |
| `aggregateId` | `storeNo` |
| `eventType` | `REALTIME_NOTICE_REQUESTED` |
| `payload` | 下面的 JSON |

**载荷**（`RealtimeNotice` 的 JSON）：

```json
{
  "v": 1,
  "noticeId": "EV20261221000123:FOOD_TABLE",
  "bizCode": "FOOD_TABLE",
  "source": "FOOD",
  "entityNo": "E10001",
  "storeNo": "S10001",
  "target": {
    "kind": "REF",
    "values": ["CHECK:FC20261221001", "TABLE:A05"],
    "clientCodes": ["CASHIER_POS", "WAITER_POS", "CUSTOMER_H5", "CUSTOMER_MP"]
  },
  "payload": null,
  "occurredAt": "2026-12-21T10:00:00Z",
  "ttlSeconds": 600,
  "level": "NORMAL"
}
```

| 字段 | 必填 | 规则 |
|---|---|---|
| `v` | 是 | 固定 1；不认识的大版本回 `REJECTED(VERSION)` |
| `noticeId` | 是 | ≤ 64，`[A-Za-z0-9:_-]`；建议「来源事件号:业务代码[:目标]」，保证同一事实重投得到同一个 id |
| `bizCode` | 是 | 登记表里有 |
| `source` | 是 | 发送方域代码（`FOOD`、`PRINT`、`PAY`、`MSG`…），须与登记表里该业务的归属域一致，防止别的域冒发 |
| `entityNo`、`storeNo` | 是 | ≤ 32 |
| `target.kind` | 视业务 | 目标代码；不写取该业务的默认目标，没有默认则必填 |
| `target.values` | 视目标 | 见 §2.3.4 的个数上限；`STORE`/`STORE_ANY` 必须为空 |
| `target.clientCodes` | 否 | 只能是该业务那一行里的端代码；不写 = 那一行全部 |
| `payload` | 视类 | REFRESH / TASK 必须为 `null`；MESSAGE 按业务代码的载荷结构（下表），序列化后 ≤ 4 KB |
| `occurredAt` | 是 | 业务事实发生时刻（UTC）；端上新鲜度、语音 120 秒规则按它算 |
| `ttlSeconds` | 否 | 默认取登记表里该业务的值；MESSAGE 过期后不再推；上限 3600 |
| `level` | 否 | `NORMAL`（默认）/ `RING`（端上响铃，同 `PushPort.LEVEL_RING`） |

MESSAGE 类载荷结构（登记表里每个 MESSAGE 业务一份，接收时校验）：

| 业务代码 | 载荷 |
|---|---|
| `STORE_MESSAGE` | `{ "title": ≤40, "text": ≤200, "voiceText": ≤200 可选（有则端上播报）, "link": 应用内路径 可选, "refs": [] 可选 }` |
| `FOOD_REMINDER`、`FOOD_STATION_CALL`、`FOOD_PICKUP_CALL` | `{ "text": ≤255, "voiceText": ≤255 可选（有则念）, "eventType", "action", "audience", "targetRef", "callName": ≤64, "callNo": ≤16, "refs": [] }`，除 `text` 外都可选 |

**接收结果**：`ACCEPTED`；`DUPLICATE`（同 `noticeId` 已收过）；`REJECTED(reason)`，`reason` ∈
`UNKNOWN_BIZ`、`SOURCE_MISMATCH`、`TARGET_NOT_ALLOWED`、`TARGET_VALUES`、`CLIENT_NOT_ALLOWED`、`PAYLOAD_SHAPE`、`PAYLOAD_TOO_LARGE`、`EXPIRED`、`VERSION`、`FIELDS`（必填缺、`noticeId` 格式、编号超长、`level` 不认识）。
`source` 写 `*` 的业务（`STORE_MESSAGE`）任一域都可发。接收端对 `REJECTED` 记日志后确认（不重投），对异常（库不可用）抛出交给 MQ。

**到端上的帧**（由载荷换算，端不看 `target`）：REFRESH → `refresh{biz, refs|all}`（`refs` 取 `REF` 目标的 values，`STATION` 目标给 `stationNos`）；
TASK → `task{biz}`；MESSAGE → `message{biz, inboxNo, noticeId, occurredAt, level, …payload}`。

### 2.4 四种投递类

| 类 | 推什么 | 端收到后 | 丢了 / 断线怎么办 | 真源 | 适用 |
|---|---|---|---|---|---|
| `REFRESH` | `{biz, refs}`，不带业务数据 | 按 refs 拉视图（现有查询端点） | 连上与每 30 秒推 `all`；不重放 | 业务视图 | 状态同步 |
| `TASK` | `{biz, count?}` 唤醒 | 调该域现有 `claim` → 执行 → `acknowledge` | 连上与每 30 秒提醒；端上慢轮询兜底 | 业务方的租约表 | 已有租约的待办：通知待播、语音、打印 |
| `MESSAGE` | 内容本身，`id = inboxNo` | 执行（显示 / 播报）后调 `/realtime/ack` | 未 ack 的连上即重发、30 秒后重发；过期作废 | **本模块收件箱** `rt_inbox` | 没有业务表的通知消息 |
| `FEED` | 内容 + 签名游标 `id` | 直接用，按业务键去重 | `Last-Event-ID` 从业务日志续传；游标失效 `resync_required` | 业务方有序日志 | 收款播报（保留） |

判定新业务进哪一类：只是「某物变了」→ REFRESH；业务方已有带租约的待办表 → TASK；要送一段内容、业务方没有表、要至少一次 → MESSAGE；业务方有按序持久日志、端要逐条消费 → FEED。

为什么 REFRESH 不推内容：内容要做数据权限裁剪（顾客只能看自己的车）、版本乱序处理、帧大小控制——现成的视图端点都做了，推送层不碰业务数据就不必每种业务再做一遍。
为什么 TASK 不推内容：「SSE 收到」不等于「领到」，两台设备同时收到同一条就会双播 / 双打；租约是唯一的互斥点，推送只叫醒。

### 2.5 确认与至少一次

**SSE 层本身不保证送达**，至少一次在两处：

```
TASK（业务表）：生成（唯一键防重投）→ 发 TASK → 设备 claim（30s 租约 + leaseToken）→ 执行 → acknowledge(leaseToken, result) → DONE
                 租约过期未确认 → 再被领 = 至少一次                                        （P4、工位语音、打印都已是这个形状）

MESSAGE（收件箱）：Ingest 落 rt_inbox（noticeId + 目标唯一）→ 推给目标连接，记 delivered_to / lease_until（30s）
                 → 端执行后 POST /realtime/ack {inboxNo, result} → ACKED
                 租约到期未 ack：目标是「任一台」就改推另一台在线的，「每一台」就同一台重推；过期 → EXPIRED
```

`rt_inbox`（服务库 `n_service`，§8 Q5）：

| 列 | 说明 |
|---|---|
| `inbox_no` | 主键业务号，帧 `id` 用它 |
| `notice_id` + `target_key` | 唯一：同一通知同一目标只一行（重投幂等） |
| `biz_code`、`entity_no`、`store_no` | 路由用 |
| `target_kind` / `target_ref` | `DEVICE`/设备号、`USER`/用户号、`ANY_OF`/端代码（任一台）、`EACH_OF`/端代码（每一台，按在线设备展开成多行） |
| `payload` | JSON ≤ 4 KB |
| `status` | `PENDING` → `DELIVERED`（已推、租约中）→ `ACKED` / `EXPIRED` |
| `delivered_device_no`、`lease_until`、`attempts` | 租约与重推计数 |
| `result` | `PLAYED` / `SHOWN` / `SKIPPED_STALE` / `FAILED` |
| `expires_at` | 默认发生后 10 分钟（与 P4 一致），可按业务代码配 |

端上 SDK 统一的规则（不靠各页面自觉）：
1. **去重**：按业务键（`inboxNo` / `deliveryNo` / `attemptNo` / `payOrderNo`）在内存保留最近 200 条，重复的直接 ack 原结果、不再执行。
2. **新鲜度**：语音只播发生后 120 秒内的（对照 Pocket `freshMs`）；过了的 ack `SKIPPED_STALE`，不静默丢。
3. **重放不播**：FEED 重放（`resume=replay`）只刷新列表、不播报（照 Pocket 现行规则）。
4. **执行完才 ack**：崩在中间就等租约过期再送——宁可多播一次，不漏。打印的「已提交未回执」沿用代理本地库 `LocalDispatchStore` 的恢复，不改。

P4 门店通知、工位语音 2026-12-23 起改投收件箱（`FOOD_REMINDER`、`FOOD_STATION_CALL`），旧的 TASK 与领取接口留到 Pocket 换完再删，新旧两边抢同一行租约。业务不碰 `realtime.core`，经 `realtime-api` 的 `RealtimeMailbox` 投递、领取、撤回。详见 [TDD-餐饮外带叫号与播报改用收件箱](TDD-餐饮外带叫号与播报改用收件箱.md)。

### 2.6 断线补齐

| 类 | 机制 |
|---|---|
| REFRESH | 连上推 `ready` + 每个业务 `refresh{all:true}`；兜底每 30 秒再推；帧 `id` 只放连接内序号（诊断用），回传的 `Last-Event-ID` 忽略 |
| TASK | 连上与每 30 秒对每个 TASK 业务推一次 `task`（可带待领条数，由业务方 `RealtimeAuthorizer.pending()` 给，可不给）；端收到就 claim，领空即止 |
| MESSAGE | 连上即把该身份名下 `PENDING`/租约已过的 `DELIVERED` 重推；不靠 `Last-Event-ID`（真源在表） |
| FEED | 帧 `id` = 签名游标；一条连接多个 FEED 时 `id` 是所有游标的合并签名串（只在 FEED 帧上更新）；失效回 `resync_required` 关流 |

fetch / 小程序没有原生 `Last-Event-ID`，由 SDK 记住最后一个 `id`、重连时放进请求头。

### 2.7 多实例

- 连接只在被连上的实例内存里，**不需要粘性会话**：任何实例都能服务任何连接，重连到别的实例只是多一次全量。
- 接收即扇出：每个实例一条广播订阅 `realtime-fanout`，各自校验、去重，只投本地匹配的连接（实现时由原「普通订阅 + 广播」两跳收成一跳，§2.2）。
  MESSAGE：每个实例都去落收件箱，唯一键挡掉重复；「任一台」各实例抢同一行的租约（条件更新、0 行让出，同 P4），抢到的那个实例推。
- 广播丢了：REFRESH / TASK 靠 30 秒兜底；MESSAGE 靠收件箱租约到期重推。
- 量级：每次业务提交 ≤ 1–3 条通知 × 实例数；单店高峰估 10 单/分钟 × 每单约 10 次变化 × 1000 店 ≈ 1700 条/秒 × 实例数，RabbitMQ fanout 足够；
  到瓶颈时改为按门店哈希的 routing key、实例只绑有连接的门店（预留）。
- 没配真 MQ：打开模块后走进程内替身，**只支持单实例**（启动记 warn）；多实例必须先切 `shop.events.transport=rabbitmq`（同 E-1）。
- 解掉 E-1 的后半句：网关侧不再有自己的进程内刷新器，餐饮信号经统一发送接口走 MQ，所有实例同一条路。

### 2.8 连接内的处理

- **扇出线程只入队**：过滤 + `offer` 到连接队列，绝不 `send`（解 §1.5-1）。
- **每连接一个有界队列**（默认 64）+ 一个虚拟线程写出（收款播报验证过的做法）。队满或单次写超过 5 秒 → 断开，端重连后补齐。
- **合并**：同一连接 200 ms 内同业务的 REFRESH 合并成一帧（refs 取并集，超过 50 个直接改 `all`）；已排队未写的 `all` 吸收其后同业务信号；TASK 同业务只留一帧。MESSAGE 不合并。
- **兜底 ticker 每实例一个**，按（主体, 门店, 身份）分组批量重核验（解 §1.5-2）。
- **重核验**（每 30 秒）：Bearer 会话还在、店还可访问、业务权限还在；设备在册在用；顾客会话没撤没过期。失败发 `access_revoked` 后关流。

### 2.9 鉴权

全部沿用主程序现有过滤链（与 `/biz/payment/events`、餐饮流相同）：

| 端 | 身份 | 业务授权（能收哪些、范围是什么） |
|---|---|---|
| 店员端（POS、厨显、叫号屏、商家 App） | `Authorization: Bearer` + `X-Store-No`，`TokenStore` + `BizContext` | 各归属域在本进程注册 `RealtimeAuthorizer` bean：餐饮复用 `FoodKdsService.authorize`（设备在册、订阅工位）与 P4 设备核对；权限码见路由矩阵 |
| 顾客端 | `X-Food-Session` 头 + body `sessionNo`（+ 可选会员 Bearer） | 餐饮复用 `FoodTableViewService.customerAccess` |
| 打印代理 | 打印设备协议现有凭证 | 打印复用设备协议认证 |

重核验每 30 秒一轮（§2.8），失败发 `access_revoked` 后关流。令牌只走请求头；**不用 `EventSource`**（带不了头），统一 POST + 流式读取；新端点拒绝任何查询串（AC12）。
店端重核时设备也按现状再核一次：停用即断开，厨显改订的工位从此生效。顾客端除 30 秒一轮外，收到的信号里带了还没认领的对象（刚入桌挂上的预点单）时立刻重核，
此后只按单号发的刷新马上收得到。

**收银员、服务员的 `biz:receive`（12-22 本机实测，部署时处理）**

判权有两条来源，结论不同：

| 主体 | 角色来源 | 收银员实测 |
|---|---|---|
| 老主体（`mch_role_local` 没有登记） | 共用预置角色 `mch_role.entity_no='*'` | `CLERK`、`MANAGER` 本来就有 `biz:receive`：建连、P4 领取都通过，**不用处理** |
| 新主体（登记在 `mch_role_local`） | 角色模板投影的 `@SYSTEM` 角色（`n_base/V7__role_catalog.sql`） | 模板 `CLERK` 只有 `biz:order:create`、`pay:cash:receive`、`pos:shift:own`：建连、P4 领取、看桌台、看预点单都回 `70006` |

**建议：加授权，不换权限码，不改代码。** 部署时在运营端「角色模板」新建并发布两个餐饮角色，由商家授给对应员工；**不改通用 `CLERK` 模板**：

| 模板 | 权限码 |
|---|---|
| 餐饮收银员 | `CLERK` 现有三项 + `biz:order:view`、`biz:verify`、`biz:receive` |
| 餐饮服务员 | `biz:order:view`、`biz:verify`、`biz:receive` |

- 理由一：新主体的收银员连桌台、预点单都看不到（缺 `biz:order:view`、`biz:verify`），只给实时端点换码，点餐仍用不了，反正要给餐饮配角色。
- 理由二：换码要一起改建连与确认、`RealtimeAccess` 重核、P4 领取与确认、工位语音、设备列表，加上后厨那组同码接口，Pocket 也要跟着核对。
- 理由三：`biz:receive` 还管到货登记、分拣和线下收款确认（`/biz/order/{no}/confirm-offline-pay`），所以只给餐饮角色，不放进零售也在用的 `CLERK`。
- 要走模板发布流程：判权按角色版本缓存，直接插权限行不升版本不生效（实测）。
- 部署前只读核对：`SELECT entity_no FROM mch_role_local`，列出的餐饮主体才需要授新角色。

### 2.10 帧协议（v1）与三端接法

```
event: ready
data: {"v":1,"connectionId":"RC…","clientCode":"WAITER_POS","serverNow":1766300000000,"heartbeatSec":15,
       "maxAgeSec":1800,"bizCodes":["FOOD_TABLE","FOOD_NOTICE","STORE_MESSAGE"],"resume":"live"}

event: refresh
id: 17
data: {"v":1,"biz":"FOOD_TABLE","refs":["CHECK:FC123","TABLE:A05"]}

event: refresh
data: {"v":1,"biz":"FOOD_TABLE","all":true}

event: task
data: {"v":1,"biz":"FOOD_NOTICE","count":2}

event: message
id: RI20261221000123
data: {"v":1,"biz":"STORE_MESSAGE","inboxNo":"RI20261221000123","occurredAt":1766299990000,
       "title":"外卖新单","text":"美团 #18 新订单","voice":true,"level":"RING"}

event: feed
id: <签名游标>
data: {"v":1,"biz":"PAY_COLLECTION", …}

event: access_revoked | resync_required | server_closing
data: {"v":1,"retryAfterMs":3200}

: hb
```

- 每帧 `data` 一行 JSON；未知 `event` 与字段一律忽略；`v` 变大版本才换。
- `server_closing`：实例优雅停机时发，带 0–5 秒随机建议延迟，避免所有端同时打到剩下的实例。
- `maxAgeSec`：到点服务端主动收尾，端立即重连——让连接在实例间重新分布并强制重新鉴权。

**端点**（全部 `produces = text/event-stream`，参数在 body）：

| 端点 | 端代码 | body | 状态 |
|---|---|---|---|
| `POST /biz/realtime/stream` | `CASHIER_POS`、`WAITER_POS`、`KDS`、`CALL_SCREEN`、`MERCHANT_APP` | `{clientCode, deviceNo?, bizCodes?[]}`；门店由 `X-Store-No` 定；`@perm.canBiz(biz:receive)` | 第一步已实现 |
| `POST /biz/realtime/ack` | 同上 | `{acks:[{inboxNo, result}]}`（≤ 50，`result` ∈ PLAYED/SHOWN/SKIPPED_STALE/FAILED）；回 `{acked}` | 第一步已实现 |
| `POST /biz/realtime/inbox/claim`（回 JSON，不是流） | 同上 | `{clientCode, deviceNo?, bizCodes[]}`（1～20 个，必填）；回 `{messages:[…]}`，每条与 `message` 帧相同，一次最多 10 条、租约 30 秒。推送连不上时用 | 2026-12-23 已实现 |
| `POST /mp/realtime/stream`、`/mp/realtime/ack` | `CUSTOMER_H5`、`CUSTOMER_MP` | `{clientCode, sessionNo, bizCodes?[]}` | 第二步（顾客会话核对由餐饮授权给） |
| `POST /device/realtime/v1/stream` | `PRINT_AGENT` | `{sessionEpoch}` | 打印接入时 |

**错误与 `Accept`**：拒绝一律回业务码（`10403` 端 / 设备 / 会话不对，`10404` 模块没开，`10400` 参数，`10505` 连接数满），HTTP 200 + JSON。
端上要写 `Accept: text/event-stream, application/json`，按响应的 `Content-Type` 判断是流还是错误；只写 `text/event-stream` 时统一错误处理写不出 JSON，
会得到 HTTP 500 空内容（现有餐饮流同样如此）。收到 `10403` 不要自动重连。

**三端接法**：

| 端 | 读流 | 要点 |
|---|---|---|
| Pocket（收银 / 服务员 POS） | OkHttp，现成 `EventStreamClient` 加 POST 支持 | `readTimeout` 45 秒 = 3 次心跳；前后台切换断开 / 重连（照 `PaymentEventsFeed`）；Pocket 在另一个仓库，另开会话改 |
| b-app | H5：`fetch` + `ReadableStream`；App（plus）：**待验证**（`plus.net.XMLHttpRequest` readyState 3 增量读，或原生插件） | App 端读不了增量就退回「TASK 慢轮询 + 前台 10 秒拉视图」，不阻塞别的端 |
| 顾客 H5 | `fetch` + `ReadableStream` + `TextDecoder` | **必须带 `Accept: text/event-stream`**（§1.5-4）；iOS Safari 切后台会断流 → `visibilitychange` 回前台立即重连；页面卸载 `AbortController` 关流 |
| 微信小程序 | `wx.request({enableChunked:true, responseType:'arraybuffer'})` + `onChunkReceived`（基础库 ≥ 2.20.2） | ① 没有 `TextDecoder`：SDK 自带 UTF-8 增量解码（处理跨块多字节）；② 请求有总超时（`networkTimeout.request` 默认 60 秒）→ 服务端对 `CUSTOMER_MP` 用 `mp-max-age-seconds=55` 主动收尾，端无缝重连，等于 55 秒一轮的长轮询，靠「连上即全量」不丢；③ 切后台约 5 秒网络挂起 → `onShow` 重连；④ 真机与开发者工具分块行为不同，以真机为准 |
| 打印代理 | `java.net.http.HttpClient` + `BodyHandlers.ofLines()` | 只唤醒 `loop.tick`；15 秒定时保留（心跳还承担租约续期与撤销下发） |

共用 SDK `packages/shared/src/net/realtime-client.ts`（b-app、c-app 共用，按 `uniPlatform` 选 fetch / chunked 两种传输）：

```ts
// c-app 同桌页
const rt = openRealtime({
  path: "/mp/realtime/stream",
  body: { clientCode: isMp ? "CUSTOMER_MP" : "CUSTOMER_H5", sessionNo },
  headers: () => ({ "X-Food-Session": session.token }),
  onReady: () => reloadTableView(),                         // 连上 = 全量
  on: { refresh: (f) => (f.all ? reloadTableView() : reloadRefs(f.refs)) },
  onRevoked: () => goToRescan(),                            // 会话撤了：不重连
});
onUnload(() => rt.close());

// b-app 作为服务员 POS
openRealtime({
  path: "/biz/realtime/stream",
  body: { clientCode: "WAITER_POS", deviceNo },
  on: {
    refresh: (f) => tables.refresh(f.refs, f.all),
    task: (f) => f.biz === "FOOD_NOTICE" && noticeWorker.wake(),       // claim → 播报 → acknowledge，按 deliveryNo 去重
    message: async (m) => { await speakOrShow(m); return "PLAYED"; }, // SDK 收到返回值后自动 ack
  },
});
```

SDK 负责：单行 / 多行 data 解析、注释帧当心跳、45 秒无字节判死重连、退避 1/2/5/10/15 秒 ±20% 抖动、记最后 `id` 并重连时带 `Last-Event-ID`、
MESSAGE 去重与自动 ack、`access_revoked` 不重连（交登录失效处理）、`resync_required` 清游标后重连、`server_closing` 按建议延迟重连。

### 2.11 迁移与兼容

| 旧端点 | 调用方（12-21 查） | 处理 |
|---|---|---|
| `GET /biz/x/food/kitchen-stream` | 无仓内端；厨显未落地 | S3 改为模块适配器（订 `FOOD_KITCHEN/STATION/QUEUE`，按旧帧 `refresh{kind, stationNos}` 输出）；厨显落地直接用新端点；确认无调用方后退役 |
| `POST /mp/x/food/table/stream`、`/biz/x/food/check/stream` | 无（b-app、c-app 无餐饮页，Pocket 未用） | 建议前端接新端点后**直接删**（§8 Q6），不做适配器 |
| `GET /biz/payment/events` | **Pocket 在用**；正式环境收款播报 | 端点、帧、读回执表的方式都不变；只把它的连接写出类抽到模块里共用（S1）。登记 `PAY_COLLECTION` 代码占位；并进统一连接要 Pocket 先改，留到 Pocket 有排期时 |
| `GET /ops/stream` | ops-web | **不迁**：另一档、另一前端，服务端轮询别的进程写的 job 库 |
| P4 `notice/claim`、`acknowledge`；工位 `voice:claim`；`/device/print/v1/*` | Pocket、打印代理 | 契约不变；只多了唤醒。端上慢轮询节奏：连着时通知 / 语音降到 60 秒，打印 15 秒不变 |
| 餐饮 `FoodDeviceRefresh` | 餐饮内部 | 接口保留（餐饮代码不用改调用处），实现换成「转 `RealtimeNotice` 交 `RealtimeNotifier`」；`InProcess/BrokerFoodDeviceRefresh` 在 S3 退役 |

Pocket 是 API 调用方：12-21 在 `~/work/ai/pocket` 搜过 `kitchen-stream`、`check/stream`、`notice/claim`、`voice:claim`、`device/print`——都没命中；只命中 `payment/events`。退役任何旧端点前须再搜一次。

### 2.12 心跳、超时、网关与资源

| 层 | 设置 | 原因 |
|---|---|---|
| 应用 | 注释帧 `: hb` 每 15 秒；响应头 `Cache-Control: no-cache, no-transform`、`X-Accel-Buffering: no`、`Content-Type: text/event-stream;charset=UTF-8` | 照收款播报已上线的做法 |
| Spring | `SseEmitter(maxAge)` 显式超时 | 不依赖容器默认值 |
| Tomcat | NIO 异步：空闲连接不占工作线程；`server.tomcat.max-connections` 默认 8192 需 ≥ `shop.realtime.max-connections` + 普通请求 | 5000 连接 × 约 30–50 KB ≈ 250 MB 上限，S2 压测核实 |
| 本仓过滤器 | `MediaHostRewriteFilter` 按 `Accept` 放行 SSE；网关 `HttpProxyInvoker` 不代理 SSE | 端必带 `Accept`；推送端点不能经网关代理转发，只在主程序本进程处理 |
| nginx | `/biz/realtime/`、`/mp/realtime/`、`/device/realtime/` 单独 `location`：`proxy_http_version 1.1`、`Connection ""`、`proxy_buffering off`、`proxy_cache off`、`proxy_read_timeout 300s`、`gzip off` | `www.hxmall.top.conf` 已有两段照此写 |
| 云负载均衡 / CDN | 空闲超时 ≥ 60 秒；推送路径不走 CDN | 15 秒心跳覆盖 |

### 2.13 契约变更

- **端点**：第一步 2 个（`/biz/realtime/stream`、`/biz/realtime/ack`）；顾客端、打印代理入口随后续步骤。旧端点不变。
- **MQ**：事件类型 `REALTIME_NOTICE_REQUESTED`（业务 → 模块）；订阅只有 `realtime-fanout`（广播，载荷即通知本身）。
- **库表**：`rt_inbox`（MESSAGE 类）：设计 DDL 在 `12-n_service.sql`，物理迁移与 `notify_*` 一样先落主序列 `V776__realtime_inbox.sql`（漂移白名单登记「尚未实施」），Mapper 绑通知句柄（服务库）；`noticeId` 幂等用收件箱唯一键 + 进程内短期缓存，不另建表。不动交易库。
- **权限码**：无新增（复用 `biz:receive`、`biz:order:view`）。**i18n**：无新增（错误码沿用）。
- **配置项** `shop.realtime.*`：

| 键 | 默认 | 说明 |
|---|---|---|
| `enabled` | `false` | 默认关：发送工具不发、MQ 不订阅、建连 404；`SHOP_REALTIME_ENABLED=true` 打开 |
| `heartbeat-seconds` | 15 | |
| `fallback-seconds` | 30 | 兜底：重核验、REFRESH 全量、TASK 提醒、收件箱重推与过期 |
| `queue-capacity` / `write-timeout-ms` | 64 / 5000 | 队满或写超时断开 |
| `max-connections` / `max-per-identity` | 5000 / 4 | 超出回 503 / 踢掉同一身份最早一条 |
| `message-lease-seconds` | 30 | MESSAGE 推出后等确认的租约；有效期按业务代码取登记表（`STORE_MESSAGE` 600 秒） |

原方案的 `client.transport`、`client.base-url`、`client.http-retries`（多种投递）随「只走 MQ」取消；`max-age-seconds`、`coalesce-ms`（200 ms 时间窗合并）本步未做：
合并改为「队列里已有同业务的全量刷新 / 任务提醒就不再入队」，按时长强制重连留到前端 SDK 一起做。

### 2.14 与触达中台的关系（预留，不首批做）

实时通道只对**在线的**端有效。将来 `NotificationConsumer` 的场景路由（`msg_scene_channel`）可加一种通道 `REALTIME`：
「B 端新订单」先看商家 App 是否在线（模块提供 `isOnline(entity, store, clientCode)`），在线发 `STORE_MESSAGE`，不在线再走个推 `PushPort`。
这需要场景码与业务代码的对照，届时在登记表里加一栏 `scenes[]`。

### 2.15 模块设计与分阶段

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/notify-realtime/{realtime-api,realtime-core}` | §2.1；MQ 发送工具、MQ 接收、路由、连接、收件箱 |
| 新增 | `realtime-api/src/main/resources/realtime-registry.json` + `RealtimeRegistryTest` | §2.3 唯一声明处 |
| 新增（不移动） | `realtime-core` 的 `RealtimeConnection` 照 `PaymentCollectionStream.Connection` 写 | 收款播报本期不动（§9 第一步）；跑稳后另起一步让它改引用 |
| 新增 | 餐饮 `food-web/.../realtime/FoodRealtimeAuthorizer` | 授权 `FOOD_*` |
| 修改 | 餐饮 `FoodDeviceRefresh` 实现 | 改为经 `RealtimeNotifier` 发 MQ |
| 修改 | `FoodNoticeServiceImpl.ingest`、工位语音生成处 | 生成后发 TASK |
| 新增 / 修改 | 打印 `PrintRealtimeAuthorizer`；attempt 可领处发 `PRINT_JOB`；`print-agent` 开流收唤醒 | |
| 新增 | `packages/shared/src/net/realtime-client.ts` + 单测 | §2.10 |
| 修改 | `deploy/**/nginx` | §2.12 |

| 阶段 | 内容 | 前置 | 交付判据 |
|---|---|---|---|
| **S0 验证**（不改契约） | 小程序真机 `enableChunked` 长连 + 55 秒收尾重连；b-app App 端能否增量读；nginx / 腾讯云 CLB 实测缓冲与空闲超时；用现成 `check/stream` 当被测端点；**核对各环境是否已配 RabbitMQ**（决定各环境默认走哪种投递） | 无 | 一页验证记录 |
| **S1 骨架**（已做，只走 MQ） | `realtime-api` + `realtime-core`；MQ 发送与接收；登记表与守卫测试；接收 → 路由 → Hub → 连接；`/biz/realtime/stream` | — | AC6（回环）、AC7、AC8、AC9、AC13 |
| **S2 餐饮 REFRESH** | `FOOD_TABLE`、`FOOD_KITCHEN/STATION/QUEUE`；`FoodDeviceRefresh` 改道；压测连接数 | S1 | AC1、AC4 |
| **S3 TASK 与旧流** | `FOOD_NOTICE`、`FOOD_VOICE`；kitchen-stream 适配器；P3 两条旧流删（按 Q6） | S2 | AC2、AC3、AC11 |
| **S4 前端与多实例** | `realtime-client.ts`；c-app 同桌页、b-app 接入；Pocket 另开会话接入；两实例联调 | S1 | 三端真机走通 AC1/AC2/AC4；AC6 |
| **S5 MESSAGE 与打印** | `rt_inbox`、ack 端点、`STORE_MESSAGE`（已随 S1 做）；`/device/realtime/v1/stream` + `PRINT_JOB` | S1 | AC10（已做）、AC5 |
| 可选 | `MSG_UNREAD` 替 b-app 未读轮询；触达中台 `REALTIME` 通道 | S1 | — |

---
## §3 选型（L4）

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| A. **SSE（POST + 流式读取），基于现有实现扩展；统一发送 / 接收接口，MQ 首选兼 HTTP / service；MQ 广播扇出；收件箱 / 业务租约** | 纯 HTTP，过现有 nginx / CLB / 鉴权过滤器；仓里已有四处上线经验与两份客户端，连接写出直接复用收款播报已上线的类；单向足够（上行本来就是普通 POST）；三种投递收敛到一个接收接口，没配 MQ 的环境也能用 | 小程序要分块请求且有总超时；`EventSource` 带不了头要自写客户端；没 MQ 时只支持单实例 | ✅ 采用 |
| B. WebSocket | 双向；小程序原生 `wx.connectSocket`、无总超时 | 要改 nginx Upgrade、CLB 监听、握手鉴权；双向用不到却要自定应用层协议、ack、重连；仓里零经验 | ❌ |
| C. MQTT（自建 broker / 云 IoT） | 设备场景成熟、QoS1、离线保留 | 多一个有状态中间件与鉴权体系；浏览器要 MQTT over WebSocket；QoS 到达≠执行成功，仍要业务 ack | ❌ |
| D. 推送放进 `shop-notify` jar | 少一个模块 | `shop-notify` 定位是无状态通道适配器 | ❌ 作为触达中台的兄弟模块 |
| E. 统一一张 delivery 表收编 P4 / 语音 / 打印 | 一套 ack | 跨行业库 / 打印库；与已上线租约重复 | ❌ 本期 |
| F. 业务方直接发广播（一跳） | 少一跳 | 广播不持久、不能竞争消费，做不了幂等与收件箱 | ❌ |
| G. 只走 MQ | 一条路、测试最少 | 没配 MQ 的环境（本机、部分测试环境）收不到推送 | ✅ 12-21 实现中用户定「先简化，只支持 MQ」；HTTP / service 需要时再加 |
| H. 维持各域各写 SSE | 零改动 | §1.5 的问题要改三遍；连接数随功能线性涨 | ❌ |

不可逆部分（「不引入 WebSocket / MQTT；实时推送统一为 SSE；业务方只经统一发送接口投递」）确认后写入 ADR。

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 环境没配 RabbitMQ | 那个环境收不到任何实时推送 | 启动记 warn；端上照常有连上全量与 30 秒兜底；要实时就先切 MQ（与 E-1 同一件事） |
| MQ 短时不可用 | 新通知进不来 | 业务提交不受影响；REFRESH 靠 30 秒兜底，TASK 靠业务租约表与端上慢轮询；MESSAGE 若要零丢失由业务方走发件箱 |
| 小程序分块请求真机不稳 / 总超时 | 顾客端刷新变慢 | S0 先验；55 秒主动收尾；最坏退回前台 10 秒轮询视图 |
| b-app App 端读不了增量 | b-app 作为 POS 时收不到推送 | S0 先验；Pocket 是主力 POS 不受影响；退回 TASK 慢轮询 |
| 抽收款播报的连接类时改坏线上播报 | 正式环境收款不出声 | 本期不抽（照写一份）；以后抽时只搬不改行为、以现有收款流测试与沙箱真机为基线、单独一次提交 |
| 广播丢信号 | 别的实例晚 ≤ 30 秒 | 兜底 + TASK / MESSAGE 真源在表 |
| 连接风暴（发布、实例重启） | 实例被打满 | `server_closing` 抖动、端退避抖动、单实例上限 + 503 |
| 双播 / 双打 | 顾客体验、纸张 | 只有租约能领；端上按业务键去重；打印沿用代理本地恢复 |
| 登记表与代码漂移 | 路由静默失效 | `RealtimeRegistryTest`：JSON ↔ 常量逐条一致、每个业务代码有归属域的 Authorizer、矩阵每格有测试覆盖 |
| 令牌过期但连接还开着 | 越权读信号 | 30 秒重核验 + `maxAge` 强制重连；REFRESH / TASK 不带业务数据 |

---
## §5 对账三 · 实现 → 需求（第一步已跑的填真实输出；其余为后续步骤的测试计划）

| AC | 测试 | 跑过（12-21） | 有效性说明 |
|---|---|---|---|
| AC1 | `FoodRealtimeTest#refreshIsMirroredToRealtime`（`TABLE` 信号 → `FOOD_TABLE`、按 refs）；`RealtimeHubTest#targets`（POS 连接收到带 refs 的 refresh） | ✅ | 12-22 整机实连：开台、入桌、清台后 1.5 秒内收到（进程内替身） |
| AC2 | `FoodNoticeServiceTest#newDeliveriesWakeTheirTargetsThroughRealtime`（任一收银机 → `STORE`+`CASHIER_POS`；指定点单屏 → `DEVICE`；重投不再唤醒）；`FoodStationRuntimePersistenceTest#voiceCommandWakesTheDeviceThroughRealtime`（`FOOD_VOICE` → 那台厨显） | ✅ | claim / acknowledge 契约未动，原测试照绿；12-22 整机实连：开台 → `task{FOOD_NOTICE}` → 领取 → `DONE/PLAYED`，再领为空 |
| AC3 | `RealtimeHubTest#openSendsReadyAndCatchUp`（ready + REFRESH 全量 + TASK 提醒）、`#storeEachGoesToEveryDevice`（有效期内新连上的设备补到 MESSAGE） | ✅ | 断言帧名与载荷逐字段 |
| AC4 | `RealtimeHubTest#customerScope`（顾客只收自己 refs；重核给新范围即生效；会话失效 `access_revoked`）；`FoodRealtimeTest#sessionVerifier`、`#authorizer` | ✅ | 端点本身（`MpRealtimeController`）12-22 整机实连：入桌、离桌、凭证不对都符合；补 `#customerScopeFollowsJoin` |
| AC5 | （打印接入时） | — | |
| AC6 | `RealtimeMqPathTest#endToEnd`：两个 Hub 各订一份广播、共用一个收件箱；两实例上的连接都收到刷新，「任一台」只一个实例推出 | ✅ | 中间件是进程内回环桩，**真 RabbitMQ 两实例未跑**（本机无 RabbitMQ） |
| AC7 | `RealtimeMqPathTest#inProcessStandIn`（开了没真 MQ 经替身走通；没开不发不收）；`MqRealtimeNotifierTest#publishes`（信封、载荷读回）/`#neverThrows`（不合格丢弃、没 MQ、MQ 抛错、null 都不抛）；`RealtimeMqPathTest#dedupAndReject`（同 `noticeId` 第二次 DUPLICATE、冒发 SOURCE_MISMATCH）/`#unreadablePayload` | ✅ | |
| AC8 | `ArchitectureTest#businessSendsThroughRealtimeApiOnly`、`#realtimeDoesNotDependOnBusiness`；`topLevelPackagesMustBeRegistered` 登记 `realtime` | 见下 | |
| AC9 | `RealtimeHubTest#slowConnectionIsDropped`：写出卡住、队满即断开，另一条连接 11 帧照收 | ✅ | |
| AC10 | `RealtimeHubTest#storeAnyGoesToOne`（确认后不再推）、`#deviceRedeliversAfterLease`（租约到期重推、只推那台） | ✅ | 收件箱用 H2（MySQL 模式）+ 真 MyBatis-Plus Mapper；过期作废只经 `expire()` 的 SQL，未单测 |
| AC11 | `FoodRealtimeTest#disabledModuleChangesNothing`（模块关：不发、原刷新器照收）；厨显流、`FoodTableSyncTest` 等 food-web 原有 283 个照绿 | ✅ | |
| AC12 | 建连与确认只收 POST + body，令牌只在头里（端点签名决定）；`BizEndpointPermTest` 登记 `biz:receive` | 见下 | 未单独写「拒查询串」测试 |
| AC13 | `RealtimeRegistryTest`（常量 ↔ JSON、矩阵只用登记过的代码、各端那一列）；`RealtimeNoticeRulesTest`（每个拒收原因一条） | ✅ | |

其余：`RealtimeHubTest#targets`（门店 / 设备 / 工位 / 业务对象 / 端代码收窄，别的店与没订的端不推）、`#revoked`（重核不过推 `access_revoked` 后关流）、`#evictsOldestOfSameIdentity`。
`RealtimeAccessTest`（12-22）：厨显改订工位重核后生效；设备停用、登录失效重核不过。
`realtime-api` 9 个、`realtime-core` 16 个测试全绿；餐饮 api 51、core 896（68 个缺库跳过）、web 289 全绿（12-22）。

**整机实连（12-22，本机）**：`food-embedded` 主程序 + 一次性 MySQL 9.7（主库、行业库、服务库三个库），`SHOP_REALTIME_ENABLED=true`，进程内 MQ 替身，`curl -N` 连接。

| 场景 | 结果 |
|---|---|
| 收银、点单屏、顾客端同时建连 | 各自 `ready` + 全量刷新；店端另有任务提醒 |
| 店员开台 | 收银、点单屏收到 `refresh{refs:[CHECK]}`；按规则生成 P4 待播，只有收银收到 `task`，点单屏没有 |
| P4 领取、确认 | 领到 1 条 → `PLAYED` → `DONE`；再领为空 |
| 店员确认入桌，随后清台 | 顾客端两次都即时收到（第二次只带单号，修复前收不到） |
| 收件箱消息（直接插 `rt_inbox` 一行，目前没有业务发 `STORE_MESSAGE`） | 收到 `message`；`/biz/realtime/ack` 后 `ACKED/SHOWN`；重复确认不改结果 |
| 同一设备第 5 条连接 | 最早一条收到 `replaced` 后断开 |
| 顾客离桌、设备停用 | 30 秒内 `access_revoked` 后断开 |
| 设备类型不符、设备不存在、凭证不对、顾客要通知业务 | `10403` |

实连发现并修复：① 拒绝时抛 `ResponseStatusException`，统一错误处理不认，变成 `10500` 并刷错误堆栈 → 改业务异常；② 店端重核漏了设备，停用后连接还活着；
③ 顾客刚入桌到下一轮兜底之间，只按单号发的刷新收不到；④ 餐饮主程序起不来（不是本模块引入）：`03fbf4d03` 订单改名时误改了冻结的餐饮 `V1` 脚本与 `FoodSchemaValidator` 的一个列名，
已还原，与 166 登记的迁移校验和一致，原来一直红的 2 个 `FoodSchemaValidatorTest` 转绿。
仍未验证：真 RabbitMQ、两实例。
shop-app（MySQL 本机测试库）：`BizEndpointPermTest` 13/13、`ControllerProfileTest` 2/2 绿；`ArchitectureTest` 新增两条与顶层包登记通过；`MapperSmokeTest` 里 `RtInboxMapper` 在真表上查询通过；主程序上下文在模块默认关时起得来。
同批 arch 测试另有既有失败（与本模块无关，报告里不含 realtime）：`ArchitectureTest` 的 paybridge Port 包位置、跨域依赖、`OnlinePaymentService` 命名三条；`MapperSmokeTest` 的 `prn_device_log` 缺表与 topic 两列；`DesignTableNameTest`（fnb_notice_* 等）；`BizKeyConventionTest`（ActivityOrderQuota）；`ConditionalBeanWiringTest`（AcquiringRefundPort）；`TableHasProducerTest` 等。

## §6 对账二 · 设计 → 实现

与 §9 第一步确认单的出入（均因 12-21 用户「先简化，只支持 MQ」或实现时收窄）：

| 确认单 | 实现 | 原因 |
|---|---|---|
| `realtime-api` / `realtime-client` / `realtime-core` 三个子模块 | 两个：`realtime-api`（含 MQ 发送工具）、`realtime-core` | 只走 MQ，`realtime-client` 无用 |
| `RealtimeReceiver` 接口 + HTTP / service 适配器、`LocalRealtimeNotifier`、`RealtimeInternalController` | 无；接收只有 `RealtimeMqReceiver` → `RealtimeIngest` | 只走 MQ |
| 订阅 `realtime-ingest`（普通）+ `realtime-fanout`（广播） | 只有 `realtime-fanout` | 一跳即可：收件箱唯一键 + 租约 CAS 保证只落一次、只推一次（§2.2） |
| 6 个端点 | 2 个：`/biz/realtime/stream`、`/biz/realtime/ack` | `/mp` 入口要顾客会话核对（餐饮授权，第二步）；`/device` 入口要打印凭证（打印接入时）；`/internal` 随 HTTP 投递取消 |
| `coalesce-ms` 200 ms 时间窗合并、`max-age-seconds` | 队内同键去重（全量刷新、任务提醒）；按时长强制重连未做 | 简化；与前端 SDK 一起做 |
| 收件箱「每一台」按在线设备展开 | 落一行 `STORE` 模板，设备 / 人连着时展开成自己的 `RECEIVER` 行 | 有效期内后连上的设备也补得到 |
| 设备核对 | SPI `RealtimeDeviceVerifier`，没有实现时按端上声明接受（同店店员范围内） | 设备台账在餐饮行业库，第二步由餐饮实现 |

第二步（12-21，M10 会话转用户「全程自动」）与 §9 第二步确认单的出入：

| 确认单 | 实现 | 原因 |
|---|---|---|
| 厨显 `kitchen-stream` 内部改订本模块 | 厨显旧流与 P3 两条桌面流**原样保留**；刷新信号由 `RealtimeFoodDeviceRefresh` 包在原刷新器外面，原路照发、另经本模块发 | M10 会话指定「旧流保留」；包一层最小改动，模块关时行为完全不变 |
| 授权「复用 `FoodKdsService.authorize`」 | 设备核对用 `FoodKdsService.list`（`FoodRealtimeDeviceVerifier`）按端代码登记的设备类型比对 | `authorize` 只认厨显与叫号屏，收银机、点单屏也要核 |
| `/mp/realtime/ack` | 不做 | 顾客端只有 `FOOD_TABLE` 刷新，没有要确认的消息 |
| 本机起 shop-app 用 curl 实测 2 秒内收帧 | 12-22 补做（进程内 MQ 替身） | 结果见 §5「整机实连」 |

第二步新增与修改：

| 动作 | 路径 |
|---|---|
| 新增 | `realtime-api`：`RealtimeSessionVerifier`（顾客会话核对 SPI）；`RealtimeSubscriber` 加 `refs`；`RealtimeRegistry.ENTRY_MP` |
| 修改 | `realtime-core`：`RealtimeRouter`（`REF` 目标对顾客只投认领的）、`RealtimeConnection`/`RealtimeHub`（重核改成函数，可更新身份）、`RealtimeAccess#customer`；新增 `api/mp/MpRealtimeController`（`POST /mp/realtime/stream`） |
| 新增 | `food-web/.../realtime/`：`FoodRealtimeAuthorizer`、`FoodRealtimeDeviceVerifier`、`FoodRealtimeSessionVerifier`、`RealtimeFoodDeviceRefresh`；`config/FoodRealtimeWebAutoConfiguration`（含包装刷新器的 `BeanPostProcessor`） |
| 修改 | `food-core`：`FoodNoticeServiceImpl#wake`（`FOOD_NOTICE`）、`FoodStationRuntimeServiceImpl#wakeVoice`（`FOOD_VOICE`）及两处装配；`food-core`/`food-web` 的 pom 引 `realtime-api` |
| 测试 | `FoodRealtimeTest`（6）、`FoodNoticeServiceTest`/`FoodStationRuntimePersistenceTest` 各加 1、`RealtimeHubTest#customerScope`；`MpEndpointAuthTest` 登记 `POST /mp/realtime/stream` |

独立部署（`shop.food.deployment=standalone`）时：网关侧的刷新改道、授权与两种核对照样生效；P4 只在嵌入部署装配；
餐饮服务进程里的工位语音不扫描 `realtime-api`，不发 `FOOD_VOICE`（厨显照旧轮询）。

文件清单（第一步）：

| 动作 | 路径 |
|---|---|
| 新增 | `backend/notify-realtime/pom.xml`、`realtime-api`（`RealtimeNotifier`、`MqRealtimeNotifier`、`RealtimeNotice`、`RealtimeTarget`、`RealtimeClients`/`RealtimeTargets`/`RealtimeBiz`、`DeliveryClass`、`RejectReason`、`RealtimeMessages`、`RealtimeRegistry` + `realtime-registry.json`、`RealtimeNoticeRules`、`RealtimeSubscriber`、`RealtimeAuthorizer`、`RealtimeDeviceVerifier`；测试 3 个） |
| 新增 | `realtime-core`（`RealtimeProperties`、`RealtimeAccess`、`RealtimeRouter`、`RealtimeFrame`、`RealtimeConnection`、`RealtimeHub`、`RealtimeIngest`、`RealtimeMqReceiver`、`inbox/RtInbox`、`inbox/RealtimeInbox`、`mapper/RtInboxMapper`、`api/biz/BizRealtimeController`；测试 3 个 + 支撑类） |
| 新增 | `shop-app/.../db/migration/V776__realtime_inbox.sql` |
| 修改 | `backend/pom.xml`（模块）、`shop-app/pom.xml`（引 `realtime-core`）、`ModuleMapperScanConfig`（收件箱 Mapper 绑通知句柄）、`MybatisPlusConfig`（全局扫描排除 `realtime`）、`application.yml`（`shop.realtime.*`） |
| 修改 | 测试 schema `schema-test.sql`、`schema-mysql-test.sql`（生成器重跑）；`ArchitectureTest`（两条规则 + 顶层包登记）、`BizEndpointPermTest`（两个端点 → `biz:receive`） |
| 修改 | 设计：`12-n_service.sql`、`db-module-tables.csv`、`db-table-naming.csv`、`flyway-drift-allowlist.tsv` |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-21 | 草稿：现状核对、方案、待定项；同日按用户补充改为「独立模块 + 业务代码 × 端代码路由 + 登记表」 |
| 2026-12-21 | 按用户再次补充收窄：只做内置模块（基于现有 SSE 扩展）、只经 MQ 接收；独立部署、HTTP / 直接调用投递移出本期；未改代码 |
| 2026-12-21 | 按用户第四次补充：默认 MQ 发送与接收；补目标代码（门店所有设备 / 任一台 / 特定设备 / 工位 / 用户 / 会话 / 业务对象）与发送信息格式 v1；出 §9 实现确认单 |
| 2026-12-21 | 按用户第三次补充：保留 HTTP 与 service 投递（MQ 首选），统一封装发送接口 `RealtimeNotifier` 与接收接口 `RealtimeReceiver`；端上统一 `RealtimeListener`；未改代码 |
| 2026-12-21 | M10 会话转用户定「全程自动、不再确认」：§8 十项一律按建议；模块默认关、部署时按需打开；本机与测试用进程内 MQ 替身。第二步待 M9、M11 合进 v2 后变基再做 |
| 2026-12-21 | 第二步点餐接入实现（M9、M11 合进 v2 后变基）：餐饮授权与设备 / 会话核对、刷新信号另经本模块发、P4 与工位语音发唤醒、顾客端 `/mp/realtime/stream`；旧流保留。见 §5、§6 |
| 2026-12-21 | 用户「照单做第一步」。实现中用户问「是否只需要一个发送工具」、并定「**先简化，目前只支持基于 MQ 的方式**」：取消 HTTP / service 投递与 `realtime-client`，收成 `realtime-api`（发送工具 + 格式 + 登记表）与 `realtime-core`；接收由两跳收成一条广播订阅（§2.2）。第一步实现并提交本地，见 §5、§6 |
| 2026-12-22 | 本机整机实连两条流通过，修 4 处缺陷（§5）；收银员 / 服务员权限建议写入 §2.9，待部署时处理 |

---
## §8 待定（12-21 用户定：一律按下表建议）

| # | 问题 | 建议 |
|---|---|---|
| Q1 | 「收银 POS」「服务员 POS」各由哪个端承载？仓内 b-app、c-app 都没有餐饮页面；Pocket（安卓）已有餐饮管理与收款流 | 两者都是 Pocket；b-app 只作 `MERCHANT_APP`，需要时再兼服务员 POS |
| Q2 | 模块名与位置：`backend/notify-realtime/`（`realtime-api` + `realtime-core`），触达中台的兄弟模块 | 照建议；不并进 `shop-notify` jar |
| Q3 | 只走 MQ（12-21 已定）。166 / 正式何时切 `shop.events.transport=rabbitmq` | 与 M10 E-1 一并定；切之前那些环境没有实时推送，靠兜底 |
| Q4 | P4 门店通知是否迁到 MESSAGE 收件箱 | 本期不迁（保持 TASK）；2026-12-23 已迁，见 §2.5 末 |
| Q5 | 收件箱 `rt_inbox` 放哪个库 | 服务库 `n_service`（与 `notify_push_token` 等触达表同库；不碰交易库） |
| Q6 | P3 两条桌面流（无调用方）：前端接新端点后直接删，还是保留适配器 | 直接删；厨显流保留适配器到厨显落地 |
| Q7 | 设备身份：沿用「店员账号登录 + deviceNo」还是给设备发独立令牌 | 本期沿用；设备令牌另立题 |
| Q8 | 小程序是否接受「55 秒一轮」的连接模式 | 接受；S0 真机数据不行再议 |
| Q9 | 收款播报 `/biz/payment/events` 何时并进统一连接 | 本期只抽连接类复用、端点与帧不变；Pocket 有排期再并 |
| Q10 | 业务代码命名：大写 `<域>_<事>`（与 `NotifyScene` 一致） vs 点分小写 | 大写 |

---

## §9 实现确认单（动代码前请用户确认）

按「每一步开发前先确认方案」，分两步各一张单。两步都在本工作树分支上做、只提交本地、不推送。

### 第一步：实时通知模块本身（S1 + S5 的后端部分）—— 已实现（12-21，按「只走 MQ」收窄，与下表的出入见 §6）

| 项 | 内容 |
|---|---|
| 新增模块 | `backend/notify-realtime/`：`realtime-api`（`RealtimeNotifier`、`RealtimeReceiver`、`RealtimeNotice`/`Target`/`ReceiveResult`、端代码 / 目标代码 / 业务代码常量、`realtime-registry.json`、`RealtimeAuthorizer` SPI）；`realtime-client`（`AbstractRealtimeNotifier`、`MqRealtimeNotifier`、`HttpRealtimeNotifier`、自动配置）；`realtime-core`（`RealtimeIngest`、`RealtimeMqConsumer`、`RealtimeInternalController`、`LocalRealtimeNotifier`、`RealtimeRouter`、`RealtimeFanout`（广播 / 进程内）、`RealtimeHub`、`RealtimeConnection`、`RealtimeInbox`、三个流端点与两个 ack 端点、`RealtimeProperties`、自动配置）；`shop-app` 引入 `realtime-core` |
| 端点 | `POST /biz/realtime/stream`、`/mp/realtime/stream`、`/device/realtime/v1/stream`、`/biz/realtime/ack`、`/mp/realtime/ack`、`/internal/realtime/v1/notices`（全部 POST 固定路径、参数在 body、拒查询串） |
| 表 | `n_service.rt_inbox`（服务库，与 `notify_push_token` 等触达表同库；**不碰交易库**）：设计稿 `12-n_service.sql`、Flyway 迁移、MyBatis-Plus 实体与带句柄的 Mapper。缺表清单只此一张（新表，无旧表去向） |
| MQ | 事件类型 `REALTIME_NOTICE_REQUESTED`；订阅 `realtime-ingest`（普通）、`realtime-fanout`（广播） |
| 收款播报 | **本步不搬** `PaymentCollectionStream.Connection`：先在 `realtime-core` 照它写 `RealtimeConnection`，收款流原样不动；等新模块在真机跑稳后另起一步让收款流改引用（避免本步牵动正式环境的收款播报） |
| 状态与补偿 | 接收：幂等（`noticeId` 缓存 + 收件箱唯一键）；MQ 异常重投、拒收确认。MESSAGE：`PENDING → DELIVERED(租约 30s) → ACKED / EXPIRED`，租约到期重推（`STORE_ANY` 换一台），过期作废。REFRESH / TASK：无状态，连上全量 + 30 秒兜底 |
| 测试 | §5 的 AC6、AC7、AC8、AC9、AC10、AC12、AC13 对应测试；MySQL 本机库跑收件箱（照记忆「本机测试跑 MySQL」）；`ArchitectureTest`；后端编译闸门 |
| 对 Pocket 的影响 | 无（新端点，旧端点不动） |
| 完成标准 | 上述测试绿；`shop-app` 起得来；用一个测试用业务代码经三种投递各发一条，`curl -N` 连 `/biz/realtime/stream` 看到帧；TDD §5 §6 回填 |

### 第二步：点餐流程接入（S2 + S3）—— 已实现（12-21，与下表的出入见 §6）

| 项 | 内容 |
|---|---|
| 授权 | 新增 `food-web/.../realtime/FoodRealtimeAuthorizer`：店员端设备核对（复用 `FoodKdsService.authorize`、P4 的设备在册判断）、顾客端会话核对（复用 `FoodTableViewService.customerAccess`），给出各连接的工位、refs 范围 |
| 发送改道 | `FoodDeviceRefresh` 接口不变；新增实现 `RealtimeFoodDeviceRefresh`：`KITCHEN/STATION/QUEUE/TABLE` 信号 → `FOOD_KITCHEN/FOOD_STATION/FOOD_QUEUE/FOOD_TABLE` 通知（`STATION`/`STORE`/`REF` 目标），经 `RealtimeNotifier` 发；`InProcess/BrokerFoodDeviceRefresh` 保留到旧流退役 |
| 任务唤醒 | `FoodNoticeServiceImpl.ingest` 生成待播后发 `FOOD_NOTICE`（目标按规则：指定设备 → `DEVICE`；任一收银机 / 点单屏 → `STORE` + `clientCodes`；工位 → `STATION`）；工位语音生成后发 `FOOD_VOICE`（`DEVICE`） |
| 旧流 | 厨显 `kitchen-stream`：保留，内部改订本模块（帧格式不变，AC11）；P3 两条桌面流：按 §8 Q6，前端接上新端点前**保留不动** |
| 表 | 无新增；P4、工位语音的表与 claim / ack 契约不变 |
| 状态与补偿 | 发送都在餐饮事务提交后、失败不抛；丢了靠 30 秒兜底与 P4 / 语音的租约表。不新增跨模块事务（照记忆「餐饮模块间用状态加补偿」） |
| 测试 | §5 的 AC1、AC2、AC3、AC4、AC11；现有 `FoodTableSyncTest`、厨显流测试、P4 测试保持绿 |
| 对 Pocket 的影响 | 无（Pocket 只调 `/biz/payment/events` 与 `/biz/x/food` 管理接口；P4 claim/ack 不变）。Pocket 接新端点另开会话 |
| 并行会话 | 餐饮的 M10 原会话（打印来源）、M11 会话也在改 `shop-industry-food`：动手前先看它们的未合并改动，只改本单列出的类 |
| 完成标准 | 上述测试绿；本机起 `shop-app`，用 `/biz/realtime/stream` 连一条 POS 连接，下单 / 改单 / 结帐后 2 秒内看到 `refresh{biz:FOOD_TABLE}`；生成一条 P4 待播看到 `task{biz:FOOD_NOTICE}` |

前端 SDK（`packages/shared` 的 `realtime-client.ts`）、c-app 同桌页、打印代理接入不在这两步里，按 §2.15 后续阶段再出确认单。
