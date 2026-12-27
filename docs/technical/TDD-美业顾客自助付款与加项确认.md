# TDD-美业顾客自助付款与加项确认

状态：已确认（2026-12-24，§3 八项都按建议）；§2.12 第 4 项（会员看账单、自己付）、第 5 项（服务单码）、第 6 项（加项确认）、第 8a 项（预约带服务单号，账单带门店名与时区）、第 3a 项（看单笔预约时主动问零售）后端已实现，其余未做
档位：2（新表、跨端、牵涉零售与支付）· 需求见 §0 的 AC，没有现成 PRD，不另建
关联：[美业-任务清单](美业-任务清单.md) 1.21、1.26、1.30、2.16、2.18；[TDD-美业结账改走零售门店订单](TDD-美业结账改走零售门店订单.md)；[TDD-美业加项撤单与排班维护](TDD-美业加项撤单与排班维护.md)；[TDD-美业顾客预约后端补齐](TDD-美业顾客预约后端补齐.md)
代码基线：ai-shop `e05eec9e54`；near-pay `da62a166`；ai-shop-fnb-h5 `40f9f87`（后两个只读）
创建：2026-12-24 · 最后更新：2026-12-27

本篇是顾客网页**第二版**的后端：预约线上付完能跳回网页；到店后的服务单由顾客自己付（2.18）；中途加项由顾客本人确认（2.16）。首版网页（看项目、预约、改约、取消、到店付）由另一篇设计，这里只写需要它提供什么（§2.8）。

**先说结论**

- 三件都不用改交易库。行业库加两张表。
- 付款沿用现在的「一次送审一张零售门店订单」和零售的收款占用，不另做一套收款。
- 跳回要零售与支付一起加一个可空字段。它们没改完之前，顾客照样能付，只是付完要自己回到网页。
- 服务单自己付、加项确认都是门店开关，默认关。没有网页的门店与现在完全一样。

## §0 对账一 · 需求 → 设计

| AC | Given / When / Then | 落点 |
|---|---|---|
| AC1 | 带登记过的跳回地址去付款，付完能回到那个地址；没登记的来源回 10400，不发起付款 | §2.1 |
| AC2 | 跳回地址里写什么都不影响结果；付没付只看后端查到的 | §2.1、§2.4 |
| AC3 | 不带跳回地址，或支付侧还没升级，照样能付 | §2.1 |
| AC4 | 顾客能看自己服务单的应付、已付，付没付的部分 | §2.2 |
| AC5 | 顾客与柜台同时收，最多收成一笔 | §2.3 |
| AC6 | 付款中、结果不明时不再发起第二笔；付了部分只收余额；付完再加项只收新项；退过的不再收 | §2.4 |
| AC7 | 免费补做与 0 元不发起付款 | §2.4 |
| AC8 | 会员登录看自己的；散客扫店员出示的码；别人的单号、作废的码一律 10404 | §2.5 |
| AC9 | 门店开了确认，加项要顾客看过项目、价格、增加的时间并同意才生效 | §2.6 |
| AC10 | 拒绝、超时，原来的服务单一点不变 | §2.6 |
| AC11 | 店员能代确认，要选原因，留操作纪录 | §2.6 |
| AC12 | 门店没开这两个开关，接口行为与现在一致 | §2.7 |
| AC13 | 能看服务单的店员，没有 `biz:store` 也知道这家店开没开这两个开关；顾客端与别家店看不到 | §2.7 |
| AC14 | 顾客从自己的预约详情拿得到服务单号；还没开单、单作废了没有；别人的预约仍是 10404 | §2.5、§2.10 |
| AC15 | 账单和扫码兑换结果带门店名、门店时区；读不到门店名时为空，照样能看、能付 | §2.2、§2.5、§2.10 |
| AC16 | 付完回来、付款通知还没到，顾客打开那笔预约就看到已付，不再给「付款」；零售问不到时照本地进度显示，不报错 | §2.4 |

**孤立项**：没有。

**不做**：顾客选优惠券、改价、分开付、订金；短信通知；自助签到。

## §1 现状与影响面

`BC` = `backend-plugins/shop-industry-beauty/beauty-core/src/main/java/ai/neargo/shop/beauty`。

### 1.1 付款与跳回

| 事 | 现状 | 位置 |
|---|---|---|
| 预约线上付 | `POST /mp/x/beauty/appointment/pay`，只收 `appointmentNo`；回 `storeOrderNo`、`payUrl`、`expireAt`，链接 30 分钟 | `MpAppointmentController`、`AppointmentPaymentLinkVO`、`BC/service/impl/StoreSaleCheckout.java` 的 `link` |
| 要链接 | `StoreOrderCollectionPort.LinkCommand` 没有跳回地址 | `backend/shop-base` 的 `spi/trade`；实现 `StoreOrderCollectionPortImpl` → `StoreOrderCollectionService#unattendedLink` → `RemoteBizPaymentAppService#collectStoreOrderUnattended` |
| 发给支付 | `PayBizInternalApi.CollectReq` 没有跳回地址 | `backend/pay/pay-api`；near-pay 有同名的一份 |
| 付款页 | 本仓 `checkout-h5/src/views/result.ts` 只显示成功、处理中、失败，没有回商家网页的按钮 | near-pay 的 `checkout-h5` 已有，见下 |
| 付款结果 | 零售事件推给美业，`StoreSaleCheckout#onPaid`；也能主动问零售，`#refresh` | 建档时顾客查预约**不会**主动问，只读本地记的进度；第 3a 项起单笔会问（§2.4） |

**near-pay 只做了一半。** 发起付款带跳回地址（`InternalOrderPort.StartOrder.returnUrl`）已经支持：渠道先回 near-pay 结果页，再回商家地址，不附付款结果；来源由 `near-pay.acq.return-url.allowed-origins.MALL`、`.FOOD` 限定。但美业走的是**付款链接**，这条路明确没做：`AcqCheckoutService` 发起时，商家地址传的是空。near-pay 的方案文档 §6.4 已写好后续做法：`CollectReq` 加同名字段，存进收银会话的 `scope_json`，不用改表。

### 1.2 餐饮的跳回，能不能共用

餐饮的 `ReturnOrigins`（`shop.food.h5.return-origins`）按协议、主机、端口精确比，只收 https（本机 `localhost` 可用 http），配置写错就起不来。规则没有餐饮的内容，只有报错文字写死了配置名。

**结论：规则抽成通用类，名单美业自己配一份。**

- 比法是安全规则，抄两份迟早不一样。
- 名单不共用：两个行业各自开关、可以分开部署；美业去读 `shop.food.*`，会让餐饮改配置影响美业。现在两边填的是同一个站点，多填一行而已。

另外，餐饮把地址传到 `OrdinaryPaymentInitiationPort#initiateIndustry(request, returnUrl)` 就断了：`AcquiringPaymentInitiationPort` 没有实现带地址的那个方法。这是餐饮的事，本篇不修，见 §2.9。

### 1.3 收款怎么防重复

- **美业**：送审行锁住服务单。同一项已在一次没了结的结账里，再送审回 `CHECKOUT_IN_PROGRESS`；付过的回 `TASK_BILLED`（`ServiceSubmissionServiceImpl#requireNotInCheckout`）。
- **零售**（ADR-071）：同一张门店订单同时只有一笔收款。柜台收现金、刷卡机、储值之前，都先作废顾客的链接；作废不了（顾客可能正在付）就回 `STORE_ORDER_COLLECTION_IN_PROGRESS`，不收。刷卡机正在收时，顾客要链接回 `STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS`。

顾客自己付只要用同一张订单，就落在这套保护里，不必另加锁。

### 1.4 顾客能看到什么

`GET /mp/x/beauty/work-order/get` 只给本人，或认领过的散客；别人的回 10404（`WorkOrderServiceImpl#getMyWorkOrder`）。返回里没有金额，也不能付。店员的账单 `/biz/x/beauty/work-order/bill` 带来源和阻断原因，不适合直接给顾客。

散客没有账号。认领（`/biz/x/beauty/guest-registration/claim`）由店员做，会改变归属。到店码（`bty_arrival_challenge`）只证明人在店里，不对应哪张服务单，不能拿来付款。

### 1.5 中途加项（任务 1.30）

`POST /biz/x/beauty/work-order-item/create`（`WorkOrderItemServiceImpl#addItem`）由店员直接生效：试排 → 取消未付的单 → 占时段、排人、加项目 → 之后再收钱。顾客没有参与。

**开工之前要先付清**：没付清回 `TRADE_ORDER_UNPAID`。所以加项的完整顺序是：顾客同意 → 排人占时段 → 收钱 → 开工。

### 1.6 影响面

- 会改：美业插件；`StoreOrderCollectionPort` 到 `CollectReq` 一条线；near-pay 付款链接；餐饮只换一个类的引用。
- 不受影响：零售建单、退款、收款占用规则；预约首版；不开开关的门店；没有网页的门店。

## §2 方案

![顾客自己付服务单](./diagrams/beauty-customer-selfpay.svg)

### 2.1 跳回地址

`appointment/pay` 与新的 `work-order/pay` 都加可空的 `returnUrl`，最长 512 字。

1. **美业先核**。来源不在 `shop.beauty.h5.return-origins` 就回 10400，不建单、不要链接。名单为空时，带地址的一律拒。不带地址照常付款。
2. **往下传**。`LinkCommand` → `unattendedLink` → `collectStoreOrderUnattended` → `CollectReq`，都是可空字段，为空不发送。
3. **near-pay 再核一次**，用它自己的名单。美业的付款链接在 near-pay 记的调用方是 `BIZ`，现在的名单只认 `MALL`、`FOOD`，要加 `BIZ`。
4. **付完**。渠道先回 near-pay 结果页，再回这个地址，地址后面不加任何结果。不离开付款页的方式（如 Apple Pay）没有「回来」这一步，付款页自己的结果画面也要给返回按钮。
5. **地址不参与幂等**。不进请求键，也不进金额核对。同一个键、同一笔没付完的付款，用第一次的地址。

网页回来之后**只向后端查单**，地址里的参数一概不看。没跳回来也一样：顾客重新打开网页就能看到结果；没人打开，也由支付通知和补查入账。

**上线顺序**：near-pay 支持并配好名单 → 商城传字段 → 美业配名单 → 网页开始带地址。反过来会让带地址的付款被拒。没升级的 near-pay 会忽略这个字段，只是不跳回。

### 2.2 顾客看账单、付款

编号都不放路径。

| 接口 | 入参 | 返回 |
|---|---|---|
| `GET /mp/x/beauty/work-order/bill` | `workOrderNo` | `revision`、`currency`、各项名称、数量、金额与付没付、`dueMinor`、`paidMinor`、`refundedMinor`、`payState`、`blockReason`、待确认的加项、`storeName`、`timezone` |
| `POST /mp/x/beauty/work-order/pay` | `workOrderNo`、`expectedRevision`、`expectedDueMinor`、`returnUrl?`；头 `Idempotency-Key` | `storeOrderNo`、`payUrl`、`expireAt`、`payMinor`、`remainingMinor` |

`payState`：

| 值 | 意思 | 网页怎么做 |
|---|---|---|
| `PAYABLE` | 能付，`dueMinor` 是要付的 | 显示付款 |
| `PROCESSING` | 正在建单、正在收、结果不明 | 继续查，不给付款按钮 |
| `PAID` | 都付清了 | 显示已付 |
| `NONE` | 没有要付的（免费补做、都退了） | 不显示付款 |
| `STAFF_ONLY` | 要到柜台付，原因见 `blockReason` | 请顾客到柜台 |

**付哪一张单**，锁住服务单后按顺序判断：

1. 预约时线上付的单还没挂到服务单上，先补挂（沿用 `bindAppointmentOrder`）。
2. 有未付的门店订单，就付它。柜台建的、已经用了优惠或改了价的也一样，顾客付的就是柜台定的价。有好几张时从最早的付起，`remainingMinor` 是还剩多少，付完一张再付下一张。
3. 没有，就用全部没结的项目和没结的商品建一张。项目由后端选，顾客不能只挑一部分。

建单沿用送审：`action` 仍是 `STORE_SALE`，冻结内容里的 `realm`、`subjectKind`、`actorNo` 本来就有，记顾客自己。会员的单照旧挂在会员名下；散客单不挂到付款人名下，付款不改变归属。顾客不经过 `ServiceSubmissionAccess#authorize`（它只认店员），另开一个内部入口，两边共用选任务、写送审行的代码。

`expectedDueMinor` 是顾客看到的数。对不上（价格刚改、刚加了项）回 10409 `DUE_CHANGED`，不要链接，网页重读账单。

门店启用了试算结账（`PricedCheckout#enabled`）的，现在的试算不支持商品，也不核对应付，顾客不能自己建单，回 `STAFF_ONLY`；柜台已经建好的单仍能付。

### 2.3 顾客与柜台同时收

| 情形 | 结果 |
|---|---|
| 两边同时建单 | 锁住服务单，只有一边建成；另一边重读，付同一张 |
| 顾客拿着链接没付，柜台收现金、刷卡、储值 | 零售先作废链接再收；顾客那边链接失效，回网页看到已付 |
| 顾客正在付，柜台要收 | 作废不了，柜台回「正在收款」，等结果。**不能强收** |
| 刷卡机正在收，顾客点付款 | 回 `PAYMENT_IN_PROGRESS`，网页显示处理中 |
| 顾客开两个页面 | 同键回同一条链接；换键则旧链接作废，只有新的能付 |
| 柜台要给优惠，但顾客已建了未付的单 | 店员用零售现有的 `/biz/store-orders/{storeOrderNo}/cancel` 取消那张未付的单，任务回到未结，再重新结账 |

### 2.4 各种付款情形

| 情形 | 处理 |
|---|---|
| 付款中 | `PROCESSING`。网页每 2 秒查一次，60 秒后改成手动刷新，并写明「不用再付一次」 |
| 结果不明 | 同上。单子仍被占着，两边都不能再收；由现有的恢复任务和零售对账查清 |
| 链接过期、放弃 | 单仍未付，占用放开后回到 `PAYABLE`，换新键再要链接，金额按余额算 |
| 付了部分 | 只收余额，已收多少以零售为准。这时**不能**加项或改商品，现有规则回 `ALREADY_PAID`；先付清再加 |
| 付完才加项 | 新建一张只含新项的单，付过的那张不动 |
| 全额退款 | 没开工的任务已作废，不再收；开工了的归售后。都不会变回待付 |
| 按项退款 | 退掉的那项作废，其余不变 |
| 免费补做 | 原来那一项不算钱，不进应付；到店后加的照收。全是免费的回 `NONE` |
| 0 元 | 不建单、不要链接，回 `STAFF_ONLY`，原因 `ZERO_AMOUNT` |

0 元要单独说：零售能建 0 元的门店订单，但没有 0 元结清的办法（`IndustryBenefitOrderServiceImpl` 的注释写明），付款链接也会以 `STORE_ORDER_STATE_INVALID` 拒绝。所以标价 0 元的项目现在多半结不了，也就开不了工。这是原有的缺口，不是自己付带来的，见 §2.9。2026-12-26 起标价 0 元的项目约不了也开不了单（[TDD-美业顾客预约原因与到店时段](TDD-美业顾客预约原因与到店时段.md) §2.3），剩下的是旧数据和优惠后合计 0 元的。

**查单要主动问零售。** `work-order/bill` 和单笔的 `appointment/get` 在本地进度是待付时，先向零售查一次再回答；零售问不到就回本地进度，不报错。清单接口不问（只照旧批量取一次金额，不推进进度），免得一次查很多张。商家端的预约详情也不问，与以前一样。

单笔的 `appointment/get`：

- 先确认是本人的预约，再查。别人的预约回 10404，不会触发查询。
- 只有线上付的进度是待付（`AWAITING_PAYMENT`）才查。没有线上付的、已付的、还在建单的、取消中的都不查，后两种归恢复任务。
- 用 `StoreSaleCheckout#recover`，不直接用 `#refresh`。`refresh` 只把送审行推到零售的进度；`recover` 对待付的行先做同一次 `refresh`，再做预约线上付的收尾：已到店开单、单还没挂上的补挂，预约已取消或爽约的取消这张单。`refresh` 每次都会更新观察时刻，恢复任务只挑 5 分钟没观察过的待付行；网页每 2 秒查一次，只用 `refresh` 会让恢复任务一直挑不到这一行，收尾没人做。
- `work-order/bill` 仍用 `refresh`：它先单独补挂了预约的单（`CustomerCheckout#catchUp`），不缺这一步。
- 在行业库事务之外调用。查完重读预约再组回应，付款状态、`availableActions`、版本是同一时刻之后的：

| 零售那边 | 回应 |
|---|---|
| 已付 | 已付，不给 `PAY` |
| 已取消 | 这张单记已取消，预约不变；还能付的照给 `PAY`，再付时建新的一张 |
| 全额退款 | 预约已跟着取消、时段放开；状态是已取消，版本是新的，没有可做的动作 |
| 仍待付、查不到 | 待付，照给 `PAY` |

### 2.5 顾客怎么进到服务单

| 顾客 | 怎么进 | 能做什么 |
|---|---|---|
| 会员、预约过的 | 登录后从「我的预约」进 | 看、付、确认加项 |
| 认领过的散客 | 同上，沿用现有归属 | 同上 |
| 没认领的散客 | 扫店员出示的服务单码，手机短信登录 | 只对这一张：看、付、确认加项 |
| 别人帮忙付 | 扫会员那张单的码 | 只能看和付，**不能**确认加项 |
| 不想登录、没手机 | 到柜台付 | — |

**服务单码**：

- 店员在服务单上点「出示付款码」：`POST /biz/x/beauty/work-order-pass/issue`。权限与加项相同（`BizPerms.BOOKING_MANAGE`），不加权限码。
- 收回：`POST /biz/x/beauty/work-order-pass/revoke`，按服务单收回全部：没用过的作废，扫过的账号也不能再看。
- 码是 43 位随机字符，5 分钟内有效，只能用一次。库里只存摘要，日志不写原文。再出一张，没用过的旧码作废。
- 顾客登录后兑换：`POST /mp/x/beauty/work-order-pass/redeem`，码放请求体。网页地址把码放在 `#` 后面，不进服务器日志。
- 兑换后，这个账号能看这一张服务单，到关单为止，最长 24 小时。店员可以收回。
- 兑换**不等于认领**：不改归属，也看不到这位散客的其他单。账单不显示姓名和电话。

`work-order/get`、`bill`、`pay`、加项确认都用同一个判断：本人、认领过的散客、兑换过码的账号；都不是就回 10404。码写错、过期、用过、收回，也一律 10404，不说是哪一种。兑换要限流。

**会员从预约进**：顾客的 `appointment/get` 在 `appointment.workOrderNo` 带服务单号，网页拿它看账单。

- 取法与店员端同一个字段（清单与详情的 `appointment.workOrderNo`）相同：按预约号找没作废的服务单。查的是服务单本身，不看预约上记的单号——那个号在开单完成前就写上，作废后也不清（店员详情最外层的 `workOrderNo` 才是照它给的）。
- 一笔预约最多一张服务单（库里唯一）。免费补做是另一笔预约、另一张单，各带各的。
- 关了单仍带，顾客可以回来看已付的账单。没开单、作废了的不带。
- 只有详情带，「我的预约」清单不带。能看这笔预约的人才拿得到，规则没变。

**为什么要登录**：付款和同意加项要知道是谁，兑换后换页也不用再扫。代价是散客多一步短信。

### 2.6 加项确认

![中途加项由顾客确认](./diagrams/beauty-item-confirm.svg)

**谁发起**：店员。顾客不能自己加，因为时长和技师要店员判断。

| 接口 | 谁 | 说明 |
|---|---|---|
| `POST /biz/x/beauty/item-proposal/create` | 店员 | 入参与现在的加项相同；试排一次，记下价格、增加的时间，10 分钟有效 |
| `POST /biz/x/beauty/item-proposal/withdraw` | 店员 | 收回 |
| `GET /biz/x/beauty/item-proposal/list?workOrderNo=` | 店员 | 这张服务单发起过的，从新到旧；看顾客答了没有 |
| `POST /mp/x/beauty/item-proposal/confirm`、`/decline` | 顾客 | 只要 `proposalNo` |
| `POST /biz/x/beauty/work-order-item/create`（已有） | 店员 | 加三个可空字段 `confirmReason`、`confirmNote`、`proposalNo`，用来代确认 |

顾客看到：项目、价格、预计增加多少分钟、预计几点做完、谁来做，还有加了以后一共要付多少。

**等确认时不占时段。** 只试排，不写占用。理由：等的时间短；顾客不回应，不会白占技师；现有的预留是给新预约用的，服务中的单要再加一套预留。代价是同意时可能已经被约走，那就不加，请店员重新发起。

**顾客同意时**：

1. 锁住这条待确认加项，核对没过期、没处理过。
2. 按当时的门店价和排班再算一次。店员没指定时间的，接在正在做的项目后面重算；指定的时间已经过了，就不加。
3. 价格变了，或增加的时间变长了，回 10409 `ITEM_TERMS_CHANGED`，不加。变短可以。
4. 走现有加项：先取消未付的单，再在同一个事务里占时段、排人、加项目，并把这条标成已确认。
5. 网页接着显示账单，顾客付款，付清才能开工。

顾客正在付之前那张单时，第 4 步回 `PAYMENT_IN_PROGRESS`，这条仍等着，付完再点同意。

| 顾客的反应 | 处理 |
|---|---|
| 不同意 | 记下，通知前台；原来的单、时段、应付都不变 |
| 不回应 | 10 分钟后失效，同上。**不回应不算同意** |
| 当面口头同意、不方便用手机 | 店员代确认 |

**店员代确认**：`confirmReason` 只有三个值：`VERBAL`（口头同意）、`NO_PHONE`（不方便用手机）、`OTHER`（要写说明）。写操作纪录「代顧客確認加項」，带服务单号、项目、价格、原因和操作人。顾客确认的记在待确认加项那一行（谁、什么时候、看到的价格和时间），不写进店员的操作纪录。

代确认与顾客同意同时发生，锁住同一行，只加一次；晚到的看到已经加好。

一张服务单同时只能有一条待确认。撤单、关单时一并失效。通知：会员收站内通知；散客没有账号可发，由店员出示服务单码。

### 2.7 门店开关

沿用门店规则里的 `capabilities`（现在只有 `CHECKOUT_BENEFIT`），加两个值，都默认关：

| 值 | 开了以后 |
|---|---|
| `CUSTOMER_PAY` | 顾客能自己付：预约和服务单 |
| `ITEM_CONFIRM` | 加项要顾客确认；直接加必须带 `confirmReason`，否则回 10409 `ITEM_CONFIRM_REQUIRED` |

不开 `ITEM_CONFIRM`，加项接口与现在一样，旧版 Pocket 照用。开的门店要先升级 Pocket，否则旧版加不了项。

两件部署时要注意的事：

- 旧包不认识新的开关值，读到会报错。要退回旧包，先关掉这两个开关。
- 发布规则时不带 `capabilities` 表示不改，带了就是整组替换。Pocket 保存「結帳優惠」开关时，要把读到的其他值一起带回去，否则会关掉新开关。

**店员怎么知道开没开（Q27）。** 门店规则接口要 `biz:store`，前台没有，所以由服务单详情一起回，不加权限，也不放宽 `store-policy`：

```json
GET /biz/x/beauty/work-order/get
{ "workOrder": { … }, …, "customerGates": { "customerPay": true, "itemConfirm": false } }
```

- 只有这个接口带。开工、加项、撤项等写接口也用 `WorkOrderDetailVO` 回应，一律是 `null`：意思是「这次没说」，**不是关着**。要知道就重读详情。
- 没发布过规则、没开，都是两个 `false`，不是 `null`。
- 只回这两个布尔值；`CHECKOUT_BENEFIT` 和其他规则不带。顾客端的 `MyWorkOrderVO` 不带。
- 权限沿用读详情的（`biz:booking:view` 或 `manage`），别家店照旧 10404。出码、发起加项仍要 `biz:booking:manage`。
- 每次读详情多一条按门店查规则的查询，两个开关一起读。写接口不多查。
- 字段只新增：旧 Pocket 不看它；新 Pocket 遇到没有这个字段的后端，当作不知道，照没开做，加项被 `ITEM_CONFIRM_REQUIRED` 挡下再问。

`CUSTOMER_PAY` 也管预约线上付，这会改变 `appointment/pay` 和 `availableActions` 里的 `PAY`：现在不看开关。C 端接口清单记着这个接口「端上没有声明」，现在改影响最小。用户已定这样做（§3 第 2 项）。

### 2.8 需要首版网页（beauty-booking-h5）提供的

1. 短信登录后能回到原来要去的页面。
2. 预约详情有固定地址，地址里带预约号，付完回到它。
3. 首版不显示线上付款，即使 `availableActions` 里有 `PAY`。
4. 金额、时间的格式和拒绝原因的词条能复用。
5. 站点来源（正式网址）定下来后告诉后端，用来登记。

第二版再加三组画面，[原型](../../prototypes/beauty-booking-h5.html) 28–44 屏，用户 2026-12-26 已确认（§3 第 9–11 项）：

| 画面 | 正常 | 不顺利 |
|---|---|---|
| 账单与付款 | [28–31](../../prototypes/beauty-booking-h5.html#s28) | [37–41](../../prototypes/beauty-booking-h5.html#s37) |
| 扫码进入 | [32–33](../../prototypes/beauty-booking-h5.html#s32) | [42](../../prototypes/beauty-booking-h5.html#s42) |
| 加项确认 | [34–36](../../prototypes/beauty-booking-h5.html#s34) | [43–44](../../prototypes/beauty-booking-h5.html#s43) |

画原型时逐项核对代码，与上文不一致或不够用的（2026-12-26，都没改后端）：

| 事 | 代码现状 | 画面怎么处理 |
|---|---|---|
| **会员从预约进账单**（§2.5） | **已补**（第 8a 项）：`appointment/get` 的 `appointment.workOrderNo` | 28 照画的做；没有值就不显示入口 |
| 账单没有门店名、电话、时区 | 门店名、时区**已补**（第 8a 项）：两处都有 `storeName`、`timezone`。电话仍不给 | 时刻按 `timezone` 显示；`storeName` 可能为空，空了就不写店名 |
| 付款中显示 `PROCESSING`（§2.4） | 链接给出后，零售还没收到钱时账单仍是 `PAYABLE` | 「正在付」由网页自己记住（30） |
| 付款失败、取消 | 账单只有「还没收到」，没有原因 | 不写「失敗」，请顾客再查或重付（37） |
| 加项失效、收回、代确认（§2.6） | 顾客端没有查单条加项的接口；过期、收回都回 `PROPOSAL_CLOSED`；`ItemProposalVO` 没有是谁确认的 | 失效与收回同一屏（43）；代确认看账单里有没有多出这一项（36） |
| 内容变了 | `ITEM_TERMS_CHANGED` 不带新的价格和时间 | 请店员重新发起（44） |
| `CUSTOMER_PAY_OFF` | 没开开关、要柜台试算、超过 10 项都回它 | 只写「請到櫃檯付款」（40） |
| `ALREADY_PAID` 的词条 | 写的是「這筆預約已經付過款」，服务单不合适 | 网页另写「這張單已經付清，不用再付」（31） |
| 帮忙付款的人 | 后端不说这个账号能不能同意加项，只是不给 `proposal` | 不另写提示，看到的就是普通账单（33） |

### 2.9 牵涉零售、支付、餐饮的部分

| 事 | 归哪个会话 | 要改什么 | 不做会怎样 |
|---|---|---|---|
| 付款链接带跳回地址 | 零售 | `StoreOrderCollectionPort.LinkCommand`、`StoreOrderCollectionService#unattendedLink`、`BizPaymentAppService#collectStoreOrderUnattended`、ai-shop 的 `CollectReq` 各加一个可空字段 | 能付，不跳回 |
| 付款链接支持跳回 | 支付（near-pay） | 它的 `CollectReq` 加字段；`AcqBizCollectService` 存进会话，重新出链接时沿用第一次的；`AcqCheckoutService` 发起时带上；付款页自己的结果画面也给返回按钮；名单加 `BIZ`。不改表 | 同上 |
| 没有店员的付款链接，真机联调（1.26） | 支付、美业 | 登录后实测 | 顾客线上付不能上线 |
| `ReturnOrigins` 抽成通用类 | 美业抽到 `shop-base`，餐饮确认引用 | 规则不变，配置名由使用方传入 | 要抄一份 |
| 餐饮的跳回地址没传到支付 | 餐饮 | `AcquiringPaymentInitiationPort` 实现带地址的方法 | 餐饮付完不跳回；与美业无关 |
| 0 元门店订单怎么结清 | 零售 | 先查清柜台能不能结，再定做法 | 0 元项目只能找柜台，可能仍开不了工 |

**交易库**：不改表、不加列、不改数据，所以没有审查单。做的时候如果发现非改不可，先停下，按「改什么、为什么、影响哪些表和旧包、怎么退回」列审查单，独立审查并经用户批准。

### 2.10 契约变更

**行业库**（`n_industry`），`bty_work_order_pass` 是 V14（[执行单](../../deploy/ume/beauty-work-order-pass-industry/README.md)）；`bty_item_proposal` 是 V15（[执行单](../../deploy/ume/beauty-item-proposal-industry/README.md)）：

`bty_work_order_pass` 服务单码

| 列 | 说明 |
|---|---|
| `tenant_no`、`entity_no`、`store_no`、`pass_no`、`work_order_no` | 归属；`pass_no` 唯一 |
| `code_hash` | 码的摘要，唯一 |
| `issued_by`、`issued_at`、`expires_at` | 谁出的、什么时候、5 分钟后过期 |
| `redeemed_by`、`redeemed_at`、`access_until` | 哪个账号兑换的、能看到什么时候；没兑换为空 |
| `revoked_at` | 收回的时间 |

索引：（`work_order_no`、`redeemed_by`）查能不能看。

`bty_item_proposal` 待确认加项

| 列 | 说明 |
|---|---|
| `tenant_no`、`entity_no`、`store_no`、`proposal_no`、`work_order_no`、`appointment_no` | 归属；`proposal_no` 唯一 |
| `sku_no`、`goods_no`、`personnel_no`、`requested_personnel_no`、`start_at` | 店员填的；没指定的为空。`goods_no` 显示名称用 |
| `price_minor`、`currency`、`added_minutes`、`planned_end_at` | 顾客看到的 |
| `status` | `PENDING`、`CONFIRMED`、`DECLINED`、`EXPIRED`、`WITHDRAWN` |
| `open_key` | 等待中填服务单号，其余为空；唯一，保证同时只有一条 |
| `expires_at`、`created_by` | 10 分钟后过期 |
| `decided_kind`、`decided_by`、`decided_at`、`confirm_reason`、`confirm_note` | 谁确认的：`CUSTOMER`、`STAFF` |
| `request_key_hash`、`request_hash`、`version` | 幂等与并发 |

只有 `PENDING` 能变成其他四种，之后不再变。过期在读和确认时判断，不加定时任务；再发起一条时，把过期的那条先标成 `EXPIRED`。

**配置**

| 项 | 默认 |
|---|---|
| `shop.beauty.h5.return-origins`（`SHOP_BEAUTY_H5_RETURN_ORIGINS`） | 空：不收跳回地址 |
| 限流：`work-order/pay`、`work-order-pass/redeem` | 每分钟 20、10 |

**原因码**（10409 明细）：`DUE_CHANGED`、`ZERO_AMOUNT`、`ITEM_TERMS_CHANGED`、`ITEM_CONFIRM_REQUIRED`、`ITEM_CONFIRM_OFF`、`PROPOSAL_PENDING`、`PROPOSAL_CLOSED`、`CUSTOMER_PAY_OFF`。同步 `BeautyReasons`、`beauty-reasons.txt`、`ops-web/lib/beauty-reason.ts`、`checkout-h5/src/beauty-reason.ts`、Pocket 和顾客网页。其余沿用现有的。

**返回字段**：`WorkOrderDetailVO` 加可空的 `customerGates`（`customerPay`、`itemConfirm`），只有 `work-order/get` 有值（§2.7）。

第 8a 项，都可空，没有值时不出现在回应里：

| 接口 | 字段 | 取值 |
|---|---|---|
| `GET /mp/x/beauty/appointment/get` | `appointment.workOrderNo`（店员端早有的字段，顾客端原来不填） | §2.5「会员从预约进」 |
| `GET /mp/x/beauty/work-order/bill`、`POST /mp/x/beauty/work-order-pass/redeem` | `storeName` | 平台门店名片，与「我的预约」同一处；读不到为空 |
| 同上 | `timezone` | 主体所在市场的时区，如 `Asia/Taipei`，与排班、预约同一处；读不到为空 |

**权限码**：不加。**送审与预约的状态**：不加。**操作纪录**：`BeautyAudit.Action` 加「代顧客確認加項」「出示付款碼」「收回付款碼」。

### 2.11 失败怎么恢复

| 断在哪里 | 现在是什么状态 | 怎么恢复 |
|---|---|---|
| 送审行写了，零售没回应 | 建单中或不明，账单显示处理中 | 现有恢复任务按同一个号认回来；顾客同键重送也会推一次 |
| 单建好了，链接没要到 | 未付 | 再点付款，用同一张单 |
| 付成了，通知没到 | 本地仍是待付 | 查单时主动问零售；恢复任务兜底 |
| 付成了，没跳回来 | 已付 | 重新打开网页就能看到 |
| 同意加项，未付单取消了，排人却没成 | 原来的项目回到未结，新项没加 | 顾客重看账单照常付；加项重新发起。与现在店员加项一样 |
| 同意加项，已加好但没收到回应 | 已确认 | 再点一次，回已加好的结果，不会加两次 |
| 服务单码兑换了，没收到回应 | 已兑换 | 同一账号再兑换，回同一结果；别的账号 10404 |

### 2.12 开发任务与先后

| 序 | 任务 | 归谁 | 依赖 |
|---|---|---|---|
| 1 | near-pay 付款链接支持跳回，名单加 `BIZ` | 支付 | 已批准，可以开始 |
| 2 | 商城一条线加可空的跳回地址 | 零售 | 可与 1 同时；上线在 1 之后 |
| 3 | `ReturnOrigins` 抽成通用；`appointment/pay` 收跳回地址。**等支付**：付款链接还不支持跳回 | 美业 | 2 |
| 3a | 单笔查预约时主动问零售（§2.4）。**后端已实现**，见 §6 | 美业 | 不等 1、2 |
| 4 | 开关 `CUSTOMER_PAY`；`work-order/bill`、`/pay`（会员，含已认领的散客）。**后端已实现**，见 §6 | 美业 | 不等 1、2 |
| 5 | 服务单码：建表、出码、兑换、收回。**后端已实现**，见 §6 | 美业 | 4 |
| 6 | 待确认加项：建表、发起、确认、拒绝、代确认；开关 `ITEM_CONFIRM`。**后端已实现**，见 §6 | 美业 | 顾客端要 4；散客要 5 |
| 7 | Pocket：出示付款码、发起与代确认加项、两个开关 | Pocket | 5、6 |
| 8 | 顾客网页：账单、扫码进入、加项确认。[原型](../../prototypes/beauty-booking-h5.html#s28)用户 2026-12-26 已确认，网页先不写 | 顾客网页 | 首版上线；4、5、6、8a；登录凭证先换成 Cookie |
| 8a | 顾客的 `appointment/get` 带服务单号；账单和兑换结果带门店名、时区（§3 第 9 项）。**后端已实现**，见 §6 | 美业 | 4、5 |
| 9 | 真机联调（含 1.26） | 支付、美业 | 1 至 8 |

建议先做 4，再做 1 至 3、5，最后做 6。

### 2.13 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-base` 的 `common/ReturnOrigins` | 从餐饮移来 |
| 修改 | `beauty-web` 的 `MpAppointmentController`、`MpWorkOrderController`、`BizWorkOrderController` | 新字段、新接口 |
| 新增 | `beauty-web` 的 `MpWorkOrderPassController`、`BizWorkOrderPassController`、`MpItemProposalController`、`BizItemProposalController` | 新接口 |
| 新增 | `beauty-core` 的 `CustomerCheckout` | 选单、建单、要链接 |
| 新增 | `beauty-core` 的 `WorkOrderVisitors` | 谁能看这张服务单，四处共用 |
| 新增 | `beauty-core` 的 `WorkOrderPasses`、`ItemProposalServiceImpl`、`ItemProposals` | 服务单码；发起与同意；待确认加项的读写 |
| 修改 | `StoreSaleCheckout`、`ServiceSubmissionServiceImpl` | 链接带地址；拆出两边共用的选任务与写送审行 |
| 修改 | `WorkOrderItemServiceImpl` | 加项拆成「核权限」和「加上去」，顾客确认走后者 |
| 新增、修改 | `beauty-api` 的 `CustomerGatesVO`、`WorkOrderDetailVO`；`StoreCapabilities`、`WorkOrderQuery`、`WorkOrderServiceImpl#getWorkOrder` | 详情带两个开关（§2.7） |
| 修改 | `AppointmentBoardReader`、`AppointmentServiceImpl`、`DisplayNames`、`CustomerCheckout`、`WorkOrderPasses`；`MyWorkOrderBillVO`、`RedeemedWorkOrderVO` | 预约带服务单号；账单、兑换带门店名与时区（第 8a 项） |
| 修改 | `AppointmentServiceImpl#getMyAppointment` | 待付的先向零售查一次，再重读预约（第 3a 项） |
| 修改 | `PublishStorePolicyVersionReq.Policy`、`AppointmentBoardReader`、`BeautyAudit`、`BeautyNotices`、`BeautyReasons` | 开关、可付判断、纪录、通知、原因码 |

## §3 用户已定（2026-12-24，八项都按建议）

| # | 事项 | 决定 | 不这样的后果 |
|---|---|---|---|
| 1 | 散客扫码后要不要短信登录 | 要 | 不登录更快，但谁同意、谁付的查不到，还要另开不用登录的接口 |
| 2 | 预约线上付与服务单自己付，要不要共用一个门店开关 | 共用，默认关 | 分开的话，预约线上付现在没有开关，所有门店都能付 |
| 3 | 等顾客确认加项时，占不占时段 | 不占 | 占的话不会被约走，但要多一套预留和到点释放 |
| 4 | 加项等多久失效 | 10 分钟 | 太长，技师和价格更容易变 |
| 5 | 店员能不能代确认 | 能，要选原因并留纪录 | 不能的话，顾客手机没电就加不了 |
| 6 | 别人能不能扫会员的单帮忙付 | 能付，不能同意加项 | 不许的话，会员单只有本人能付 |
| 7 | 顾客自己付能不能用券 | 这版不能；要优惠先由柜台建单 | 要做就得加试算和选券，范围大一截 |
| 8 | near-pay 与商城加跳回地址，是否批准 | 已批准改代码，由支付、零售会话各做各的；部署另外批准 | 付完要自己回网页 |

看过第二版原型后再定三项（2026-12-26，都按建议）：

| # | 事项 | 决定 | 不这样的后果 |
|---|---|---|---|
| 9 | 会员怎么从预约进账单 | 后端在顾客的预约详情里带服务单号；账单顺便带门店名和时区 | 要翻服务历史按预约号找；扫码的人付款时看不到是哪家店 |
| 10 | 付款页怎么打开 | 先开新分页，原页留着等结果；支付能跳回后再改同页 | 现在付完回不来，同页打开顾客要自己找回网页 |
| 11 | 在哪里同意加项 | 独立一页（35），不直接放在账单上 | 和付款按钮挤在一起，容易按错 |

已知限制不必现在定：顾客自己建的单按门店价，不会自动套活动。

## §4 风险

| 风险 | 影响 | 缓解 |
|---|---|---|
| 顾客付一半走开，柜台暂时收不了 | 顾客要等 | 收款占用到期后由零售对账放开；柜台只看到「正在收款」，不能强收 |
| 名单两边配得不一样 | 带地址的付款被拒 | 按 §2.1 的顺序上线；出事先让网页不带地址 |
| 开着新开关退回旧包 | 门店规则读不出来 | 先关开关再退 |
| 服务单码被旁人拍到 | 看到并付这张单；散客单还能同意加项 | 5 分钟、一次有效、可收回、账单不含个人资料 |
| 拆 `WorkOrderItemServiceImpl` 影响现有加项 | 店员加项出错 | 现有 `WorkOrderItemIT` 不改断言，先跑过再加新功能 |

### 没查清

1. 线上用的是 near-pay 那份 `checkout-h5` 还是本仓那份。两份已经不同，要改的应是实际部署的那份。
2. 零售柜台能不能用 0 元现金结清 0 元单。没有实测。
3. 美业单独部署（`beauty-server`）时有没有付款链接的实现；没有的话那种部署不能线上付。
4. 渠道在手机浏览器里实际回到哪里。near-pay 的方案也写明没有实跑，要用真机确认。

## §5 对账三 · 实现 → 需求（测试）

`CustomerPayIT`（跳回地址除外）、`WorkOrderPassIT`、`ItemProposalIT` 已实现；其余是计划。只跑相关的类。

| AC | 测试 |
|---|---|
| AC1、AC3 | `ReturnOriginsTest`（从餐饮移来：相似域名、端口、http、带用户名、名单为空）；`CustomerPayIT`：地址原样传给零售、不带地址照付、被拒时没建单 |
| AC2 | `CustomerPayIT`：零售未付时，不论怎么回来都是未付 |
| AC4、AC6、AC7 | `CustomerPayIT`：没单、有未付单、有优惠单、付了部分、付完加项、全退、按项退、免费补做、0 元、应付变了 |
| AC5 | `CustomerPayIT`：顾客与柜台同时建单，两边停在同一把锁上再放开，只有一张单；零售 `StoreOrderCollectionService` 的现有测试补上带地址的一条 |
| AC8 | `WorkOrderPassIT`：本人、认领的散客、兑换的账号能看；别人、过期、用过、收回、关单后都是 10404，回应完全一样 |
| AC9、AC10 | `ItemProposalIT`：同意后才占时段；拒绝、超时、收回后任务、占用、应付与之前相同；变价、变长、被约走、指定时间过了都不加；正在付款时不加且仍等着；做完、关单、撤单后失效；扫会员码的人不能同意 |
| AC11 | `ItemProposalIT`：没选原因被拒；代确认有操作纪录；与顾客停在同一把锁上再放开，只加一次 |
| AC12 | 现有 `WorkOrderItemIT`、`StoreSaleCheckoutIT`、`CustomerBookingIT`；预约线上付改看开关后，`CustomerBookingIT` 里的 `PAY` 用例要先开开关 |
| AC13 | `CustomerGatesIT`：没有 `biz:store` 的前台读得到开、关、没发布过；写接口没带；顾客端没有这个字段；别家店 10404；只多一条查询。`BeautyReceptionResponsesTest`：单独部署时原样传回，旧后端没回是 `null` |
| AC14 | `CustomerBookingIT#detailLeadsToTheWorkOrder`：没开单没有、开了单有且能看账单、关单仍有、作废没有、别人 10404、清单不带；`RedoAppointmentIT`：补做的预约带的是补做那张；`BookingMachineTransportTest`：单独部署时原样传回 |
| AC15 | `CustomerPayIT#billSaysWhichStore`、`WorkOrderPassIT#redeemingSaysWhichStore`：有店名和时区，没有地址电话；门店名片读不到时为空，账单、兑换、付款照常；`BeautyBookingIngressTest`：回应里的字段名，空的不出现 |
| AC16 | `CustomerBookingIT#openingABookingAsksRetailFirst`：零售已收、通知没到时回已付、不给 `PAY`，清单不查，付清后不再查；`#retailOutOfReachLeavesTheBookingUnpaid`：零售查询抛错仍回待付；`#onlyTheOwnersUnpaidBookingAsksRetail`：别人的、没线上付的、商家端都不查；`#retailCancelledOrRefundedShowsOnTheBooking`：零售已取消、已全额退款；`#payingAfterArrivalAlsoAttachesTheOrder`：到店时没挂上的单一并挂上 |

近真实的检查：near-pay 沙箱逐个渠道走成功、取消、关掉页面三种；真机上顾客付款时柜台同时收现金。

## §6 对账二 · 设计 → 实现

第 4 项（2026-12-25）。不改库表、不加权限码。入参暂时没有 `returnUrl`，等第 3 项。

| 设计 | 实现 |
|---|---|
| §2.2 两个接口 | `MpWorkOrderController`；`CustomerCheckoutService` / `CustomerCheckout`；`MyWorkOrderBillVO`、`PayMyWorkOrderReq`、`WorkOrderPaymentLinkVO` |
| §2.2 顾客建单 | `ServiceSubmissionServiceImpl#submitForCustomer`，与柜台共用选任务、写送审行；向零售建单的操作人是 `SYSTEM` |
| §2.4 查单主动问零售 | 账单是 `CustomerCheckout#catchUp`；单笔的 `appointment/get` 见下面第 3a 项 |
| §2.5 谁能看 | `WorkOrderVisitors`：本人、认领的散客。扫过码的见下面第 5 项 |
| §2.7 开关 | `Policy.CUSTOMER_PAY`、`StoreCapabilities`；也管 `appointment/pay` 和 `availableActions` 的 `PAY` |
| §2.10 限流、原因码 | `application.yml`（`SHOP_RATE_LIMIT_BEAUTY_WORK_ORDER_PAY`，默认 20）；`DUE_CHANGED`、`ZERO_AMOUNT`、`CUSTOMER_PAY_OFF` 已同步仓内四处，Pocket 还没加 |

设计里没写明、实现时定下的：

- 走试算结账的门店、没结的项目超过 10 个的，顾客不能自己建单，`blockReason` 是 `CUSTOMER_PAY_OFF`，应付为空；柜台建好的单照样能付。
- 已有未付的单、另外还有要柜台结的项目时，仍是 `PAYABLE`，`dueMinor` 只算能付的，`blockReason` 说明剩下的为什么不能付。
- 零售暂时查不到时是 `PROCESSING`，`blockReason` 是 `DEPENDENCY_UNAVAILABLE`。
- `blockReason` 之外的原因码：都付清了再付回 `ALREADY_PAID`；没有要付的、版本或金额对不上回 `DUE_CHANGED`。
- **账单看不到零售「正在收款」的占用**（端口没给）。柜台或刷卡机正在收时账单仍是 `PAYABLE`，点了付款才回 `PAYMENT_IN_PROGRESS`。§2.3、§2.4 说的「网页显示处理中」要由网页按这个原因码处理。
- 预约时选线上付仍会建单，不看开关；开关关着只是要不到付款链接，到店由柜台收。
- 美业单独部署时这两个接口回 `BEAUTY_DEPENDENCY_UNAVAILABLE`，与预约线上付一样（§4「没查清」第 3 条：没有实现）。
- 上线后没开 `CUSTOMER_PAY` 的门店，预约线上付也会停。已经在用的门店，要在换包后马上开。

第 5 项（2026-12-25）。

| 设计 | 实现 |
|---|---|
| 三个接口 | `BizWorkOrderPassController`（出码、收回）、`MpWorkOrderPassController`（兑换）；`WorkOrderPassService` / `WorkOrderPasses` |
| 谁能看 | `WorkOrderVisitors` 加「扫过码的账号」，`work-order/get`、`bill`、`pay` 共用 |
| 库表 | V14 `bty_work_order_pass`；**换包前要先执行** |
| 限流 | `SHOP_RATE_LIMIT_BEAUTY_WORK_ORDER_PASS`，默认每个 IP 每分钟 10 |

实现时定下的：

- `CUSTOMER_PAY`、`ITEM_CONFIRM` 都没开的门店出不了码，回 `CUSTOMER_PAY_OFF`。
- 已关单、作废的服务单出不了码，回 10409。做完还没关单的可以出。
- 出码不收防重键：没收到就再出一张，旧的自动作废。
- 重新出码不影响已经扫过的账号；要让他们看不到，用收回。
- 出码只回码，不回网址。网页地址由 Pocket 拼，放在 `#` 后面。
- 店员现在看不到有谁扫过；要显示时再加查询。
- 限流按 IP 算：几位顾客都用店里的 Wi-Fi 时，合起来每分钟 10 次。

第 6 项（2026-12-25）。

| 设计 | 实现 |
|---|---|
| 接口 | `BizItemProposalController`（发起、收回、列出）、`MpItemProposalController`（同意、不同意）；`ItemProposalService` / `ItemProposalServiceImpl`；行的读写在 `ItemProposals` |
| 加上去 | `WorkOrderItemServiceImpl`：`plan` 试排、`place` 加上去；`confirm` 照待确认的那条加，顾客同意与代确认共用 |
| 账单 | `MyWorkOrderBillVO` 加 `proposal`、`dueWithProposalMinor`（加了以后一共要付多少） |
| 谁能同意 | `WorkOrderVisitors#requireConsent` |
| 库表 | V15 `bty_item_proposal`；**换包前要先执行** |
| 开关、纪录、通知 | `Policy.ITEM_CONFIRM`；`BeautyAudit.Action.WORK_ORDER_ITEM_CONFIRM`；`BeautyNotices#itemProposed`、`#itemDecided` |

实现时定下的：

- 多加了店员的 `item-proposal/list`：不加的话，Pocket 重开后看不到还在等的那条，也收不回。
- 多了两个原因码：已经有一条在等，再发起回 `PROPOSAL_PENDING`，要先收回；没开 `ITEM_CONFIRM` 的门店不能发起，回 `ITEM_CONFIRM_OFF`。两个只有店员看得到。
- 代确认时给了 `proposalNo`，技师和时间照那一条，请求里的这几项不看；`skuNo` 必须相同。没给 `proposalNo` 就是当面说好直接加，不影响另外正在等的那条。
- 代确认只写「代顧客確認加項」一条纪录，不再另写「加項」。原因写成文字，「其他」带说明。
- 做完、撤单、关单时一并失效，是读的时候按服务单状态判断的，库里那一行仍是 `PENDING`。
- 只有指定了技师才显示「谁来做」；没指定的到加的时候才排，可能换人。预计做完的时刻是发起时算的，前一项拖了会往后。
- 价格变了、时间变长、时段被约走时那一条仍等着。再点还是一样的结果，要店员收回后重新发起。
- 顾客同意也通知前台（设计只写了不同意）。
- 帮会员付的人账单里看不到待确认的加项，去同意回 10404，与看不到一样。散客被认领之后，之前扫过码的别人也不能再同意。
- `dueWithProposalMinor` 是应付加门店价，会员价要到付款时才算，实际可能更少。

Q27（2026-12-25）。不改库表、不加权限码。

| 设计 | 实现 |
|---|---|
| §2.7 详情带两个开关 | `CustomerGatesVO`、`WorkOrderDetailVO#customerGates`；`WorkOrderServiceImpl#getWorkOrder` 填，`StoreCapabilities#customerGates` 一次读完 |
| 写接口回 `null` | `WorkOrderQuery#detail` 不填；开工、加项、撤项都走它 |
| Pocket 改读详情 | `7587fbf0`：`RemoteBeauty.decodeOrder`、`OrderController.load`；读 `store-policy` 和从拒绝里记的那套已删 |

第 8a 项（2026-12-26）。不改库表、不加权限码、不改宿主。

| 设计 | 实现 |
|---|---|
| 预约带服务单号 | `AppointmentBoardReader#workOrderNo`，与商家清单共用「没作废的服务单」这段查询；`AppointmentServiceImpl#getMyAppointment` 填进 `AppointmentSummaryVO.workOrderNo` |
| 门店名 | `DisplayNames#storeName` |
| 时区 | `StorePrices`：账单用 `market` 与币种一次取，兑换用 `timeZone` |
| 账单、兑换 | `CustomerCheckout#bill`；`WorkOrderPasses#redeem`，在兑换的事务提交之后才查 |

实现时定下的：

- 没有给 `MyAppointmentDetailVO` 另加字段：里面的 `appointment` 本来就有 `workOrderNo`。`workOrderStatus` 等其他商家字段仍不给顾客。
- 门店名片里有地址和电话，只取店名。
- 账单的币种与时区来自同一处市场资料，币种原来就是必须读到的：市场资料读不到时，账单和以前一样看不了。只有时区单独缺时才是「为空照看」。兑换不看币种，不受影响。
- Pocket 不调这三个接口，它的解析也忽略不认识的字段，不用改。

实跑（2026-12-26，一次性 MySQL 9.7）：四个新断言先失败再通过；相关类共 210 例全过，其中 `CustomerPayIT` 18、`WorkOrderPassIT` 7、`CustomerBookingIT` 13、`ItemProposalIT` 13、`RedoAppointmentIT` 5、`CoreFlowIT` 16、`CustomerGatesIT` 4，其余是边界、架构、隔离与接口测试。

第 3a 项（2026-12-27）。不改库表、不加权限码、不改接口字段、不改宿主。

| 设计 | 实现 |
|---|---|
| §2.4 单笔查预约先问零售 | `AppointmentServiceImpl#caughtUp`，只由 `getMyAppointment` 调用；查与推进用 `StoreSaleCheckout#recover` |
| 问不到不报错 | `DisplayNames#quietly`，与账单一致 |

实现时定下的：

- 打开单笔预约从此会写库：待付的行更新观察时刻、已收金额和版本。原来的 `StoreSaleCheckoutIT` 断言「看详情不写库」，改成只断言清单与商家详情。
- 查完总是重读预约，查询抛错也重读：全额退款分两步提交，可能前一步做成了才出错。
- 待付、已经挂在服务单上的，每次打开会再核对一次绑定，没有变化就不写，但会短暂锁住服务单。到店后网页看的是账单，不会反复打开预约。
- 美业单独部署、没有零售门店订单时没有线上付，不查。

实跑（2026-12-27，一次性 MySQL 9.7）：四个新用例先失败再通过，「别人的、没线上付的、商家端不查」那一条是守住现状的，本来就过。`CustomerBookingIT` 18、`CustomerPayIT` 18、`StoreSaleCheckoutIT` 49、`CoreFlowIT` 16、`BeautyArchitectureTest` 19、四个边界与接线测试共 7，合计 127 例全过。零售是测试里的假端口，没有与真实零售、支付联调。

## §7 变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-12-24 | 建档 | 任务 2.16、2.18 与预约付完跳回 |
| 2026-12-24 | §3 八项都按建议定，状态改为已确认 | 用户确认 |
| 2026-12-25 | §2.12 第 4 项后端实现，补 §6 | 用户要求先做这块 |
| 2026-12-25 | §2.12 第 5 项后端实现；§2.5 补上收回接口 | 用户要求接着做 |
| 2026-12-25 | §2.12 第 6 项后端实现；§2.6 加店员的列出接口，§2.10 加两个原因码 | 用户要求接着做 |
| 2026-12-25 | §2.7 服务单详情带两个开关（AC13、Q27） | 店长、前台没有 `biz:store`，看不到出码入口 |
| 2026-12-26 | §2.4 注明标价 0 元的项目已从预约、开单处拦住 | 任务 5.56 |
| 2026-12-26 | §2.8 三组画面的原型（28–44 屏），记下与代码不一致的地方 | §2.12 第 8 项，先出原型 |
| 2026-12-26 | §3 加第 9–11 项，§2.12 加第 8a 项 | 用户看过第二版原型，三项都按建议 |
| 2026-12-26 | §2.12 第 8a 项后端实现：AC14、AC15，补 §2.5、§2.8、§2.10、§5、§6 | 会员从预约进账单；扫码的人要知道付的是哪家店 |
| 2026-12-27 | §2.12 第 3 项拆开，第 3a 项后端实现：AC16，补 §2.4、§2.13、§5、§6 | 付完回来要马上看到已付；跳回地址还要等支付 |
