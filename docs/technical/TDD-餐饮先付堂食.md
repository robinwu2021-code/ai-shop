# TDD-餐饮先付堂食（M11）

状态：已确认（12-21）；第 1–6 步都已实现（3b、5、6 在 M9 合进 v2 之后做，12-21）；第 6 步的整条链在本机以跨模块测试跑通，宿主级原生测试在 v2 上起不来（见 §2.15）
关联需求：[餐饮点餐-开发方案](design/餐饮点餐-开发方案.md) §6 M11、待定 P-1；[模块清单与流程](design/餐饮点餐-模块清单与流程.md) §1、§6「先付后吃」、待定 P-1～P-4；[开发任务与接口清单](design/餐饮点餐-开发任务与接口清单.md) 任务 16、17、18
上游 TDD：[主链](TDD-餐饮点餐主链-迁行业库与状态加补偿.md)（M3 入桌、M4 购物车、M5 下单、M8 结帐）、[事件与旁路](TDD-餐饮点餐事件与旁路.md)（`DINING_ORDER_PLACED` 归本文）
创建：2026-12-21 · 最后更新：2026-12-21

档位：1（端点入参与返回加字段、新事件类型、顾客端两个新端点；不建表；交易库不动）。

**12-21 用户定 P-1：做完整的先付堂食**，不是只补先付超时。本文是它的设计与分步；每一步开工前再出确认单（开发方案 §6.6）。

## §0 对账一 · 需求 → 设计

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 先付门店顾客扫桌码入桌：会话只带桌号，不建预点单、不占台 | 已有（M3 第三步）；本文只补「先付会话能建堂食车」 |
| AC2 | 先付堂食的购物车挂桌号，同桌扫码的人看得到同一辆车（P-3） | 第一步：购物车按「先付桌车」建与找 |
| AC3 | 下单：批次待付并建零售订单；批次记桌号；先付堂食不合规时在写批次之前拒绝 | 第一步：下单入口校验前移、批次冻结请求带桌号 |
| AC4 | 付清才进厨房：付清后下单模块受理（BOUND → ACCEPTED），受理事件驱动出品、打印；不靠顾客再点一次「完成」 | 第二步：沿用付款事件 → 恢复作业 → 受理，放开堂食 |
| AC5 | 出品、打印、上菜按批次的桌号显示，不依赖预点单 | 第二步：出品与打印取桌号的地方改为「预点单没有就取批次的桌号」 |
| AC6 | 顾客取消没付的先付单：零售订单、批次、限量、结帐单一起收，购物车解锁 | 第三步 |
| AC7 | 超时没付：餐饮自己扫，零售订单已关就作废批次、放限量、取消结帐单、解锁购物车；结帐单不再被轮询反复领取 | 第三步 |
| AC8 | 先付的节点有事件：待付、撤单、超时作废（`DINING_ORDER_PLACED`）；先付结帐单的变化（`DINING_SETTLEMENT_CHANGED`） | 第一步、第三步各自发 |
| AC9 | POS 桌台图能看出先付桌上有人（P-1 的显示问题） | 第四步，做法待用户定（§2.3） |
| AC10 | 员工端代客先付：POS、服务员代点，下单待付，当面收款或顾客扫码付，付清进厨房 | 第五步，依赖零售侧（§2.5） |

**孤立项**
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。
- 本文**不做**：先付带券、积分、储值（M8+／M9）；先付一桌多张订单合并展示的规则（P-2，第四步只给最小展示）；换库（用户排）。

## §1 现状与影响面

### 1.1 现在先付走到哪（12-21 读代码核对）

| 环节 | 现状 | 代码 |
|---|---|---|
| 入桌 | 先付门店扫码：会话只带桌号、权限只有 `TABLE_MENU`，不找预点单 | `DiningSessionServiceImpl#startCredentialSession` |
| 购物车 | 顾客会话不挂预点单时，只能建 `DINE_IN` 的车，车挂会话（`checkNo` 空）；车表**没有桌号列**，桌号只在会话上 | `CheckCartServiceImpl#customerCreateCart`、`createInput` |
| 下单 | 顾客先付要求登录（`buyerNo`）；`DINE_IN` 先付照样锁车、写批次、占限量，再调零售 `placeForService(DINE_IN, …)` | `DiningOrderServiceImpl#customerPlace` |
| 零售建单 | 先付 + 堂食在零售被拒（见 1.2） | — |
| 员工下单 | 只收 `POSTPAY`，先付直接拒 | `DiningOrderServiceImpl#staffPlace` |
| 结帐单 | 顾客按批次建结帐单、付款、完成；只认 `H5` + `PICKUP` + `PREPAY` 的批次 | `DiningCheckoutServiceImpl#customerBatch` |
| 付清受理 | 每 2 分钟轮询把冻结 / 收款中的结帐单重进 `customerFinalize` → `PrepaidBatchAcceptance.accept`（付款事件那条路能否找到先付结帐单见 1.2）。**付清自动受理已经有了**，只是只认自提；**顾客没建结帐单的 BOUND 批次没人管** | `DiningPaidEventConsumer`、`DiningTransactionRecoveryServiceImpl` |
| 绑定后的车 | 零售建单成功（BOUND）后马上关车 | `DiningOrderServiceImpl#bind` → `closePlaced` |
| 顾客取消 | 只把结帐单置取消；不取消零售订单、不动批次、不放限量 | `DiningCheckoutServiceImpl#customerCancel` |
| 超时 | 餐饮没有处理。BOUND 的批次没人管；结帐单被轮询反复领取 | — |
| 出品、打印的桌号 | 从预点单（占台记录）推出；没有预点单就没有桌号 | `FoodPrintServiceImpl#tableLabel` 等 |
| 先付门店开台 | 员工能开 `PREPAY` 的预点单并占台，之后下不了单；**Pocket 在先付门店就是这样开台，然后提示「先付款的桌单请由顾客扫码点餐」** | `CheckServiceImpl`；Pocket `RemoteDine.kt:724` |

### 1.2 零售侧（订单域）

12-21 读 `shop-core` 核对（路径均在 `backend/`）：

| 项 | 结论 | 位置 |
|---|---|---|
| 先付 + 堂食被拒 | `placeForService` 只收 `POSTPAY` 且履约为堂食或商家配送，否则 `PRICING_OWNER_UNSUPPORTED` | `IndustryOrderServiceImpl.java:286-288` |
| 只删那一处不够 | 先付要求登录且在用的买家（匿名桌客、`partyNo` 都拒）；SKU 的履约方式要含堂食；先付走普通订单类型（`KIND_NORMAL`）、库存生命周期 2，不走 `acceptUnpaid` | 同文件 :331、:1447-1487、:1055、:370/:848、:425 |
| 员工代下 | `staff=true` 时只收 `POSTPAY`、不许带凭证 | 同文件 :1413 |
| 支付截止 | 先付订单有 `payDeadlineAt` = 建单时刻 + 门店未付关单分钟数，初始 `WAIT_PAY` | 同文件 :1098、:802 |
| 超时关单 | `OrderAutoCloseJob` 每分钟把过期未付的单置 `PAY_TIMEOUT`、门店订单置已取消，释放库存与权益；**不发任何事件** | `OrderServiceImpl.java:4176-4241` |
| 查单 | 端口有 `query(identity, 下单键)`、`get(identity, 订单号)`，能拿到订单与门店订单状态 | `IndustryOrderPort.java:292-296` |
| 取消未付订单 | **端口没有。** `cancel`/`cancelForStore` 只撤还没落定的意图，已 BOUND 的拒绝；`OrderService.closeUnpaid` 有，但没开到端口 | `IndustryOrderServiceImpl.java:594`、`OrderServiceImpl.java:4283` |
| 员工收款 | 门店收款两个端点只认 `admission_kind='STORE_SALE'` 的门店订单；行业端口建的单默认 `LEGACY_FUNDED`，**员工收不了** | `StoreOrderGate.java:15`、`StoreOrderWriter.java:26` |
| 付款事件 | 餐饮的 `recoverPaid` 按结帐单行上的门店订单号找结帐单；先付结帐单能不能这样被找到没核实，确定能兜底的是每 2 分钟轮询（结帐单冻结 / 收款中都会被重进 `customerFinalize`） | `DiningTransactionRecoveryServiceImpl.java:235` |

**所以要订单域做的（M9 需求，交给订单域会话）**：
1. `placeForService` 放开「先付 + 堂食」（顾客：登录买家；员工：员工代下、无买家）。
2. 端口加「取消未付订单」（包 `closeUnpaid`，按下单键或订单号）。
3. 行业端口建的先付堂食单能被门店收款端点收（`admission_kind` 或放宽闸门）。
4. 超时关单发 `STORE_ORDER_CANCELLED`（已在 M9 清单里）。

订单域回覆（12-21）：第 4 项已做（`claude/focused-solomon-a16c38` 的 cb9fbe062，未进 v2）：超时关单在同一事务发 `StoreOrderCancelled`，
`event="TIMEOUT"`、`caller=FOOD`，餐饮的 `DiningPaidEventConsumer` 收得到。1–3 排在 M9 TDD 步骤 7（7a 放开先付堂食与员工代下、
7b 端口加取消未付订单、7c 行业单当面收款），在 M9 步骤 3 之后、6 之前，没开工。第 3a 步可以用这个事件做更快的触发，轮询照样兜底。

### 1.3 影响面

- 会被改到的：`CheckCartServiceImpl`、`DiningOrderServiceImpl`、`DiningCheckoutServiceImpl`、`DiningTransactionRecoveryServiceImpl`、`FoodPrintServiceImpl`、出品取桌号处、`FoodTableViewServiceImpl`（第四步）；控制器只加字段与两个顾客端端点。
- 明确不受影响的：后付全链；先付自提（第二步起放开的是 `DINE_IN`，自提的判断不变）；渠道订单；Pocket 在调的 37 个接口的入参与返回（第四步只在新路径上加字段）。
- 不动的表：不建表、不加列。理由见 §2.1。

## §2 方案

### 2.1 不加列：桌号放哪

批次表、购物车表还在主数据源（换库在 M8 之后、由用户排）。在那里加列就要在餐饮私有迁移链加 V39，或改交易库，两者都不做。所以换库之前：

| 要记的 | 换库前放哪 | 换库时 |
|---|---|---|
| 批次的桌号 | 批次的冻结请求（`frozen_request` JSON）里加 `tableNo`，下单时从会话取 | 行业库的批次表加 `table_no`，冻结请求里的保留作对照 |
| 车挂哪张桌 | 不记在车上：车仍挂建车那个会话；同桌的人找车时，先问入桌模块「这张桌上开着的先付会话有哪些」，再在购物车自己的表里按会话号找开着的堂食车（不跨模块连表） | 行业库的车表加 `table_no`，按桌号直接找；唯一键「一张桌一辆开着的先付车」 |

这两栏加进换库清单（主链 TDD「换库本身还剩的」）。

### 2.2 先付堂食的一单怎么走（状态加补偿）

| 步 | 模块 · 动作 | 中间状态 | 断在这里怎么补 |
|---|---|---|---|
| ① | 购物车锁车：开着 → 提交中 | 车提交中 | 现有：5 分钟超时补做（规则见下） |
| ② | 下单写批次（准备中），冻结请求带桌号；占限量 | 批次准备中、限量已占 | 现有：恢复作业作废准备中、放限量 |
| ③ | 调零售建先付堂食订单（事务外，批次号作键） | 批次结果未知 | 现有：恢复作业按批次号查零售 |
| ④ | 下单绑定：批次 → BOUND；发 `DINING_ORDER_PLACED(PLACED)`；**车保持提交中，不关** | 批次 BOUND、车提交中 | 第三步：超时作废 |
| ⑤ | 结帐：顾客建结帐单（冻结）→ 付款 | 结帐单冻结 / 收款中 | 现有：轮询 |
| ⑥ | 付清：结帐单 → 已结（事件或轮询）→ 下单受理（BOUND → ACCEPTED，限量转消耗，发受理事件）→ 购物车关车 | 已结、未受理；已受理、车未关 | 现有：轮询重进 `customerFinalize`；车由「提交中」补做按「名下批次已受理 → 关车」收 |
| ⑦ | 出品按受理事件建出品单；打印按受理事件出送厨单 | — | 现有 |
| 撤 | 超时（零售到期自己关单，餐饮查到）/ 顾客取消（要零售端口能取消，M9）：零售订单已关→ 结帐单取消 → 批次 BOUND → CANCELLED、放限量 → 车解锁 → 发 `DINING_ORDER_PLACED(CANCELLED / EXPIRED)` | 零售已取消、批次还 BOUND | 第三步的超时扫描同一段代码重跑 |

**和现在不同的一处：先付绑定后不关车。** 理由：开发方案「超时撤单，购物车解锁，可改由他人提交」——车关了、行归档了就没法解锁。
因此购物车「提交中」超时补做的规则要分开：后付照旧（名下有已绑定或已受理的批次就关车）；先付是「名下批次已受理 → 关车；BOUND → 不动，等付款或超时；已取消 → 解锁」。

每个事务只写一个模块的表：①、⑥ 关车是购物车；②④⑥ 受理是下单；⑤ 是结帐；撤单里四个模块各自一步，顺序固定为「零售 → 结帐 → 下单 → 购物车」，每一步都可重跑。

### 2.3 P-1：POS 桌台图上先付桌要不要显示有人（待用户定）

| 方案 | 怎么做 | 好处 | 坏处 |
|---|---|---|---|
| **甲：推算（建议）** | 桌台视图多给一个「先付用餐中」：这张桌有待付（BOUND）的批次，或最近一次受理在 N 分钟内（门店设定，预设 90 分钟），或桌上有没过期的先付会话 | 不写占台表，没有「谁来清台」「忘了清台」的问题；先付本来就没有整桌结束这一刻 | 只是估计：客人吃得久会提早显示空；员工不能手动标「已清」（要的话再加一个只影响显示的标记） |
| 乙：轻量占用 | 第一次下单时写一条占台记录（不建预点单），员工清台或 N 分钟无新单自动放 | 和后付桌一样显示，换台、并桌的逻辑能沿用 | 多一个要补偿的跨模块步骤（下单 → 桌台）；自动放台仍是估计；员工得多一个清台动作；后付「占台 = 有预点单」的前提被打破，清台补做等多处要改 |

建议甲：先付的定义就是「不开台」，乙等于把开台的一半又做回来。甲的显示只在新路径（`POST /biz/x/food/...` 的桌台视图）上加字段，Pocket 用的旧路径不变，Pocket 要显示得自己改。

### 2.4 先付门店的员工开台（待用户定）

现状员工能在先付门店开 `PREPAY` 预点单占台，之后什么都做不了；Pocket 正是这样用的（开台后提示由顾客扫码点餐）。

- 建议：**本期不拒**。直接拒开台会让 Pocket 在先付门店点「开台」报错；等第五步员工代客先付做完、Pocket 换到新流程后，再把先付门店的开台改成拒绝（届时单独确认）。
- 本期只做：先付门店开出来的预点单上不能下单这一点在下单入口就拒（现在是写了批次才在零售被拒）。

### 2.5 员工端代客先付（第五步，任务 18）

- 员工在 POS 选桌（或不选桌）建车：来源 `POS` / `WAITER`、`DINE_IN`、不挂预点单，桌号放冻结请求（同 2.1）。
- `staffPlace` 放开 `PREPAY`：锁车 → 写批次 → 调零售建先付订单（员工身份、无买家）→ BOUND。
- 收款两种：① 员工当面收（现金、扫顾客付款码）走零售的门店收款；② 顾客扫码付（给顾客一张付款码）。付清后同 2.2 ⑥。
- 下单、结帐、受理三处的「必须是顾客本人、必须线上支付」要放开为「员工代下、员工收款」。
- 零售现在三处不行：员工代下只收后付、行业端口的单员工收不了款、匿名桌客不能先付（见 1.2）。标为**依赖 M9**。
- 员工代下的单没有买家，顾客扫码付时谁付都行；结帐单的「买家本人」校验要改成「持有付款码」。

### 2.6 事件

| 事件 | 动作 | 何时发 | 投递 | 分区键 |
|---|---|---|---|---|
| `DINING_ORDER_PLACED`（新） | `PLACED` | 先付批次绑定（BOUND）的事务里 | 直发（同开发任务清单 §1 的表） | `FOOD:BATCH:{batchNo}` |
| | `CANCELLED` | 顾客或员工撤单，批次 → CANCELLED 的事务里 | 直发 | 同上 |
| | `EXPIRED` | 超时作废，批次 → CANCELLED 的事务里 | 直发 | 同上 |
| `DINING_ORDER_ACCEPTED`（已有） | — | 付清受理；载荷加 `tableNo`（可空），出品、打印、同步推送用 | 必达 | 同上 |
| `DINING_SETTLEMENT_CHANGED`（P1 已有） | `STARTED`、`CANCELLED`、`SETTLED` | 先付结帐单的建、取消、已结，在写结帐单的事务里 | 必达 | `FOOD:BATCH:{batchNo}`（先付没有预点单） |

旁路消费者（打印、同步推送）对 `DINING_ORDER_PLACED` 的用法：同步推送给同桌「等某人付款」；打印不用。

### 2.7 分步（每步开工前出确认单）

| 步 | 内容 | 依赖 M9 | 契约变化 |
|---|---|---|---|
| 1 | 先付桌车与下单入口：先付会话建堂食车、同桌找同一辆车；下单入口校验前移（不合规在写批次之前拒）；批次冻结请求带桌号；绑定后先付不关车，「提交中」补做分先付后付；发 `DINING_ORDER_PLACED(PLACED)` | 否（零售建单那一步用替身测；在零售放开之前，先付堂食在入口就拒，见下） | 新事件；会话权限多一个值 `TABLE_CART`；门店设定多一个能力值 |
| 2 | 付清进厨房：结帐单放开 `QR` / `DINE_IN`；受理事件带桌号；出品、打印取批次的桌号 | 否 | 受理事件载荷加字段 |
| 3a | 超时：扫 BOUND 的先付批次与它的结帐单，过了支付截止就用 `query` 查零售；查到 `PAY_TIMEOUT`/已取消 → 结帐单取消、批次作废、放限量、解锁车，发 `EXPIRED` 与先付结帐单事件；结帐单不再被反复领取 | 否（零售到期自己关单，餐饮查状态即可） | 新事件动作 |
| 3b | 顾客主动取消没付的单：先调零售取消，再同 3a 收尾，发 `CANCELLED` | **是**（端口没有取消未付订单，M9 第 2 项）；在那之前顾客取消只能等到期 | 顾客取消的入参不变 |
| 4 | POS 桌台视图显示先付桌（按 §2.3 定的方案） | 否 | 新路径的桌台视图加字段 |
| 5 | 员工端代客先付 | **是**（M9 第 1、3 项） | `staffPlace` 放开 `PREPAY`；员工收款入口 |
| 6 | 零售放开「先付 + 堂食」建单后，打开先付堂食的入口，跑通整条链 | **是**（M9 第 1 项） | 无 |

**在第 6 步之前**：第 1 步做完后先付堂食仍会在零售被拒；为了不再「先写批次、占限量才被拒」，入口按一个开关（门店设定能力清单加 `PREPAY_DINE_IN`，同 M3 的做法，不改表）判断：没开就在写批次之前拒，开了才往零售走。第 6 步在验收环境把这个开关打开。

### 2.8 第 1 步：实际做法（12-21，已实现）

用户确认的四项（「全部照建议」）：P-1 桌台图按待付批次推算、不写占台（**12-22 改定：要写占用历史**，见 `design/餐饮行业库-表清单-2026-12-22.md` §9.1）；先付门店员工开台这期不拒；桌号换库前放冻结请求；
门店设定加 `PREPAY_DINE_IN` 入口开关。依赖 M9 的 3b、5、6 先不做。

| 改了什么 | 落点 |
|---|---|
| 先付门店扫码入桌的会话权限多一个 `TABLE_CART`（原来只有 `TABLE_MENU`） | `DiningSessionServiceImpl#startCredentialSession` |
| 入桌模块新增只读查询「这张桌上能用桌车的会话号」（没过期、没撤、不挂预点单） | `DiningSessionService#tableCartSessions`（接口默认抛不支持，只有同进程实现） |
| 顾客建堂食车：会话有 `TABLE_CART` 时先问上面的查询，再在车表里按会话号找开着或提交中的 `QR` 堂食车，找到就返回那辆（几辆取最早） | `CheckCartServiceImpl#tableCart` |
| 顾客看车、改车：不挂预点单的车，除了建车的会话，同桌、两边都有 `TABLE_CART` 的会话也认；顾客改这种车不再校验建车会话是否还活着 | `CheckCartServiceImpl#customer`、`#sameTable`、`#locked` |
| 购物车对外：这辆车是不是先付桌车、在哪张桌 | `CheckCartService#prepayTable` |
| 下单入口：先付 + 堂食时，车不是桌车（挂了预点单）或门店没开 `PREPAY_DINE_IN` → 拒（`PRICING_OWNER_UNSUPPORTED`），在锁车、写批次、占限量之前 | `DiningOrderServiceImpl#prepayDineIn` |
| 先付桌车谁提交谁付：提交人要登录，不必是建车的人 | `DiningOrderServiceImpl#customerPlace` |
| 批次冻结请求加 `tableNo` | `DiningOrderServiceImpl.Frozen` |
| 先付堂食绑定后停在 BOUND（不要求受理），不做后付堂食那套冻结核对，不关车 | `DiningOrderServiceImpl#bind`、`#prepaidDineIn` |
| 「提交中」超时补做：先付堂食 BOUND 的批次不算「已送出」，车不关也不解锁 | `CheckCartMapper#acceptedPlacementCount` |
| 新事件 `DINING_ORDER_PLACED(PLACED)`：先付批次绑定的事务里发（自提的先付也发），路由到桌面同步，按桌号刷新 | `DiningOrderPlaced`、`FoodOutboxRouting`、`FoodTableSyncConsumer` |
| 入口开关 | `StoreTradingOptions.PREPAY_DINE_IN`（商家端的门店设定接口不收，同 `POSTPAY_DEFER_RETAIL_ORDER`） |

与 §2 的偏差：
- §2.7 原写「顾客建车、查车的返回加 `tableNo`」：没加。端上要桌号可读桌面视图；省掉一处契约变化。
- §2.1 的「车挂哪张桌」与设计一致；车上的 `FoodCartChanged` 事件只带预点单号，先付桌车改了行同桌**收不到**刷新信号（要么事件加桌号、要么等换库车上有桌号），留到第 4 步一起处理。

窄缝：
- 同桌两人同时第一次建车，可能各建一辆；之后都会找到最早那辆，晚的那辆没人再用。换库后车表加 `table_no` 与唯一键再堵。
- 先付堂食在零售那边仍被拒（M9 第 1 项），所以开关现在不能在验收环境打开；单测里零售建单用的是替身。

### 2.9 第 2 步：实际做法（12-21，已实现）

| 改了什么 | 落点 |
|---|---|
| 顾客按批次建结帐单、付款、完成：放开先付堂食批次（`DINE_IN`、不挂预点单）。先付堂食不再回头核对车：桌车凭桌码会话看，付款人不一定建过车，恢复作业也没有会话凭证；批次按提交人（买家）查得到就是本人。挂预点单的堂食批次仍拒 | `DiningCheckoutServiceImpl#customerBatch` |
| 付清受理后关车（先付堂食才关；自提在绑定时已关）。关车失败只记告警，购物车「提交中」超时补做看到批次已受理会关掉 | `DiningCheckoutServiceImpl#customerFinalize` |
| 打印送厨单的桌号：没有预点单就取批次冻结的桌号 | `FoodPrintServiceImpl#frozenTable`、`#labels` |
| 桌面同步：受理事件、出品事件找不到预点单时，按批次冻结的桌号刷新 | `FoodTableViewService#tableOfBatch`（接口默认空、远程实现空）、`FoodTableSyncConsumer` |

与 §2 的偏差：
- §2.6 原写「`DINING_ORDER_ACCEPTED` 载荷加 `tableNo`」：没加。这个记录有十几处构造调用；消费方要桌号改为按批次号查（`tableOfBatch`）。
- 独立部署时 `tableOfBatch` 走远程实现返回空：先付堂食的受理、出品不发桌面信号，靠连接的兜底刷新。独立部署现在没有流量（开发方案 §2.1 第 19 条）。

没有覆盖的：出品按受理事件给「堂食但没有预点单」的批次建出品单——读代码看建单不要求预点单（只有课程、后付不建单的判断用到），没有测试走过。

### 2.10 第 3a 步：实际做法（12-21，已实现）

| 改了什么 | 落点 |
|---|---|
| 每轮恢复（两分钟）扫「绑定后五分钟还没动、不挂预点单的先付堂食 BOUND 批次」，最久没动的在前，一轮 50 个 | `OrderBatchMapper#unpaidPrepaidDineIn`、`DiningTransactionRecoveryServiceImpl#expirePrepaid` |
| 逐个问零售（`IndustryOrderPort#get`，按提交人身份）：订单状态 `CANCELLED` / `CLOSED` 才算没付就关了，回零售订单号；别的状态不动，下一轮再问 | `DiningOrderService#closedUnpaidPrepay` |
| 结帐模块先取消：这张零售订单名下冻结或收款中的顾客结帐单 → `CANCELLED`，只写结帐单表；有确认收款的拒绝（零售已付不会关单，到这里是账不平，要人看）。取消后结帐单不在恢复的待办状态里，不再被反复领取 | `DiningCheckoutService#cancelClosedUnpaid` |
| 下单模块再作废：锁批次、仍是先付堂食 BOUND 才改 `CANCELLED`，同一事务发 `DINING_ORDER_PLACED(EXPIRED)`；提交后放限量（限量自己的事务）、解锁购物车。没放成、没解成由各自的超时补做按批次状态收尾 | `DiningOrderService#expirePrepaid` |
| 快速触发：零售的 `STORE_ORDER_CANCELLED`（`caller=FOOD`）到了，按门店订单号找 BOUND 的绑定，同一段收尾；轮询照样兜底 | `DiningPaidEventConsumer`、`DiningTransactionRecoveryServiceImpl#expireCancelled`（`withPrepayExpiry` 装绑定表） |

一步没做成不挡别的批次：结帐单没取消成就不作废，下一轮从头再来（零售状态是终态，重问无害）。

与 §2 的偏差与缺口：
- §2.6 先付结帐单的 `DINING_SETTLEMENT_CHANGED`：本步没发，12-21 补上（见 §2.12）。
- 零售的取消事件 `StoreOrderCancelled`：随 M9 进了 v2（a60aad41f）。
- 3b、5 之后改名：`closedUnpaidPrepay` → `unpaidPrepay`（回零售状态，已付也要用）、`expirePrepaid` 多一个动作参数、`expireCancelled` → `reconcileStoreOrder`（见 §2.13、§2.14）。
- 零售订单一直不关的 BOUND 批次会每轮被问一次；超过 50 个会挤掉后面的。零售按支付截止自动关单，正常不会积压。
- `EXPIRED` 事件在单测里没有断言载荷（先付的测试装配没有发件箱替身）；表面同步按动作不分，已有 `FoodTableSyncTest` 覆盖 `DINING_ORDER_PLACED`。

### 2.11 第 4 步：实际做法（12-21，已实现）

| 改了什么 | 落点 |
|---|---|
| 推算先付桌（§2.3 甲，不写占台表）：本店不挂预点单的先付堂食批次里，待付（BOUND）的，或 90 分钟内受理的，取冻结的桌号；再加上没撤、没过期、不挂预点单、权限带 `TABLE_CART` 的桌码会话所在的桌 | `FoodTableViewService#prepayDiningTables`（接口默认空、远程实现空）、`FoodTableViewServiceImpl` |
| 桌台列表新路径 `POST /biz/x/food/table/list` 每张桌多一个 `prepayDining`（true/false）；旧路径 `GET /biz/x/food/stores/{storeNo}/tables` 与 `table/get` 为空、不出现在响应里，Pocket 看到的形状不变 | `TableVO#prepayDining`（`@JsonInclude(NON_NULL)`）、`BizTableController#listTables` |

与 §2 的偏差与缺口：
- 「N 分钟（门店设定，预设 90）」：本步先用固定值，12-21 补成门店设定（见 §2.12）。
- `PocketContractShapeTest` 的形状快照按记录栏位比，`TableVO` 多了 `prepayDining`，已按测试说明重新生成（只加不减；旧路径 JSON 里为空不输出）。
- 后付门店也会在新路径上拿到 `prepayDining=false`（推算只找先付批次与 `TABLE_CART` 会话，后付门店恒为 false）。
- 三端前端还没用这个栏位；b-app 不调 `table/list`，Pocket 走旧路径，要显示得各自改。
- 先付桌车变动（`FoodCartChanged`）不给桌发同步信号、顾客桌面摘要 `customerView` 的车只列自己会话的车：同桌第二个人看不到共用车的变动推送，要自己拉。留给后续（不在本步范围）。

### 2.12 补做（12-21，不依赖 M9）

| 改了什么 | 落点 |
|---|---|
| 先付堂食结帐单发 `DINING_SETTLEMENT_CHANGED`：建结帐单 `STARTED`、顾客取消与超时取消 `CANCELLED`、付清 `SETTLED`，都在写结帐单的事务里；事件多一个 `batchNo`，没有预点单时聚合与流键按批次（`FOOD:BATCH:{batchNo}`）。自提、外送的先付结帐单不发（没有桌，也不让门店给后付结帐配的通知规则意外命中） | `DiningSettlementChanged#batchNo`、`DiningCheckoutServiceImpl#settlementChanged` |
| 桌面同步收到没有预点单的结帐事件，按批次冻结的桌号刷新；打印只打后付结帐单（原有判断），通知按批次号取模板字段（原有逻辑，先付桌的 `tableLabel` 为空） | `FoodTableSyncConsumer` |
| 先付用餐时长做成门店设定：能力清单写 `PREPAY_DINING_MINUTES:<分钟>`（1–1440），不写或写错按 90。和 `PREPAY_DINE_IN` 一样不经商家端接口（入座两项以外的能力仍拒），由后台写库；不加栏位、不动库表 | `StoreTradingOptions#prepayDiningMinutes`、`FoodTableViewServiceImpl#withPolicies` |

### 2.13 第 3b 步：实际做法（12-21，M9 合进 v2 之后）

| 改了什么 | 落点 |
|---|---|
| 顾客撤自己没付的先付堂食单：新端点 `POST /mp/x/food/batch/cancel`，请求体只有 `batchNo`；买家只取自登录（没登录 403），按买家找批次（员工代下的不在其中） | `MpOrderBatchController#cancel`、`BatchCommands.CustomerCancel`、`DiningOrderService#customerCancel` |
| 先调零售 `IndustryOrderPort#cancelUnpaid`（按下单时的身份，原因 `FOOD_CUSTOMER_CANCEL`）；回来的状态不是 `CANCELLED`/`CLOSED`（已付）就拒，批次照旧 BOUND | `DiningOrderServiceImpl#cancelUnpaidPrepay` |
| 零售关了再收尾：结帐模块取消这张零售订单名下的结帐单（同 3a 的 `cancelClosedUnpaid`），下单模块作废批次、发 `DINING_ORDER_PLACED(CANCELLED)`、放限量、解锁车（同 3a，动作参数分 `EXPIRED`/`CANCELLED`）。已撤的重试原样返回，不再去零售 | `withSettlements`（装配时按需取结帐服务，避免互相依赖）、`expirePrepaid(…, action)` |
| 员工撤先付单：原端点 `POST /biz/x/food/batch/cancel` 遇到不挂预点单的先付堂食批次，走同一段（员工口径，原因 `FOOD_STAFF_CANCEL`，版本照样核对） | `DiningOrderServiceImpl#staffCancel` |
| 零售关单发回的 `STORE_ORDER_CANCELLED` 带着原因；消费方按原因把事件记成撤单还是超时（撤单走到这里批次已作废，什么都不动；进程在零售关单后断掉的，由这一步补上并记 `CANCELLED`） | `DiningPaidEventConsumer`、`DiningTransactionRecoveryServiceImpl#reconcileStoreOrder` |

与 §2 的偏差：
- §2.7 写「顾客取消的入参不变」：原来没有顾客撤批次的端点（只有撤结帐单），所以新加一个端点，固定路径、参数在请求体，同餐饮接口规矩。三端与 Pocket 还没接。
- 顾客撤单要求登录买家；匿名桌客（只凭桌码会话）的先付单撤不了，只能等到期。

### 2.14 第 5 步：实际做法（12-21，M9 合进 v2 之后）

| 改了什么 | 落点 |
|---|---|
| `staffPlace` 收 `PREPAY`：只收不挂预点单的堂食车（挂预点单的先付仍拒、自提外送仍只收后付）；门店设定开了 `PREPAY_DINE_IN` 才往下走。请求体多一个可选 `tableNo`（只有先付收，后付带了是错的入参），须是本店在用的桌，冻结进批次 | `CreateStaffDiningOrderReq#tableNo`、`CheckCartService#activeTable`、`DiningOrderServiceImpl#staffPlace` |
| 零售建单用 `placeForService(…, DINE_IN, staff=true)`、模式 `PREPAY`（M9 7a 放开）；回来是已提交的先付单就绑定（BOUND、发 `PLACED`、车留在提交中），不要求后付的「待收款」 | 同上 |
| 收款走零售的门店收款（M9 7c：出码、付款链接、终端、现金；付清时合并支付单置已付、发 `StoreOrderPaid(caller=FOOD)`）。餐饮不另做收款入口 | 零售既有端点 |
| 零售已付、批次还待付：门店订单已付事件或每轮轮询（同 3a 的扫描）读一次零售——员工代下的按门店口径 `getForStore`，顾客下的按原身份 `get`——已付就交结帐模块：顾客还没付钱的结帐单取消（发 `CANCELLED`）、受理批次（同顾客线上付的受理：转消耗限量、发 `DINING_ORDER_ACCEPTED`）、关车。顾客线上付着的结帐单不动 | `DiningOrderService#unpaidPrepay`、`DiningCheckoutService#acceptPaidPrepay`、`reconcileStoreOrder` |

与 §2 的偏差与缺口：
- §2.5「顾客扫码付时谁付都行、结帐单改成持有付款码」：没做。员工代下的单让顾客扫零售出的码（M9 7c 的出码），不经餐饮的结帐单；顾客自己扫桌码下的单仍走结帐单。
- 员工代下要选顾客（`buyerNo` 或 `partyNo` 二选一，原有规矩），无买家的先付走零售的匿名方（M9 7a）。
- 员工端界面（b-app、Pocket）还没接，本步只到接口。
- 12-22 补：员工代客先付的车建不出来（建车要求预点单或会话），接真零售跑流程时才发现。现在先付店的店员可以只传 `fulfillment` 建车：外带是先付店就行，堂食还要平台开了先付堂食。改车时，这种车没有买家，店员能改；顾客自己的外带车有买家，店员仍不能改。

### 2.15 第 6 步：本机跑通（12-21）

- 开关：门店设定能力清单写 `PREPAY_DINE_IN`（可再写 `PREPAY_DINING_MINUTES:<分钟>`）。不经商家端接口，由后台写库。验收环境要不要开、哪家店开由用户定，本步不碰验收环境。
- 本机整条链：`DiningOrderServiceTest#chainStaffPrepayDineIn…`、`#chainCustomerPrepayDineIn…`。真实的下单、结帐、恢复作业三个实现接在同一个本机 MySQL 上，零售用有状态的替身（建单、按门店口径读、当面收齐改已付、关单）：员工代下待付 → 零售事件先到没收钱不动 → 当面收齐 → 同一事件取消没付的结帐单、受理、转消耗限量、关车 → 轮询再扫不动；顾客撤单 → 零售关单 → 作废、放限量、解锁车 → 零售回的取消事件不动。
- 宿主级原生测试（起整个应用、真零售）在 v2 上起不来，与本分支无关：`src/food-embedded-test` 还引用已迁到独立仓库的进销存内部类，编不过；跳过这组源码后，宿主启动时餐饮的 `FoodSchemaValidator` 报「food V1 immutable checksum mismatch」（与 food-core 原有的 2 个 `FoodSchemaValidatorTest` 失败同源）。零售那半段由 M9 自己的测试覆盖（`FoodPrepayCounterCollectionTest`、`IndustryOrderServiceTest`）。

### 2.16 打开前的三处修正（12-22）

来由见[先付后吃流程核对](design/餐饮先付后吃-流程核对-2026-12-22.md) G1–G3。不改库表、权限码、文案与对外接口，只加两个内部端点。

| 编号 | 改了什么 | 落点 |
|---|---|---|
| G1 | 零售对「顾客、先付、堂食」放行会话凭证：桌车凭会话才读得到，所以不能去掉。付款人仍须是登录的本人；自提、员工代下、通用下单入口照旧不收会话 | `IndustryOrderServiceImpl#placeForService`、`#validate` |
| G2 | 新增门店口径的撤单 `cancelUnpaidForStore(scope, actorNo, orderNo, reason)`：归属核对与 `getForStore` 相同，其余与 `cancelUnpaid` 共用一段。餐饮按批次是谁下的选口径 | `IndustryOrderPort`、`DiningOrderServiceImpl#cancelUnpaidPrepay` |
| G2 | 独立部署的餐饮原来两种撤单都没有接，回「不支持」。补内部端点 `POST /internal/trade/industry-orders/cancel-unpaid` 与 `/store/cancel-unpaid`，与其他内部端点同一个令牌 | `IndustryOrderInternalApi`、`InternalIndustryOrderEndpoint`、`CoreIndustryOrderPortImpl` |
| G2 | 店员先付下单结果不明时的补查原来只认后付，批次会停在「未知」；改为先付、后付都认，渠道单仍拒 | `IndustryOrderServiceImpl#queryOriginal`、`DiningOrderServiceImpl#recoverOriginal` |
| G3 | 撤单与超时作废扩到自提：零售关单后批次作废、限量放回。自提的车绑定时已关，不重开；预约时段的名额由现有的时段补做按「车已关、没有有效批次」放回 | `OrderBatchMapper#unpaidPrepaid`、`#unpaidPrepay`、`#expirePrepaid`、`#cancelUnpaidPrepay` |

自提**已付**的不走这条补做：它要等零售扣到库存才能进厨房，仍由结帐单收尾，所以 `unpaidPrepay` 对已付的自提回 null。

没做：自提单由店员当面收款（不经结帐单）时，没有东西把批次改成受理。改之前就是这样，记在核对文档 G11。店员代下的外带后来由 [TDD-餐饮先付开放前补齐](TDD-餐饮先付开放前补齐.md) 补上，顾客自己下的仍没做。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试 | 结果 |
|---|---|---|
| AC1 | `DiningSessionTest#prepayStoreDoesNotLookForACheck`（补：会话有 `TABLE_CART`、同桌查询） | 见下 |
| AC2 | `CartServiceTest#prepaySessionsAtOneTableShareOneTableCart`、`#sessionWithoutTableCartScopeKeepsItsOwnCart` | ✅ |
| AC3 | `DiningOrderServiceTest#prepayDineInIsRefusedBeforeAnyWriteUntilTheStoreSwitchIsOn`、`#prepayDineInOnACheckIsRefusedEvenWithTheSwitch`、`#prepayDineInBindsUnpaidKeepsTheCartSubmittingAndFreezesTheTable` | ✅ |
| AC3（车） | `CartServiceTest#staleSubmissionIsSettledByWhatHappenedToItsBatch`（补：先付堂食 BOUND 不关不解锁） | ✅ |
| AC4 | `DiningCheckoutServiceTest#prepaidDineInBatchSettlesWithoutCartAccessAndClosesTheTableCartAfterAcceptance`、`#prepaidDineInOnACheckIsNotACustomerSettlement`；`#cashSuccessSettles…`（补：自提受理后不关车） | ✅ |
| AC5 | `FoodPrintServiceTest#prepaidDineInBatchPrintsItsFrozenTable`；`FoodTableSyncTest#prepaidDineInBatchesRefreshTheirFrozenTable` | ✅ |
| AC6 | `DiningOrderServiceTest#customerCancelsOwnUnpaidPrepayDineInThroughRetailThenVoidsTheBatch`、`#customerCancelIsRefusedOnceRetailIsPaidAndTheBatchStaysBound`、`#staffCancelsAnUnpaidStaffPrepayThroughRetailAsTheStore`、`#chainCustomerPrepayDineIn…`；`MpOrderBatchCancelApiTest`；`DiningTransactionRecoveryServiceTest#retailStoreOrderEventsReconcileTheBoundPrepaidBatchImmediately`（原因分撤单与超时） | ✅ |
| AC10 | `DiningOrderServiceTest#staffPrepayDineInBindsUnpaidWithTheChosenTableAndReadsRetailAsTheStore`、`#staffPrepayNeedsTheSwitchAndADineInCartWithoutACheckAndPostpayTakesNoTable`、`#chainStaffPrepayDineIn…`；`DiningCheckoutServiceTest#retailPaidAtTheCounterAcceptsTheBatchCancelsUntouchedSettlementsAndClosesTheCart`、`#retailPaidAtTheCounterCancelsTheCustomersFrozenSettlementFirst`；`DiningTransactionRecoveryServiceTest#retailPaidWithoutASettlementIsAcceptedByCheckoutNotExpired`；`DiningPaidEventConsumerTest#storeOrderPaidOnlyForFoodOrders`；`TradingHttpAcceptanceTest`（`PREPAY` 已是合法入参） | ✅ |
| AC7 | `DiningTransactionRecoveryServiceTest#unpaidPrepaidDineInPastGraceIsExpiredOnlyAfterRetailClosedAndSettlementsCancelFirst`、`#settlementCancelFailureLeavesTheBatchForTheNextRoundAndDoesNotBlockOthers`、`#retailStoreOrderEventsReconcileTheBoundPrepaidBatchImmediately`；`DiningOrderServiceTest#prepayDineInExpiresOnlyAfterRetailClosedThenReleasesQuotaAndUnlocksTheCart`；`DiningCheckoutServiceTest#retailClosedUnpaidCancelsOpenSettlementsOnceButNeverOneWithConfirmedMoney`；`DiningPaidEventConsumerTest#storeOrderCancelledOnlyForFoodOrders`（补：取消事件触发作废） | ✅ |
| G1 | `IndustryOrderServiceTest#frozenMenuPriceWrites…`（顾客先付堂食带会话建单成功）、`#sessionPlacementRequiresItsRealContracts…`（自提、员工、别人的账号仍拒） | ✅ |
| G2 | `FoodPrepayCounterCollectionTest#staffCancelsTheirUnpaidOrderAsTheStore`（真零售真库：顾客口径拒、别的门店拒、本店关单）；`IndustryOrderServiceTest#staffCancelsUnpaid…`、`#staffRecoveryReadsBothPayModes`；`DiningOrderServiceTest#staffCancelsAnUnpaidStaffPrepay…`；`InternalDiningRoomOrderEndpointTest#cancelUnpaidIsTokenGated…`；`CoreDiningRoomOrderPortTest#cancelUnpaidReachesRetail…` | ✅ |
| G3 | `DiningOrderServiceTest#unpaidPrepayPickupIsVoided…`、`#paidPrepayPickupIsLeftToItsSettlement…`、`#customerCancelsOwnUnpaidPrepayPickup`；`DiningTransactionRecoveryServiceTest#unpaidPrepaidDineInPastGrace…`（补自提） | ✅ |
| AC8（结帐） | `DiningCheckoutServiceTest#prepaidDineInBatchSettlesWithoutCartAccess…`、`#retailClosedUnpaidCancelsOpenSettlements…`（补：`STARTED`/`SETTLED`/`CANCELLED` 与流键）；`FoodTableSyncTest#prepaidDineInBatchesRefreshTheirFrozenTable`（补：结帐事件） | ✅ |
| AC9 | `CartServiceTest#prepayDiningTablesAreDerivedFromPendingRecentBatchesAndLiveTableCartSessions`（补：门店设定时长）；`TableConfigurationApiTest#prepayDiningIsMarkedOnlyOnTheNewListPath` | ✅ |
| AC8 | `FoodTableSyncTest#consumerTurnsEachEventIntoTheCheckOrTableItTouches`、`#routingDeliversTheTableEventsToTheSyncConsumer`（补 `DINING_ORDER_PLACED`） | 见下 |

整套（12-21，`SHOP_TEST_DB=mysql`，backend 聚合 `-Pfood-embedded`）：food-core 872 条只有原有 2 个 `FoodSchemaValidatorTest` 失败；
food-web 全过。改的过程中修了两处测试夹具：`CartServiceTest` 手建的批次表加 `pay_mode`、`fulfillment` 两列，
`ClosedCartBuyerReadTest` 往这张表插数据改成带列名。food-server 没跑：插件单独构建要从 Nexus 取 backend 快照，离线取不到；
装到共用的本机仓库会影响别的会话。food-server 没有改动，新加的接口方法都有默认实现。

另：H2 把 JSON 列读回成带引号的字符串，`tableCartSessions` 解析时多解一层；购物车的 `hasScope` 没有这样做，
所以在 H2 上入桌服务建出来的 `TABLE_CART` 会话购物车认不出（MySQL 上没有这个问题，购物车测试是直接用 SQL 写的会话）。

没有测试覆盖的：真实的购物车服务与下单服务接在一起送厨（下单测试里购物车仍是替身）；宿主级起整个应用的原生测试（见 §2.15）。员工代下的测试装配起配发布器后，`DINING_ORDER_PLACED` 在绑定事务里发出有走到（夹具按事件类型分流）。

3b、5、6 整套（12-21 变基到 v2 a60aad41f 之后，同上命令）：结果见 §7。

每步实现时填。测试命令与基线同主链 TDD：`food-core` 原有 2 个 `FoodSchemaValidatorTest` 失败，`food-server` 原有 9 失败 2 错误。

## §6 对账二 · 设计 → 实现

| 设计 | 实现 | 偏差 |
|---|---|---|
| §2.1 桌号放冻结请求 | 顾客与员工两条路都冻结 `tableNo`，不加列 | 无 |
| §2.2 状态加补偿 | 一个事务只写一个模块：零售（关单、置已付）→ 结帐单（结帐模块）→ 批次与发事件（下单模块）→ 限量（限量模块）→ 购物车（购物车模块）；每步失败由事件或轮询从零售状态重来 | 无 |
| §2.5 员工代客先付 | §2.14 | 不做「持有付款码」的结帐单，员工代下的单让顾客扫零售的码 |
| §2.6 事件 | `PLACED`/`CANCELLED`/`EXPIRED`、受理、先付结帐单事件都发 | 无 |
| §2.7 第 3b 步「入参不变」 | 新端点 `/mp/x/food/batch/cancel` | 原来没有顾客撤批次的端点 |
| §2.7 第 6 步「在验收环境打开开关」 | 本机跑通，验收环境不碰 | 由用户定何时、哪家店开 |

## §7 确认与完成

| 日期 | 内容 |
|---|---|
| 2026-12-21 | 用户定 P-1：做完整的先付堂食 |
| 2026-12-21 | 用户确认 §2.3、§2.4、§2.1、§2.7 四项照建议；从第 1 步开工，3b、5、6 先不做 |
| 2026-12-21 | M9 合进 v2；用户定全程自动：变基后做 3b、5、6（第 6 步本机跑通，不碰验收环境） |
