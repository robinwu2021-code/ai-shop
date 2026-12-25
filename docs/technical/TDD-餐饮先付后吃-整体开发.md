# TDD-餐饮先付后吃-整体开发

状态：已确认，开发中
档位：2（跨端、跨库）
创建：2026-12-22
依据：用户 12-22「针对先付后吃的场景一次性全部开发完成」；范围取自[先付后吃 · 流程核对](design/餐饮先付后吃-流程核对-2026-12-22.md) §7。

## §0 用户定的（2026-12-22）

| 事项 | 决定 |
|---|---|
| 菜价 | 餐牌价优先，没设才用商品价，由零售报价统一取 |
| 服务员收款 | 可收刷卡和扫码，不收现金 |
| 先付单扣料 | 开工时按配方扣原料，与先吃后付一致 |
| 建表稿 | 「表清单 §9」全部照建议：少建 3 张表、先付桌写占用历史、加「待清」 |

没有另问、按文档建议做的：服务员用 Pocket；浏览器用手机验证码登录；没开线上收款的店不能先付；桌码网址的域名做成配置。

**不包含**：在 `.61` 执行任何脚本、部署、打开餐饮、真实扣款。这些做完开发后另外请用户批准。

## §1 工作包

| 包 | 内容 | 对应 | 主要文件 |
|---|---|---|---|
| A 顾客接口 | 入桌返回门店信息、会话续期、本人看单与退菜、我的先付单、桌码网址、出品进度 | T26、T07、T08 前半 | `DiningSessionServiceImpl`、`DiningOrderServiceImpl`、`BusinessReturnServiceImpl` |
| B 登录与付款 | 浏览器发验证码、可用支付方式、付完跳回、顾客外带单由店员当面收款 | T27、T28、T32 | `AuthServiceImpl`、`DiningCheckoutServiceImpl` |
| C 厨房与桌台 | 先付扣料、放台与待清、先付桌占用历史与查询、呼叫服务员、店员代客散客先付、服务员角色 | G18–G24、T08 后半、T04 | `ProductionConsumptionServiceImpl`、`CheckCollaborationServiceImpl`、`FoodTableViewServiceImpl` |
| D 顾客 H5 | 先付全流程页面 | T15 | `ai-shop-fnb-h5` |
| E 平台页 | 逐店打开先付、设用餐时长 | T31 | `ops-web` |
| F 菜单并表 | 22 张菜单旧表并入商品表 | CODE2 | [TDD-餐饮F1商品并入prd](TDD-餐饮F1商品并入prd.md) |
| G 换库 | 购物车、批次、桌码改用行业库；拆跨库联表、动作日志、费用绑定；重写启动校验 | CODE3–CODE6 | 建表稿 `deploy/ume/food-tables/` |
| H 验收 | 三个库分开跑先付全流程，店员与顾客各一遍 | CODE8 | `FoodPrepayFlowNativeIT` |

A–F 同时做，G 在 A、C 合并后做，H 最后。Pocket（T29、T30）由 Pocket 会话做，合约以 §2 为准。

## §2 接口合约

共同规则：`POST` 加固定路径，参数都在请求体；写操作带 `Idempotency-Key`；扫码会话凭据放 `X-Food-Session`。只加字段，不减不改名。没有值的新字段不带出。

### 2.1 顾客端（A、B、C）

| 端点 | 变化 |
|---|---|
| `POST /mp/x/food/session/start` | 应答加 `storeNo`、`storeName`、`tableNo`、`tableLabel`。旧桌码、到期桌码、已停用的桌回 80113；认不出的码仍回 10404 |
| 所有带扫码会话的接口 | 会话剩余不足 20 分钟时有操作就顺延到 30 分钟后；从入桌起最长 4 小时，且不超过桌码到期时间。应答不变 |
| `POST /mp/x/food/batch/get` | 会话过期或没有时，登录顾客就是下单人即可看。`items[]` 每道菜加 `foodLineNo`、`kitchenStatus`（值同店员端） |
| 同上，本人的先付单 | 另加（没有就不带）：`items[].sourceLineRef`（申请退菜用）、`settlementNo`（最近一张没取消的结帐单）、`confirmationDigest`（下单时确认的那份，建结帐单用）、`payExpiresAt`（付款截止）、`returnNos[]`（这张单的退菜申请，新的在前）。只有凭登录身份看自己的单才有，桌码会话看不到 |
| `POST /mp/x/food/return/apply`、`/get`、`/cancel` | 同上，登录的下单人可用 |
| `POST /mp/x/food/batch/mine/list`（新） | 要登录。入参 `page`（从 1 起）、`size`（最大 50）。返回 `PageData`，每行 `batchNo, storeNo, storeName, tableNo, fulfillment, status, coreStatus, amountMinor, currency, createdAt, items[{title, quantity}]`，新的在前，只有本人的先付单 |
| `POST /mp/x/food/service-call/create`（新） | 凭扫码会话。入参 `sessionNo`、`kind`（`SERVICE` 呼叫服务员、`URGE` 催菜、`BILL` 请求结账）、`batchNo`（催菜时必填）、`note`（最长 60 字，可空）。返回 `callNo, acceptedAt`。同一桌同一种 60 秒内重复呼叫返回同一条 |
| `POST /mp/user/login-otp/send`（新） | 不要登录。入参 `phone`。返回空。每个号码、每个网络地址都限次数；不透露号码有没有注册。之后用现有 `POST /mp/user/login` 登录 |
| `POST /mp/x/food/batches/{batchNo}/settlements`、`GET /mp/x/food/settlements/{settlementNo}` | 应答加 `payMethods[{payChannel, name}]`，只列这家店已生效、能在线上付这种币的通道 |
| `POST /mp/x/food/settlements/{settlementNo}:pay` | 入参加可空 `returnUrl`。只收配置里的域名（`shop.food.h5.return-origins`），不在名单回 10400 |

### 2.2 店员端（B、C）

| 端点 | 权限 | 变化 |
|---|---|---|
| `POST /biz/x/food/table-token/rotate` | 不变 | 应答加 `url`：`shop.food.h5.table-url` 加 `#桌码`；没配置就不带 |
| `POST /biz/x/food/table/list` | 不变 | `turnoverState` 会出现 `TO_CLEAN`（待清，沿用已有取值） |
| `POST /biz/x/food/table/clean`（新） | `biz:verify` | 入参 `tableNo`、`version`。待清 → 空闲。用餐中、且只有先付占用的桌也收（客人提早离开）：结束占用、关旧桌车、撤扫码会话，直接空闲。有预点单占用、本来就空闲或版本不对回冲突 |
| `POST /biz/x/food/table/occupancy/list`（新） | `biz:order:view`；不带 `tableNo` 另要 `biz:store` | 入参 `tableNo`、`from`、`to`、`page`、`size`。每行 `tableNo, sourceKind, sourceNo, partySize, seats, startedAt, endedAt, endReason`，换桌、拼桌另见 TDD-餐饮先付换桌与完成 |
| `POST /biz/x/food/batch/place` | 不变 | 先付代客单可以没有会员号（要先在交易库执行 T25 的 53 号脚本）；报价带人工折扣而店员没有改价权限时要带 `grantNo`（TDD-餐饮结帐折扣抹零与会员券 §3 末） |
| 顾客呼叫 | — | 走现有门店通知，事件 `CUSTOMER_CALL`，`action` 与 `kind` 相同（`SERVICE`、`URGE`、`BILL`），文案可用 `{tableLabel}`；Pocket 用原来的领取与确认 |
| `POST /biz/x/food/notice/claim` | 不变 | 每条加 `eventType` |
| `POST /biz/x/food/checks/checkout` | `biz:order:create`，或 `biz:verify` 加 `mch:pay:collect` | 服务员也能替先吃后付的桌发起结账（12-23 用户定）；取消结账仍要 `biz:order:create` |

服务员角色模板加 `mch:pay:collect`，不加 `pay:cash:receive`。

### 2.3 桌台状态

开台或先付第一次下单 → 用餐中；清台、放台、先付到时 → 待清；店员确认 → 空闲。先付同一桌再下单，只顺延原来那行占用。先付没付就撤单、且这桌没有别的有效单时，结束占用并直接回空闲。

先付客人提早离开：店员清台，占用以 `CLEARED` 结束，桌直接空闲。以占用结束时间为界，之前下的批次都算客人已离开：桌台图、催菜、后台扫描不再认它们；当时没付、清台后才付清的，钱照收、菜照做，桌台不变。

`table/clean` 的规则：

- 可清：待清；用餐中且只有先付占用。不可清（10409）：空闲；有预点单占用；版本不对。
- 有没付的先付单也放行。那张单不作废，仍按付款期限到时关闭；期限内付清，钱照收、菜照做，桌台不变。
- 有没上的菜也放行。菜不撤，厨房照做，单上的桌号不变。
- 同一个 `Idempotency-Key` 重放回原结果，不会再清一次，也不会关掉下一桌的车。

顾客扫待清的桌回 `CONFLICT`（10409）；桌码失效是 80113，两者不同。

占用表加 `source_kind`（`CHECK` / `PREPAY`）、`source_no`、`end_reason`（`CLEARED` 清台 / `MOVED` 换桌 / `RELEASED` 放台 / `EXPIRED` 用餐到时 / `COMPENSATED` 没开成或没付成），`check_no` 可空。这张表在行业库，已建、0 行，改表脚本放 `deploy/ume/food-tables/`，本机验证，不在 `.61` 执行。

## §3 测试

每个包只跑与改动直接相关的测试类，不跑全量。最后由 H 用真实零售代码、三个分开的库跑整条流程。

## §4 结果

| 包 | 提交 | 结果 |
|---|---|---|
| E 平台页 | `0c454aa72a` | 门店档案 → 更多 → 餐饮点餐能力。单测 10 条与 ops-web 相关闸门通过；只连过模拟数据 |
| B 登录与付款 | `b5ff93e7e3` | 合入后重跑：整条先付流程 5/5，付款发起与发码测试通过。付完跳回还缺 near-pay 收这个地址（见 [接收单 v2](TDD-餐饮先付接收单v2.md) §7） |
| A 顾客接口 | `fec8c429ba` | 七项完成；换手机续付与退菜要的字段在补 |
| D 顾客 H5 | 独立仓库 `6971c4d` | 先付全流程，81 个测试通过；只连过模拟数据 |
