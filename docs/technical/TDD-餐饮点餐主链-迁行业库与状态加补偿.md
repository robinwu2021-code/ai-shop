# TDD-餐饮点餐主链：迁行业库与状态加补偿

状态：草稿（M0、M1、M2（代码部分）、M3（后端）、M4（代码部分）已实现；M5 进行中）
关联需求：[餐饮系统-完整需求文档](../requirements/餐饮系统-完整需求文档.md)；本次是技术改造，验收标准见 §0
关联决策：[ADR-068 修订四](./ADR/ADR-068-门店交易库按耦合簇换表与行业插件公用部分并回.md)
创建：2026-12-21 · 最后更新：2026-12-21

整体方案、模块顺序、每个跨模块动作怎么走，在 [开发方案](./design/餐饮点餐-开发方案.md)；接口新旧路径、代码与库表清单在 [API、代码、数据库清单](./design/餐饮点餐-API代码数据库清单.md)。本文只记每个模块**确认过的做法、实际改了什么、怎么验的**，不重抄那两份。

## §0 对账一 · 需求 → 设计

需求没有现成的条目，按用户 2026-12-21 定的几条写成验收标准：

| AC | 需求（一句话） | 落点 |
|---|---|---|
| AC1 | 预点单、购物车、批次，连同外送地址与渠道来源，共 17 张表在行业库 | M8 之后一次换库（12-21 改期，原定 M5） |
| AC2 | 除资金外，模块之间不用跨模块事务：一个类只写一个模块的表，中间状态有补做 | 每个模块；守卫 `FoodModuleWriteBoundaryTest` 的基线清空（渠道导入、外送地址两处登记为例外） |
| AC3 | 接口一律 POST 加固定路径，路径不放任何编号，参数放 body | 每个模块换自己的接口；闸门基线 `known-id-paths.txt` 里餐饮的行清空（Pocket 还在用的除外） |
| AC4 | Pocket 在调的接口，改造前后入参与返回不变；旧路径留到 Pocket 换完 | 守卫 `PocketContractShapeTest` |
| AC5 | 后付堂食在结帐前不建零售订单 | M5、M8，开关 |
| AC6 | 从开台开始一个模块一个模块做；每一步开工前方案给用户确认 | §7 的确认记录 |

**孤立项**：无。

## §1 现状与影响面

- 相关模块：`backend-plugins/shop-industry-food/`（`food-api` 契约、`food-core` 领域、`food-web` 控制器、`food-channel`、`food-commerce`、`food-server`）。
- 现状核对结论（事务边界、数据源、已有的补偿、事件底座、调用方、先付与权益）在开发方案第 2 节，不重抄。
- 可直接复用：开台、换台、清台已有的两步加补做；统一发件箱；`FoodBizStoreScope`；`NoIdPathAliasFilter` 对查询类 POST 的做法（参考，不直接用）。
- 会被改到的：餐饮主链全部服务与控制器，逐模块列在 §2。
- 明确不受影响的：美业、零售商城下单、进销存（在 `../inventory`）、支付服务。订单域的改动（开发方案 M9）不在本会话做。

## §2 方案

### M0 地基（2026-12-21 确认，已实现）

**契约变更**：无。不换接口、不搬表、不改数据。

**模块设计**

| 动作 | 路径 | 说明 |
|---|---|---|
| 修改 | `food-web/…/api/FoodBizStoreScope.java` | 加 `body(storeNo, request)`：门店从请求体取，不传取当前门店（`X-Store-No`） |
| 新增 | `food-core/src/test/…/arch/FoodMainDatasourceMapperRosterTest.java` | 还挂主数据源的 Mapper 只准变少 |
| 新增 | `food-core/src/test/resources/arch/main-datasource-mappers.txt` | 名单，60 行 |
| 新增 | `food-core/src/test/…/arch/FoodModuleWriteBoundaryTest.java` | 一个类只写（或锁）一个模块的表；现有越界记基线，只准变少 |
| 新增 | `food-core/src/test/resources/arch/module-write-boundary.txt` | 基线：24 个类、58 行 |
| 新增 | `food-core/src/test/…/arch/FoodSources.java` | 两个守卫共用：列出各模块主代码文件 |
| 新增 | `food-web/src/test/…/api/contract/PocketContractShapeTest.java` | Pocket 在调的接口，入参与返回的形状逐字比 |
| 新增 | `food-web/src/test/resources/contract/pocket-endpoints.txt` | 名单，44 个（出品任务的动作在 Pocket 里是动态拼的，九个都锁） |
| 新增 | `food-web/src/test/resources/contract/pocket-contract-shape.txt` | 形状基线，有意改契约时用 `-Dfood.contract.update=true` 重新生成 |

**守卫怎么读**

- `FoodModuleWriteBoundaryTest` 是读源码的统计：对 Mapper 的直接调用里，通用写方法、带 SQL 注解的方法、JDBC 写的 SQL；带行锁的查询，它读的表也算。读不算。经别的服务转一手的写不算。只统计主链九个模块的表（桌台、预点单、入桌、购物车、下单、出品、改单、结帐、限量）。
- 基线每行是「类名 模块」。做完一个模块，跑一次测试，它会列出哪些行已经不成立，删掉即可；新增越界直接红。
- 模块与表的对应写在测试里的 `modules()`。新加主链表时在那里登记。

#### 第三步：限量自己开事务（已实现，12-21 用户确认）

用户确认三项：占限量放在写批次**之后**；结帐与渠道订单里的限量调用这一步不拆；补做等 5 分钟。

**核对出的现状**：限量服务的占用、消耗、释放都强制挂在呼叫方的事务里（`MANDATORY`），所以下单的三个事务都夹着限量表的写入；
每次还会锁住这家门店所有的限量规则，锁要拿到下单事务结束。按批次号防重原本就有（占用表唯一键「规则＋批次」），没有新做。

**做法**

- 限量服务的事务方式从「必须已有事务」改成「有就加入、没有就自己开」。结帐（先付付款后消耗）和渠道订单那几处没动，仍在它们自己的事务里调。
- 下单改成在事务外调限量，每次包在一个**只写限量表**的事务里：
  - 送厨顺序：锁车 → 写批次并提交 → **占限量**（`reserveQuota`）→ 问预点单 → 调零售 → 绑定受理并提交 → 关车 → 作废分摊方案 → **消耗限量**。
  - 占不到（售罄、额度不够）：批次作废、购物车解锁、原样抛出冲突，和「预点单不收单」共用一条收尾（`voidPrepared`）。
  - 批次作废（两条路径）：先提交作废，再释放限量。
  - 只在批次还是「准备中」时占；同键重试会再调一次，限量按批次号回放。
- 批次上冻结的限量引用（`quota_claim_refs`，目前没有读它的代码）：写批次时先写空数组，占到之后补写一次。
- 两个补做挂在现有的恢复作业上（`settleStale`，时限同购物车的 5 分钟）：占用停在「已占」而批次已受理 → 转成已消耗；批次已取消或失败 → 释放。批次还在途的不动。

**行为上的变化**

- 下单的事务不再拿门店限量规则的锁。
- 多出一个短暂的中间状态：批次「准备中」但还没占到限量。恢复作业不会替这种批次去建零售订单，所以不会没占额度就出单。
- 受理提交后、消耗之前进程中断：额度停在「已占」而不是「已消耗」，可售数量不受影响，补做转正。
- 补做的「批次已取消就释放」对所有批次生效，包括先付取消和渠道订单的批次——如果那些路径以前有取消后没释放的占用，现在会被放掉。

**测试**：`DiningOrderServiceTest` 新增一条（锁车之后额度被占完 → 批次已取消、车回到开着、没有占用记录、没有调零售）；
`SalesQuotaClaimServiceTest` 新增一条（补做：受理的转正、取消的释放、在途的和没到时限的不动、再跑一轮无事可做）。
改完后完整跑过一轮：餐饮接口 264 个全过，核心 843 个（失败仍只有 `FoodSchemaValidatorTest` 2 个），服务端与改动前相同；新增的两条之后只重跑了下单、限量、恢复三组。

**没有做的**

- 「每次锁住全店限量规则」的做法没有改，只是持锁时间变短。
- 限量服务「没有事务时自己开一个」靠的是 Spring 的事务代理，测试里服务是直接构造的，没有覆盖这一点；下单这边不依赖它（自己包了事务），依赖它的只有恢复作业里的补做。
- 恢复作业挂上限量补做这一段装配没有测试。
- 结帐和渠道订单仍在自己的事务里写限量表（M8 与渠道那条线）。


#### 第四步：「后付不建零售订单」开关（已实现，预设关，12-21 用户确认）

用户确认四项：行金额这一步不落库；开关只管「后付、堂食、挂在预点单上」的批次；商家端的门店设定接口现在不收这个开关；开关名 `POSTPAY_DEFER_RETAIL_ORDER`。

**做法**

- 开关常量在 `StoreTradingOptions`，存在门店设定的 `capabilities` 里。门店设定接口的白名单没有加它，所以接口写不进去；测试里由门店设定的替身直接返回。
- 判断看的是**冻结在批次上的门店设定**（`deferred`），不是当前设定：中途改开关不会让同一个批次走到一半换走法。
- 开关打开时的送厨：锁车 → 写批次 → 占限量 → 问预点单 → **不调零售** → 一个下单事务里写批次行、组件、加料，批次从「准备中」直接置已受理，发受理事件 → 关车、消耗限量、作废分摊方案。
  - 不写对应表（`fnb_core_order_binding`）和行分配表（`fnb_core_line_allocation`）；回覆里的订单号为空；受理事件里的订单号为空。
  - 写批次行与受理用的是同一段代码（`bind`、`acceptUnpaid`），零售回覆为空时跳过与零售有关的核对。
- 同键重试：批次已受理就直接回覆，不找零售。
- 逐行应收：`FrozenQuoteLines.receivableBySourceLine` 从冻结的试算结果按来源行号汇总，各行相加必须等于试算的应收合计，对不上就拒绝。给 M6–M8 用；换库给批次行加价格栏位后只剩回填用。

**和确认单不同的一处**：确认单写「恢复作业直接跳过这种批次」。实际做成：停在「准备中」的作废并解锁购物车，其余状态原样回覆、不找零售。
原因是只跳过的话，送厨走到一半中断的批次会永远停在准备中，购物车也跟着永远锁在提交中（补做看到在途批次不会动它）。

**开关打开后已知、这一步没有处理的**

- 批次行的计量单位原来取自零售的分摊，不建单时写死成零售那边的缺省值「件」（`EA`）。称重、按份以外的单位会丢，M8 建单前要补上来源。
- 库存：原来零售建单时扣，不建单后送厨时不扣。M8 定。
- 取消、退菜、结帐、出品、日结、报表里读「批次对应的订单」的 18 处都还没改，开关打开后这些都会出错或读不到。M6–M8 逐个改。
- 受理事件里订单号为空，出品那边能不能接没有核对（M6）。
- Pocket 读不读下单回覆里的订单号仍未核实，打开开关前要查。

**测试**：`DiningOrderServiceTest` 新增两条。开关打开的堂食：没有调零售、批次已受理、订单号为空、有批次行、没有对应与行分配、车已关、限量已消耗、
各行应收相加等于批次应收、同键重试与恢复都不找零售。开关打开的自提：照旧建零售订单。
完整跑一轮：餐饮接口 264 个全过，核心 847 个（失败仍只有 `FoodSchemaValidatorTest` 2 个），服务端与改动前相同。

**没有做的**：顾客端送厨（`customerPlace`）走的是同一个分支，但没有单独写开关打开的测试；带套餐组件、加料的行在开关打开时也没有单独的测试（现有夹具只有单品）。


### M6 出品（代码部分已实现，12-21 用户指示「剩余任务按顺序全部做完」，不再逐步出确认单）

**做了的**

- 上菜交接、打包确认的保管凭据（`KitchenTaskServiceImpl.recordCustody`）：先吃后付、堂食、挂在预点单上、从来没有过零售订单对应关系的批次，可以没有对应关系。
  这时凭据里的订单号、对应号、行分配范围都是空的，`coreDeliveryPending` 为假（没有要回报给零售的履约）。其余批次没有对应关系仍然拒绝。
- 厨房处理退菜（`KitchenReturnServiceImpl`）：退菜行上没有行分配引用时，只按批次行（或组件）的数量核对；有引用的照旧。
- 补做：恢复作业每轮找「受理后 5 分钟到 1 小时、不是定时出品、没有制作出品单」的批次，再调一次出品受理（`KitchenTaskService.withoutMakeTicket` + `accepted`）。出品按批次防重，和受理事件撞上也只建一张。
- 受理事件的消费者核对过：它不读事件里的订单号，订单号为空不影响建出品单。

**没有做的**

- 「读批次改成库内查、去掉回主数据源过滤」：要等批次表搬到行业库（M8 之后的换库）才能做。
- 「用料服务不直接写出品任务表」（`ProductionConsumptionServiceImpl`，守卫基线里仍是 KITCHEN、ORDER 两行）：没有动。餐饮本地库存帐已定整套退役，这个服务的去留要先定，改它可能是白做。
- 外送、自提批次的交接不受影响，也没有新测试。

**测试**：`KitchenCustodyServiceTest` 新增一条（没有零售订单的堂食批次上菜交接：凭据里订单范围为空、不等零售回报；曾有过对应关系的照旧拒绝）；
`DiningTransactionRecoveryServiceTest` 新增一条（只补建缺出品单的批次，没到时限的和定时出品的不动）。


### M7 改单、M8 结帐：「后付不建零售订单」的批次（12-21，代码部分已实现，未提交）

上回核对时以为 M8 卡在零售：零售的行业建单只认购物车（`CART`）与渠道订单（`CHANNEL_ORDER`）两种来源。
用户 12-21 说「这个会话改」后重读结帐，发现不用改零售：现有的后付一桌结帐（`DiningPostpayCheckout`）本来就是用
「门店订单」接口（`IndustryStoreOrderPort.create`，调用方 `FOOD`、堂食）直接给行、建一张门店订单，不经试算来源。
所以开关打开时送厨、没有零售订单的批次，只要餐饮自己算得出每行应收，就能并进同一张门店订单。零售与交易库都没动。

**M7 未付退菜（员工退菜）**

- 判断：批次是后付、堂食、挂在预点单上，且没有任何订单对应（`fnb_core_order_binding` 一行都没有）。
- 建退菜单（`BusinessReturnServiceImpl.create`）：这种批次不向零售取证（不调 `getForStore`、不做未付校验），
  冻结文档里 `bindingNo`、`ownerRead` 为空；逐单位核对时用冻结的单位充当原始分配，退菜行的
  `core_line_allocation_ref` 为空（M6 起厨房处理退菜已能接受）。数量上限仍由批次行锁加 `capacity()` 挡住。
- 读冻结文档（`BusinessReturnDocuments.read`）：只有 `bindingNo` 不为空时才要求零售证据与行分配编号。
- 审批（`BusinessReturnApprovalServiceImpl`）：这种批次不调零售改单，厨房处理完后直接把审批意图置 `CONFIRMED`、
  退菜单置 `APPROVED`，并照旧作废这批的分帐。
- 顾客退菜（`DiningReturnServiceImpl`）这一步没改：它走零售售后，这种批次仍会被拒绝。

**M8 结帐**

- 取这桌已受理的后付批次时，没有订单对应的堂食批次不再当冲突，按「未入帐」处理（`Root.binding()` 为空）。
- 这种批次的行：每行应收取冻结的试算结果（`FrozenQuoteLines.receivableBySourceLine`），按
  「(行数量 − 已核准退菜数量) ÷ 行数量」折算（四舍五入到分）；全退的行不列。
- 退菜还没定案（不是 `APPROVED`、`CANCELLED`、`REJECTED`）的批次不能结帐；退加料、退套餐组件（退菜行带
  `component_no`）这一步不支持，遇到就拒绝结帐。
- 结帐明细的 `payment_root_no` 是必填栏位（交易库），这种批次没有自己的根单，记成这次结帐建的门店订单号，不改表。
- 只有整桌都是这种批次时才不取零售的订单读取接口。

**测试**：`DiningPostpayCheckoutTest#batchWithoutARetailOrderIsBilledFromItsLinesLessApprovedReturns`（两道菜退一份、
撤回的退菜不算、明细记门店订单号、退菜未定案拒绝结帐）；
`BusinessReturnServiceTest#dineInBatchWithoutARetailOrderReturnsWithoutAskingRetail`（不调零售、行分配引用为空、
同键回放读得出）。整套餐饮测试：接口 264 全过，核心 851 个只有原来的 2 个失败，服务端与之前相同。

**还没做、没验证的**

- 审批直接核准这条路没有单独的测试（仓库里本来就没有审批服务的测试类）。
- 行金额按数量比例折算：带加料、组件的行退一部分时金额会有分的差；目前遇到组件退菜整个拒绝结帐。
- 顾客自助退菜对这种批次仍拒绝。
- 开关仍预设关，验收环境没开（要连远端，等用户说）。

### M8 续：读「批次对应的订单」的地方逐个改（12-21，部分已实现，未提交）

开发方案 6.3：开关打开前，读「批次对应的订单」的地方要逐个改成没有对应也能跑，其中两处在没有对应行时
**不报错、悄悄失效**。逐个读下来分三类：

| 地方 | 没有对应时原来会怎样 | 现在 |
|---|---|---|
| 「结帐中不可改」守卫的结帐明细计数（`checkBusinessGuardCountSettlementItem`） | 经对应表 JOIN，整列被滤掉，计数 0（悄悄失效；不过前面先看预点单状态，M2 起结帐中就挡住了） | 改 LEFT JOIN，靠明细自己的 `check_no` 命中 |
| 换台并桌查「这批在不在进行中的结帐里」（`checkCollaborationCountSettlementItem`） | 同上，悄悄放行 | LEFT JOIN，并按后付结帐明细的 `scope_key = CHECK:<预点单>:<批次>` 命中 |
| H5 顾客读回已送出的车（`submittedBuyerBindingCount`） | 读不到 | 受理了、没有对应的批次也算已送出 |
| 一桌应收预览、冻结、来源哈希（`CheckCollaborationServiceImpl`） | 这种批次整批不计，预览少算 | 未入帐批次按 `UnbilledBatchReceivable` 算本桌拥有的行；哈希两份来源都算 |
| 日结（`BusinessCloseServiceImpl`） | 结帐前报「应收未收」（对）；**付清后仍报**，结帐对不上 | 没有对应的批次按 `scope_key` 找一桌结帐明细，付清后不报应收未收、付款未知 |
| 报表事实（`DiningReportFactsPortAdapter`） | 已受理没有对应 → 标「未解决」 | 后付堂食未入帐批次不标 |
| 分帐（`BusinessShareServiceImpl`）、旧的整桌当面收款（`DiningTenderServiceImpl`） | 报错（大声失败） | **没改**：开关打开时这两个功能对未入帐批次用不了，不会算错 |
| 先付结帐、自取核销、渠道履约、渠道接单、零售改单来源 | 只用在先付或渠道批次 | 不涉及 |

- 新增 `UnbilledBatchReceivable`（`service/support`）：未入帐批次逐行的原始应收与扣掉已核准退菜后的应收。
  整行退按「退的数量 ÷ 行数量」扣整行金额；**退加料、套餐组件**按「退的数量 ÷ 组件数量」扣这个组件自己的试算金额
  （`FrozenQuoteLines.receivableByComponent`），一行最低扣到 0。后付结帐改用它，原来遇到组件退菜就拒绝结帐，现在能结。
- 测试：后付结帐加了退加料的情况（两份加料退一份只扣 100）；日结加了「未入帐批次结帐前报应收未收、付清后不报」；
  `OrderOperationsAcceptanceTest` 的 H2 表补上 `scope_key` 栏位（真表本来就有，是必填）。整套餐饮测试接口 264 全过、
  核心 852 只有原来的 2 个失败、服务端与之前相同。
- 没验证：一桌应收预览带未入帐批次没有单独的测试；守卫计数、H5 读车两句 SQL 只跑了现有测试；
  整行先退一部分、再退组件时组件按原数量折算，可能多扣，靠最低扣到 0 兜住。

**M8 剩下几项的核对（12-21）**：

- **员工取消结帐不加新接口**：开发方案 3.3 的三步已经通了。员工在零售取消门店订单
  （`POST /biz/store-orders/{storeOrderNo}/cancel`），零售发 `STORE_ORDER_CANCELLED`，
  餐饮的 `DiningPaidEventConsumer` 收到后走 `DiningPostpayCheckout.recover`：结帐单置为取消，预点单从结帐中退回开着；
  漏了事件由轮询兜底，预点单结帐中却没有结帐单的由超时解冻（`reopenStale`）退回。这几步都有测试。
- **分帐不改**：餐饮的分摊方案按方案 §18 弃用，M13 删除；分帐由零售从零做（M9）。开关打开后，未入帐批次
  不能建分摊方案（报错，不会算错）。
- **整桌帐单（`GET /biz/x/food/checks/{checkNo}/tender`）不改**：只读，三端和 Pocket 都没有调用。开关打开后
  遇到未入帐批次会报错；建议 M13 跟分摊方案一起删除。
- **报表找受影响营业日**：零售订单变动时，结帐建的门店订单找不回批次（有订单对应的后付批次本来也是这样），留到报表改口径时一起处理。
- **开关在验收环境打开**：要连远端，等用户安排。

### 换库前置：六个类拆开（12-21，已实现，未提交）

「换库挪到 M8 之后」一节点名的六个类，换库前要先拆到「一个事务只写（或锁）一个模块的表」。逐个读下来，
它们对下单表的用法只有三种，都搬进了下单模块（`food-core` 的 `service/support`）：

| 原来 | 现在 | 用在 |
|---|---|---|
| 在退菜、结帐的事务里 `FOR UPDATE` 锁批次行，当同一批的排队点 | `OrderBatchLock.hold`：用批次表的事务管理器开事务、锁批次行，在里面执行调用方自己模块的事务 | 员工退菜（建单、取消）、退菜审批（核准、换菜连结锁两批）、顾客退菜申请、厨房处理退菜、先付结帐冻结 |
| 先付结帐付清后，在锁着结帐单的事务里把批次 BOUND → ACCEPTED、消耗限量、发受理事件 | `PrepaidBatchAcceptance.accept`：只写下单的表，同一事务发事件；结帐单「已结清」是终态，结帐服务在锁外确认 | `DiningCheckoutServiceImpl.customerFinalize` |
| 恢复作业在批次行上认领、收回租约 | `OrderRecoveryLease.claim/finish` | `DiningTransactionRecoveryServiceImpl` |

- **现在行为不变**：三个工具拿到的「批次表的事务管理器」暂时就是主库那个（构造时传同一个 `manager`），
  内层事务并进外层，和原来一个事务完全一样。**换库时只改这几处构造参数为行业库的事务管理器**：
  外层只锁不写、内层只写自己的表，内层先提交、外层再放锁，排队照样成立。
- **锁的顺序**统一成「预点单 → 批次 → 自己的行」：原来核准建意图、换菜连结是先锁退菜单再锁批次，
  现在和其余路径一致。
- 先付结帐冻结原来锁的是订单对应那一行；订单对应只在锁批次时改（M5 绑定），改成锁批次排队，对应关系用一般读取。
- 顾客退菜原来锁批次时带买家条件，改成锁住后比对买家，不符就当找不到。
- 守卫 `FoodModuleWriteBoundaryTest` 的基线删了 11 行：四个退菜类、结帐服务不再跨模块；恢复作业只剩结帐单、
  退菜单两种租约（各自一句一个小事务）。基线里其余还带下单、购物车、预点单的类（协作、渠道来源、服务单、
  出品等），跨的都是这次一起搬到行业库或已经在行业库的表，换库后在同一个库，不挡换库。
- 测试：整套餐饮测试接口 264 全过、核心 851 只有原来的 2 个失败、服务端与之前相同。三个工具没有单独的测试，
  也没有并发测试（锁排队靠原来的批次行锁语义，现在没变）。

**换库本身还剩的**（都没做）：行业库建 17 张表（`V1__industry_design.sql`/`V2__industry_supplement.sql`、
`FoodIndustryTables.NAMES`、`FoodSchemaValidator`、部署脚本）（另加两栏：批次表、购物车表的 `table_no`，先付堂食用，见 [TDD-餐饮先付堂食](TDD-餐饮先付堂食.md) §2.1）、mapper 换成 `IndustryTableMapper`、
上面几处与下单服务、预点单、购物车服务改用行业库事务管理器、受理事件的发件箱要和批次同库、
建车的唯一键与动作日志防重表、批次行单价与行应收两栏；验收环境建表与迁数据；交易库旧表删除要审查。
代码一换，从 v2 构建的包就要求验收环境先有这 17 张表，所以代码切换和环境迁移要一起排。

### M8 之后的卡点（12-21 核对）

| 模块 | 卡在哪 | 要谁定 |
|---|---|---|
| 换库（M8 之后） | 代码前置（六个类拆开）已做；代码切换要和验收环境建表、迁数据一起排；交易库删表要审查 | 用户 |
| M8+、M9 | 订单域 | 订单域 |
| M10 旁路 | TDD 已开（[餐饮点餐事件与旁路](TDD-餐饮点餐事件与旁路.md)，草稿）；待定 D-2、D-3；同步推送多实例要先切 MQ | 用户 |
| M11 先付堂食 | P-1 已定（12-21）：做完整版；另开 [TDD-餐饮先付堂食](TDD-餐饮先付堂食.md)，方案待用户确认 | 用户 |
| M12 菜单改调接口 | 另一条线（F1 十步） | — |
| M13 收尾 | 要前面全部跑稳；删表要审查 | — |

### M1 桌台（2026-12-21 确认，已实现）

目标：预点单服务不再直接写占台表和桌台操作记录，改成调桌台一侧。逻辑不变，表不动。

- **抽出来的东西**：`TableOccupancyOperations`（`food-core` 的 `service/support`）。占台、翻台状态、座位分配、
  桌台操作记录、桌台与库存资源的锁，以及开台补偿、清台补做、开台超时这三种扫描里属于桌台的那一半，都在它里面；
  占台和操作记录仍在同一个行业库事务里。代码是原样搬过去的，没有改判断。
- **预点单服务怎么用它**：`CheckServiceImpl` 在构造时建一个，不再持有桌台的任何 Mapper 调用。
  预点单一侧要做的检查（版本、是否营业中、有没有交易事实）以回调传进去，在桌台的事务里、拿到锁之后执行，
  顺序和原来一样。桌空出来后撤销未入单扫码会话这件事不属于桌台，桌台在事务提交后回调预点单服务去做。
- **构造参数没有变**：`FoodAutoConfiguration` 和现有测试不用改。
- **接口**：桌区、桌台、拼桌开台、桌台操作共 13 个换成新格式（清单见《餐饮点餐-API代码数据库清单》§1.1）。
  请求体用 `TableCommands` 里的记录：原来在路径里的编号加原来的请求体，平铺在同一层，原请求对象不动。
  门店不传取当前门店（`FoodBizStoreScope#body`）。Pocket 在用的三条旧路径保留并标 `@Deprecated`
  （查桌区、查桌台、建桌台），其余十条旧路径删除。
- 桌码的轮换与撤销两个接口留给 M3 入口。

### M2 预点单（2026-12-21 确认，进行中）

确认的目标：预点单的表搬到行业库，预点单服务只写自己的表；别的模块不再锁预点单那一行，改成读状态。

**已做**：预点单 9 个接口加了新格式（`CheckCommands`）。Pocket 在用的 7 条旧路径保留；
没人用的两条旧路径（动作日志、并桌）删除。服务没有改。

**开工时扫出来的现状**（主代码，测试不算）：

| 事实 | 数 | 影响 |
|---|---|---|
| 持有预点单 Mapper 的类 | 6 个：预点单、购物车、后付结帐、出品任务、分摊、身份 | 后五个都要改成读状态 |
| 手写 SQL 里写 `fnb_check` 的地方 | `FoodBusinessOperationsMapper` 6 处、`ServiceFormMapper` 2 处 | 协作（冻结、挪批次、挪行）与到店单 |
| 边界基线里写或锁预点单表的类 | 10 个 | 做完应只剩预点单自己的类 |
| 两张归属表与批次、批次行联查的 SQL | 约 12 条，分布在 5 个 Mapper | **见下** |

**两张归属表什么时候搬。** 确认单写的是 5 张一起在 M2 搬。扫下来，`fnb_check_batch_membership`、
`fnb_check_line_membership` 几乎每次都和 `fnb_order_batch`、`fnb_order_line` 联查，而批次表要到 M5 才搬。
M2 就搬归属表，这十来条联查要先拆成两次查询，到 M5 批次也搬过去后又合回来。
**2026-12-21 用户定：M2 只搬 `fnb_check`、`fnb_seat`、`fnb_check_freeze` 三张，两张归属表跟批次在 M5 搬（M5 变成 14 张）。**

**锁预点单改读状态（第一批，已做）**

| 哪里 | 原来 | 现在 | 它自己的互斥靠什么 |
|---|---|---|---|
| 身份：店员建同桌人 | 锁预点单并要求开着 | 只读「开着」 | 会话每次使用时再看预点单状态 |
| 分摊：建、确认、取消方案 | 锁预点单 | 只读 | 分摊表的唯一键（同一请求键一份、同一预点单一份生效）与方案行版本 |
| 出品：建轮次、轮次动作 | 锁预点单 | 只读「开着」 | 锁批次与轮次自己的行 |
| 到店单、人头权益 | 锁预点单 | 只读 | 改预点单版本用带旧版本条件的更新 |
| 营业操作取预点单凭据 | 可锁 | 预点单不锁 | 指派服务员是带条件的更新 |

边界基线里写或锁预点单表的类从 10 个降到 6 个：预点单服务、协作服务、后付结帐、到店单服务，加两个手写 SQL 的 Mapper。
相关测试（分摊 26、身份 6、到店单 3、人头权益 5、购物车 12）通过。

**卡点：购物车和业务守卫的锁现在不能去掉（已恢复原样）。** 试着去掉后 `CartServiceTest` 两个用例失败，都是真问题：

- `concurrentCreationAndCasHaveOneWinner`：两个并发的建车请求原来靠预点单那把锁排队，后到的拿到同一辆车；
  去掉后建出两辆车。「一张预点单只有一辆开着的车」没有唯一键兜底。
- `diningRoomAuthorityKeepsOriginalCheckLockUntilPlacementTransactionCompletes`：送厨期间靠这把锁挡住预点单被关闭；
  替代它的做法是「批次先写准备中，再读预点单状态」（开发方案 §3.4），那是 M5 的内容。

所以预点单表一搬到行业库，这两处就没有东西可锁了。也就是说 **`fnb_check` 的换库要等购物车（M4）和下单（M5）
把各自的互斥做出来之后**，不能在 M2 先切。
**2026-12-21 用户定：预点单三张也改到 M5，17 张一次换库；M2 只做代码，表不动。**

#### 清台、关单改发事件撤会话（已实现，12-21 用户确认）

预点单服务清台时不再在同一个事务里撤顾客会话，只发原有的「预点单变更」事件；入桌一侧收到后撤。

| 项 | 做法 |
|---|---|
| 事件 | 沿用 `FOOD_CHECK_CHANGED`（`CheckChanged`），没有新增事件 |
| 路由 | `FoodOutboxRouting` 给这个事件加第二个处理者 `food-check-closed-sessions-v1`（原有的设备刷新不变） |
| 消费者 | `food-web` 的 `CheckClosedSessionConsumer`：事件里预点单的新状态不是「开着」「结帐中」就撤它名下的会话；换台、并桌、改座位不动 |
| 撤会话 | `DiningSessionService#revokeCheckSessions`，一条带条件的更新（只动还没撤的），重复投递结果一样。独立部署时走新增的内部接口 `POST /internal/food/dining-sessions/revoke-check` |
| 付清关单 | 以前不发事件。现在 `DiningPostpayCheckout` 把「关闭预点单」和发事件放在同一个事务里（动作 `CLOSE`），只在真的关上那一次发 |
| 兜底 | 事件迟到或丢失时，会话每次使用仍会看预点单状态（`CheckCartServiceImpl.authenticate`），不会拿已关的预点单继续点菜 |

**没有变的**：桌空出来时撤「还没入单」的会话，仍是预点单服务提交后的回调直接写会话表。所以守卫基线里
`CheckServiceImpl ENTRY` 这一行还在——确认单里写的「这一行消失」没有达成，差的就是这个回调，放到 M3 入桌一起改。

**测试**：`CheckClosedSessionConsumerTest`（离桌撤、在桌不撤、重复投递、聚合不符拒收）；`DiningSessionTest` 新增一条
（只撤自己那张、第二次撤到零条）；`DiningPostpayCheckoutTest` 付清关单只发一次事件；`FoodServerProducerOutboxTest`
投递条数 6 改 7。没有做的：从清台到会话被撤的整条链路测试（发件箱投递在宿主里，本模块测不到）。

#### 动作日志提交后补写：挪到 M5（12-21 用户确认）

`fnb_action_log` 不在要搬的 17 张里（共用留痕表，约 25 个服务在写，留在主数据源）。预点单服务拿它做两件事：
留痕，以及「这个操作号做过没有」的防重（`CheckServiceImpl#orderStep`、`#applied`，和预点单同一个事务）。
只把写日志挪到提交后，日志没写上时同一个操作号重试会被当成新请求再做一次，所以要先换防重标记。

- M2 不做：现在预点单和动作日志同库同事务，拆开没有收益，只丢原子性。
- M5 换库时一起做：行业库给预点单加一张「已做操作号」表，和预点单同事务写，专管防重；动作日志只留痕，提交后补写，没写上只告警。

#### 协作服务拆事务：M2 只拆放台（已实现，12-21 用户确认）

| 动作 | 同一个事务里写的模块 | 处理 |
|---|---|---|
| 冻结、解冻 | 只写预点单的冻结表 | 本来就是单模块，不动 |
| 放台 | 预点单、顾客会话、购物车 | **这次拆** |
| 挪批次、挪行 | 批次或行的归属、两张预点单的版本、购物车 | 留到 M4 之后：它们靠锁两张预点单的行和下单、结帐互斥，替代办法要等下单模块改完 |

放台现在的顺序：预点单事务里只校验、把服务状态改成「已放台」、写日志；提交后依次撤会话
（`DiningSessionService#revokeCheckSessions`）、关购物车（新增 `CheckCartService#closeCheckCarts`，只关还开着的）、
结束占台（原有写法）。

会话使用时只看预点单的状态、不看服务状态，放台后撤会话没有兜底。所以提交后任何一步失败都让这次请求报错；
同一个键重试时命令回执重放结果，这几步再补做一遍。没有新增补偿扫描。

守卫基线：`CheckCollaborationServiceImpl ENTRY`、`FoodBusinessOperationsMapper ENTRY` 两行消失；
`CheckCollaborationServiceImpl CART` 还在（挪批次、挪行仍写购物车）。接口路径与请求体没有变。

**测试**：`OrderOperationsAcceptanceTest` 新增两条（放台只写预点单并在提交后调两个服务；撤会话失败后重试补做，
预点单版本只加一次）；`CartServiceTest` 新增一条（只关还开着的、重复调用到零条）。
餐饮核心 829 个（失败仍是 `FoodSchemaValidatorTest` 那 2 个）、接口 259 个全过。

**M2 代码部分到此做完**。留给后面的：桌空出来撤未入单会话的回调（M3）；挪批次、挪行拆事务（M4 之后）；
建表、换库、迁数据、动作日志补写（M5）。

#### 桌台改动前的业务守卫改用自己的短事务（12-22 修缺陷，已实现）

- 原状：换台、并台、部分清台、改人数的桌台一步在行业库事务里调 `CheckBusinessGuardService#assertMutable`，
  而守卫要求调用方已有交易库事务（`MANDATORY`）。行业库单独部署时没有，四个接口都回 `10500`；两库同一数据源时碰巧能过。
- 现在：守卫新增 `admitTableChange(entity, store, check, partyChange)`，同送厨的 `admitPlacement`，
  在预点单自己的短事务里锁行、读完放锁；先问守卫再读预点单，版本比对看到的是放行后的值。没有跨库事务。
- 放行到预点单那一步之间预点单才被结帐或关掉的，照旧由那一步的状态复核拒绝、`recoverTableOperations` 收尾。
- 为什么没测出来：`FoodCrossDomainDatabaseTest` 的容器没开声明式事务，守卫的 `MANDATORY` 不生效。现已打开，
  并加三条：换台、改人数加部分清台、预点单冻结时三种改动都拒绝且两库不留痕迹；原有并台用例在修复前也变红。
- 验证：`FoodCrossDomainDatabaseTest` 14/14；food-core 900 条（带一次性 MySQL，1 跳过）、food-web 289 条，
  只剩 2 条失败，未改动的 v2 上同样失败，平时因缺库被跳过：
  `FoodPrimaryDatabaseTest#nativeKitchenUsesOriginalFrozenRoutesAndDurableTransactionalServiceEvents`、
  `DiningOrderServiceTest#nativeCartEditWinsRowLockAndStalePlacementCannotStageQuotaOrCallCore`。
  这 2 条 12-22 查清是断言过时、产品逻辑没错，已改：前者写死每个事件 1 条投递，P3 给同一事件加了桌面同步，
  改为按登记的下游核对；后者盯的是 M5 之前下单自己锁购物车行的位置，改为等在锁车命令上，
  `CartServiceTest` 另补一条真实锁车的并发用例。改后 food-core 带库 901 条没有失败（1 跳过）。
  本机整机（主库、行业库分开）先付、后付各走一遍换台、并台、部分清台、全部清台，先付另改人数，全部成功。

### M3 入桌（后端已实现，12-21 用户确认分三步）

| 步 | 内容 | 状态 |
|---|---|---|
| 1 | 入桌的 12 个接口改成 POST 加固定路径 | 已实现 |
| 2 | 「店员确认入桌」从购物车服务搬到入桌服务；「桌空出来撤未入单会话」也搬过去 | 已实现 |
| 3 | 扫码后自动加入或等店员确认、首位扫码者开台、门店设定加两项 | 已实现（后端） |

#### 第一步：接口改路径（已实现）

| 新路径 | 原路径 |
|---|---|
| `POST /biz/x/food/table-token/rotate`、`/revoke` | `POST /tables/{tableNo}:rotate-token`、`:revoke-token` |
| `POST /biz/x/food/dining-device/register`、`/get`、`/revoke` | `POST /dining-devices`、`GET /dining-devices/{deviceNo}`、`POST …:revoke` |
| `POST /biz/x/food/party/create`、`/get`、`/revoke` | `POST /parties`、`GET /parties/{sessionNo}`、`POST …:revoke` |
| `POST /biz/x/food/session/authorize` | `POST /checks/{checkNo}/cart-sessions` |
| `POST /mp/x/food/session/start`、`/end` | `POST /mp/x/food/sessions`、`/sessions/{sessionNo}:end` |
| `POST /mp/x/food/dining-device-session/create` | `POST /mp/x/food/stores/{storeNo}/dining-device-sessions` |

- 请求体在 `SessionCommands`：原来在路径里的编号加原请求体平铺在同一层，原请求对象不动。
- 旧路径直接删除，没有保留：Pocket、b-app、c-app、ops-web 的代码里都搜不到调用。
- 只改了控制器，服务没有改。权限码、请求头（`Idempotency-Key`、`X-Food-Session`、`X-Food-Device*`）不变。
- 路径基线 913 → 904 条。
- 测试：`SessionCommandsJsonTest` 新增；`DiningSessionApiTest` 改用新路径；餐饮接口模块 260 个全过，Pocket 契约测试不变。
- 没有做的：点餐设备、个人码、店员确认入桌这 7 个接口本来就没有接口层测试，这次也没有补。

#### 第二步：两段实现搬到入桌服务（已实现）

**店员确认入桌**（`DiningSessionService#authorizeSession`，原 `CheckCartService#authorizeSession`）

- 只写会话表：挂上预点单号、权限加「可用购物车」、版本加一；条件是版本号对得上且还没被撤。
- 预点单、占台只读不锁：预点单开着、会话所在的桌在这张预点单名下才授权。原来锁桌台资源、锁预点单行、锁会话行的三把锁都拿掉了。
- 防重改用入桌服务自己的命令回执（动作名仍是 `GRANT_CART`），同一个键重试返回原结果。
- 读完预点单后它刚好被关：授权出去的会话使用时会被拒（购物车每次都看预点单状态），关单事件也会撤它。
- 原来加锁时顺带做的「预点单可变」校验（`businessGuard.assertMutable`）没有带过来：确认入桌不改预点单，冻结期间真正要拦的是购物车和下单的写，它们各自仍在校验。
- 接口 `POST /biz/x/food/session/authorize` 路径、请求体、返回、权限码不变，控制器从购物车挪到 `BizTableTokenController`。
- 独立部署：内部接口从 `/internal/food/carts/authorize-session` 换成 `/internal/food/dining-sessions/authorize`。

**桌空出来撤未入单会话**（`DiningSessionService#revokeUnseatedSessions`）

- 预点单服务提交后的回调改调入桌服务，不再自己写会话表；`CheckServiceImpl` 里不再持有会话表的 Mapper。
- 独立部署另加内部接口 `/internal/food/dining-sessions/revoke-unseated`。

**守卫基线**：`CheckServiceImpl` 的两行（`CHECK`、`ENTRY`）都消失，它现在只写预点单一个模块。
`CheckCartServiceImpl ENTRY` 还在——确认单里写的「这一行消失」没有达成：购物车服务除了确认入桌，
顾客建车时还会新建匿名会话、多处给会话行加锁，这些是 M4 购物车「只锁自己的表」的内容。

**测试**：`CartServiceTest` 改用真的入桌服务做确认入桌（原有 3 处照过），新增两条：
确认入桌只写会话、同键重放、版本不符/桌不在名下/预点单已关都拒绝；桌空后只撤未入单的会话、重复调用到零条。
`RemoteCartWireTest`、`CartTransportTest` 拿掉授权部分；`PhysicalTableMoveTest` 给入桌服务配替身。
餐饮核心 831 个（失败仍是 `FoodSchemaValidatorTest` 2 个）、接口 260 个全过；服务端 70 个里失败的 11 个与改动前相同。
没有做的：`DiningSessionApiTest` 的账号没有核销权限，确认入桌在接口层只验到「路由在、权限在拦」，没有验到成功返回。

#### 第三步：自动加入、首位开台、两项门店设定（后端已实现）

12-21 用户确认三项：预设维持现状；设定放门店设定的能力清单；`FOOD_SESSION_CHANGED` 这次不发，等同步推送模块一起加。

**两项门店设定**（`StoreSeatingOptions`）

| 设定 | 写在能力清单里的值 | 不写时 |
|---|---|---|
| 入桌方式 | `GUEST_AUTO_JOIN`：桌上有开着的预点单时扫码直接加入 | 等店员确认（原行为） |
| 顾客可否开台 | `GUEST_OPEN_CHECK`：桌上没有预点单时首位扫码者可开台 | 只能找店员开台（原行为） |

- 存在 `ind_store_policy.capabilities`（字符串数组），没有改表。这个字段原来「非空一律拒绝」（其余能力要审批、还没有审批入口），
  现在只放行这两个值，混了别的值仍然拒绝。
- 读设定的返回本来就带 `capabilities`，契约没有变；Pocket 在用的 `GET /stores/{storeNo}/policy` 保留。
- 新路径：`POST /biz/x/food/store-policy/get`、`/store-policy/create`（`storeNo` 在请求体里，不传是当前门店）。
  旧的 `POST /stores/{storeNo}/policies` 删除（三端与 Pocket 无调用）。路径基线 904 → 903。

**扫码建会话**（`POST /mp/x/food/session/start`）返回多三项，都可为空：

| 字段 | 值 |
|---|---|
| `scene` | `POSTPAY` / `PREPAY`；门店没有设定时为空 |
| `joinResult` | 只在先吃后付时有值：`JOINED` 已加入、`WAITING_STAFF` 等店员确认、`NO_CHECK` 空桌；`TABLE_BUSY` 桌子还占着但没有开着的预点单（正在结账，或付清了还没清台），请顾客稍等或找店员 |
| `canOpenCheck` | `NO_CHECK` 且门店允许顾客开台 |

- 自动加入只在桌上**恰好一张**开着的预点单时发生；拼桌有几张时没法替顾客选，仍等店员确认。
- 预点单、占台只读不锁，理由与兜底同第二步。
- 先付后吃的门店不找预点单，会话只带桌号。

**首位扫码者开台**（新增 `POST /mp/x/food/session/open-check`，请求体 `sessionNo`、`partySize`，请求头 `X-Food-Session`、`Idempotency-Key`）

1. 入桌服务验会话凭证；门店不是先吃后付或没开这项设定就拒绝（403）。
2. 调预点单服务开台（它自己先占台、再建预点单、失败回退，按键防重）。桌上已有人开台时这一步冲突，顾客重新扫码走加入。
3. 把会话挂到新预点单上（带条件的更新）。
- 两步之间不包事务。第 2 步失败：会话原样不动。第 3 步失败（会话刚好被撤）：预点单已开着，
  等同「店员开了台、客人还没扫码」，不回退。
- 已经入桌的会话再调：直接返回它的预点单，不再开台。
- 独立部署加内部接口 `/internal/food/dining-sessions/open-check`。

**测试**：`DiningSessionTest` 新增五条（扫码三种结果；自动加入、已关不算、拼桌不选；先付门店；没开设定时拒绝开台；
开台失败会话不动、重试成功、重复调用不再开台）。`StorePolicyPublicationTest` 新增一条并补一条拒绝；
`FoodPolicyApiTest` 发布改用新路径并新增读设定新路径；`DiningSessionApiTest` 加开台路由；`SessionCommandsJsonTest` 加设定请求体。
餐饮核心 837 个（失败仍是 `FoodSchemaValidatorTest` 2 个）、接口 262 个全过。

**没有做的**
- 首位开台的测试里预点单服务、门店设定用的是替身：没有跑「真的开出预点单、占上台」的整条链路。
- 顾客端页面没有做（c-app 目前也没有调用扫码建会话）。
- `FOOD_SESSION_CHANGED` 事件没有发。
- 首位开台没有限制人数上限以外的条件（如营业时间、桌台状态），这些由预点单服务开台时原有的校验负责。

### M4 购物车（代码部分已实现，12-21 用户确认）

用户确认三项：建车的唯一性留到 M5（和建表一起加唯一键）；匿名会话搬到入桌服务；结帐中顾客可读车。

| 步 | 内容 | 状态 |
|---|---|---|
| 1 | 13 个购物车接口改成 POST 加固定路径 | 已实现 |
| 2 | 无桌的车（自取、外送）要用的买家会话改由入桌服务建 | 已实现 |
| 3 | 改行、归档行、归档整车不再锁预点单与会话，只锁自己的车行 | 已实现 |
| 4 | 「一张预点单只有一辆开着的车」加唯一键 | 留到 M5 |

**接口**（请求体 `CartCommands`，写法同 `CheckCommands`）

| 新路径 | 原路径 |
|---|---|
| `POST /biz/x/food/cart/get` | `GET /biz/x/food/carts/{cartNo}`（删） |
| `POST /biz/x/food/cart/create` | `POST /biz/x/food/stores/{storeNo}/carts`（Pocket 在用，保留） |
| `POST /biz/x/food/cart/replace-line` | `PUT /biz/x/food/carts/{cartNo}/lines/{sourceLineRef}`（Pocket 在用，保留） |
| `POST /biz/x/food/cart/archive-line` | `POST …/lines/{sourceLineRef}:archive`（删） |
| `POST /biz/x/food/cart/archive` | `POST /biz/x/food/carts/{cartNo}:archive`（Pocket 在用，保留） |
| `POST /biz/x/food/cart-delivery/get`、`/save` | `GET`、`PUT /biz/x/food/carts/{cartNo}/delivery`（删） |
| `POST /mp/x/food/cart/get`、`/create`、`/replace-line`、`/archive-line` | 顾客端原四个（删） |
| `POST /mp/x/food/cart-delivery/get`、`/save` | 顾客端原两个（删） |

- 顾客端原来放在查询参数里的 `sessionNo` 挪进请求体；查询串里带任何参数一律 400（原来只放行 `sessionNo`）。
- 顾客端建车的 `storeNo` 必填（顾客没有「当前门店」）。
- 删掉的 10 个旧路径三端与 Pocket 都没有调用。路径基线 903 → 895。

**买家会话搬到入桌**

- 入桌服务新增 `startBuyerSession(entity, store, buyer, key)`：建一条不带桌、权限为 `CART_H5`、30 分钟过期的会话，按键防重，
  记一条 `START_BUYER_SESSION` 动作日志（原来购物车自己建时没有日志）。只在同进程内调，没有走内部通道。
- 购物车建无桌的车变成两步、中间不包事务：先调上面的方法，再在自己的事务里建车。
  建车失败会留下一条 30 分钟后过期的会话，不回退；同键重试拿回同一条会话。
- 购物车服务不再往会话表插入。

**改车只锁自己的车行**

- 改行、归档行、归档整车：先锁车行，再读预点单状态、会话状态，都不加锁。
- 「结帐或日结冻结中不可改」照查：业务守卫新增 `assertMutableNow`（同 `assertMutable`，读预点单时不带 `FOR UPDATE`）。
- 空窗：读完状态后预点单才被关或冻结，这一次改车会写成功。兜底是下单时仍带锁检查预点单，放台、关单会把车关掉。
- **仍然带锁的两处**：建车（靠预点单行、会话行的锁保证只建一辆，等 M5 的唯一键）；
  `requireDiningRoomCart`（下单事务里挡住预点单被关，替代做法是 M5 的内容）。

**结帐中顾客可读车**：核对代码后发现已经是这样——顾客会话校验认「开着」和「结帐中」两种预点单，写车另由预点单状态检查拒掉。这次没有改，补了一条测试。

**守卫基线**：`CheckCartServiceImpl CART`、`CheckCartServiceImpl ENTRY` 两行都消失（购物车服务不再直接写会话表，只写购物车一个模块）。
注意这个守卫统计的是对 Mapper 的直接写和它认得的带锁查询；建车时用 `filter.last("FOR UPDATE")` 给预点单行、会话行加的锁它不认，
所以「基线里没有了」不等于「建车已经不锁别的模块的表」——那两把锁还在，见上。

**测试**：`CartServiceTest` 新增两条（别的事务拿着预点单行锁时改车照常写完、预点单结帐中改车被拒；
无桌建车经入桌建会话、同键重试只有一条会话）。`CartApiTest` 改用新路径；`SessionCommandsJsonTest` 加购物车请求体。
餐饮接口 263 个全过，核心 839 个（失败仍是 `FoodSchemaValidatorTest` 2 个），服务端与改动前相同。

**没有做的**
- 别的服务写车表的三处（下单时关车、渠道订单建车、挪批次时归档车）没有动，属于 M5 与之后。
- 外送地址服务（`DiningDeliveryService`）内部怎么读写、锁什么，这次没有看，只换了路径。
- shop-app 的整合测试没有跑；独立部署下「购物车调入桌建会话」靠两者同在餐饮服务进程里，没有单独的测试。
- 顾客端页面。

### M5 下单（代码部分四步已实现，12-21 用户确认分四步；换库在 M8 之后）

#### 换库挪到 M8 之后（12-21 用户确认）

原定 17 张表在 M5 一次换到行业库。核对守卫基线后改期，理由：

- 换库后批次表在行业库，退菜单、结帐单留在主数据源，是两个数据源，不能同事务。
- 现在有六个类同时写批次表和这些留下的表：`DiningReturnServiceImpl`、`BusinessReturnServiceImpl`、
  `BusinessReturnApprovalServiceImpl`、`KitchenReturnServiceImpl`（M7 改单）、`DiningCheckoutServiceImpl`、
  `DiningTransactionRecoveryServiceImpl`（M8 结帐）。M5 就换库，这六处会变成两个各自提交的事务。
- 守卫按类统计、不按事务统计；这六处是否真在同一个事务里，到 M7、M8 开工时逐个读。

**所以 M5 到 M8 都只改代码，表不动；六个类拆完后一次换库。** 跟着顺延的：行业库建 17 张表、迁数据、
建车的唯一键、动作日志的防重表、批次行的单价与行应收两栏。§0 的 AC1 落点相应改为「M8 之后」。

「后付不建零售订单」开关放门店设定的能力清单（同 M3 的两项），不改表。

| 步 | 内容 | 状态 |
|---|---|---|
| 1 | 下单接口改 POST 加固定路径 | 已实现 |
| 2 | 送厨拆步：甲 下单不再锁、不再写购物车表；丙 购物车提交中超时补做 | 已实现 |
| 2 乙 | 下单不再锁预点单行 | 已实现（12-21 用户确认补法） |
| 3 | 限量在自己的事务里占用、消耗、释放；两个补做 | 已实现 |
| 4 | 「后付不建零售订单」开关（预设关），下单一侧的分支 | 已实现 |

#### 第一步：接口路径（已实现）

请求体 `BatchCommands`，写法同 `CheckCommands`。

| 新路径 | 原路径 |
|---|---|
| `POST /biz/x/food/batch/place` | `POST /biz/x/food/stores/{storeNo}/batches`（Pocket 在用，保留） |
| `POST /biz/x/food/batch/get` | `GET /biz/x/food/batches/{batchNo}`（Pocket 在用，保留） |
| `POST /biz/x/food/batch/list` | `GET /biz/x/food/stores/{storeNo}/batches`（Pocket 在用，保留） |
| `POST /biz/x/food/batch/cancel` | `POST /biz/x/food/batches/{batchNo}:cancel`（删） |
| `POST /biz/x/food/batch/handover` | `POST …:handover`（Pocket 在用，保留） |
| `POST /biz/x/food/batch/confirm-packing` | `POST …:confirm-packing`（删） |
| `POST /biz/x/food/batch/custody-receipt/list` | `GET …/custody-receipts`（Pocket 在用，保留） |
| `POST /biz/x/food/batch/pickup-verification/get`、`/batch/verify-pickup` | `GET …/pickup-verification`、`POST …:verify-pickup`（删） |
| `POST /mp/x/food/batch/place`、`/mp/x/food/batch/get` | 顾客端原两个（删） |

- 只换路径，服务层一行没动；返回不变。
- 顾客端的 `sessionNo` 从查询参数挪进请求体，查询串带任何参数一律 400；下单的 `storeNo` 必填。
- 删掉的 6 个旧路径三端与 Pocket 都没有调用。路径基线 895 → 889。
- 两个带 `batches` 的接口不在这一步：`POST /biz/x/food/batches/{batchNo}/business-returns`（改单，M7）、
  `POST /mp/x/food/batches/{batchNo}/settlements`（结帐，M8）。

**测试**：`TradingHttpAcceptanceTest` 的下单、取消改走新路径（旧的下单路径仍有两条用例在测）；
`DiningBatchQueryApiTest` 加新路径的列表、越权、参数越界；`SessionCommandsJsonTest` 加批次请求体。
餐饮接口 264 个全过，核心 839 个（失败仍是 `FoodSchemaValidatorTest` 2 个），服务端与改动前相同。

**没有做的**：交接、确认打包、取餐核验、顾客端下单与查询这几个新路径没有接口测试（原来也没有），只有请求体解析的测试。

#### 第二步：送厨拆步（甲、乙、丙已实现，12-21 用户确认）

用户确认三项：不加字段；购物车对外多一个「提交中」状态；超时 5 分钟。

**核对出的现状**：送厨原本就是分段的——① 一个事务里锁预点单行、锁购物车行、占限量、写批次（准备中）；
② 事务外调零售建订单，失败标「结果未知」交恢复作业；③ 第二个事务里再锁预点单行和购物车行，写对应关系与批次行、
关购物车、限量转消耗、置已受理、发受理事件。整桌结帐那一侧「先置结帐中、再读在途批次」也已经有。

**甲：下单不再锁、不再写购物车表**

- 购物车服务新增四个命令（只有同进程的本地实现提供）：
  - `lockForPlacement`：开着 → 提交中，带版本条件，**版本号不变**（批次冻结的是锁车时的版本）；按请求键防重，
    同键重试算同一次，别的键来锁是冲突。同键重试时如果车已被超时退回开着，会重新锁上。
  - `closePlaced`：提交中（或开着）→ 已关，版本加一；重复调用无事发生。
  - `unlockPlacement`：提交中 → 开着。
  - `settleStaleSubmissions`：见丙。
- 下单：写批次之前先调锁车（`staged`）；写批次失败且这辆车名下没有在途批次时解锁。
  绑定事务提交后调关车。恢复作业把批次作废后调解锁。
- 下单里原来「锁购物车行」有两个用途，分开处理：
  - 挡住送厨期间改车 → 现在靠「提交中」状态，购物车改车本来就要求「开着」。
  - 同一个批次的绑定、取消、恢复之间排队 → 改成锁**批次自己的行**（`lockBatch`）。
- 改造前已经在途的批次，车还是「开着」：下单两处校验同时认「提交中」和「开着」，购物车改车时原有的「名下有在途批次就拒绝」也保留。

**丙：超时补做**

- 挂在现有的恢复作业上（`food-transaction-recovery`，每两分钟一轮），没有新增任务。
- 车停在「提交中」超过 5 分钟：名下有已绑定或已受理的批次 → 关车；有在途批次 → 不动，等恢复作业；一个都没有 → 退回开着。
- 收尾失败不影响这一轮恢复的结果，只记一条告警日志。

**契约变更**：购物车的 `status` 多一个对外可见的取值 `SUBMITTING`（送厨进行中）。表里原本就定义了这个值，代码此前没写过。
Pocket 的代码里没有读它；c-app 目前不调购物车。

**守卫基线**：`DiningOrderServiceImpl CART`、`DiningOrderServiceImpl ORDER` 两行消失（下单服务只写下单一个模块）。
同 M4 的提醒：守卫不认 `filter.last("FOR UPDATE")` 这种锁；下单服务里对购物车行的锁确实都去掉了，对预点单行的锁还在（见乙）。

**已知的窄缝**：甲请求锁了车、还没写批次就中断，5 分钟后被退回开着；乙请求随后锁车，这时甲拿原来的键重试会直接通过锁车那一步
（回执还在，而车确实是「提交中」，分不出是谁锁的）。两边会各写一个批次。要三件事同时发生才会碰上；
彻底堵住要在车上记「谁锁的」，那是换库时加的字段。

**乙：先停下、后照补法实现（实现见本节末「乙的实现」）**

确认单里说过：除了下单，还有两处靠锁预点单行和送厨互斥，如果它们没有做「先写自己、再读在途批次」那一半，就停下来报告。读完的结论是**都没有做**：

| 哪里 | 现在怎么做 | 去掉下单的锁之后的空窗 |
|---|---|---|
| 清台、换台、并桌、改人数（`CheckServiceImpl` 五处） | 锁预点单行 → 查「没有在途交易」→ 改预点单 → 提交 | 它查完、还没提交时，送厨写了批次并读到预点单仍开着 → 两边都成功，已关的预点单下多出一个批次 |
| 建立、确认分摊方案（`BusinessShareServiceImpl` 两处） | 锁预点单行 → 按当前批次算方案 → 写方案 | 送厨受理时会作废旧方案，但那时方案还没提交、看不到 → 留下一份按旧批次算的有效方案 |

可行的补法（没有做，等确认）：下单在写完批次之后、受理之后，各调一次预点单模块的检查，由预点单模块在**它自己的短事务里**锁预点单行再读。
这样下单的事务不再长时间拿着预点单的锁（不跨零售调用），而两边仍然排队；换库后也成立，因为那是预点单模块自己库里的事务。

**乙的实现**（用户确认「照补法做」）

- 预点单守卫（`CheckBusinessGuardService`）新增两个命令，各自开**自己的短事务**（`REQUIRES_NEW`），只有同进程实现提供：
  - `admitPlacement`：锁预点单行，读「还收不收单」（开着、没冻结、没在结帐），读完提交放锁。
  - `invalidateSharesAfterAcceptance`：锁预点单行，再作废分摊方案。
- 下单的送厨现在是：锁车 → 写批次并提交 → **调 `admitPlacement`** → 调零售 → 绑定受理并提交 → 关车 → **调 `invalidateSharesAfterAcceptance`**。
  - `admitPlacement` 不通过：把刚写的批次作废（准备中 → 已取消）、放掉限量和时段、解锁购物车，原样抛出冲突。
  - 只在批次还是「准备中」时问；同键重试会再问一次，已经过了这一步的批次不重问。
  - 受理事务里原有的那次作废保留（收掉已提交的方案）；提交后的这一次排在行锁后面，收掉受理那一刻还没提交的方案。只在这次调用真的把批次推到已受理时才做，重试不重复作废。
- 下单的事务里不再有任何对预点单行的锁：准备、受理、作废批次时的检查都改成只读（`assertMutableNow`）；事务内重复的两次「堂食授权检查」（它会锁预点单行）去掉，只留写批次之前、事务之外的那一次。
- 为什么这样两边仍然排队：清台、换台、冻结、结帐、分摊都先锁预点单行。它们如果先拿到锁并提交，`admitPlacement` 等到锁后读到的是它们提交后的状态；它们如果后拿到锁，批次已经提交，它们读得到。

**乙留下的窄缝**
- 绑定受理时的检查是只读的：零售订单已经建好之后、受理之前的那几毫秒里预点单被冻结，这个批次仍会受理（等同于它赶在冻结之前到）。结帐不受影响——结帐是先置结帐中、再读在途批次。
- 受理提交之后、`invalidateSharesAfterAcceptance` 之前进程中断，而同一刻恰好有一份方案正在确认：那份方案不会被作废。没有补做。
- 守卫的两个短事务没有并发测试（要两个连接真的抢同一行锁），只在下单测试里用替身验证了调用时机和不通过时的收尾。

**测试**：`DiningOrderServiceTest` 再增两条（预点单不收单 → 批次已取消、车回到开着、没有调零售；受理 → 只问一次、提交后作废一次、事务内没有带锁的检查），
原有「堂食授权检查调两次、第二次在事务内」的断言改成「只调一次、不在下单事务里」。核心 843 个，失败仍只有 `FoodSchemaValidatorTest` 2 个。

**测试**：`CartServiceTest` 新增两条（锁车归属、锁着不能改、解锁、关车；超时收尾的三种情况与未到时限）。
`DiningOrderServiceTest` 的购物车替身改成把锁车、关车、解锁落到库里；三处断言从「开着」改成「提交中」（批次在途时车锁着，是预期的行为变化）。
餐饮接口 264 个全过，核心 841 个（失败仍是 `FoodSchemaValidatorTest` 2 个），服务端与改动前相同。

**没有做的**
- 下单测试里购物车仍是替身（落库的效果是照着真实实现写的），没有把真的购物车服务和下单服务接在一起跑送厨。
- 先付在付款前取消（`DiningCheckoutServiceImpl`）不会主动解锁购物车——先付在绑定时车已经关了，这条路径不受影响，但没有写测试确认。
- 人头权益、订位预点、离线草稿等自己建批次的路径没有读，它们不经 `staged`，车不会被锁成「提交中」；改车仍靠「名下有在途批次就拒绝」挡住。

**「结帐中」状态（2026-12-21 确认，已实现）**

预点单表的 `status` 本来就有 `SETTLING`，代码从没写过，不用改表。「当前结帐单号」那一列不加：
要找一张预点单正在进行的结帐单，按预点单号查结帐单表就有；列等 M5 在行业库建表时再加。

判断预点单「是不是开着」的代码有 25 处左右。启用 `SETTLING` 后要分成两类，写错会出事的有四处：

| 哪里 | 现在 | 直接启用 `SETTLING` 会怎样 | 要改成 |
|---|---|---|---|
| 清台补做扫描（`recoverClosings`）与全量清台 | 预点单不是「开着」就结束占台 | 结帐到一半，桌子被放掉 | 结帐中也算还占着 |
| 服务费取人数（`feeCheck`） | 只认开着的预点单 | 结帐试算拿不到人数，服务费算不出来 | 结帐中也认 |
| 顾客会话校验（购物车 `authenticate`） | 只认开着的预点单 | 顾客在结帐期间看不了自己的车、付不了款 | 结帐中也认（只读与付款），写车仍拒 |
| Pocket 的桌台图 | 用 `status=OPEN` 查，并只画 `OPEN` 的 | 结帐中的桌子在 Pocket 上变成空桌 | 旧路径（Pocket 在用的）把结帐中当作开着返回；新路径返回真实状态 |

其余各处（加菜、改座位、换台、并桌、分摊、到店单、挪批次）本来在结帐期间就被业务守卫拒掉
（守卫会查这张预点单有没有进行中的结帐范围），启用后改成只看状态，结果一样。

结帐一侧的步骤（开发方案 §3.3「发起结帐」「取消结帐」「付清」）：

1. 发起：预点单 开着 → 结帐中（带旧状态条件的更新，改不动就是冲突）。已经是结帐中、又查不到进行中的结帐单的
   （上次停在这一步），视为可以接着做。
2. 读：有准备中的批次或待审的退菜 → 退回开着，提示稍后再结。
3. 写结帐单（冻结）——这一步不再锁预点单。
4. 取消：结帐单置取消之后，预点单 结帐中 → 开着。
5. 付清：结帐单置已结之后，预点单 → 已关（提交后做；失败由现有的轮询重跑补上）。
6. 补做：结帐中超过一段时间、又没有进行中的结帐单 → 退回开着。

实现落点：

- `CheckSettlementState`（`service/support`）：开着 → 结帐中、结帐中 → 开着、→ 已关三个带旧状态条件的更新，
  每次都加版本；`reopenStale` 是超时补做；`live(status)` 判断「客人还在桌上」（开着或结帐中）。
- `DiningPostpayCheckout`：发起时先置结帐中（`settling`），不再锁预点单；没做成且结帐单没落下就退回；
  结帐单落定之后在事务外关闭或退回预点单。它不再持有预点单的 Mapper。
- 维护作业每轮调 `CheckServiceImpl#recoverSettling`，超时 10 分钟。
- 旧路径（Pocket 在用的列表、详情）把结帐中显示为开着；列表新增筛选值 `LIVE`（开着或结帐中）。新格式接口返回真实状态。

测试（2026-12-21）：

| 验什么 | 测试 | 结果 |
|---|---|---|
| 发起后预点单是结帐中；付清关闭；取消退回；结帐后又有新批次的退回开着 | `DiningPostpayCheckoutTest`（原 10 个，改 1 处断言、补 2 处） | ✅ |
| 同时只有一个请求能置结帐中；超时且无结帐单才退回，退回后能再结 | `DiningPostpayCheckoutTest#onlyOneCheckoutCanMoveTheCheckToSettling`（新） | ✅ 第一次红在时区口径（更新时间按本地时间写、我按 UTC 比），改成同一口径后通过 |
| 后付结帐不再写或锁预点单表 | `FoodModuleWriteBoundaryTest` | ✅ 基线删掉 `DiningPostpayCheckout CHECK`；写或锁预点单表的类剩 5 个 |
| 餐饮两个模块整套 | `food-web` 255 个全过；`food-core` 825 个里 2 个失败（仍是 `FoodSchemaValidatorTest` 那两个）、67 个跳过 | |

按新行为改掉的一处断言：`paidStoreOrderSettlesAndClosesCheck` 里「发起结帐后、付款前预点单是 `OPEN`」改成 `SETTLING`。

没有测试直接覆盖的：结帐中时清台补做不放台、服务费仍取得到人数、顾客会话仍有效、出品轮次仍可操作这四处
（改的是判断条件，现有测试都没有走到「结帐中」这个状态）；旧路径把结帐中显示为开着；
付清后进程中断、靠轮询重跑来关预点单（读代码看到轮询会重进 `recover`，没有跑）；`shop-app` 的整合测试。

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1（过程） | `FoodMainDatasourceMapperRosterTest#mappersOnTheMainDatasourceOnlyShrink` | ✅ `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| AC2（过程） | `FoodModuleWriteBoundaryTest#aClassWritesOrLocksTablesOfOneModule` | ✅ `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| AC4 | `PocketContractShapeTest#endpointsPocketCallsKeepTheirShape` | ✅ `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`；第一次跑时 44 个全报「找不到处理方法」（组件扫描把带条件的控制器滤掉了），改成读类文件后通过 —— 说明缺接口时它确实会红 |

跑法（单独构建餐饮插件会因本机仓库缺 `svc-client` 0.1.1-SNAPSHOT 失败，经宿主工程连依赖一起编译）：

```bash
mvn -o -f backend/pom.xml -Pfood-embedded -pl ../backend-plugins/shop-industry-food/food-core -am test -Dtest='FoodModuleWriteBoundaryTest,FoodMainDatasourceMapperRosterTest' -Dsurefire.failIfNoSpecifiedTests=false
mvn -o -f backend/pom.xml -Pfood-embedded -pl ../backend-plugins/shop-industry-food/food-web -am test -Dtest='PocketContractShapeTest' -Dsurefire.failIfNoSpecifiedTests=false
```

没有跑的（M0）：餐饮现有的全部测试没有整套重跑（M0 只加了测试和一个还没有调用方的方法）。

### M1 桌台

| 验什么 | 测试 | 跑过 |
|---|---|---|
| 抽出后开台、清台、换台、并桌、改人数的行为不变 | `CheckServiceTest`、`PhysicalTableMoveTest`、`FoodMaintenanceServiceImplTest` | ✅ 38 个（跳过 4）、4 个、6 个，全过 |
| 预点单服务不再写桌台的表 | `FoodModuleWriteBoundaryTest` | ✅ 先红：`基线里已经不成立的行 ["CheckServiceImpl TABLE"]`；删掉这一行后通过 |
| 新格式请求体：编号与原请求体平铺一层、门店可不传、未知字段仍被拒 | `TableCommandsJsonTest`（3 个） | ✅ |
| 新格式接口走通；门店不传取当前门店、传了照常校验；越权、缺幂等键、分页超限仍被拒；应答带 `no-store` | `TableAreaApiTest`（4）、`TableConfigurationApiTest`（2）、`CheckApiTest`（4） | ✅ |
| Pocket 调的三条旧路径还在、形状没变 | `PocketContractShapeTest`，以及上面两份接口测试里对旧路径的断言 | ✅ 基线文件没有改动 |
| 餐饮两个模块整套 | `food-core`、`food-web` 全部测试 | `food-web` 254 个全过；`food-core` 824 个里 2 个失败、67 个跳过 |

`food-core` 失败的两个是 `FoodSchemaValidatorTest#rejectWrongPrimaryDatabase`、`#rejectUntrackedFoodTablesBeforeAnyMigration`，
报 `food V1 immutable checksum mismatch`。校验器和迁移脚本本次都没有动（工作区里没有改动），
脚本最后一次改动是 `03fbf4d03`（12-15 订单改名）；判断是那次留下的，没有回到那个提交上去验证，也没有在这里修。

没有跑的：`FoodCrossDomainDatabaseTest`（11 个，要一次性数据库 `FOOD_TEST_DISPOSABLE=true`，被跳过）——
它正是真实分库下的开台补偿与清台补做，这次搬的就是这段代码；宿主工程（`shop-app`）的测试没有跑。

## §6 对账二 · 设计 → 实现

提交后补 `git show --stat`。

### 偏差说明（M0）

| 确认单上写的 | 实际 | 原因 |
|---|---|---|
| 让行业库的事务里能发必达事件 | 没有改代码 | 读代码确认已经可以：`OutboxConfiguration` 把所有事务管理器登记到发件箱，行业库数据源已是可发布的连接（同一个 MySQL 实例时）。没有另跑测试证明，M2 预点单第一次在行业库事务里发事件时验 |
| 查询类应答加 `Cache-Control: no-store` | 没有改代码 | 安全链（`SpringSecurityAdapter`）没有关掉 Spring Security 默认的应答头，默认就带不缓存。没有实测，M1 第一个新格式接口的测试里断言 |
| 锁 Pocket 的 37 个接口 | 锁了 44 个 | Pocket 对出品任务的动作是动态拼的，九个动作都要锁；另有整桌结帐一个不带编号的 |
| 行业库建 17 张表 | 不在 M0 做 | 确认时已改：各模块做到时建自己的表 |

### 偏差说明（M1）

| 确认单上写的 | 实际 | 原因 |
|---|---|---|
| 桌台服务（接口加实现） | 一个内部协作类 `TableOccupancyOperations`，不是 `food-api` 里的服务接口 | 它的入参出参是 `food-core` 的实体，放不进 `food-api`；架构测试要求 `service/impl` 里只能是「接口加实现」，所以放 `service/support` |
| 拼桌开台搬到桌台服务 | 接口留在预点单服务，只换了路径 | 拼桌开台做的是「开一张预点单」，占台那一半已经走桌台一侧 |
| 重新生成接口总清单 | 生成了，但差异有 34 个文件 | 生成器把别的模块和 Pocket 近期的变动一起带出来了，不只是桌台这 13 条 |

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-21 | 用户定：接口一律 POST 加固定路径；按计划开发，每一步开工前确认方案 |
| 2026-12-21 | M0 方案确认（含「建表推到各模块」的调整），开始实现 |
| 2026-12-21 | M0 已实现；跑了三个新守卫测试（扫描面：餐饮插件五个模块的主代码；控制器只扫 `api.biz` 包），未提交 |
| 2026-12-21 | M1 桌台方案确认，开始实现 |
| 2026-12-21 | M1 已实现，未提交；`known-id-paths.txt` 少 7 条（余 915） |
| 2026-12-21 | M2 预点单方案确认，开始实现；接口新格式已加（`CheckApiTest` 5 个、`PocketContractShapeTest` 通过），其余未做 |
| 2026-12-21 | 用户定：M2 只搬三张，两张归属表改到 M5 |
| 2026-12-21 | M2：五处锁预点单改成只读状态；购物车与守卫的锁去不掉（缺 M4、M5 的互斥），已恢复，换库顺序待用户定 |
| 2026-12-21 | 用户定：预点单三张改到 M5 一起换库（17 张一次切），M2 只做代码 |
| 2026-12-21 | 「结帐中」方案确认并实现，未提交 |
