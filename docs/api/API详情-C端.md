# C 端 API 详情 · c-app（消费者小程序 / H5）

> 由 `npm run gen:api-detail` 从 OpenAPI 生成，**请勿手改**。
> 契约源：[`openapi.yaml`](openapi.yaml)　总表：[API 清单](API清单.md)

## 通用约定

| 项 | 约定 |
|---|---|
| 响应包 | `{ code, msg, data }`，`code=0` 表示成功；下文「出参」只描述 `data` |
| 分页 | 入参 `page`（从 1 起）、`size`；出参 `{ records, total, page, size }` |
| 金额 | 一律**最小货币单位整数**（分），字段名以 `Minor` 结尾。禁止浮点 |
| 时间 | 毫秒时间戳整数，字段名以 `At` 结尾 |
| 业务单号 | 字符串，字段名以 `No` 结尾（`orderNo`/`goodsNo`…），非自增 ID |
| 枚举 | 大写下划线常量；取值见「数据模型」对应条目 |
| 命名 | camelCase |
| 鉴权 | 🔒 = 需 Bearer token；越权拦截以后端为准，前端仅做展示裁剪 |

完整口径（错误码分段、HTTP 状态码取舍、空值语义、幂等）见 [响应格式规范](响应格式规范.md)。

---

## 接口

### after-sale

#### GET `/mp/after-sale`

我的售后单　🔒

**入参**：无

**出参**（`data`）

类型：[`AfterSale`](#aftersale)\[\]


#### POST `/mp/after-sale/{afterSaleNo}/cancel`

撤销售后申请　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

**出参**（`data`）

类型：[`AfterSale`](#aftersale)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `afterSaleNo` | `string` | 是 | 售后单号。**售后是独立资源，不是订单上的一个字段** —— 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台， 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。 |
| `refundExecution` | [`RefundExecutionProgress`](#refundexecutionprogress) \| `null` | 否 | 原执行的资金进度和资源恢复结果；旧记录可缺省。 |
| `subOrderNo` | `string` | 是 | 所属**子订单**号（`SUB…`）。 ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。** C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号 （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上， 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。 |
| `orderNo` | `string` | 是 | 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。 展示「同一次下单」时用它，关联单张订单卡片请用  {@link  subOrderNo } 。 |
| `type` | [`AfterSaleType`](#aftersaletype) | 是 | 售后类型：仅退款 / 退货退款 |
| `status` | [`AfterSaleStatus`](#aftersalestatus) | 是 | 售后单状态，独立于订单状态流转 |
| `reason` | `string` | 是 | 用户填写的售后原因 |
| `images` | `string`\[\] | 是 | 举证图（破损、少件的照片）。是否必填由售后类型决定 |
| `refundMinor` | `number` | 是 | 这张售后单要退的钱（分）。**不等于订单金额** —— 一张子订单可以只退其中一件，也可以先后发起多次。 <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明， 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 —— 直到有人退三件里的一件。 |
| `instant` | `boolean` | 否 | 极速退：金额在阈值内的仅退款，系统自动通过。 **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。 |
| `merchantReply` | `string` | 否 | 商家同意/驳回时的说明 |
| `refundMode` | [`RefundMode`](#refundmode) | 否 | 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。 积分形式不退现金、不回冲分账，按核定额折积分补偿。 |
| `refundPoints` | `number,null` | 否 | 退款形式为 POINTS 时发放的积分数；现金时为空 |
| `approvedMinor` | `number,null` | 否 | 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） |
| `fulfillStage` | [`FulfillStage`](#fulfillstage) \| `null` | 否 | 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。 B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。 |
| `waitReceipt` | `boolean` | 否 | 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） |
| `canEscalate` | `boolean` | 否 | 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。 |
| `returnExpressNo` | `string` | 否 | 用户寄回的运单号（RETURN_REFUND） |
| `returnItems` | `object`（见下）\[\] | 否 | 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 |
| `returnInventoryStatus` | `PENDING` \| `COMPLETED` \| `FAILED` \| `PLATFORM_UPDATED` \| `NOT_TRACKED` \| `null` | 否 | 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 |
| `disputeReason` | `string` | 否 | 上升平台时用户的申诉理由 |
| `updatedAt` | `number` | 是 | 最后一次状态变更时间。超时自动同意等时效规则以它为基准 |
| `createdAt` | `number` | 否 | 申请时间 |
| `liability` | `string` | 否 | 责任方，平台裁决后才有（口径未定） |
| `timeline` | `object`（见下）\[\] | 否 | 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 |
| `impact` | [`RefundImpact`](#refundimpact) \| `null` | 否 | 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。 |

`returnItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `skuNo` | `string,null` | 否 | — |
| `title` | `string` | 是 | — |
| `requestedQty` | `number` | 是 | — |

`timeline[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `at` | `number` | 是 | — |


#### POST `/mp/after-sale/{afterSaleNo}/escalate`

上升平台裁决　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

**出参**（`data`）

类型：[`AfterSale`](#aftersale)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `afterSaleNo` | `string` | 是 | 售后单号。**售后是独立资源，不是订单上的一个字段** —— 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台， 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。 |
| `refundExecution` | [`RefundExecutionProgress`](#refundexecutionprogress) \| `null` | 否 | 原执行的资金进度和资源恢复结果；旧记录可缺省。 |
| `subOrderNo` | `string` | 是 | 所属**子订单**号（`SUB…`）。 ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。** C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号 （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上， 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。 |
| `orderNo` | `string` | 是 | 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。 展示「同一次下单」时用它，关联单张订单卡片请用  {@link  subOrderNo } 。 |
| `type` | [`AfterSaleType`](#aftersaletype) | 是 | 售后类型：仅退款 / 退货退款 |
| `status` | [`AfterSaleStatus`](#aftersalestatus) | 是 | 售后单状态，独立于订单状态流转 |
| `reason` | `string` | 是 | 用户填写的售后原因 |
| `images` | `string`\[\] | 是 | 举证图（破损、少件的照片）。是否必填由售后类型决定 |
| `refundMinor` | `number` | 是 | 这张售后单要退的钱（分）。**不等于订单金额** —— 一张子订单可以只退其中一件，也可以先后发起多次。 <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明， 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 —— 直到有人退三件里的一件。 |
| `instant` | `boolean` | 否 | 极速退：金额在阈值内的仅退款，系统自动通过。 **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。 |
| `merchantReply` | `string` | 否 | 商家同意/驳回时的说明 |
| `refundMode` | [`RefundMode`](#refundmode) | 否 | 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。 积分形式不退现金、不回冲分账，按核定额折积分补偿。 |
| `refundPoints` | `number,null` | 否 | 退款形式为 POINTS 时发放的积分数；现金时为空 |
| `approvedMinor` | `number,null` | 否 | 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） |
| `fulfillStage` | [`FulfillStage`](#fulfillstage) \| `null` | 否 | 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。 B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。 |
| `waitReceipt` | `boolean` | 否 | 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） |
| `canEscalate` | `boolean` | 否 | 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。 |
| `returnExpressNo` | `string` | 否 | 用户寄回的运单号（RETURN_REFUND） |
| `returnItems` | `object`（见下）\[\] | 否 | 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 |
| `returnInventoryStatus` | `PENDING` \| `COMPLETED` \| `FAILED` \| `PLATFORM_UPDATED` \| `NOT_TRACKED` \| `null` | 否 | 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 |
| `disputeReason` | `string` | 否 | 上升平台时用户的申诉理由 |
| `updatedAt` | `number` | 是 | 最后一次状态变更时间。超时自动同意等时效规则以它为基准 |
| `createdAt` | `number` | 否 | 申请时间 |
| `liability` | `string` | 否 | 责任方，平台裁决后才有（口径未定） |
| `timeline` | `object`（见下）\[\] | 否 | 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 |
| `impact` | [`RefundImpact`](#refundimpact) \| `null` | 否 | 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。 |

`returnItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `skuNo` | `string,null` | 否 | — |
| `title` | `string` | 是 | — |
| `requestedQty` | `number` | 是 | — |

`timeline[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `at` | `number` | 是 | — |


#### POST `/mp/after-sale/{afterSaleNo}/ship`

填退货运单号　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

**出参**（`data`）

类型：[`AfterSale`](#aftersale)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `afterSaleNo` | `string` | 是 | 售后单号。**售后是独立资源，不是订单上的一个字段** —— 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台， 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。 |
| `refundExecution` | [`RefundExecutionProgress`](#refundexecutionprogress) \| `null` | 否 | 原执行的资金进度和资源恢复结果；旧记录可缺省。 |
| `subOrderNo` | `string` | 是 | 所属**子订单**号（`SUB…`）。 ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。** C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号 （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上， 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。 |
| `orderNo` | `string` | 是 | 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。 展示「同一次下单」时用它，关联单张订单卡片请用  {@link  subOrderNo } 。 |
| `type` | [`AfterSaleType`](#aftersaletype) | 是 | 售后类型：仅退款 / 退货退款 |
| `status` | [`AfterSaleStatus`](#aftersalestatus) | 是 | 售后单状态，独立于订单状态流转 |
| `reason` | `string` | 是 | 用户填写的售后原因 |
| `images` | `string`\[\] | 是 | 举证图（破损、少件的照片）。是否必填由售后类型决定 |
| `refundMinor` | `number` | 是 | 这张售后单要退的钱（分）。**不等于订单金额** —— 一张子订单可以只退其中一件，也可以先后发起多次。 <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明， 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 —— 直到有人退三件里的一件。 |
| `instant` | `boolean` | 否 | 极速退：金额在阈值内的仅退款，系统自动通过。 **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。 |
| `merchantReply` | `string` | 否 | 商家同意/驳回时的说明 |
| `refundMode` | [`RefundMode`](#refundmode) | 否 | 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。 积分形式不退现金、不回冲分账，按核定额折积分补偿。 |
| `refundPoints` | `number,null` | 否 | 退款形式为 POINTS 时发放的积分数；现金时为空 |
| `approvedMinor` | `number,null` | 否 | 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） |
| `fulfillStage` | [`FulfillStage`](#fulfillstage) \| `null` | 否 | 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。 B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。 |
| `waitReceipt` | `boolean` | 否 | 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） |
| `canEscalate` | `boolean` | 否 | 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。 |
| `returnExpressNo` | `string` | 否 | 用户寄回的运单号（RETURN_REFUND） |
| `returnItems` | `object`（见下）\[\] | 否 | 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 |
| `returnInventoryStatus` | `PENDING` \| `COMPLETED` \| `FAILED` \| `PLATFORM_UPDATED` \| `NOT_TRACKED` \| `null` | 否 | 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 |
| `disputeReason` | `string` | 否 | 上升平台时用户的申诉理由 |
| `updatedAt` | `number` | 是 | 最后一次状态变更时间。超时自动同意等时效规则以它为基准 |
| `createdAt` | `number` | 否 | 申请时间 |
| `liability` | `string` | 否 | 责任方，平台裁决后才有（口径未定） |
| `timeline` | `object`（见下）\[\] | 否 | 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 |
| `impact` | [`RefundImpact`](#refundimpact) \| `null` | 否 | 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。 |

`returnItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `skuNo` | `string,null` | 否 | — |
| `title` | `string` | 是 | — |
| `requestedQty` | `number` | 是 | — |

`timeline[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `at` | `number` | 是 | — |


#### GET `/mp/after-sale/reasons`

售后原因清单　🔒

**入参**：无

**出参**（`data`）

类型：[`AfterSaleReason`](#aftersalereason)\[\]


### card

#### GET `/mp/card/mine`

我的卡包　🔒

**入参**：无

**出参**（`data`）

类型：[`UserCard`](#usercard)\[\]


### cart

#### GET `/mp/cart`

购物车　🔒

**入参**：无

**出参**（`data`）

类型：[`CartItem`](#cartitem)\[\]


#### POST `/mp/cart/add`

加入购物车　🔒

**入参**

请求体：[`CartAddReq`](#cartaddreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号。购物车按 SKU 去重，同商品不同规格是两行 |
| `qty` | `number` | 是 | 加购件数，正整数 |
| `storeNo` | `string` | 否 | 买家正在逛的那家店（2026-09-30 门店化口径）。 **只用于这一刻的库存校验，不落库** —— 购物车行上没有门店， 下单时由后端自行落店（它判「在架 ∧ 有货」）。 不带 = 没有门店上下文（从首页那类跨店目录加的购），按主体口径判。 |

**出参**（`data`）

类型：[`CartItem`](#cartitem)\[\]


#### POST `/mp/cart/remove`

移除商品　🔒

**入参**

请求体：[`CartRemoveReq`](#cartremovereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNos` | `string`\[\] | 是 | 要删除的 SKU 列表。批量是因为购物车支持多选删除 |

**出参**（`data`）

类型：[`CartItem`](#cartitem)\[\]


#### POST `/mp/cart/update`

修改数量　🔒

**入参**

请求体：[`CartUpdateReq`](#cartupdatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 要改的 SKU |
| `qty` | `number` | 是 | 改后的件数。传 0 等同于删除该行 |

**出参**（`data`）

类型：[`CartItem`](#cartitem)\[\]


### community

#### GET `/mp/community`

全部已开通社区（附近为空时的出路）　🔒

**入参**：无

**出参**（`data`）

类型：[`Community`](#community)\[\]


#### GET `/mp/community/{communityNo}`

按号取一个社区　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `communityNo` | path | `string` | 是 | 社区单号 |

**出参**（`data`）

类型：[`Community`](#community)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | 社区单号 |
| `name` | `string` | 是 | 社区名（小区名） |
| `address` | `string` | 是 | 社区地址 |
| `cityCode` | `string` | 是 | 所属城市。全市范围的商家靠它判定可达 |
| `regionCode` | `string` | 否 | 所属街道/镇（9 位区划码）。商家框范围时「按街道看聚落」靠它 —— 不下发的话端上只能拿到一锅平铺清单，街道视图无从分组。 |
| `kind` | `string` | 否 | `ESTATE` 小区 / `VILLAGE` 村 / `BUILDING` 楼栋（写字楼）。 **不再只是展示标签**：`BUILDING` 这一档参与匹配 —— 定位到最内层聚落时 「层级优先于距离」，站在楼门口时隔壁小区的中心可能比本楼中心更近， 按距离取会把「我在 3 幢」判成「我在隔壁小区」，而两者的商品池不同。 |
| `parentNo` | `string,null` | 否 | 所属聚落（楼栋 → 小区/园区）。**为空 = 顶层聚落**，直接挂 `regionCode`。 只做两层：园区 › 楼 › 单元 › 户会没完没了，而单元和户不是服务单位 —— 没有商家按单元框范围，它们属于收货地址的门牌号。 |
| `distance` | `number` | 是 | 米 |
| `pickups` | [`Pickup`](#pickup)\[\] | 是 | 本社区可用的自提点 |
| `originCode` | `string,null` | 否 | 官方村码，只有 `kind=VILLAGE` 且经官方名录开通的才有。**`regionCode` 是它挂的 街道/镇，不是它自己** —— 经营范围选择器再往下钻一层要用这个码，不能用 regionCode， 否则「牛杜村」会被当成「牛杜镇」去下钻。 |
| `originName` | `string,null` | 否 | `originCode` 对应的原始官方名（「景滑村委会」，未清理）——仅供展示/追溯， 判「是不是村委会」不要解析它，用下面的 `rural` 字段（服务端存的，不是端上猜的）。 |
| `rural` | `boolean` | 否 | 是不是村委会（`sys_region.rural`，经 origin_code 反查）。只对 kind=VILLAGE 有意义： 村委会到此为止、不再下钻；居委会/社区还能再挑具体小区。 |
| `latE6` | `number,null` | 否 | 官方村名录批量补录过的坐标，可能为空 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |


#### GET `/mp/community/nearby`

附近社区与自提点　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `lat` | query | `number` | 否 | 纬度 |
| `lng` | query | `number` | 否 | 经度 |

**出参**（`data`）

类型：[`Community`](#community)\[\]


#### GET `/mp/community/regions`

有已开通社区的区域清单　🔒

**入参**：无

**出参**（`data`）

类型：[`RegionOption`](#regionoption)\[\]


### config

#### GET `/mp/config/bootstrap`

冷启动配置　🔒

**入参**：无

**出参**（`data`）

类型：[`BootstrapConfig`](#bootstrapconfig)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `defaultSkin` | `string` | 是 | 默认皮肤（`fresh` / `brand` …）。用户没挑过时按它渲染 |
| `features` | [`Record_string_boolean`](#record_string_boolean) | 是 | 平台开关。取值见各自的使用点，例如 `merchant.apply.mp-visible` |
| `minAppVer` | `string` | 是 | 低于它要提示升级 |
| `serviceHours` | `string` | 是 | 客服在线时段，形如 `09:00-21:00`。只用于展示，不参与任何判断 |
| `merchantApp` | `object`（见下） | 否 | 商家版 App 的下载地址，按平台各一条。 **由后端下发，端上不写死域名** —— 写在端上就有两处真源（官网一份、小程序一份）， 而这个项目已经错过一次：商家端链接曾写死成 `shop.example.com`，印了贴纸才发现。 **空的那一档不显示**，不是显示一个点不开的地址。iOS 版在苹果审核队列里， 上架前那一档是 TestFlight 公开链接，现在是空的。 |
| `customerService` | `object`（见下） | 否 | 微信客服（企业微信那款）的接入参数，给 `wx.openCustomerServiceChat` 用。 **两个都有才算配好**：缺一个端上就回落到小程序原生的 `open-type="contact"`。 拿半截参数去调那个 API，失败是**静默**的 —— 界面上与「压根没配」一模一样， 所以回落要整体判，不能一个一个判。 **为什么随冷启动发，而不是点的时候现拉**：那个 API 在 iOS 上要求由用户手势 **直接**触发，先 `await` 再调会被判「并非点击触发」；Android 却能过， 于是这个坑只在 iOS 真机上现形。值必须在点击之前就在端上。 |

`merchantApp` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `android` | `string` | 是 | — |
| `ios` | `string` | 是 | — |
| `androidVersion` | `string` | 否 | 安卓包的**最新版本号**，后端从发版脚本写的 `/dl/latest.json` 读。 **端上不要再写一份** —— 版本号此前写死在三处（官网 site.config、 服务器 env、人的记性），每处都要手工跟，于是每处都会掉队： 2026-09-30 查出服务器那处停在 0.4.98，而官网已经 0.5.21，差二十多版。 掉队时下载照样 200、照样装得上，只是功能旧，**没有任何信号**。 空串 = 后端也没读到清单，端上就不显示版本号（不显示好过显示一个猜的值）。 |

`customerService` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `corpId` | `string` | 是 | 企业微信 CorpID。**同主体还不够，必须在小程序后台绑过** —— 没绑的表现是 `errCode 6`，而界面上看着仍然只是「点了没反应」。 |
| `url` | `string` | 是 | 客服接入链接（企微后台 → 应用管理 → 微信客服 → 客服账号详情） |


### coupon

#### GET `/mp/coupon`

优惠券列表　🔒

**入参**：无

**出参**（`data`）

类型：[`Coupon`](#coupon)\[\]


#### POST `/mp/coupon/{couponNo}/receive`

领取优惠券　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `couponNo` | path | `string` | 是 | 券单号 |
| `Idempotency-Key` | header | `string` | 否 | 商家 PMT 券领取请求键，按用户与券模板区分。 |

**出参**（`data`）

类型：[`Coupon`](#coupon)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `couponNo` | `string` | 是 | 券单号 |
| `title` | `string` | 是 | 券名，如「满 50 减 5」 |
| `type` | [`CouponType`](#coupontype) | 是 | 类型 |
| `faceMinor` | `number` | 是 | 满减面额（最小货币单位）。`DISCOUNT` 券为 0 |
| `discountRate` | `number` | 是 | 折扣**万分比**，8500 = 八五折。`FULL_CUT` 券为 0 |
| `thresholdMinor` | `number` | 是 | 使用门槛（最小货币单位）。0 表示无门槛 |
| `maxDiscountMinor` | `number` | 是 | 折扣券封顶（最小货币单位）。仅 `DISCOUNT` 有意义 |
| `funder` | [`CouponFunder`](#couponfunder) | 是 | 谁出这笔钱：平台 / 商家。**结算口径不同** |
| `merchantNo` | `string` | 是 | 商家券的归属商家；平台券为空 |
| `startAt` | `number` | 是 | 可领取/可用的时间窗 |
| `endAt` | `number` | 是 | 结束时刻（毫秒） |
| `remain` | `number` | 是 | 剩余可领数量 |
| `received` | `boolean` | 是 | 当前用户是否已领取。列表页据此显示「领取」还是「去使用」 |
| `status` | [`CouponStatus`](#couponstatus) | 是 | 状态 |
| `scopeDesc` | `string` | 是 | 适用范围文案，如「仅限张记粮油店」。展示用，实际校验在服务端 |


#### POST `/mp/coupon/best`

最优券试算（含不可用原因）　🔒

**入参**：无

**出参**（`data`）

类型：[`CouponBestResult`](#couponbestresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bestUserCouponNo` | `string,null` | 否 | 最划算的那张（端上默认选它）。没有可用券时为空 |
| `discountMinor` | `number` | 是 | 选最优那张能省多少（最小货币单位） |
| `usable` | [`UserCoupon`](#usercoupon)\[\] | 是 | 这一单能用的 |
| `unusable` | `object`（见下）\[\] | 是 | 用不了的，以及为什么 |

`unusable[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | — |
| `reason` | `string` | 是 | 后端给的中文原句。**端上只在拿不到 `code` 时回落显示它** —— 它是硬编码中文，且门槛那句以「分」为单位（「还差 2000 分」）。 |
| `code` | `string,null` | 否 | BELOW_THRESHOLD / EXPIRED / NOT_STARTED。老后端没有这个字段 |
| `gapMinor` | `number,null` | 否 | 差多少（最小货币单位）。只有 BELOW_THRESHOLD 有值 |


#### GET `/mp/coupon/mine`

我领到的券　🔒

**入参**：无

**出参**（`data`）

类型：[`UserCoupon`](#usercoupon)\[\]


### entitlement-service-orders

#### GET `/mp/entitlement-service-orders`

My pending service confirmations　🔒

**入参**：无

**出参**（`data`）

类型：[`StoredValueService`](#storedvalueservice)\[\]


#### GET `/mp/entitlement-service-orders/{orderNo}`

My service confirmation　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`StoredValueService`](#storedvalueservice)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string` | 是 | Identifier of the original stored-value consumption service order. |
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `storeName` | `string` | 是 | Store display name attached to the service or record. |
| `serviceStaffName` | `string,null` | 是 | Service staff display name; null when no staff member is assigned. |
| `serviceAt` | `string,null` | 是 | Service completion timestamp; null before completion. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `confirmation` | `object`（见下） \| `null` | 是 | Immutable customer confirmation terms; null when confirmation is not available. |
| `payment` | `object`（见下） \| `null` | 是 | Stored-value payment snapshot; null before payment terms are available. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemNo` | `string` | 是 | Identifier of this service order line. |
| `title` | `string` | 是 | Human-readable service item title. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |


### favorite

#### GET `/mp/favorite/goods`

我的收藏 · 商品　🔒

**入参**：无

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Goods`](#goods)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### POST `/mp/favorite/goods/{goodsNo}`

收藏 / 取消收藏商品　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：`object`


#### GET `/mp/favorite/store`

我的收藏 · 店铺　🔒

**入参**：无

**出参**（`data`）

类型：[`Merchant`](#merchant)\[\]


#### POST `/mp/favorite/store/{merchantNo}`

收藏 / 取消收藏店铺　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `merchantNo` | path | `string` | 是 | 商家单号 |

**出参**（`data`）

类型：`object`


### fission

#### GET `/mp/fission`

邀请有礼　🔒

**入参**：无

**出参**（`data`）

类型：[`MyFission`](#myfission)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `fissionNo` | `string` | 是 | 活动号。端上只用来回传，不显示 |
| `name` | `string` | 是 | 活动名，运营配的 |
| `inviterCount` | `number` | 是 | 邀请人得几张 |
| `inviteeCount` | `number` | 是 | 被邀请人得几张 |
| `couponTitle` | `string` | 是 | 奖励券的名字。页面要说得出「得的是什么」，只说「得 1 张券」等于没说 |
| `faceMinor` | `number` | 是 | 券面值（分）；折扣券为 0 |
| `thresholdMinor` | `number` | 是 | 使用门槛（分）；0 = 无门槛 |
| `myInvited` | `number` | 是 | 我邀到的人数 |
| `myConverted` | `number` | 是 | 其中完成首单的人数。 **奖励是按首单发的**，所以这两个数要并列摆出来 —— 只给 myInvited 的话，用户会问「我邀了 3 个怎么只得 1 张」。 |


### goods

#### GET `/mp/goods`

商品列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |
| `merchantNo` | query | `string` | 否 | 商家单号 |
| `type` | query | [`CategoryType`](#categorytype) | 否 | 类型筛选，取值见对应枚举 |
| `categoryNo` | query | `string` | 否 | 类目单号 |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `communityNo` | query | `string` | 否 | 社区单号 |
| `regionCode` | query | `string` | 否 | — |
| `latE6` | query | `number` | 否 | — |
| `lngE6` | query | `number` | 否 | — |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Goods`](#goods)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### GET `/mp/goods/{goodsNo}`

商品详情（可带 communityNo 与 latE6/lngE6 判送达）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |
| `communityNo` | query | `string` | 否 | 社区单号 |
| `storeNo` | query | `string` | 否 | — |
| `latE6` | query | `number` | 否 | — |
| `lngE6` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`Goods`](#goods)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `saleScope` | [`SaleScope`](#salescope) \| `null` | 否 | 销售范围。**只有商品详情 `/mp/goods/{no}` 下发，列表恒空** —— 列表一屏几十行，每行再查一次范围就是 N+1，而买家是点进详情才问「送到我这儿吗」。 空（缺省）或 `!unlimited && !areaNames.length` → **整行不渲染**。 |
| `storeOnSale` | `boolean,null` | 否 | <b>本店</b>上不上架（多门店，B 端列表下发）。 ⚠️ **`null` / 缺省 = 未按店管理**（跟随主体级 `onSale`），**不是「未上架」**。 上下架早就按门店落行了，而主体的 `onSale` 是「任一门店在售就为真」的总闸 —— 只看它的话，A 店下架完那件货还写着「在售」，店长会以为没点上。 |
| `goodsNo` | `string` | 是 | 商品单号 |
| `title` | `string` | 是 | 商品标题 |
| `subtitle` | `string` | 是 | 副标题/卖点一句话 |
| `cover` | `string` | 是 | 封面图 URL。列表页用这一张 |
| `images` | `string`\[\] | 是 | 详情轮播图 URL 列表 |
| `detailImages` | `string`\[\] | 否 | 图文详情区的长图，按顺序全宽竖排。 **与 `images` 分开**：轮播是详情页顶部的方图、可左右滑；这些是正文下方的长图、 竖着一张接一张。合成一个数组之后端上只能靠宽高比猜哪几张该轮播 —— 猜错就是 一张 1:3 的长图被塞进方形轮播里。 |
| `params` | [`GoodsParam`](#goodsparam)\[\] | 否 | **商品参数**（产地 / 保质期 / 材质…）—— 规格库里 `usage_type=PROP` 的那批。 <p>与 `specGroups` 形状相近、语义相反：那个的每一项都会进笛卡尔积生成 SKU， 这个一项也不进。买家不用挑，只是看；筛选靠 `code` / `valueNo`。 |
| `type` | [`CategoryType`](#categorytype) | 是 | 商品形态，与所属类目的 type 一致。决定详情页用哪套字段 |
| `categoryNo` | `string` | 是 | 所属类目 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 所属商家 —— 商品与服务都要展示商家信息 |
| `store` | [`GoodsStoreBrief`](#goodsstorebrief) | 否 | **提供这件货的门店**（V367 之后的门店化口径，2026-09-30）。 <p>C 端展示的单位是门店不是主体：一个主体名下可以有好几家店， 落款印 `merchant.name` 的话，线上那家四店主体在商品流里全都显示 「虹选科技有限公司」。**有它就显示它，没有才退回主体名。** <p>取的是「会履约的那家」（后端与下单落店同序），所以显示与履约不会各说各话。 <p>空的三种情况：按主体号查目录（没有社区上下文）、池行没有门店号、老后端。 三种都退回主体名，与门店化之前逐字相同。 |
| `rating` | `number` | 否 | 本商品的评分与评价数（区别于商家整体评分） |
| `ratingCount` | `number` | 否 | 本商品的评价条数 |
| `price` | `number` | 是 | 展示价（最小货币单位），取各 SKU 最低价 |
| `originPrice` | `number` | 否 | 划线价（最小货币单位） |
| `fulfillments` | [`FulfillmentType`](#fulfillmenttype)\[\] | 是 | 支持的履约方式。**数组**：同一商品可以既自提又快递，下单时由用户选 |
| `specGroups` | [`SpecGroup`](#specgroup)\[\] | 是 | 规格维度定义；单规格商品也有一组 |
| `skus` | [`Sku`](#sku)\[\] | 是 | SKU 列表。单规格商品也有且仅有一条 |
| `sales` | `number` | 是 | 累计销量，展示用 |
| `cutoffAt` | `number` | 否 | FRESH：预售截单时间戳 |
| `arrivalDesc` | `string` | 否 | FRESH：预计到货描述 |
| `weighed` | `boolean` | 否 | FRESH：是否按实称多退少补 |
| `origin` | `string` | 否 | FRESH：产地 |
| `durationMin` | `number` | 否 | SERVICE：服务时长（分钟） |
| `durationByDefinition` | `boolean,null` | 否 | SERVICE：时长归服务定义管（只在 B 端详情下发）。已发布过服务定义的服务，时长由定义发布写、 商家保存不写，编辑页显示为只读。空 = 商家可改（TDD-美业域迁移新库 §2.8 P8）。 |
| `storeName` | `string` | 否 | SERVICE：可核销门店 |
| `slots` | [`AppointmentDaySlots`](#appointmentdayslots)\[\] | 否 | SERVICE + APPOINTMENT：可预约时段。**后端未下发** |
| `card` | [`CardSpec`](#cardspec) | 否 | CARD。**后端未下发** |
| `virtual` | [`VirtualSpec`](#virtualspec) | 否 | VIRTUAL。**后端未下发** |
| `promotions` | [`Promotion`](#promotion)\[\] | 否 | 促销（一期只有买 N 送 M）。**2026-09-21 起商品详情下发**（优惠券全链路梳理 批 3）， 与下单算赠品同一个来源；列表页仍不下发。 |
| `activityTags` | [`ActivityTag`](#activitytag)\[\] | 否 | 这家店此刻满足条件就自动减的活动（批 3）。**只在商品详情下发**。 结构化给，端上自己拼「满 ¥50 减 ¥8」—— 三种语言都要用，不让后端拼中文。 |
| `services` | `string`\[\] | 否 | 服务承诺（详情页那一条短语，如「极速退款」「门店自提免运」）。**只在买家详情有值**。 下发的是**码**不是文案 —— 三语 App，下发中文等于把翻译从端上剥夺掉。 取值见 `GOODS_SERVICE`；端上遇到不认识的码直接跳过，不显示原始码。 由后端判定：「极速退款」成不成立取决于售后规则里的金额上限与总开关（运营可调）， 端上拿常量比金额就是那份 ¥50 常量的翻版。 |
| `reviewSummary` | [`ReviewSummary`](#reviewsummary) \| `null` | 否 | 评分概览（§3.3）：平均分、星级分布、有图条数、三个维度各自的平均分。 **只在买家详情有值**；随详情一起下发，省掉首屏那一行「4.6 分」的第二次请求。 |
| `groupBuy` | `object`（见下） | 否 | 商家为本商品开放的拼团档：够 minCount 人享 price。不配则本商品不能发起团 |
| `limitPerUser` | `number` | 是 | 每人限购，0 = 不限 |
| `restrictedRegions` | `string`\[\] | 否 | 限购地区（#3）：这件货**不卖到**的省级 regionCode 列表（如 `["65","54"]`）。 排除语义:默认全国可售、列表内不可售。两端都下发——B 端编辑页据此回显反选器, C 端详情据省级码解析出省名、显示「不发货地区」。空 = 全国可售。 |
| `freightTemplateNo` | `string,null` | 否 | 商品指定的运费模板（ADR-031，只在 B 端详情下发）。空 = 跟随门店 |
| `onSale` | `boolean` | 是 | 是否在售。下架后详情页仍可访问（历史订单要点得进去），但不可下单 |
| `detail` | `string` | 否 | 图文详情正文（纯文本）。空 = 商家没写 —— 端上整段不渲染， 别拿一个空白区块占着详情页。 |
| `status` | [`GoodsStatus`](#goodsstatus) | 否 | 状态 |
| `auditReason` | `string` | 否 | 最近一次驳回 / 平台强制下架的原因（**只在商家侧与运营端下发，C 端恒空**）。 **没有它，商家面对 `REJECTED` 只能猜要改什么** —— 审计日志只有运营看得到。 平台强制下架时后端会带「平台强制下架」前缀，商家据此知道是自己被驳 还是被平台下的。过审时清空。 ⚠️ 后端 `GoodsVO` 一直在发它，`MerchantGoodsService` 的注释甚至写着 「它会出现在商家 B 端（`auditReason`）」—— 而端上从没声明这个字段。 那句注释描述的是一件**从未发生过**的事。 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 否 | 三语标题原文，**只有商家侧 `/biz/goods/{no}` 下发**。 编辑页按语言逐格填，而保存是整份覆盖 —— 拿不到原文就只能回填当前那一格， 于是用中文改一次，英文与阿语就被清空了。**这个故障不报错**： C 端缺译文时回落中文，看起来一切正常。 |
| `subtitleI18n` | [`Record_string_string`](#record_string_string) | 否 | 三语副标题原文，同 `titleI18n` |
| `stdNo` | `string` | 否 | 引用的平台标准品；空 = 自建品。**只有商家侧与运营端下发，C 端恒空。** <p>必须下发：编辑页保存是整份覆盖，拿不到它就等于 **打开编辑页再保存一次就自动脱离了标准品** —— 商品从此不再被收敛， 而界面上没有任何变化。与 `titleI18n` / `priceByMarket` 是同一个形状的故障。 |
| `hasDraft` | `boolean` | 否 | 有未发布的修改（双版本草稿，V279）。**只有商家侧 `/biz/goods` 下发**， C 端与运营端恒空 —— 它是商家的编辑态提示，买家与审核队列都不消费它。 <p>判据是**草稿行存在与否**，不比内容：保存的内容与线上相同时后端直接删行， 所以 true 一定意味着「发布会改变线上」。列表页据此挂「有未发布修改」徽标。 |
| `saleMode` | [`SaleMode`](#salemode) | 否 | 销售方式（V340）。两端都下发；老后端不发时按 NORMAL 理解 |
| `directBuyable` | `boolean` | 否 | **只在 C 端详情下发**：此刻能不能走普通下单（加购 / 立即购买 / 单买）。 后端算、端上不推 —— 特价、买赠、平台活动端上并不知道，自己拼就是第二个判定入口。 列表里恒空。 |
| `favorited` | `boolean` | 否 | **只在 C 端详情与「我的收藏」下发**：当前买家收藏了没有。未登录 = false，其余出口为空。 （TDD-C端商品收藏与送达判断） |
| `deliverable` | `boolean,null` | 否 | **只在 C 端详情下发**：卖不卖到请求里带的那个社区（收货地址推出来的）。 判据与首页商品池同一份。`null` / 缺省 = 没判（没传社区号）—— 端上**只在明确为 false 时**拦。 |
| `activityLive` | `boolean` | 否 | **只在 B 端列表下发**：仅活动的货此刻有没有点名它的活动在跑（含拼团）。 false 时列表写「未在活动中」—— 状态在售、顾客却找不到也买不了。正常售卖的货恒空。 |

`groupBuy` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minCount` | `number` | 是 | — |
| `price` | `number` | 是 | — |


#### GET `/mp/goods/{goodsNo}/batch`

商品的社区集单信息（截单、提货、已订份数）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`GoodsBatch`](#goodsbatch)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 集单活动号 |
| `activityName` | `string` | 是 | 活动名，如「每日鲜果」 |
| `batchPriceMinor` | `number` | 是 | 集单价（分）。与商品详情里的现价一致 —— 现价已经按它算过了 |
| `cutoffAt` | `number` | 是 | 若此刻下单会落进的那一期的截单时刻（毫秒） |
| `pickupDate` | `string` | 是 | 提货日 YYYY-MM-DD |
| `pickupFrom` | `string,null` | 否 | 提货日几点起 HH:mm |
| `orderedQty` | `number` | 是 | 这一期已订份数（已付款且未退） |


#### GET `/mp/goods/{goodsNo}/group`

商品的拼团信息（开团价、正在拼的团）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`GoodsGroup`](#goodsgroup)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `activityNo` | `string` | 是 | 在跑的拼团活动 |
| `groupPrice` | `number` | 是 | 成团价（最小货币单位），「开团 ¥8」 |
| `minCount` | `number` | 是 | 几人成团 |
| `groupHours` | `number` | 是 | 开团后多少小时内成团 |
| `openGroups` | [`GroupBuy`](#groupbuy)\[\] | 是 | 正在拼的团，差人最少的在前，最多 3 个 |


#### GET `/mp/goods/{goodsNo}/question`

商品问答　🔒

**入参**：无

**出参**（`data`）

类型：[`Question`](#question)\[\]


#### GET `/mp/goods/promoted`

推荐商品（运营位）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `communityNo` | query | `string` | 否 | 社区单号 |
| `regionCode` | query | `string` | 否 | — |
| `latE6` | query | `number` | 否 | — |
| `lngE6` | query | `number` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`Goods`](#goods)\[\]


### group-buy

#### GET `/mp/group-buy`

商家团列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `pickupNo` | query | `string` | 否 | 自提点单号 |

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)\[\]


#### POST `/mp/group-buy`

发起商家团　🔒

**入参**

请求体：[`CreateGroupBuyReq`](#creategroupbuyreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 要开团的商品，必须是已上架商品 |
| `pickupNo` | `string` | 是 | 成团的自提点 |
| `neighbor` | `object`（见下） | 否 | 邻里自提：送到我家（ADR-005）。只能是发起人自己家，不能指定别人家 |

`neighbor` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `toMyHome` | `boolean` | 是 | — |
| `address` | `string` | 是 | — |
| `timeSlot` | `string` | 是 | — |

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `groupNo` | `string` | 是 | 团单号 |
| `status` | [`GroupBuyStatus`](#groupbuystatus) | 是 | 团的状态 |
| `goodsNo` | `string` | 是 | 开团的商品 |
| `title` | `string` | 是 | 商品标题快照 |
| `cover` | `string` | 是 | 商品封面快照 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 供货商家 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | ★ 成团范围：**成团单位是自提点**，拼的是一车送到一个点的成本 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `basePrice` | `number` | 是 | 不成团时的价格（降级发货用此价） |
| `groupPrice` | `number` | 是 | 成团价 |
| `minCount` | `number` | 是 | 成团所需人数 |
| `joinedCount` | `number` | 是 | 已参团人数 |
| `reached` | `boolean` | 是 | 已成团 |
| `need` | `number` | 是 | 还差几人 |
| `expireAt` | `number` | 是 | 截止时间：发起后 validHours 与商品截单时间取更早 |
| `members` | `object`（见下）\[\] | 是 | 已参团的邻居，展示用。 **没有件数**：参团是一人一份 —— 成团判断、「还差 N 人」的文案、`joinedCount` 全部按人算，库里也没存过件数。这里原先有个 `qty`，页面照着渲染 `×{qty}`， 而它从来没有值。 |
| `joined` | `boolean` | 是 | 当前用户是否已参团 |
| `neighborPickup` | [`PickupPoint`](#pickuppoint) | 否 | 邻里自提点（C-GB-06）：发起人勾选「送到我家」时有值。 参团者在这里取货，发起人负责签收与逐单核销 —— **零报酬**（ADR-005 §3）。 |
| `isOwner` | `boolean` | 否 | 我是不是这个团的发起人 —— 决定是否显示轻核销入口 |
| `activityNo` | `string,null` | 否 | 开团时依据的拼团活动。存量团为空 |
| `activityName` | `string,null` | 否 | 活动名（团详情「活动」那一行）。存量团为空 |
| `myOrderNo` | `string,null` | 否 | 当前买家在这个团里的那一单（子单号）。没参团 / 未登录为空。 团页「查看订单」、我的拼团靠它（TDD-C端拼团买家流程） |

`members[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### GET `/mp/group-buy/{groupNo}`

商家团详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `groupNo` | path | `string` | 是 | 团单号 |

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `groupNo` | `string` | 是 | 团单号 |
| `status` | [`GroupBuyStatus`](#groupbuystatus) | 是 | 团的状态 |
| `goodsNo` | `string` | 是 | 开团的商品 |
| `title` | `string` | 是 | 商品标题快照 |
| `cover` | `string` | 是 | 商品封面快照 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 供货商家 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | ★ 成团范围：**成团单位是自提点**，拼的是一车送到一个点的成本 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `basePrice` | `number` | 是 | 不成团时的价格（降级发货用此价） |
| `groupPrice` | `number` | 是 | 成团价 |
| `minCount` | `number` | 是 | 成团所需人数 |
| `joinedCount` | `number` | 是 | 已参团人数 |
| `reached` | `boolean` | 是 | 已成团 |
| `need` | `number` | 是 | 还差几人 |
| `expireAt` | `number` | 是 | 截止时间：发起后 validHours 与商品截单时间取更早 |
| `members` | `object`（见下）\[\] | 是 | 已参团的邻居，展示用。 **没有件数**：参团是一人一份 —— 成团判断、「还差 N 人」的文案、`joinedCount` 全部按人算，库里也没存过件数。这里原先有个 `qty`，页面照着渲染 `×{qty}`， 而它从来没有值。 |
| `joined` | `boolean` | 是 | 当前用户是否已参团 |
| `neighborPickup` | [`PickupPoint`](#pickuppoint) | 否 | 邻里自提点（C-GB-06）：发起人勾选「送到我家」时有值。 参团者在这里取货，发起人负责签收与逐单核销 —— **零报酬**（ADR-005 §3）。 |
| `isOwner` | `boolean` | 否 | 我是不是这个团的发起人 —— 决定是否显示轻核销入口 |
| `activityNo` | `string,null` | 否 | 开团时依据的拼团活动。存量团为空 |
| `activityName` | `string,null` | 否 | 活动名（团详情「活动」那一行）。存量团为空 |
| `myOrderNo` | `string,null` | 否 | 当前买家在这个团里的那一单（子单号）。没参团 / 未登录为空。 团页「查看订单」、我的拼团靠它（TDD-C端拼团买家流程） |

`members[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### GET `/mp/group-buy/{groupNo}/orders`

本团待取订单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `groupNo` | path | `string` | 是 | 团单号 |

**出参**（`data`）

类型：[`Order`](#order)\[\]


#### POST `/mp/group-buy/{groupNo}/receive`

批次签收　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `groupNo` | path | `string` | 是 | 团单号 |

**出参**（`data`）

类型：[`Order`](#order)\[\]


#### POST `/mp/group-buy/{groupNo}/verify`

发起人核销　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `groupNo` | path | `string` | 是 | 团单号 |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### GET `/mp/group-buy/hosted`

我发起的团　🔒

**入参**：无

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)\[\]


#### GET `/mp/group-buy/mine`

我的拼团（参加过的团）　🔒

**入参**：无

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)\[\]


### group-request

#### GET `/mp/group-request`

求团列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `pickupNo` | query | `string` | 否 | 自提点单号 |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)\[\]


#### POST `/mp/group-request`

发起求团　🔒

**入参**

请求体：[`CreateRequestReq`](#createrequestreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 需求所属的自提点/小区 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。发起时**商品还不存在** |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途，供商家判断能不能接 |
| `expectQty` | `number` | 是 | 期望数量 |
| `budgetMinor` | `number` | 否 | 心理价位（最小货币单位），可不填。填了商家报价更有的放矢 |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### GET `/mp/group-request/{requestNo}`

求团详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `requestNo` | path | `string` | 是 | 求团需求单号 |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### POST `/mp/group-request/{requestNo}/choose`

发起人选定报价（锁价）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `requestNo` | path | `string` | 是 | 求团需求单号 |

请求体：[`ChooseQuoteReq`](#choosequotereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 是 | 选定的报价。**选定即锁价**，此后下单一律用快照价（ADR-003） |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### POST `/mp/group-request/{requestNo}/confirm`

二次确认下单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `requestNo` | path | `string` | 是 | 求团需求单号 |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


#### POST `/mp/group-request/{requestNo}/interest`

+1 / 取消（意向，非订单）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `requestNo` | path | `string` | 是 | 求团需求单号 |

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |


### invoice

#### POST `/mp/invoice/apply`

申请开票　🔒

**入参**：无

**出参**（`data`）

类型：[`InvoiceRequest`](#invoicerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 开票申请号 |
| `orderNo` | `string` | 是 | 按**主单**申请，不按子单 —— 消费者眼里那是一次购买，票也该是一张 |
| `titleType` | [`InvoiceTitleType`](#invoicetitletype) | 是 | `PERSONAL` 个人 / `COMPANY` 单位。单位抬头必须有税号 |
| `title` | `string` | 是 | 发票抬头 |
| `taxNo` | `string` | 否 | 单位抬头必填 |
| `email` | `string` | 是 | 电子票只能发到这里，填错就是开了也收不到 |
| `amountMinor` | `number` | 是 | 开票金额快照。**不实时读订单** —— 退款会改订单金额，已开的票不会跟着变 |
| `status` | [`InvoiceRequestStatus`](#invoicerequeststatus) | 是 | 状态 |
| `invoiceNo` | `string` | 否 | 发票号。开出来之后才有 |
| `issuedAt` | `number` | 否 | 开票时刻。空 = 还没开 |
| `rejectReason` | `string` | 否 | 驳回原因。不写原因的驳回等于让消费者再猜一遍 |
| `createdAt` | `number` | 否 | 申请时刻 |


#### GET `/mp/invoice/mine`

我的开票申请　🔒

**入参**：无

**出参**（`data`）

类型：[`InvoiceRequest`](#invoicerequest)\[\]


#### GET `/mp/invoice/order/{orderNo}`

某单的开票状态　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`InvoiceRequest`](#invoicerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 开票申请号 |
| `orderNo` | `string` | 是 | 按**主单**申请，不按子单 —— 消费者眼里那是一次购买，票也该是一张 |
| `titleType` | [`InvoiceTitleType`](#invoicetitletype) | 是 | `PERSONAL` 个人 / `COMPANY` 单位。单位抬头必须有税号 |
| `title` | `string` | 是 | 发票抬头 |
| `taxNo` | `string` | 否 | 单位抬头必填 |
| `email` | `string` | 是 | 电子票只能发到这里，填错就是开了也收不到 |
| `amountMinor` | `number` | 是 | 开票金额快照。**不实时读订单** —— 退款会改订单金额，已开的票不会跟着变 |
| `status` | [`InvoiceRequestStatus`](#invoicerequeststatus) | 是 | 状态 |
| `invoiceNo` | `string` | 否 | 发票号。开出来之后才有 |
| `issuedAt` | `number` | 否 | 开票时刻。空 = 还没开 |
| `rejectReason` | `string` | 否 | 驳回原因。不写原因的驳回等于让消费者再猜一遍 |
| `createdAt` | `number` | 否 | 申请时刻 |


### invoice-carrier

#### GET `/mp/invoice-carrier`

我的常用发票载具　🔒

**入参**：无

**出参**（`data`）

类型：[`InvoiceCarrier`](#invoicecarrier)\[\]


#### POST `/mp/invoice-carrier`

保存常用发票载具　🔒

**入参**

请求体：[`SaveInvoiceCarrierReq`](#saveinvoicecarrierreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 是 | 载具类别：3J0002 手机条码 / CQ0001 自然人凭证 |
| `carrierId` | `string` | 是 | 载具号码：手机条码 `/` 加 7 码，自然人凭证 2 个英文字母加 14 位数字 |
| `label` | `string` | 否 | 备注名；不传为空 |
| `makeDefault` | `boolean` | 否 | 设为默认载具；不传 = 否 |

**出参**（`data`）

类型：[`InvoiceCarrier`](#invoicecarrier)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrierNo` | `string` | 是 | 载具记录号（删除、设默认用它） |
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 是 | 载具类别：3J0002 手机条码 / CQ0001 自然人凭证 |
| `carrierId` | `string` | 是 | 手机条码 `/ABC+123`，自然人凭证 `AB12345678901234` |
| `label` | `string,null` | 否 | 买家给的备注名，如「我的手机」；没给为空 |
| `isDefault` | `boolean` | 是 | 是否默认载具（结账时预先选中） |


#### POST `/mp/invoice-carrier/{carrierNo}/delete`

删除常用发票载具　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `carrierNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：`any`


### location

#### GET `/mp/location/resolve`

一个坐标解析出「我在哪」与归属链　🔒

**入参**：无

**出参**（`data`）

类型：[`LocationContext`](#locationcontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `innermostNo` | `string,null` | 是 | 最内层聚落。**null 不是异常** —— 新城区一个围栏都没落进、或坐标是模糊的 |
| `innermostName` | `string,null` | 是 | 顶栏直接显示它，省端上再查一次 |
| `chainNos` | `string`\[\] | 是 | 归属链，由内到外（含 innermost）。商品池按「链上任一命中」取并集 |
| `coarse` | `boolean` | 是 | 原样回传：坐标是不是模糊定位给的。端上据此决定要不要显示距离 |
| `regionCode` | `string,null` | 是 | 所在**区县**码（6 位）。模糊定位这一级唯一站得住的结论 —— 5 公里误差落不准小区， 但落得准区。拿它当商品池的筛选条件，「位置不明」才不会等于「看全平台的货」。 **null 才是空态那一格**：连模糊定位都拒了，这时要位置，而不是列一屏买不到的东西。 |
| `regionName` | `string,null` | 是 | 「西湖区」。顶栏要说明白「当前按 XX 区在看」，只给一串码等于没说 |
| `nearestNo` | `string,null` | 是 | **没落进任何围栏时**，最近的那个已开通聚落（M6）。端上拿它当默认归属。 <p>冷启动期全市只有一两个聚落，「不在围栏里」是**常态**而不是异常， 而那时按区筛几乎总是空的 —— 首页就空着。 <p>`null` 有两种：超出上限（够不着，给了也是让人看一屏送不到的货）， 或者已经落进围栏（那时 `innermostNo` 就是答案，两个主语迟早会被选错）。 |
| `nearestName` | `string,null` | 是 | 顶栏直接显示 |
| `nearestDistanceM` | `number` | 是 | 到最近那个聚落的米数。**超上限时仍然给** —— 端上才说得出「最近的也有 80 公里」。 **算不出时是 -1**，不是 0（0 会被显示成「0 米」，那是一句假话）。 |
| `place` | [`ResolvedPlace`](#resolvedplace) \| `null` | 是 | **端上唯一要读的那个「我在哪」**。 <p>四个页面此前各拼一份地名（首页拼归属+距离+粗定位、我的页读 label、 收货地址页读归属名、选择地点页读本次 resolve）—— 四处迟早给出四个答案， 而它们不同时界面上没有任何提示。 <p>取不到时为 null，端上退回  {@link  LocationContext.regionName } ，**不编地名**。 |


### master-data

#### GET `/common/master-data`

平台主数据（行业/主体/通道）　🔒

**入参**：无

**出参**（`data`）

类型：[`MasterData`](#masterdata)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industries` | [`MasterDataIndustry`](#masterdataindustry)\[\] | 是 | 可选行业。**决定能不能以小微主体进件**，也是 points_forced 默认值的来源 |
| `intentIndustries` | [`MasterDataIntentIndustry`](#masterdataintentindustry)\[\] | 是 | 行业的**意向口径**：`industries` 之外还带上这一期尚未开放的那几档。 两个列表量的不是同一件事。`industries` 回答「平台能不能接这类商家」—— 它挂着小微白名单与执照经营范围，进件与审核照它走。这一份回答 「商家能不能表达想做这一类」。**入驻意向那一屏要用这一份**： 一期只开了零售与生活服务两档，按前一把尺渲染的话，想开餐饮的人 只能选「线下零售」，而意向表的价值恰恰在于收集平台还接不了的那些。 |
| `subjects` | [`MasterDataSubject`](#masterdatasubject)\[\] | 是 | 可选主体类型（法律形态）。决定资质要求与结算账户形态 |
| `channels` | [`MasterDataChannel`](#masterdatachannel)\[\] | 是 | 可用支付通道与其能力位 |
| `serviceScopes` | [`ServiceScope`](#servicescope)\[\] | 是 | **这一期开放的经营范围档位**（`SERVICE_SCOPE` 的启用子集，运营在后台配）。 端上要照它渲染选项，**不要把三档写死**。写死的后果不是「多了个选项」： 一期自营模式关掉了 `PLATFORM`，而 B 端照样把「全平台发货」摆在那里， 商家点下去得到的是「当前不支持这个经营范围」—— 一个必被拒的选项， 而他无从知道自己该选什么。2026-08-11 的端到端实测撞到过。 拿到 EDI 切平台模式时运营在后台放开，端上不发版就跟着变 —— 这正是它下发而不是写死的理由。 |


### member-code

#### POST `/mp/member-code`

签发本人统一会员码　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberCodeView`](#membercodeview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberCode` | `string` | 是 | 短期会员身份凭证，仅用于识别本人，不代表消费授权。 |
| `expiresAt` | `string` | 是 | 凭证失效时间，ISO 8601 UTC。 |


### member-reach

#### POST `/mp/member-reach/{reachNo}/opened`

点推送进店　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `reachNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`ReachOpened`](#reachopened)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `counted` | `boolean` | 是 | 这一下有没有计入 |


### merchant

#### GET `/mp/merchant`

商家列表/搜索　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `communityNo` | query | `string` | 否 | 社区单号 |

**出参**（`data`）

类型：[`Merchant`](#merchant)\[\]


#### GET `/mp/merchant/{merchantNo}`

商家详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `merchantNo` | path | `string` | 是 | 商家单号 |

**出参**（`data`）

类型：[`Merchant`](#merchant)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 收藏列表的实际门店号，主体编号仍为 merchantNo。 |
| `merchantNo` | `string` | 是 | 商家单号。贯穿商品/订单/评价/结算，是多商家模型的主线（ADR-001） |
| `selfOperated` | `boolean` | 否 | 这单是不是**平台自营**（销售主体是平台）。 **必须显示出来 —— 电商法 §37 要求平台以显著方式区分标记自营业务， 不得误导消费者。这是法定义务，不是产品选择。** 而它同时是资金模式合法性的一部分：归集路径下平台是销售主体， 页面上却让消费者以为在跟商家交易，四流就不一致了（ADR-017 §3.4）。 ⚠️ 自营时**商家信息照常展示**（供货商、产地、门店、评分）—— 要禁的是把销售方指给商家的**表述**，不是商家信息本身。 见 `packages/shared/tests/seller-statement.test.ts` 的禁用词表。 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo URL |
| `rating` | `number` | 是 | 综合评分，0–5，保留一位小数。**0 分要配合 `ratingCount` 一起看** |
| `ratingCount` | `number` | 是 | 参与评分的评价条数 |
| `verified` | `boolean` | 是 | 是否通过资质认证 |
| `breachCount` | `number` | 是 | 选定报价后不履约的次数。>0 会在报价卡上公示 —— 事后信用替代事前审核 |
| `type` | [`MerchantType`](#merchanttype) | 是 | 商家类型：平台自营 / 企业 / 个体 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围 —— 邻里购物的核心约束：**商家是有服务半径的**。 隔壁区的生鲜店对我没有意义，它送不到我的自提点。见 SERVICE_SCOPE。 |
| `serviceCommunityNos` | `string`\[\] | 是 | 覆盖哪些社区。**仅 scope=COMMUNITY 时有意义**，其余情况忽略 |
| `serviceCityCode` | `string` | 否 | 覆盖哪个城市。**仅 scope=CITY 时有意义** |
| `distance` | `number` | 否 | 距当前社区的距离（米）。由服务端按用户当前社区算好下发，端上不自己算 |
| `salesCount` | `number` | 是 | 累计订单量（评分权重之一） |
| `goodsCount` | `number` | 是 | 在售商品数 |
| `favoriteCount` | `number` | 否 | 多少人收藏了这家店。**0 时端上不显示** —— 收藏功能上线至今线上 0 行，显示「0 人收藏」等于自曝冷启动 （与不显示成交数同一个取向，TDD-C 端裂变与商家招募 §8.2 批 2）。 |
| `address` | `string` | 否 | 店铺地址。纯线上商家可能没有 |
| `openHours` | `string` | 否 | 营业时间文案 |
| `joinedAt` | `number` | 是 | 入驻时间 |
| `tags` | `string`\[\] | 是 | 店铺标签，如「生鲜」「次日达」。展示用，不参与筛选 |
| `scores` | `object`（见下） | 是 | 分维度评分：商品/服务/时效 |

`scores` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goods` | `number` | 是 | — |
| `service` | `number` | 是 | — |
| `speed` | `number` | 是 | — |


#### GET `/mp/merchant/{merchantNo}/acode`

商家小程序码　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreAcode`](#storeacode)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 码所属的商家。一店一码、生成一次落库复用，所以它就是这张码的身份 |
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 `data:` 前缀）。**通道未开启时为 null** —— 端上画一张不带码的海报 |


#### POST `/mp/merchant/apply`

商家入驻申请　🔒

**入参**

请求体：[`MerchantApplyReq`](#merchantapplyreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 拟用店铺名 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 否 | 主体类型。个人 → 个体户 → 企业，门槛前低后高。 **选填**（2026-09-28）：C 端报名这一屏不再问它。它受行业白名单管控， 端上选错要到进件那一步才炸，而报名的人多半分不清「个人经营者」与「个体工商户」。 后端收到空时 `requireSubjectAllowedByIndustry` 直接放行（canonical == null 即 return）， 主体由运营在审核核营业执照时定。B 端代填仍然传 —— 那一侧填表的是运营自己。 |
| `contactName` | `string` | 否 | 联系人姓名。审核要打电话找人。 **选填**（2026-09-28）：C 端只问手机号 —— 拨过去自然知道是谁， 多一格输入换不来一条审核用得上的信息。后端不校验。 |
| `contactPhone` | `string` | 是 | 联系手机号 |
| `referrerPhone` | `string` | 否 | 推荐人手机号。**选填，端上一句奖励文案都不写** —— 小程序里出现「邀请商家入驻得 X 元」是拉人头 + 奖励，会被判平台型经营而整包驳。 奖励规则只在官网与企微里出现，发奖由运营按这个号人工处理 （TDD-C 端裂变与商家招募 §8.3）。 |
| `category` | `string` | 是 | 主营类目 |
| `desc` | `string` | 否 | 店铺简介。**选填**（2026-09-28）：C 端报名不问，通过后在商家版 App 里补 |
| `asPickupPoint` | `boolean` | 否 | 承接自提点：小店既是供给方也是取货点（ADR-005 type=STORE） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质。**可选**：老版本端上还在只传 `licenses`， 后端对未传该字段的请求跳过执照校验（见 `OpsServiceImpl.requireLicenseIfNeeded`）—— 校验必须晚于能满足它的 UI 上线，否则拦的不是坏商家，是所有人。 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009）。申请时可空，<b>审核通过时必须确定</b> —— 否则商家上着架却对谁都不可见，且没有任何报错。 |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区。scope=COMMUNITY 时审核通过必须非空 |
| `licenses` | `string`\[\] | 否 | 资质图片（营业执照/身份证）。**选填** —— 一期 EDI 不强制。 与下面的结算账户一样，属于**分账主体开户**而不是入驻申请本身（ADR-002）： `usr_merchant_payment` 是独立一张表、有自己的 `apply_status`，就是这个道理。 申请时能传就传，通过后在 B 端补也行 —— 逼一个还没通过审核的人先传营业执照， 只会把人挡在门外。 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户类型。真实账号由后端持有，C 端与 B 端都不回显（ADR-002 §5）。**选填**，同上 |
| `industry` | `string` | 否 | 行业（`sys_industry.industry`）。 **它决定这家店能不能以小微主体进件** —— 微信的小微白名单是按行业给的， 也是 `points_forced` 默认值的来源。 后端一直在收、库里一直有这一列，但契约没登记、端也没传， 于是 `mch_entity.industry` 恒空：进件时才发现主体类型选错了， 而那时商家已经开完店、上完架。 |
| `industryNote` | `string` | 否 | 商家**自己写的**行业（V360）。只在 `industry === "OTHER"` 时有意义 —— 选了具体行业时后端会置空，留着就是两个对不上的答案。 `sys_industry` 只有七个大类，而意向表要收的正是归不进大类的那些。 |

**出参**（`data`）

类型：[`MerchantApplyStatus`](#merchantapplystatus)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `applyNo` | `string` | 是 | 申请单号 |
| `name` | `string` | 是 | 申请时填的店铺名。**存快照** —— 后来改名不该让历史申请跟着变 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型。决定分账主体形态与所需资质（ADR-002 §4） |
| `status` | [`MerchantApplyReviewStatus`](#merchantapplyreviewstatus) | 是 | 审核状态。迁移见本类型的注释，APPROVED 为终态 |
| `rejectReason` | `string` | 否 | 驳回理由。**驳回必须写** —— 不写就等于让人猜着改 |
| `merchantNo` | `string` | 否 | 通过后生成的商家单号。未通过时为空 —— 商家在通过之前根本不存在 |
| `createdAt` | `number` | 是 | 提交时间 |
| `auditedAt` | `number` | 否 | 审核完成时间。PENDING/REVIEWING 期间为空 |
| `contactName` | `string` | 是 | 联系人姓名 |
| `contactPhone` | `string` | 是 | 联系手机号。这是申请人自己填的联系号码，**不是登录号**，不脱敏 |
| `referrerPhone` | `string` | 否 | 推荐人手机号（V353）。后端 `MerchantApplyVO` 在发，契约此前没接。 **端上不展示**：C 端报名这一屏已经不问它了（规则只在官网与企微里出现）， 声明它是为了驳回后回填不把这一格丢掉 —— 发奖靠这个号，丢了就找不到推荐人。 |
| `category` | `string` | 是 | 主营类目。C 端报名以「经营范围」的说法出现 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009） |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区 |
| `licenses` | `string`\[\] | 否 | 已传的资质图（只有图片 URL，看不出是哪种证、什么时候过期） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质（V79）：**哪张证、证件号、有效期**。 ⚠️ 这一段的标题写着「用于驳回后回填」，而此前只回填了  {@link  licenses }  ——只有图片。**证件类型、编号、有效期三项全丢**，商家重提时得逐格再填一遍， 而这正是本段注释想避免的那件事：「把补交变成重来」。 后端 `MerchantApplyVO` 一直在发它（审核台就靠它看类型与有效期）， 端上这里没声明。 |
| `industry` | `string` | 否 | 申请时选的行业。驳回回填要用它 —— 换个行业可能连主体类型都得跟着换 |
| `industryNote` | `string` | 否 | 商家自己写的行业（V360）。只在 `industry === "OTHER"` 时非空。 驳回回填与「我的意向」那一屏都要用它 —— 不带回来这一格就丢了。 |
| `asPickupPoint` | `boolean` | 否 | 是否愿意承接自提点（ADR-005）。 **只是意愿，不代表点已建立** —— 建点要谈服务费口径，一期由运营在通过后另行处理。 所以商家勾了这一项、通过后却还没看到履约台，是正常的中间状态而不是故障。 |
| `onBehalf` | `boolean` | 否 | <b>这张单是运营代填的</b>（三期）。 <p>商户首次登录时必须看到这件事 —— 否则他会发现自己名下凭空有一家店， 而资料是谁在什么时候录的无从得知。 <p>给的是布尔而不是代填人账号：他要知道的是「这不是我自己填的」， 运营的员工标识不该发给外部商户。要查是谁填的走审计日志。 |
| `agreedAt` | `number` | 否 | 本人同意《商家服务协议》的时刻（毫秒）；<b>0 / 空 = 尚未同意</b>。 <p>⚠️ 空<b>不等于</b>「他拒绝了」，也不等于「这是代填单」—— 存量单子同样是空的（协议勾选此前从没落过库，`agreed` 传到 `LoginCommand` 就断了）。要分开看  {@link  onBehalf } 。 |


#### GET `/mp/merchant/apply`

我的入驻申请状态　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantApplyStatus`](#merchantapplystatus)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `applyNo` | `string` | 是 | 申请单号 |
| `name` | `string` | 是 | 申请时填的店铺名。**存快照** —— 后来改名不该让历史申请跟着变 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型。决定分账主体形态与所需资质（ADR-002 §4） |
| `status` | [`MerchantApplyReviewStatus`](#merchantapplyreviewstatus) | 是 | 审核状态。迁移见本类型的注释，APPROVED 为终态 |
| `rejectReason` | `string` | 否 | 驳回理由。**驳回必须写** —— 不写就等于让人猜着改 |
| `merchantNo` | `string` | 否 | 通过后生成的商家单号。未通过时为空 —— 商家在通过之前根本不存在 |
| `createdAt` | `number` | 是 | 提交时间 |
| `auditedAt` | `number` | 否 | 审核完成时间。PENDING/REVIEWING 期间为空 |
| `contactName` | `string` | 是 | 联系人姓名 |
| `contactPhone` | `string` | 是 | 联系手机号。这是申请人自己填的联系号码，**不是登录号**，不脱敏 |
| `referrerPhone` | `string` | 否 | 推荐人手机号（V353）。后端 `MerchantApplyVO` 在发，契约此前没接。 **端上不展示**：C 端报名这一屏已经不问它了（规则只在官网与企微里出现）， 声明它是为了驳回后回填不把这一格丢掉 —— 发奖靠这个号，丢了就找不到推荐人。 |
| `category` | `string` | 是 | 主营类目。C 端报名以「经营范围」的说法出现 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009） |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区 |
| `licenses` | `string`\[\] | 否 | 已传的资质图（只有图片 URL，看不出是哪种证、什么时候过期） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质（V79）：**哪张证、证件号、有效期**。 ⚠️ 这一段的标题写着「用于驳回后回填」，而此前只回填了  {@link  licenses }  ——只有图片。**证件类型、编号、有效期三项全丢**，商家重提时得逐格再填一遍， 而这正是本段注释想避免的那件事：「把补交变成重来」。 后端 `MerchantApplyVO` 一直在发它（审核台就靠它看类型与有效期）， 端上这里没声明。 |
| `industry` | `string` | 否 | 申请时选的行业。驳回回填要用它 —— 换个行业可能连主体类型都得跟着换 |
| `industryNote` | `string` | 否 | 商家自己写的行业（V360）。只在 `industry === "OTHER"` 时非空。 驳回回填与「我的意向」那一屏都要用它 —— 不带回来这一格就丢了。 |
| `asPickupPoint` | `boolean` | 否 | 是否愿意承接自提点（ADR-005）。 **只是意愿，不代表点已建立** —— 建点要谈服务费口径，一期由运营在通过后另行处理。 所以商家勾了这一项、通过后却还没看到履约台，是正常的中间状态而不是故障。 |
| `onBehalf` | `boolean` | 否 | <b>这张单是运营代填的</b>（三期）。 <p>商户首次登录时必须看到这件事 —— 否则他会发现自己名下凭空有一家店， 而资料是谁在什么时候录的无从得知。 <p>给的是布尔而不是代填人账号：他要知道的是「这不是我自己填的」， 运营的员工标识不该发给外部商户。要查是谁填的走审计日志。 |
| `agreedAt` | `number` | 否 | 本人同意《商家服务协议》的时刻（毫秒）；<b>0 / 空 = 尚未同意</b>。 <p>⚠️ 空<b>不等于</b>「他拒绝了」，也不等于「这是代填单」—— 存量单子同样是空的（协议勾选此前从没落过库，`agreed` 传到 `LoginCommand` 就断了）。要分开看  {@link  onBehalf } 。 |


#### POST `/mp/merchant/apply/{applyNo}`

改入驻意向（仅待审核）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `applyNo` | path | `string` | 是 | — |

请求体：[`MerchantApplyReq`](#merchantapplyreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 拟用店铺名 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 否 | 主体类型。个人 → 个体户 → 企业，门槛前低后高。 **选填**（2026-09-28）：C 端报名这一屏不再问它。它受行业白名单管控， 端上选错要到进件那一步才炸，而报名的人多半分不清「个人经营者」与「个体工商户」。 后端收到空时 `requireSubjectAllowedByIndustry` 直接放行（canonical == null 即 return）， 主体由运营在审核核营业执照时定。B 端代填仍然传 —— 那一侧填表的是运营自己。 |
| `contactName` | `string` | 否 | 联系人姓名。审核要打电话找人。 **选填**（2026-09-28）：C 端只问手机号 —— 拨过去自然知道是谁， 多一格输入换不来一条审核用得上的信息。后端不校验。 |
| `contactPhone` | `string` | 是 | 联系手机号 |
| `referrerPhone` | `string` | 否 | 推荐人手机号。**选填，端上一句奖励文案都不写** —— 小程序里出现「邀请商家入驻得 X 元」是拉人头 + 奖励，会被判平台型经营而整包驳。 奖励规则只在官网与企微里出现，发奖由运营按这个号人工处理 （TDD-C 端裂变与商家招募 §8.3）。 |
| `category` | `string` | 是 | 主营类目 |
| `desc` | `string` | 否 | 店铺简介。**选填**（2026-09-28）：C 端报名不问，通过后在商家版 App 里补 |
| `asPickupPoint` | `boolean` | 否 | 承接自提点：小店既是供给方也是取货点（ADR-005 type=STORE） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质。**可选**：老版本端上还在只传 `licenses`， 后端对未传该字段的请求跳过执照校验（见 `OpsServiceImpl.requireLicenseIfNeeded`）—— 校验必须晚于能满足它的 UI 上线，否则拦的不是坏商家，是所有人。 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009）。申请时可空，<b>审核通过时必须确定</b> —— 否则商家上着架却对谁都不可见，且没有任何报错。 |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区。scope=COMMUNITY 时审核通过必须非空 |
| `licenses` | `string`\[\] | 否 | 资质图片（营业执照/身份证）。**选填** —— 一期 EDI 不强制。 与下面的结算账户一样，属于**分账主体开户**而不是入驻申请本身（ADR-002）： `usr_merchant_payment` 是独立一张表、有自己的 `apply_status`，就是这个道理。 申请时能传就传，通过后在 B 端补也行 —— 逼一个还没通过审核的人先传营业执照， 只会把人挡在门外。 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户类型。真实账号由后端持有，C 端与 B 端都不回显（ADR-002 §5）。**选填**，同上 |
| `industry` | `string` | 否 | 行业（`sys_industry.industry`）。 **它决定这家店能不能以小微主体进件** —— 微信的小微白名单是按行业给的， 也是 `points_forced` 默认值的来源。 后端一直在收、库里一直有这一列，但契约没登记、端也没传， 于是 `mch_entity.industry` 恒空：进件时才发现主体类型选错了， 而那时商家已经开完店、上完架。 |
| `industryNote` | `string` | 否 | 商家**自己写的**行业（V360）。只在 `industry === "OTHER"` 时有意义 —— 选了具体行业时后端会置空，留着就是两个对不上的答案。 `sys_industry` 只有七个大类，而意向表要收的正是归不进大类的那些。 |

**出参**（`data`）

类型：[`MerchantApplyStatus`](#merchantapplystatus)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `applyNo` | `string` | 是 | 申请单号 |
| `name` | `string` | 是 | 申请时填的店铺名。**存快照** —— 后来改名不该让历史申请跟着变 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型。决定分账主体形态与所需资质（ADR-002 §4） |
| `status` | [`MerchantApplyReviewStatus`](#merchantapplyreviewstatus) | 是 | 审核状态。迁移见本类型的注释，APPROVED 为终态 |
| `rejectReason` | `string` | 否 | 驳回理由。**驳回必须写** —— 不写就等于让人猜着改 |
| `merchantNo` | `string` | 否 | 通过后生成的商家单号。未通过时为空 —— 商家在通过之前根本不存在 |
| `createdAt` | `number` | 是 | 提交时间 |
| `auditedAt` | `number` | 否 | 审核完成时间。PENDING/REVIEWING 期间为空 |
| `contactName` | `string` | 是 | 联系人姓名 |
| `contactPhone` | `string` | 是 | 联系手机号。这是申请人自己填的联系号码，**不是登录号**，不脱敏 |
| `referrerPhone` | `string` | 否 | 推荐人手机号（V353）。后端 `MerchantApplyVO` 在发，契约此前没接。 **端上不展示**：C 端报名这一屏已经不问它了（规则只在官网与企微里出现）， 声明它是为了驳回后回填不把这一格丢掉 —— 发奖靠这个号，丢了就找不到推荐人。 |
| `category` | `string` | 是 | 主营类目。C 端报名以「经营范围」的说法出现 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009） |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区 |
| `licenses` | `string`\[\] | 否 | 已传的资质图（只有图片 URL，看不出是哪种证、什么时候过期） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质（V79）：**哪张证、证件号、有效期**。 ⚠️ 这一段的标题写着「用于驳回后回填」，而此前只回填了  {@link  licenses }  ——只有图片。**证件类型、编号、有效期三项全丢**，商家重提时得逐格再填一遍， 而这正是本段注释想避免的那件事：「把补交变成重来」。 后端 `MerchantApplyVO` 一直在发它（审核台就靠它看类型与有效期）， 端上这里没声明。 |
| `industry` | `string` | 否 | 申请时选的行业。驳回回填要用它 —— 换个行业可能连主体类型都得跟着换 |
| `industryNote` | `string` | 否 | 商家自己写的行业（V360）。只在 `industry === "OTHER"` 时非空。 驳回回填与「我的意向」那一屏都要用它 —— 不带回来这一格就丢了。 |
| `asPickupPoint` | `boolean` | 否 | 是否愿意承接自提点（ADR-005）。 **只是意愿，不代表点已建立** —— 建点要谈服务费口径，一期由运营在通过后另行处理。 所以商家勾了这一项、通过后却还没看到履约台，是正常的中间状态而不是故障。 |
| `onBehalf` | `boolean` | 否 | <b>这张单是运营代填的</b>（三期）。 <p>商户首次登录时必须看到这件事 —— 否则他会发现自己名下凭空有一家店， 而资料是谁在什么时候录的无从得知。 <p>给的是布尔而不是代填人账号：他要知道的是「这不是我自己填的」， 运营的员工标识不该发给外部商户。要查是谁填的走审计日志。 |
| `agreedAt` | `number` | 否 | 本人同意《商家服务协议》的时刻（毫秒）；<b>0 / 空 = 尚未同意</b>。 <p>⚠️ 空<b>不等于</b>「他拒绝了」，也不等于「这是代填单」—— 存量单子同样是空的（协议勾选此前从没落过库，`agreed` 传到 `LoginCommand` 就断了）。要分开看  {@link  onBehalf } 。 |


#### GET `/mp/merchant/promoted`

推荐门店（运营位）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `communityNo` | query | `string` | 否 | 社区单号 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`Merchant`](#merchant)\[\]


#### GET `/mp/merchant/visited`

我买过的商家　🔒

**入参**：无

**出参**（`data`）

类型：[`VisitedMerchant`](#visitedmerchant)\[\]


### message

#### GET `/mp/message`

消息列表　🔒

**入参**：无

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/mp/message/{messageNo}/read`

标记已读　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `messageNo` | path | `string` | 是 | 站内消息单号 |

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/mp/message/read-all`

全部已读　🔒

**入参**：无

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/mp/message/subscribe`

订阅消息授权上报（同意与拒绝都报：后端记额度 + 防反复弹窗）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/mp/message/unread-count`

未读数（角标用，只给一个数）　🔒

**入参**：无

**出参**（`data`）

类型：`number`


### my-coupons

#### GET `/mp/my-coupons`

商家发给我的券（含到店码）　🔒

**入参**：无

**出参**（`data`）

类型：[`MyStoreCoupon`](#mystorecoupon)\[\]


### my-memberships

#### GET `/mp/my-memberships`

我是哪几家店的会员　🔒

**入参**：无

**出参**（`data`）

类型：[`MyMembership`](#mymembership)\[\]


#### PUT `/mp/my-memberships/{entityNo}/reach`

关掉/打开某家店的消息　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `entityNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：`any`


### order

#### POST `/mp/order`

下单（幂等）　🔒

**入参**

请求体：[`CreateOrderReqBody`](#createorderreqbody)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | `object`（见下）\[\] | 是 | 下单行。跨商家时服务端**拆成多笔子订单**，共享一个 payGroupNo（E3） |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式。决定下面 pickupNo / addressId / appointmentAt 哪个必填 |
| `pickupNo` | `string` | 否 | PICKUP 必填：自提点单号 |
| `addressId` | `string` | 否 | EXPRESS / 自送必填：收货地址。下单时地址整体**快照**进订单 |
| `couponNo` | `string` | 否 | 使用的优惠券 |
| `usePoints` | `number` | 否 | 使用的积分数。服务端按抵扣上限与账户余额截断，端上传的只是意愿 |
| `remark` | `string` | 否 | 买家留言 |
| `groupNo` | `string` | 否 | 参团：团号。按团价收，付款成功才算成员（TDD-营销域-详细设计 §1.4）。与 openGroup 二选一 |
| `openGroup` | `boolean` | 否 | 开团：按这件货在跑的拼团活动开一个新团，下单人即发起人 |
| `activityChoices` | [`ActivityChoice`](#activitychoice)\[\] | 否 | 对活动的选择（优惠券全链路梳理 批 2）：每家店参加哪个活动，或 `ACTIVITY_NONE`（不参加）。 不传 = 全部按最优；选的那个此刻不成立时后端回 40035，不会偷偷换成别的 |
| `storeChoices` | [`StoreChoice`](#storechoice)\[\] | 否 | 这个主体我在逛哪家店（TDD-C端门店化与门店门户 §2.7）：在 B 店门户里挑的货由 B 店履约。 不传 = 与改造前相同；指定的店暂停营业时回 20008 |
| `addressChoices` | `object`（见下）\[\] | 否 | 逐商家覆盖收货地址（TDD-多地址下单）：不出现 = 全部用 addressId |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `payMode` | `string` | 否 | 支付方式（`PAY_MODE`）。**不传按 ONLINE** —— 存量端上没有这个字段， 不能因为补了它就让老版本下不了单。 能不能选 OFFLINE 由 `orderCapability` 的 `usablePayModes` 说了算， 而后端在 create 里会**再判一次**：端上不该是唯一的闸。 |
| `appointmentSlotNo` | `string` | 否 | APPOINTMENT：选定的**预约时段**。这家店开了时段就必填 —— 没开则忽略，走 `appointmentAt` 那条旧路（兼容期）。 |
| `idempotencyKey` | `string` | 是 | 幂等 key，防重复提交 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号 |
| `qty` | `number` | 是 | 件数 |

`addressChoices[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | — |
| `addressId` | `string` | 是 | — |
| `storeNo` | `string` | 否 | — |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### GET `/mp/order`

订单列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Order`](#order)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### GET `/mp/order/{orderNo}`

订单详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### POST `/mp/order/{orderNo}/after-sale`

申请售后　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`AfterSaleReq`](#aftersalereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`AfterSaleType`](#aftersaletype) | 否 | 仅退款 / 退货退款 —— 两者流程根本不同，不能合成一个 |
| `reason` | `string` | 是 | 买家原话：原因文案 + 补充说明（商家/运营看这个） |
| `images` | `string`\[\] | 是 | 举证图。破损/少件类售后没有图基本判不了 |
| `reasonCode` | [`AfterSaleReason`](#aftersalereason) | 否 | 原因码：**后端按它判规则**（生鲜发货后只收质量类）。不发时后端拿 reason 当码 |

**出参**（`data`）

类型：[`AfterSale`](#aftersale)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `afterSaleNo` | `string` | 是 | 售后单号。**售后是独立资源，不是订单上的一个字段** —— 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台， 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。 |
| `refundExecution` | [`RefundExecutionProgress`](#refundexecutionprogress) \| `null` | 否 | 原执行的资金进度和资源恢复结果；旧记录可缺省。 |
| `subOrderNo` | `string` | 是 | 所属**子订单**号（`SUB…`）。 ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。** C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号 （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上， 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。 |
| `orderNo` | `string` | 是 | 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。 展示「同一次下单」时用它，关联单张订单卡片请用  {@link  subOrderNo } 。 |
| `type` | [`AfterSaleType`](#aftersaletype) | 是 | 售后类型：仅退款 / 退货退款 |
| `status` | [`AfterSaleStatus`](#aftersalestatus) | 是 | 售后单状态，独立于订单状态流转 |
| `reason` | `string` | 是 | 用户填写的售后原因 |
| `images` | `string`\[\] | 是 | 举证图（破损、少件的照片）。是否必填由售后类型决定 |
| `refundMinor` | `number` | 是 | 这张售后单要退的钱（分）。**不等于订单金额** —— 一张子订单可以只退其中一件，也可以先后发起多次。 <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明， 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 —— 直到有人退三件里的一件。 |
| `instant` | `boolean` | 否 | 极速退：金额在阈值内的仅退款，系统自动通过。 **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。 |
| `merchantReply` | `string` | 否 | 商家同意/驳回时的说明 |
| `refundMode` | [`RefundMode`](#refundmode) | 否 | 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。 积分形式不退现金、不回冲分账，按核定额折积分补偿。 |
| `refundPoints` | `number,null` | 否 | 退款形式为 POINTS 时发放的积分数；现金时为空 |
| `approvedMinor` | `number,null` | 否 | 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） |
| `fulfillStage` | [`FulfillStage`](#fulfillstage) \| `null` | 否 | 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。 B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。 |
| `waitReceipt` | `boolean` | 否 | 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） |
| `canEscalate` | `boolean` | 否 | 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。 |
| `returnExpressNo` | `string` | 否 | 用户寄回的运单号（RETURN_REFUND） |
| `returnItems` | `object`（见下）\[\] | 否 | 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 |
| `returnInventoryStatus` | `PENDING` \| `COMPLETED` \| `FAILED` \| `PLATFORM_UPDATED` \| `NOT_TRACKED` \| `null` | 否 | 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 |
| `disputeReason` | `string` | 否 | 上升平台时用户的申诉理由 |
| `updatedAt` | `number` | 是 | 最后一次状态变更时间。超时自动同意等时效规则以它为基准 |
| `createdAt` | `number` | 否 | 申请时间 |
| `liability` | `string` | 否 | 责任方，平台裁决后才有（口径未定） |
| `timeline` | `object`（见下）\[\] | 否 | 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 |
| `impact` | [`RefundImpact`](#refundimpact) \| `null` | 否 | 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。 |

`returnItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `skuNo` | `string,null` | 否 | — |
| `title` | `string` | 是 | — |
| `requestedQty` | `number` | 是 | — |

`timeline[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `at` | `number` | 是 | — |


#### POST `/mp/order/{orderNo}/cancel`

取消订单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### POST `/mp/order/{orderNo}/confirm-receipt`

本人确认收货　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### POST `/mp/order/{orderNo}/pay`

支付　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`PayInit`](#payinit)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Merchant order identifier for the payment request. |
| `payChannel` | `string` | 是 | Payment channel selected for this order. |
| `payParams` | [`Record_string_string`](#record_string_string) | 是 | 端上唤起收银台要用的参数，**原样透传给 uni.requestPayment** |
| `settled` | `boolean` | 否 | **这笔已经付掉了，不要唤起收银台**（应付 0 元的单）。此时 `payParams` 是空的。 优惠、券、积分任何一种都能把应付打到 0，而 0 元不需要向任何外部系统付款 —— 后端就地结清并把订单推成已支付，端上直接去查详情即可。 **不要改成按 `payChannel === "FREE"` 判**：那是把通道名当协议用， 将来多一个免支付的来源（全额积分抵扣、全额券）就要改端上。 |


#### GET `/mp/order/{orderNo}/pay-method`

可用支付方式　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`PayMethodList`](#paymethodlist)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | `string,null` | 是 | 记账币种。**拿不到时不显示金额** —— 按 2 位小数显示在日元上会差 100 倍 |
| `configured` | `boolean` | 是 | 有没有商家配过支付方式。false = 进件未完成，不是「一种都不支持」 |
| `methods` | [`PayMethodItem`](#paymethoditem)\[\] | 是 | Payment methods currently offered for the selected store and order. |


#### GET `/mp/order/{orderNo}/pay-result`

支付结果　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`Order`](#order)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |


#### GET `/mp/order/{orderNo}/points-earning`

订单赠送积分进度　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`OrderPointsEarning`](#orderpointsearning)\[\]


#### GET `/mp/order/{orderNo}/points-state`

本人订单积分接线阶段　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`PointsOrderState`](#pointsorderstate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phase` | [`PointsOrderStatePhase`](#pointsorderstatephase) | 是 | 源下单处理阶段 |
| `reason` | `string,null` | 是 | 服务端不可用原因或操作审计原因 |


#### POST `/mp/order/{orderNo}/reorder`

一键再来一单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`ReorderResult`](#reorderresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `added` | `number` | 是 | 成功加入购物车的件数 |
| `dropped` | `string`\[\] | 是 | 已失效、没加进购物车的商品名 |
| `priceUp` | `string`\[\] | 是 | 涨价了但仍加入的商品名 |


#### GET `/mp/order/{orderNo}/trace`

物流页（查看物流）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`ShipmentTrace`](#shipmenttrace)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`ShipmentStatus`](#shipmentstatus) | 是 | 运单当前状态（最新一档），用于订单详情顶部的物流状态标签 |
| `nodes` | [`ShipmentTraceNode`](#shipmenttracenode)\[\] | 是 | 轨迹节点，按时间倒序（最新在前，页面从上往下读） |
| `displayMode` | [`TraceDisplayMode`](#tracedisplaymode) | 否 | 这一单用哪个渠道展示。`wx-plugin` → 给一个按钮，点开微信官方物流页； `self-map` → 自己画地图 + 步骤条 + 时间线。缺省按 `self-map` |
| `displayToken` | `string,null` | 否 | 微信插件要的 waybillToken，只有 `displayMode === "wx-plugin"` 时才有 |
| `route` | [`TraceRoute`](#traceroute) \| `null` | 否 | 城市路线，自建地图用 |
| `carrier` | `string,null` | 否 | 承运商码（SF / STO / YTO …） |
| `waybillNo` | `string,null` | 否 | 运单号 |
| `signedAt` | `number,null` | 否 | 签收时间（毫秒） |
| `atLocker` | `boolean` | 否 | 已放到驿站或快递柜 —— 取件码在节点原文里，渠道不给结构化的，不自己从文字里抠 |
| `freshAt` | `number,null` | 否 | 最近一次有新进展的时刻（毫秒），显示「X 分钟前更新」用 |
| `refreshable` | `boolean` | 否 | 这个界面的「刷新」能不能真的去问渠道 |


#### POST `/mp/order/capability`

结算页能力提示（开票/支付方式/额度）　🔒

**入参**：无

**出参**（`data`）

类型：[`CheckoutCapability`](#checkoutcapability)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pointsEnabled` | `boolean` | 否 | 一期固定关闭；旧接口缺字段也按关闭处理。 |
| `usablePayMethods` | `string`\[\] \| `null` | 是 | 整单可用的支付方式 = <b>各商家支持集合的交集</b>。 交集而非并集：一笔支付覆盖整单，有一家不支持就用不了。 <b>空数组 = 这一车货没有任何方式能付</b>，端上要拦在结算页 —— 让他点下去只会得到一个说不清原因的「支付失败」。 <b>null = 未配置</b>（一个商家都还没进件完）——端上<b>不要拦</b>。 两者混成空数组的话，一个完全正常的订单会被拦死。 |
| `anyNotInvoiceCapable` | `boolean` | 是 | 车里有商家开不了票。**必须在付款前告诉用户**：买完才发现，平台补救不了 |
| `merchants` | [`MerchantCapability`](#merchantcapability)\[\] | 是 | 逐商家的能力，端上据此在对应的商家分组上打标 |
| `usablePayModes` | `string`\[\] | 是 | 整单可用的**支付方式**（`PAY_MODE`：ONLINE / OFFLINE）。 ⚠️ **与 `usablePayMethods` 是两根轴，别混**：那个是**通道** （WECHAT / ALIPAY / H5…），这个是**线上付还是当面付**。 一笔订单要同时确定两者。 同样取交集（一笔支付覆盖整单）。**ONLINE 永远在里面**， 所以不会是空集，也就不需要 `null` 那一档 —— 与 `usablePayMethods` 的取舍不同，因为那边真的可能「没配过」。 |


#### POST `/mp/order/points-quote`

按门店的积分抵扣报价　🔒

**入参**：无

**出参**（`data`）

类型：[`OrderPointsQuote`](#orderpointsquote)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `state` | [`OrderPointsQuoteState`](#orderpointsquotestate) | 是 | 服务端处理状态 |
| `reason` | `string,null` | 是 | 服务端不可用原因或操作审计原因 |
| `pointsUsed` | `number` | 是 | 按服务端报价使用的积分数量 |
| `deductMinor` | `number` | 是 | 积分抵扣金额，最小货币单位 |
| `ratePoints` | `number` | 是 | 换算比例的积分数量 |
| `rateMinor` | `number` | 是 | 换算比例的最小货币单位数量 |
| `basePayMinor` | `number` | 是 | 积分抵扣前的应付金额，最小货币单位 |
| `stores` | `object`（见下）\[\] | 是 | 按门店拆分的服务端报价 |

`stores[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 积分业务隔离的门店编号 |
| `merchantNo` | `string` | 是 | 门店归属主体编号，不作为积分隔离维度 |
| `policyVersion` | `number` | 是 | 报价所绑定的门店策略版本 |
| `pointsUsed` | `number` | 是 | 按服务端报价使用的积分数量 |
| `deductMinor` | `number` | 是 | 积分抵扣金额，最小货币单位 |


#### POST `/mp/order/preview`

订单预览（金额以后端为准）　🔒

**入参**：无

**出参**（`data`）

类型：[`OrderPreview`](#orderpreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 门店（后端 `OrderVO.store`）。**预览的主单上恒为空** —— 门店在 `subOrders[].store` 上，一组一家店 |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 试算出来的金额。**页面显示的应付必须等于这里的 payableMinor** —— 端上不要自己再算一遍：优惠叠加顺序（先活动后券）在后端， 两处各算一次必然算出两个数，而用户看到的是「确认页 46.40、付款 51.40」。 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 试算出来的订单行，含赠品行（价格 0）。数量与下单后落库的一致 |
| `subOrders` | `object`（见下）\[\] | 否 | 按商家拆出来的子单，**带后端为每家配好的自提点**。 买家不再挑自提点：地址决定他在哪，点由后端按 「这家商家承接哪些 ∩ 归属链上 ∩ 离他最近」配出来，属于多个就是多个。 端上据此按**取货点**分组显示 —— 要在付款前说清楚「本单几个取货点」， 等下单响应才知道就晚了，那时钱已经付了。 `pickupNo` 为空 = 这家在买家那一带没有可用的点，付款前就要标出来。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的（活动名 / 券名 + 各减了多少）。空 = 没有优惠 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 自送超出配送范围的商家名（待办设计 P6）。送得到时为空。 预览不拦、建单才拦：确认页当场给「换地址 / 换配送方式」，不等他点了付款才说送不到。 |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 下单页的优惠选项与**最省组合**（优惠券全链路梳理 批 2）：每家店命中哪些活动、这次用上的是哪个； 系统把「活动 × 券」一起枚举后建议的组合。顾客没动过就照建议来，动过就不再替他改。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 预览恒为空 —— 只有订单详情在已取消 / 已退款时给（见 `Order.returned`） |
| `instantRefundEligible` | `boolean,null` | 否 | 预览恒为空 —— 只有订单详情给（见 `Order.instantRefundEligible`） |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日。**预览时恒为空** —— 期是下单那一刻才落定的（截单前后下单会进不同的期）， 预览只算钱，不预占期。与 `Order.arriveDate` 同一个后端字段。 |
| `cancellableUntil` | `number,null` | 否 | 同上：预览时恒为空。见 `Order.cancellableUntil` |

`subOrders[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 否 | — |
| `merchantName` | `string` | 否 | — |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这一组（子单）的门店（ADR-031）。预览按门店分组，同主体两家店是两组 |
| `pickupNo` | `string` | 否 | — |
| `pickupName` | `string` | 否 | — |
| `pickupDistanceM` | `number,null` | 否 | 这个自提点离买家多远（米）。**点是后端按地址配的，买家没得挑** —— 不说距离的话，他要到取货那天才知道有多远。 `-1` = 这个点没标坐标（存量点是手填地址建的），**不是 0**： 0 会被显示成「0 米」，那是一句假话。预览之外为空。 |


### orders

#### POST `/mp/orders/{orderNo}/entitlement-authorizations`

Confirm frozen service and wallet　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`StoredValueAuthorizeRequest`](#storedvalueauthorizerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderRevision` | `number` | 是 | Previously confirmed service order revision; stale submissions are rejected. |
| `quoteRef` | `string` | 是 | Server-issued reference to the immutable consumption quote. |
| `selectionDigest` | `string` | 是 | Digest binding confirmation to the exact selected wallet and service lines. |
| `requestKey` | `string` | 是 | Idempotency key binding retries to the original customer authorization. |

**出参**（`data`）

类型：[`StoredValueAuthorization`](#storedvalueauthorization)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `operationNo` | `string,null` | 是 | Stable operation identifier used to recover the original execution. |
| `useStatus` | `string,null` | 是 | Server-owned asset usage state; null before a usage exists. |


### place

#### GET `/mp/place/search`

按名字找地方（本地优先，地图是补充）　🔒

**入参**：无

**出参**（`data`）

类型：[`PlaceSearchHit`](#placesearchhit)\[\]


### points

#### GET `/mp/points/accounts`

本人按类型积分账户　🔒

**入参**：无

**出参**（`data`）

类型：[`BuyerPointsAccount`](#buyerpointsaccount)\[\]


#### GET `/mp/points/entries`

本人按类型积分流水　🔒

**入参**：无

**出参**（`data`）

类型：[`BuyerPointsEntryPage`](#buyerpointsentrypage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | [`BuyerPointsEntry`](#buyerpointsentry)\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标 |
| `hasMore` | `boolean` | 是 | 是否还有后续记录 |


### push-token

#### POST `/mp/push-token`

绑定 App 推送设备（登录后）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/mp/push-token/unregister`

解绑推送设备（登出前，共用设备换人必须解）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


### question

#### POST `/mp/question`

提问　🔒

**入参**：无

**出参**（`data`）

类型：[`Question`](#question)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `questionNo` | `string` | 是 | 问题单号 |
| `goodsNo` | `string,null` | 否 | 所属商品。买家在商品页问，按它查 —— 只按规格存的话，同一件货的问答会按规格散开 |
| `skuNo` | `string,null` | 否 | 提问时那件货的规格号快照（运营端按规格看） |
| `skuTitle` | `string,null` | 否 | 提问时那件货的标题快照。商品改名之后，这条问题说的仍是当时那件货 |
| `content` | `string` | 是 | 问题正文 |
| `answer` | `string,null` | 否 | 商家/运营的回答。没答的不会下发给买家，所以这里有值 |
| `answeredAt` | `number,null` | 否 | 回答时间（毫秒） |
| `status` | `string` | 是 | PENDING 待回答 / ANSWERED 已回答 / HIDDEN 已隐藏。**买家只看得到 ANSWERED** |
| `createdAt` | `string,null` | 否 | 提问时间（ISO 串，后端按运营端口径下发） |


### regions

#### GET `/mp/regions`

行政区划（省市区三级，地址簿用）　🔒

**入参**：无

**出参**（`data`）

类型：[`RegionNode`](#regionnode)\[\]


### review

#### GET `/mp/review`

评价列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | query | `string` | 否 | 商品单号 |
| `merchantNo` | query | `string` | 否 | 商家单号 |
| `storeNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`Review`](#review)\[\]


#### POST `/mp/review`

发表评价　🔒

**入参**

请求体：[`CreateReviewReq`](#createreviewreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | 被评价的订单。**必须是已完成订单**，且一单一评 |
| `goodsNo` | `string` | 是 | 被评价的商品。一单多商品时逐个评 |
| `rating` | `number` | 是 | 总分，1–5 整数 |
| `content` | `string` | 是 | 评价正文 |
| `images` | `string`\[\] | 是 | 评价图 URL 列表，可为空数组 |
| `scores` | [`ReviewScores`](#reviewscores) | 否 | 三维分（商品 / 履约 / 服务）。**可选** —— 老客户端只给总分。 评价页一直在发这个字段，但类型里漏了它，于是它是**悄悄漏出去的**： `satisfies` 检查不到、OpenAPI 里没有、后端也就无从知道要收。 是 wire-alignment 守卫在后端实现时把它抓出来的。 |

**出参**（`data`）

类型：[`Review`](#review)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reviewNo` | `string` | 是 | 评价单号 |
| `goodsNo` | `string` | 是 | 被评价的商品 |
| `merchantNo` | `string` | 是 | 被评价的商家。差评会计入商家评分与申诉流程 |
| `nickname` | `string` | 是 | 评价人昵称（匿名评价时为「匿名用户」） |
| `avatar` | `string` | 是 | 评价人头像 |
| `rating` | `number` | 是 | 总分，1–5 整数 |
| `content` | `string` | 是 | 评价正文 |
| `images` | `string`\[\] | 是 | 评价图 URL 列表 |
| `spec` | `string` | 是 | 购买规格。展示在评价上，让人知道这条评价说的是哪个 SKU |
| `createdAt` | `number` | 是 | 评价提交时间 |
| `likeCount` | `number` | 是 | 点赞数 |
| `liked` | `boolean` | 是 | 当前用户是否已点赞 |
| `reply` | `string` | 否 | 商家回复 |
| `repliedAt` | `number,null` | 否 | 商家回复的时间。**库里一直有、从没发过** —— 于是买家看到的是一句没有时间的回复：不知道是当天回的还是三个月后。 |
| `scores` | [`ReviewScores`](#reviewscores) | 否 | 三维度评分（B-9.3 / P-13.1.4）。总分 `rating` 仍保留 —— 老数据没有分维度分，列表页也只显示一个星级；维度分用于**评分算法与商家诊断**： 「货好但送得慢」这种问题，只看总分永远看不出来。 |
| `appeal` | [`ReviewAppeal`](#reviewappeal) | 否 | 商家申诉（B-9.4）。裁决在平台端 P-13.1 |


#### POST `/mp/review/{reviewNo}/like`

点赞/取消　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `reviewNo` | path | `string` | 是 | 评价单号 |

**出参**（`data`）

类型：[`Review`](#review)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reviewNo` | `string` | 是 | 评价单号 |
| `goodsNo` | `string` | 是 | 被评价的商品 |
| `merchantNo` | `string` | 是 | 被评价的商家。差评会计入商家评分与申诉流程 |
| `nickname` | `string` | 是 | 评价人昵称（匿名评价时为「匿名用户」） |
| `avatar` | `string` | 是 | 评价人头像 |
| `rating` | `number` | 是 | 总分，1–5 整数 |
| `content` | `string` | 是 | 评价正文 |
| `images` | `string`\[\] | 是 | 评价图 URL 列表 |
| `spec` | `string` | 是 | 购买规格。展示在评价上，让人知道这条评价说的是哪个 SKU |
| `createdAt` | `number` | 是 | 评价提交时间 |
| `likeCount` | `number` | 是 | 点赞数 |
| `liked` | `boolean` | 是 | 当前用户是否已点赞 |
| `reply` | `string` | 否 | 商家回复 |
| `repliedAt` | `number,null` | 否 | 商家回复的时间。**库里一直有、从没发过** —— 于是买家看到的是一句没有时间的回复：不知道是当天回的还是三个月后。 |
| `scores` | [`ReviewScores`](#reviewscores) | 否 | 三维度评分（B-9.3 / P-13.1.4）。总分 `rating` 仍保留 —— 老数据没有分维度分，列表页也只显示一个星级；维度分用于**评分算法与商家诊断**： 「货好但送得慢」这种问题，只看总分永远看不出来。 |
| `appeal` | [`ReviewAppeal`](#reviewappeal) | 否 | 商家申诉（B-9.4）。裁决在平台端 P-13.1 |


### sales-invoice

#### GET `/mp/sales-invoice`

我的发票（各商家开给我的）　🔒

**入参**：无

**出参**（`data`）

类型：[`BuyerInvoicePage`](#buyerinvoicepage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`BuyerInvoice`](#buyerinvoice)\[\] | 是 | 本页发票，开立时间倒序 |
| `total` | `number` | 是 | 总条数 |
| `page` | `number` | 是 | 页码，从 1 起 |
| `size` | `number` | 是 | 每页条数 |


#### GET `/mp/sales-invoice/{invoiceNo}`

我的发票详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `invoiceNo` | path | `string` | 是 | 开票申请单号 |

**出参**（`data`）

类型：[`BuyerInvoice`](#buyerinvoice)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `invoiceNo` | `string` | 是 | 系统发票号（查详情用；票面号码见 fiscalNumber） |
| `sellerName` | `string,null` | 否 | 营业人名称（开立当下冻结） |
| `sellerTaxId` | `string,null` | 否 | 营业人统一编号（开立当下冻结） |
| `fiscalNumber` | `string` | 是 | 字轨 + 8 码，如 AB12345678 |
| `periodCode` | `string` | 是 | 期别：民国年 3 码 + 双月末月 2 码，如 11512 = 115 年 11-12 月 |
| `randomCode` | `string` | 是 | 4 位随机码（对奖、查询用） |
| `issuedAt` | `string` | 是 | 开立时间（ISO 8601） |
| `buyerType` | `string` | 是 | 买受人类型：B2C 一般消费者 / B2B 打统编 |
| `buyerTaxId` | `string,null` | 否 | 打统编时的买方统一编号 |
| `carrierType` | `string,null` | 否 | 存载具时的载具类别 |
| `carrierId` | `string,null` | 否 | 存载具时的载具号码 |
| `donateCode` | `string,null` | 否 | 捐赠时的爱心码 |
| `printMark` | `boolean` | 是 | 是否印证明联（存载具 / 捐赠时为 false） |
| `currency` | `string` | 是 | 币种，台湾为 TWD |
| `salesMinor` | `number` | 是 | 应税销售额（最小货币单位；B2C 为含税） |
| `zeroTaxSalesMinor` | `number,null` | 否 | 零税率销售额 |
| `freeTaxSalesMinor` | `number,null` | 否 | 免税销售额 |
| `taxMinor` | `number` | 是 | 税额（B2C 为 0，税额含在销售额里） |
| `totalMinor` | `number` | 是 | 总计（最小货币单位） |
| `allowedMinor` | `number` | 是 | 累计折让 |
| `status` | [`BuyerInvoiceStatus`](#buyerinvoicestatus) | 是 | 发票状态：ISSUED 已开立 / VOIDED 已作废 |
| `lines` | [`BuyerInvoiceLine`](#buyerinvoiceline)\[\] \| `null` | 否 | 明细（列表不带，详情带） |
| `allowances` | [`BuyerInvoiceAllowance`](#buyerinvoiceallowance)\[\] \| `null` | 否 | 折让（列表不带，详情带） |


#### PUT `/mp/sales-invoice/choice`

给自己的订单选发票开法　🔒

**入参**

请求体：[`InvoiceChoiceReq`](#invoicechoicereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | C 端主单号；一张主单可能拆成多家商家的子单，各自返回一条结果 |
| `kind` | [`InvoiceChoiceKind`](#invoicechoicekind) | 是 | 开法：CONSUMER 一般 / MEMBER 会员载具 / CARRIER 我的载具 / TAX_ID 打统编 / DONATE 捐赠 |
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 否 | kind=CARRIER 时必填：载具类别 |
| `carrierId` | `string` | 否 | kind=CARRIER 时必填：载具号码 |
| `taxId` | `string` | 否 | kind=TAX_ID 时必填：买方统一编号（8 位） |
| `name` | `string` | 否 | kind=TAX_ID 时必填：买方名称 |
| `donateCode` | `string` | 否 | kind=DONATE 时必填：爱心码（3–7 位） |

**出参**（`data`）

类型：[`InvoiceChoiceResult`](#invoicechoiceresult)\[\]


### store

#### GET `/mp/store/{no}`

门店门户　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：[`StoreHome`](#storehome)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 平台建档的商家主数据（名称/资质/评分），店主改不了 |
| `store` | [`StoreFront`](#storefront) | 是 | 店主自己维护的门面内容 |
| `goods` | [`Goods`](#goods)\[\] | 是 | 在售商品。首屏展示，分页靠单独的商品列表接口 |
| `categories` | [`StoreShelf`](#storeshelf)\[\] | 是 | 本店货架：**店主自己排的顺序、自己改的名字**（「本地时鲜」而不是「蔬菜」）。 只含真的有在售商品的类目 —— 摆着却一件货都没有的类目，点进去空手而归。 少于两条时端上不画这一行：一个恒真的筛选开关只是占地方。 |
| `favorited` | `boolean` | 是 | 我是否收藏了这家店 |
| `closed` | `boolean` | 否 | 已停业（门店非 ACTIVE：商家自助停用或平台强制下线）。 **是标志而不是 404**：扫码进来的老客要知道「店关了」，不是「链接坏了」。 端上据此盖「已停业」并禁掉加购。 ⚠️ 后端 `StoreHomeVO` 一直在发这个字段，这里此前没声明 —— 于是**扫码进一家已停业的店，看起来与正常营业毫无区别**， 加购、下单一路走到底，最后在库存或下单闸门上撞一个说不清的错误。 |
| `portal` | [`StorePortal`](#storeportal) \| `null` | 否 | 门户的门头（TDD-C端门店化与门店门户）：**这家门店**的名字、状态、评分。 标题读它，不读 `merchant.name`（那是主体名，只在资质页出现）。 按主体号进来、而主体一家门店都没有时为空 —— 端上退回 `merchant`。 |
| `sibling` | [`StoreSibling`](#storesibling) \| `null` | 否 | 暂停营业时：同主体离这家最近的营业店。营业中、或没有别的店时为空 |


#### GET `/mp/store/{no}/acode`

门店小程序码（海报用）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：[`StoreCodeImage`](#storecodeimage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 码所属的门店 |
| `storeName` | `string` | 是 | 门店名 —— 海报上画的就是它 |
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 `data:` 前缀）。**通道未开启时为 null** —— 画一张不带码的海报 |


#### POST `/mp/store/{no}/enter`

进店　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`StoreEnterReq`](#storeenterreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`StoreVisitSource`](#storevisitsource) | 否 | 进店入口。只在第一次进这家店时记下，之后不改 |
| `inviterNo` | `string` | 否 | 分享人。只有 source=SHARE 时才记 |
| `channel` | `string` | 否 | 渠道（归因用） |
| `storeCode` | `string` | 否 | 扫到的店码（归因用） |

**出参**（`data`）

类型：`object`


#### GET `/mp/store/{no}/frequent`

常买清单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：[`FrequentItem`](#frequentitem)\[\]


#### GET `/mp/store/{no}/goods`

门户商品（本店在售）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `categoryNo` | query | `string` | 否 | 类目单号 |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Goods`](#goods)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### GET `/mp/store/by-code`

扫码进店　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreHome`](#storehome)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 平台建档的商家主数据（名称/资质/评分），店主改不了 |
| `store` | [`StoreFront`](#storefront) | 是 | 店主自己维护的门面内容 |
| `goods` | [`Goods`](#goods)\[\] | 是 | 在售商品。首屏展示，分页靠单独的商品列表接口 |
| `categories` | [`StoreShelf`](#storeshelf)\[\] | 是 | 本店货架：**店主自己排的顺序、自己改的名字**（「本地时鲜」而不是「蔬菜」）。 只含真的有在售商品的类目 —— 摆着却一件货都没有的类目，点进去空手而归。 少于两条时端上不画这一行：一个恒真的筛选开关只是占地方。 |
| `favorited` | `boolean` | 是 | 我是否收藏了这家店 |
| `closed` | `boolean` | 否 | 已停业（门店非 ACTIVE：商家自助停用或平台强制下线）。 **是标志而不是 404**：扫码进来的老客要知道「店关了」，不是「链接坏了」。 端上据此盖「已停业」并禁掉加购。 ⚠️ 后端 `StoreHomeVO` 一直在发这个字段，这里此前没声明 —— 于是**扫码进一家已停业的店，看起来与正常营业毫无区别**， 加购、下单一路走到底，最后在库存或下单闸门上撞一个说不清的错误。 |
| `portal` | [`StorePortal`](#storeportal) \| `null` | 否 | 门户的门头（TDD-C端门店化与门店门户）：**这家门店**的名字、状态、评分。 标题读它，不读 `merchant.name`（那是主体名，只在资质页出现）。 按主体号进来、而主体一家门店都没有时为空 —— 端上退回 `merchant`。 |
| `sibling` | [`StoreSibling`](#storesibling) \| `null` | 否 | 暂停营业时：同主体离这家最近的营业店。营业中、或没有别的店时为空 |


#### GET `/mp/store/mine`

我的店：买过的 + 近期逛过的门店　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `latE6` | query | `number` | 否 | — |
| `lngE6` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`StoreCard`](#storecard)\[\]


#### GET `/mp/store/nearby`

附近的门店（去掉我的店）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `latE6` | query | `number` | 否 | — |
| `lngE6` | query | `number` | 否 | — |
| `communityNo` | query | `string` | 否 | 社区单号 |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`StoreCard`](#storecard)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


### stored-value

#### GET `/mp/stored-value/issuer-records`

Owned issuer history　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `issuerRef` | query | `string` | 是 | — |
| `type` | query | `ALL` \| `RECHARGE` \| `REDEMPTION` \| `REFUND` | 否 | 类型筛选，取值见对应枚举 |
| `startDate` | query | `string` | 否 | — |
| `endDate` | query | `string` | 否 | — |
| `focusDocumentNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`StoredValueIssuerRecordsPage`](#storedvalueissuerrecordspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`StoredValueIssuer`](#storedvalueissuer) | 是 | Issuer identity and business context for the selected record collection. |
| `filter` | `object`（见下） | 是 | Effective record filters after server normalization. |
| `records` | [`StoredValueRecord`](#storedvaluerecord)\[\] | 是 | Records returned in this page under the current authorized selection. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when all records have been returned. |
| `hasMore` | `boolean` | 是 | Whether another page is available using nextCursor. |

`filter` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`StoredValueType`](#storedvaluetype) | 是 | Record, target or calculation classification used to interpret this object. |
| `startDate` | `string,null` | 是 | Inclusive first business date in YYYY-MM-DD format. |
| `endDate` | `string,null` | 是 | Inclusive final business date in YYYY-MM-DD format. |


#### GET `/mp/stored-value/issuers`

Owned funded wallets　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`StoredValueIssuersPage`](#storedvalueissuerspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`StoredValueIssuer`](#storedvalueissuer)\[\] | 是 | Records returned in this page under the current authorized selection. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when all records have been returned. |
| `hasMore` | `boolean` | 是 | Whether another page is available using nextCursor. |


#### GET `/mp/stored-value/notification-capability`

储值消费微信通知能力　🔒

**入参**：无

**出参**（`data`）

类型：[`StoredValueNotificationCapability`](#storedvaluenotificationcapability)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | `string` | 是 | Delivery or collection channel used by this capability or route. |
| `available` | `boolean` | 是 | Whether this capability or preset is available in the current deployment. |
| `templateId` | `string,null` | 是 | Messaging template identifier; null when the capability is not configured. |
| `reasonCode` | `string,null` | 是 | Machine-readable reason this capability is unavailable; null when available. |


#### GET `/mp/stored-value/records/locate`

Locate owned wallet by durable document　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `focusDocumentNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`StoredValueIssuer`](#storedvalueissuer)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the selected stored-value resource belongs to one store or a brand. |
| `name` | `string` | 是 | Display name of the selected stored-value issuer or wallet. |
| `entityNo` | `string` | 是 | Operating entity identifier associated with this issuer. |
| `storeNo` | `string,null` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining monetary minor-unit interpretation. |
| `businessTimeZone` | `string,null` | 是 | IANA business time zone; null when the issuer has no single-store zone. |
| `lastType` | [`Exclude_StoredValueType_ALL`](#exclude_storedvaluetype_all) | 是 | Type of the most recent record, excluding the ALL query filter. |
| `lastOccurredAt` | `string` | 是 | Timestamp of the most recent record for this issuer. |


#### GET `/mp/stored-value/store/{storeNo}/records`

本人门店储值与核销记录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `type` | query | [`StoredValueType`](#storedvaluetype) | 否 | 类型筛选，取值见对应枚举 |
| `startDate` | query | `string` | 否 | — |
| `endDate` | query | `string` | 否 | — |
| `focusDocumentNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`StoredValueRecordsPage`](#storedvaluerecordspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`StoredValueIssuer`](#storedvalueissuer) | 否 | Issuer identity and business context for the selected record collection. |
| `store` | `object`（见下） | 是 | Authorized store identity and business time zone for the returned records. |
| `filter` | `object`（见下） | 是 | Effective record filters after the server has normalized the request. |
| `records` | [`StoredValueRecord`](#storedvaluerecord)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

`store` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `storeName` | `string` | 是 | Store display name captured for the record or selection. |
| `businessTimeZone` | `string` | 是 | IANA time zone used to interpret the store's business dates. |

`filter` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`StoredValueType`](#storedvaluetype) | 是 | Record, target or calculation classification used to interpret this object. |
| `startDate` | `string,null` | 是 | Inclusive first business date in YYYY-MM-DD format. |
| `endDate` | `string,null` | 是 | Inclusive final business date in YYYY-MM-DD format. |


#### GET `/mp/stored-value/stores`

本人有储值记录的门店　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`StoredValueStoresPage`](#storedvaluestorespage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`StoredValueStore`](#storedvaluestore)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |


### track

#### GET `/mp/track`

免登录看件（令牌即授权）　🔒

**入参**：无

**出参**（`data`）

类型：[`TrackView`](#trackview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `buyerNickname` | `string,null` | 否 | Only returned after verifying the recipient's phone; absent from the anonymous H5 view. |
| `subOrderNo` | `string` | 是 | 子订单号。 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 契约抽象状态，与订单详情同口径 |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式。 |
| `storeName` | `string,null` | 否 | 发货门店名。空 → 退化成「商家」 |
| `receiverName` | `string,null` | 否 | 收件人姓名。 |
| `receiverSalutation` | `MR` \| `MS` \| `UNSPECIFIED` \| `null` | 否 | 看件页使用的订单称呼快照。 |
| `receiverPhoneMasked` | `string,null` | 否 | 已掩码，非明文 |
| `receiverAddress` | `string,null` | 否 | 收件地址。 |
| `expressCompany` | `string,null` | 否 | 快递公司。 |
| `expressNo` | `string,null` | 否 | 快递单号。 |
| `items` | [`TrackItem`](#trackitem)\[\] | 是 | 商品摘要，不含价格。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) \| `null` | 否 | 物流轨迹，复用订单详情那套渲染；非快递/无单号时为 null |


#### GET `/mp/track/mine`

小程序侧看件(本人)　🔒

**入参**：无

**出参**（`data`）

类型：[`TrackView`](#trackview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `buyerNickname` | `string,null` | 否 | Only returned after verifying the recipient's phone; absent from the anonymous H5 view. |
| `subOrderNo` | `string` | 是 | 子订单号。 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 契约抽象状态，与订单详情同口径 |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式。 |
| `storeName` | `string,null` | 否 | 发货门店名。空 → 退化成「商家」 |
| `receiverName` | `string,null` | 否 | 收件人姓名。 |
| `receiverSalutation` | `MR` \| `MS` \| `UNSPECIFIED` \| `null` | 否 | 看件页使用的订单称呼快照。 |
| `receiverPhoneMasked` | `string,null` | 否 | 已掩码，非明文 |
| `receiverAddress` | `string,null` | 否 | 收件地址。 |
| `expressCompany` | `string,null` | 否 | 快递公司。 |
| `expressNo` | `string,null` | 否 | 快递单号。 |
| `items` | [`TrackItem`](#trackitem)\[\] | 是 | 商品摘要，不含价格。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) \| `null` | 否 | 物流轨迹，复用订单详情那套渲染；非快递/无单号时为 null |


#### GET `/mp/track/mini-link`

看件页跳小程序的 URL Link　🔒

**入参**：无

**出参**（`data`）

类型：`object`


### upload

#### POST `/mp/upload/image`

上传售后/评价凭证图，返回公开 URL　🔒

**入参**：无

**出参**（`data`）

类型：`object`


### user

#### GET `/mp/user/active-address`

当前生效位置（可能为空，新用户就是这个状态）　🔒

**入参**：无

**出参**（`data`）

类型：[`Address`](#address)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `addressId` | `string` | 是 | 地址 ID。这里是 `Id` 不是 `No` —— 它不是业务单号，是用户地址簿里的一条本地记录， 不跨端流转、不出现在订单快照里（下单时地址是**整体快照**进订单的） |
| `name` | `string` | 是 | 收货人姓名 |
| `salutation` | [`RecipientSalutation`](#recipientsalutation) \| `null` | 否 | 收件人称呼；缺省表示用户未选择。 |
| `phone` | `string` | 是 | 收货人手机号 |
| `region` | `string` | 是 | 省市区，拼好给人看的一串 |
| `province` | `string,null` | 否 | 省 / 市 / 区县，**分开的三个**。 与 `region` 并存不是冗余：`region` 是展示用的一串（存量地址、地图回填都只有它）， 这三列是**能拿来算的**那份 —— 按省算运费、按区派单、按市校经营范围。 后端 `usr_address` 一直有这三列，端上一直没填，于是那些规则全在 null 上求值， 一条都不命中，而页面上完全正常。 可能为空：存量地址是纯手填的，拆不出来。 |
| `city` | `string,null` | 否 | 市 |
| `district` | `string,null` | 否 | 区/县 |
| `detail` | `string` | 是 | 详细地址（街道门牌） |
| `countryCode` | `string,null` | 否 | ISO 3166-1 两位码，默认 `CN`（V333）。 **非 CN 时整段换形状**：关掉地点搜索、附近、地图选点、省市区拆分 —— 高德不覆盖海外，给一个点了搜不到东西的搜索框比没有更糟。 那时 `province/city/district` 三格不再是国标行政区划， 而是用户自己填的 City / State —— 这一点只有靠这一列才判得出来。 |
| `postalCode` | `string,null` | 否 | 邮编。中国大陆为空，海外多数国家必填 |
| `phoneCc` | `string,null` | 否 | 手机国家区号（不带 +），默认 `86`。位数校验按国家放宽，不再写死 11 位 |
| `houseNo` | `string,null` | 否 | 门牌号（楼号-单元-室），V319 从 `detail` 里分出来。 **与 `detail` 的区别不是长短，是来源**：`detail` 是地址主体，由选点页给出、带坐标； 门牌只能手打。合在一列里时，用户改一个字就可能让坐标与文字对不上，而没地方看得出来。 存量地址这一列为空 —— 那时它还混在 `detail` 里，照旧只显示那一串。 |
| `isDefault` | `boolean` | 是 | 是否默认地址。整个地址簿至多一条为 true |
| `tag` | `string` | 否 | 标签：家 / 公司 / 其他 |
| `latE6` | `number,null` | 否 | 收货点坐标（gcj02，E6）。地图选点回填；**可能为空** —— 存量地址是纯手填的。 商家的「自送半径」要拿它跟门店坐标算距离，没有坐标那条规则就永远算不出结果。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |


#### POST `/mp/user/active-address/{addressId}`

切换生效位置（不动默认收货地址）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `addressId` | path | `string` | 是 | 地址簿记录 ID（非业务单号，不进订单快照） |

**出参**（`data`）

类型：[`Address`](#address)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `addressId` | `string` | 是 | 地址 ID。这里是 `Id` 不是 `No` —— 它不是业务单号，是用户地址簿里的一条本地记录， 不跨端流转、不出现在订单快照里（下单时地址是**整体快照**进订单的） |
| `name` | `string` | 是 | 收货人姓名 |
| `salutation` | [`RecipientSalutation`](#recipientsalutation) \| `null` | 否 | 收件人称呼；缺省表示用户未选择。 |
| `phone` | `string` | 是 | 收货人手机号 |
| `region` | `string` | 是 | 省市区，拼好给人看的一串 |
| `province` | `string,null` | 否 | 省 / 市 / 区县，**分开的三个**。 与 `region` 并存不是冗余：`region` 是展示用的一串（存量地址、地图回填都只有它）， 这三列是**能拿来算的**那份 —— 按省算运费、按区派单、按市校经营范围。 后端 `usr_address` 一直有这三列，端上一直没填，于是那些规则全在 null 上求值， 一条都不命中，而页面上完全正常。 可能为空：存量地址是纯手填的，拆不出来。 |
| `city` | `string,null` | 否 | 市 |
| `district` | `string,null` | 否 | 区/县 |
| `detail` | `string` | 是 | 详细地址（街道门牌） |
| `countryCode` | `string,null` | 否 | ISO 3166-1 两位码，默认 `CN`（V333）。 **非 CN 时整段换形状**：关掉地点搜索、附近、地图选点、省市区拆分 —— 高德不覆盖海外，给一个点了搜不到东西的搜索框比没有更糟。 那时 `province/city/district` 三格不再是国标行政区划， 而是用户自己填的 City / State —— 这一点只有靠这一列才判得出来。 |
| `postalCode` | `string,null` | 否 | 邮编。中国大陆为空，海外多数国家必填 |
| `phoneCc` | `string,null` | 否 | 手机国家区号（不带 +），默认 `86`。位数校验按国家放宽，不再写死 11 位 |
| `houseNo` | `string,null` | 否 | 门牌号（楼号-单元-室），V319 从 `detail` 里分出来。 **与 `detail` 的区别不是长短，是来源**：`detail` 是地址主体，由选点页给出、带坐标； 门牌只能手打。合在一列里时，用户改一个字就可能让坐标与文字对不上，而没地方看得出来。 存量地址这一列为空 —— 那时它还混在 `detail` 里，照旧只显示那一串。 |
| `isDefault` | `boolean` | 是 | 是否默认地址。整个地址簿至多一条为 true |
| `tag` | `string` | 否 | 标签：家 / 公司 / 其他 |
| `latE6` | `number,null` | 否 | 收货点坐标（gcj02，E6）。地图选点回填；**可能为空** —— 存量地址是纯手填的。 商家的「自送半径」要拿它跟门店坐标算距离，没有坐标那条规则就永远算不出结果。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |


#### GET `/mp/user/address`

地址列表　🔒

**入参**：无

**出参**（`data`）

类型：[`Address`](#address)\[\]


#### POST `/mp/user/address`

新增/编辑地址　🔒

**入参**

请求体：[`SaveAddressReq`](#saveaddressreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `salutation` | `MR` \| `MS` \| `UNSPECIFIED` \| `null` | 否 | 不传保留已有称呼；UNSPECIFIED 显式取消。 |
| `addressId` | `string` | 否 | 有值 = 编辑，无值 = 新增 |
| `name` | `string` | 是 | 收货人姓名 |
| `phone` | `string` | 是 | 收货人手机号 |
| `region` | `string` | 是 | 省市区，拼好给人看的一串 |
| `province` | `string,null` | 否 | 省 / 市 / 区县，分开的三个。后端 `SaveAddressReq` 一直收这三个字段， 端上一直没发 —— 于是 `usr_address` 那三列永远是 null（见 `Address` 的注释） |
| `city` | `string,null` | 否 | 市 |
| `district` | `string,null` | 否 | 区/县 |
| `detail` | `string` | 是 | 详细地址：**地址主体**（小区 / 写字楼），选点页给的那一段 |
| `houseNo` | `string,null` | 否 | 门牌号（楼号-单元-室），V319 从 `detail` 里分出来。 **端上必填、后端不必填**：后端要着 `@NotBlank` 的话，还没更新的老版本 App （它压根不发这个字段）连「改个手机号」都保存不了。 |
| `isDefault` | `boolean` | 是 | 设为默认。置 true 会把原默认地址改为 false |
| `tag` | `string` | 否 | 标签：家 / 公司 / 其他 |
| `latE6` | `number,null` | 否 | 地图选点给的坐标（gcj02，E6）；不传 = 不改 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |

**出参**（`data`）

类型：[`Address`](#address)\[\]


#### POST `/mp/user/address/{addressId}/archive`

删除地址（软删除）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `addressId` | path | `string` | 是 | 地址簿记录 ID（非业务单号，不进订单快照） |

**出参**（`data`）

类型：[`Address`](#address)\[\]


#### POST `/mp/user/address/{addressId}/default`

设为默认地址　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `addressId` | path | `string` | 是 | 地址簿记录 ID（非业务单号，不进订单快照） |

**出参**（`data`）

类型：[`Address`](#address)\[\]


#### POST `/mp/user/avatar`

上传头像并落到账号上　🔒

**入参**：无

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


#### POST `/mp/user/community`

绑定社区自提点　🔒

**入参**

请求体：[`BindCommunityReq`](#bindcommunityreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | 要绑定的社区。**商品可见范围依赖它**，绑错了首页就是别的小区的货 |
| `pickupNo` | `string` | 否 | 自提点。**可空** —— 买家选的是地址，聚落由地址坐标推出来； 自提点是履约期的事，下单那一刻由后端按规则匹配 （见 TDD-C端位置选择-地址取代自提点）。传了仍须属于该社区。 |

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


#### POST `/mp/user/deregister`

注销账号（匿名化 + 解绑凭证，交易记录留存）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/mp/user/login`

登录建户　🔒

**入参**

请求体：[`LoginReqBody`](#loginreqbody)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `grantType` | [`GrantType`](#granttype) | 是 | 登录方式，决定 principal / credential 各放什么 |
| `principal` | `string` | 是 | WX_MINI: wx.login code；PHONE_OTP: 手机号 |
| `credential` | `string` | 否 | PHONE_OTP: 验证码 |
| `inviterNo` | `string` | 否 | 裂变归因：邀请人 |
| `merchantNo` | `string` | 否 | 进店归因：从店铺码/店铺分享进入时带上（ADR-004 §5.4） |

**出参**（`data`）

类型：[`LoginResp`](#loginresp)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。后续请求放 `Authorization: Bearer <token>` |
| `user` | [`User`](#user) | 是 | 登录用户档案 |


#### POST `/mp/user/login/phone`

手机号授权注册或登录　🔒

**入参**

请求体：[`WxPhoneLoginReq`](#wxphoneloginreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phoneCode` | `string` | 是 | 微信手机号授权凭证，由服务端向微信验证 |
| `inviterNo` | `string` | 否 | 邀请人编号，无邀请来源时不传 |
| `merchantNo` | `string` | 否 | 邀请或登录入口关联的商家编号，可不传 |
| `agreed` | `boolean` | 否 | 是否已同意用户协议和隐私政策 |

**出参**（`data`）

类型：[`WxPhoneLoginResp`](#wxphoneloginresp)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。后续请求放 `Authorization: Bearer <token>` |
| `user` | [`User`](#user) | 是 | 登录用户档案 |
| `isNewUser` | `boolean` | 是 | 本次手机号认证是否新建了用户 |
| `wxRelation` | `linked` \| `pending` | 是 | 微信身份已关联或等待安全关联，pending不覆盖已有账号归属 |


#### POST `/mp/user/logout`

登出（作废服务端会话）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/mp/user/otp/send`

发送验证码　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/mp/user/password`

设置 / 修改登录密码　🔒

**入参**

请求体：[`SetPasswordReq`](#setpasswordreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `password` | `string` | 是 | 至少 6 位。下限由后端的 PWD_MIN_LEN 判，不在端上重复写一个数 |

**出参**（`data`）

类型：`any`


#### GET `/mp/user/password`

密码状态（设过没有 / 现在能不能设）　🔒

**入参**：无

**出参**（`data`）

类型：[`PasswordState`](#passwordstate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `hasPassword` | `boolean` | 是 | 设过密码没有 |
| `canSet` | `boolean` | 是 | 现在能不能设 —— 等价于「绑了手机号没有」。 <p>由后端说了算，与  {@link  PhoneCapable }  同一个口径：判据是 {@code usr_identity} 里有没有 PHONE 凭证，端上查不到。 <p>为什么它是个前置条件：密码登录按手机号找人，没号的话这条密码 永远登不进来（线上已经有一条这样的死数据）。 |


#### POST `/mp/user/phone/bind`

绑定手机号（验证码）　🔒

**入参**

请求体：[`BindPhoneReq`](#bindphonereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | 手机号 |
| `code` | `string` | 是 | 短信/微信下发的验证码 |

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


#### GET `/mp/user/phone/capable`

一键授权当前可不可用（游客可读）　🔒

**入参**：无

**出参**（`data`）

类型：[`PhoneCapable`](#phonecapable)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `capable` | `boolean` | 是 | true = 显示「微信一键获取」；false = 显示手机号 + 验证码 |


#### POST `/mp/user/phone/wx`

微信一键授权绑定手机号　🔒

**入参**

请求体：[`WxPhoneReq`](#wxphonereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | 短信/微信下发的验证码 |

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


#### GET `/mp/user/profile`

我的资料　🔒

**入参**：无

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


#### POST `/mp/user/profile`

改昵称 / 头像　🔒

**入参**

请求体：[`UpdateProfileReq`](#updateprofilereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `nickname` | `string` | 否 | 1–20 个字。空白与超长由后端拒 —— 端上的 maxlength 挡不住直接打接口的人 |
| `avatar` | `string` | 否 | 公开可访问的头像地址。一般不手填，由 uploadAvatar 那条端点落 |

**出参**（`data`）

类型：[`User`](#user)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |


---

## 数据模型

### ActivityChoice

顾客对某家店活动的选择：活动号，或 `ACTIVITY_NONE`（不参加）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 商家号 |
| `storeNo` | `string,null` | 否 | 这一组的门店（ADR-031）；后端先按它认，没有再按商家号 |
| `activityNo` | `string` | 是 | 活动号，或 `ACTIVITY_NONE`（这家店不参加活动） |

### ActivityTag

商品页上的一条活动标签（后端 `GoodsVO.ActivityTagVO`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 活动号 |
| `name` | `string` | 是 | 商家起的活动名。拼不出规则时（理论上不会）才用它 |
| `amountMinor` | `number` | 是 | 减多少（分） |
| `thresholdMinor` | `number` | 是 | 满多少元才减（分）；0 = 不按金额 |
| `thresholdQty` | `number` | 是 | 满几件才减；0 = 不按件数 |
| `newCustomerOnly` | `boolean` | 是 | 只给新客 —— 老客看到「新客立减」会以为自己也有 |

### Address

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `addressId` | `string` | 是 | 地址 ID。这里是 `Id` 不是 `No` —— 它不是业务单号，是用户地址簿里的一条本地记录， 不跨端流转、不出现在订单快照里（下单时地址是**整体快照**进订单的） |
| `name` | `string` | 是 | 收货人姓名 |
| `salutation` | [`RecipientSalutation`](#recipientsalutation) \| `null` | 否 | 收件人称呼；缺省表示用户未选择。 |
| `phone` | `string` | 是 | 收货人手机号 |
| `region` | `string` | 是 | 省市区，拼好给人看的一串 |
| `province` | `string,null` | 否 | 省 / 市 / 区县，**分开的三个**。 与 `region` 并存不是冗余：`region` 是展示用的一串（存量地址、地图回填都只有它）， 这三列是**能拿来算的**那份 —— 按省算运费、按区派单、按市校经营范围。 后端 `usr_address` 一直有这三列，端上一直没填，于是那些规则全在 null 上求值， 一条都不命中，而页面上完全正常。 可能为空：存量地址是纯手填的，拆不出来。 |
| `city` | `string,null` | 否 | 市 |
| `district` | `string,null` | 否 | 区/县 |
| `detail` | `string` | 是 | 详细地址（街道门牌） |
| `countryCode` | `string,null` | 否 | ISO 3166-1 两位码，默认 `CN`（V333）。 **非 CN 时整段换形状**：关掉地点搜索、附近、地图选点、省市区拆分 —— 高德不覆盖海外，给一个点了搜不到东西的搜索框比没有更糟。 那时 `province/city/district` 三格不再是国标行政区划， 而是用户自己填的 City / State —— 这一点只有靠这一列才判得出来。 |
| `postalCode` | `string,null` | 否 | 邮编。中国大陆为空，海外多数国家必填 |
| `phoneCc` | `string,null` | 否 | 手机国家区号（不带 +），默认 `86`。位数校验按国家放宽，不再写死 11 位 |
| `houseNo` | `string,null` | 否 | 门牌号（楼号-单元-室），V319 从 `detail` 里分出来。 **与 `detail` 的区别不是长短，是来源**：`detail` 是地址主体，由选点页给出、带坐标； 门牌只能手打。合在一列里时，用户改一个字就可能让坐标与文字对不上，而没地方看得出来。 存量地址这一列为空 —— 那时它还混在 `detail` 里，照旧只显示那一串。 |
| `isDefault` | `boolean` | 是 | 是否默认地址。整个地址簿至多一条为 true |
| `tag` | `string` | 否 | 标签：家 / 公司 / 其他 |
| `latE6` | `number,null` | 否 | 收货点坐标（gcj02，E6）。地图选点回填；**可能为空** —— 存量地址是纯手填的。 商家的「自送半径」要拿它跟门店坐标算距离，没有坐标那条规则就永远算不出结果。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |

### AfterSale

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `afterSaleNo` | `string` | 是 | 售后单号。**售后是独立资源，不是订单上的一个字段** —— 它有自己的生命周期（申请→同意/驳回→寄回→收货→退款），能被取消、能上升平台， 一个订单还可能先后发起多次。挂在订单下用 orderNo 寻址，第二次申请就没法表达了。 后端一开始就是这么建的（/mp/after-sale/{afterSaleNo}/**），这里向它对齐。 |
| `refundExecution` | [`RefundExecutionProgress`](#refundexecutionprogress) \| `null` | 否 | 原执行的资金进度和资源恢复结果；旧记录可缺省。 |
| `subOrderNo` | `string` | 是 | 所属**子订单**号（`SUB…`）。 ⚠️ **要关联回订单卡片用的是这个，不是下面的 `orderNo`。** C/B 两端列表里的一行是一张子订单，而 `Order.orderNo` 字段里装的就是子订单号 （后端 `OrderVO.orderNo` = `SUB…`）；售后单上的 `orderNo` 却是**主单号**（`SO…`）。 两个字段同名不同物 —— 按 `orderNo` 去 join 一条也匹配不上， 而症状是「售后页签空着」，与它本来要修的 bug 一模一样。 |
| `orderNo` | `string` | 是 | 所属**主订单**号（`SO…`）。跨商家下单会拆成多笔子订单，它们共用这一个主单号。 展示「同一次下单」时用它，关联单张订单卡片请用  {@link  subOrderNo } 。 |
| `type` | [`AfterSaleType`](#aftersaletype) | 是 | 售后类型：仅退款 / 退货退款 |
| `status` | [`AfterSaleStatus`](#aftersalestatus) | 是 | 售后单状态，独立于订单状态流转 |
| `reason` | `string` | 是 | 用户填写的售后原因 |
| `images` | `string`\[\] | 是 | 举证图（破损、少件的照片）。是否必填由售后类型决定 |
| `refundMinor` | `number` | 是 | 这张售后单要退的钱（分）。**不等于订单金额** —— 一张子订单可以只退其中一件，也可以先后发起多次。 <p>后端一直在发（`AfterSaleVO.refundMinor`），只是契约里漏了声明， 于是 B 端售后页拿不到它，只能退而求其次显示**整张子订单的应付**。 单件单品的单子上两个数恰好相等，所以这个错在联调环境里看不出来 —— 直到有人退三件里的一件。 |
| `instant` | `boolean` | 否 | 极速退：金额在阈值内的仅退款，系统自动通过。 **商家只可见不可拒**，所以这类单上不该出现同意/驳回按钮。 |
| `merchantReply` | `string` | 否 | 商家同意/驳回时的说明 |
| `refundMode` | [`RefundMode`](#refundmode) | 否 | 退款形式：现金 / 积分（售后规则 §2.4，AC10）。商家审核时定，默认现金。 积分形式不退现金、不回冲分账，按核定额折积分补偿。 |
| `refundPoints` | `number,null` | 否 | 退款形式为 POINTS 时发放的积分数；现金时为空 |
| `approvedMinor` | `number,null` | 否 | 商家核定的退款额（分），部分退款时 < 申请额；未核定为空（= 全额）（AC9） |
| `fulfillStage` | [`FulfillStage`](#fulfillstage) \| `null` | 否 | 申请当时的履约进度快照：未备货/备货中/已出单未揽收/已揽收/已签收。 B 端审核弹层显示实况，C 端据它给灰色档提示（AC13/AC15）。 |
| `waitReceipt` | `boolean` | 否 | 是否「待收货后退款」：等价 `status === "WAIT_RECEIPT"`，端上少判一层（AC7） |
| `canEscalate` | `boolean` | 否 | 买家此刻能否「申请平台介入」。**后端判**：被驳回、在途待签收，或商家超时未处理 / 未确认退货收货。 端上按它显示按钮，不再自己按状态猜（TDD-订单状态机 AC10）。 |
| `returnExpressNo` | `string` | 否 | 用户寄回的运单号（RETURN_REFUND） |
| `returnItems` | `object`（见下）\[\] | 否 | 退货验收明细，仅 B 端收货确认使用；件数与品质由商家逐行确认。 |
| `returnInventoryStatus` | `PENDING` \| `COMPLETED` \| `FAILED` \| `PLATFORM_UPDATED` \| `NOT_TRACKED` \| `null` | 否 | 退货入库状态，与退款资金状态分开；PENDING/FAILED 需要继续追踪处理。 |
| `disputeReason` | `string` | 否 | 上升平台时用户的申诉理由 |
| `updatedAt` | `number` | 是 | 最后一次状态变更时间。超时自动同意等时效规则以它为基准 |
| `createdAt` | `number` | 否 | 申请时间 |
| `liability` | `string` | 否 | 责任方，平台裁决后才有（口径未定） |
| `timeline` | `object`（见下）\[\] | 否 | 售后自己的时间线（申请 → 同意 → 寄回 → 退款），与订单时间线分开 |
| `impact` | [`RefundImpact`](#refundimpact) \| `null` | 否 | 同意这一笔之后会一并退回什么（待办设计 P2c，**只在商家侧**、待处理、整单最后一笔时给）。 商家券的退回会让他少收一次券核销，所以要在点同意之前看见。 |

`returnItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `skuNo` | `string,null` | 否 | — |
| `title` | `string` | 是 | — |
| `requestedQty` | `number` | 是 | — |

`timeline[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `at` | `number` | 是 | — |

### AfterSaleReason

售后原因。**取值与后端 `/mp/after-sale/reasons` 下发的一致** —— 端上不再自己硬编码一份清单（此前那份少两个、多一个，两边各自漂移， 运营改后端那份端上纹丝不动）。 后端下发的是**码**不是文案：这是三语 App，翻译得留在端上。

枚举取值：

- `NOT_WANTED`
- `DAMAGED`
- `MISSING`
- `WRONG_ITEM`
- `QUALITY`
- `EXPIRED`
- `OTHER`

### AfterSaleReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`AfterSaleType`](#aftersaletype) | 否 | 仅退款 / 退货退款 —— 两者流程根本不同，不能合成一个 |
| `reason` | `string` | 是 | 买家原话：原因文案 + 补充说明（商家/运营看这个） |
| `images` | `string`\[\] | 是 | 举证图。破损/少件类售后没有图基本判不了 |
| `reasonCode` | [`AfterSaleReason`](#aftersalereason) | 否 | 原因码：**后端按它判规则**（生鲜发货后只收质量类）。不发时后端拿 reason 当码 |

### AfterSaleStatus

枚举取值：

- `APPLIED`
- `WAIT_RETURN`
- `RETURNING`
- `REFUNDING`
- `WAIT_RECEIPT`
- `REFUNDED`
- `REJECTED`
- `ARBITRATING`
- `CLOSED`

### AfterSaleType

售后类型。**仅退款与退货退款的流程根本不同** —— 仅退款同意即退；退货退款必须**先收到货再退款**，否则「退款了货没回来」。 此前两者走同一条路，是售后闭环缺的后半段（B-7.3）。

枚举取值：

- `REFUND_ONLY`
- `RETURN_REFUND`

### AppointmentDaySlots

预约时段的**按天展示分组**（SERVICE + APPOINTMENT）。 ⚠️ <b>与  {@link  AppointmentSlot }  不是一回事</b>，别混：   · 这个是「一天 × 若干时间点」的**展示结构**，给选择器分组用   · 那个是排期的**一行**（有 slotNo，下单占的就是它） 它此前就叫 AppointmentSlot，而唯一的使用处是 `GoodsVO.slots?` —— 一个注释里明写着「后端从不下发」的幽灵字段。真排期落地时把名字让了出来。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `date` | `string` | 是 | YYYY-MM-DD（市场本地时区） |
| `times` | `object`（见下）\[\] | 是 | 当天各时段的余量。`time` 形如 `14:00`，`left` 为剩余可约数，0 表示约满 |

`times[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `time` | `string` | 是 | — |
| `left` | `number` | 是 | — |

### BindCommunityReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | 要绑定的社区。**商品可见范围依赖它**，绑错了首页就是别的小区的货 |
| `pickupNo` | `string` | 否 | 自提点。**可空** —— 买家选的是地址，聚落由地址坐标推出来； 自提点是履约期的事，下单那一刻由后端按规则匹配 （见 TDD-C端位置选择-地址取代自提点）。传了仍须属于该社区。 |

### BindPhoneReq

绑定手机号（验证码）。号码要以**字符串**传 —— 见 phone-gate.vue 里那段注释

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | 手机号 |
| `code` | `string` | 是 | 短信/微信下发的验证码 |

### BootstrapConfig

冷启动配置（`GET /mp/config/bootstrap`）。 `features` 里 **yml 与运营端那一屏已经在后端合流**，端上只认这一份 —— 有它才谈得上「运营后台改一下开关」对买家侧生效（此前端上一次都没调过这条端点， 拿到的只有编译期常量，改一个开关要重新发版、小程序还要重新提审）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `defaultSkin` | `string` | 是 | 默认皮肤（`fresh` / `brand` …）。用户没挑过时按它渲染 |
| `features` | [`Record_string_boolean`](#record_string_boolean) | 是 | 平台开关。取值见各自的使用点，例如 `merchant.apply.mp-visible` |
| `minAppVer` | `string` | 是 | 低于它要提示升级 |
| `serviceHours` | `string` | 是 | 客服在线时段，形如 `09:00-21:00`。只用于展示，不参与任何判断 |
| `merchantApp` | `object`（见下） | 否 | 商家版 App 的下载地址，按平台各一条。 **由后端下发，端上不写死域名** —— 写在端上就有两处真源（官网一份、小程序一份）， 而这个项目已经错过一次：商家端链接曾写死成 `shop.example.com`，印了贴纸才发现。 **空的那一档不显示**，不是显示一个点不开的地址。iOS 版在苹果审核队列里， 上架前那一档是 TestFlight 公开链接，现在是空的。 |
| `customerService` | `object`（见下） | 否 | 微信客服（企业微信那款）的接入参数，给 `wx.openCustomerServiceChat` 用。 **两个都有才算配好**：缺一个端上就回落到小程序原生的 `open-type="contact"`。 拿半截参数去调那个 API，失败是**静默**的 —— 界面上与「压根没配」一模一样， 所以回落要整体判，不能一个一个判。 **为什么随冷启动发，而不是点的时候现拉**：那个 API 在 iOS 上要求由用户手势 **直接**触发，先 `await` 再调会被判「并非点击触发」；Android 却能过， 于是这个坑只在 iOS 真机上现形。值必须在点击之前就在端上。 |

`merchantApp` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `android` | `string` | 是 | — |
| `ios` | `string` | 是 | — |
| `androidVersion` | `string` | 否 | 安卓包的**最新版本号**，后端从发版脚本写的 `/dl/latest.json` 读。 **端上不要再写一份** —— 版本号此前写死在三处（官网 site.config、 服务器 env、人的记性），每处都要手工跟，于是每处都会掉队： 2026-09-30 查出服务器那处停在 0.4.98，而官网已经 0.5.21，差二十多版。 掉队时下载照样 200、照样装得上，只是功能旧，**没有任何信号**。 空串 = 后端也没读到清单，端上就不显示版本号（不显示好过显示一个猜的值）。 |

`customerService` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `corpId` | `string` | 是 | 企业微信 CorpID。**同主体还不够，必须在小程序后台绑过** —— 没绑的表现是 `errCode 6`，而界面上看着仍然只是「点了没反应」。 |
| `url` | `string` | 是 | 客服接入链接（企微后台 → 应用管理 → 微信客服 → 客服账号详情） |

### BuyerInvoice

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `invoiceNo` | `string` | 是 | 系统发票号（查详情用；票面号码见 fiscalNumber） |
| `sellerName` | `string,null` | 否 | 营业人名称（开立当下冻结） |
| `sellerTaxId` | `string,null` | 否 | 营业人统一编号（开立当下冻结） |
| `fiscalNumber` | `string` | 是 | 字轨 + 8 码，如 AB12345678 |
| `periodCode` | `string` | 是 | 期别：民国年 3 码 + 双月末月 2 码，如 11512 = 115 年 11-12 月 |
| `randomCode` | `string` | 是 | 4 位随机码（对奖、查询用） |
| `issuedAt` | `string` | 是 | 开立时间（ISO 8601） |
| `buyerType` | `string` | 是 | 买受人类型：B2C 一般消费者 / B2B 打统编 |
| `buyerTaxId` | `string,null` | 否 | 打统编时的买方统一编号 |
| `carrierType` | `string,null` | 否 | 存载具时的载具类别 |
| `carrierId` | `string,null` | 否 | 存载具时的载具号码 |
| `donateCode` | `string,null` | 否 | 捐赠时的爱心码 |
| `printMark` | `boolean` | 是 | 是否印证明联（存载具 / 捐赠时为 false） |
| `currency` | `string` | 是 | 币种，台湾为 TWD |
| `salesMinor` | `number` | 是 | 应税销售额（最小货币单位；B2C 为含税） |
| `zeroTaxSalesMinor` | `number,null` | 否 | 零税率销售额 |
| `freeTaxSalesMinor` | `number,null` | 否 | 免税销售额 |
| `taxMinor` | `number` | 是 | 税额（B2C 为 0，税额含在销售额里） |
| `totalMinor` | `number` | 是 | 总计（最小货币单位） |
| `allowedMinor` | `number` | 是 | 累计折让 |
| `status` | [`BuyerInvoiceStatus`](#buyerinvoicestatus) | 是 | 发票状态：ISSUED 已开立 / VOIDED 已作废 |
| `lines` | [`BuyerInvoiceLine`](#buyerinvoiceline)\[\] \| `null` | 否 | 明细（列表不带，详情带） |
| `allowances` | [`BuyerInvoiceAllowance`](#buyerinvoiceallowance)\[\] \| `null` | 否 | 折让（列表不带，详情带） |

### BuyerInvoiceAllowance

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowanceNo` | `string` | 是 | 折让单号 |
| `amountMinor` | `number` | 是 | 折让金额（含税，最小货币单位） |
| `taxMinor` | `number` | 是 | 其中税额（最小货币单位） |
| `reason` | `string` | 是 | 折让原因 |
| `createdAt` | `string` | 是 | 开立时间（ISO 8601） |
| `fiscalAllowanceNumber` | `string,null` | 否 | 折让证明单号码；没有为空 |
| `status` | `string,null` | 否 | ACTIVE / VOIDED（作废的折让不再计入累计折让） |

### BuyerInvoiceLine

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `lineNo` | `number` | 是 | 行号，从 1 起 |
| `name` | `string` | 是 | 品名（开立当下冻结） |
| `quantity` | `number,string` | 是 | 数量（保留小数精度） |
| `unit` | `string,null` | 否 | 单位；没有为空 |
| `unitPriceMinor` | `number` | 是 | 含税单价（最小货币单位） |
| `amountMinor` | `number` | 是 | 含税金额（最小货币单位） |
| `taxType` | `string,null` | 否 | 课税别：TAXABLE 应税 / ZERO 零税率 / EXEMPT 免税 |

### BuyerInvoicePage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`BuyerInvoice`](#buyerinvoice)\[\] | 是 | 本页发票，开立时间倒序 |
| `total` | `number` | 是 | 总条数 |
| `page` | `number` | 是 | 页码，从 1 起 |
| `size` | `number` | 是 | 每页条数 |

### BuyerInvoiceStatus

REVOKING 注销中 / REVOKED 已注销（商家注销后可同号重开一张新票）

枚举取值：

- `ISSUED`
- `VOIDED`
- `REVOKING`
- `REVOKED`

### BuyerPointsAccount

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 积分名称 |
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `market` | `string` | 是 | 市场代码 |
| `currency` | `string` | 是 | ISO 货币代码 |
| `status` | [`BuyerPointsAccountStatus`](#buyerpointsaccountstatus) | 是 | 服务端业务状态 |
| `earningPaused` | `boolean` | 否 | 仅暂停新增赠送，不代表禁止已有余额抵扣 |
| `balance` | `number` | 是 | 可用积分余额 |
| `pendingBalance` | `number` | 是 | 待激活积分余额 |
| `heldBalance` | `number` | 是 | 当前占用积分余额 |
| `ratePoints` | `number` | 是 | 换算比例的积分数量 |
| `rateMinor` | `number` | 是 | 换算比例的最小货币单位数量 |
| `deductRatioBp` | `number` | 是 | 最大抵扣比例，万分比 |
| `idleDays` | `number` | 是 | 账户无活动失效天数 |
| `frozen` | `boolean` | 是 | 是否冻结该账户新增使用 |
| `expireAt` | `number,null` | 是 | 服务端计算的过期时间，Unix 毫秒；无则为空 |

### BuyerPointsAccountStatus

BuyerPointsAccount 的 status 取值域，按服务端契约校验。

枚举取值：

- `DRAFT`
- `ACTIVE`
- `DRAINING`
- `RETIRED`

### BuyerPointsEntry

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `voucherNo` | `string,null` | 否 | Internal accounting voucher identifier used for authorized ledger references. |
| `voucherDocumentNo` | `string,null` | 否 | Human-facing accounting voucher number; absent for historical unmapped vouchers. |
| `direction` | `string,null` | 否 | Accounting direction of the posted points entry. |
| `businessRef` | `string,null` | 否 | Original business operation reference associated with the posted points entry. |
| `orderNo` | `string,null` | 否 | Parent order identifier for the reward inspection. |
| `entryNo` | `string` | 是 | 不可变积分分录编号 |
| `bucket` | [`BuyerPointsEntryBucket`](#buyerpointsentrybucket) | 是 | 积分账本或资金池分桶 |
| `points` | `number` | 是 | 积分数量 |
| `balanceAfter` | `number` | 是 | 该分录完成后的账本余额 |
| `at` | `number` | 是 | 服务端事件时间，Unix 毫秒 |

### BuyerPointsEntryBucket

BuyerPointsEntry 的 bucket 取值域，按服务端契约校验。

枚举取值：

- `AVAILABLE`
- `PENDING`
- `HELD`
- `REFUND_RESERVED`

### BuyerPointsEntryPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | [`BuyerPointsEntry`](#buyerpointsentry)\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标 |
| `hasMore` | `boolean` | 是 | 是否还有后续记录 |

### CardSpec

卡券属性（CARD）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `faceValueMinor` | `number` | 否 | 储值卡面值（最小货币单位）；次卡为空 |
| `timesTotal` | `number` | 否 | 次卡总次数；储值卡为空 |
| `validDays` | `number` | 是 | 有效期天数 |

### CartAddReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号。购物车按 SKU 去重，同商品不同规格是两行 |
| `qty` | `number` | 是 | 加购件数，正整数 |
| `storeNo` | `string` | 否 | 买家正在逛的那家店（2026-09-30 门店化口径）。 **只用于这一刻的库存校验，不落库** —— 购物车行上没有门店， 下单时由后端自行落店（它判「在架 ∧ 有货」）。 不带 = 没有门店上下文（从首页那类跨店目录加的购），按主体口径判。 |

### CartItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号。购物车按 SKU 去重，不是按商品 |
| `title` | `string` | 是 | 商品标题快照 |
| `cover` | `string` | 是 | 封面图快照 |
| `spec` | `string` | 是 | 规格文案快照 |
| `price` | `number` | 是 | 加购时的单价（最小货币单位）。结算时以服务端最新价为准，不一致会提示 |
| `qty` | `number` | 是 | 数量 |
| `type` | [`CategoryType`](#categorytype) | 是 | 商品形态 |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 用户选定的履约方式。跨履约方式的商品结算时会拆单 |
| `merchantNo` | `string` | 是 | 所属商家。**后端 `CartItemVO` 一直在发这两个字段，是这里此前没声明**—— 于是数据到了端上就被丢掉，购物车只能按履约方式分组，店名一个字都显示不出来。 后果不是「少个标签」：用户从头到尾看到「一单」，提交后拿到的是按商家拆出的 N 笔子订单（`ord_sub_order`）。见 TDD-购物车商家可见。 |
| `merchantName` | `string` | 是 | 商家名。**购物车按它分组** —— 一车东西来自几家店， 结算时会拆成几笔子订单，分组是把这件事提前说清楚（见 TDD-购物车商家可见）。 |
| `invalid` | `boolean` | 否 | 失效（已下架 / 已删除）。**为真即不可勾选结算**，端上放进失效区。 ⚠️ **这里此前叫 `invalidReason?: string`，而后端从来没有发过那个名字** —— 后端 `CartItemVO` 发的一直是 `invalid: boolean`。同物异名的后果不是「少个字段」： 端上按 `!invalidReason` 判有效，于是**已下架的商品在购物车里完全正常**， 能勾能结算，一直到下单那一刻才被后端拒。 <p>不反过来让后端发那句中文原因：那是要显示给用户的话，而这个 app 有三门语言。 端上拿 `invalid` 与  {@link  available }  两个事实自己组装本地化文案， i18n 守卫也才管得着它。见 TDD-购物车与下单优化 §3.6。 |
| `available` | `number` | 否 | 可售库存。`0` = 售罄。 ⚠️ **缺省表示「后端没给」，不是 0** —— 旧版本后端与 mock 都可能不发。 每一处都要按「空 = 不设上限」处理；默认成 0 的后果是整车一件都加不了， 而且只在没带这个字段的环境里才出现。 |
| `invalidReason` | `string` | 否 | 失效原因**码**（不是文案）：`"OFF_SHELF" \| "ACTIVITY_ENDED" \| "SOLD_OUT"`，可售时缺省。 ⚠️ 和上面 `invalidReason?: string` 那段旧坑**不是一回事**：这里是一个**枚举码**， 端上 switch 到 i18n 词条，后端**不发中文**（见  {@link  invalid }  注释）。 它是 `invalid`/`available` 之上更细的一层：有它就按它出文案（能分出「活动结束」）， 没有（老后端）就回落到 `invalid`/`available` 的两分法。 |
| `storeNo` | `string,null` | 否 | 所属门店（ADR-031：商品只属于一家门店，子单按门店拆）。同主体两家店的货在购物车、 结算页里各成一段，段头显示店名。老数据为空，回落主体。 |
| `storeName` | `string,null` | 否 | 所属门店的店名：购物车段头显示它（同主体两家店才分得开）；老数据为空，回落商家名 |
| `giftQty` | `number` | 否 | 买赠自动带出的赠品件数（不计价） |
| `giftLabel` | `string` | 否 | 赠品说明，如「买 2 送 1」 |

### CartRemoveReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNos` | `string`\[\] | 是 | 要删除的 SKU 列表。批量是因为购物车支持多选删除 |

### CartUpdateReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 要改的 SKU |
| `qty` | `number` | 是 | 改后的件数。传 0 等同于删除该行 |

### CategoryType

枚举取值：

- `NORMAL`
- `FRESH`
- `SERVICE`
- `VIRTUAL`
- `CARD`

### CheckoutCapability

结算页的<b>能力提示</b>：这一车货能不能开票、能用哪些支付方式、额度还够不够。 <p>与  {@link  OrderPreview }  分开是有意的：preview 回答「多少钱」， 这个回答「付得了吗、票拿得到吗」。 <p>三件事一起给，是因为它们的共同后果都是<b>付款那一刻才炸</b>—— 小微没有 H5/App 支付方式（混合购物车整单付不了）、小微不能开票 （买完才发现补救不了）、额度用尽（通道直接拒收）。 每一条单独看都像偶发故障，放在一起看才是同一件事： 平台放弱主体进来了，而结算页还没告诉买家这意味着什么。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pointsEnabled` | `boolean` | 否 | 一期固定关闭；旧接口缺字段也按关闭处理。 |
| `usablePayMethods` | `string`\[\] \| `null` | 是 | 整单可用的支付方式 = <b>各商家支持集合的交集</b>。 交集而非并集：一笔支付覆盖整单，有一家不支持就用不了。 <b>空数组 = 这一车货没有任何方式能付</b>，端上要拦在结算页 —— 让他点下去只会得到一个说不清原因的「支付失败」。 <b>null = 未配置</b>（一个商家都还没进件完）——端上<b>不要拦</b>。 两者混成空数组的话，一个完全正常的订单会被拦死。 |
| `anyNotInvoiceCapable` | `boolean` | 是 | 车里有商家开不了票。**必须在付款前告诉用户**：买完才发现，平台补救不了 |
| `merchants` | [`MerchantCapability`](#merchantcapability)\[\] | 是 | 逐商家的能力，端上据此在对应的商家分组上打标 |
| `usablePayModes` | `string`\[\] | 是 | 整单可用的**支付方式**（`PAY_MODE`：ONLINE / OFFLINE）。 ⚠️ **与 `usablePayMethods` 是两根轴，别混**：那个是**通道** （WECHAT / ALIPAY / H5…），这个是**线上付还是当面付**。 一笔订单要同时确定两者。 同样取交集（一笔支付覆盖整单）。**ONLINE 永远在里面**， 所以不会是空集，也就不需要 `null` 那一档 —— 与 `usablePayMethods` 的取舍不同，因为那边真的可能「没配过」。 |

### CheckoutOffers

下单页的优惠选项（后端 `OrderVO.Offers`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchants` | [`MerchantOffers`](#merchantoffers)\[\] | 是 | 有活动可选的那几家店 |
| `suggestedChoices` | [`ActivityChoice`](#activitychoice)\[\] | 是 | 最省组合里每家店参加哪个活动（或 `ACTIVITY_NONE`） |
| `suggestedCouponNo` | `string,null` | 否 | 最省组合用哪张券（用户持有的那张的号）；null = 不用券更省 |
| `suggestedDiscountMinor` | `number` | 是 | 最省组合一共减多少（活动 + 券，不含积分） |

### ChooseQuoteReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 是 | 选定的报价。**选定即锁价**，此后下单一律用快照价（ADR-003） |

### Community

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | 社区单号 |
| `name` | `string` | 是 | 社区名（小区名） |
| `address` | `string` | 是 | 社区地址 |
| `cityCode` | `string` | 是 | 所属城市。全市范围的商家靠它判定可达 |
| `regionCode` | `string` | 否 | 所属街道/镇（9 位区划码）。商家框范围时「按街道看聚落」靠它 —— 不下发的话端上只能拿到一锅平铺清单，街道视图无从分组。 |
| `kind` | `string` | 否 | `ESTATE` 小区 / `VILLAGE` 村 / `BUILDING` 楼栋（写字楼）。 **不再只是展示标签**：`BUILDING` 这一档参与匹配 —— 定位到最内层聚落时 「层级优先于距离」，站在楼门口时隔壁小区的中心可能比本楼中心更近， 按距离取会把「我在 3 幢」判成「我在隔壁小区」，而两者的商品池不同。 |
| `parentNo` | `string,null` | 否 | 所属聚落（楼栋 → 小区/园区）。**为空 = 顶层聚落**，直接挂 `regionCode`。 只做两层：园区 › 楼 › 单元 › 户会没完没了，而单元和户不是服务单位 —— 没有商家按单元框范围，它们属于收货地址的门牌号。 |
| `distance` | `number` | 是 | 米 |
| `pickups` | [`Pickup`](#pickup)\[\] | 是 | 本社区可用的自提点 |
| `originCode` | `string,null` | 否 | 官方村码，只有 `kind=VILLAGE` 且经官方名录开通的才有。**`regionCode` 是它挂的 街道/镇，不是它自己** —— 经营范围选择器再往下钻一层要用这个码，不能用 regionCode， 否则「牛杜村」会被当成「牛杜镇」去下钻。 |
| `originName` | `string,null` | 否 | `originCode` 对应的原始官方名（「景滑村委会」，未清理）——仅供展示/追溯， 判「是不是村委会」不要解析它，用下面的 `rural` 字段（服务端存的，不是端上猜的）。 |
| `rural` | `boolean` | 否 | 是不是村委会（`sys_region.rural`，经 origin_code 反查）。只对 kind=VILLAGE 有意义： 村委会到此为止、不再下钻；居委会/社区还能再挑具体小区。 |
| `latE6` | `number,null` | 否 | 官方村名录批量补录过的坐标，可能为空 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |

### Coupon

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `couponNo` | `string` | 是 | 券单号 |
| `title` | `string` | 是 | 券名，如「满 50 减 5」 |
| `type` | [`CouponType`](#coupontype) | 是 | 类型 |
| `faceMinor` | `number` | 是 | 满减面额（最小货币单位）。`DISCOUNT` 券为 0 |
| `discountRate` | `number` | 是 | 折扣**万分比**，8500 = 八五折。`FULL_CUT` 券为 0 |
| `thresholdMinor` | `number` | 是 | 使用门槛（最小货币单位）。0 表示无门槛 |
| `maxDiscountMinor` | `number` | 是 | 折扣券封顶（最小货币单位）。仅 `DISCOUNT` 有意义 |
| `funder` | [`CouponFunder`](#couponfunder) | 是 | 谁出这笔钱：平台 / 商家。**结算口径不同** |
| `merchantNo` | `string` | 是 | 商家券的归属商家；平台券为空 |
| `startAt` | `number` | 是 | 可领取/可用的时间窗 |
| `endAt` | `number` | 是 | 结束时刻（毫秒） |
| `remain` | `number` | 是 | 剩余可领数量 |
| `received` | `boolean` | 是 | 当前用户是否已领取。列表页据此显示「领取」还是「去使用」 |
| `status` | [`CouponStatus`](#couponstatus) | 是 | 状态 |
| `scopeDesc` | `string` | 是 | 适用范围文案，如「仅限张记粮油店」。展示用，实际校验在服务端 |

### CouponBestResult

最优券试算的结果（`POST /mp/coupon/best`）。 <p>**不可用的券也在里面**，带原因 —— 「为什么我的券用不了」是券功能最大的客诉来源， 而把它们从列表里滤掉，用户看到的是「券丢了」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bestUserCouponNo` | `string,null` | 否 | 最划算的那张（端上默认选它）。没有可用券时为空 |
| `discountMinor` | `number` | 是 | 选最优那张能省多少（最小货币单位） |
| `usable` | [`UserCoupon`](#usercoupon)\[\] | 是 | 这一单能用的 |
| `unusable` | `object`（见下）\[\] | 是 | 用不了的，以及为什么 |

`unusable[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | — |
| `reason` | `string` | 是 | 后端给的中文原句。**端上只在拿不到 `code` 时回落显示它** —— 它是硬编码中文，且门槛那句以「分」为单位（「还差 2000 分」）。 |
| `code` | `string,null` | 否 | BELOW_THRESHOLD / EXPIRED / NOT_STARTED。老后端没有这个字段 |
| `gapMinor` | `number,null` | 否 | 差多少（最小货币单位）。只有 BELOW_THRESHOLD 有值 |

### CouponFunder

券的出资方。决定这张券的钱最后从谁账上扣 —— 平台券走平台预算，商家券从结算里扣

枚举取值：

- `PLATFORM`
- `MERCHANT`

### CouponStatus

券状态。与后端 `MktCoupon` 一致；平台列表要靠它筛出被停的券

枚举取值：

- `ACTIVE`
- `PAUSED`
- `ENDED`

### CouponType

券类型。与后端 `MktCoupon` 的常量逐字一致

枚举取值：

- `FULL_CUT`
- `DISCOUNT`

### CreateGroupBuyReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 要开团的商品，必须是已上架商品 |
| `pickupNo` | `string` | 是 | 成团的自提点 |
| `neighbor` | `object`（见下） | 否 | 邻里自提：送到我家（ADR-005）。只能是发起人自己家，不能指定别人家 |

`neighbor` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `toMyHome` | `boolean` | 是 | — |
| `address` | `string` | 是 | — |
| `timeSlot` | `string` | 是 | — |

### CreateOrderReqBody

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | `object`（见下）\[\] | 是 | 下单行。跨商家时服务端**拆成多笔子订单**，共享一个 payGroupNo（E3） |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式。决定下面 pickupNo / addressId / appointmentAt 哪个必填 |
| `pickupNo` | `string` | 否 | PICKUP 必填：自提点单号 |
| `addressId` | `string` | 否 | EXPRESS / 自送必填：收货地址。下单时地址整体**快照**进订单 |
| `couponNo` | `string` | 否 | 使用的优惠券 |
| `usePoints` | `number` | 否 | 使用的积分数。服务端按抵扣上限与账户余额截断，端上传的只是意愿 |
| `remark` | `string` | 否 | 买家留言 |
| `groupNo` | `string` | 否 | 参团：团号。按团价收，付款成功才算成员（TDD-营销域-详细设计 §1.4）。与 openGroup 二选一 |
| `openGroup` | `boolean` | 否 | 开团：按这件货在跑的拼团活动开一个新团，下单人即发起人 |
| `activityChoices` | [`ActivityChoice`](#activitychoice)\[\] | 否 | 对活动的选择（优惠券全链路梳理 批 2）：每家店参加哪个活动，或 `ACTIVITY_NONE`（不参加）。 不传 = 全部按最优；选的那个此刻不成立时后端回 40035，不会偷偷换成别的 |
| `storeChoices` | [`StoreChoice`](#storechoice)\[\] | 否 | 这个主体我在逛哪家店（TDD-C端门店化与门店门户 §2.7）：在 B 店门户里挑的货由 B 店履约。 不传 = 与改造前相同；指定的店暂停营业时回 20008 |
| `addressChoices` | `object`（见下）\[\] | 否 | 逐商家覆盖收货地址（TDD-多地址下单）：不出现 = 全部用 addressId |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `payMode` | `string` | 否 | 支付方式（`PAY_MODE`）。**不传按 ONLINE** —— 存量端上没有这个字段， 不能因为补了它就让老版本下不了单。 能不能选 OFFLINE 由 `orderCapability` 的 `usablePayModes` 说了算， 而后端在 create 里会**再判一次**：端上不该是唯一的闸。 |
| `appointmentSlotNo` | `string` | 否 | APPOINTMENT：选定的**预约时段**。这家店开了时段就必填 —— 没开则忽略，走 `appointmentAt` 那条旧路（兼容期）。 |
| `idempotencyKey` | `string` | 是 | 幂等 key，防重复提交 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号 |
| `qty` | `number` | 是 | 件数 |

`addressChoices[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | — |
| `addressId` | `string` | 是 | — |
| `storeNo` | `string` | 否 | — |

### CreateRequestReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 需求所属的自提点/小区 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。发起时**商品还不存在** |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途，供商家判断能不能接 |
| `expectQty` | `number` | 是 | 期望数量 |
| `budgetMinor` | `number` | 否 | 心理价位（最小货币单位），可不填。填了商家报价更有的放矢 |

### CreateReviewReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | 被评价的订单。**必须是已完成订单**，且一单一评 |
| `goodsNo` | `string` | 是 | 被评价的商品。一单多商品时逐个评 |
| `rating` | `number` | 是 | 总分，1–5 整数 |
| `content` | `string` | 是 | 评价正文 |
| `images` | `string`\[\] | 是 | 评价图 URL 列表，可为空数组 |
| `scores` | [`ReviewScores`](#reviewscores) | 否 | 三维分（商品 / 履约 / 服务）。**可选** —— 老客户端只给总分。 评价页一直在发这个字段，但类型里漏了它，于是它是**悄悄漏出去的**： `satisfies` 检查不到、OpenAPI 里没有、后端也就无从知道要收。 是 wire-alignment 守卫在后端实现时把它抓出来的。 |

### CurrencyCode

枚举取值：

- `CNY`
- `USD`
- `AED`

### DiscountKind

这笔优惠是活动给的还是券给的。 **具名而不是内联联合**：内联的枚举对登记表与对账工具都不可见，改名必漏 （packages/shared 的枚举登记闸门拦的就是这条）。

枚举取值：

- `ACTIVITY`
- `COUPON`

### DiscountLine

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | [`DiscountKind`](#discountkind) | 是 | ACTIVITY（活动）/ COUPON（券） |
| `name` | `string` | 是 | 给人看的名字：活动名、券名。后端取不到名字时整条不下发，所以这里必有值 |
| `amountMinor` | `number` | 是 | 这一条减了多少（最小货币单位，正数） |
| `funder` | [`CouponFunder`](#couponfunder) \| `null` | 否 | 谁出的钱：本店让利 / 平台补贴（批 3）。**只有订单详情给**，预览为空。 B 端详情据此写出来 —— 商家对账要知道这 ¥5 是他让的还是平台补的 |

### Exclude_StoredValueType_ALL

枚举取值：

- `RECHARGE`
- `REDEMPTION`
- `REFUND`

### FrequentItem

常买清单的一行（C-ST-02）。按购买频次排序，不是按时间

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号。常买是按 SKU 记的 —— 买惯了 5 斤装的人不想要 10 斤装 |
| `title` | `string` | 是 | 商品标题 |
| `cover` | `string` | 是 | 封面图 |
| `spec` | `string` | 是 | 规格文案 |
| `price` | `number` | 是 | 当前价（可能已与上次购买时不同） |
| `lastPrice` | `number` | 是 | 上次买的价，用于「涨价了」提示 |
| `times` | `number` | 是 | 买过几次。列表按它排序，不是按时间 |
| `lastAt` | `number` | 是 | 上次购买时间 |
| `invalid` | `boolean` | 否 | 已下架/无库存 —— 一键再来一单时要显式标出，不能静默丢掉 |

### FulfillStage

履约进度五档（与后端 FulfillStage 同名同义）

枚举取值：

- `NOT_PREPARED`
- `PREPARING`
- `LABELED`
- `SHIPPED`
- `RECEIVED`

### FulfillmentType

枚举取值：

- `STORE_PICKUP`
- `NEIGHBOR_PICKUP`
- `MERCHANT_DELIVERY`
- `EXPRESS`
- `STORE_VERIFY`
- `APPOINTMENT`
- `INSTANT`

### Goods

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `saleScope` | [`SaleScope`](#salescope) \| `null` | 否 | 销售范围。**只有商品详情 `/mp/goods/{no}` 下发，列表恒空** —— 列表一屏几十行，每行再查一次范围就是 N+1，而买家是点进详情才问「送到我这儿吗」。 空（缺省）或 `!unlimited && !areaNames.length` → **整行不渲染**。 |
| `storeOnSale` | `boolean,null` | 否 | <b>本店</b>上不上架（多门店，B 端列表下发）。 ⚠️ **`null` / 缺省 = 未按店管理**（跟随主体级 `onSale`），**不是「未上架」**。 上下架早就按门店落行了，而主体的 `onSale` 是「任一门店在售就为真」的总闸 —— 只看它的话，A 店下架完那件货还写着「在售」，店长会以为没点上。 |
| `goodsNo` | `string` | 是 | 商品单号 |
| `title` | `string` | 是 | 商品标题 |
| `subtitle` | `string` | 是 | 副标题/卖点一句话 |
| `cover` | `string` | 是 | 封面图 URL。列表页用这一张 |
| `images` | `string`\[\] | 是 | 详情轮播图 URL 列表 |
| `detailImages` | `string`\[\] | 否 | 图文详情区的长图，按顺序全宽竖排。 **与 `images` 分开**：轮播是详情页顶部的方图、可左右滑；这些是正文下方的长图、 竖着一张接一张。合成一个数组之后端上只能靠宽高比猜哪几张该轮播 —— 猜错就是 一张 1:3 的长图被塞进方形轮播里。 |
| `params` | [`GoodsParam`](#goodsparam)\[\] | 否 | **商品参数**（产地 / 保质期 / 材质…）—— 规格库里 `usage_type=PROP` 的那批。 <p>与 `specGroups` 形状相近、语义相反：那个的每一项都会进笛卡尔积生成 SKU， 这个一项也不进。买家不用挑，只是看；筛选靠 `code` / `valueNo`。 |
| `type` | [`CategoryType`](#categorytype) | 是 | 商品形态，与所属类目的 type 一致。决定详情页用哪套字段 |
| `categoryNo` | `string` | 是 | 所属类目 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 所属商家 —— 商品与服务都要展示商家信息 |
| `store` | [`GoodsStoreBrief`](#goodsstorebrief) | 否 | **提供这件货的门店**（V367 之后的门店化口径，2026-09-30）。 <p>C 端展示的单位是门店不是主体：一个主体名下可以有好几家店， 落款印 `merchant.name` 的话，线上那家四店主体在商品流里全都显示 「虹选科技有限公司」。**有它就显示它，没有才退回主体名。** <p>取的是「会履约的那家」（后端与下单落店同序），所以显示与履约不会各说各话。 <p>空的三种情况：按主体号查目录（没有社区上下文）、池行没有门店号、老后端。 三种都退回主体名，与门店化之前逐字相同。 |
| `rating` | `number` | 否 | 本商品的评分与评价数（区别于商家整体评分） |
| `ratingCount` | `number` | 否 | 本商品的评价条数 |
| `price` | `number` | 是 | 展示价（最小货币单位），取各 SKU 最低价 |
| `originPrice` | `number` | 否 | 划线价（最小货币单位） |
| `fulfillments` | [`FulfillmentType`](#fulfillmenttype)\[\] | 是 | 支持的履约方式。**数组**：同一商品可以既自提又快递，下单时由用户选 |
| `specGroups` | [`SpecGroup`](#specgroup)\[\] | 是 | 规格维度定义；单规格商品也有一组 |
| `skus` | [`Sku`](#sku)\[\] | 是 | SKU 列表。单规格商品也有且仅有一条 |
| `sales` | `number` | 是 | 累计销量，展示用 |
| `cutoffAt` | `number` | 否 | FRESH：预售截单时间戳 |
| `arrivalDesc` | `string` | 否 | FRESH：预计到货描述 |
| `weighed` | `boolean` | 否 | FRESH：是否按实称多退少补 |
| `origin` | `string` | 否 | FRESH：产地 |
| `durationMin` | `number` | 否 | SERVICE：服务时长（分钟） |
| `durationByDefinition` | `boolean,null` | 否 | SERVICE：时长归服务定义管（只在 B 端详情下发）。已发布过服务定义的服务，时长由定义发布写、 商家保存不写，编辑页显示为只读。空 = 商家可改（TDD-美业域迁移新库 §2.8 P8）。 |
| `storeName` | `string` | 否 | SERVICE：可核销门店 |
| `slots` | [`AppointmentDaySlots`](#appointmentdayslots)\[\] | 否 | SERVICE + APPOINTMENT：可预约时段。**后端未下发** |
| `card` | [`CardSpec`](#cardspec) | 否 | CARD。**后端未下发** |
| `virtual` | [`VirtualSpec`](#virtualspec) | 否 | VIRTUAL。**后端未下发** |
| `promotions` | [`Promotion`](#promotion)\[\] | 否 | 促销（一期只有买 N 送 M）。**2026-09-21 起商品详情下发**（优惠券全链路梳理 批 3）， 与下单算赠品同一个来源；列表页仍不下发。 |
| `activityTags` | [`ActivityTag`](#activitytag)\[\] | 否 | 这家店此刻满足条件就自动减的活动（批 3）。**只在商品详情下发**。 结构化给，端上自己拼「满 ¥50 减 ¥8」—— 三种语言都要用，不让后端拼中文。 |
| `services` | `string`\[\] | 否 | 服务承诺（详情页那一条短语，如「极速退款」「门店自提免运」）。**只在买家详情有值**。 下发的是**码**不是文案 —— 三语 App，下发中文等于把翻译从端上剥夺掉。 取值见 `GOODS_SERVICE`；端上遇到不认识的码直接跳过，不显示原始码。 由后端判定：「极速退款」成不成立取决于售后规则里的金额上限与总开关（运营可调）， 端上拿常量比金额就是那份 ¥50 常量的翻版。 |
| `reviewSummary` | [`ReviewSummary`](#reviewsummary) \| `null` | 否 | 评分概览（§3.3）：平均分、星级分布、有图条数、三个维度各自的平均分。 **只在买家详情有值**；随详情一起下发，省掉首屏那一行「4.6 分」的第二次请求。 |
| `groupBuy` | `object`（见下） | 否 | 商家为本商品开放的拼团档：够 minCount 人享 price。不配则本商品不能发起团 |
| `limitPerUser` | `number` | 是 | 每人限购，0 = 不限 |
| `restrictedRegions` | `string`\[\] | 否 | 限购地区（#3）：这件货**不卖到**的省级 regionCode 列表（如 `["65","54"]`）。 排除语义:默认全国可售、列表内不可售。两端都下发——B 端编辑页据此回显反选器, C 端详情据省级码解析出省名、显示「不发货地区」。空 = 全国可售。 |
| `freightTemplateNo` | `string,null` | 否 | 商品指定的运费模板（ADR-031，只在 B 端详情下发）。空 = 跟随门店 |
| `onSale` | `boolean` | 是 | 是否在售。下架后详情页仍可访问（历史订单要点得进去），但不可下单 |
| `detail` | `string` | 否 | 图文详情正文（纯文本）。空 = 商家没写 —— 端上整段不渲染， 别拿一个空白区块占着详情页。 |
| `status` | [`GoodsStatus`](#goodsstatus) | 否 | 状态 |
| `auditReason` | `string` | 否 | 最近一次驳回 / 平台强制下架的原因（**只在商家侧与运营端下发，C 端恒空**）。 **没有它，商家面对 `REJECTED` 只能猜要改什么** —— 审计日志只有运营看得到。 平台强制下架时后端会带「平台强制下架」前缀，商家据此知道是自己被驳 还是被平台下的。过审时清空。 ⚠️ 后端 `GoodsVO` 一直在发它，`MerchantGoodsService` 的注释甚至写着 「它会出现在商家 B 端（`auditReason`）」—— 而端上从没声明这个字段。 那句注释描述的是一件**从未发生过**的事。 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 否 | 三语标题原文，**只有商家侧 `/biz/goods/{no}` 下发**。 编辑页按语言逐格填，而保存是整份覆盖 —— 拿不到原文就只能回填当前那一格， 于是用中文改一次，英文与阿语就被清空了。**这个故障不报错**： C 端缺译文时回落中文，看起来一切正常。 |
| `subtitleI18n` | [`Record_string_string`](#record_string_string) | 否 | 三语副标题原文，同 `titleI18n` |
| `stdNo` | `string` | 否 | 引用的平台标准品；空 = 自建品。**只有商家侧与运营端下发，C 端恒空。** <p>必须下发：编辑页保存是整份覆盖，拿不到它就等于 **打开编辑页再保存一次就自动脱离了标准品** —— 商品从此不再被收敛， 而界面上没有任何变化。与 `titleI18n` / `priceByMarket` 是同一个形状的故障。 |
| `hasDraft` | `boolean` | 否 | 有未发布的修改（双版本草稿，V279）。**只有商家侧 `/biz/goods` 下发**， C 端与运营端恒空 —— 它是商家的编辑态提示，买家与审核队列都不消费它。 <p>判据是**草稿行存在与否**，不比内容：保存的内容与线上相同时后端直接删行， 所以 true 一定意味着「发布会改变线上」。列表页据此挂「有未发布修改」徽标。 |
| `saleMode` | [`SaleMode`](#salemode) | 否 | 销售方式（V340）。两端都下发；老后端不发时按 NORMAL 理解 |
| `directBuyable` | `boolean` | 否 | **只在 C 端详情下发**：此刻能不能走普通下单（加购 / 立即购买 / 单买）。 后端算、端上不推 —— 特价、买赠、平台活动端上并不知道，自己拼就是第二个判定入口。 列表里恒空。 |
| `favorited` | `boolean` | 否 | **只在 C 端详情与「我的收藏」下发**：当前买家收藏了没有。未登录 = false，其余出口为空。 （TDD-C端商品收藏与送达判断） |
| `deliverable` | `boolean,null` | 否 | **只在 C 端详情下发**：卖不卖到请求里带的那个社区（收货地址推出来的）。 判据与首页商品池同一份。`null` / 缺省 = 没判（没传社区号）—— 端上**只在明确为 false 时**拦。 |
| `activityLive` | `boolean` | 否 | **只在 B 端列表下发**：仅活动的货此刻有没有点名它的活动在跑（含拼团）。 false 时列表写「未在活动中」—— 状态在售、顾客却找不到也买不了。正常售卖的货恒空。 |

`groupBuy` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minCount` | `number` | 是 | — |
| `price` | `number` | 是 | — |

### GoodsBatch

商品详情的社区集单块（原型 s26）。不是集单商品时接口返回 null

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 集单活动号 |
| `activityName` | `string` | 是 | 活动名，如「每日鲜果」 |
| `batchPriceMinor` | `number` | 是 | 集单价（分）。与商品详情里的现价一致 —— 现价已经按它算过了 |
| `cutoffAt` | `number` | 是 | 若此刻下单会落进的那一期的截单时刻（毫秒） |
| `pickupDate` | `string` | 是 | 提货日 YYYY-MM-DD |
| `pickupFrom` | `string,null` | 否 | 提货日几点起 HH:mm |
| `orderedQty` | `number` | 是 | 这一期已订份数（已付款且未退） |

### GoodsGroup

商品详情的拼团块（原型 s21，`GET /mp/goods/{goodsNo}/group`）。 这件货没有在跑的拼团活动时接口给 null，详情页不出「开团」按钮。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `activityNo` | `string` | 是 | 在跑的拼团活动 |
| `groupPrice` | `number` | 是 | 成团价（最小货币单位），「开团 ¥8」 |
| `minCount` | `number` | 是 | 几人成团 |
| `groupHours` | `number` | 是 | 开团后多少小时内成团 |
| `openGroups` | [`GroupBuy`](#groupbuy)\[\] | 是 | 正在拼的团，差人最少的在前，最多 3 个 |

### GoodsParam

一条商品参数。 <p>`valueNo` 是平台值池里的编号，**有它才参与筛选与跨店比较**； 量纲型（功率、净重）平台不枚举值，那时只有 `label`。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `dimNo` | `string` | 是 | 所属规格维度（`usage_type=PROP`） |
| `name` | `string` | 否 | 维度名（「产地」「保质期」）。**买家页要显示它** —— 只有 dimNo 的话详情页上是一行 `SD_ORIGIN: 本地`。 <p>存在商品身上而不是每次去规格库查：它是**下单那一刻的快照**， 与规格组同一口径 —— 商家事后把本店叫法改了，已卖出的商品不该跟着变。 |
| `valueNo` | `string` | 否 | 平台值编号。量纲型没有 |
| `code` | `string` | 否 | 平台值编码，跨店可比 |
| `label` | `string` | 是 | 展示文案 |

### GoodsStatus

商家侧商品状态。 <p><b>DRAFT 与 PENDING 是两件事</b>：草稿是「还没提交，等你」，待审是「已提交，等平台」—— 说错了商家的下一步就错了。也与 OFF_SALE（点一下就能卖）分开。

枚举取值：

- `DRAFT`
- `ON_SALE`
- `OFF_SALE`
- `PENDING`
- `REJECTED`

### GoodsStoreBrief

提供这件货的门店。只有端上要显示的两项：名字与门店号（点进门户要用）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号。点进门户（`pages/store?no=`）与带进详情/加购的就是它 |
| `storeName` | `string` | 是 | 门店名，如「虹选粮油·深圳测试店」。**不是主体名** |

### GrantType

登录方式。 · WX_MINI  小程序静默登录（只拿 openid，拿不到手机号） · WX_PHONE 小程序一键取手机号（推荐：一次授权直接拿到号，省掉短信） · WX_OPEN  App 微信开放平台 · APPLE    Apple 登录（iOS 上架硬要求） · PHONE_OTP 手机号 + 短信验证码（全端兜底，也是商家账号的主标识） · PASSWORD  手机号 + 密码（**只有 B 端有**）。商家一天开好几次 App，   每次等一条短信是实打实的摩擦；而它与其它方式最本质的差别是**不建户** ——   能用密码登录的前提是他已经设过密码，而设密码本身要先登录。

枚举取值：

- `WX_MINI`
- `WX_PHONE`
- `WX_OPEN`
- `PHONE_OTP`
- `APPLE`
- `PASSWORD`

### GroupBuy

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `groupNo` | `string` | 是 | 团单号 |
| `status` | [`GroupBuyStatus`](#groupbuystatus) | 是 | 团的状态 |
| `goodsNo` | `string` | 是 | 开团的商品 |
| `title` | `string` | 是 | 商品标题快照 |
| `cover` | `string` | 是 | 商品封面快照 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 供货商家 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | ★ 成团范围：**成团单位是自提点**，拼的是一车送到一个点的成本 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `basePrice` | `number` | 是 | 不成团时的价格（降级发货用此价） |
| `groupPrice` | `number` | 是 | 成团价 |
| `minCount` | `number` | 是 | 成团所需人数 |
| `joinedCount` | `number` | 是 | 已参团人数 |
| `reached` | `boolean` | 是 | 已成团 |
| `need` | `number` | 是 | 还差几人 |
| `expireAt` | `number` | 是 | 截止时间：发起后 validHours 与商品截单时间取更早 |
| `members` | `object`（见下）\[\] | 是 | 已参团的邻居，展示用。 **没有件数**：参团是一人一份 —— 成团判断、「还差 N 人」的文案、`joinedCount` 全部按人算，库里也没存过件数。这里原先有个 `qty`，页面照着渲染 `×{qty}`， 而它从来没有值。 |
| `joined` | `boolean` | 是 | 当前用户是否已参团 |
| `neighborPickup` | [`PickupPoint`](#pickuppoint) | 否 | 邻里自提点（C-GB-06）：发起人勾选「送到我家」时有值。 参团者在这里取货，发起人负责签收与逐单核销 —— **零报酬**（ADR-005 §3）。 |
| `isOwner` | `boolean` | 否 | 我是不是这个团的发起人 —— 决定是否显示轻核销入口 |
| `activityNo` | `string,null` | 否 | 开团时依据的拼团活动。存量团为空 |
| `activityName` | `string,null` | 否 | 活动名（团详情「活动」那一行）。存量团为空 |
| `myOrderNo` | `string,null` | 否 | 当前买家在这个团里的那一单（子单号）。没参团 / 未登录为空。 团页「查看订单」、我的拼团靠它（TDD-C端拼团买家流程） |

`members[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |

### GroupBuyStatus

商家团 / 邻里团的状态。**与库 `mkt_group_buy.status` 逐字一致**。 契约上原先没有这个字段，端上只能拿 `reached` 判断 —— 而**平台中止的团 人数可能已经够了**，只看 reached 会把一个已经作废的团显示成正常可参的团。

枚举取值：

- `PENDING`
- `OPEN`
- `FORMED`
- `FAILED`

### GroupRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `chosenQuote` | [`Quote`](#quote) \| `null` | 否 | 已选中的商家报价；未选中时为空 |
| `requestNo` | `string` | 是 | 求团需求单号 |
| `ownerId` | `string` | 是 | 求团发起人用户号；服务端用于区分发起人与参与邻居。 |
| `initiatorNickname` | `string` | 是 | 发起人昵称 |
| `initiatorAvatar` | `string` | 是 | 发起人头像 |
| `pickupNo` | `string` | 是 | 需求的范围仍是自提点/小区 —— 邻里的意义就在于此 |
| `pickupName` | `string` | 是 | 自提点名称快照 |
| `title` | `string` | 是 | 需求标题，如「想团儿童床垫」。**此时商品还不存在**，只有这句话 |
| `desc` | `string` | 是 | 需求详述：尺寸、材质、用途等，供商家判断能不能接 |
| `images` | `string`\[\] | 是 | 参考图。发起人拍的样图或截图 |
| `expectQty` | `number` | 是 | 发起人期望的数量 |
| `budgetMinor` | `number` | 否 | 心理价位（可不填） |
| `status` | [`GroupRequestStatus`](#grouprequeststatus) | 是 | 需求单状态 |
| `interestedCount` | `number` | 是 | 表达意向的邻居数（含发起人）—— 不是订单数 |
| `interested` | `boolean` | 是 | 当前用户是否已 +1。决定按钮显示「我也要」还是「已加入」 |
| `neighbours` | `object`（见下）\[\] | 是 | +1 的邻居头像墙。只取前若干个用于展示，不是全量 |
| `quotes` | [`Quote`](#quote)\[\] | 是 | 收到的报价。一个需求单可多家报价，由发起人挑 |
| `createdAt` | `number` | 是 | 发起时间 |
| `expireAt` | `number` | 是 | 需求单过期时间。过期即 EXPIRED，不再接受报价 |
| `groupNo` | `string` | 否 | LOCKED 之后指向生成的正式团 |
| `lockedPriceMinor` | `number` | 否 | 选定的报价快照。转成正式团后下单用这个价，**不读商家当前价** —— 这是防加价最硬的一层：加价在技术上做不到，不需要审核。 |

`neighbours[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `avatar` | `string` | 是 | — |
| `nickname` | `string` | 是 | — |

### GroupRequestStatus

求团需求单的状态。**取值以库里存的为准**（`mkt_request.status`）。 这里原先是另一套词：OPEN / QUOTING / MATCHED / EXPIRED —— 与后端一个都对不上， 于是页面上 `status === "MATCHED"` 恒 false（已选定报价那一块、二次确认按钮 永远不出现），而 `status !== "MATCHED"` 恒真（锁价之后「选定」按钮仍然挂着）。 两边各写各的，谁也没报错。 枚举对账守卫当时也是绿的：它拿端上的取值去全后端的大写字面量里搜， 而 MATCHED / OPEN / EXPIRED 恰好在别的域里存在（团购、优惠券…）—— **同名异义把缺口盖住了**。词袋比对不了「这个字段的取值」。

枚举取值：

- `COLLECTING`
- `QUOTED`
- `LOCKED`
- `CONFIRMED`
- `CLOSED`

### InvoiceCarrier

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrierNo` | `string` | 是 | 载具记录号（删除、设默认用它） |
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 是 | 载具类别：3J0002 手机条码 / CQ0001 自然人凭证 |
| `carrierId` | `string` | 是 | 手机条码 `/ABC+123`，自然人凭证 `AB12345678901234` |
| `label` | `string,null` | 否 | 买家给的备注名，如「我的手机」；没给为空 |
| `isDefault` | `boolean` | 是 | 是否默认载具（结账时预先选中） |

### InvoiceCarrierType

载具类别（财政部代码）：3J0002 手机条码 / CQ0001 自然人凭证。会员载具不在这里存。

枚举取值：

- `3J0002`
- `CQ0001`

### InvoiceChoiceKind

给一张订单选的开法：一般（印证明联）/ 会员载具 / 我的载具 / 打统编 / 捐赠

枚举取值：

- `CONSUMER`
- `MEMBER`
- `CARRIER`
- `TAX_ID`
- `DONATE`

### InvoiceChoiceOutcome

每张子单各自的结果。SAVED 已记下（付款后按它开）/ ISSUED 已按新选择开立 / ALREADY_ISSUED 早开过了（要改须找商家作废重开）/ NOT_ENABLED 该商家没开通电子发票 / MEMBER_CARRIER_UNAVAILABLE 该商家没有会员载具

枚举取值：

- `SAVED`
- `ISSUED`
- `ALREADY_ISSUED`
- `NOT_ENABLED`
- `MEMBER_CARRIER_UNAVAILABLE`

### InvoiceChoiceReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | C 端主单号；一张主单可能拆成多家商家的子单，各自返回一条结果 |
| `kind` | [`InvoiceChoiceKind`](#invoicechoicekind) | 是 | 开法：CONSUMER 一般 / MEMBER 会员载具 / CARRIER 我的载具 / TAX_ID 打统编 / DONATE 捐赠 |
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 否 | kind=CARRIER 时必填：载具类别 |
| `carrierId` | `string` | 否 | kind=CARRIER 时必填：载具号码 |
| `taxId` | `string` | 否 | kind=TAX_ID 时必填：买方统一编号（8 位） |
| `name` | `string` | 否 | kind=TAX_ID 时必填：买方名称 |
| `donateCode` | `string` | 否 | kind=DONATE 时必填：爱心码（3–7 位） |

### InvoiceChoiceResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `sourceNo` | `string` | 是 | 子单号 |
| `outcome` | [`InvoiceChoiceOutcome`](#invoicechoiceoutcome) | 是 | 这张子单的结果，见 InvoiceChoiceOutcome |
| `fiscalNumber` | `string,null` | 否 | ISSUED / ALREADY_ISSUED 时的发票号码 |

### InvoiceRequest

开票申请：**平台开给消费者**的销项票。 与结算侧的采购发票（`stl_purchase_invoice`）是两回事： 那是**进项**（供应商开给平台，决定平台能不能列支成本）， 这是**销项**（平台开给消费者，决定归集资金模式成不成立）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 开票申请号 |
| `orderNo` | `string` | 是 | 按**主单**申请，不按子单 —— 消费者眼里那是一次购买，票也该是一张 |
| `titleType` | [`InvoiceTitleType`](#invoicetitletype) | 是 | `PERSONAL` 个人 / `COMPANY` 单位。单位抬头必须有税号 |
| `title` | `string` | 是 | 发票抬头 |
| `taxNo` | `string` | 否 | 单位抬头必填 |
| `email` | `string` | 是 | 电子票只能发到这里，填错就是开了也收不到 |
| `amountMinor` | `number` | 是 | 开票金额快照。**不实时读订单** —— 退款会改订单金额，已开的票不会跟着变 |
| `status` | [`InvoiceRequestStatus`](#invoicerequeststatus) | 是 | 状态 |
| `invoiceNo` | `string` | 否 | 发票号。开出来之后才有 |
| `issuedAt` | `number` | 否 | 开票时刻。空 = 还没开 |
| `rejectReason` | `string` | 否 | 驳回原因。不写原因的驳回等于让消费者再猜一遍 |
| `createdAt` | `number` | 否 | 申请时刻 |

### InvoiceRequestStatus

开票申请的状态（ADR-017 §3.4 条件 2）。 本版是**手工开票**：运营在票据系统里开完，回来回填票号。 接票据系统是第二步，届时在 `ISSUED` 之后延长状态机，不改前面的。

枚举取值：

- `REQUESTED`
- `ISSUED`
- `REJECTED`

### InvoiceTitleType

抬头类型。单位抬头必须有税号，否则对方入不了账 —— 票开出来等于白开

枚举取值：

- `PERSONAL`
- `COMPANY`

### LimitReason

与后端 `OrderVO.ItemVO.LIMIT_STOCK / LIMIT_PER_USER` 逐字一致

枚举取值：

- `STOCK`
- `PER_USER`

### LocationContext

一个坐标解析出来的位置上下文（`/mp/location/resolve`）。 **不要用 `nearbyCommunities` 的第一条代替它**：「最内层」的判据是 层级优先于距离 —— 站在楼门口时，隔壁小区的中心可能比本楼中心更近。 那是业务规则，放端上就会有三份实现，而它们迟早不一样。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `innermostNo` | `string,null` | 是 | 最内层聚落。**null 不是异常** —— 新城区一个围栏都没落进、或坐标是模糊的 |
| `innermostName` | `string,null` | 是 | 顶栏直接显示它，省端上再查一次 |
| `chainNos` | `string`\[\] | 是 | 归属链，由内到外（含 innermost）。商品池按「链上任一命中」取并集 |
| `coarse` | `boolean` | 是 | 原样回传：坐标是不是模糊定位给的。端上据此决定要不要显示距离 |
| `regionCode` | `string,null` | 是 | 所在**区县**码（6 位）。模糊定位这一级唯一站得住的结论 —— 5 公里误差落不准小区， 但落得准区。拿它当商品池的筛选条件，「位置不明」才不会等于「看全平台的货」。 **null 才是空态那一格**：连模糊定位都拒了，这时要位置，而不是列一屏买不到的东西。 |
| `regionName` | `string,null` | 是 | 「西湖区」。顶栏要说明白「当前按 XX 区在看」，只给一串码等于没说 |
| `nearestNo` | `string,null` | 是 | **没落进任何围栏时**，最近的那个已开通聚落（M6）。端上拿它当默认归属。 <p>冷启动期全市只有一两个聚落，「不在围栏里」是**常态**而不是异常， 而那时按区筛几乎总是空的 —— 首页就空着。 <p>`null` 有两种：超出上限（够不着，给了也是让人看一屏送不到的货）， 或者已经落进围栏（那时 `innermostNo` 就是答案，两个主语迟早会被选错）。 |
| `nearestName` | `string,null` | 是 | 顶栏直接显示 |
| `nearestDistanceM` | `number` | 是 | 到最近那个聚落的米数。**超上限时仍然给** —— 端上才说得出「最近的也有 80 公里」。 **算不出时是 -1**，不是 0（0 会被显示成「0 米」，那是一句假话）。 |
| `place` | [`ResolvedPlace`](#resolvedplace) \| `null` | 是 | **端上唯一要读的那个「我在哪」**。 <p>四个页面此前各拼一份地名（首页拼归属+距离+粗定位、我的页读 label、 收货地址页读归属名、选择地点页读本次 resolve）—— 四处迟早给出四个答案， 而它们不同时界面上没有任何提示。 <p>取不到时为 null，端上退回  {@link  LocationContext.regionName } ，**不编地名**。 |

### LoginReqBody

入驻申请可选的商家类型。 不用 `Extract<MerchantType, ...>` —— 生成 schema 时它的名字会变成 `Extract<MerchantType,("COMPANY"\|"INDIVIDUAL")>`，不符合 OpenAPI 的组件命名规则。 契约类型要能干净地映射成 DTO 名，所以这里写成直白的联合。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `grantType` | [`GrantType`](#granttype) | 是 | 登录方式，决定 principal / credential 各放什么 |
| `principal` | `string` | 是 | WX_MINI: wx.login code；PHONE_OTP: 手机号 |
| `credential` | `string` | 否 | PHONE_OTP: 验证码 |
| `inviterNo` | `string` | 否 | 裂变归因：邀请人 |
| `merchantNo` | `string` | 否 | 进店归因：从店铺码/店铺分享进入时带上（ADR-004 §5.4） |

### LoginResp

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。后续请求放 `Authorization: Bearer <token>` |
| `user` | [`User`](#user) | 是 | 登录用户档案 |

### MasterData

平台主数据快照（`GET /common/master-data`）。 合成一个响应而不是三条接口，是因为它们在**同一屏上被同时用到**： 「选行业 → 据此过滤可选主体 → 主体决定要不要传营业执照」。 分三次请求会出现「行业回来了、主体还没回来」的中间态， 而那个中间态里表单不知道该不该禁用某个选项。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industries` | [`MasterDataIndustry`](#masterdataindustry)\[\] | 是 | 可选行业。**决定能不能以小微主体进件**，也是 points_forced 默认值的来源 |
| `intentIndustries` | [`MasterDataIntentIndustry`](#masterdataintentindustry)\[\] | 是 | 行业的**意向口径**：`industries` 之外还带上这一期尚未开放的那几档。 两个列表量的不是同一件事。`industries` 回答「平台能不能接这类商家」—— 它挂着小微白名单与执照经营范围，进件与审核照它走。这一份回答 「商家能不能表达想做这一类」。**入驻意向那一屏要用这一份**： 一期只开了零售与生活服务两档，按前一把尺渲染的话，想开餐饮的人 只能选「线下零售」，而意向表的价值恰恰在于收集平台还接不了的那些。 |
| `subjects` | [`MasterDataSubject`](#masterdatasubject)\[\] | 是 | 可选主体类型（法律形态）。决定资质要求与结算账户形态 |
| `channels` | [`MasterDataChannel`](#masterdatachannel)\[\] | 是 | 可用支付通道与其能力位 |
| `serviceScopes` | [`ServiceScope`](#servicescope)\[\] | 是 | **这一期开放的经营范围档位**（`SERVICE_SCOPE` 的启用子集，运营在后台配）。 端上要照它渲染选项，**不要把三档写死**。写死的后果不是「多了个选项」： 一期自营模式关掉了 `PLATFORM`，而 B 端照样把「全平台发货」摆在那里， 商家点下去得到的是「当前不支持这个经营范围」—— 一个必被拒的选项， 而他无从知道自己该选什么。2026-08-11 的端到端实测撞到过。 拿到 EDI 切平台模式时运营在后台放开，端上不发版就跟着变 —— 这正是它下发而不是写死的理由。 |

### MasterDataChannel

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 通道码（`sys_pay_channel.pay_channel`），如 WECHAT |
| `name` | `string` | 是 | 展示名 |
| `enabled` | `boolean` | 是 | 通道是否可用。关掉时下单页不给这个支付方式，而不是点了才失败 |
| `payMethods` | `string`\[\] | 是 | 该通道支持的支付方式，如 JSAPI / APP / H5 |

### MasterDataIndustry

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string` | 是 | 行业码（`sys_industry.industry`），提交申请时回传的就是它 |
| `name` | `string` | 是 | 展示名。**取服务端的**，不要在端上再维护一份翻译 |
| `microAllowed` | `boolean` | 是 | 该行业能否以小微主体进件。**false 时小微选项要禁用**，不是提交后才报错 |

### MasterDataIntentIndustry

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string` | 是 | 行业码（`sys_industry.industry`） |
| `name` | `string` | 是 | 展示名。取服务端的 |
| `open` | `boolean` | 是 | 平台这一期是否已开放。 **false 时给一句「这一类还没开放，我们会先记下来」，但不要禁用、不要拦提交** —— 拦了就等于又拿准入的尺子量意向，那正是这个字段存在要解决的问题。 |

### MasterDataSubject

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `subjectType` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型码 |
| `name` | `string` | 是 | 展示名 |
| `needLicense` | `boolean` | 是 | 要不要传营业执照 |
| `industryGated` | `boolean` | 是 | 是否受行业白名单管控（小微受管，其余不受） |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 是 | 该主体默认的结算账户形态：小微打个人，其余打对公 |

### MemberCodeView

统一会员身份凭证，ISO UTC截止时间；与登录令牌不同，不代表扣款同意。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberCode` | `string` | 是 | 短期会员身份凭证，仅用于识别本人，不代表消费授权。 |
| `expiresAt` | `string` | 是 | 凭证失效时间，ISO 8601 UTC。 |

### Merchant

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 收藏列表的实际门店号，主体编号仍为 merchantNo。 |
| `merchantNo` | `string` | 是 | 商家单号。贯穿商品/订单/评价/结算，是多商家模型的主线（ADR-001） |
| `selfOperated` | `boolean` | 否 | 这单是不是**平台自营**（销售主体是平台）。 **必须显示出来 —— 电商法 §37 要求平台以显著方式区分标记自营业务， 不得误导消费者。这是法定义务，不是产品选择。** 而它同时是资金模式合法性的一部分：归集路径下平台是销售主体， 页面上却让消费者以为在跟商家交易，四流就不一致了（ADR-017 §3.4）。 ⚠️ 自营时**商家信息照常展示**（供货商、产地、门店、评分）—— 要禁的是把销售方指给商家的**表述**，不是商家信息本身。 见 `packages/shared/tests/seller-statement.test.ts` 的禁用词表。 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo URL |
| `rating` | `number` | 是 | 综合评分，0–5，保留一位小数。**0 分要配合 `ratingCount` 一起看** |
| `ratingCount` | `number` | 是 | 参与评分的评价条数 |
| `verified` | `boolean` | 是 | 是否通过资质认证 |
| `breachCount` | `number` | 是 | 选定报价后不履约的次数。>0 会在报价卡上公示 —— 事后信用替代事前审核 |
| `type` | [`MerchantType`](#merchanttype) | 是 | 商家类型：平台自营 / 企业 / 个体 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围 —— 邻里购物的核心约束：**商家是有服务半径的**。 隔壁区的生鲜店对我没有意义，它送不到我的自提点。见 SERVICE_SCOPE。 |
| `serviceCommunityNos` | `string`\[\] | 是 | 覆盖哪些社区。**仅 scope=COMMUNITY 时有意义**，其余情况忽略 |
| `serviceCityCode` | `string` | 否 | 覆盖哪个城市。**仅 scope=CITY 时有意义** |
| `distance` | `number` | 否 | 距当前社区的距离（米）。由服务端按用户当前社区算好下发，端上不自己算 |
| `salesCount` | `number` | 是 | 累计订单量（评分权重之一） |
| `goodsCount` | `number` | 是 | 在售商品数 |
| `favoriteCount` | `number` | 否 | 多少人收藏了这家店。**0 时端上不显示** —— 收藏功能上线至今线上 0 行，显示「0 人收藏」等于自曝冷启动 （与不显示成交数同一个取向，TDD-C 端裂变与商家招募 §8.2 批 2）。 |
| `address` | `string` | 否 | 店铺地址。纯线上商家可能没有 |
| `openHours` | `string` | 否 | 营业时间文案 |
| `joinedAt` | `number` | 是 | 入驻时间 |
| `tags` | `string`\[\] | 是 | 店铺标签，如「生鲜」「次日达」。展示用，不参与筛选 |
| `scores` | `object`（见下） | 是 | 分维度评分：商品/服务/时效 |

`scores` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goods` | `number` | 是 | — |
| `service` | `number` | 是 | — |
| `speed` | `number` | 是 | — |

### MerchantApplyReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 拟用店铺名 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 否 | 主体类型。个人 → 个体户 → 企业，门槛前低后高。 **选填**（2026-09-28）：C 端报名这一屏不再问它。它受行业白名单管控， 端上选错要到进件那一步才炸，而报名的人多半分不清「个人经营者」与「个体工商户」。 后端收到空时 `requireSubjectAllowedByIndustry` 直接放行（canonical == null 即 return）， 主体由运营在审核核营业执照时定。B 端代填仍然传 —— 那一侧填表的是运营自己。 |
| `contactName` | `string` | 否 | 联系人姓名。审核要打电话找人。 **选填**（2026-09-28）：C 端只问手机号 —— 拨过去自然知道是谁， 多一格输入换不来一条审核用得上的信息。后端不校验。 |
| `contactPhone` | `string` | 是 | 联系手机号 |
| `referrerPhone` | `string` | 否 | 推荐人手机号。**选填，端上一句奖励文案都不写** —— 小程序里出现「邀请商家入驻得 X 元」是拉人头 + 奖励，会被判平台型经营而整包驳。 奖励规则只在官网与企微里出现，发奖由运营按这个号人工处理 （TDD-C 端裂变与商家招募 §8.3）。 |
| `category` | `string` | 是 | 主营类目 |
| `desc` | `string` | 否 | 店铺简介。**选填**（2026-09-28）：C 端报名不问，通过后在商家版 App 里补 |
| `asPickupPoint` | `boolean` | 否 | 承接自提点：小店既是供给方也是取货点（ADR-005 type=STORE） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质。**可选**：老版本端上还在只传 `licenses`， 后端对未传该字段的请求跳过执照校验（见 `OpsServiceImpl.requireLicenseIfNeeded`）—— 校验必须晚于能满足它的 UI 上线，否则拦的不是坏商家，是所有人。 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009）。申请时可空，<b>审核通过时必须确定</b> —— 否则商家上着架却对谁都不可见，且没有任何报错。 |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区。scope=COMMUNITY 时审核通过必须非空 |
| `licenses` | `string`\[\] | 否 | 资质图片（营业执照/身份证）。**选填** —— 一期 EDI 不强制。 与下面的结算账户一样，属于**分账主体开户**而不是入驻申请本身（ADR-002）： `usr_merchant_payment` 是独立一张表、有自己的 `apply_status`，就是这个道理。 申请时能传就传，通过后在 B 端补也行 —— 逼一个还没通过审核的人先传营业执照， 只会把人挡在门外。 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户类型。真实账号由后端持有，C 端与 B 端都不回显（ADR-002 §5）。**选填**，同上 |
| `industry` | `string` | 否 | 行业（`sys_industry.industry`）。 **它决定这家店能不能以小微主体进件** —— 微信的小微白名单是按行业给的， 也是 `points_forced` 默认值的来源。 后端一直在收、库里一直有这一列，但契约没登记、端也没传， 于是 `mch_entity.industry` 恒空：进件时才发现主体类型选错了， 而那时商家已经开完店、上完架。 |
| `industryNote` | `string` | 否 | 商家**自己写的**行业（V360）。只在 `industry === "OTHER"` 时有意义 —— 选了具体行业时后端会置空，留着就是两个对不上的答案。 `sys_industry` 只有七个大类，而意向表要收的正是归不进大类的那些。 |

### MerchantApplyReviewStatus

入驻申请的审核状态。与库 `mch_entity_apply.status` 逐字一致。 ⚠️ 与  {@link  MerchantStatus } （B 端「我能不能干活」的合并视图）不是一回事。

枚举取值：

- `PENDING`
- `REVIEWING`
- `APPROVED`
- `REJECTED`

### MerchantApplyStatus

入驻申请状态（C 端查自己的进度 / 平台端审核队列共用）。 状态机：`PENDING → REVIEWING → APPROVED \| REJECTED`，`REJECTED → PENDING`（补料重提）。 **APPROVED 是终态** —— 已经建了商家、发了账号，回退没有意义。 ⚠️ 这条是**审核**生命周期，与 `Merchant` 上的**经营**状态（ACTIVE/SUSPENDED）无关： 审核发生在商家还不存在的时候，封禁发生在商家已经存在之后。混成一个枚举会让 「驳回一份申请」和「封禁一家店」共用取值，两件事迟早互相踩。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `applyNo` | `string` | 是 | 申请单号 |
| `name` | `string` | 是 | 申请时填的店铺名。**存快照** —— 后来改名不该让历史申请跟着变 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型。决定分账主体形态与所需资质（ADR-002 §4） |
| `status` | [`MerchantApplyReviewStatus`](#merchantapplyreviewstatus) | 是 | 审核状态。迁移见本类型的注释，APPROVED 为终态 |
| `rejectReason` | `string` | 否 | 驳回理由。**驳回必须写** —— 不写就等于让人猜着改 |
| `merchantNo` | `string` | 否 | 通过后生成的商家单号。未通过时为空 —— 商家在通过之前根本不存在 |
| `createdAt` | `number` | 是 | 提交时间 |
| `auditedAt` | `number` | 否 | 审核完成时间。PENDING/REVIEWING 期间为空 |
| `contactName` | `string` | 是 | 联系人姓名 |
| `contactPhone` | `string` | 是 | 联系手机号。这是申请人自己填的联系号码，**不是登录号**，不脱敏 |
| `referrerPhone` | `string` | 否 | 推荐人手机号（V353）。后端 `MerchantApplyVO` 在发，契约此前没接。 **端上不展示**：C 端报名这一屏已经不问它了（规则只在官网与企微里出现）， 声明它是为了驳回后回填不把这一格丢掉 —— 发奖靠这个号，丢了就找不到推荐人。 |
| `category` | `string` | 是 | 主营类目。C 端报名以「经营范围」的说法出现 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 否 | 期望经营范围（ADR-009） |
| `communityNos` | `string`\[\] | 否 | 期望覆盖的社区 |
| `licenses` | `string`\[\] | 否 | 已传的资质图（只有图片 URL，看不出是哪种证、什么时候过期） |
| `qualificationItems` | [`QualificationItem`](#qualificationitem)\[\] | 否 | 结构化资质（V79）：**哪张证、证件号、有效期**。 ⚠️ 这一段的标题写着「用于驳回后回填」，而此前只回填了  {@link  licenses }  ——只有图片。**证件类型、编号、有效期三项全丢**，商家重提时得逐格再填一遍， 而这正是本段注释想避免的那件事：「把补交变成重来」。 后端 `MerchantApplyVO` 一直在发它（审核台就靠它看类型与有效期）， 端上这里没声明。 |
| `industry` | `string` | 否 | 申请时选的行业。驳回回填要用它 —— 换个行业可能连主体类型都得跟着换 |
| `industryNote` | `string` | 否 | 商家自己写的行业（V360）。只在 `industry === "OTHER"` 时非空。 驳回回填与「我的意向」那一屏都要用它 —— 不带回来这一格就丢了。 |
| `asPickupPoint` | `boolean` | 否 | 是否愿意承接自提点（ADR-005）。 **只是意愿，不代表点已建立** —— 建点要谈服务费口径，一期由运营在通过后另行处理。 所以商家勾了这一项、通过后却还没看到履约台，是正常的中间状态而不是故障。 |
| `onBehalf` | `boolean` | 否 | <b>这张单是运营代填的</b>（三期）。 <p>商户首次登录时必须看到这件事 —— 否则他会发现自己名下凭空有一家店， 而资料是谁在什么时候录的无从得知。 <p>给的是布尔而不是代填人账号：他要知道的是「这不是我自己填的」， 运营的员工标识不该发给外部商户。要查是谁填的走审计日志。 |
| `agreedAt` | `number` | 否 | 本人同意《商家服务协议》的时刻（毫秒）；<b>0 / 空 = 尚未同意</b>。 <p>⚠️ 空<b>不等于</b>「他拒绝了」，也不等于「这是代填单」—— 存量单子同样是空的（协议勾选此前从没落过库，`agreed` 传到 `LoginCommand` 就断了）。要分开看  {@link  onBehalf } 。 |

### MerchantBrief

商品卡/详情上挂的商家简要信息

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 收藏列表的实际门店号，主体编号仍为 merchantNo。 |
| `merchantNo` | `string` | 是 | 商家单号。贯穿商品/订单/评价/结算，是多商家模型的主线（ADR-001） |
| `selfOperated` | `boolean` | 否 | 这单是不是**平台自营**（销售主体是平台）。 **必须显示出来 —— 电商法 §37 要求平台以显著方式区分标记自营业务， 不得误导消费者。这是法定义务，不是产品选择。** 而它同时是资金模式合法性的一部分：归集路径下平台是销售主体， 页面上却让消费者以为在跟商家交易，四流就不一致了（ADR-017 §3.4）。 ⚠️ 自营时**商家信息照常展示**（供货商、产地、门店、评分）—— 要禁的是把销售方指给商家的**表述**，不是商家信息本身。 见 `packages/shared/tests/seller-statement.test.ts` 的禁用词表。 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo URL |
| `rating` | `number` | 是 | 综合评分，0–5，保留一位小数。**0 分要配合 `ratingCount` 一起看** |
| `ratingCount` | `number` | 是 | 计入评分的评价条数。 **没有它就分不清「0 分」和「还没人评过」** —— 而这两件事对买家是相反的信号： 一家 0 分的店是被人打差评打出来的，一家没人评过的店只是新开的。 端上按 `ratingCount === 0` 显示「暂无评价」，不要显示 0 颗星。 |
| `verified` | `boolean` | 是 | 是否通过资质认证 |
| `breachCount` | `number` | 是 | 选定报价后不履约的次数。>0 会在报价卡上公示 —— 事后信用替代事前审核 |

### MerchantCapability

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 商家单号 |
| `storeNo` | `string,null` | 否 | 这一组的门店（ADR-031：子单按门店拆）；空 = 老后端 |
| `merchantName` | `string` | 是 | 商家名，展示用 |
| `invoiceCapable` | `boolean` | 是 | 能否开票 |
| `payMethods` | `string`\[\] | 是 | 该商家支持的支付方式；**空 = 未配置**（进件还没走完），不是「一种都不支持」 |
| `quotaExhausted` | `boolean` | 是 | 本期收款额度已用尽 —— 这家的货现在下不了单 |
| `quotaWouldExceed` | `boolean` | 是 | 加上本车这些货会超额 —— 还没用尽，但这一单过不去 |
| `deliveryLatE6` | `number,null` | 否 | 自送圆心的纬度（门店坐标，gcj02 ×1e6）。**可能为 null** —— 门店没在地图上标过点。 这三个字段是给结算页把**送不到的地址置灰**用的。端上判的口径必须与后端 `requireWithinDeliveryRadius` 完全一致，**包括三条放行** （地址没坐标 / 门店没坐标 / 半径 ≤ 0）：端上比后端严， 会把本来下得成的单挡在门外，而那种单用户永远查不出为什么下不了。 |
| `deliveryLngE6` | `number,null` | 否 | 自送圆心的经度（gcj02 ×1e6）。与纬度同生共死：一个为 null 就当没标过点 |
| `deliveryRadiusM` | `number,null` | 否 | 自送半径（米）。**null 或 ≤ 0 都表示「不限距离」**，一律放行 |

### MerchantOffers

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 商家号 |
| `storeNo` | `string,null` | 否 | 这一组的门店（ADR-031）。选活动按它回传；空 = 老后端，按商家号 |
| `merchantName` | `string` | 是 | 店名（一单多家店时，面板里每家店的活动前面写它） |
| `options` | `object`（见下）\[\] | 是 | 这家店命中的活动。金额 = 只参加它时减多少 |
| `chosen` | `string,null` | 否 | 这次预览用上的活动号；`ACTIVITY_NONE` = 顾客选了不参加；空 = 这次没有活动 |

`options[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `amountMinor` | `number` | 是 | — |

### MerchantSubject

枚举取值：

- `NATURAL_PERSON`
- `INDIVIDUAL`
- `ENTERPRISE`

### MerchantType

类型：`MerchantSubject`

### Message

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `messageNo` | `string` | 是 | 消息单号 |
| `type` | [`MessageType`](#messagetype) | 是 | 消息分类，决定它落在哪个 tab |
| `title` | `string` | 是 | 标题（列表页展示） |
| `body` | `string` | 是 | 正文 |
| `link` | `string` | 否 | 点进去要跳哪（订单详情/商品/团），已是完整页面路径带参 |
| `bizType` | `string,null` | 否 | B inbox projection; business action state is independent of read/unread. |
| `bizNo` | `string,null` | 否 | 关联业务单号，缺失时无业务定位 |
| `entityNo` | `string,null` | 否 | 业务所属主体，跳转前校验主体权限 |
| `storeNo` | `string,null` | 否 | 业务所属门店，跳转前校验门店权限 |
| `actionPending` | `boolean` | 否 | 是否仍需处理业务动作，与已读状态独立 |
| `read` | `boolean` | 是 | 是否已读。未读数按 type 分别统计 |
| `at` | `number` | 是 | 消息产生时间 |

### MessageType

站内消息。 三类分开是因为**用户对它们的期待完全不同**：交易类必须看到（到货了要去取）， 活动类可以错过，系统类是通知。混在一个列表里，交易消息会被活动消息淹没。

枚举取值：

- `TRADE`
- `MARKETING`
- `SYSTEM`

### MyFission

邀请有礼（`GET /mp/fission`）：当前在跑的活动 + 我自己邀到了几个。 **没有在跑的活动时后端返回 null**，端上据此整条入口不显示 —— 不给一个点进去说「暂无活动」的入口，那比没有入口更糟。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `fissionNo` | `string` | 是 | 活动号。端上只用来回传，不显示 |
| `name` | `string` | 是 | 活动名，运营配的 |
| `inviterCount` | `number` | 是 | 邀请人得几张 |
| `inviteeCount` | `number` | 是 | 被邀请人得几张 |
| `couponTitle` | `string` | 是 | 奖励券的名字。页面要说得出「得的是什么」，只说「得 1 张券」等于没说 |
| `faceMinor` | `number` | 是 | 券面值（分）；折扣券为 0 |
| `thresholdMinor` | `number` | 是 | 使用门槛（分）；0 = 无门槛 |
| `myInvited` | `number` | 是 | 我邀到的人数 |
| `myConverted` | `number` | 是 | 其中完成首单的人数。 **奖励是按首单发的**，所以这两个数要并列摆出来 —— 只给 myInvited 的话，用户会问「我邀了 3 个怎么只得 1 张」。 |

### MyMembership

「我是这家店的会员」（C 端，P7）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entityNo` | `string` | 是 | 哪家商家 |
| `entityName` | `string` | 是 | 商家名 |
| `level` | `string,null` | 否 | 会员等级 |
| `orderCount` | `number` | 是 | 累计下单数 |
| `totalSpentMinor` | `number` | 是 | 累计消费（分） |
| `reachOptOut` | `boolean` | 是 | 我关掉了这家店的消息没有。**只有本人能改** |
| `joinedAt` | `number` | 是 | 成为会员的时刻 |

### MyStoreCoupon

买家券包里<b>商家发的那一张</b>（新模型，P6）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitText` | `string` | 是 | 「减 3 元」「8.5 折」「凭券兑换」这种人话，后端拼好 |
| `entityNo` | `string,null` | 否 | 发这张券的商家 |
| `redeemMode` | `string` | 是 | `ORDER` 下单抵扣 / `STORE_CODE` 到店出示 |
| `redeemCode` | `string,null` | 否 | 到店出示的码。**只有 STORE_CODE 券有** —— 别给下单券显示码 |
| `minAmountMinor` | `number,null` | 否 | 用券门槛：订单满多少分。空 = 无门槛 |
| `timesTotal` | `number` | 是 | 一张券可核几次。次卡看这个数，普通券恒为 1 |
| `timesUsed` | `number` | 是 | 已核销次数 |
| `remaining` | `number` | 是 | 次卡还剩几次 |
| `expireAt` | `number` | 是 | 过期时刻（毫秒） |
| `status` | `string` | 是 | `UNUSED` / `USED` / `EXPIRED` / `REVOKED` |
| `usableNow` | `boolean` | 是 | 此刻能不能用。按时间窗、门槛、剩余次数实时判 —— 不落库，落了就要有人定时刷 |
| `merchantName` | `string,null` | 否 | 发券的店（原型 s24「张记粮油 · 全店」）；取不到时为空 |
| `scopeType` | `string,null` | 否 | 适用范围：`ALL` 全店 / `STORE` 指定门店 / `CATEGORY` / `GOODS` |

### Order

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human order number (OD/OS); historical unmapped rows leave it empty. |
| `payDocumentNo` | `string,null` | 否 | Core main-order summary number (OD), corresponding to payOrderNo; not a Pay attempt number. |
| `orderNo` | `string` | 是 | 订单单号 |
| `payOrderNo` | `string` | 否 | 支付单号（主单号）。后端 `OrderVO.payOrderNo` 一直在发，此前没声明。 **订单视角**下 orderNo 是子单号、这里是主单号；**支付视角**下两者相等。 按主单寻址的资源（开票）要用它 —— 拿子单号去查必然 NOT_FOUND。 |
| `paymentResolution` | [`PaymentResolution`](#paymentresolution) \| `null` | 否 | 已确认收款但订单需人工处理；存在时禁止再次付款。 |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这张（子）单由哪家门店卖、哪家门店发（ADR-031）。主单与老数据为空 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 订单状态。粗粒度；售后细节见 `afterSale` |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式，下单时锁定 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 订单行。含赠品行（`isGift`，价格为 0） |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 金额明细 |
| `verifyCode` | `string` | 否 | 自提码 / 核销码 |
| `pickupNo` | `string` | 否 | PICKUP：自提点单号 |
| `pickupName` | `string` | 否 | PICKUP：自提点名称快照 |
| `pickupDistanceM` | `number,null` | 否 | PICKUP：这个自提点离买家多远（米）。**只有确认页那一次预览有值**， 历史订单为空 —— 距离是按买家当时的坐标算的，存下来下次看又该变了。 `-1` = 点没标坐标，**不是 0**（0 会显示成「0 米」，那是一句假话）。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的。空 = 没有优惠，或这一单是老模型下的（没有那张账）。 预览与订单详情有值，列表没有 —— 列表一次几十条，逐条回查就是 N+1。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 已取消 / 已退款时，券与积分的去向（待办设计 P3）。**只在详情、只在这两个状态有值**。 从数据查，不从状态推：每一项有才给，端上有才说 —— 编一句「已为你退回」是在说一句可能不成立的话。 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.outOfRange`） |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 订单上恒为空 —— 只有预览给（见 `OrderPreview.offers`） |
| `instantRefundEligible` | `boolean,null` | 否 | 现在申请「仅退款」会不会立即退（极速退）。**只在订单详情有值**。 由后端判定：此前端上拿 `TRADE_RULES.instantRefundMaxMinor` 比金额，而那份常量是 ¥50、 后端阈值是 ¥100 —— 差了一倍；常量也表达不了规则里的另两半（总开关、下单 N 小时内）。 于是「会不会秒退」这句话在页面上说的，和在后端做的，从来不是同一个判断。 |
| `expressNo` | `string` | 否 | EXPRESS：快递单号，发货后才有 |
| `expressCompany` | `string` | 否 | EXPRESS：快递公司，微信的 `delivery_id`（见 `@shared/utils/express-companies`）。 **与 `expressNo` 成对**：微信发货信息录入两者缺一就拒。 V344 之前发的存量单是空的 —— 当时根本没收集过。 |
| `preparedAt` | `number,null` | 否 | 商家点「开始备货」的时刻（毫秒）。空 = 还没备货。 售后判进度的分水岭之一（售后规则 §2.1）：生鲜备货后，非质量退款从「自由退」 变成「商家确认」。B 端据它在待发货单上显示「开始备货」还是「已备货」。 |
| `appointmentAt` | `number` | 否 | APPOINTMENT：预约开始时间戳 |
| `createdAt` | `number` | 是 | 下单时间 |
| `payDeadlineAt` | `number` | 否 | 支付截止时间。超时自动取消，仅 WAIT_PAY 有意义 |
| `timeline` | [`OrderTimelineNode`](#ordertimelinenode)\[\] | 是 | 状态流转轨迹，按时间正序。订单详情的进度条据此渲染 |
| `idempotencyKey` | `string` | 否 | 下单幂等 key。端上生成，重复提交返回同一笔订单而不是新建 |
| `buyerNickname` | `string` | 否 | 下单人昵称。团长视角（分拣单/核销台）要看得见是谁的单 |
| `receiver` | [`OrderReceiver`](#orderreceiver) | 否 | 收件人（下单时的**快照**，自提单没有）。 快照而不是现查地址：买家下完单把地址改成新家，商家看到的就跟着变了， 而货已经按旧地址在路上。 ⚠️ **`phone` 的脱敏程度由后端按履约方式决定**：**商家自送与快递都给完整号** （自送要打电话找人、快递要填运单且快递员要联系收件人，2026-10-04 放开快递这一档）， 其余履约方式（到店核销 / 预约等）给 `****1234`。 端上**不要自己判**要不要打码 —— 两处规则迟早分叉。 |
| `reviewed` | `boolean` | 否 | 已评价 |
| `trafficSource` | [`TrafficSource`](#trafficsource) | 否 | 客流来源。**决定平台费率档**：商家自带客流建议零佣金 —— 他带来的客户 在别家的消费才是平台的收益（ADR-004 §6）。从店铺码/店铺分享进入即为 MERCHANT_OWNED。 |
| `groupNo` | `string` | 否 | 参与的团。邻里自提的核销作用域就靠它裁剪（E16） |
| `afterSale` | [`AfterSale`](#aftersale) | 否 | 售后单。订单状态只有粗粒度的 REFUNDING/REFUNDED，细节在这里 |
| `merchantNo` | `string` | 否 | 本单归属的商家。**一单只属于一个商家** —— 购物车跨商家时拆成多笔子订单（E3）。 不拆的话分账无从谈起：一笔钱要分给几家、各分多少，没有承载的单据。 |
| `merchantName` | `string` | 否 | 商家名快照 |
| `payGroupSize` | `number` | 否 | 这次支付一共覆盖几笔子订单。缺省 1。 ⚠️ **这里原本是 `payGroupNo?: string`，而那个字段库里、后端 VO 里都不存在** —— 是 mock 里造出来的概念，于是详情页那句「本次支付覆盖多笔订单」永远不出现。 真实模型里这件事由「主单下有几张子单」表达，所以发的是个数不是编号： 端上要判的本来就是「是不是多于一笔」。 |
| `subOrders` | [`Order`](#order)\[\] | 否 | **仅支付视角**：这次付款覆盖的各商家订单。订单视角为空。 后端 `OrderVO` 一直在发（同一个结构承担订单/支付两种视角）， 端上此前没声明 —— 于是收银台是整条拆单链路里**唯一哑掉的一屏**： 购物车说会拆 2 单、确认页说会拆 2 单、订单详情各自标着商家， 中间付款那一步却只有一个总额。 |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日 YYYY-MM-DD（原型 s37）。非集单单为空 —— 那时提货日就是按履约方式走的那一套。 |
| `cancellableUntil` | `number,null` | 否 | 社区集单：**截单时刻**，此前买家可以取消（全额退款），此后不能 —— 商家已按这一期的量去采购。 已截单或已退款时为空：端上只看「有没有」，不必自己再比一次时钟。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) | 否 | 物流轨迹（TDD-圆通物流直连 Y4）。**只有订单详情、快递履约、缓存里有记录时才下发** —— 非快递、未发货、或承运商还没查到（没配凭据 / 轮询还没跑）时不下发，端上显示「暂无轨迹」。 轨迹来自承运商、经缓存，不是平台编的。 |
| `logisticsSync` | `object`（见下） \| `null` | 否 | B 端提交发货后即时回显；渠道仍在补偿时 pending=true。 |

### OrderAmount

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsMinor` | `number` | 是 | 商品小计（最小货币单位），不含运费与优惠 |
| `freightMinor` | `number` | 是 | 运费 |
| `discountMinor` | `number` | 是 | 优惠合计（券 + 活动），正数表示减掉多少 |
| `payableMinor` | `number` | 是 | 应付：`goodsMinor + freightMinor - discountMinor - pointsDeductMinor` |
| `paidMinor` | `number` | 是 | 实付。未支付时为 0；称重差价补退后与 payableMinor 可能不等 |
| `weighAdjustMinor` | `number` | 否 | 称重差价（正=补款 负=退款），仅 FRESH |
| `pointsDeductMinor` | `number` | 是 | 积分抵扣的金额 |
| `pointsUsed` | `number` | 是 | 本单使用的积分数 |
| `pointsEarn` | `number` | 是 | 本单可获得的积分（订单完成时才真正入账） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 下单时的货币，订单一经创建即锁定，不随用户切市场变化 |

### OrderItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品单号 |
| `merchantNo` | `string` | 是 | 所属商家 —— 分账与「我买过的商家」都依赖它落在订单行上 |
| `skuNo` | `string` | 是 | SKU 单号 |
| `title` | `string` | 是 | 下单时的商品标题**快照**。商品后续改名不影响历史订单 |
| `cover` | `string` | 是 | 封面图快照 |
| `spec` | `string` | 是 | 规格文案快照 |
| `price` | `number` | 是 | 成交单价（最小货币单位）快照。改价不追溯已成交订单 |
| `qty` | `number` | 是 | 数量 |
| `type` | [`CategoryType`](#categorytype) | 是 | 商品形态 |
| `nominalGram` | `number` | 否 | FRESH 且按重计价：下单时的标称重量（克） |
| `weighed` | `boolean` | 否 | 是否已实际称重。称重后按实重产生差价，见 `OrderAmount.weighAdjustMinor` |
| `isGift` | `boolean` | 否 | 赠品行：价格为 0，不参与计价，履约时随单发出 |
| `maxQty` | `number,null` | 否 | 这一行最多还能买几件。**只有下单页那一次预览有值**，历史订单为空。 上限只有后端算得准（可售库存按门店覆盖层算），端上手里那份是商品页缓存的旧数； 猜大了提交才报错、猜小了少卖。取「可售库存」与「每人限购还剩几件」的小值（待办设计 P1）。 |
| `limitReason` | [`LimitReason`](#limitreason) \| `null` | 否 | 是谁挡住了 `maxQty`。到顶时那句话要说对：库存等补货能买，限购补货也没用 |
| `limitPerUser` | `number,null` | 否 | 每人限购（只在设了限购且平台开关开着时给） |
| `boughtQty` | `number,null` | 否 | 该用户已买量（未取消、未退款的单里的件数）。与 `limitPerUser` 同时出现 |

### OrderPointsEarning

Server-projected earning for an authorized order; accepted work is not an account credit.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Parent order identifier for the reward inspection. |
| `typeCode` | `string` | 是 | Unique points-type code; separate points types never share balances or rules. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `state` | [`OrderPointsEarningState`](#orderpointsearningstate) | 是 | Current processing projection for the submitted business operation. |
| `redemptionState` | [`OrderPointsRedemptionState`](#orderpointsredemptionstate) | 是 | Processing state of the order's points hold, consumption and subsequent returns. |
| `usedPoints` | `number` | 是 | Points actually consumed by this order's completed redemption. |
| `refundState` | [`OrderPointsRefundState`](#orderpointsrefundstate) | 是 | Processing state of points returned for this order's refund. |
| `returnedPoints` | `number` | 是 | Points actually returned to the account by completed refund operations. |
| `expectedPoints` | `number` | 是 | Original expected reward points frozen when the order was accepted. |
| `grantedPoints` | `number` | 是 | Reward points actually posted to the account ledger. |
| `pendingPoints` | `number` | 是 | Granted points still awaiting conversion to an available balance. |
| `availablePoints` | `number` | 是 | Granted points that have become available for use. |
| `reclaimedPoints` | `number` | 是 | Previously granted points subsequently recovered by refunds or reversals. |
| `reason` | `string,null` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

### OrderPointsEarningState

Order reward processing projection; accepted work is not a posted account credit.

枚举取值：

- `NONE`
- `EXPECTED`
- `PROCESSING`
- `PENDING`
- `AVAILABLE`
- `RETRYABLE`
- `MANUAL`
- `SKIPPED`
- `RECLAIMED`

### OrderPointsQuote

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `state` | [`OrderPointsQuoteState`](#orderpointsquotestate) | 是 | 服务端处理状态 |
| `reason` | `string,null` | 是 | 服务端不可用原因或操作审计原因 |
| `pointsUsed` | `number` | 是 | 按服务端报价使用的积分数量 |
| `deductMinor` | `number` | 是 | 积分抵扣金额，最小货币单位 |
| `ratePoints` | `number` | 是 | 换算比例的积分数量 |
| `rateMinor` | `number` | 是 | 换算比例的最小货币单位数量 |
| `basePayMinor` | `number` | 是 | 积分抵扣前的应付金额，最小货币单位 |
| `stores` | `object`（见下）\[\] | 是 | 按门店拆分的服务端报价 |

`stores[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 积分业务隔离的门店编号 |
| `merchantNo` | `string` | 是 | 门店归属主体编号，不作为积分隔离维度 |
| `policyVersion` | `number` | 是 | 报价所绑定的门店策略版本 |
| `pointsUsed` | `number` | 是 | 按服务端报价使用的积分数量 |
| `deductMinor` | `number` | 是 | 积分抵扣金额，最小货币单位 |

### OrderPointsQuoteState

OrderPointsQuote 的 state 取值域，按服务端契约校验。

枚举取值：

- `AVAILABLE`
- `UNAVAILABLE`

### OrderPointsRedemptionState

Lifecycle of the order points hold and its subsequent returns.

枚举取值：

- `NONE`
- `PROCESSING`
- `HELD`
- `RELEASED`
- `CONSUMED`
- `REFUND_PROCESSING`
- `RETURNED`
- `PARTIALLY_RETURNED`

### OrderPointsRefundState

Processing state of the order points refund projection.

枚举取值：

- `NONE`
- `PROCESSING`
- `MANUAL`
- `COMPLETED`

### OrderPreview

订单预览的返回。**后端返的是完整 OrderVO，这里只声明端上要用的那部分** —— 预览页只关心金额与行，声明全套会让每次后端加字段都得改端上类型。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 门店（后端 `OrderVO.store`）。**预览的主单上恒为空** —— 门店在 `subOrders[].store` 上，一组一家店 |
| `amount` | [`OrderAmount`](#orderamount) | 是 | 试算出来的金额。**页面显示的应付必须等于这里的 payableMinor** —— 端上不要自己再算一遍：优惠叠加顺序（先活动后券）在后端， 两处各算一次必然算出两个数，而用户看到的是「确认页 46.40、付款 51.40」。 |
| `items` | [`OrderItem`](#orderitem)\[\] | 是 | 试算出来的订单行，含赠品行（价格 0）。数量与下单后落库的一致 |
| `subOrders` | `object`（见下）\[\] | 否 | 按商家拆出来的子单，**带后端为每家配好的自提点**。 买家不再挑自提点：地址决定他在哪，点由后端按 「这家商家承接哪些 ∩ 归属链上 ∩ 离他最近」配出来，属于多个就是多个。 端上据此按**取货点**分组显示 —— 要在付款前说清楚「本单几个取货点」， 等下单响应才知道就晚了，那时钱已经付了。 `pickupNo` 为空 = 这家在买家那一带没有可用的点，付款前就要标出来。 |
| `discountLines` | [`DiscountLine`](#discountline)\[\] | 否 | 这笔优惠是怎么来的（活动名 / 券名 + 各减了多少）。空 = 没有优惠 |
| `outOfRange` | `string`\[\] \| `null` | 否 | 自送超出配送范围的商家名（待办设计 P6）。送得到时为空。 预览不拦、建单才拦：确认页当场给「换地址 / 换配送方式」，不等他点了付款才说送不到。 |
| `offers` | [`CheckoutOffers`](#checkoutoffers) \| `null` | 否 | 下单页的优惠选项与**最省组合**（优惠券全链路梳理 批 2）：每家店命中哪些活动、这次用上的是哪个； 系统把「活动 × 券」一起枚举后建议的组合。顾客没动过就照建议来，动过就不再替他改。 |
| `returned` | [`OrderReturned`](#orderreturned) \| `null` | 否 | 预览恒为空 —— 只有订单详情在已取消 / 已退款时给（见 `Order.returned`） |
| `instantRefundEligible` | `boolean,null` | 否 | 预览恒为空 —— 只有订单详情给（见 `Order.instantRefundEligible`） |
| `arriveDate` | `string,null` | 否 | 社区集单的提货日。**预览时恒为空** —— 期是下单那一刻才落定的（截单前后下单会进不同的期）， 预览只算钱，不预占期。与 `Order.arriveDate` 同一个后端字段。 |
| `cancellableUntil` | `number,null` | 否 | 同上：预览时恒为空。见 `Order.cancellableUntil` |

`subOrders[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 否 | — |
| `merchantName` | `string` | 否 | — |
| `store` | [`OrderStore`](#orderstore) \| `null` | 否 | 这一组（子单）的门店（ADR-031）。预览按门店分组，同主体两家店是两组 |
| `pickupNo` | `string` | 否 | — |
| `pickupName` | `string` | 否 | — |
| `pickupDistanceM` | `number,null` | 否 | 这个自提点离买家多远（米）。**点是后端按地址配的，买家没得挑** —— 不说距离的话，他要到取货那天才知道有多远。 `-1` = 这个点没标坐标（存量点是手填地址建的），**不是 0**： 0 会被显示成「0 米」，那是一句假话。预览之外为空。 |

### OrderReceiver

收件人。下单时固化在子订单上，**不是用户当前的地址簿条目**。 三端共用：C 端订单详情、B 端配送/发货、平台端查单。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 否 | 收货人姓名。取不到时为空 —— 空就是空，不要回落成「顾客」 |
| `salutation` | [`RecipientSalutation`](#recipientsalutation) \| `null` | 否 | 收件人称呼快照；老订单或用户未选择时为空。 |
| `phone` | `string` | 否 | 脱敏程度由后端定，见 `Order.receiver` 的说明 |
| `address` | `string` | 否 | 省市区 + 详细，拼好的一行 |

### OrderReturned

订单关闭后券与积分去了哪（后端 `OrderVO.Returned`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `couponReturn` | `object`（见下） \| `null` | 否 | 原核销的返券决定，包括来源、冲回券额和决定时刻。 |
| `couponTitle` | `string,null` | 否 | 这一单用过、现在已回到券包的券名 |
| `pointsReturned` | `number,null` | 否 | 退回的抵扣积分（该单 REFUND 流水之和） |
| `pointsClawedBack` | `number,null` | 否 | 收回的本单赠送积分（该单 CLAWBACK 流水之和） |

### OrderStatus

枚举取值：

- `WAIT_PAY`
- `POINTS_PROCESSING`
- `WAIT_OFFLINE_PAY`
- `PAID`
- `FULFILLING`
- `COMPLETED`
- `CANCELLED`
- `REFUNDED`

### OrderStore

子单的门店（后端 `OrderVO.StoreBrief`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号：同主体两张子单靠它分开（商家号相同） |
| `storeName` | `string,null` | 否 | 门店名：段头 / 收银台子单列表显示它；取不到为空，回落商家名 |

### OrderTimelineNode

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`OrderStatus`](#orderstatus) | 是 | 流转到的状态 |
| `label` | `string` | 是 | 展示文案，如「已到货，请到自提点取货」。后端下发已本地化 |
| `at` | `number` | 是 | 发生时间 |

### PasswordState

登录密码的状态。 <p>两个布尔各管一件事，不要合成一个： {@link  hasPassword }  决定**按钮文案** （「设置密码」还是「修改密码」）， {@link  canSet }  决定**整行能不能点**。 合成一个的话，没绑手机号的人会看到「设置密码」、点进去填完再被拒。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `hasPassword` | `boolean` | 是 | 设过密码没有 |
| `canSet` | `boolean` | 是 | 现在能不能设 —— 等价于「绑了手机号没有」。 <p>由后端说了算，与  {@link  PhoneCapable }  同一个口径：判据是 {@code usr_identity} 里有没有 PHONE 凭证，端上查不到。 <p>为什么它是个前置条件：密码登录按手机号找人，没号的话这条密码 永远登不进来（线上已经有一条这样的死数据）。 |

### PayInit

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Merchant order identifier for the payment request. |
| `payChannel` | `string` | 是 | Payment channel selected for this order. |
| `payParams` | [`Record_string_string`](#record_string_string) | 是 | 端上唤起收银台要用的参数，**原样透传给 uni.requestPayment** |
| `settled` | `boolean` | 否 | **这笔已经付掉了，不要唤起收银台**（应付 0 元的单）。此时 `payParams` 是空的。 优惠、券、积分任何一种都能把应付打到 0，而 0 元不需要向任何外部系统付款 —— 后端就地结清并把订单推成已支付，端上直接去查详情即可。 **不要改成按 `payChannel === "FREE"` 判**：那是把通道名当协议用， 将来多一个免支付的来源（全额积分抵扣、全额券）就要改端上。 |

### PayMethodItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `methodCode` | `string` | 是 | Stable business code used to initialize this payment method. |
| `payChannel` | `string` | 是 | Payment provider/channel that handles this method. |
| `name` | `string` | 是 | Human-readable payment method name. |
| `available` | `boolean` | 是 | Whether this method can be selected for the current payment. |
| `unavailableReason` | `string,null` | 是 | 不可用的原因，由服务端出文案 —— 端上不拼 |

### PayMethodList

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | `string,null` | 是 | 记账币种。**拿不到时不显示金额** —— 按 2 位小数显示在日元上会差 100 倍 |
| `configured` | `boolean` | 是 | 有没有商家配过支付方式。false = 进件未完成，不是「一种都不支持」 |
| `methods` | [`PayMethodItem`](#paymethoditem)\[\] | 是 | Payment methods currently offered for the selected store and order. |

### PaymentResolution

支付异常投影，不包含其他门店的现金明细。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | 处理状态，例如 MANUAL_REQUIRED。 |
| `reason` | `string` | 是 | 服务端记录的原因码，页面映射为可理解的提示。 |
| `reference` | `string` | 是 | 原资金凭据引用。 |

### PhoneCapable

微信一键取手机号当前可不可用。 <p>由后端说了算：它取决于小程序认证状态与通道开关，端上判不出来。 写死在端上的话，认证下来之后还要再发一次版。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `capable` | `boolean` | 是 | true = 显示「微信一键获取」；false = 显示手机号 + 验证码 |

### Pickup

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 自提点单号 |
| `name` | `string` | 是 | 自提点名称（通常是承接店铺的店名） |
| `address` | `string` | 是 | 自提点地址 |
| `distance` | `number` | 是 | 距当前社区的距离（米），服务端算好下发 |
| `hostMerchantNo` | `string` | 是 | 承接这个自提点的商家（ADR-005：PickupPoint.type=STORE，承接方是入驻商家而非团长） |
| `hostName` | `string` | 是 | 承接商家的店名 |
| `hostAvatar` | `string` | 是 | 承接商家的头像/门头图 |
| `openHours` | `string` | 是 | 营业时间文案，如 `08:00-21:00`。展示用，不参与计算 |
| `arrivalDesc` | `string` | 是 | 到货时间说明，如「次日 18:00 后到」。影响用户选不选这个点 |
| `latE6` | `number,null` | 否 | 取货点坐标（gcj02，E6）。**可能为空** —— 存量点是手填地址建的。 买家要拿着它导航过去，没有就只能显示地址文本。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |

### PickupFeeMode

自提点计费方式。**与 ops-web 的 `PickupFeeMode` 同值** —— 费率线下逐点协商，故两种都留

枚举取值：

- `NONE`
- `PER_ITEM`
- `RATE`

### PickupOwnerType

自提点承接方类型。与  {@link  PickupPointType }  不同：那个说「是什么点」，这个说「谁在承接」

枚举取值：

- `MERCHANT`
- `USER`
- `PLATFORM`

### PickupPoint

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 自提点单号 |
| `type` | [`PickupPointType`](#pickuppointtype) | 是 | 自提点由谁承接。**三档，各自的费用规则完全不同**（2026-08-06 定）：   · STORE    商家自己的门店 —— 商家自行解决，平台不收履约服务费   · NEIGHBOR 团发起人家里 —— **零报酬**（ADR-005），有报酬就是团长招募换个名字   · PLATFORM 平台提供的点 —— 收履约服务费，**费率线下逐点协商，由运营平台录入** |
| `ownerType` | [`PickupOwnerType`](#pickupownertype) | 是 | 承接方所属账号池 |
| `ownerNo` | `string` | 是 | 承接方单号，按 ownerType 落在 merchantNo 或 cUserNo 上 |
| `scope` | [`PickupScope`](#pickupscope) | 是 | 常驻 \| 团粒度（一团一销） |
| `groupNo` | `string` | 否 | type=NEIGHBOR 时必填：这个点只服务这一个团 |
| `name` | `string` | 是 | 自提点名称 |
| `address` | `string` | 是 | 展示地址。**成团前只到楼栋，付款后才给完整门牌**（B13）—— 未成团的团不该暴露发起人住址。 |
| `timeSlot` | `string` | 否 | 约定取货时段。邻居家不能一直堆着货（B15） |
| `feeMode` | [`PickupFeeMode`](#pickupfeemode) | 是 | 计费口径。**必须显式标出用哪一种** —— 库里按件与按率两列长期并存， 没有判别列的话结算侧只能猜，猜错就是给自提点少付或多付钱。 之所以两种都留：费率是**线下逐点协商**的，有的点谈成按件、有的谈成按成交额抽成， 硬统一成一种会让运营在谈判里没有筹码。 |
| `serviceFeePerItemMinor` | `number` | 是 | feeMode=PER_ITEM 时的按件服务费。STORE 与 NEIGHBOR 恒为 0 |
| `serviceFeeRate` | `number` | 是 | feeMode=RATE 时的费率（万分比）。STORE 与 NEIGHBOR 恒为 0 |

### PickupPointType

自提点类型。对应 `cmt_pickup_point.type`。 ⚠️ 此前只以裸字面量的形式内联在 `PickupPoint.type` 里 —— 值是对的， 但**没有单一声明处**：对账工具扫不到它，各处写的是裸字符串。 `CATEGORY_TYPE` 出事前正是这个状态（见 docs/technical/枚举统一方案.md §2「C 无主」）： 今天没 bug，但下一个人在别处再写一次时，没有任何东西会拦住他写错。

枚举取值：

- `STORE`
- `NEIGHBOR`
- `PLATFORM`

### PickupScope

自提点作用域：常驻 / 团粒度（一团一销）

枚举取值：

- `PERMANENT`
- `GROUP_INSTANCE`

### PlaceKind

枚举取值：

- `COMMUNITY`
- `POI`
- `AOI`
- `STREET`
- `REGION`

### PlaceSearchHit

后端搜出来的一个地点（`/mp/place/search`）。 <p><b>与端口里那个 `PlaceHit` 不是同一个东西，刻意不合并</b>：那个是 App 里 原生高德 SDK 直接给的结果，只有名字与坐标；这一个是后端合并过的， 本地聚落那几条带着  {@link  PlaceSearchHit.communityNo }  —— 选中它才能直接绑聚落。 合成一个类型的话，「这一条能不能直接绑」就只能靠猜。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 地点名（「桂澜新村」「龙华区地域馆」） |
| `address` | `string,null` | 是 | 带门牌的标准地址。取不到就 null |
| `latE6` | `number,null` | 是 | gcj02 ×1e6。**为 null 的不该列出来** —— 选了它等于又得到一条没坐标的地址 |
| `lngE6` | `number,null` | 是 | 与 latE6 成对。两个都非空才算「这条能用」 |
| `communityNo` | `string,null` | 是 | 只有本地聚落那几条有。**端上据此决定选中之后能不能直接绑** |
| `source` | `string` | 是 | COMMUNITY / PLACE_DB / MAP —— 排版用，也用于排查 |

### PlaceSource

枚举取值：

- `COMMUNITY`
- `PLACE_DB`
- `MAP`
- `PLACE_DB_STALE`

### PointsOrderState

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phase` | [`PointsOrderStatePhase`](#pointsorderstatephase) | 是 | 源下单处理阶段 |
| `reason` | `string,null` | 是 | 服务端不可用原因或操作审计原因 |

### PointsOrderStatePhase

PointsOrderState 的 phase 取值域，按服务端契约校验。

枚举取值：

- `NONE`
- `RAW`
- `ADMITTED`
- `UNKNOWN`
- `READY`
- `RECONFIRM`
- `CANCEL_REQUESTED`
- `CANCELLED`

### Promotion

促销：买 N 送 M。 语义：购买数量达到 N 件，赠送 M 件 —— 用户**付 N 件的钱，收到 N+M 件**。 赠品不进计价（价格为 0），只作为订单里的独立行存在，履约时随单发出。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | 促销类型。目前只有买 N 送 M 一种 |
| `buyN` | `number` | 是 | 购买件数门槛 N |
| `giftM` | `number` | 是 | 赠送件数 M |
| `giftGoodsNo` | `string` | 否 | 赠品商品号；不填则赠同款 |
| `giftTitle` | `string` | 否 | 赠品展示名（后端下发已本地化） |

### QualificationItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`QualificationType`](#qualificationtype) | 是 | 资质类型码 |
| `code` | `string` | 是 | 证照编号 |
| `imageUrl` | `string` | 是 | 证件照地址 |
| `expireAt` | `number,null` | 是 | 有效期截止（毫秒）。**长期有效传 `null`** —— 不要用 0 或一个很大的数字冒充：过期扫描会把前者当成已过期、 后者当成永不过期，两种都错且都不报错。 |
| `issuer` | `string` | 否 | 发证机关 |

### QualificationType

资质类型码。取值同后端 `mch_qualification.qual_type`。 ⚠️ **`BUSINESS_LICENSE` 是入驻校验的判据** —— 需要执照的档位必须含它， 改名会让那条校验静默失效（找不到就当没传，然后放行）。

枚举取值：

- `BUSINESS_LICENSE`
- `FOOD_PERMIT`
- `FOOD_WORKSHOP`
- `OTHER`

### Question

商品问答。买家在商品页问，运营在后台答。 **只有已回答的会下发给买家** —— 一排没人答的问题传达的是「这家店不管事」， 比没有问答区更糟。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `questionNo` | `string` | 是 | 问题单号 |
| `goodsNo` | `string,null` | 否 | 所属商品。买家在商品页问，按它查 —— 只按规格存的话，同一件货的问答会按规格散开 |
| `skuNo` | `string,null` | 否 | 提问时那件货的规格号快照（运营端按规格看） |
| `skuTitle` | `string,null` | 否 | 提问时那件货的标题快照。商品改名之后，这条问题说的仍是当时那件货 |
| `content` | `string` | 是 | 问题正文 |
| `answer` | `string,null` | 否 | 商家/运营的回答。没答的不会下发给买家，所以这里有值 |
| `answeredAt` | `number,null` | 否 | 回答时间（毫秒） |
| `status` | `string` | 是 | PENDING 待回答 / ANSWERED 已回答 / HIDDEN 已隐藏。**买家只看得到 ANSWERED** |
| `createdAt` | `string,null` | 否 | 提问时间（ISO 串，后端按运营端口径下发） |

### Quote

商家对某个需求单的报价。一个需求单可多家报价，由发起人挑。 **报价不做事前审核，防加价靠三层机制**（见 docs/technical/ADR/ADR-003）：   1. 锁价 —— 被选定后 `locked`，下单一律用快照价，系统层面加不了价   2. 公示 —— 每次改价都写进 `revisions` 并对所有邻居可见，谁涨价谁被看见   3. 信用 —— 选定后不履约计入商家 `breachCount` 与评分，累计则限制报价资格

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 否 | 本报价所属的求团需求编号 |
| `status` | `string` | 否 | 报价生命周期状态（有效、撤回或毁约），服务端返回原码 |
| `quoteNo` | `string` | 是 | 报价单号 |
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 报价商家。`breachCount` 会在报价卡上公示 —— 事后信用替代事前审核 |
| `priceMinor` | `number` | 是 | 报价单价 |
| `minCount` | `number` | 是 | 起订量：低于这个数商家不接 |
| `desc` | `string` | 是 | 报价说明：规格、材质、是否含安装等 |
| `validUntil` | `number` | 是 | 报价有效期。过期后不可被选定 —— 报价不能无限期挂着 |
| `createdAt` | `number` | 是 | 报价时间 |
| `chosen` | `boolean` | 是 | 是否被发起人选定。一个需求单只有一条为 true |
| `revisions` | [`QuoteRevision`](#quoterevision)\[\] | 是 | 改价历史，公示给所有人。空数组 = 从未改过价 |
| `locked` | `boolean` | 是 | 已锁价：选定后为 true，此后价格不可变 |

### QuoteRevision

一次改价的留痕

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `priceMinor` | `number` | 是 | 改价后的单价（最小货币单位） |
| `at` | `number` | 是 | 改价时间 |

### ReachOpened

C 端点推送进店的回写结果。`counted=false` 不区分原因（对不上本人 / 过了窗口 / 已记过）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `counted` | `boolean` | 是 | 这一下有没有计入 |

### RecipientSalutation

收件人称呼，与地址簿字段及订单收件人快照共用。

枚举取值：

- `MR`
- `MS`
- `UNSPECIFIED`

### Record_string_boolean

类型：`object`

### Record_string_number

类型：`object`

### Record_string_string

类型：`object`

### RefundExecutionProgress

资金执行与库存/优惠恢复是两个独立结果。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `closureVersion` | `number,null` | 否 | Persisted protocol version; absent means legacy recovery semantics. |
| `closureStatus` | `LEGACY` \| `PENDING` \| `DONE` \| `null` | 否 | Whether order/resource closure is pending or complete. |
| `cashStatus` | `string,null` | 否 | Cash refund outcome reported by the payment execution. |
| `benefitsStatus` | `PENDING` \| `SETTLED` \| `null` | 否 | Whether points, coupons and other benefits have been restored. |
| `executionNo` | `string` | 是 | 原退款执行号；恢复仍使用同一执行。 |
| `paymentNo` | `string,null` | 否 | 资金流水号，尚未准备时可空。 |
| `status` | `string` | 是 | 执行状态，以后端实际确认结果为准。 |
| `phase` | `string` | 是 | 当前处理阶段。 |
| `errorCode` | `string,null` | 否 | 资金执行错误码。 |
| `resourceStatus` | `string` | 是 | 原库存和优惠恢复状态，DONE 表示已恢复。 |
| `resourceErrorCode` | `string,null` | 否 | 资源恢复失败原因。 |
| `succeededAt` | `number,null` | 否 | 资金成功确认的毫秒时间戳。 |
| `nextAttemptAt` | `number,null` | 否 | 后端计划恢复的毫秒时间戳，不由客户端发起第二笔退款。 |

### RefundImpact

整单退款会一并退回的券与积分（后端 `AfterSaleVO.RefundImpact`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `couponTitle` | `string,null` | 否 | 会一并退回的券名（此刻还占在这一单上的那张）；没用券或退券开关关着时为空 |
| `pointsReturn` | `number` | 是 | 退回用户的抵扣积分 |
| `pointsRevoke` | `number` | 是 | 收回用户的赠送积分 |

### RefundMode

退款形式（售后规则 §2.4，AC10）：现金原路退 / 折积分补偿。

枚举取值：

- `CASH`
- `POINTS`

### RegionNode

行政区划树上的一个节点（`/mp/regions`）。 与  {@link  RegionOption }  是**两个问题的答案**，不要混用： `RegionOption` 答的是「我能在哪儿取货」（只列有已开通社区的区）， 这个答的是「我家在哪儿」—— 没开通的区也要能选出来，人确实住在那儿。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | 国标码：省 2 位 / 市 4 位 / 区县 6 位 |
| `parentCode` | `string,null` | 否 | 上级码。省级为 null |
| `level` | `string` | 是 | `PROVINCE` \| `CITY` \| `DISTRICT`。地址簿只到区县，街道与村不下发 |
| `name` | `string` | 是 | 名称 |
| `hasChild` | `boolean` | 是 | 还有没有下一级。**区县恒为 false** —— 地址表只有省市区三列， 让人点进街道再挑一个存不下去的东西，比不让他挑更糟。 |

### RegionOption

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | 区县级国标码（6 位）。社区可能挂在街道级，聚合时截到区县 |
| `name` | `string` | 是 | 区县名，如「西湖区」 |
| `cityCode` | `string` | 是 | 所属市码（4 位） |
| `cityName` | `string` | 是 | 所属市名。同名区县全国很多（如「城关区」），不带市名用户分不清是哪一个 |
| `communityCount` | `number` | 是 | 该区县下已开通的社区数。「西湖区 · 2 个小区」比光秃秃一个区名有用得多 |

### ReorderResult

一键再来一单的结果（C-ST-03）。**丢了什么必须说清楚**，静默少加是投诉源头

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `added` | `number` | 是 | 成功加入购物车的件数 |
| `dropped` | `string`\[\] | 是 | 已失效、没加进购物车的商品名 |
| `priceUp` | `string`\[\] | 是 | 涨价了但仍加入的商品名 |

### ResolvedPlace

解析出来的一个地点。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 「龙华区地域馆」。解析不出来就是空串 |
| `address` | `string,null` | 是 | 带门牌的标准地址（「深圳市龙华区观澜大道 155 号」）。取不到就 null |
| `kind` | [`PlaceKind`](#placekind) | 是 | 这个名字**有多具体**。取值见  {@link  PlaceKind } |
| `source` | [`PlaceSource`](#placesource) | 是 | 这个名字**从哪儿来**。与  {@link  ResolvedPlace.kind }  是两件事，必须都读 —— 合成一个字段的话，「库里拿到的建筑名」与「现问的街道名」就分不开了。 |
| `stale` | `boolean` | 是 | true → 界面上要说一句「位置可能不是最新的」 |

### Review

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reviewNo` | `string` | 是 | 评价单号 |
| `goodsNo` | `string` | 是 | 被评价的商品 |
| `merchantNo` | `string` | 是 | 被评价的商家。差评会计入商家评分与申诉流程 |
| `nickname` | `string` | 是 | 评价人昵称（匿名评价时为「匿名用户」） |
| `avatar` | `string` | 是 | 评价人头像 |
| `rating` | `number` | 是 | 总分，1–5 整数 |
| `content` | `string` | 是 | 评价正文 |
| `images` | `string`\[\] | 是 | 评价图 URL 列表 |
| `spec` | `string` | 是 | 购买规格。展示在评价上，让人知道这条评价说的是哪个 SKU |
| `createdAt` | `number` | 是 | 评价提交时间 |
| `likeCount` | `number` | 是 | 点赞数 |
| `liked` | `boolean` | 是 | 当前用户是否已点赞 |
| `reply` | `string` | 否 | 商家回复 |
| `repliedAt` | `number,null` | 否 | 商家回复的时间。**库里一直有、从没发过** —— 于是买家看到的是一句没有时间的回复：不知道是当天回的还是三个月后。 |
| `scores` | [`ReviewScores`](#reviewscores) | 否 | 三维度评分（B-9.3 / P-13.1.4）。总分 `rating` 仍保留 —— 老数据没有分维度分，列表页也只显示一个星级；维度分用于**评分算法与商家诊断**： 「货好但送得慢」这种问题，只看总分永远看不出来。 |
| `appeal` | [`ReviewAppeal`](#reviewappeal) | 否 | 商家申诉（B-9.4）。裁决在平台端 P-13.1 |

### ReviewAppeal

商家对差评的申诉。 这是**唯一**能把差评送进平台裁决台的入口 —— 平台端 P-13.1 的裁决页早就建好了， 但 B 端一直没有申诉入口，那张台子收不到任何单，等于空转。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `appealNo` | `string` | 是 | 申诉单号 |
| `reason` | `string` | 是 | 申诉理由，商家填写 |
| `images` | `string`\[\] | 是 | 举证图（聊天记录、物流截图） |
| `status` | [`ReviewAppealStatus`](#reviewappealstatus) | 是 | 裁决状态 |
| `submittedAt` | `number` | 是 | 申诉提交时间 |
| `verdict` | `string` | 否 | 裁决说明。**无论成立还是驳回都必须写** —— 商家会看到，「已读不处理」不是一种结果 |

### ReviewAppealStatus

枚举取值：

- `PENDING`
- `UPHELD`
- `REJECTED`

### ReviewScores

三维度：商品本身 / 履约（快慢、包装、缺损） / 服务（沟通、售后态度）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goods` | `number` | 是 | 商品本身，1–5 |
| `fulfillment` | `number` | 是 | 履约：快慢、包装、缺损，1–5 |
| `service` | `number` | 是 | 服务：沟通、售后态度，1–5 |

### ReviewSummary

评分概览（随商品详情下发，见 `Goods.reviewSummary`）。 与列表分开：列表是分页的，而概览说的是整体 —— 从当前这一页算平均分， 翻页时那个「总分」会变。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `total` | `number` | 是 | 可见评价总数 |
| `avg` | `number` | 是 | 平均分，一位小数 |
| `dist` | `number`\[\] | 是 | 1~5 星各自的条数，**下标 0 是 1 星** |
| `withImages` | `number` | 是 | 有图的条数 |
| `avgGoods` | `number` | 是 | 商品分；没人打过这一维时为 0 |
| `avgFulfillment` | `number` | 是 | 履约分 |
| `avgService` | `number` | 是 | 服务分 |

### SaleMode

商品的销售方式（TDD-商品仅活动可售）。 - `NORMAL` 正常售卖（默认） - `ACTIVITY_ONLY` 仅活动：此刻有点名它的活动在跑才能买，且只能按那个活动的路径买

枚举取值：

- `NORMAL`
- `ACTIVITY_ONLY`

### SaleScope

这件货卖到哪儿，给买家看的一行话。 ⚠️ **空不等于不限**：只做自提却一个范围都没配的商家，空的含义是「谁也看不到」； 开了快递或自送的商家，空的含义才是「不限」。同一个空数组两种意思 —— 所以这个判断由后端做完，端上只读 `unlimited`，别自己从 `areaNames.length` 推。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `unlimited` | `boolean` | 是 | true → 显示「不限地区」，此时 `areaNames` 为空 |
| `areaNames` | `string`\[\] | 是 | 最多几个地名；区划是**叶子名**不是整条路径（「西湖区」不是「浙江省 / 杭州市 / 西湖区」） |
| `areaCount` | `number` | 是 | 总数。只看截断后的列表会让「6 个」和「60 个」长得一模一样 |
| `excludedNames` | `string`\[\] | 否 | 只在 `unlimited` 时可能非空：「不限地区（新疆、西藏除外）」括号里那几个。老后端不下发 |

### SaveAddressReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `salutation` | `MR` \| `MS` \| `UNSPECIFIED` \| `null` | 否 | 不传保留已有称呼；UNSPECIFIED 显式取消。 |
| `addressId` | `string` | 否 | 有值 = 编辑，无值 = 新增 |
| `name` | `string` | 是 | 收货人姓名 |
| `phone` | `string` | 是 | 收货人手机号 |
| `region` | `string` | 是 | 省市区，拼好给人看的一串 |
| `province` | `string,null` | 否 | 省 / 市 / 区县，分开的三个。后端 `SaveAddressReq` 一直收这三个字段， 端上一直没发 —— 于是 `usr_address` 那三列永远是 null（见 `Address` 的注释） |
| `city` | `string,null` | 否 | 市 |
| `district` | `string,null` | 否 | 区/县 |
| `detail` | `string` | 是 | 详细地址：**地址主体**（小区 / 写字楼），选点页给的那一段 |
| `houseNo` | `string,null` | 否 | 门牌号（楼号-单元-室），V319 从 `detail` 里分出来。 **端上必填、后端不必填**：后端要着 `@NotBlank` 的话，还没更新的老版本 App （它压根不发这个字段）连「改个手机号」都保存不了。 |
| `isDefault` | `boolean` | 是 | 设为默认。置 true 会把原默认地址改为 false |
| `tag` | `string` | 否 | 标签：家 / 公司 / 其他 |
| `latE6` | `number,null` | 否 | 地图选点给的坐标（gcj02，E6）；不传 = 不改 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |

### SaveInvoiceCarrierReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrierType` | [`InvoiceCarrierType`](#invoicecarriertype) | 是 | 载具类别：3J0002 手机条码 / CQ0001 自然人凭证 |
| `carrierId` | `string` | 是 | 载具号码：手机条码 `/` 加 7 码，自然人凭证 2 个英文字母加 14 位数字 |
| `label` | `string` | 否 | 备注名；不传为空 |
| `makeDefault` | `boolean` | 否 | 设为默认载具；不传 = 否 |

### ServiceScope

枚举取值：

- `COMMUNITY`
- `CITY`
- `PLATFORM`

### SetPasswordReq

设置 / 修改登录密码（C-AC-08）。 <p><b>没有「旧密码」字段，是故意的</b>：能调到这条说明当前会话已经通过 验证码或微信登录了，那比旧密码更强。要旧密码只会把「忘了密码」变成死路。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `password` | `string` | 是 | 至少 6 位。下限由后端的 PWD_MIN_LEN 判，不在端上重复写一个数 |

### SettleAccountType

结算账户形态。个人 openid 收款 / 对公商户号收款（ADR-002 §5）

枚举取值：

- `PERSONAL_BANK_CARD`
- `MERCHANT_ID`

### ShipmentStatus

运单状态（与后端 `lgs_waybill` 一致）。EXCEPTION 不是终态——疑难件可能之后又派送成功

枚举取值：

- `CREATED`
- `PICKED_UP`
- `IN_TRANSIT`
- `DELIVERING`
- `DELIVERED`
- `EXCEPTION`
- `CANCELLED`

### ShipmentTrace

物流轨迹（Y4）。`nodes` 按时间倒序（最新在前，页面从上往下读）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`ShipmentStatus`](#shipmentstatus) | 是 | 运单当前状态（最新一档），用于订单详情顶部的物流状态标签 |
| `nodes` | [`ShipmentTraceNode`](#shipmenttracenode)\[\] | 是 | 轨迹节点，按时间倒序（最新在前，页面从上往下读） |
| `displayMode` | [`TraceDisplayMode`](#tracedisplaymode) | 否 | 这一单用哪个渠道展示。`wx-plugin` → 给一个按钮，点开微信官方物流页； `self-map` → 自己画地图 + 步骤条 + 时间线。缺省按 `self-map` |
| `displayToken` | `string,null` | 否 | 微信插件要的 waybillToken，只有 `displayMode === "wx-plugin"` 时才有 |
| `route` | [`TraceRoute`](#traceroute) \| `null` | 否 | 城市路线，自建地图用 |
| `carrier` | `string,null` | 否 | 承运商码（SF / STO / YTO …） |
| `waybillNo` | `string,null` | 否 | 运单号 |
| `signedAt` | `number,null` | 否 | 签收时间（毫秒） |
| `atLocker` | `boolean` | 否 | 已放到驿站或快递柜 —— 取件码在节点原文里，渠道不给结构化的，不自己从文字里抠 |
| `freshAt` | `number,null` | 否 | 最近一次有新进展的时刻（毫秒），显示「X 分钟前更新」用 |
| `refreshable` | `boolean` | 否 | 这个界面的「刷新」能不能真的去问渠道 |

### ShipmentTraceNode

一个轨迹节点。`text` 原样来自承运商；`location` 城市/网点，可能没有

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `at` | `number` | 是 | 扫描时刻（毫秒时间戳） |
| `text` | `string` | 是 | 节点描述，原样来自承运商（如「【深圳市】已揽收」），不翻译 |
| `location` | `string` | 否 | 所在城市/网点，承运商没给时省略 |
| `latE6` | `number,null` | 否 | 行政区中心纬度 ×1e6，地图用。**不是快件的实时位置** —— 聚合器只给到行政区中心点， 所以地图只能画城市级折线。没解析出行政区的节点没有坐标 |
| `lngE6` | `number,null` | 否 | 行政区中心经度 ×1e6 |

### Sku

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | SKU 单号。下单、库存、订单行都指向它，不是指向 goodsNo |
| `optionValues` | `string`\[\] | 是 | 各规格维度上的取值，顺序与 Goods.specGroups 一一对应。 单规格商品长度为 1；多规格（如 重量 × 包装）长度 >1。 |
| `spec` | `string` | 是 | 展示用拼接文案（后端下发，端上不自己拼，避免多语言分隔符差异） |
| `price` | `number` | 是 | 售价（最小货币单位） |
| `originPrice` | `number` | 否 | 划线价（最小货币单位）。为空表示不展示划线价 |
| `stock` | `number` | 是 | 可售库存。下单时服务端二次校验，端上这个值只用于展示与预校验 |
| `nominalGram` | `number` | 否 | FRESH 且按重计价：标称重量（克） |
| `costPrice` | `number` | 否 | 成本价（最小货币单位）。**只有商家侧 `/biz/goods/{no}` 下发，C 端恒空。** 进货价是商家的经营秘密，出现在买家端的响应里就等于公开了。 它不参与任何计价，只用来在编辑页实时算毛利。 |
| `barcode` | `string` | 否 | 商品条码 EAN-13 / UPC（V252）。**只在商家侧下发** —— 它是商家与供应商/ERP 之间的键，对买家没有用处，而条码还能反查到进货渠道。 |
| `merchantSkuCode` | `string` | 否 | 商家自有货号。他 ERP 里的主键，同样只在商家侧下发 |
| `saleUnit` | `string` | 否 | 计量单位（件 / 斤 / kg / 份）。**买家侧也要** —— 「5」到底是 5 件还是 5 斤，买家同样需要知道才判断得了贵不贵。 |
| `priceByMarket` | [`Record_string_number`](#record_string_number) | 否 | 各市场价（市场码 → 最小货币单位）。**只有商家侧 `/biz/goods/{no}` 下发，C 端恒空。** <p>编辑页按市场逐格填，而保存是**整份覆盖** —— 拿不到整张表就只能回填当前 那一格，于是改一次标题，其余市场的价格行就被删了，且不报错： 那两个市场的买家从此看不到这件商品。与 `titleI18n` 是同一个形状的故障。 |
| `storePrice` | `number` | 否 | 本店单独定的价（最小货币单位）。**只在 B 端下发，空 = 同主体价**，不是 0。 <p>与门店库存回退方向相反：没设过价的店按主体价卖，没设过库存的店按 0 卖 —— 价格视为 0 就是白送。 |

### SpecGroup

规格维度，例：{ name: "重量", options: ["约5斤", "约10斤"] }

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 规格维度名，如「重量」「包装」 |
| `options` | `string`\[\] | 是 | 该维度的可选值，如 `["约5斤", "约10斤"]` |
| `optionCodes` | `string` \| `any`\[\] | 否 | 与 options 一一对应的模板编码。来自模板的选项有值，自由输入的为空。 一期只写入不消费 —— 但不留位的话，二期做规格聚合要刷全部历史商品。 |
| `templateNo` | `string` | 否 | 该规格组来自哪个模板（便于「用的人多不多」这类平台侧统计） |

### StoreAcode

店铺小程序码（海报用，`GET /mp/merchant/{merchantNo}/acode`）。 **码是店铺码，不带邀请人**：`wxacode.getUnlimited` 是永久码且每个 appid 总量有限， 一人一张会烧穿额度 —— 而烧穿之后新入驻的商家再也拿不到店铺码。 所以海报归因到**店**，邀请归因走小程序内转发那条路。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 码所属的商家。一店一码、生成一次落库复用，所以它就是这张码的身份 |
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 `data:` 前缀）。**通道未开启时为 null** —— 端上画一张不带码的海报 |

### StoreBusinessState

营业：营业 / 停业

枚举取值：

- `OPEN`
- `PAUSED`

### StoreCard

C 端门店卡片（TDD-C端门店化与门店门户）。**单位是门店，不是主体** —— 同一主体下的几家店各是一张卡，标题是门店名。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号（`ST…`）。进门户、下单都用它 |
| `storeName` | `string` | 是 | 门店名。卡片标题就是它，不再拼主体名 |
| `entityNo` | `string` | 是 | 所属主体。资质页、老接口用 |
| `logo` | `string` | 是 | 品牌标，取主体的；门店没有自己的标。可能为空串 |
| `status` | [`StoreStatus`](#storestatus) | 是 | READONLY 只会出现在「我的店」里（压淡显示），附近不列 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）；老后端不发，端上按 status 判 |
| `openNow` | `boolean,null` | 否 | 此刻营业与否。营业时间写得认不出来时为空 —— 端上不画这个标签，不猜 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址 |
| `distanceM` | `number,null` | 否 | 离我多远（米）。没传位置、或门店没标坐标时为空 —— **不是 0** |
| `rating` | `number` | 是 | 评分 0–5 |
| `ratingCount` | `number` | 是 | 评价数。0 表示暂无评价，此时别显示 rating |
| `relation` | [`StoreRelation`](#storerelation) \| `null` | 否 | 买家与这家店的关系。「附近」里为空 |

### StoreChoice

下单时「这个主体我在逛哪家店」（TDD-C端门店化与门店门户 §2.7）：在 B 店门户里挑的货由 B 店履约。 不属于该主体的门店号后端会忽略；指定的店暂停营业时回 `STORE_PAUSED`（20008）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 主体号 |
| `storeNo` | `string` | 是 | 该主体下的门店号 |

### StoreCodeImage

门店的小程序码（海报用）。一店一码、生成一次落库复用

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 码所属的门店 |
| `storeName` | `string` | 是 | 门店名 —— 海报上画的就是它 |
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 `data:` 前缀）。**通道未开启时为 null** —— 画一张不带码的海报 |

### StoreEnterReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`StoreVisitSource`](#storevisitsource) | 否 | 进店入口。只在第一次进这家店时记下，之后不改 |
| `inviterNo` | `string` | 否 | 分享人。只有 source=SHARE 时才记 |
| `channel` | `string` | 否 | 渠道（归因用） |
| `storeCode` | `string` | 否 | 扫到的店码（归因用） |

### StoreFront

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementAt` | `number,null` | 否 | 公告最后一次发布的时刻（epoch 毫秒）。没发过、或已过期时为空。 **这一行必须带时间**：一句没有时间的「今天到了新米」，既可能是今早写的， 也可能是上个月忘了撤的 —— 老客分不出来就不会再照着它跑一趟， 而「照着公告来一趟」正是这行字存在的全部理由。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址，店主自填 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。**可能为空** —— 商家没在地图上标过点。 买家侧据此决定「导航到这里」显不显示：没坐标的导航按钮点了只会打开一片空白。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |
| `bannerUrl` | `string,null` | 否 | 门店背景图（店主在 B 端设置）。**设了**：门户顶部是这张照片；**没设**（空）：主色浅底。 旧后端不发这个字段 —— 当成没设 |

### StoreHome

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchant` | [`MerchantBrief`](#merchantbrief) | 是 | 平台建档的商家主数据（名称/资质/评分），店主改不了 |
| `store` | [`StoreFront`](#storefront) | 是 | 店主自己维护的门面内容 |
| `goods` | [`Goods`](#goods)\[\] | 是 | 在售商品。首屏展示，分页靠单独的商品列表接口 |
| `categories` | [`StoreShelf`](#storeshelf)\[\] | 是 | 本店货架：**店主自己排的顺序、自己改的名字**（「本地时鲜」而不是「蔬菜」）。 只含真的有在售商品的类目 —— 摆着却一件货都没有的类目，点进去空手而归。 少于两条时端上不画这一行：一个恒真的筛选开关只是占地方。 |
| `favorited` | `boolean` | 是 | 我是否收藏了这家店 |
| `closed` | `boolean` | 否 | 已停业（门店非 ACTIVE：商家自助停用或平台强制下线）。 **是标志而不是 404**：扫码进来的老客要知道「店关了」，不是「链接坏了」。 端上据此盖「已停业」并禁掉加购。 ⚠️ 后端 `StoreHomeVO` 一直在发这个字段，这里此前没声明 —— 于是**扫码进一家已停业的店，看起来与正常营业毫无区别**， 加购、下单一路走到底，最后在库存或下单闸门上撞一个说不清的错误。 |
| `portal` | [`StorePortal`](#storeportal) \| `null` | 否 | 门户的门头（TDD-C端门店化与门店门户）：**这家门店**的名字、状态、评分。 标题读它，不读 `merchant.name`（那是主体名，只在资质页出现）。 按主体号进来、而主体一家门店都没有时为空 —— 端上退回 `merchant`。 |
| `sibling` | [`StoreSibling`](#storesibling) \| `null` | 否 | 暂停营业时：同主体离这家最近的营业店。营业中、或没有别的店时为空 |

### StoreLifecycle

门店生命周期：待开业 / 在用 / 商家停用 / 已关店（终态）

枚举取值：

- `PENDING_OPEN`
- `ACTIVE`
- `DISABLED`
- `CLOSED`

### StorePauseReason

停业原因：运营 / 主体冻结

枚举取值：

- `OPS`
- `ENTITY_FROZEN`

### StorePortal

门户门头

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号（`ST…`） |
| `storeName` | `string` | 是 | 门店名 |
| `status` | [`StoreStatus`](#storestatus) | 是 | READONLY = 暂停营业 |
| `isDefault` | `boolean` | 是 | 是否主体的默认门店 |
| `openNow` | `boolean,null` | 否 | 此刻营业与否。营业时间写得认不出来时为空 —— 不画这个标签 |
| `rating` | `number` | 是 | 门店评分 0–5 |
| `ratingCount` | `number` | 是 | 评价数。0 = 暂无评价，此时别显示 rating |
| `distanceM` | `number,null` | 否 | 离我多远（米）。没给位置或门店没标坐标时为空 —— **不是 0** |

### StoreRelation

买家与这家店的关系（只在「我的店」里有）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderCount` | `number` | 是 | 在这家店成交过几单（已付款口径，取消的不算） |
| `lastOrderAt` | `number,null` | 否 | 最近一次成交时间（毫秒）。没买过为空 |
| `lastViewAt` | `number,null` | 否 | 最近一次进店时间（毫秒）。只买过、没有进店记录的老单为空 |
| `firstSource` | [`StoreVisitSource`](#storevisitsource) \| `null` | 否 | 首次进店来源 |

### StoreShelf

店铺页上的一类。`count` 直接显示，省得买家点进去数

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | 类目号 |
| `name` | `string` | 是 | 名称 |
| `count` | `number` | 是 | 这一类下有几件在架。直接显示，省得买家点进去数 |

### StoreSibling

暂停营业时给的出路：同主体的另一家营业店

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `storeName` | `string` | 是 | 门店名 |
| `distanceM` | `number,null` | 否 | 两家店之间的距离（米）。任一家没标坐标时为空 |

### StoreState

门店状态三维（09-API设计 §0.4）。凡返回门店的接口都带这一块

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `lifecycle` | [`StoreLifecycle`](#storelifecycle) | 是 | 生命周期 |
| `businessState` | [`StoreBusinessState`](#storebusinessstate) | 是 | 营业状态 |
| `pauseReason` | [`StorePauseReason`](#storepausereason) \| `null` | 否 | 停业原因；营业时为空 |
| `offline` | `boolean` | 是 | 是否被运营强制下线 |
| `planSuspended` | `boolean` | 是 | 是否被套餐降级压成只读 |
| `acceptingOrders` | `boolean` | 是 | 能否接新单（读 mch_store.accepting_orders，唯一口径） |

### StoreStatus

门店状态（旧 `status` 字段）。 门店状态三维拆分（TDD-门店状态三维拆分）之后，管理类接口的 `status` = 生命周期 `PENDING_OPEN / ACTIVE / DISABLED / CLOSED`，营业、下线、套餐只读看  {@link  StoreState } ； C 端门户 / 卡片仍给「能不能接单」口径的 `ACTIVE / READONLY`。 `SUSPENDED` 是拆分前的平台强制下线，老后端还会发，保留一版兼容。

枚举取值：

- `ACTIVE`
- `READONLY`
- `SUSPENDED`
- `PENDING_OPEN`
- `DISABLED`
- `CLOSED`

### StoreVisitSource

一家店怎么进入买家的「我的店」（`usr_store_view.first_source`）。 **只在第一次进店时定**，之后从别的入口进来不改 —— 它回答的是「这家店是怎么被发现的」， 分享的效果统计就数 `SHARE` 这一档。

枚举取值：

- `SHARE`
- `SCAN`
- `LIST`
- `SEARCH`
- `GOODS`

### StoredValueAuthorization

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `operationNo` | `string,null` | 是 | Stable operation identifier used to recover the original execution. |
| `useStatus` | `string,null` | 是 | Server-owned asset usage state; null before a usage exists. |

### StoredValueAuthorizeRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderRevision` | `number` | 是 | Previously confirmed service order revision; stale submissions are rejected. |
| `quoteRef` | `string` | 是 | Server-issued reference to the immutable consumption quote. |
| `selectionDigest` | `string` | 是 | Digest binding confirmation to the exact selected wallet and service lines. |
| `requestKey` | `string` | 是 | Idempotency key binding retries to the original customer authorization. |

### StoredValueIssuer

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the selected stored-value resource belongs to one store or a brand. |
| `name` | `string` | 是 | Display name of the selected stored-value issuer or wallet. |
| `entityNo` | `string` | 是 | Operating entity identifier associated with this issuer. |
| `storeNo` | `string,null` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining monetary minor-unit interpretation. |
| `businessTimeZone` | `string,null` | 是 | IANA business time zone; null when the issuer has no single-store zone. |
| `lastType` | [`Exclude_StoredValueType_ALL`](#exclude_storedvaluetype_all) | 是 | Type of the most recent record, excluding the ALL query filter. |
| `lastOccurredAt` | `string` | 是 | Timestamp of the most recent record for this issuer. |

### StoredValueIssuerRecordsPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`StoredValueIssuer`](#storedvalueissuer) | 是 | Issuer identity and business context for the selected record collection. |
| `filter` | `object`（见下） | 是 | Effective record filters after server normalization. |
| `records` | [`StoredValueRecord`](#storedvaluerecord)\[\] | 是 | Records returned in this page under the current authorized selection. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when all records have been returned. |
| `hasMore` | `boolean` | 是 | Whether another page is available using nextCursor. |

`filter` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`StoredValueType`](#storedvaluetype) | 是 | Record, target or calculation classification used to interpret this object. |
| `startDate` | `string,null` | 是 | Inclusive first business date in YYYY-MM-DD format. |
| `endDate` | `string,null` | 是 | Inclusive final business date in YYYY-MM-DD format. |

### StoredValueIssuersPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`StoredValueIssuer`](#storedvalueissuer)\[\] | 是 | Records returned in this page under the current authorized selection. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when all records have been returned. |
| `hasMore` | `boolean` | 是 | Whether another page is available using nextCursor. |

### StoredValueNotificationCapability

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | `string` | 是 | Delivery or collection channel used by this capability or route. |
| `available` | `boolean` | 是 | Whether this capability or preset is available in the current deployment. |
| `templateId` | `string,null` | 是 | Messaging template identifier; null when the capability is not configured. |
| `reasonCode` | `string,null` | 是 | Machine-readable reason this capability is unavailable; null when available. |

### StoredValueRecord

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`Exclude_StoredValueType_ALL`](#exclude_storedvaluetype_all) | 是 | Record, target or calculation classification used to interpret this object. |
| `title` | `string` | 是 | Human-readable title of the stored-value business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `signedAmountMinor` | `number` | 是 | Signed change in stored-value balance, in minor currency units. |
| `occurredAt` | `string` | 是 | Time the server recorded the business operation. |
| `documentNo` | `string,null` | 是 | Human-facing document number; null or absent for historical unmapped records. |
| `storeNo` | `string,null` | 否 | Store identifier for the service or ledger record; null when no single store applies. |
| `storeName` | `string,null` | 否 | Store display name attached to the service or record. |

### StoredValueRecordsPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`StoredValueIssuer`](#storedvalueissuer) | 否 | Issuer identity and business context for the selected record collection. |
| `store` | `object`（见下） | 是 | Authorized store identity and business time zone for the returned records. |
| `filter` | `object`（见下） | 是 | Effective record filters after the server has normalized the request. |
| `records` | [`StoredValueRecord`](#storedvaluerecord)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

`store` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `storeName` | `string` | 是 | Store display name captured for the record or selection. |
| `businessTimeZone` | `string` | 是 | IANA time zone used to interpret the store's business dates. |

`filter` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`StoredValueType`](#storedvaluetype) | 是 | Record, target or calculation classification used to interpret this object. |
| `startDate` | `string,null` | 是 | Inclusive first business date in YYYY-MM-DD format. |
| `endDate` | `string,null` | 是 | Inclusive final business date in YYYY-MM-DD format. |

### StoredValueService

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string` | 是 | Identifier of the original stored-value consumption service order. |
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `storeName` | `string` | 是 | Store display name attached to the service or record. |
| `serviceStaffName` | `string,null` | 是 | Service staff display name; null when no staff member is assigned. |
| `serviceAt` | `string,null` | 是 | Service completion timestamp; null before completion. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `confirmation` | `object`（见下） \| `null` | 是 | Immutable customer confirmation terms; null when confirmation is not available. |
| `payment` | `object`（见下） \| `null` | 是 | Stored-value payment snapshot; null before payment terms are available. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemNo` | `string` | 是 | Identifier of this service order line. |
| `title` | `string` | 是 | Human-readable service item title. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |

### StoredValueStore

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `storeName` | `string` | 是 | Store display name captured for the record or selection. |
| `lastOccurredAt` | `string` | 是 | Time of the most recent account record; null when there are no records. |
| `lastType` | [`Exclude_StoredValueType_ALL`](#exclude_storedvaluetype_all) | 是 | Type of the most recent stored-value record, excluding the ALL query filter. |

### StoredValueStoresPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`StoredValueStore`](#storedvaluestore)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

### StoredValueType

枚举取值：

- `ALL`
- `RECHARGE`
- `REDEMPTION`
- `REFUND`

### TraceDisplayMode

展示渠道（TDD-物流轨迹多渠道）。**端上按它决定怎么渲染，自己不判断该用哪个** —— 判定在后端一处做完

枚举取值：

- `wx-plugin`
- `self-map`

### TraceRoute

城市路线：地图上「出发 / 当前 / 目的」三个标记。取不到时整个为空

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string,null` | 否 | 出发城市名 |
| `cur` | `string,null` | 否 | 当前所在城市名 |
| `to` | `string,null` | 否 | 目的城市名 |

### TrackItem

看件页的商品摘要 —— **不含价格**。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string` | 否 | 商品或规格展示标题 |
| `cover` | `string` | 否 | 商品封面地址 |
| `spec` | `string` | 否 | 已选规格描述 |
| `qty` | `number` | 是 | 履约商品数量 |

### TrackView

免登录看件视图（TDD-收件人物流触达与分享裂变 §3）。后端 `GET /mp/track?t=<token>` 返回。 <p>**这是一份删过的订单详情**：发给收件人的看件链接会被转发、截图， 所以只放物流 + 收货 + 店名 + 商品摘要 —— 价格、买家身份不下发（后端就不给）。 手机号是**掩码**的（后端出 `138****8000`）。 <p>令牌无效 / 过期时后端返回 `null`，端上据此显示「链接已失效」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `buyerNickname` | `string,null` | 否 | Only returned after verifying the recipient's phone; absent from the anonymous H5 view. |
| `subOrderNo` | `string` | 是 | 子订单号。 |
| `status` | [`OrderStatus`](#orderstatus) | 是 | 契约抽象状态，与订单详情同口径 |
| `fulfillment` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约方式。 |
| `storeName` | `string,null` | 否 | 发货门店名。空 → 退化成「商家」 |
| `receiverName` | `string,null` | 否 | 收件人姓名。 |
| `receiverSalutation` | `MR` \| `MS` \| `UNSPECIFIED` \| `null` | 否 | 看件页使用的订单称呼快照。 |
| `receiverPhoneMasked` | `string,null` | 否 | 已掩码，非明文 |
| `receiverAddress` | `string,null` | 否 | 收件地址。 |
| `expressCompany` | `string,null` | 否 | 快递公司。 |
| `expressNo` | `string,null` | 否 | 快递单号。 |
| `items` | [`TrackItem`](#trackitem)\[\] | 是 | 商品摘要，不含价格。 |
| `trace` | [`ShipmentTrace`](#shipmenttrace) \| `null` | 否 | 物流轨迹，复用订单详情那套渲染；非快递/无单号时为 null |

### TrafficSource

流量来源。与 `ord_sub_order.traffic_source` 的库列注释逐字一致（下单时固化）。 ops-web 的同名类型 2026-09-10 起也是这两个值 —— 它此前多的 INVITE/CHANNEL 后端从不下发，已删（见 ops-web/lib/types/order.ts 的注释）。

枚举取值：

- `MERCHANT_OWNED`
- `PLATFORM`

### UpdateProfileReq

改昵称 / 头像（C-AC-08）。 <p><b>两个字段都可选，而「不传」的含义是「这次不改」，不是「清空」</b> —— 端上只提交用户真改了的那一个。与地址那几个可选字段同一个口径 （见 SaveAddressReq 里关于旧版 App 不发新字段的那段）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `nickname` | `string` | 否 | 1–20 个字。空白与超长由后端拒 —— 端上的 maxlength 挡不住直接打接口的人 |
| `avatar` | `string` | 否 | 公开可访问的头像地址。一般不手填，由 uploadAvatar 那条端点落 |

### User

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeAddressId` | `string,null` | 否 | 当前生效位置（`Address.addressId`）。**与默认收货地址是两回事**： 默认是「下单预填哪个收货人」，生效是「现在按哪儿看货」—— 给父母下单时切到父母家看货，而默认收货人仍是自己。 |
| `userNo` | `string` | 是 | 用户单号。**与  {@link  cUserNo }  同值**，后端两个字段双写（变更单 C1 / 决议 Q1）。 <p>命名统一到 `userNo`，而 c-app 还有一批地方读 `cUserNo` —— 双写让两端不必互相等待，前端改完（C2）即可删掉后者。 <p><b>此前这个字段只在后端有、契约里没声明</b>，于是它到端上就被丢掉了。 不报错、界面也看不出来 —— 直到 C-AC-08 加了一条也返回 `UserVO` 的端点， 契约字段棘轮才第一次看见它（见 biz-contract-fields.test.ts）。 |
| `cUserNo` | `string` | 是 | C 端用户单号。前缀 `cUser` 是有意的：B 端商家、平台 STAFF 是**另外两个账号池**，单号不通用 |
| `nickname` | `string` | 是 | 昵称。微信授权取来的，用户可改 |
| `nicknameSet` | `boolean` | 是 | 昵称是**用户自己设的**吗。false = 还是建户时的占位名。 <p>为什么需要这个布尔而不是在端上比字符串：判据的来源必须和后端写进去的 那个默认值是同一个（后端的 {@code UsrAccount.DEFAULT_NICKNAME}）。 端上自己比一遍的话，默认值一改，所有人的「设置昵称」入口静默消失。 <p>线上实况（2026-10-05）：23 个账号 23 个都是 false —— 还没有人设过昵称。 |
| `avatar` | `string` | 是 | 头像 URL |
| `phone` | `string` | 是 | 手机号。已脱敏（中间四位星号），完整号码不下发到端上 |
| `communityNo` | `string` | 否 | 当前绑定的社区。未绑定时为空 —— 首页的商品可见范围依赖它 |
| `pickupNo` | `string` | 否 | 默认自提点。下单时预选，用户可改 |
| `merchantNo` | `string` | 否 | 常去的店。与 communityNo 正交 —— 可以在 A 社区却常买 B 店（ADR-004 §5.1） |
| `merchantRole` | `OWNER` \| `STAFF` \| `null` | 否 | 经营身份：`OWNER`（自己的店）/ `STAFF`（别人的店里的员工）/ 空（不是商家）。 <p><b>只有 `/mp/user/profile` 会填它</b>，别的返回 User 的端点（登录、绑号、改资料） 一律为空 —— 判这一项后端要多查两次，而需要它的只有「我的」那一页。 所以别拿登录返回的那个 user 去判，它恒为空。 <p><b>不能用  {@link  merchantNo }  代替</b>：那是 `usr_account.entity_no`（常去的店）， 而**店员那一行与他的 C 端账号之间没有任何一列相连** —— 店员是店主在后台 录手机号加进来的。靠它判的话，一个已经在两家店当店长的人， 在「我的」页看到的仍然是「我也想开店」（2026-10-08 真机上撞到的就是这个）。 |

### UserCard

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cardNo` | `string` | 是 | 卡号。核销时出示的就是它 |
| `goodsNo` | `string` | 是 | 购买时的商品单号 |
| `title` | `string` | 是 | 卡名快照 |
| `cover` | `string` | 是 | 卡面图 |
| `balanceMinor` | `number` | 否 | 储值卡剩余额度（最小货币单位） |
| `timesLeft` | `number` | 否 | 次卡剩余次数 |
| `expireAt` | `number` | 是 | 过期时间。过期后余额/次数作废 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 购卡时锁定的货币，不随用户切市场变化 |

### UserCoupon

领到手的那张券（`mkt_user_coupon` 的一行）。 与  {@link  Coupon }  的关系：Coupon 是**模板**（活动配的那张）， UserCoupon 是**某个人手里的那一张**。领取接口返回的是后者 —— 契约此前写成返回 Coupon，而后端一直返回这个形状，字段一个都对不上。 页面恰好不读返回值（领完重拉列表），所以没人撞上；但契约说的是假话。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `coupon` | [`Coupon`](#coupon) | 是 | 券模板快照 |
| `status` | `string` | 是 | UNUSED / USED / EXPIRED |
| `usableNow` | `boolean` | 是 | 当前这笔订单能不能用它 —— 由服务端算，端上不要自己判门槛 |
| `receivedAt` | `number` | 是 | 领取时刻 |
| `usedAt` | `number` | 否 | 核销/使用时刻。空 = 还没用 |

### VirtualSpec

虚拟商品属性（VIRTUAL）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `deliverDesc` | `string` | 是 | 发放说明，如「支付后 1 分钟内短信发码」 |

### VisitedMerchant

消费过的商家（「我买过的」列表用）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 收藏列表的实际门店号，主体编号仍为 merchantNo。 |
| `merchantNo` | `string` | 是 | 商家单号。贯穿商品/订单/评价/结算，是多商家模型的主线（ADR-001） |
| `selfOperated` | `boolean` | 否 | 这单是不是**平台自营**（销售主体是平台）。 **必须显示出来 —— 电商法 §37 要求平台以显著方式区分标记自营业务， 不得误导消费者。这是法定义务，不是产品选择。** 而它同时是资金模式合法性的一部分：归集路径下平台是销售主体， 页面上却让消费者以为在跟商家交易，四流就不一致了（ADR-017 §3.4）。 ⚠️ 自营时**商家信息照常展示**（供货商、产地、门店、评分）—— 要禁的是把销售方指给商家的**表述**，不是商家信息本身。 见 `packages/shared/tests/seller-statement.test.ts` 的禁用词表。 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo URL |
| `rating` | `number` | 是 | 综合评分，0–5，保留一位小数。**0 分要配合 `ratingCount` 一起看** |
| `ratingCount` | `number` | 是 | 参与评分的评价条数 |
| `verified` | `boolean` | 是 | 是否通过资质认证 |
| `breachCount` | `number` | 是 | 选定报价后不履约的次数。>0 会在报价卡上公示 —— 事后信用替代事前审核 |
| `type` | [`MerchantType`](#merchanttype) | 是 | 商家类型：平台自营 / 企业 / 个体 |
| `desc` | `string` | 是 | 店铺简介 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围 —— 邻里购物的核心约束：**商家是有服务半径的**。 隔壁区的生鲜店对我没有意义，它送不到我的自提点。见 SERVICE_SCOPE。 |
| `serviceCommunityNos` | `string`\[\] | 是 | 覆盖哪些社区。**仅 scope=COMMUNITY 时有意义**，其余情况忽略 |
| `serviceCityCode` | `string` | 否 | 覆盖哪个城市。**仅 scope=CITY 时有意义** |
| `distance` | `number` | 否 | 距当前社区的距离（米）。由服务端按用户当前社区算好下发，端上不自己算 |
| `salesCount` | `number` | 是 | 累计订单量（评分权重之一） |
| `goodsCount` | `number` | 是 | 在售商品数 |
| `favoriteCount` | `number` | 否 | 多少人收藏了这家店。**0 时端上不显示** —— 收藏功能上线至今线上 0 行，显示「0 人收藏」等于自曝冷启动 （与不显示成交数同一个取向，TDD-C 端裂变与商家招募 §8.2 批 2）。 |
| `address` | `string` | 否 | 店铺地址。纯线上商家可能没有 |
| `openHours` | `string` | 否 | 营业时间文案 |
| `joinedAt` | `number` | 是 | 入驻时间 |
| `tags` | `string`\[\] | 是 | 店铺标签，如「生鲜」「次日达」。展示用，不参与筛选 |
| `scores` | `object`（见下） | 是 | 分维度评分：商品/服务/时效 |
| `orderCount` | `number` | 是 | 在该商家的下单次数 |
| `lastOrderAt` | `number` | 是 | 最近一次下单时间 |

`scores` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goods` | `number` | 是 | — |
| `service` | `number` | 是 | — |
| `speed` | `number` | 是 | — |

### WxPhoneLoginReq

Phone authorization is verified on the server; new number registers, existing number logs in.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phoneCode` | `string` | 是 | 微信手机号授权凭证，由服务端向微信验证 |
| `inviterNo` | `string` | 否 | 邀请人编号，无邀请来源时不传 |
| `merchantNo` | `string` | 否 | 邀请或登录入口关联的商家编号，可不传 |
| `agreed` | `boolean` | 否 | 是否已同意用户协议和隐私政策 |

### WxPhoneLoginResp

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。后续请求放 `Authorization: Bearer <token>` |
| `user` | [`User`](#user) | 是 | 登录用户档案 |
| `isNewUser` | `boolean` | 是 | 本次手机号认证是否新建了用户 |
| `wxRelation` | `linked` \| `pending` | 是 | 微信身份已关联或等待安全关联，pending不覆盖已有账号归属 |

### WxPhoneReq

微信一键授权：端上只拿得到 code，换号在后端做

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | 短信/微信下发的验证码 |
