# TDD-餐饮开业后五项规则

状态：前五件都已实现（2026-12-26）；丙26 后端四件也已实现（§10，在分支上，待合 `v2`；21 号脚本正式库未执行）
关联：[餐饮任务清单](餐饮-任务清单.md) 第 50、52、53、63、109 项，丙17、丙21、丙22、丙23、丙24（用户 2026-12-26「全部照建議」）
创建：2026-12-26 · 代码基线 `f63f42ee03`
分支：`claude/food-after-open-rules`，每件一个提交，只进 `v2`，不碰首店分支

## §0 先看这几条

| 件 | 改哪里 | 改库 | 等什么 |
|---|---|---|---|
| 丙24 已结账的点菜单不能单独记现金 | **零售代码** 1 处判断、4 句文案，运营端 2 句 | 不改 | 用户 2026-12-26 定由餐饮改这一处 |
| 丙21 订单异常 | 餐饮 | 不改 | 审过就能写 |
| 丙23 预结单、结账单繁体 | **公共打印模块**为主，餐饮只有几处 | 不改 | 已定：餐饮改，没写繁体的票逐字不变 |
| 丙17 预订电话与「未到」 | 餐饮 | 行业库 `n_industry` 加 1 列 | 审过就能写；脚本另批执行 |
| 丙22 授权单绑单号与减额 | 网关、`shop-base` 接口、餐饮 | 平台库 `n_base` 加 1 列 | [审查单](审查单-平台库-店长授权单加减额-2026-12-26.md)结构已审过；执行要用户批准 |

**上线先后有两件方向相反**：

- 丙22 要**先发 App、再换后端**。反过来，旧 App 打折一律要不到有效授权。
- 丙17 要**先换后端、再让 App 送电话**。旧后端见到不认识的栏位会拒收，建预订会失败。App 的 `reservations` 开关本来就关着，换完后端再开即可。

所以次序是：执行两份加列脚本 → 发 App（预订仍关）→ 换后端 → 打开预订。

## §1 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| A1 | 已结账的点菜单单独记现金被拒，不留记录，提示到结账单上收 | `OfflineRecordServiceImpl#requireOwnOrder`（零售） |
| A2 | 结账单、先付单、零售单收现金照旧；已经记过的那笔照样能更正、作废，同一请求重送仍回原记录 | 同上，不改别的路径 |
| B1 | 有「查看订单」权限的人（含收银员）能看异常列表，看得到桌号 | 现状已满足，补测试 |
| B2 | 处理异常要有售后权限；只有 `biz:verify` 的服务员、收银员被拒 | `BizOrderExceptionController#handle` |
| B3 | 门店没设规则时，异常提醒服务员和收银各发一条；设过规则的照它自己的；处理完两边都不再播 | `FoodNoticeServiceImpl#defaultRule` |
| C1 | 台湾、香港、澳门的店，预结单与结账单的标题、栏名、付款方式、补印标记都是繁体 | 公共打印模块、`FoodPrintServiceImpl#bill` |
| C2 | 其他市场、零售与美业的票、已经冻结的票，一个字都不变 | 只认快照里的 `fields.locale=zh-Hant` |
| D1 | 建预订、改预订能带电话，存下来 | `fnb_reservation.contact_phone` |
| D2 | 列表与详情回姓名、电话，只有「查看订单」权限的人看得到 | 两个查询接口本来就要 `biz:order:view`；写接口不回 |
| D3 | 过预约时间 15 分钟可以标「未到」，早一刻都不行 | `ReservationServiceImpl#transition` |
| E1 | 授权单记单号与减额；拿到别的单、减得更多都被拒，被拒后授权单仍可照原样用 | `ManagerGrantService`、`ManualDiscounts` |
| E2 | 没绑的不能打折；绑过的不能拿去赠菜、退款 | 同上 |
| E3 | 赠菜、终端退款、储值退款照旧 | 原 `consume` 只多一个条件 |

## §2 丙24：已结账的点菜单不能单独记现金

**现状**：`eb2945078a` 只挡「还没结账」的。已结账的照旧收下，算进收款汇总，比餐饮日结多一笔。
Pocket 没有这个入口，要自己拼请求才碰得到。

**改哪里**（用户 2026-12-26 同意由餐饮改，只限下表）：

| 文件 | 改什么 |
|---|---|
| `shop-core/.../OfflineRecordServiceImpl.java:509` | `StoreOrderGate.awaitingBill(row)` 换成 `StoreOrderGate.billed(row)`；方法注释「不是还没结帐的点菜单」改成「不是点菜单」 |
| `messages*.properties` 四份的 `err.trade.store_order_collect_on_bill` | 原文说「还没结账，请先结账」，对已结账的单不对。改成「点菜单不能单独收款，请结账后在结账单上收款」，四种语言一起改。这个码也用在还没结账时出收款码，所以两种情况都要说得通 |
| `ops-web/app/store-orders/copy.ts` 343、881 行的 `fail_STORE_ORDER_COLLECT_ON_BILL` | 中英两句也写着「还没结账」，同样改宽 |
| `ErrorCode.java:462` 的注释 | 去掉「还没结账」 |
| `BizOfflineRecordFlowTest` | `settled_batch_order_still_takes_a_reference_record` 规定的正是要改掉的行为，改成拒收 20052、不留记录 |
| `TDD-商户App外部记账.md` AC11、D3，`响应格式规范.md` 20052 | 同步 |

**为什么放这里**：记现金与其他外部付款都只经过这一处，而且在作废收款码之前。餐饮那边拦不到，这个接口不经过餐饮。

**不加新错误码**：还是 20052，只是文案说得更宽。出收款码、付款链接、「＋收款」对已结账的单现在回 20024，这次不改。
结账单本身付清之后再记现金，现在就回 20024，两边都收不进去，不会多出一笔。

**会红的测试**：上面那条改完断言先红；另加「同一请求键重送，仍回改规则之前记下的那条」。

**已实现（2026-12-26）**：先红后绿。`BizOfflineRecordFlowTest` 38 条、`StoreOrderCollectionServiceTest` 15 条全过；以前记下的，重送、更正、作废照旧。真实流程 `FoodPostpaySceneNativeIT` 7 条、`FoodTakeawayOrderChannelNativeIT` 3 条过，桌单与后付外带的结账单照常收现金。

## §3 丙21：订单异常

**现状**：列表已经是 `biz:order:view`，也已经回 `tableNo`，收银员看得到。处理是 `biz:aftersale` 或 `biz:verify`，后者服务员、收银员都有。默认提醒只发服务员。

| 文件 | 改什么 |
|---|---|
| `BizOrderExceptionController` | `resolve` 只认 `biz:aftersale` |
| `FoodNoticeServiceImpl#defaultRule` | `FOOD_ORDER_EXCEPTION` 回两条：`WAITER`、`CASHIER`；其余事件仍一条。`remind` 里给默认规则套文案的地方改成对每一条都套 |

- **谁会受影响**：餐饮三个角色里只有店长有售后权限。改完后服务员、收银员不能再「补送厨房」「已口头通知」，要找店长。这是用户定的。
- 平台支持端走自己的入口，不受影响。
- 收银、服务员各一条，互不抢；哪台设备领由它登记的种类定。店里没有收银设备时，收银那条 10 分钟后自动过期。
- 去重与撤回按「来源加对象」，现有唯一键 `uk_notice_delivery_source` 已经包含对象，不改表。

**会红的测试**：`FoodRolePermissionTest` 加「店长能处理，服务员、收银员回 70006，三个角色都能看列表」；`FoodNoticeServiceTest` 的 `orderExceptionsRemindByDefaultAndAreClearedOnceHandled` 改成两条都生成、文案都对、处理后都不播；`FoodNoticeInboxTest` 同一组；另加「设过规则又停用的，两条都不发」。

## §4 丙23：预结单、结账单繁体

**文字归谁**：

| 在哪 | 有哪些字 | 归谁 |
|---|---|---|
| 公共打印模块 `backend/print/print-core` | 票头「预结单 · 未结账 · 非支付凭证」「餐饮结账凭证 · 已结清」；栏名「来源单号、桌号、账单版本、待结金额、桌号/取餐号、结账单、应收、实收、业务时间」；「金额单位」；小票号、原票号、补打、加印、冲销、续页、原因等标记 | **公共模块，零售与美业共用，要先定谁改** |
| 餐饮 `FoodPrintServiceImpl` | 「（赠送）」、付款方式「赠送」「门店订单」、商品名缺时的「餐饮」 | 餐饮 |
| Pocket | 没有。P3 自己印的收款小票是另一张，已是繁体 | 不用改 |

厨房票已经走过同一条路：餐饮在快照里写 `locale`，打印模块按它选字（`453ac97a5d`、`c539ec561d`，都是餐饮这边改的公共模块）。**建议照旧由餐饮改**，只加一条「快照写了繁体才换字」的分支，零售、美业的票没有这个栏位，走原路。

| 文件 | 改什么 |
|---|---|
| `FoodPrintServiceImpl#bill` 及 `checkout` | 台港澳的店写 `fields.locale=zh-Hant`，上面几处改繁体 |
| `print-core` 新类 `FoodBillWords` | 平台默认文字的简繁对照，只管 `PRE_BILL`、`CHECKOUT` 两种票 |
| `CompactReceiptRows`、`DefaultPrintDocumentCompiler` | 栏名、票头经它换字；门店自己改过的栏名不在对照里，原样印 |
| `CompactPrintLayout#apply` | 标记文字按繁体选；对照表已有的几句直接用 |

**不做**：菜名、门店名、桌名不转，商家填什么印什么。模板内容与场景目录不改，所以不用重发模板。
已经冻结的票补印时仍是原来的字。

**会红的测试**：`FoodPrintServiceTest` 断言台湾店的快照有 `locale`、付款方式是繁体，大陆店没有；`CompactReceiptAcceptanceTest` 用两种票各印 58、80 两个宽度，断言没有简体残留，再断言零售小票与改之前逐字相同。

**已实现（2026-12-26）**：`UnchangedReceiptLayoutTest` 的基准文件一个字没改，照过，证明没写 `zh-Hant` 的票逐字、逐座标与改之前相同；`CompactReceiptAcceptanceTest` 11 条过，两种票各印 58、80 宽度都没有简体残留；`FoodPrintServiceTest` 断言台湾店有 `locale`、大陆店没有。
没做的两处：旧版式（不是 `COMPACT_V2`）的模板不换字，内置模板都不是旧版式；操作人自己填的原因照填的印。

## §5 丙17：预订电话与「未到」

**现状**：姓名存在 `contact_ref`，接口从来不回；电话没有栏位，App 填了就丢。「未到」要等预订时段结束。

### 库

表在行业库 `n_industry`，照行业库流程出脚本，不用交易库那种审查单：

```sql
ALTER TABLE `fnb_reservation`
  ADD COLUMN `contact_phone` varchar(32) DEFAULT NULL COMMENT '预订人电话，明文；没留为空' AFTER `contact_ref`,
  MODIFY COLUMN `contact_ref` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '预订人姓名';
```

- 私有迁移 `V51`，执行稿 `deploy/ume/food-tables/20-n_industry-reservation-phone.sql` 与回退稿。查过所有分支，`V51` 与 `20` 都没被占用。
- 新包启动时会查这一列，所以**先执行脚本、再换包**。旧包不认识这一列也照常读写。
- 回退会丢掉已存的电话，回退稿在有数据时停下，先要人确认。
- **明文存**：同一个库的外送收货电话 `fnb_cart_delivery.receiver_phone` 就是明文。旧注释写「加密联系方式引用」，实际从来没加密过，顺手改对。

### 接口

地址都不变，用已有的固定地址 `reservation/create`、`update`、`list`、`get`、`no-show/create`。

- 建、改多收 `contactPhone`，可空，最长 32；只收数字、空格和 `+ - ( ) #`，至少 3 位数字。不按国家校验，市话、分机都要能存。
- 改预订时：不带这个栏位＝电话不动，空字符串＝清掉。这样旧 App 改期不会把电话抹掉。
- 列表、详情多回 `contactRef`、`contactPhone`、`noShowFrom`。
- **写接口的回应不带姓名电话**：它们只要 `biz:verify`，而且回应会存进平台库的防重记录，带上就等于在别的库多存一份电话。App 写完重读详情即可。操作记录、事件、日志也都不带。
- 请求摘要里空的 `contactPhone` 不参与计算，换包前后同一个请求键重送仍认得。

### 「未到」

`noShowFrom` ＝ 预约开始加 15 分钟；预订时段不到 15 分钟的，取时段结束。早于它回 10409。
标了之后桌子马上放出来，不能改回；客人后来到了，照没预订的客人开台。
预点的菜照旧取消。15 分钟写成一个常量，不做门店设定。

| 文件 | 改什么 |
|---|---|
| `ReservationContracts`、`ReservationVO` | 加栏位 |
| `FnbReservation`、`ReservationServiceImpl` | 存、读、15 分钟；查询与写分开组装回应 |
| `FoodSchemaValidator` 与 5 份测试建表 | 加列 |
| `deploy/ume/food-tables`：20 号执行稿、回退稿、`README.md`、`verify-local.sh` | 新增、登记 |

**已实现（2026-12-26）**：预订相关与建表的测试 87 条全过（真 MySQL 9.7.4）；`verify-local.sh` 从零建库、逐份回退、再重建，每步结构一致。
与原设计不同：`ddl/06-n_industry.sql`、`final-tables.sql` 没改，那两份是换库当时的定稿，后来各次加列都写在 `food-tables` 的编号脚本里；接口清单没有变化，它不列栏位。

**会红的测试**：`ReservationLifecycleTest` 加：过 14 分 59 秒被拒、满 15 分钟成功；短时段取结束时间；带电话建了能在详情读到，建立的回应与防重记录里都没有；改期不带电话不抹掉，空字符串清掉。`ReservationApiTest` 加：没有 `biz:order:view` 的读不到；电话带字母回 400。`ReservationServiceTest` 在真表上读写一次。

## §6 丙22：授权单绑单号与减额

照[方案](餐饮-店长授权绑定金额-方案.md)的甲案。

### 库

`n_base.mch_manager_grant` 加一列 `amount_minor`，单号用现有的 `order_no`。见[审查单](审查单-平台库-店长授权单加减额-2026-12-26.md)。
**必须先加列、再换后端**：新包签发授权单时会写这一列，没有它，退款、赠菜的授权也会一起失败。

### 接口

`POST /biz/auth/manager-grants` 多收两个可空栏位 `orderNo`（最长 32）、`amountMinor`（大于 0）。要么都带、要么都不带，否则 10400。离线补报不变。

核销规则：

| 授权单 | 打折（新核销） | 赠菜、终端退款、储值退款（原核销） |
|---|---|---|
| 没绑 | 拒，`UNBOUND` | 照旧 |
| 绑了，单号相同，减额不超过 | 过 | 拒，`MISMATCH` |
| 单号不同 | 拒，`ORDER_MISMATCH` | 拒 |
| 减得比批的多 | 拒，`AMOUNT_EXCEEDED` | 拒 |

都回 70103，原因在 `data.reason`。被拒不算用掉。同一次结账重送，先比单号与减额，再认「就是它自己用掉的」。

| 打折的地方 | `orderNo` 填 | 减额取自 |
|---|---|---|
| 后付整桌 | `checkNo` | 试算 `discounts` 里 `kind=MANUAL` 的合计 |
| 后付外带 | `batchNo` | 同上 |
| 先付下单 | `cartNo` | 报价 `discounts` 里**第一笔** `kind=MANUAL`；后面同名的是抹零，不算 |

| 文件 | 改什么 |
|---|---|
| `ManagerGrantPort`、`ManagerGrantPortImpl` | 加 `consumeFor(…, orderNo, amountMinor)`，原来的不动 |
| `ManagerGrantService`、`BizManagerGrantController` | 签发多两个栏位；核销改成先查对不对得上、再用一条 UPDATE 用掉；原核销遇到绑过的回 `MISMATCH` |
| `ManualDiscounts` 与两个调用处 | 三处打折改用新核销，带上单号与减额；先付取减额的写法与 `recordPlacement` 共用 |
| 测试里自己实现 `ManagerGrantPort` 的 1 处（`StoreOrderMysqlTest`） | 补方法，断言不改 |

**会红的测试**：`BizManagerGrantFlowTest` 加上表每一格，再加「被拒后仍可用」「只带一个栏位回 10400」；`DiningPostpayCheckoutTest`、`DiningOrderServiceTest` 断言三处送出去的单号与减额，后付外带是批次号；先付带抹零的单，减额不含抹零。赠菜、终端退款、储值退款原有的测试一行不改。

**已实现（2026-12-26）**：`BizManagerGrantFlowTest` 10 条在 H2 与真 MySQL 9.7.4 各过一次，含「两个请求同时核销同一张，只成一个」跑 10 轮；真 MySQL 上的 `FoodMenuPricePostpayNativeIT` 10 条过，三处打折送出的单号与减额由 `DiningPostpayCheckoutTest`、`DiningOrderServiceTest` 断言。终端退款、储值退款的测试没有改，照过。
与原设计不同：
- 单号不放进 UPDATE 的条件。库的排序规则不分大小写，会出现「用掉了却回拒绝」，所以先查再用。
- 先查再用带来一个新问题：调用方在事务里、授权单又刚好在中途被用掉时，普通读看到的是旧样子，会把「已用过」说成「过期」，同一请求重送也被拒。用掉失败后改成带锁读，测试在真 MySQL 上先红后绿。
- 平台库脚本是 `V13__manager_grant_amount.sql` 与执行稿 `deploy/ume/n-base-four-domains/31-manager-grant-amount.sql`，只在本机跑过，**正式库没有执行**。

## §7 给 Pocket 的

错误码都没有新增。旧 App 对新后端、新 App 对旧后端的结果：

| 件 | 栏位 | 错误码 | 旧 App ＋ 新后端 | 新 App ＋ 旧后端 |
|---|---|---|---|---|
| 丙24 | 无 | 20052，文案改成「點菜單不能單獨收款，請結帳後在結帳單上收款」 | 没有入口，碰不到 | 同左 |
| 丙21 | 列表照旧，`tableNo` 已有；处理按钮看 `biz:aftersale` | 没权限 70006 | 服务员看得到按钮，点了提示没权限 | 正常 |
| 丙23 | 无 | 无 | 正常 | 正常 |
| 丙17 | 建、改送 `contactRef`（姓名）、`contactPhone`；列表与详情回 `contactRef`、`contactPhone`、`noShowFrom`（UTC 时刻，到了才亮「未到」）。写接口的回应没有姓名电话，要重读 | 太早标「未到」10409；电话格式不对 10400 | 正常，只是没有电话 | **建、改预订失败**，所以后端先换 |
| 丙22 | 申请授权时带 `orderNo`、`amountMinor`，取值见 §6 的表。减额变大就重新申请 | 70103，`data.reason` 见 §6 | **打折每次都被拒**，所以 App 先发 | 正常，多带的栏位被忽略 |

丙22 店长当场看到的减额，要与送出去的 `amountMinor` 是同一个数。

## §8 测试怎么跑

只跑上面点名的类，加餐饮守门类（`Food*Guard*Test`、`Food*Boundary*Test`、`FoodArchitectureTest`、`CheckClosingTest`，带 `-fae`）。动到 `shop-base`、网关与文案，再加 `CoreIndustryNeutralTest`、`BackendI18nParityTest`。不跑全量。
写的次序：丙21 → 丙17 → 丙22 → 丙23，互不依赖；丙24 最后写。

## §9 审过的决定（2026-12-26）

1. 丙24：用户定由餐饮改零售那一处，范围只限 §2 的表。
2. 丙23：公共打印模块由餐饮改，和厨房票那次一样；必须有测试证明没写 `zh-Hant` 的票逐字不变。
3. 丙17：电话明文存。
4. 丙22：审查单结构审过；执行仍要用户另外批准。被拒后授权单仍可用，要有并发测试：两个请求同时核销同一张，只成一个。
5. 上线次序写进[开业后第一次更新](../../deploy/ume/food-release/next-update.md)。

## §10 丙26：预订与订单异常的收尾（X94～X97）

规则用户 2026-12-26 已定（清单第 117、118 项）。四件都只动餐饮，只进 `v2`；分支 `claude/food-reservation-wrap-aacce0`，每件一个提交。

| AC | 需求 | 落点 |
|---|---|---|
| F1 | 桌上有客人时，从现在起 3 小时内开始的预订不收；刚好 3 小时与更晚的照收。建立、改期同一条规则 | `ReservationServiceImpl#allocate` |
| F2 | 被挡时说得出原因，错误码不变 | 新 `ReservationRefusal`，放 `data.reason` |
| F3 | 到了预订时间桌子还没空：不能坐这桌，但能换桌再入座 | `change` 放行「时间没动、还没结束」的预订 |
| G1 | 没点过菜就取消开桌或作废，预订回「待到店」，能再入座、取消、标「未到」 | `CheckServiceImpl` 收尾时叫 `ReservationServiceImpl#unseat` |
| G2 | 点过菜的、正常结帐的、先付单接手的，预订不动 | 只认「作废、已放台、没有任何点菜与结帐」的帐单 |
| G3 | 重送、中断、并发都对 | 见 §10.2 |
| H1 | 预订能写备注，看得到的人与电话相同 | `fnb_reservation.note` |
| I1 | 整单退菜没填原因时，默认原因跟着操作人 App 的语言 | 词条 `food.return.not_sent` |

### §10.1 桌上有客人时只挡 3 小时内的（X94）

- 「现在」用注入的 `Clock`，整个 `ReservationServiceImpl` 的业务判断同用一个。`开始 < 现在 + 3 小时` 才看桌上有没有人；预订之间的重叠照旧每次都查。
- 3 小时写成常量，不做门店设定；与「預訂前留桌」分钟数无关，那个只管散客，照旧。
- **改期**：时间没动、桌也没换的，不再问桌上有没有人。不然下午收下的晚间预订，临近时想改个备注都会被拒。
- **到时桌子还没空**：入座被拒、预订原样留着；店员改到另一张空桌，再入座。现在有一处会卡住：过了预约时间就不能再改（只收将来的开始时间）。改成「开始时间没动、而且还没结束」也可以改。

原因 `data.reason`（错误码仍是 10409）：

| 值 | 什么时候 | 哪些接口 |
|---|---|---|
| `TABLE_IN_USE` | 桌上有客人：建、改是 3 小时内；入座是现在 | 建、改、入座 |
| `TABLE_RESERVED` | 这段时间已有别的预订 | 建、改、入座 |
| `TABLE_CHANGED` | 桌台资料变过，刷新再来 | 建、改 |
| `TABLE_TOO_SMALL` | 座位不够 | 建、改 |
| `TABLE_TO_CLEAN` | 桌子待清 | 入座 |

别的 10409 没有 `reason`，照旧。

**已实现（2026-12-26）**：先红后绿。`Reservation*Test` 41 条、`CatalogOperationsAcceptanceTest` 9 条过；真 MySQL 整链 `FoodReservationPreorderNativeIT` 12 条过，含「2 小时后的不收、4 小时后的收下、到时没空换桌再入座」。

### §10.2 取消开桌后预订回到待到店（X97）

**现状**：入座后预订是 `ARRIVED` 并挂着帐单号。取消开桌、作废只改帐单与桌台，没人回头改预订。

**状态**：`CONFIRMED →（入座）→ ARRIVED →（没点过菜就取消开桌／作废）→ CONFIRMED`，帐单号清空，版本加 1。之后与普通待到店的预订一样。

**哪些帐单算**：`VOIDED`、`RELEASED`、没有任何点菜与结帐记录（沿用取消开桌现有的「没点过菜」）。
先付单接手时作废的空帐单不是 `RELEASED`，不算；并桌是 `MERGED`，不算。送厨失败过的单留有记录，算点过菜，预订不动。

**怎么接**（跨模块，状态加补偿）：

1. 帐单一侧照旧先提交作废，再结束占台、关购物车。
2. 都做完后，在事务外确认没点过菜，再叫预订一侧。预订自己开一个事务，只写预订的表：锁预订 → 核对仍是 `ARRIVED` 且帐单号相同 → 锁桌 → 改状态 → 写一条 `RESERVATION_UNSEATED` 操作记录。
3. 这一步失败不影响取消开桌的结果，记日志；`TABLE_RECOVERY` 任务每轮扫一天内作废的帐单补做。同一请求重送也会补做。

**桌位**：预订的桌位记录入座时没有删，状态回来就重新占住原来的时段。

- 期间被**别的预订**订走的桌：不抢回来，从这笔预订里拿掉。两笔同时占一张桌，会互相挡住，谁都入不了座。桌位拿光了，预订仍在待到店，`tableNos` 是空的，店员改桌后再入座；也能直接取消、标「未到」。
- 期间**散客**坐了：桌位照留，和 §10.1「到时桌子还没空」一样换桌。
- 入座后换过桌的：回到预订原来的桌，不是最后坐的那张。

**再入座**：开台的请求键原来只由预订号决定，第二次会拿回已作废的那张帐单。改成退回过的预订带上退回时的版本号，每次退回后是新的一张；中断后接着开台、后台回收用同一个算法。
旧的入座请求在取消开桌之后才重送的，不再开台，回预订现在的样子。

**预点的菜**：已放进旧车、还没下单的退回草稿，再入座时重新送。放车的请求键带上帐单号、购物车号，不然第二次会被当成重复请求拒绝。已取消、店员已结束的不动。

**并发**：都靠预订那一行的行锁加状态核对。取消开桌与入座撞上，入座看到的不是待到店就回 10409；两个取消开桌只退回一次。

**预点的菜还在车里**：取消开桌照旧先被 `CART_NOT_EMPTY` 挡住，店员清掉购物车再取消。

**已实现（2026-12-26）**：先红后绿。`ReservationLifecycleTest` 24 条；真 MySQL 整链 `FoodReservationPreorderNativeIT` 19 条过，新增的看：取消开桌与重送、旧入座请求晚到、连续三次入座各是一张帐单、放台后作废、标未到、桌子已订给别人、预点的菜只送一次、点过菜的不动、中断后补做；取消两次＋补做＋旧入座请求＋取消预订同时发生跑 5 轮，只退回一次。

### §10.3 预订备注（X96）

`n_industry.fnb_reservation` 加一列 `note varchar(200)`，可空，放在 `contact_phone` 后面。私有迁移 `V52`，执行稿 `deploy/ume/food-tables/21-n_industry-reservation-note.sql` 与回退稿，写法同 20 号；有数据时回退会停下。

- 建、改多收 `note`，最多 200 字，存之前去掉首尾空白。
- 与电话同一套：改的时候不送＝不动，空白＝清空；空的不进请求摘要；只有列表与详情回，写接口的回应、操作记录、事件、日志、推送都不带。
- 新包启动会查这一列，**先执行脚本、再换包**。`V52` 与 `21` 查过所有分支，没被占用。

**已实现（2026-12-26）**：先红后绿。真 MySQL 9.7.4 上 21 号执行（`INSTANT`）、重复执行、有数据回退停下、没数据回退、再执行都试过，`verify-local.sh` 通过；`FoodPrimaryDatabaseTest` 27 条、`FoodServerPrimaryDatabaseTest` 过。契约快照只新增 `note`。正式库还没执行。

### §10.4 整单退菜的默认原因（X95）

`OrderExceptionServiceImpl` 写死的「没有送到厨房」改成词条 `food.return.not_sent`，四种语言，写法同 `food.fee.*`。存下来的是操作当时那种语言；已存的旧资料不改。

**已实现（2026-12-26）**：先红后绿。`PaidReturnRefundTest` 79 条过，四种语言各退一次、存下来的原因都对，店员自己写的照写的存；`BackendI18nParityTest` 7 条过，它扫词条用处的范围加了 `OrderExceptionServiceImpl`。

### §10.5 改哪些文件

| 件 | 文件 |
|---|---|
| X94 | `ReservationServiceImpl`、新 `support/ReservationRefusal`、`FoodAutoConfiguration` |
| X97 | `ReservationServiceImpl`、`CheckServiceImpl`、`FoodMaintenanceServiceImpl`、`ReservationPreorderLifecycle`、`ReservationPreorderServiceImpl`、`FoodBusinessOperationsMapper`、`FnbReservation`（帐单号能写回空） |
| X96 | `ReservationContracts`、`ReservationVO`、`FnbReservation`、`ReservationServiceImpl`、`FoodSchemaValidator`、`V52`、21 号两份脚本、`README.md`、`verify-local.sh`、测试建表、契约快照 |
| X95 | `OrderExceptionServiceImpl`、`messages*.properties` 四份 |

### §10.6 给 Pocket 的

| 件 | 栏位与原因 | 旧 App ＋ 新后端 | 新 App ＋ 旧后端 |
|---|---|---|---|
| X94 | 见 §10.1 的表 | 正常，只看得到 10409 | 没有 `reason`，照原来的提示 |
| X97 | 取消开桌后重读预订；`tableNos` 可能是空的，要先改桌 | 正常 | 预订仍是已入座 |
| X96 | 建、改送 `note`；列表、详情回 `note` | 正常，没有备注 | **建、改预订失败**（不认识的栏位会拒收），所以后端先换 |
| X95 | 无 | 正常 | 正常 |
