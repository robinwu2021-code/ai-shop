# TDD-美业顾客网页预约

状态：用户 2026-12-24 已确认，§6 的 Q1–Q7 按建议；后端缺口在补，页面还没开工
档位：1（点餐网站新增页面与站内接口；后端 见 [TDD-美业顾客可约项目清单](TDD-美业顾客可约项目清单.md) 与 [TDD-美业顾客预约原因与到店时段](TDD-美业顾客预约原因与到店时段.md)）
关联：[原型](../../prototypes/beauty-booking-h5.html) · [美业-任务清单](美业-任务清单.md) 1.21 · [美业-节点清单与流程](美业-节点清单与流程.md) F03、F04 · [美业-场景清单](美业-场景清单.md) S05、S07、S08、S13 · [TDD-美业顾客预约后端补齐](TDD-美业顾客预约后端补齐.md) §3 · [TDD-免登录查询按IP限流](TDD-免登录查询按IP限流.md)
代码基线：ai-shop `a86e3ee525`；ai-shop-fnb-h5 `40f9f87`（分支 `claude/food-h5`，只在本机）
创建：2026-12-24 · 最后更新：2026-12-24

顾客预约的后端已经写好，但没有任何页面在用。本文在现有点餐网站 `ai-shop-fnb-h5` 里加一个预约区：看门店和项目、选技师和时间、手机号登录、约上、到店付款，之后能看、能改时间、能取消。原型 27 屏，下文用「01」到「27」指原型的屏号。

**结论**：页面这边没有走不通的地方。开工前要先补的两处后端，可约项目清单（G1）、币种与时区（G2），已补上，还没部署。门店电话（G6）见 [TDD-门店对外电话](TDD-门店对外电话.md)。剩下没补的是付完跳回（G10），见 §4。

用户 2026-12-24 已定：放在点餐网站；手机短信验证码登录；首版只做到店付；先原型和设计。点餐网站的餐饮部分仍暂停，不因此恢复。

## §0 对账一 · 需求 → 设计

| AC | 要求 | 落点 |
|---|---|---|
| AC1 | 不登录能看门店、项目、技师、可约时间 | 01–04；§2.2 前四行 |
| AC2 | 选技师可跳过 | 03；不传 `requestedPersonnelNo` |
| AC3 | 到确认预约才登录，登录后回到原来选好的内容 | 05–07；选择写在网址里，§2.3 |
| AC4 | 约上了才显示成功；没约上说清原因，回到选时间 | 08、19；看 `operationState` 与 `failureCode`，§2.4 |
| AC5 | 连点、断网重试不会约两笔 | 27；§2.4 防重复键 |
| AC6 | 我的预约能看清单和详情 | 09、10 |
| AC7 | 改时间，没改成时原预约不动 | 11、12 |
| AC8 | 自己取消；不能取消时说明找门店 | 13、14、22；只看 `availableActions` |
| AC9 | 约满、没查全、停售三种情况分开说 | 17、18、21；§2.4 |
| AC10 | 顾客各用各的查询额度，不共用网站服务器的 | §2.3 顾客 IP |
| AC11 | 散客身份约的看不到时，告诉顾客怎么办 | 09 底部、24；§2.5 |
| AC12 | 首版不出现线上付款、自助签到、消费记录、会员码入口 | 27 屏都没有；`PAY` 不显示；§2.6 |

**孤立项**：
- 没落点的 AC：AC1 的「看项目」要等 G1，现有接口列不出一家店有哪些项目。
- 挂不上 AC 的设计：无。

## §1 现状与影响面

**后端**：顾客接口都在 `/mp/x/beauty` 下（`beauty-web` 的 `api/mp`），看店、看项目、技师名单、查时段不用登录，其余要登录。

**点餐网站**：浏览器只调本站 `/api/*`，由 `src/server` 转发给 ai-shop；登录凭证存在 HttpOnly Cookie，页面脚本读不到。预约区沿用这个结构。

| 能直接用 | 说明 |
|---|---|
| `src/components/ui/*`、`src/styles/*` | 按钮、弹层、标签、结果页、提示条等；原型按它们的尺寸和颜色画 |
| `src/components/Login.tsx` | `LoginSheet` 用在 06，`LoginCard` 用在 26 |
| `src/app/api/auth/*`、`src/server/phone.ts` | 发码、登录、登出 |
| `src/server/buyer.ts` 的 `readLogin / writeLogin / clearLogin` | 同一个站同一份登录，点餐登过的不用再登 |
| `src/shared/money.ts` | 金额显示 |

| 要改一点才能用 | 改什么 | 不改会怎样 |
|---|---|---|
| `src/server/food-api.ts:462` | 发码地址 `/mp/user/otp/login-send` 改成 `/mp/user/login-otp/send`（后端 `MpUserController.java:131`）；`src/server/mock/prepay.ts:239` 同步 | 真实环境发不出验证码 |
| `src/server/upstream.ts` | `UpstreamError` 加 `reason`，取自响应的 `data.reason` | 现在只留 `code` 和 `msg`，分不出是约满、停售还是不能取消 |
| `src/client/messages.ts`、`src/shared/lang.ts` | 加 `zh-Hant`，共用与登录词条补繁体；预约区固定用它 | 现有 `zh` 是简体，登录弹层会一半简体一半繁体 |

| 不能用 | 原因 |
|---|---|
| `session.ts`、`dining.ts`、`TableGate` | 桌台会话。预约没有桌 |
| 购物车、菜单、结账、付款页，`Steps`、`DishImage` | 餐饮专用 |
| `http.ts` 的 `SESSION_ENDED` 分支 | 意思是「这桌结束了」。预约区在进到那里之前先把错误换成自己的 |

**会被改到的在用功能**：发码地址、`UpstreamError`、语言表三处与点餐共用，改完要跑点餐网站原有测试。
**不受影响**：ai-shop 三端、Pocket、收银台；`/mp/stores/{storeNo}/appointment-slots` 是零售预约，不是美业的，不要接错。

## §2 方案

### §2.1 页面与站内接口

选择都放在网址参数里：`s` 门店号、`sku` 规格、`staff` 技师、`at` 开始时间。刷新、返回、登录后都不丢。网址里不放手机号、姓名。

| 页面 | 屏 | 要登录 |
|---|---|---|
| `/booking?s=` | 01、15、16 | 否 |
| `/booking/service?s=&sku=` | 02、21 | 否 |
| `/booking/staff?s=&sku=` | 03 | 否 |
| `/booking/time?s=&sku=&staff=` | 04、17、18、19、23 | 否 |
| `/booking/confirm?s=&sku=&staff=&at=` | 05、06、07、20、25、27 | 提交时要 |
| `/booking/done/[appointmentNo]` | 08 | 是 |
| `/booking/mine` | 09、24、26 | 是 |
| `/booking/mine/[appointmentNo]` | 10、13、14、22 | 是 |
| `/booking/mine/[appointmentNo]/change` | 11、12 | 是 |

### §2.2 每一步用哪个接口

后端路径省略前缀 `/mp/x/beauty`。

| 步骤 | 站内接口 | 后端接口 | 送什么 | 用哪些返回字段 |
|---|---|---|---|---|
| 门店页 | `GET /api/booking/store` | `GET /service/list` | `storeNo` | `store` 里的 `name / logo / openHours / address / phone / currency / timezone`；`policy.bookingAheadDays`、`policy.cancelRule`；`catalog.groups[]` |
| 项目清单 | 同上，一次返回 | 同上 | — | `services[]` 的 `skuNo / title / spec / cover / priceMinor / durationMin / groupKey / windows`，已排好序。有 `windows` 的写出时段，时区用 `store.catalog.timezone` |
| 项目详情 | `GET /api/booking/service` | `GET /service/get` | `skuNo`、`storeNo` | `title / cover / priceMinor / duration.minutes / notes / sales.windows` |
| 技师 | `GET /api/booking/staff` | `GET /staff/list` | `storeNo` | `personnelNo / name / services[]`。留下 `goodsNo` 相同、且 `skuNo` 为空或相同的 |
| 查时段 | `POST /api/booking/slots` | `POST /availability/list` | `storeNo`、`items[{skuNo, qty: 1}]`、`from`、`to`、`stepMinutes: 30`，指定了再加 `requestedPersonnelNo` | `candidates[].startAt / endAt`、`complete`、`reason` |
| 试排 | `POST /api/booking/preview` | `POST /appointment/preview` | 同上，`from / to` 换成 `startAt` | `previewNo / expiresAt / startAt / endAt / priceMinor / assignments[].personnelNo` |
| 约 | `POST /api/booking/create` | `POST /appointment/create` | `previewNo`、`payTiming: "AT_STORE"`；请求头 `Idempotency-Key`。**不送 `sourceRefs`、`consentRef`，非空会回 10400** | `appointmentNo / operationState / failureCode` |
| 清单 | `GET /api/booking/mine` | `GET /appointment/list` | `page / size / from / to / status`；「即將到來」加 `sort=START_ASC` | 每行 `status` 与 `booking` |
| 详情 | `GET /api/booking/mine/[no]` | `GET /appointment/get` | `appointmentNo` | `appointment.status / revision`、`booking`（含 `address / storePhone / cancelUntil / cancelBlockedReason`） |
| 改时间查时段 | `POST /api/booking/slots` | `POST /availability/list` | 加 `appointmentNo`，要登录 | 同查时段 |
| 改时间试排 | `POST /api/booking/change/preview` | `POST /appointment/change/preview` | `appointmentNo`、`expectedRevision`、`startAt`、`items` | `previewNo`、`preview` |
| 改时间 | `POST /api/booking/change/create` | `POST /appointment/change/create` | `appointmentNo`、`previewNo`、`expectedRevision`；`Idempotency-Key` | `operationState / failureCode` |
| 取消 | `POST /api/booking/cancel` | `POST /appointment/cancel` | `appointmentNo`、`expectedRevision`、`reason` 固定「顧客在網頁取消」（后端必填）；`Idempotency-Key` | `status / operationState` |

改约、取消的 `appointmentNo` 与其他字段平铺在同一层 JSON（`NoIdBodies.java` 的 `AppointmentTarget`）。

**查时段的规则**
- 一次查门店当地的一整天，从 00:00 起。后端一次最多试 48 个时间，30 分钟一格正好 24 小时；用默认的 5 分钟只能查到前 4 小时，而且会回 `complete=false`。
- `from` 要落在 5 分钟格上，窗口不能超过 1 天，否则 10400。夏令时那天有 25 小时，分两次查。
- 能选到第几天看 `bookingAheadDays`。过去的和超出的时间后端自己会跳过。

**我的预约三个页签**

| 页签 | 怎么查 | 显示 |
|---|---|---|
| 即將到來 | `status=CONFIRMED`、`from=现在` | 后端固定倒序，取回后改成最近的在前。一次取 100 笔 |
| 過去的 | `to=现在`，去掉已取消的 | `ARRIVED` 已到店、`IN_SERVICE` 服務中、`COMPLETED` 已完成、`NO_SHOW` 沒有到店；还是 `CONFIRMED` 的写「已過時間」 |
| 已取消 | `status=CANCELLED` | 已取消 |

`HELD` 是占位中的中间状态，不列出。提早到店、已经签到但开始时间还没到的，也放进「即將到來」：同样条件再查一次 `status=ARRIVED`。

**改时间要注意**：顾客自己改约，后端按「这次说的」重记指定技师（`AppointmentCoordinator.java:134`）。原来指定过的要从 `booking.items[].requestedStaff` 逐项带回 `items[].requestedPersonnelNo`，**不带就等于取消指定**。项目从 `booking.items[].skuNo` 逐项带回。

### §2.3 登录、凭证与顾客 IP

- 发码 `POST /mp/user/login-otp/send {phone}`；登录 `POST /mp/user/login`，`grantType: "PHONE_OTP"`，`principal` 手机号，`credential` 验证码，`agreed: true`。没有帐号的自动建。
- 登录凭证存在现有的 `fnb_buyer` Cookie（7 天、HttpOnly）。预约区和点餐共用，任一边登出，两边都登出。
- 登录后回到确认页，网站自动试排一次，把安排到的技师显示出来，**再由顾客点「確認預約」**。不自动下单：没指定技师时，排到谁要让顾客先看到。
- 后端回 10401、10402：清掉 Cookie，重新弹登录，选择还在网址里。

**顾客 IP 怎么传**。查时段和技师名单按顾客 IP 限流，默认每分钟各 60 次；发验证码也按 IP 限。请求都由网站服务器转发，不处理的话后端看到的都是网站服务器。要三处一起对：

1. 网站前面的反向代理用真实来源**覆写** `X-Real-IP`（不是追加）。
2. 网站设 `TRUST_X_REAL_IP=1`，并且**查时段、技师名单也传 `clientIp`**。现在只有发码和登录传。
3. `FOOD_API_BASE` 走内网直连 ai-shop。后端只认来自内网的 `X-Real-IP`（`ClientMeta#clientIp`），不读 `X-Forwarded-For`。

| 配错哪一处 | 结果 |
|---|---|
| 没传 `X-Real-IP`，走内网 | 查询不限流（后端日志有 `gateway.rate_limit_skipped`）；所有顾客共用一份发码额度 |
| 经过会覆写这个头的公网代理 | 所有顾客共用每分钟 60 次，人一多就全被挡 |
| 代理没覆写，网站却设了信任 | 顾客能自己伪造 IP，绕过限流 |

页面上，同一天、同一技师的结果在 1 分钟内用缓存（与后端 `expiresAt` 一致），来回换日期不重复查。

### §2.4 重复提交、出错与空状态

**防重复键**

| 动作 | 键 | 防住什么 |
|---|---|---|
| 约、改时间 | 由试排号得出，一个试排号一个键；提交前把试排号存进 `sessionStorage` | 连点、断网重试、刷新后再点，后端都回同一笔 |
| 取消 | 打开确认框时生成一个，关掉框才换 | 同上 |

结果不明（超时、断网、10410 处理中）时，用**同一个键、同样的内容**再送（27）。已经拿到 `REJECTED` 的，这个试排不能再用，要重新试排，键也跟着换。

**出错怎么显示**

| 后端回什么 | 页面怎么做 | 屏 |
|---|---|---|
| `service/list` 10404 | 「這家店還沒有開放網上預約」 | 16 |
| `service/get` 或试排 10404 | 项目已下架，去看其他项目 | 21 |
| 查时段空表带 `reason=OUTSIDE_SALE_HOURS`，或试排回 `OUTSIDE_SALE_HOURS` | 「這天不提供這個項目，請選其他日期」 | 17 |
| `GOODS_SALE_LIMIT_SHORT` | 「選的項目今天已經售完，請換一個項目或聯絡門店」 | 21 |
| 查时段回空表，`complete=true`，没有 `reason` | 约满 | 17 |
| 查时段 `complete=false` | 列出查到的，提示没查全，不说约满 | 18 |
| `operationState=REJECTED`，或 `RESOURCE_REJECTED`、`CAPACITY_UNAVAILABLE`、`RESOURCE_UNAVAILABLE` | 回到选时间，重新查一次 | 19 |
| `PLAN_START_IN_PAST` | 「選的時間已經過了，請重新選時間」，回到选时间 | 19 |
| `HOLD_NOT_LIVE`，或试排过了 `expiresAt` | 自动重排；价格、时长、技师没变就继续，变了弹窗 | 20 |
| `SERVICE_CHANGED` | 同上，先重排再比对 | 20 |
| `APPOINTMENT_CHANGED` | 重新取详情，提示「預約剛有變動」 | 10 |
| `SELF_CANCEL_CLOSED`，或 `availableActions` 没有 `CANCEL` | 不放取消按钮，请顾客联系门店。有 `cancelUntil` 的写出截止时间 | 22 |
| `APPOINTMENT_PAID_CONTACT_STORE`、`PAYMENT_IN_PROGRESS` | 用词条原文。首版没有线上付，只有别处付过才会遇到 | 22 |
| 预约相关接口 10404 | 「找不到這筆預約」 | 26 |
| 查询 10429 | 倒数一分钟后再查 | 23 |
| 10450、10451、10454、10455、10515 | 太快、今天次数用完、错太多次、验证码不对、短信没开，各一句 | 25 |
| `SEARCH_INCOMPLETE`、`DEPENDENCY_UNAVAILABLE`、超时、其他 | 用词条原文加「重試」；不认得的码写「沒有完成，請重新整理後再試」 | — |

原因码的繁体文案已在 `checkout-h5/src/beauty-reason.ts` 备好（码表真源 `BeautyReasons.CUSTOMER`）。两个仓库不共用包，把繁体那一列抄进预约区；加一条测试，遇到不认得的码必须走兜底句，不能把英文码显示出来。

**取消规则怎么写**：确认页按 `policy.cancelRule`。`allowCustomerCancel=false` 写「要取消請聯絡門店」；`freeCancelBeforeMinutes=0` 写「開始前都可以自己取消」；其余写「開始前 N 小時以上可以自己取消；之後請聯絡門店」。详情页的截止时间用 `cancelUntil`，它按下单时的规则算。

### §2.5 散客身份约的预约

顾客登录后，只看得到用会员身份约的，以及已经认领过的散客预约（`CustomerOwnership.java:34`）。在店里或电话约、没登记会员的看不到。现有两条途径，**都由门店办**：

| 途径 | 接口 | 现在能不能用 |
|---|---|---|
| 店员把预约登记到顾客的会员 | `POST /biz/x/beauty/appointment/customer/update` | 能。只限还没登记顾客、也没开服务单的预约 |
| 店员扫顾客的会员码认领 | `POST /biz/x/beauty/guest-registration/claim` | **不能**。顾客端没有出示会员码的页面，发码开关 `shop.member-code.enabled` 默认也关着 |

所以首版不放「認領」按钮，只写一句：「在店裡或打電話約的，請聯絡門店登記到你的手機號碼，之後就會出現在這裡」。第二版有了会员码，再接第二条。

**到店怎么签到**：店员在 Pocket B04 凭权限签到，不需要顾客出示任何凭证（`ReceptionCoordinator#checkIn`）。所以首版没有自助签到，网上约的单到店照样能开。

### §2.6 第二版留的位置

| 功能 | 接在哪 | 前提 |
|---|---|---|
| 线上付款与付完跳回 | 07 的付款方式；10 的「去付款」 | 后端先补跳回地址（G10） |
| 自助签到 | 10，到店当天 | 要会员码加到店码 |
| 消费记录 | 09 旁边另开一页 | 后端 `service-history/list` 已有 |
| 会员码 | 我的预约右上角 | 打开 `shop.member-code.enabled` |

首版代码里不写这些分支，也不放隐藏入口。

### 契约变更

- 端点：点餐网站新增 §2.2 的站内接口。ai-shop 新增 `GET /mp/x/beauty/service/list`，见另一份设计。
- 库表、权限码：无。
- i18n：点餐网站加 `zh-Hant`；ai-shop 不变。
- 配置：沿用 `FOOD_API_MODE`、`FOOD_API_BASE`、`TRUST_X_REAL_IP`、`NEXT_PUBLIC_TERMS_URL`、`NEXT_PUBLIC_PRIVACY_URL`，不改名。后端要打开 `SHOP_OTP_LOGIN_SEND_ENABLED`，默认是关的。

### 模块设计（都在 ai-shop-fnb-h5）

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `src/app/booking/**` | 页面。自己的 `layout.tsx`：标题「預約」、繁体、不经桌台 |
| 新增 | `src/app/api/booking/**` | 站内接口，只做校验和转发 |
| 新增 | `src/server/beauty-api.ts` | 美业接口路径与返回结构，后端改了只改这里 |
| 新增 | `src/server/booking.ts` | 一天的窗口、比对重排前后、错误换成页面用的码 |
| 新增 | `src/components/booking/**` | 时段格、日期条、预约卡等 |
| 新增 | `src/client/booking.ts` | 浏览器调站内接口 |
| 新增 | `src/shared/booking.ts` | 站内接口的类型、原因码文案 |
| 新增 | `src/server/mock/beauty.ts` | 模拟后端，拒绝规则照后端源码写 |
| 修改 | `src/server/food-api.ts`、`src/server/mock/prepay.ts` | 发码地址 |
| 修改 | `src/server/upstream.ts` | 带出 `reason`；模拟分到 `mock/beauty.ts` |
| 修改 | `src/client/messages.ts`、`src/shared/lang.ts` | 繁体 |

预约区不引用 `session.ts`、`dining.ts`、`src/components/menu`，点餐也不引用预约区。加一条测试守着，免得餐饮恢复时互相牵连。

### 计划

| 步 | 做什么 | 依赖 | 做完的样子 |
|---|---|---|---|
| 0 | 后端补 G1–G9、G11（**已完成，未部署**） | 用户确认 | 一个请求拿到一家店可约的项目、币种、时区 |
| 1 | 共用三处改动：发码地址、`reason`、繁体 | — | 点餐原有测试全过 |
| 2 | `beauty-api.ts` 与模拟后端 | 0 定下返回结构 | 每种拒绝都能在模拟里造出来 |
| 3 | 01–04 与 15–18、21、23 | 2 | 不登录能选到时间 |
| 4 | 05–08 与 19、20、25、27 | 3 | 能约上；重复提交只有一笔 |
| 5 | 09–14 与 22、24、26 | 4 | 能看、能改、能取消 |
| 6 | 接测试环境的后端走一遍 | 5，网址与短信就绪 | §5 的真实联调全过 |

3 和 5 可以同时做；同一批文件只由一个会话写。

## §4 后端缺口

G1、G2、G8 见 [TDD-美业顾客可约项目清单](TDD-美业顾客可约项目清单.md)，G3–G5、G7、G9、G11 见 [TDD-美业顾客预约原因与到店时段](TDD-美业顾客预约原因与到店时段.md)。G6 见 [TDD-门店对外电话](TDD-门店对外电话.md)。没补的是 G10。路径省略 `backend-plugins/shop-industry-beauty/`，`impl/` 指 `beauty-core/…/service/impl/`，`dto/` 指 `beauty-api/…/dto/`。

| 号 | 缺什么 | 代码位置 | 影响 | 建议 |
|---|---|---|---|---|
| **G1（已补）** | **没有「这家店能约哪些项目」的顾客接口**。`store/get` 只回分组标题，`service/get` 要先知道 `skuNo` | `impl/ServiceCatalogQueryServiceImpl.java:130`；`dto/PublicSalesCatalogVO.java:8` | **01 屏做不出来** | **开工前补** `GET service/list?storeNo=`，回分组、名称、规格名、图、时长、价格、`saleableNow` |
| **G2（已补）** | 价格没有币种；时区只在 `catalog` 里，没配售卖目录的店是空的；我的预约也没有时区 | `dto/PublicServiceVO.java:6`、`dto/MyBookingVO.java:18` | 金额写不出单位；顾客手机时区和门店不同会显示错时间 | **开工前补**，跟 G1 一起：门店和预约都回 `currency`、`timezone`。后端内部已有每个主体的时区（`impl/AppointmentPreparation.java:121` 的 `market.timeZone`），只是没给顾客 |
| G3（已补） | 项目停售时，查时段回空表加 `complete=true`，和约满一样 | `impl/AppointmentAvailabilityServiceImpl.java:66` | 顾客以为约满，一天天往后翻 | 回停售原因。补之前页面多查一次 `service/get` |
| G4（已补） | 按「现在能不能卖」判断，不是按预约的那个时间 | `impl/AppointmentMatching.java:170` | 设了售卖时段的项目，时段外连以后的日子也约不了 | 先和用户确认售卖时段管的是下单时间还是到店时间 |
| G5（已补） | 详情没有门店地址、自己取消的截止时间、不能取消的原因 | `dto/MyBookingVO.java:18`；规则在 `impl/AppointmentMatching.java:531` | 22 屏只能说「現在不能自己取消」 | 补 `address` 和截止时间（新字段，暂名 `cancelUntil`） |
| G6（已补） | 门店信息没有电话 | `dto/PublicStoreVO.java:6` | 多处写「請聯絡門店」，页面却给不出电话 | 单独加了对外电话，由店主自己填；没填时没有拨号入口 |
| G7（已补） | 商品改了价格或时长，下单回 10409，没有原因码 | `impl/AppointmentPreparation.java:286` | 只能重排后自己比对 | 加原因码 |
| G8（已补） | `service/get` 没有规格名 | `dto/PublicServiceVO.java:6` | 同一项目几种规格分不清 | 随 G1 补 |
| G9（已补） | 取消的回应没有 `failureCode` | `dto/CancellationVO.java:5`；`impl/AppointmentServiceImpl.java:457` | 取消被拒时说不出原因 | 与下单、改约一致，补上 |
| G10 | 付款接口没有付完跳回的地址参数 | `MpAppointmentController.java:116` 的 `PayMyAppointmentReq` | 第二版付完回不到网站 | 第二版前补，做法照餐饮的登记来源名单 |
| G11（已补） | 我的预约只能按时间倒序 | `impl/AppointmentServiceImpl.java:397` | 「即將到來」超过 100 笔时，最近的反而取不到 | 不急，补一个排序参数 |

**G1 能不能先凑合**：商城有 `GET /mp/store/{no}/goods`（`MpStoreController.java:202`），会带出服务类商品和规格。但它不看服务定义发布没有、售卖目录里可不可见、有没有停售，要对每个规格再查一次 `service/get`，项目一多就很慢，分组也对不上。不建议用。

## §5 对账三 · 实现 → 验证

还没实现，以下是验证办法。

| AC | 怎么验 |
|---|---|
| AC1、AC2 | 站内接口测试：不带登录能走到选时间；没选技师时请求里没有 `requestedPersonnelNo` |
| AC3 | 浏览器：选好 → 登录 → 回到同一项目、同一时间；登录中刷新也一样 |
| AC4 | 模拟后端回 `REJECTED`，页面回到选时间，不出现「約好了」 |
| AC5 | 模拟第一次超时，再送时键和内容都一样，后端只有一笔 |
| AC6、AC7 | 改约被拒后，详情还是原来的时间；指定过的技师每次请求都带着 |
| AC8 | 四种规则各一例：允许、过了时间、门店不许、停在页面上过期 |
| AC9 | 空表三例：约满、没查全、这天不提供，各出各的屏 |
| AC10 | 两个来源 IP 各自计数；去掉 `X-Real-IP` 时后端日志有 `gateway.rate_limit_skipped` |
| AC11、AC12 | 逐屏看文案；搜预约区代码，没有付款、签到、会员码的入口 |

命令：点餐网站 `npm run typecheck`、`npm run lint`、相关测试类、`npm run build`；手机宽度 320、375、430 各看一遍。最后接测试环境真的约一笔、改一次、取消一次，由店员在 Pocket 核对。

**这一步已核对的**：本文引用的接口、字段、错误码、原因码都在基线代码里找到。**没核对的**：没有启动后端实际调用。

## §6 用户已定（2026-12-24，Q1–Q7 都按建议）

Q8 仍等用户提供。

| 号 | 事项 | 建议 |
|---|---|---|
| Q1 | 开工前先让后端补 G1、G2 吗 | **已定：先补**（2026-12-24），已补完 |
| Q2 | 一次约一个还是几个项目 | **首版一个**。后端最多支持 10 个，以后加不用改接口 |
| Q3 | 改约能不能换项目、换技师 | **首版只改时间**。要换的取消重约，或找门店 |
| Q4 | 预约区做几种语言 | **首版只做繁体**。点餐站现在是简体和英文，要不要统一另外定 |
| Q5 | 门店电话给不给顾客看 | **给**，补 G6。不给的话，「請聯絡門店」没有联系办法 |
| Q6 | 售卖时段管下单时间还是到店时间（G4） | **管到店时间**，和顾客的理解一致。改之前先查有没有门店在用 |
| Q7 | 顾客从哪里进来 | **每家店一个带门店号的链接，做成二维码**，由门店自己发。首版不做选店页 |
| Q8 | 正式网址、服务条款与隐私政策链接、远端仓库 | 要用户提供。前两样上线前要有，远端仓库最好开工前就有：现在代码只在一台电脑上 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-24 | 原型 27 屏与本文初稿完成，等用户确认 |
| 2026-12-24 | 用户确认：Q1–Q7 按建议，先补后端；除 G10 外都已补 |
