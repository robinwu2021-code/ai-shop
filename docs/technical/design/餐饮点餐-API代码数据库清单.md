# 餐饮点餐：API、代码、数据库清单（带状态）

> 状态：**草稿，待确认**（2026-12-21）。只是清单，没有改代码、没有改表。
> 这份清单回答「每个接口、每个类、每张表要不要动，动成什么样」。怎么做、先后顺序见 [开发方案](./餐饮点餐-开发方案.md)；本文每一行的「步」对应开发方案第 6 节的模块步骤（M1 桌台 … M8 结帐）。
> 依据：现有代码（v2，12-21 核对）、[开发任务与接口清单](./餐饮点餐-开发任务与接口清单.md)、[数据库清单与数据流向](./餐饮点餐-数据库清单与数据流向.md)，以及 12-21 定的几条结论：预点单、购物车、批次搬行业库；退菜、结帐记录、会话不搬；菜单改调零售接口；除了资金，模块之间用状态加补偿，少用事务。

## 0. 怎么读

**接口格式**（2026-12-21 用户定，与仓库已有的规则 [09-API设计 §0.6](./数据库设计/n_base/09-API设计.md) 一致）

1. **一律 POST，路径固定**：`POST /<端>/x/food/<资源单数>/<动作>`。查询也用 POST。
2. **路径里不放任何编号**，包括 `{storeNo}`。编号全部放 JSON body，字段用全称（`checkNo`、`batchNo`、`cartNo`）。
3. **门店可以不传**：`storeNo` 不传就取请求头 `X-Store-No`；传了以传的为准，照常校验权限。
4. 动作用固定的词：`get`、`list`、`create`、`update`、`cancel`，或现有的业务动词（`open`、`place`、`transfer`、`approve`）。
5. 查询类的应答带 `Cache-Control: no-store`；写操作照旧带 `Idempotency-Key`；应答的格式不变。
6. **推送连接是例外**（待确认）：浏览器的 `EventSource` 只能发 GET，所以厨显、顾客、POS 的三条推送连接仍用 GET，路径同样不带编号，参数走请求头。不想留这个例外的话，要改用 `fetch` 加 POST 的流式读法，三端都要跟着写。
7. 推送前有闸门 `scripts/check-no-id-paths.py`：新加的路径带 `{…}` 就推不上去；已有的带编号路径记在基线 `known-id-paths.txt` 里（餐饮有 158 条），只准变少。

**旧路径怎么办**

- 仓库里三个前端对餐饮接口的调用是 **0**，没有厨显前端；顾客端（`/mp`）31 个接口没有任何调用方。这些直接换成新路径，不留旧的。
- 唯一的调用方是 **Pocket**（Android 手持），调 37 个商家端接口，下表用 ● 标出。这 37 个：新路径上线，**旧路径留作弃用别名**，Pocket 换完后再删。Pocket 那边的改动（它把路径写进了基线文件和测试）属于 Pocket 的会话。
- 每做一个模块，就把这个模块的接口换成新格式，同时把基线里对应的行删掉。

**状态**

| 状态 | 意思 |
|---|---|
| 不变 | 已经是 POST 加固定路径，这次也不改里面 |
| 改路径 | 换成新格式：方法改 POST，编号从路径、查询串挪到 body。返回不变，里面的实现不变 |
| 改路径 · 改实现 | 另外还改里面的实现（换库、拆事务、改调接口） |
| 改路径 · 改契约 | 另外入参或返回加字段，只加不减 |
| 新增 | 现在没有，直接按新格式做 |
| 弃用 | 不换新格式，标记不再用，写明什么时候删 |

下文新路径省略前缀：商家端是 `/biz/x/food`，带 `/mp` 的是顾客端 `/mp/x/food`。「现在」一栏是现有的方法与路径。新路径的名字在每个模块的 TDD 里最终定稿，这里是提议。

## 1. API 清单

### 1.1 桌台（M1）

> 2026-12-21 已实现：下表都已换成新格式；带 ● 的三条旧路径保留给 Pocket，其余旧路径已删。

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/table-area/list` | `storeNo` | `GET /stores/{storeNo}/table-areas` | ● | 改路径 |
| `/table-area/create` | `storeNo` | `POST /stores/{storeNo}/table-areas` | | 改路径 |
| `/table-area/update` | `areaNo` | `PUT /table-areas/{areaNo}` | | 改路径 |
| `/table-area/set-status` | `areaNo` | `POST /table-areas/{areaNo}:set-status` | | 改路径 |
| `/table/list` | `storeNo` | `GET /stores/{storeNo}/tables` | ● | 改路径 |
| `/table/create` | `storeNo` | `POST /stores/{storeNo}/tables` | ● | 改路径 |
| `/table/get` | `tableNo` | `GET /tables/{tableNo}` | | 改路径 |
| `/table/update` | `tableNo` | `PUT /tables/{tableNo}` | | 改路径 |
| `/table/set-status`、`/table/archive` | `tableNo` | `POST /tables/{tableNo}:set-status`、`:archive` | | 改路径 |
| `/table/share` | `tableNo` | `POST /tables/{tableNo}:share` | | 改路径（占台那一半已走桌台一侧，接口仍在预点单服务） |
| `/table-operation/get` | `operationNo` | `GET /table-operations/{operationNo}` | | 改路径 |

### 1.2 预点单：开台、清台、换台、并桌（M2）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/check/open` | `storeNo`、`tableNo` | `POST /stores/{storeNo}/checks` | ● | 改路径 · 改实现：换到行业库；开台仍是先占台、再建预点单、失败回退 |
| `/check/list` | `storeNo` | `GET /stores/{storeNo}/checks` | ● | 改路径 · 改实现：换库 |
| `/check/get` | `checkNo` | `GET /checks/{checkNo}` | ● | 改路径 · 改实现：换库 |
| `/check/line/list` | `checkNo` | `GET /checks/{checkNo}/lines` | ● | 改路径 · 改实现：读批次行改成调下单模块 |
| `/check/action/list` | `checkNo` | `GET /checks/{checkNo}/actions` | | 改路径 |
| `/check/clear` | `checkNo` | `POST /checks/{checkNo}:clear` | ● | 改路径 · 改实现：不再同事务撤会话，改发事件 |
| `/check/transfer` | `checkNo` | `POST /checks/{checkNo}:transfer` | ● | 改路径 · 改实现：换库 |
| `/check/combine-tables` | `checkNo` | `POST /checks/{checkNo}:combine-tables` | | 改路径 · 改实现 |
| `/check/seat/update` | `checkNo` | `PUT /checks/{checkNo}/seats` | ● | 改路径 · 改实现。**改人数就用它**，不另加接口 |
| `/store-policy/get` | `storeNo` | `GET /stores/{storeNo}/policy` | ● | 改路径 · 改契约：返回加入桌方式、顾客可否开台 |
| `/store-policy/create` | `storeNo` | `POST /stores/{storeNo}/policies` | | 改路径 · 改契约：入参加上面两项 |
| `/business-operations/checkCollaboration/freeze`、`release`、`moveBatches`、`moveLines`、`previewReceivable`、`sourceHash`、`releaseService`、`currentLineOwner` | 已在 body | 同左（已是 POST 加固定路径） | | 改实现：换库；回执改用统一防重；补发事件 |

### 1.3 入桌（M3）

> 2026-12-21：下表的改路径已全部实现（旧路径删除，三端与 Pocket 均无调用）。`/mp/session/open-check` 与扫码返回的三个字段、`/store-policy/get`、`/store-policy/create` 也已实现（M3 第三步）。购物车 13 个接口已改到 `/cart/*`、`/cart-delivery/*`（M4，对照表见 TDD）。下单 11 个接口已改到 `/batch/*`（M5 第一步）。**换库改到 M8 之后**（12-21 定），本文里写「M5 搬库」的地方以 TDD 为准。

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/mp/session/start` | 桌台码 | `POST /mp/sessions` | | 改路径 · 改契约：返回加「加入结果」与「场景」 |
| `/mp/session/end` | `sessionNo` | `POST /mp/sessions/{sessionNo}:end` | | 改路径 |
| `/mp/session/open-check` | `sessionNo` | — | | 新增：首位扫码者开台 |
| `/mp/dining-device-session/create` | `storeNo` | `POST /mp/stores/{storeNo}/dining-device-sessions` | | 改路径 |
| `/table-token/rotate`、`/table-token/revoke` | `tableNo` | `POST /tables/{tableNo}:rotate-token`、`:revoke-token` | | 改路径 |
| `/dining-device/register` | — | `POST /dining-devices` | | 改路径（现在没带编号，只是统一成「资源/动作」） |
| `/dining-device/get`、`/dining-device/revoke` | `deviceNo` | `GET /dining-devices/{deviceNo}`、`POST …:revoke` | | 改路径 |
| `/party/create` | — | `POST /parties` | | 改路径（同上） |
| `/party/get`、`/party/revoke` | `sessionNo` | `GET /parties/{sessionNo}`、`POST …:revoke` | | 改路径 |
| `/session/authorize` | `checkNo`、`sessionNo` | `POST /checks/{checkNo}/cart-sessions` | | 改路径 · 改实现：店员确认入桌，搬到入桌服务 |

### 1.4 购物车（M4）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/cart/create` | `storeNo`、`checkNo` | `POST /stores/{storeNo}/carts` | ● | 改路径 · 改契约：入参加桌号（可选，先付堂食用） |
| `/cart/get` | `cartNo` | `GET /carts/{cartNo}` | | 改路径 · 改契约：返回每行带行版本 |
| `/cart/line/update` | `cartNo`、`sourceLineRef` | `PUT /carts/{cartNo}/lines/{sourceLineRef}` | ● | 改路径 · 改契约：入参加行版本（可选） |
| `/cart/line/archive` | `cartNo`、`sourceLineRef` | `POST /carts/{cartNo}/lines/{sourceLineRef}:archive` | | 改路径 · 改契约：同上 |
| `/cart/archive` | `cartNo` | `POST /carts/{cartNo}:archive` | ● | 改路径 · 改实现 |
| `/cart/delivery/get`、`/cart/delivery/update` | `cartNo` | `GET`、`PUT /carts/{cartNo}/delivery` | | 改路径 · 改实现：外送地址跟购物车换库 |
| `/mp/cart/create`、`/get`、`/line/update`、`/line/archive`、`/delivery/get`、`/delivery/update` | 同商家端 | `/mp` 下同形的六个 | | 同商家端；建车不再和建会话写在一个事务里 |

### 1.5 下单（M5）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/batch/place` | `storeNo`、`cartNo` | `POST /stores/{storeNo}/batches` | ● | 改路径 · 改实现：换库；送厨拆成各模块自己的步骤；开关打开后后付不建零售订单 |
| `/batch/get` | `batchNo` | `GET /batches/{batchNo}` | ● | 改路径 · 改契约：行加单价、行应收；后付不建单后订单号为空 |
| `/batch/list` | `storeNo` | `GET /stores/{storeNo}/batches` | ● | 改路径 · 改实现 |
| `/batch/cancel` | `batchNo` | `POST /batches/{batchNo}:cancel` | | 改路径 · 改实现 |
| `/batch/handover` | `batchNo` | `POST /batches/{batchNo}:handover` | ● | 改路径 · 改实现：保管凭据不再靠对应的订单 |
| `/batch/custody-receipt/list` | `batchNo` | `GET /batches/{batchNo}/custody-receipts` | ● | 改路径 · 改实现 |
| `/batch/confirm-packing`、`/batch/verify-pickup`、`/batch/pickup-verification/get` | `batchNo` | `POST …:confirm-packing`、`:verify-pickup`、`GET …/pickup-verification` | | 改路径 · 改实现 |
| `/mp/batch/place`、`/mp/batch/get` | 同商家端 | `POST /mp/stores/{storeNo}/batches`、`GET /mp/batches/{batchNo}` | | 同商家端；先付堂食在入口就拒绝 |

### 1.6 出品（M6）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/task/list` | `storeNo`、`stationNo` | `GET /stores/{storeNo}/kitchen/tasks` | ● | 改路径 · 改实现：读批次改库内 |
| `/task/start`、`/ready`、`/serve`、`/urge`、`/void` | `taskNo` | `POST /tasks/{taskNo}:start` 等 | ● | 改路径 |
| `/task/hold`、`/fire`、`/loss`、`/remake`、`/task/event/list` | `taskNo` | `POST /tasks/{taskNo}:hold` 等、`GET …/events` | | 改路径 |
| `/course/create`、`/course/list` | `checkNo` | `POST`、`GET /checks/{checkNo}/courses` | | 改路径 |
| `/course/act`、`/course/fire` | `courseNo` | `POST /courses/{courseNo}:act`、`:fire` | | 改路径 |
| `/station/list` | `storeNo` | `GET /stores/{storeNo}/stations` | ● | 改路径 |
| `/station/create`、`/update`、`/get` | `storeNo`、`configNo` | `POST`、`PUT`、`GET /stores/{storeNo}/stations…` | | 改路径 |
| `/sku-route/get`、`/sku-route/update` | `storeNo`、`skuNo` | `GET`、`PUT /stores/{storeNo}/sku-routes/{skuNo}` | | 改路径 · 改实现：路由改经零售接口（F1） |
| `/device/register`、`/device/list` | — | `POST`、`GET /devices` | | 改路径（现在没带编号） |
| `/device/set-status`、`/device/station/update` | `deviceNo` | `POST /devices/{deviceNo}:status`、`PUT …/stations` | | 改路径 |
| `/station/runtime/get`、`/station/runtime/control` | `stationNo` | `GET`、`POST /stations/{stationNo}/runtime` | | 改路径 |
| `/device/voice/claim`、`/device/voice/acknowledge` | `deviceNo` | `POST /devices/{deviceNo}/voice:claim`、`:acknowledge` | | 改路径 |
| `GET /kitchen-stream` | — | 同左 | | 不变（推送连接，第 0 节第 6 条的例外） |

### 1.7 改单：退菜、催菜、赠菜（M7）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/business-return/create` | `batchNo` | `POST /batches/{batchNo}/business-returns` | ● | 改路径 · 改实现：先占可退数量再写退菜单，不再锁批次行 |
| `/business-return/approve` | `returnNo` | `POST /business-returns/{returnNo}:approve` | ● | 改路径 · 改实现：未付的退菜不调零售改单 |
| `/business-return/get`、`/cancel`、`/approval/get`、`/link-replacement` | `returnNo` | `GET /business-returns/{returnNo}`、`:cancel`、`/approval`、`:link-replacement` | | 改路径 · 改实现：取消时释放占用 |
| `/business-return/reject` | `returnNo` | — | | 新增：驳回，必须写原因 |
| `/return/get`、`/return/kitchen/get` | `returnNo` | `GET /returns/{returnNo}`、`GET …/kitchen` | | 改路径 |
| `/return/kitchen/handle` | `returnNo` | `POST /returns/{returnNo}/kitchen` | ● | 改路径 |
| `/mp/return/apply`、`/mp/return/get`、`/mp/return/cancel` | `storeNo`、`returnNo` | `POST /mp/stores/{storeNo}/returns`、`GET /mp/returns/{returnNo}`、`:cancel` | | 改路径 · 改实现；补发事件 |
| `/mp/batch/urge` | `batchNo` | — | | 新增：顾客催菜 |
| `/batch/gift/create` | `batchNo` | — | | 新增（待定）：赠菜 |
| 权限码 | | | | 退菜的申请与审批拆成两个 |

### 1.8 结帐（M8）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/quote/create` | `storeNo`、`cartNo` | `POST /stores/{storeNo}/quotes` | ● | 改路径。以购物车为来源，送厨前取价 |
| `/quote/confirm` | `quoteNo` | `POST /quotes/{quoteNo}:confirm` | ● | 改路径 |
| `/quote/get` | `quoteNo` | `GET /quotes/{quoteNo}` | | 改路径 |
| `/check/quote/create` | `checkNo` | — | | 新增：以预点单为来源试算；入参带券、积分、储值、人工折扣 |
| `/checks/checkout` | `checkNo` | 同左（已是 POST 加固定路径） | ● | 改契约：入参加试算号（可选）；里面改成先置结帐中、再写结帐单、再建订单 |
| `/settlement/get` | `settlementNo` | `GET /settlements/{settlementNo}` | | 改路径 |
| `/settlement/cancel` | `settlementNo` | — | | 新增：员工取消结帐。Pocket 现在直接取消门店订单，那条路保留 |
| `/check/tender/get` | `checkNo` | `GET /checks/{checkNo}/tender` | | 改路径 · 改实现：一桌应收改从批次行算 |
| — | | `/checks/{checkNo}/business-share-plans` 四个 | | 弃用：不换新格式，分帐落地时删 |
| `/mp/quote/create`、`/mp/quote/get`、`/mp/quote/confirm` | 同商家端 | `/mp` 下同形的三个 | | 改路径 |
| `/mp/settlement/create` | `batchNo` | `POST /mp/batches/{batchNo}/settlements` | | 改路径（先付） |
| `/mp/settlement/get`、`/pay`、`/finalize`、`/cancel` | `settlementNo` | `GET /mp/settlements/{settlementNo}`、`:pay`、`:finalize`、`:cancel` | | 改路径 · 改实现：取消时连订单、批次、限量一起收 |
| `/mp/check/quote/create`、`/mp/check/settlement/create` | `checkNo` | — | | 新增：顾客整桌结帐 |
| `/mp/check/request-checkout`、`/mp/check/call-staff` | `checkNo` | — | | 新增：只发事件 |
| `/settlement/split-plan/create`、`/get`、`/cancel`；`/mp/settlement/share/pay` | `settlementNo`、`planNo`、`shareNo` | — | | 新增：分帐并按份付款，依赖零售的分帐 |

### 1.9 订单收款（零售，M9）

| 接口 | Pocket | 状态 | 改什么 |
|---|:-:|---|---|
| `/biz/store-order/get`、`cancel`、`terminal-payment/*`、`terminal-refund/*` 等 | ● | 不变 | 已经是 POST 加固定路径（12-14 做的第一批）。Pocket 调 16 个；`b-app` 调退款两个 |
| `PricingCheckoutPort` 试算 | | 改契约 | 来源加「预点单」；能带券、积分、储值（现在一带就拒绝） |
| `PricingManualAdjustmentPort` 人工调整 | | 改契约 | 来源加「预点单」；有效期放长（现在 120 秒）；抹零现在不支持，要不要做待定 |
| 权益占用：确认试算时占、付清核销、取消释放 | | 新增 | 行业试算这条链现在完全没有 |
| 分帐：建方案、取消方案、按份付款 | | 新增 | 分帐的表现在没有任何代码读写；新端点按新格式 |
| 订单超时关单时发 `STORE_ORDER_CANCELLED` | | 改契约 | 已实现：超时关单、买家与平台取消未付单都发 |

这一节属于订单域，本会话只列需求，不改。

### 1.10 同步推送、打印、通知（M10）

| 新路径 | body 里的编号 | 状态 | 做什么 |
|---|---|---|---|
| `GET /mp/session/stream` | 会话走请求头 | 新增（推送连接，例外） | 顾客的推送连接 |
| `POST /mp/session/table-view/get` | `sessionNo` | 新增 | 桌面视图 |
| `GET /check/stream` | 门店走请求头 | 新增（推送连接，例外） | POS 的推送连接 |
| `POST /check/print` | `checkNo`、场景 | 新增 | 手动打预结单、重打 |
| `POST /notice-rule/get`、`/notice-rule/update` | `storeNo` | 新增 | 通知规则 |
| `POST /device/notice/claim`、`/device/notice/acknowledge` | `deviceNo` | 新增 | 设备领取与确认 |

### 1.11 菜单配置与估清（M12，即 F1）

| 新路径（POST） | body 里的编号 | 现在 | Pocket | 状态 |
|---|---|---|:-:|---|
| `/catalog/get` | `storeNo` | `GET /stores/{storeNo}/catalog` | ● | 改路径 · 改实现：数据来自零售的商品表，返回不变 |
| `/sales-restriction/list`、`/sales-restriction/manage` | `storeNo` | `GET`、`POST /stores/{storeNo}/sales-restrictions` | ● | 改路径 · 改实现：改调零售的限量接口 |
| 菜品、菜单、套餐、加料、选配、发布、`/mp/catalog` 共约 30 个 | | 多数带 `{storeNo}` 或别的编号 | | 改路径 · 改实现：按同一条规则换，逐个路径在 F1 的 TDD 里列 |
| 渠道菜单绑定 4、配方 4 | | | | 不在本文范围 |

### 1.12 内部接口

`/internal/food/*`（独立部署时宿主调餐饮）按规则是例外，不换格式；跟着对应的服务改实现。仓库里没有任何环境部署独立的餐饮服务，这些接口现在没有流量。

### 1.13 数一下

| 项 | 个数（约） | 说明 |
|---|---:|---|
| 换成新格式的现有接口（主链） | 约 115 | 商家端约 90，顾客端约 25 |
| 其中 Pocket 在调、旧路径要留别名 | 36 | 37 个里 `/checks/checkout` 已是新格式 |
| 已经是新格式、路径不变 | 9 | 冻结与挪动 8 个、整桌结帐 1 个；另有门店订单一组 |
| 新增（直接按新格式） | 22 | 入桌 1、改单 3、结帐 10、同步推送 3、打印 1、通知 4 |
| 推送连接（GET，例外，待确认） | 3 | 厨显 1（已有）、顾客 1、POS 1 |
| 弃用 | 4 | 分摊方案 |
| 取消的提议 | 1 | 改人数的独立接口 |
| 菜单配置 | 约 35 | 随 F1 换 |

## 2. 代码清单

「行数」是现有类的规模，不等于改动量。目录：`backend-plugins/shop-industry-food/food-core/…/service/impl/`，另注的除外。

### 2.1 地基（M0）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `food-core/src/test/resources/db/n_industry/V2__industry_supplement.sql` | 修改 | 加 17 张搬来的表、3 张新表、新字段。**不往餐饮私有迁移链加 V39** |
| `FoodIndustryTables.NAMES` | 修改 | 加表名；从主数据源搬来的旧表进了名单，校验就改到行业库查 |
| `FoodSchemaValidator`（约 1,450 行） | 修改 | 新表、新列补期望列与唯一键 |
| `deploy/ume/food-industry-cutover/`（`tables.txt`、`gen.py`、`run.sh`、README） | 修改 | 加表、重新生成；已有数据的表加列要原地改，不能走「空表重建」 |
| `FoodPersistenceConfiguration` | 修改 | 搬走的 Mapper 改挂行业库模板 |
| `FoodWriteGuardConfiguration` | 修改 | 发件箱发布器现在登记在主数据源的事务上；行业库事务里也要能发（出品已经这样做） |
| `FoodAutoConfiguration` 等装配类 | 修改 | 各服务的事务管理器跟着表所在的库换 |
| 守卫测试：交易标记的 Mapper 名单 | 新增 | 只减不增 |
| 守卫测试：一个事务只写一个模块的表 | 新增 | 按服务类列允许写的 Mapper，越界就失败。渠道订单导入、外送地址登记为例外（见 2.5） |
| 形状锁定测试：Pocket 在调的 37 个接口 | 新增 | 旧路径改之前和之后入参、返回一致；新路径与旧路径返回相同 |
| `food-web` 的控制器（商家端 49 个、顾客端 10 个） | 修改 | 逐模块换成新格式：`POST` 加固定路径，编号从路径与查询串挪到 body；`storeNo` 可省，取 `X-Store-No`。Pocket 在调的旧路径留一条弃用映射 |
| `known-id-paths.txt`（闸门基线，餐饮 158 条） | 修改 | 每换一个模块，跑 `python3 scripts/check-no-id-paths.py --shrink` 把对应的行删掉；最后只剩 Pocket 还在用的 |
| `docs/technical/API清单/`（生成的全量清单） | 修改 | 每换一个模块重跑 `python3 backend/scripts/gen-api-catalog.py` |
| Pocket 的 `RemoteDine.kt`、路径基线、测试 | 不在本仓库 | 36 个接口换新路径，属于 Pocket 的会话；换完后本仓库删弃用映射 |
| `FoodMaintenanceJobs`、`DiningTransactionRecoveryJob` | 修改 | 加第 2.10 节的补做；确认任务运行时在目标环境开着 |

### 2.2 桌台（M1）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `TableServiceImpl`（498） | 修改 | 接过占台、释放、换台、并桌、拼桌、改座位的命令 |
| `CheckServiceImpl`（1,893）里的 `occupyFirst`、`endCleared`、`move`、`reseat`、`compensateOpening`、三个 `recover*` | 修改 | 搬到桌台服务；逻辑不变 |
| `TableMapper`、`TableAreaMapper`、`TableOccupancyMapper`、`TableOperationMapper` | 不变 | 已在行业库 |

### 2.3 预点单（M2）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `CheckServiceImpl` | 修改 | 只留预点单的开、关、查；事务换行业库；清台不再写会话表；动作日志改成提交后补写 |
| `CheckCollaborationServiceImpl`（635） | 修改 | 事务换行业库；回执不再用 `fnb_business_command`，改用统一的请求防重；读「对应的订单」的地方在后付不建单后改从批次行算 |
| `CheckBusinessGuardServiceImpl` | 修改 | 「结帐中不可改」不再联表查结帐范围，改成只看预点单自己的状态（结帐中）；成为别的模块读预点单状态的唯一入口 |
| `CheckMapper`、`SeatMapper` | 搬库 | 改挂行业库标记 |
| `FoodBusinessOperationsMapper` 里冻结、归属的原生 SQL | 搬库 | 拆到单独的行业库 Mapper |
| `CheckMapper.tradeFacts`（`FoodMappers`） | 修改 | 一条 SQL 同时数批次、购物车、结帐范围、退菜；拆成各模块各查 |
| 预点单的状态：结帐中 | 修改 | 表里有这个取值，代码从来没写过；M8 开始写 |

### 2.4 入桌（M3）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `DiningSessionServiceImpl`（284） | 修改 | 接过店员确认入桌；加自动加入、首位开台；返回加入结果 |
| 入桌的事件消费者 | 新增 | 收预点单关闭、清台事件，撤这张桌的会话 |
| `CheckCartServiceImpl.authorizeSession` | 修改 | 搬到入桌服务 |
| `GuestSessionMapper`、`TableTokenMapper`、`DiningIdentityMappers` | 不变 | 留主数据源 |
| `StorePolicyMapper`、门店策略服务 | 修改 | 加两项设定 |

### 2.5 购物车（M4）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `CheckCartServiceImpl`（1,194） | 修改 | 事务换行业库；一个事务只锁购物车自己的表，预点单与会话改成读状态；行版本；对外给出锁车、解锁、归档三个命令；顾客建车不再同时建会话 |
| `CheckCartMapper`、`CheckCartItemMapper` | 搬库 | |
| `DiningDeliveryServiceImpl`、`DiningDeliveryMapper` | 搬库 | 外送地址跟着购物车搬（12-21 定）。它和购物车仍在同一个事务里、靠购物车的行锁做并发控制，这一处不拆 |
| `DiningChannelSourceStore`、`DiningChannelOrderBinder`、`DiningChannelMappers` 里的三个 Mapper | 搬库 | 渠道来源三张表跟着搬（12-21 定）。导入的四个事务（同时写渠道来源、购物车、批次）**保持不拆**，搬完后仍在一个库里；只把里面占限量、转消耗、释放改成调限量的命令 |
| `FoodStoreRelinkFactsPortImpl` | 修改 | 里面按表名查批次与渠道来源，改用行业库 |

### 2.6 下单（M5）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `DiningOrderServiceImpl`（1,742） | 修改 | 事务换行业库；`prepare` 不再写限量表与购物车表，改调它们的命令；`bind` 写批次行不再依赖零售返回的分摊；批次行记单价与行应收；开关打开后后付走「不建单」分支；受理入口给先付的结帐调 |
| `DiningOrderAuthorityServiceImpl`（324） | 不变 | |
| `OrderBatchMapper`、`OrderLineMapper`、`OrderModifierMapper`、`OrderComponentMapper`、`CoreOrderBindingMapper`、`CoreLineAllocationMapper`、`DiningBatchQueryMapper` | 搬库 | |
| 退菜占用的服务与 Mapper | 新增 | 给改单调：占可退数量、确认、释放 |
| `SalesQuotaClaimServiceImpl`（245） | 修改 | 现在要求在调用方的事务里；改成自己开事务，按批次号占用、消耗、释放，可重放。F1 第 7 步再换成调零售的限量接口 |
| `DiningBatchQueryServiceImpl`、`DiningPickupVerificationServiceImpl` | 修改 | 不再假设后付批次一定有对应的订单 |
| `DiningTransactionRecoveryServiceImpl`（461）的批次部分 | 修改 | 用行业库的事务；后付不建单后不用再去零售查原单 |
| 先付超时作业 | 新增 | 见 M11 |

### 2.7 出品（M6）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `KitchenTaskServiceImpl`（1,850） | 修改 | 读批次改库内；`recordCustody` 的保管凭据不再靠对应的订单；工位路由经接口读（F1） |
| `DiningKitchenAcceptedConsumer`、`DiningKdsEventConsumer` | 不变 | 只用批次号 |
| `KitchenReturnServiceImpl`（482） | 修改 | 不再按「订单行分摊号」找行，改按批次行号 |
| `ProductionConsumptionServiceImpl` | 修改 | 不直接写出品任务表，改调出品的命令 |
| 补做：已受理、没有出品单的批次补建 | 新增 | |

### 2.8 改单（M7）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `BusinessReturnServiceImpl`（879） | 修改 | 不再锁预点单与批次；先占可退数量再写退菜单；取价从批次行，不从冻结的 JSON 和对应的订单 |
| `BusinessReturnApprovalServiceImpl`（498） | 修改 | 未付的退菜不调零售改单；加驳回 |
| `DiningReturnServiceImpl`（861） | 修改 | 顾客退菜同样先占数量；后付未付时不走售后 |
| `FoodAmendmentSourcePortImpl` | 修改 | 后付不建单后，只对已付的订单提供来源 |
| 四个退菜服务合成一个 | 修改 | 可以放到最后做，不影响契约 |
| `ReturnMapper`、`ReturnItemMapper`、`FoodReturnAmendmentMapper` | 不变 | 留主数据源 |
| `checkBusinessGuardPendingReturns`（联退菜与批次、归属） | 修改 | 拆开 |

### 2.9 结帐（M8）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `DiningPostpayCheckout`（480） | 修改 | 先把预点单置为结帐中，再写结帐单；有效行从批次行减已退算；带试算号建一张门店订单；付清后关单拆成两步 |
| `DiningCheckoutServiceImpl`（898） | 修改 | 先付：受理改成调下单的入口；取消时连订单、批次、限量一起收 |
| `DiningPricingServiceImpl`（101）、`DiningPricingSourcePolicy`、`FoodPricingSourceFactsPortImpl`、`DiningPricingFactsServiceImpl` | 修改 | 来源加「预点单」（现在写死只认购物车） |
| `DiningTenderServiceImpl`（124） | 修改 | 从批次行算一桌应收 |
| `DiningPaidEventConsumer` | 修改 | 付清后的关单、清台、撤会话分成各模块的步骤 |
| `DiningTransactionRecoveryServiceImpl` 的结帐部分 | 修改 | 留主数据源的事务；租约收尾放到关单之后 |
| `BusinessShareServiceImpl`（916）、`BusinessSharePlanMapper` | 弃用 | 分帐落地时删 |
| `SettlementMapper`、`SettlementItemMapper`、`ChargeIntentMapper` | 不变 | 留主数据源 |
| `checkBusinessGuardCountSettlementItem`（联结帐范围与批次、归属） | 删除 | 由预点单的结帐中状态代替 |
| `BusinessCloseServiceImpl`（1,413）、`DiningReportFactsPortAdapter` | 修改 | 日结、报表不再按「批次对应的订单」取数；批次在行业库查，结帐在主数据源查，订单调接口 |

### 2.10 补做作业

每一个跨模块的中间状态配一个补做。「现有」是已经有的，其余要加。

| 补做 | 扫什么 | 做什么 | 状态 |
|---|---|---|---|
| 开台 | 占了台、过了 5 分钟还没有预点单 | 结束占台 | 现有 |
| 换台并桌 | 桌台操作记录停在进行中 | 把预点单那一步补上 | 现有 |
| 清台 | 预点单已关、占台还在 | 结束占台 | 现有 |
| 撤会话 | 预点单已关、会话还有效 | 撤会话 | 新增（事件丢了的兜底） |
| 锁车 | 购物车停在提交中、过了时限 | 批次已受理就归档，否则解锁 | 新增 |
| 批次 | 批次停在准备中、结果不明、取消中 | 向前或作废 | 现有（改库） |
| 限量 | 占用了、批次已作废或不存在；批次已受理、占用没转消耗 | 释放；转消耗 | 新增 |
| 出品 | 批次已受理、没有出品单 | 补建 | 新增 |
| 退菜占用 | 占了数量、过了时限没有退菜单；退菜单已取消或驳回 | 释放 | 新增 |
| 退菜审批 | 审批记录停在待厨房、已准备、结果不明 | 重跑 | 现有 |
| 结帐冻结 | 预点单在结帐中、过了时限没有结帐单；结帐单已取消 | 解冻 | 新增 |
| 结帐回写 | 结帐单停在冻结、收款中 | 去零售查订单，回写 | 现有 |
| 关单 | 结帐单已结、预点单还在结帐中 | 关单 | 现有（拆成两步后靠它） |
| 先付超时 | 先付批次已建单、过了支付截止 | 查零售订单，已关就作废批次、放限量、取消结帐单 | 新增 |

### 2.11 事件与旁路（M10）

| 代码 | 状态 |
|---|---|
| 事件类型五个：`FOOD_SESSION_CHANGED`、`FOOD_CART_CHANGED`、`DINING_ORDER_PLACED`、`DINING_SETTLEMENT_CHANGED`、`FOOD_SERVICE_CALL` | 新增 |
| 已有事件补动作：`FOOD_CHECK_CHANGED` 补冻结、解冻、挪动、结帐中、关闭；`DINING_ORDER_CHANGED` 补顾客申请、审批通过、驳回 | 修改 |
| 消费者 `food-print-v1`、`food-table-sync-v1`、`food-notice-v1` | 新增 |
| 同步推送服务、通知服务 | 新增 |
| `application.yml` 的中间件投递名单 | 修改（加新事件类型） |
| 打印中心加「换台单」场景 | 新增（打印中心） |

### 2.12 零售侧（M9、M12，订单域）

| 代码 | 状态 | 改什么 |
|---|---|---|
| `PricingCheckoutServiceImpl` | 修改 | 现在只做无权益的基线；加券、积分、储值 |
| `IndustryOrderServiceImpl` 的来源校验、`PricingManualPlanCompiler` | 修改 | 两处写死只认购物车来源 |
| 权益的占用、核销、释放 | 新增 | 可参照零售商城下单 `OrderServiceImpl` 里的做法 |
| 分帐服务、接口、端点 | 新增 | |
| `OrderServiceImpl.closeOne` | 修改 | 超时关单时发取消事件 |
| 商品的六个写接口（`IndustryGoodsPort` 等）与实现 | 新增 | F1 |
| 餐饮菜单各服务（约 6,000 行）、25 个 Mapper | 修改、删除 | F1：服务改调接口，Mapper 删掉 |

## 3. 数据库清单

**现在在哪**：12-21 核对发现，餐饮代码里标着「交易库」的 45 个 Mapper 和不带标记的 15 个，**实际都挂在主数据源**上，用同一个事务管理器；只有标「行业库」的 16 个挂行业库。所以现状只有两处：主数据源、行业库。之前文档写的「交易库」「暂放」是代码上的标记，物理上是同一个库。166 的主数据源现在指向哪个库（`n_trade_v2` 还是合库后的 `n_base`），仓库里看不出来，要到服务器确认。

### 3.1 搬到行业库（17 张）

| 表 | 模块 | 步 | 状态 | 另外的变更 |
|---|---|---|---|---|
| `fnb_check` | 预点单 | M5 | 搬库 | 加「当前结帐单号」；状态开始用「结帐中」 |
| `fnb_seat` | 预点单 | M5 | 搬库 | |
| `fnb_check_freeze` | 预点单 | M5 | 搬库 | 这是人工冻结用的；整桌结帐不写它 |
| `fnb_check_batch_membership`、`fnb_check_line_membership` | 预点单 | M5 | 搬库 | 12-21 定：跟批次一起搬（几乎每次都和批次、批次行联查） |
| `fnb_check_cart` | 购物车 | M5 | 搬库 | 加「提交中的批次号」「锁定时间」；状态开始用「提交中」；加桌号（M11） |
| `fnb_check_cart_item` | 购物车 | M5 | 搬库 | 加行版本 |
| `fnb_cart_delivery` | 购物车（外送地址） | M5 | 搬库 | 12-21 定：跟着购物车搬 |
| `fnb_order_batch` | 下单 | M5 | 搬库 | 加支付截止时间（先付） |
| `fnb_order_line` | 下单 | M5 | 搬库 | 加单价、行应收 |
| `fnb_order_modifier`、`fnb_order_component` | 下单 | M5 | 搬库 | 加价加料的金额跟着行记 |
| `fnb_core_order_binding`、`fnb_core_line_allocation` | 下单 | M5 | 搬库 | 后付不建单后只有先付与渠道订单写 |
| `fnb_channel_order_source`、`fnb_channel_import_guard`、`fnb_channel_party` | 渠道订单来源 | M5 | 搬库 | 12-21 定：跟着购物车、批次搬 |

17 张都在 M5 **一次切**（12-21 定：预点单 3 张不在 M2 先切，因为购物车建车和送厨还靠锁预点单互斥）。其中 14 张（归属 2、购物车 2、外送 1、批次 6、渠道来源 3）原本就要一起切：渠道订单导入在一个事务里同时写渠道来源、购物车、批次，分两次切会把这个事务切开。购物车的代码改动（只锁自己的表、命令、行版本）仍在 M4 做，只是切库放到 M5。

之前列的 `fnb_check_relation`（并单关系）**不搬**：它已经在退役名单里，主代码没有任何读写。

### 3.2 行业库新表（3 张）

| 表 | 模块 | 步 | 放什么 |
|---|---|---|---|
| `fnb_line_return_claim` | 下单 | M7 | 退菜对批次行的数量占用：退菜单号、批次行号、数量、状态（已占、已确认、已释放）。有效数量 = 批次行数量 − 已占与已确认 |
| `fnb_notice_rule` | 通知 | M10 | 通知规则 |
| `fnb_notice_delivery` | 通知 | M10 | 待播记录 |

### 3.3 行业库加字段

| 表 | 字段 | 步 |
|---|---|---|
| `ind_store_policy` | 入桌方式、顾客可否开台 | M3 |
| `ind_store_policy` | 后付是否不建零售订单（开关，全部切完后删） | M5 |

连同 3.1 里的加字段，都在行业库，可以直接改。

### 3.4 这次不搬（留主数据源）

| 表 | 模块 | 状态 | 说明 |
|---|---|---|---|
| `fnb_return`、`fnb_return_item`、`fnb_return_amendment` | 改单 | 不变 | 不加字段：数量占用记在行业库的新表里 |
| `fnb_settlement`、`fnb_settlement_item`、`fnb_charge_intent` | 结帐 | 不变 | 不加字段：现有状态够用 |
| `fnb_business_share_plan` | 结帐 | 弃用 | 分帐落地时删（删表要审查） |
| `fnb_table_token`、`fnb_guest_session`、`fnb_identity_authorization`、`fnb_identity_operation` | 入桌 | 不变 | 先付堂食（M11）如要让会话的预点单号可空，是动主数据源，要审查 |
| `fnb_dining_device` | 入桌 | 不变 | |

### 3.5 和搬走的表写在同一个事务里的表

这些表不在之前的清单里，12-21 核对事务边界时发现。它们现在和预点单、购物车、批次在同一个事务里写；主表搬走后要有安排。

| 表 | 现在谁和它同事务 | 提议 | 状态 |
|---|---|---|---|
| `fnb_action_log`（动作日志） | 开台、清台、购物车、取消下单；菜单、订位、排队等十来个服务也写 | **不搬**。主链的日志改成业务提交后补写；补写失败只告警，不影响业务。订位已经是这样跨库写的 | 改写法 |
| `fnb_business_command`（命令回执） | 冻结、挪批次；服务单、订位预点等也用 | **不搬**。预点单这边不再用它，改用统一的请求防重（开台已经是这种写法） | 改写法 |
| `fnb_sales_restriction`、`fnb_sales_quota_claim`（估清） | 下单、受理、取消 | **不搬**。限量服务改成自己开事务、按批次号可重放，加补做；F1 第 7 步并入零售的 `prd_sales_quota` | 改写法，之后按 F1 |
| `fnb_cart_delivery`（外送地址） | 靠购物车的行锁做并发控制 | **已定（12-21）：跟着购物车搬到行业库**，见 3.1 | 搬库 |
| `fnb_channel_order_source`、`fnb_channel_import_guard`、`fnb_channel_party`（渠道订单来源） | 渠道订单导入时和购物车、批次全套在同一个事务里，隔离级别是最严的那一档 | **已定（12-21）：跟着搬到行业库**，导入的事务不拆，见 3.1 | 搬库 |

### 3.6 并入零售的商品表（21 张，F1）

不变，见 [数据库清单与数据流向](./餐饮点餐-数据库清单与数据流向.md) 2.9 节与 [TDD-餐饮F1商品并入prd](../TDD-餐饮F1商品并入prd.md)。

### 3.7 零售的表

| 表 | 状态 | 说明 |
|---|---|---|
| `ord_price_quote`、`_line`、`_allocation` | 不加列 | 来源类型是自由字符串，加「预点单」不用改表；权益分摊行现在行业试算不写，要开始写 |
| `ord_split_plan`、`ord_split_share` | 不加列（待订单域定） | 表在，没有代码 |
| `ord_store_order` 等 | 不变 | |

### 3.8 要删的旧表（最后一步，要审查）

主数据源里的 17 张旧表（3.1）、菜单类 21 张（F1）、弃用的 `fnb_business_share_plan`。全部切完、跑稳之后合成一张审查单。

### 3.9 建表与迁移怎么做（12-21 核对）

- 行业库的餐饮表**不走**餐饮私有的迁移链（`db/industry/food` 下那 38 个脚本只在主数据源上跑，而且环境里默认只校验不执行）。行业库的表由另一套脚本建：`food-core/src/test/resources/db/n_industry/` 下的 `V1`（设计稿原样）加 `V2`（补充），部署时用 `deploy/ume/food-industry-cutover/` 生成并手工执行。
- 所以新表、新字段写进 `V2__industry_supplement.sql`，同步改 `FoodIndustryTables.NAMES`、`FoodSchemaValidator` 和部署脚本。**不要加 V39**：加了就要改校验器里写死的版本号 38，还要到每个环境手工执行并补登记，否则开了餐饮的实例起不来。
- 启动时会核对行业库、主数据源在同一个 MySQL 实例上（发件箱要求）。所以数据迁移可以用跨库的 `INSERT … SELECT` 一步做完，不用导出导入。
- 有没有数据要迁：12-01 的快照里这些表在 .61 上都是 0 行，之后没有新快照；这三周里做过测试，很可能已经有数据。迁移脚本照「有数据」写，执行前先数行数。

## 4. 没核对的

- 166 的主数据源指向哪个库；这些表现在的行数；私有迁移链是否已到 V38。
- 166 的事件传输（进程内还是 RabbitMQ）、发件箱模式、任务运行时是否开启。仓库里没有服务器的环境文件。
- Pocket 是否读下单返回里的订单号。
- 推送连接用 GET 算不算例外，还没有定；闸门现在的例外名单里没有它（它不带 `{…}`，不会被闸门拦，但和「一律 POST」不一致）。
- `X-Store-No` 在顾客端（`/mp`）有没有同样的取法，没有核对；顾客端的 `storeNo` 先按必传写。
- `ServiceFormMapper` 里联了座位与归属表的查询；`CheckCollaborationServiceImpl`、`OfflineDraftServiceImpl`、`ReservationPreorderServiceImpl` 里对预点单、批次的写入。这几个不在这次读的九条流程里，M2、M5 开工时要补读。
- 「代码实际写入的状态取值」是按搜索汇总的，可能有漏。
