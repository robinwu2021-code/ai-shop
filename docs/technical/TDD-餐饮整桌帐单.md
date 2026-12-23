# TDD-餐饮整桌帐单（B6.1）

状态：已实现，未部署
档位：1（新增一个顾客端点、一个内部接口）。不改库表、权限码、i18n、配置
关联需求：餐饮任务清单 B6.1；H5 的字段需求在 `ai-shop-fnb-h5/docs/06-待后端提供的接口.md` 第 1 节
创建：2026-12-23

## §0 需求 → 设计

| AC | 需求 | 落点 | 测试 |
|---|---|---|---|
| AC1 | 金额与店员结帐一致，不另写一份 | `DiningPostpayCheckout#receivables`，结帐的 `freeze` 与 `bill` 共用 | `DiningPostpayCheckoutTest#theCustomerBillMatchesCheckoutAndLeavesNothingBehind` |
| AC2 | 只读：不锁桌、不建结帐单、不占优惠，也不试算 | 同上 | 同上 |
| AC3 | 会话不对、没开台、已关单一律未找到 | `CheckCartServiceImpl#authenticatedSession`（与看车同一套）；`bill` 再核一次帐单状态 | `CartServiceTest#tableViewFollowsTheCartRulesAndSummarisesTheCheck`、`DiningPostpayCheckoutTest#aClosedCheckHasNoBill` |
| AC4 | 算不准时标预估 | `estimated`：开始收款前为真，之后以门店订单为准、为假 | 同 AC1 |
| AC5 | 不返回顾客资料、原因、操作人 | `TableBillVO` 没有这些字段 | `TableBillApiTest` |

## §2 契约

`POST /mp/x/food/table/bill/get`（最后一段要是动作词，所以带 `get`），请求体 `{ "sessionNo": "…" }`，头 `X-Food-Session`，不要求登录。字段说明见 `TableBillVO`。
独立部署经 `POST /internal/food/table/bill` 转发。

- 应付 = 小计 + 费用 − 优惠；还要付 = 应付 − 已付（扣掉已退的）。
- 退菜减在行金额上，全退的行列出、金额为 0。批次级的差额：多的进费用，少的进优惠。
- 没有零售订单的批次还有退菜没批完时，结帐会拒绝，帐单先按没退的算（这时一定是预估）。
- 单独付清、取消的批次不列，与结帐一致。没落定的批次只计入 `pendingBatches`。
- 不返回税额：结帐这一步没有单独的税。
- 菜名是现在的名字，下单时没有存；规格、口味是下单时存的。

## §3 已知限制

- 移到别桌的菜只在现在那桌的帐单里出现，与结帐同一段计算，见 [TDD-餐饮拆菜移批后的结帐](TDD-餐饮拆菜移批后的结帐.md)。
- 付清后帐单随即关闭、会话失效，顾客很快就看不到，不是看到清台为止。要延长得改会话规则。
- 分次付款时，中途每付一笔不会推刷新；其余变化沿用 `table/stream` 现有事件。
- 每看一次要逐批读零售的应收；H5 轮询要放慢，靠推送刷新。
