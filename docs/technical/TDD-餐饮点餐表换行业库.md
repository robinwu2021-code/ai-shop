# TDD · 餐饮点餐表换行业库

> 状态：进行中。已做 V40 与实体列名（§3）；句柄切换、跨库拆分、功能开关、启动校验、三库用例都还没写。
> 本文的代码清单按 `f01b44377f` 读出，并入新 v2 后要重查（尤其后付结账，那边加了活动与券）。

## 1 目标

主库、交易库、行业库分开时，先付整条流程能跑；单库开发环境用同一份代码。建表以 `deploy/ume/food-tables` 01、03、05 为准。
一个事务只写一个库；跨库用状态加补偿，每一步可重复执行。

## 2 表归哪个库

| 库 | 表 |
|---|---|
| 行业（15） | fnb_table_token、fnb_guest_session、fnb_check_cart、fnb_check_cart_item、fnb_order_batch、fnb_order_line、fnb_order_component、fnb_core_order_binding、fnb_core_line_allocation、fnb_check、fnb_seat、fnb_check_batch_membership、fnb_check_line_membership、fnb_check_freeze、fnb_operation_receipt |
| 交易（8） | fnb_settlement、fnb_settlement_item、fnb_charge_intent、fnb_return、fnb_return_item、fnb_return_amendment、fnb_return_action、fnb_business_share_plan |
| 退役 | fnb_identity_authorization、fnb_identity_operation、fnb_dining_device、fnb_order_modifier、fnb_business_command |

菜单、菜品、选项、工位路由、限售、限量由菜单包并进商品表，本文不动。

## 3 单库的 V40（已提交）

- 5 列改名：分摊方案 `original_amount`、`effective_amount`，结账单与结账行 `due_amount`，行分配 `core_amount`。对外 JSON 字段名不变。
- 新列：批次桌号；点菜行单价、应收、币种；预点单当前结账单号；购物车提交键与「一张预点单一辆未下单的车」唯一键；会话上的代客授权字段。
- 新表：`fnb_operation_receipt`、`fnb_return_action`。旧撤单日志搬进前者，没走完的撤单能接着做。
- 新列目前只有结构和实体字段，业务代码还没写入。

## 4 跨库边界与补偿（设计，未实现）

| 边界 | 做法 | 失败后由谁补 |
|---|---|---|
| 结账冻结：批次锁（行业）→ 写结账单（交易） | 外层只锁不写，内层交易事务先提交 | 恢复扫描按结账单接着做 |
| 付清受理：批次受理（行业）→ 限量消耗 | 消耗移到受理提交之后 | 限量收尾扫描（5 分钟） |
| 后付结账（交易）↔ 预点单状态（行业） | 预点单状态与「预点单变了」事件用行业事务，结账单用交易事务 | 结账恢复扫描；停在结账中的由超时退回 |
| 申请、撤回、批准退菜：批次锁（行业）→ 退菜单（交易） | 同结账冻结 | 退菜恢复扫描 |
| 厨房处理退菜：制作任务（行业）↔ 退菜单（交易） | 见 §5 | 退菜改单恢复，需要新增一支 |
| 移菜、冻结、退菜 → 作废分摊方案（交易） | 先作废再提交行业改动；行业没提交成时方案只是多作废一次 | 不用补，重新分一次 |
| 恢复作业的租约 | 批次租约走行业，结账单与退菜单走交易 | 租约到期自动重来 |

发件箱不用改：同一实例内可在行业、交易事务里写主库的 `sys_outbox`。

跨库 SQL 要拆成两次查：

- `FoodMappers`：`CheckMapper.tradeFacts`、`CheckMapper.formNos`、`SalesQuotaClaimMapper.settledBatchesWithReservedClaims`（菜单包已拆，合并时以它为准）。
- `FoodBusinessOperationsMapper`：`checkBusinessGuardPendingReturns`、`checkBusinessGuardCountSettlementItem`、`checkCollaborationCountSettlementItem`、`checkCollaborationCountReturn`、`inheritedFeeContracts`。这个类要按行业、交易、主库分成三个 JdbcTemplate。

## 5 换句柄时会新出现的问题

1. **厨房处理退菜**（`KitchenReturnServiceImpl`、`ReturnKitchenSettlement`）：批次换到行业库后，厨房动作并入外层的批次锁事务，会晚于退菜单提交。
   外层没提交成时，退菜单已是「厨房已处理」，菜却没停；付过款的还会照常退款、放库存。
   做法：先在交易库落一条未完成的 `fnb_return_action` 和处理决定，再做厨房动作，最后定案；未完成的由恢复扫描补。
   有未完成记录时，撤回与另一次处理都拒绝。
2. **防重回执**：回执在主库单独提交。外层行业事务回滚后，回执仍显示做完，同键重试会跳过厨房动作。
   退菜触发的厨房动作改用 `fnb_kitchen_event` 的操作键防重，它和业务同库同事务。
   其余换到行业、交易事务的命令用 `ReleasingIdempotency.wrap`。
3. **批次锁的隔离级别**：`OrderBatchLock` 用默认级别，锁之前的普通读会定下快照。改成读已提交。

## 6 默认不装配的功能（设计，未实现）

日结、服务单、费用、外送、订位预点、运营个案、排队通知加开关，默认关；离线、权益、外卖平台、寄存沿用已有开关。
关着的服务注入一个统一拒绝的替身，启动与下单不受影响。
生产扣料的两张表也没建到新库，是否默认关要用户确认。

## 7 启动校验（未实现）

按三个库各查各的表，只要求已打开功能的表；缺表时报出哪个库缺哪张。

## 8 验证

- 三库整链：下单、付款、进厨房、上菜、退一道菜，店员与顾客各一遍；清台后下一桌。
- 单库：`FoodPrepayFlowNativeIT`、`FoodPostpayFlowNativeIT`，各用自己的一次性库。放同一个库会互相改门店收款方案。
