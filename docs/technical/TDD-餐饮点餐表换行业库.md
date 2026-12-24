# TDD · 餐饮点餐表换行业库

> 状态：餐饮侧已做完并用三个库实跑过；三库上线还差 §9 的几件，都不在餐饮代码里。更新：2026-12-23。

## 1 目标

主库、交易库、行业库分开时，先付整条流程能跑；单库开发环境用同一份代码。建表以 `deploy/ume/food-tables` 01、03、05 为准。
一个事务只写一个库；跨库用状态加补偿，每一步可重复执行。

## 2 表归哪个库

| 库 | 表 |
|---|---|
| 行业（18） | fnb_table_token、fnb_guest_session、fnb_check_cart、fnb_check_cart_item、fnb_order_batch、fnb_order_line、fnb_order_component、fnb_core_order_binding、fnb_core_line_allocation、fnb_check、fnb_seat、fnb_check_batch_membership、fnb_check_line_membership、fnb_check_freeze、fnb_operation_receipt、fnb_recipe、fnb_recipe_line、fnb_recipe_adjustment |
| 交易（8） | fnb_settlement、fnb_settlement_item、fnb_charge_intent、fnb_return、fnb_return_item、fnb_return_amendment、fnb_return_action、fnb_business_share_plan |
| 退役 | fnb_identity_authorization、fnb_identity_operation、fnb_dining_device、fnb_order_modifier、fnb_business_command、fnb_action_log |

菜单、菜品、选项、工位路由、限售、限量由菜单包并进商品表，本文不动。

点单异常 `fnb_order_exception` 也在行业库（私有迁移 V42）。

主库一张餐饮表都不留。`fnb_action_log` 不再读写，改写 `fnb_operation_receipt`；配方 3 张归行业库（§10）。

## 3 单库的 V40

- 5 列改名：分摊方案 `original_amount`、`effective_amount`，结账单与结账行 `due_amount`，行分配 `core_amount`。对外 JSON 字段名不变。
- 新列：批次桌号；点菜行单价、应收、币种；预点单当前结账单号；购物车提交键与「一张预点单一辆未下单的车」唯一键；会话上的代客授权字段。
- 新表：`fnb_operation_receipt`、`fnb_return_action`。旧撤单日志搬进前者，没走完的撤单能接着做。

## 4 跨库边界与补偿

| 边界 | 做法 | 失败后由谁补 |
|---|---|---|
| 结账冻结：批次锁（行业）→ 写结账单（交易） | 外层只锁不写，内层交易事务先提交 | 恢复扫描按结账单接着做 |
| 付清受理：批次受理（行业）→ 限量消耗 | 消耗移到受理提交之后 | 限量收尾扫描（5 分钟） |
| 后付结账（交易）↔ 预点单状态（行业） | 预点单状态与「预点单变了」事件用行业事务，结账单用交易事务 | 结账恢复扫描；停在结账中的由超时退回 |
| 申请、撤回、批准退菜：批次锁（行业）→ 退菜单（交易） | 同结账冻结 | 退菜恢复扫描 |
| 厨房处理退菜：制作任务（行业）↔ 退菜单（交易） | 见 §5 | `food-return-amendment-recovery` |
| 移菜、冻结、退菜 → 作废分摊方案（交易） | 先作废再提交行业改动；行业没提交成时方案只是多作废一次 | 不用补，重新分一次 |
| 恢复作业的租约 | 批次租约走行业，结账单与退菜单走交易 | 租约到期自动重来 |

发件箱不用改：同一实例内可在行业、交易事务里写主库的 `sys_outbox`。

跨库 SQL 已拆成各库各查：

- `FoodMappers`：`CheckMapper.tradeFacts`、`CheckMapper.formNos`、`SalesQuotaClaimMapper.settledBatchesWithReservedClaims`。
- `FoodBusinessOperationsMapper`：`checkBusinessGuardPendingReturns`、`checkBusinessGuardCountSettlementItem`、`checkCollaborationCountSettlementItem`、`checkCollaborationCountReturn`、`inheritedFeeContracts`。

## 5 换句柄带来的问题与做法

1. **厨房处理退菜**（`ReturnKitchenClaims`）：先在交易库写一条未定案的 `fnb_return_action` 和处理决定，再在批次锁里做厨房动作，最后定案。
   退钱、放库存只认定案。中途断了由下一次处理或恢复任务收尾：厨房做过就补定案，没做过就撤掉认领。
   三种故障（没停成、停成但丢了回音、停成后中断）有注入测试，见 `PaidReturnRefundTest`。
2. **防重回执**：回执在主库单独提交。外层行业事务回滚后，回执仍显示做完，同键重试会跳过厨房动作。
   退菜触发的厨房动作用 `fnb_kitchen_event` 的操作键防重，它和业务同库同事务。
   其余换到行业、交易事务的命令用 `ReleasingIdempotency.wrap`。
3. **批次锁的隔离级别**：`OrderBatchLock` 用默认级别，锁之前的普通读会定下快照。已改成读已提交。

## 6 默认不装配的功能

没有建表的功能默认关，名单、键与打开前要做的事见「餐饮-上线开关清单」§1。关着的服务由统一拒绝的替身顶上，不影响启动与下单。

**生产扣料没有开关**，一直开着。数量与成本只认库存服务的 `inv_production_operation`，用出品事件号防重：先查，没有才扣。
本地只在 `fnb_operation_receipt` 记处理到哪一步（`result_hash` 空 = 没完），由 `food-production-recovery` 补。原来两张扣料表退役。
边缘情况：扣料已发生、标记没写成、批次随即取消时，本地没有标记；库存账是对的。

## 7 启动校验

`FoodSchemaValidator` 按三个库各查各的表，只要求已打开功能的表；缺表时报 `[industry:表, trade:表, 表(主库)]`。
行业库单独绑定、模式为 `validate`、主库没有 `fnb_flyway_history` 时，当作按脚本建表，不查迁移历史。

## 8 验证

- 三库：`FoodPrepaySplitDatabaseNativeIT`、`FoodPostpaySplitDatabaseNativeIT`。主库、交易库、行业库各一个，每个库只留自己的表，走错句柄当场报缺表；
  把两条单库整链原样再跑一遍，每条流程走完都跑「开关清单」§3 的 8 个必启任务。
- 单库：`FoodPrepayFlowNativeIT`、`FoodPostpayFlowNativeIT`，各用自己的一次性库。放同一个库会互相改门店收款方案。

## 9 三库上线还差什么

前三件不在餐饮代码里，要宿主与零售改。前两件测试不绕过，三库整链里碰到它们的流程就是红的；第三件不绕过应用起不来，
测试先允许同名 Bean 覆盖（`FoodSplitDatabases.ALLOW_JOB_STORE`），修好后删掉。

1. 零售 `OrderServiceImpl.markPaid` 开的是主库事务，里面记支付小票要交易库事务：线上付款确认不了，整笔回滚。
2. 零售 `IndustryPartialFulfillmentMapper` 绑在主库，上菜登记履约报缺表。
3. `SHOP_JOB_ENABLED=true` 时应用起不来：任务库的 `jobDataSource` 与模块数据源同名。单库也一样。
4. `fnb_order_exception` 的部署脚本已有（`deploy/ume/food-tables/07-n_industry-order-exception.sql`），还没执行。
5. 配方 3 张表的部署脚本 `deploy/ume/food-tables/09-n_industry-recipe.sql` 还没执行。启动校验要求这三张表，执行前餐饮起不来。
6. 经营报表读的营业日 `fnb_business_day` 已随日结归行业库；部署脚本 `deploy/ume/food-tables/10-n_industry-day-close.sql` 已有，还没执行。报表打开前也要先执行，不只是打开日结前。

12-23 不绕过实跑：先付 13 条过 10，后付 11 条过 9。红的 5 条：线上付款确认 2 条（第 1 件）、上菜与外带核销各 1 条（第 2 件）、报表营业日 1 条（第 6 件）；
另外必启任务 `industry-non-payment-recovery` 因第 2 件跑不成，其余 7 个都成功。

## 10 主库 4 张表退出

依据 [09-审查单](../../deploy/ume/food-tables/09-审查单.md)。接口、事件、权限码、配置项都不变；没有新的私有迁移。

### 10.1 操作记录

10 个配置服务（餐牌、菜品、选项、工位、停售、配方、套餐、加料、渠道绑定、发布）改写 `fnb_operation_receipt`，统一经 `ConfigReceipts`。
列对应：`action_no`→`operation_no`，`before_ref`→`request_hash`，`after_ref`→`result_hash`，和 V40 搬数据时一致。

| 业务在哪个事务 | 记录怎么写 |
|---|---|
| 行业事务（工位、配方、发布配方） | 并进去，一起提交、一起回滚 |
| 别的库的事务（其余） | 记录先在行业库提交；业务回滚就删掉它 |

- 进程在两步之间断掉，会留下一条没做成的记录。同一请求重试时换掉它，不会被唯一键挡住。
- 换个请求重试时，这条会留在表里。餐牌下架查「谁停用的」按内容摘要取最近一条；摘要含版本号，做成的只有一条。
- 唯一键（主体、门店、对象、动作、请求）：逐个看过，每个命令对同一对象只写一条，请求号由动作、门店、请求键算出，互不相撞。

单库里 `fnb_action_log` 的旧数据不搬：旧版本停用的餐牌查不到停用记录，下架会报冲突。正式库没有这张表，不受影响。

### 10.2 配方

- 3 个 Mapper 归行业库。改配方、停用配方、发布配方都是一个行业事务：草稿、发布修订、操作记录同成同败。
- 防重回执在平台库，业务失败时用 `ReleasingIdempotency` 释放，同一请求能重试。
- 选项在商品库，校验时只读、锁不住。发布配方时按摘要再核对一次，选项改过就报冲突。
- 不加 `shop.food.recipes.enabled`，启动校验一律要求这 3 张表。

### 10.3 还留着的

- 发布餐牌、选项、套餐、加料时，草稿在商品库或交易库，修订与操作记录在行业库：先改草稿，再把修订和记录放进一个行业事务；外层退回就删掉这两条，同一请求可以重试。工位和配方的草稿就在行业库，同一个事务。
- 进程在两次提交之间断掉会留下一条修订。下一次按同一草稿版本发布时把它标成 `CANCELLED`，再往下排号。若中间先改过草稿，这条认不出来：已生效的会被下一次发布盖过，定时生效的到点仍会生效，要人工处理。
- 套餐、加料的编辑事务开在草稿所在的交易库。
- 套餐与加料的草稿表在交易库，事务开的还是主库的。同上，没改。

### 10.4 验证（2026-12-23）

- 内存库：10 个配置服务、餐牌下架、启动校验、句柄守卫共 215 条，没有失败，5 条只在 MySQL 上跑的跳过。`ConfigReceiptsTest` 用两个库验证回滚删记录、中断后重试、同请求写两条被拒。
- MySQL 分库：发布配方中途失败，草稿、修订、记录都退回，同一请求重试能做成（`FoodCrossDomainDatabaseTest`）。配方 3 张表按部署脚本的结构建。
- 三库整链：启动时断言主库没有餐饮表，通过。先付红 4 条、后付红 1 条，另外两条链的必启任务各红 1 个，原因都是 §9 的第 1、2 件；日志里缺的只有零售表 `ord_industry_*`。
- MySQL 三库分开：餐牌、选项、工位、套餐、加料发布到最后一步失败都能退回并重试成功；中断残留会被取消；套餐、加料编辑失败能退回（`FoodCrossDomainDatabaseTest`，25 个通过）。
- food-server 的 8 个 `*PrimaryDatabaseTest` 已补上行业库表，全部通过；商品端口在这里用内存替身（独立服务的类路径上不能有零售实现），真实读写由 food-core 的用例验证。顺带修了独立服务的启动：`shop.food.business-close.enabled` 没开时，两个报表接口不再装配。
