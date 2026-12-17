# B 端 API 详情 · b-app（商家端）

> 由 `npm run gen:api-detail` 从 OpenAPI 生成，**请勿手改**。
> 契约源：[`openapi-b.yaml`](openapi-b.yaml)　总表：[API 清单](API清单.md)

> 商家注册登录、建店、进件和门店商业只读接口的后端实现与响应示例见 [B 端基础链路对接文档](B端基础链路-对接文档.md)。付费购买、升级、续费仍为后续范围。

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

### activities

#### GET `/biz/activities`

活动列表　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreActivity`](#storeactivity)\[\]


#### POST `/biz/activities`

建 / 改活动（敞口在这一步算清）　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreActivity`](#storeactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 活动号 |
| `name` | `string` | 是 | 活动名。商家自己起，出现在活动列表与冲突提示里 |
| `goal` | `string,null` | 否 | `ACQUIRE` 拉新 / `WAKEUP` 唤回 / `CLEAR` 清库存 / `BASKET` 提客单。只影响建的时候的默认值 |
| `storeNo` | `string,null` | 否 | 限定到某一家门店。空 = 主体下所有门店 |
| `triggerType` | `string` | 是 | `NONE` / `AMOUNT` 满额 / `QTY` 件数 / `GOODS` 命中商品 / `GROUP` 拼够人数成团 |
| `triggerAmountMinor` | `number,null` | 否 | 满额门槛（分）。triggerType=AMOUNT 时用 |
| `triggerQty` | `number,null` | 否 | 满件门槛。triggerType=QTY 时用 |
| `benefitType` | `string` | 是 | `CUT` 减钱 / `PRICE` 改单价 / `GIFT` 送商品 / `COUPON` 发券 |
| `benefitAmountMinor` | `number,null` | 否 | 优惠金额（分）。CUT 是减多少，PRICE 是改成多少 |
| `benefitQty` | `number,null` | 否 | 赠品件数。benefitType=GIFT 时用 |
| `benefitRef` | `string,null` | 否 | 赠品商品号或券号，随 benefitType 变 |
| `scheduleType` | `string` | 是 | `ONE_OFF` 短期 / `ALWAYS_ON` 长期 / `RECURRING` 周期 |
| `startAt` | `number,null` | 否 | 开始时刻（毫秒） |
| `endAt` | `number,null` | 否 | 结束时刻（毫秒） |
| `scheduleRule` | `string,null` | 否 | RECURRING 的 JSON：`{"weekdays":[3],"from":"08:00","to":"20:00"}` |
| `quota` | `number,null` | 否 | 限量：这个活动最多优惠多少单。空 = 不限量 |
| `quotaUsed` | `number` | 是 | 已用掉的限量 |
| `quotaLeft` | `number,null` | 否 | 还剩多少 = quota - quotaUsed。不限量时为空 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 —— 用尽后自动停，已享受的不回收 |
| `budgetUsedMinor` | `number` | 是 | 已花掉的预算（分） |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 限量 × 单次优惠。建活动页要显示它 |
| `audiences` | `object`（见下）\[\] | 是 | 空数组 = **对所有人生效**。老活动迁过来就是这个状态 |
| `goodsNos` | `string`\[\] | 是 | 参与的商品。空 = 全店商品都参与 |
| `status` | `string` | 是 | `DRAFT` / `RUNNING` / `PAUSED` / `ENDED` |
| `endedReason` | `string,null` | 否 | `EXPIRED` / `QUOTA` / `BUDGET` / `MANUAL`。商家问「怎么停了」要有答案 |
| `liveNow` | `boolean` | 是 | 此刻是不是真的在生效。**与 status 分开**：周期活动在非时段里 status 仍是 RUNNING， 而商家问的是「现在减不减」。 |
| `cutoffTime` | `string,null` | 否 | 社区集单（`CUTOFF`）：每期截单时刻 HH:mm，市场时区 |
| `pickupOffset` | `number,null` | 否 | 社区集单：提货日 = 截单日 + N 天，缺省 1 |
| `pickupFrom` | `string,null` | 否 | 社区集单：提货日几点起可取 HH:mm |
| `minQty` | `number,null` | 否 | 社区集单：起订量（份）。空 = 不设，截单即成 |
| `periodQuota` | `number,null` | 否 | 社区集单：每期份数上限。空 = 不限 |
| `decideHours` | `number,null` | 否 | 社区集单：未达起订量时的处理时限（小时）。空 = 平台缺省 14，每个活动可单独配 |
| `groupHours` | `number,null` | 否 | 拼团（`GROUP`）：开团后多少小时内成团。空 = 24 |
| `rules` | [`ActivityRuleItem`](#activityruleitem)\[\] \| `null` | 否 | 自己组合（COMBO）的条件与优惠；其余玩法为空 |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |


#### GET `/biz/activities/{activityNo}`

活动详情　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreActivity`](#storeactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 活动号 |
| `name` | `string` | 是 | 活动名。商家自己起，出现在活动列表与冲突提示里 |
| `goal` | `string,null` | 否 | `ACQUIRE` 拉新 / `WAKEUP` 唤回 / `CLEAR` 清库存 / `BASKET` 提客单。只影响建的时候的默认值 |
| `storeNo` | `string,null` | 否 | 限定到某一家门店。空 = 主体下所有门店 |
| `triggerType` | `string` | 是 | `NONE` / `AMOUNT` 满额 / `QTY` 件数 / `GOODS` 命中商品 / `GROUP` 拼够人数成团 |
| `triggerAmountMinor` | `number,null` | 否 | 满额门槛（分）。triggerType=AMOUNT 时用 |
| `triggerQty` | `number,null` | 否 | 满件门槛。triggerType=QTY 时用 |
| `benefitType` | `string` | 是 | `CUT` 减钱 / `PRICE` 改单价 / `GIFT` 送商品 / `COUPON` 发券 |
| `benefitAmountMinor` | `number,null` | 否 | 优惠金额（分）。CUT 是减多少，PRICE 是改成多少 |
| `benefitQty` | `number,null` | 否 | 赠品件数。benefitType=GIFT 时用 |
| `benefitRef` | `string,null` | 否 | 赠品商品号或券号，随 benefitType 变 |
| `scheduleType` | `string` | 是 | `ONE_OFF` 短期 / `ALWAYS_ON` 长期 / `RECURRING` 周期 |
| `startAt` | `number,null` | 否 | 开始时刻（毫秒） |
| `endAt` | `number,null` | 否 | 结束时刻（毫秒） |
| `scheduleRule` | `string,null` | 否 | RECURRING 的 JSON：`{"weekdays":[3],"from":"08:00","to":"20:00"}` |
| `quota` | `number,null` | 否 | 限量：这个活动最多优惠多少单。空 = 不限量 |
| `quotaUsed` | `number` | 是 | 已用掉的限量 |
| `quotaLeft` | `number,null` | 否 | 还剩多少 = quota - quotaUsed。不限量时为空 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 —— 用尽后自动停，已享受的不回收 |
| `budgetUsedMinor` | `number` | 是 | 已花掉的预算（分） |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 限量 × 单次优惠。建活动页要显示它 |
| `audiences` | `object`（见下）\[\] | 是 | 空数组 = **对所有人生效**。老活动迁过来就是这个状态 |
| `goodsNos` | `string`\[\] | 是 | 参与的商品。空 = 全店商品都参与 |
| `status` | `string` | 是 | `DRAFT` / `RUNNING` / `PAUSED` / `ENDED` |
| `endedReason` | `string,null` | 否 | `EXPIRED` / `QUOTA` / `BUDGET` / `MANUAL`。商家问「怎么停了」要有答案 |
| `liveNow` | `boolean` | 是 | 此刻是不是真的在生效。**与 status 分开**：周期活动在非时段里 status 仍是 RUNNING， 而商家问的是「现在减不减」。 |
| `cutoffTime` | `string,null` | 否 | 社区集单（`CUTOFF`）：每期截单时刻 HH:mm，市场时区 |
| `pickupOffset` | `number,null` | 否 | 社区集单：提货日 = 截单日 + N 天，缺省 1 |
| `pickupFrom` | `string,null` | 否 | 社区集单：提货日几点起可取 HH:mm |
| `minQty` | `number,null` | 否 | 社区集单：起订量（份）。空 = 不设，截单即成 |
| `periodQuota` | `number,null` | 否 | 社区集单：每期份数上限。空 = 不限 |
| `decideHours` | `number,null` | 否 | 社区集单：未达起订量时的处理时限（小时）。空 = 平台缺省 14，每个活动可单独配 |
| `groupHours` | `number,null` | 否 | 拼团（`GROUP`）：开团后多少小时内成团。空 = 24 |
| `rules` | [`ActivityRuleItem`](#activityruleitem)\[\] \| `null` | 否 | 自己组合（COMBO）的条件与优惠；其余玩法为空 |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |


#### PUT `/biz/activities/{activityNo}/status`

启停 / 结束　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreActivity`](#storeactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 活动号 |
| `name` | `string` | 是 | 活动名。商家自己起，出现在活动列表与冲突提示里 |
| `goal` | `string,null` | 否 | `ACQUIRE` 拉新 / `WAKEUP` 唤回 / `CLEAR` 清库存 / `BASKET` 提客单。只影响建的时候的默认值 |
| `storeNo` | `string,null` | 否 | 限定到某一家门店。空 = 主体下所有门店 |
| `triggerType` | `string` | 是 | `NONE` / `AMOUNT` 满额 / `QTY` 件数 / `GOODS` 命中商品 / `GROUP` 拼够人数成团 |
| `triggerAmountMinor` | `number,null` | 否 | 满额门槛（分）。triggerType=AMOUNT 时用 |
| `triggerQty` | `number,null` | 否 | 满件门槛。triggerType=QTY 时用 |
| `benefitType` | `string` | 是 | `CUT` 减钱 / `PRICE` 改单价 / `GIFT` 送商品 / `COUPON` 发券 |
| `benefitAmountMinor` | `number,null` | 否 | 优惠金额（分）。CUT 是减多少，PRICE 是改成多少 |
| `benefitQty` | `number,null` | 否 | 赠品件数。benefitType=GIFT 时用 |
| `benefitRef` | `string,null` | 否 | 赠品商品号或券号，随 benefitType 变 |
| `scheduleType` | `string` | 是 | `ONE_OFF` 短期 / `ALWAYS_ON` 长期 / `RECURRING` 周期 |
| `startAt` | `number,null` | 否 | 开始时刻（毫秒） |
| `endAt` | `number,null` | 否 | 结束时刻（毫秒） |
| `scheduleRule` | `string,null` | 否 | RECURRING 的 JSON：`{"weekdays":[3],"from":"08:00","to":"20:00"}` |
| `quota` | `number,null` | 否 | 限量：这个活动最多优惠多少单。空 = 不限量 |
| `quotaUsed` | `number` | 是 | 已用掉的限量 |
| `quotaLeft` | `number,null` | 否 | 还剩多少 = quota - quotaUsed。不限量时为空 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 —— 用尽后自动停，已享受的不回收 |
| `budgetUsedMinor` | `number` | 是 | 已花掉的预算（分） |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 限量 × 单次优惠。建活动页要显示它 |
| `audiences` | `object`（见下）\[\] | 是 | 空数组 = **对所有人生效**。老活动迁过来就是这个状态 |
| `goodsNos` | `string`\[\] | 是 | 参与的商品。空 = 全店商品都参与 |
| `status` | `string` | 是 | `DRAFT` / `RUNNING` / `PAUSED` / `ENDED` |
| `endedReason` | `string,null` | 否 | `EXPIRED` / `QUOTA` / `BUDGET` / `MANUAL`。商家问「怎么停了」要有答案 |
| `liveNow` | `boolean` | 是 | 此刻是不是真的在生效。**与 status 分开**：周期活动在非时段里 status 仍是 RUNNING， 而商家问的是「现在减不减」。 |
| `cutoffTime` | `string,null` | 否 | 社区集单（`CUTOFF`）：每期截单时刻 HH:mm，市场时区 |
| `pickupOffset` | `number,null` | 否 | 社区集单：提货日 = 截单日 + N 天，缺省 1 |
| `pickupFrom` | `string,null` | 否 | 社区集单：提货日几点起可取 HH:mm |
| `minQty` | `number,null` | 否 | 社区集单：起订量（份）。空 = 不设，截单即成 |
| `periodQuota` | `number,null` | 否 | 社区集单：每期份数上限。空 = 不限 |
| `decideHours` | `number,null` | 否 | 社区集单：未达起订量时的处理时限（小时）。空 = 平台缺省 14，每个活动可单独配 |
| `groupHours` | `number,null` | 否 | 拼团（`GROUP`）：开团后多少小时内成团。空 = 24 |
| `rules` | [`ActivityRuleItem`](#activityruleitem)\[\] \| `null` | 否 | 自己组合（COMBO）的条件与优惠；其余玩法为空 |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |


### activity-conflicts

#### POST `/biz/activity-conflicts`

这些商品已经在哪些活动里　🔒

**入参**：无

**出参**（`data`）

类型：[`ActivityConflict`](#activityconflict)\[\]


### after-sale

#### GET `/biz/after-sale`

待处理售后　🔒

**入参**：无

**出参**（`data`）

类型：[`AfterSale`](#aftersale)\[\]


#### GET `/biz/after-sale/{afterSaleNo}`

售后详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

**出参**（`data`）

类型：[`MerchantAfterSaleWorkItem`](#merchantaftersaleworkitem)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `afterSale` | [`AfterSale`](#aftersale) | 是 | 售后单 |
| `order` | [`Order`](#order) | 是 | 所属订单 |


#### POST `/biz/after-sale/{afterSaleNo}/approve`

同意售后　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

请求体：[`HandleAfterSaleReq`](#handleaftersalereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `remark` | `string` | 是 | 驳回理由，**必填**（后端 `@NotBlank`）：用户拿不到理由只能升级平台， 平台再回头问商家，多绕一圈。 字段名是 `remark` 不是 `reply` —— 后端 `BizAfterSaleController.RejectReq` 收的是它。 |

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


#### POST `/biz/after-sale/{afterSaleNo}/confirm-refund`

在途仅退款：商家确认退款　🔒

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


#### POST `/biz/after-sale/{afterSaleNo}/receive`

确认收到退货　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

请求体：[`ReceiveReturnReq`](#receivereturnreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receiptNo` | `string` | 是 | 本次退货验收号，重试必须复用。 |
| `lines` | `object`（见下）\[\] | 是 | 实际收到件数和质检结论，未收到的件数不要提交。 |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `receivedQty` | `number` | 是 | — |
| `quality` | `SALEABLE` \| `UNSALEABLE` | 是 | — |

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


#### POST `/biz/after-sale/{afterSaleNo}/reject`

驳回售后　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `afterSaleNo` | path | `string` | 是 | 售后单号 |

请求体：[`HandleAfterSaleReq`](#handleaftersalereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `remark` | `string` | 是 | 驳回理由，**必填**（后端 `@NotBlank`）：用户拿不到理由只能升级平台， 平台再回头问商家，多绕一圈。 字段名是 `remark` 不是 `reply` —— 后端 `BizAfterSaleController.RejectReq` 收的是它。 |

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


#### GET `/biz/after-sale/by-order/{orderNo}`

订单的当前售后　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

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


#### GET `/biz/after-sale/worklist`

分页售后待办　🔒

**入参**：无

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`MerchantAfterSaleWorkItem`](#merchantaftersaleworkitem)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


### app

#### GET `/common/app/version`

版本检查（最新版 / 最低支持版 / 更新说明）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `platform` | query | `string` | 是 | — |
| `build` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`AppVersionInfo`](#appversioninfo)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `platform` | [`AppPlatform`](#appplatform) | 是 | 归一后的平台 |
| `latest` | `string` | 是 | 最新版；空串 = 不提示更新 |
| `minSupported` | `string` | 是 | 最低支持版；低于它的包写请求会收到 10426 CLIENT_UPGRADE_REQUIRED |
| `notes` | `string`\[\] | 是 | 按 Accept-Language 取的更新说明，没填回落繁中 |
| `storeUrl` | `string,null` | 是 | 商店地址（只会是 App Store 或 Google Play 的 https 地址） |
| `upgradeRequired` | `boolean,null` | 是 | 只在请求带了 build 时有值；端上应以它为准 |


### appointment-slots

#### POST `/biz/appointment-slots/{slotNo}/close`

停约　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `slotNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`AppointmentSlot`](#appointmentslot)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `slotNo` | `string` | 是 | 时段号。**下单占的是它** |
| `storeNo` | `string` | 是 | 门店号 |
| `startAt` | `number` | 是 | 开始时刻（毫秒） |
| `endAt` | `number` | 是 | 结束时刻（毫秒） |
| `capacity` | `number` | 是 | 这一档能约几个人 |
| `booked` | `number` | 是 | 已约人数 |
| `remaining` | `number` | 是 | 还能核几次 |
| `status` | [`SlotStatus`](#slotstatus) | 是 | OPEN 可约 / CLOSED 停约。停约**不删行也不赶人** |


### auth

#### POST `/biz/auth/login`

商家登录　🔒

**入参**

请求体：[`MerchantLoginReqBody`](#merchantloginreqbody)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `grantType` | [`GrantType`](#granttype) | 是 | 登录方式。**商家池与 C 端用户池是两套账号**，同一手机号登两端是两个身份 |
| `principal` | `string` | 是 | `WX_MINI`: wx.login code；`PHONE_OTP`: 手机号 |
| `credential` | `string` | 否 | `PHONE_OTP`: 验证码 |
| `agreed` | `boolean` | 否 | 是否勾选了用户协议与隐私政策 —— 注册的合规前置，服务端要留痕。 登录页一直在发（`{ ...req }` 把 `LoginReq.agreed` 带了出去）， **漏的是这里没声明**，于是生成的 OpenAPI 里没有它，而后端 `LoginReq` 有。 这类漏声明比漏发更难发现：联调时一切正常，直到有人照着 spec 写另一个客户端。 |

**出参**（`data`）

类型：[`MerchantLoginResp`](#merchantloginresp)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。**商家池与 C 端用户池是两套账号**，token 不通用 |
| `merchant` | [`MerchantProfile`](#merchantprofile) | 是 | 商家档案 |


#### POST `/biz/auth/otp/send`

发送验证码　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/auth/password`

设置登录密码　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/auth/password`

是否已设密码　🔒

**入参**：无

**出参**（`data`）

类型：[`HasPasswordResp`](#haspasswordresp)


#### POST `/biz/auth/staff-login`

员工登录　🔒

**入参**

请求体：[`StaffLoginReq`](#staffloginreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | 员工的登录手机号（老板在员工管理里加的那个） |
| `code` | `string` | 是 | 短信验证码 |

**出参**（`data`）

类型：[`MerchantLoginResp`](#merchantloginresp)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。**商家池与 C 端用户池是两套账号**，token 不通用 |
| `merchant` | [`MerchantProfile`](#merchantprofile) | 是 | 商家档案 |


#### POST `/common/auth/automation`

密钥票据换会话（自动化测试，ADR-027）　🔒

**入参**：无

**出参**（`data`）

类型：[`AutomationSession`](#automationsession)


### brand

#### GET `/biz/brand`

品牌详情（brandNo 走查询串）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `brandNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`Brand`](#brand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the resource's management-scope bindings. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this brand. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `logo` | `string` | 否 | Brand logo URL; null clears the configured logo. |
| `storeCount` | `number` | 否 | Number of stores currently bound to this brand. |
| `createdAt` | `string` | 否 | Resource creation time returned by the server. |
| `updatedAt` | `string` | 否 | Time the resource was last updated; null when it has never changed. |
| `createdByLabel` | `string` | 否 | Display label of the operator who created the resource. |
| `updatedByLabel` | `string` | 否 | Display label of the operator who last updated the resource. |
| `actions` | `string`\[\] | 否 | Actions currently permitted by the server for this resource. |


#### PUT `/biz/brand`

修改品牌（brandNo 走请求体）　🔒

**入参**

请求体：[`ManagementBrandEditReq`](#managementbrandeditreq)

**出参**（`data`）

类型：[`Brand`](#brand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the resource's management-scope bindings. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this brand. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `logo` | `string` | 否 | Brand logo URL; null clears the configured logo. |
| `storeCount` | `number` | 否 | Number of stores currently bound to this brand. |
| `createdAt` | `string` | 否 | Resource creation time returned by the server. |
| `updatedAt` | `string` | 否 | Time the resource was last updated; null when it has never changed. |
| `createdByLabel` | `string` | 否 | Display label of the operator who created the resource. |
| `updatedByLabel` | `string` | 否 | Display label of the operator who last updated the resource. |
| `actions` | `string`\[\] | 否 | Actions currently permitted by the server for this resource. |


#### GET `/biz/brand/audit-events`

品牌操作记录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `brandNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`ManagementAuditPage`](#managementauditpage)

_无字段_


#### POST `/biz/brand/status-changes`

品牌启停　🔒

**入参**

请求体：[`ManagementBrandStatusReq`](#managementbrandstatusreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `brandNo` | `string` | 是 | Brand identifier; scope identifiers go in the query string or body, never the path. |
| `targetStatus` | `ACTIVE` \| `INACTIVE` | 是 | Requested lifecycle state; server checks permitted transitions. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `reason` | `string` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

**出参**（`data`）

类型：[`Brand`](#brand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the resource's management-scope bindings. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this brand. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `logo` | `string` | 否 | Brand logo URL; null clears the configured logo. |
| `storeCount` | `number` | 否 | Number of stores currently bound to this brand. |
| `createdAt` | `string` | 否 | Resource creation time returned by the server. |
| `updatedAt` | `string` | 否 | Time the resource was last updated; null when it has never changed. |
| `createdByLabel` | `string` | 否 | Display label of the operator who created the resource. |
| `updatedByLabel` | `string` | 否 | Display label of the operator who last updated the resource. |
| `actions` | `string`\[\] | 否 | Actions currently permitted by the server for this resource. |


### brands

#### GET `/biz/brands`

品牌列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `keyword` | query | `string` | 否 | 搜索关键词 |

**出参**（`data`）

类型：[`ManagementBrandPage`](#managementbrandpage)

_无字段_


#### POST `/biz/brands`

创建品牌　🔒

**入参**

请求体：[`ManagementBrandCreateReq`](#managementbrandcreatereq)

**出参**（`data`）

类型：[`Brand`](#brand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the resource's management-scope bindings. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this brand. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `logo` | `string` | 否 | Brand logo URL; null clears the configured logo. |
| `storeCount` | `number` | 否 | Number of stores currently bound to this brand. |
| `createdAt` | `string` | 否 | Resource creation time returned by the server. |
| `updatedAt` | `string` | 否 | Time the resource was last updated; null when it has never changed. |
| `createdByLabel` | `string` | 否 | Display label of the operator who created the resource. |
| `updatedByLabel` | `string` | 否 | Display label of the operator who last updated the resource. |
| `actions` | `string`\[\] | 否 | Actions currently permitted by the server for this resource. |


### business-types

#### GET `/biz/business-types/{typeCode}/plans`

本店行业的门店套餐与价格　🔒

**入参**：无

**出参**（`data`）

类型：[`MallPlanCatalog`](#mallplancatalog)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `businessTypeCode` | `string` | 是 | 本店所属行业编码。 |
| `plans` | [`MallPlanCard`](#mallplancard)\[\] | 是 | 适用于该行业的已发布方案。 |


### campaign

#### GET `/biz/campaign`

营销活动列表　🔒

**入参**：无

**出参**（`data`）

类型：[`MarketingCampaign`](#marketingcampaign)\[\]


#### POST `/biz/campaign`

新建/编辑活动　🔒

**入参**

请求体：[`SaveCampaignReqBody`](#savecampaignreqbody)

_无字段_

**出参**（`data`）

类型：[`MarketingCampaign`](#marketingcampaign)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `campaignNo` | `string` | 是 | 活动单号 |
| `merchantNo` | `string` | 是 | 所属商家。活动是店铺级的，不跨店 |
| `type` | [`CampaignType`](#campaigntype) | 是 | 活动类型，决定下面哪几个可选字段有意义 |
| `name` | `string` | 是 | 活动名，展示给用户 |
| `status` | [`CampaignStatus`](#campaignstatus) | 是 | 活动状态 |
| `startAt` | `number` | 是 | 生效开始时间 |
| `endAt` | `number` | 是 | 生效结束时间 |
| `thresholdMinor` | `number` | 否 | 门槛：满多少（最小货币单位）。FLASH / BUY_GIFT 不用 |
| `discountMinor` | `number` | 否 | 优惠额：COUPON / FULL_CUT 用（最小货币单位） |
| `flashPriceMinor` | `number` | 否 | FLASH：活动价（最小货币单位） |
| `buyN` | `number` | 否 | BUY_GIFT：购买件数门槛 N |
| `giftM` | `number` | 否 | BUY_GIFT：赠送件数 M |
| `goodsNos` | `string`\[\] | 是 | 参与商品；空 = 全店 |
| `totalCount` | `number` | 否 | COUPON：发放总量。**预算上限，防止发穿** |
| `takenCount` | `number` | 否 | COUPON：已被领取的数量 |
| `usedCount` | `number` | 是 | 已核销/已使用次数，衡量效果 |
| `storeNo` | `string` | 否 | 只对这家门店生效；**空 = 全主体**（存量活动都是它）。 多门店商家必须看得见 —— 否则两条同名的「开业满减」分不清是哪家店的。 |


#### POST `/biz/campaign/{campaignNo}/toggle`

活动启停　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `campaignNo` | path | `string` | 是 | 活动单号 |

请求体：[`ToggleCampaignReq`](#togglecampaignreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `running` | `boolean` | 是 | 目标状态：true 启动、false 暂停。暂停不影响已领取的券 |

**出参**（`data`）

类型：[`MarketingCampaign`](#marketingcampaign)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `campaignNo` | `string` | 是 | 活动单号 |
| `merchantNo` | `string` | 是 | 所属商家。活动是店铺级的，不跨店 |
| `type` | [`CampaignType`](#campaigntype) | 是 | 活动类型，决定下面哪几个可选字段有意义 |
| `name` | `string` | 是 | 活动名，展示给用户 |
| `status` | [`CampaignStatus`](#campaignstatus) | 是 | 活动状态 |
| `startAt` | `number` | 是 | 生效开始时间 |
| `endAt` | `number` | 是 | 生效结束时间 |
| `thresholdMinor` | `number` | 否 | 门槛：满多少（最小货币单位）。FLASH / BUY_GIFT 不用 |
| `discountMinor` | `number` | 否 | 优惠额：COUPON / FULL_CUT 用（最小货币单位） |
| `flashPriceMinor` | `number` | 否 | FLASH：活动价（最小货币单位） |
| `buyN` | `number` | 否 | BUY_GIFT：购买件数门槛 N |
| `giftM` | `number` | 否 | BUY_GIFT：赠送件数 M |
| `goodsNos` | `string`\[\] | 是 | 参与商品；空 = 全店 |
| `totalCount` | `number` | 否 | COUPON：发放总量。**预算上限，防止发穿** |
| `takenCount` | `number` | 否 | COUPON：已被领取的数量 |
| `usedCount` | `number` | 是 | 已核销/已使用次数，衡量效果 |
| `storeNo` | `string` | 否 | 只对这家门店生效；**空 = 全主体**（存量活动都是它）。 多门店商家必须看得见 —— 否则两条同名的「开业满减」分不清是哪家店的。 |


### category

#### GET `/biz/category/tree`

类目树（选类目）　🔒

**入参**：无

**出参**（`data`）

类型：[`Category`](#category)\[\]


### chains

#### GET `/biz/chains`

连锁列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `keyword` | query | `string` | 否 | 搜索关键词 |

**出参**（`data`）

类型：[`ManagementChainPage`](#managementchainpage)

_无字段_


### communities

#### GET `/biz/communities`

可选社区（设经营范围用）　🔒

**入参**：无

**出参**（`data`）

类型：[`Community`](#community)\[\]


#### GET `/biz/communities/applies`

我提报过的小区　🔒

**入参**：无

**出参**（`data`）

类型：[`CommunityApply`](#communityapply)\[\]


#### POST `/biz/communities/apply`

提报平台还没有的小区　🔒

**入参**：无

**出参**（`data`）

类型：[`CommunityApply`](#communityapply)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | `string,null` | 否 | 提报地点的种类，与地点目录一致 |
| `originCode` | `string,null` | 否 | 对应官方聚落/地点的来源编号 |
| `located` | `boolean` | 否 | 服务端是否已确认坐标定位 |
| `latE6` | `number,null` | 否 | 已确认纬度，百万分之一度 |
| `lngE6` | `number,null` | 否 | 已确认经度，百万分之一度 |
| `fallbackLatE6` | `number,null` | 否 | 定位失败时用户提交的参考纬度，不代表已确认定位 |
| `fallbackLngE6` | `number,null` | 否 | 定位失败时用户提交的参考经度 |
| `applyNo` | `string` | 是 | 提报单业务键 |
| `merchantNo` | `string` | 是 | 提报的商家 |
| `merchantName` | `string` | 是 | 商家名。运营看着一串 M20260811… 判断不了任何事 |
| `name` | `string` | 是 | 小区名，商家填 |
| `address` | `string` | 否 | 地址。运营靠它判断这是不是已有社区的另一个叫法 —— 批重了商家会分不清该勾哪个 |
| `regionCode` | `string` | 否 | 商家选的区划，**只是建议** —— 最终以运营裁决时填的为准 |
| `regionPath` | `string` | 否 | 区划整条路径名。「北山街道」全国有好几个，光末级判断不了是不是同一个地方 |
| `note` | `string` | 否 | 补充说明：为什么要开这个点 |
| `status` | [`CommunityApplyStatus`](#communityapplystatus) | 是 | 待审 / 已建社区 / 已驳回。裁完即终态 |
| `communityNo` | `string` | 否 | 通过后建出来的社区号；待审与驳回时为空 |
| `reason` | `string` | 否 | 驳回原因，**原样展示给商家** —— 不给理由他只会原样再提一次 |
| `submittedAt` | `number` | 是 | 提报时间（毫秒时间戳） |


#### POST `/biz/communities/from-map`

地图上选中的小区直接开通　🔒

**入参**：无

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


### context

#### GET `/biz/context`

我的作用域与权限　🔒

**入参**：无

**出参**（`data`）

类型：[`BizScope`](#bizscope)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 当前用户所属的商家主体 |
| `currentStoreNo` | `string` | 是 | 当前选中的门店。 **切门店后要重新拉这个接口** —— 角色跟着门店走：同一个人可能在 A 店是店长、 B 店是店员，权限跟着变。不重拉的话，界面按上一家店的权限渲染。 |
| `owner` | `boolean` | 是 | 是不是老板（主体所有者）。老板不受门店角色限制 |
| `storeNos` | `string`\[\] | 是 | 我能管哪些门店。空 = 只能看当前这家 |
| `pickupNos` | `string`\[\] | 是 | 我能核销哪些自提点 |
| `groupNos` | `string`\[\] | 是 | 我发起了哪些团。**第三个作用域**，与门店 / 自提点正交 |
| `staffRoles` | [`StaffRole`](#staffrole) \| `string`\[\] | 是 | 我在**当前门店**持有的角色（可多个）。老板恒为 `["OWNER"]` |
| `staffRoleNames` | [`Record_string_string`](#record_string_string) | 否 | 当前门店角色码对应的商家自定义名称，仅供展示，鉴权使用 perms。 |
| `categoryCodes` | `string`\[\] | 否 | 主体已获批的经营类目码（如 `["FRESH_VEG"]`）。 **与门店货架是两件事**：这是平台批的证（能不能卖这一类）， 货架是商家自己摆的（店里怎么摆）。 |
| `userNo` | `string` | 否 | 登录用户号（手持 POS 统一登录，TDD-POS统一登录与角色权限 S-3） |
| `staffNo` | `string` | 否 | 员工号 = `mch_account_no`；属主也有。刷卡收款、退款、店长授权里的操作人都是它 |
| `displayName` | `string` | 否 | 显示名：员工姓名，取不到时用手机或邮箱 |
| `employeeCode` | `string,null` | 否 | 工号（商家自定）；没设时为 null |
| `pinEnabled` | `boolean` | 否 | 本主体是否开了收银 PIN（S-3b）；关着时 PIN 可以设但不用于锁屏 |
| `loginCode` | `string,null` | 否 | 当前门店的门店代码（8 位，员工门店代码登录用；19 号方案 A5） |
| `switches` | [`Record_string_boolean`](#record_string_boolean) | 否 | 平台开关里与商家侧有关的那几个（后端 `/biz/context` 下发）。 <p>`categoryGate`：类目资质校验**是否真的拦人**。 <p>此前这是 `b-app/src/shared/flags.ts` 里的编译期常量，运营改一次开关要重新 打包发版；更糟的是它与后端那份不同步时，症状是「点不动一个其实能按的按钮」 或者「点下去吃一句说不清缘由的报错」—— 两种都难查，因为界面与后端各自看起来都对。 <p>取不到时按 **false（不拦）** 处理：与后端默认值一致，且宁可放行也不要 凭一个拿不到的开关把商家挡在门外。 |
| `perms` | `string`\[\] | 是 | 这些角色合起来的权限码，**已取并集**（老板是 `["*"]`）。 端上照它裁剪入口，**不要自己按角色再推一遍** —— 两处各推一次迟早分岔， 而分岔的表现是「看得见但点了报错」。 |
| `actorNo` | `string` | 否 | 当前登录的操作人号，与外部记账 `recordedBy`、`history[].by` 等「谁做的」字段**同一个值** （店主是 C 端用户号，手机号登录的店员是店员账号号）。端上拿它比对显示「我」。 老后端不下发 → 当成不认识，显示「店內人員」。 |


### coupon-issues

#### GET `/biz/coupon-issues`

发放记录（含跳过明细）　🔒

**入参**：无

**出参**（`data`）

类型：[`CouponIssueBatch`](#couponissuebatch)\[\]


### coupon-redeem

#### POST `/biz/coupon-redeem`

到店核销一次（不可撤销）　🔒

**入参**：无

**出参**（`data`）

类型：[`CouponRedeemResult`](#couponredeemresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `timesUsed` | `number` | 是 | 已核销次数 |
| `remaining` | `number` | 是 | 还能核几次 |
| `usedUp` | `boolean` | 是 | 次数用尽 |
| `duplicated` | `boolean` | 是 | 为真 = 店员**连点了两下**（3 秒窗口内），不是第二次核销 —— 报错会让他以为没成功，于是再按一次 |


#### GET `/biz/coupon-redeem/{code}`

先看：这张券能不能核　🔒

**入参**：无

**出参**（`data`）

类型：[`CouponRedeemView`](#couponredeemview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitText` | `string` | 是 | 「减 3 元」「8.5 折」「兑换」这种人话，后端拼好 |
| `phoneTail` | `string,null` | 否 | 持券人手机号后四位。**完整号不下发** |
| `phoneMasked` | `string,null` | 否 | 持券人的脱敏号 138****8000，店员当面核对是不是本人 |
| `expireAt` | `number` | 是 | 过期时刻（毫秒） |
| `timesTotal` | `number` | 是 | 一张券可核几次。次卡看这个数，普通券恒为 1 |
| `timesUsed` | `number` | 是 | 已核销次数 |
| `remaining` | `number` | 是 | 还能核几次。次卡看这个数 |
| `redeemable` | `boolean` | 是 | 此刻能不能核。不能时看 reason |
| `reason` | `string,null` | 否 | 不能核销时的原因码：`EXPIRED` / `USED_UP` / `REVOKED` / `NOT_STORE_CODE` / `COUPON_INACTIVE` |


### coupons

#### GET `/biz/coupons`

券列表　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantCoupon`](#merchantcoupon)\[\]


#### POST `/biz/coupons`

建券 / 改券（敞口在这一步算清）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantCoupon`](#merchantcoupon)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitMode` | `string` | 是 | `CASH` 现金 / `PERCENT` 折扣 / `GIFT` 兑换 / `FREE_SHIP` 免运费 |
| `benefitValue` | `number` | 是 | CASH = 面额（分）；PERCENT = **万分比**，8500 表示八五折（顾客付 85%） |
| `benefitCapMinor` | `number,null` | 否 | 折扣封顶（分）。PERCENT 必填 —— 不封顶的敞口随订单金额无限放大 |
| `benefitRef` | `string,null` | 否 | GIFT 兑换哪件商品 |
| `minAmountMinor` | `number,null` | 否 | 用券门槛：订单满多少分。空 = 无门槛 |
| `minQty` | `number,null` | 否 | 用券门槛：订单满几件。与 minAmountMinor **同时生效**，不是二选一 |
| `scopeType` | `string` | 是 | `ALL` / `STORE` / `CATEGORY` / `GOODS`。**下单抵扣的券只能是前两种** |
| `scopeRefs` | `string`\[\] | 是 | 限定到哪些类目号或商品号，随 scopeType 变 |
| `scopeDesc` | `string,null` | 否 | 适用范围的**文案**。⚠️ 只是给人看的一句话，**不是校验依据** —— 判的是 scopeType/scopeRefs |
| `validityMode` | `string` | 是 | `ABSOLUTE` 固定起止 / `RELATIVE` 领取后 N 天 |
| `startAt` | `number,null` | 否 | 生效时刻（毫秒）。FIXED 用 |
| `endAt` | `number,null` | 否 | 失效时刻（毫秒）。FIXED 用 |
| `validDays` | `number,null` | 否 | 领取后有效天数。RELATIVE 用 |
| `issueMode` | `string` | 是 | `CENTER` 领券中心 / `TARGETED` 定向发 / `ACTIVITY` 活动发 |
| `redeemMode` | `string` | 是 | `ORDER` 下单抵扣 / `STORE_CODE` 到店出示核销 |
| `timesTotal` | `number` | 是 | 一张能用几次。>1 就是次卡（豆浆 5 杯） |
| `totalCount` | `number,null` | 否 | 发行量。空 = 不限（只有定向发放允许） |
| `receivedCount` | `number` | 是 | 已领取数 |
| `perUserLimit` | `number` | 是 | 每人最多领几张 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 发行量 × 单张最大优惠。 **建券页要显示它** —— 商家填「1000 张 × 20 元」时心里想的是「发 1000 张」， 不是「最多赔两万」。 |
| `status` | `string` | 是 | `ACTIVE` / `PAUSED` 暂停发放（已领的不受影响）/ `ENDED` |
| `usedTimes` | `number` | 是 | 已核销次数（下单抵扣与到店核销都算，已回退的不算）。次卡按次、其余一张一次 |
| `spentMinor` | `number` | 是 | 已支出（最小货币单位）：核销时实际减掉的钱之和 |


#### GET `/biz/coupons/{couponNo}`

券详情　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantCoupon`](#merchantcoupon)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitMode` | `string` | 是 | `CASH` 现金 / `PERCENT` 折扣 / `GIFT` 兑换 / `FREE_SHIP` 免运费 |
| `benefitValue` | `number` | 是 | CASH = 面额（分）；PERCENT = **万分比**，8500 表示八五折（顾客付 85%） |
| `benefitCapMinor` | `number,null` | 否 | 折扣封顶（分）。PERCENT 必填 —— 不封顶的敞口随订单金额无限放大 |
| `benefitRef` | `string,null` | 否 | GIFT 兑换哪件商品 |
| `minAmountMinor` | `number,null` | 否 | 用券门槛：订单满多少分。空 = 无门槛 |
| `minQty` | `number,null` | 否 | 用券门槛：订单满几件。与 minAmountMinor **同时生效**，不是二选一 |
| `scopeType` | `string` | 是 | `ALL` / `STORE` / `CATEGORY` / `GOODS`。**下单抵扣的券只能是前两种** |
| `scopeRefs` | `string`\[\] | 是 | 限定到哪些类目号或商品号，随 scopeType 变 |
| `scopeDesc` | `string,null` | 否 | 适用范围的**文案**。⚠️ 只是给人看的一句话，**不是校验依据** —— 判的是 scopeType/scopeRefs |
| `validityMode` | `string` | 是 | `ABSOLUTE` 固定起止 / `RELATIVE` 领取后 N 天 |
| `startAt` | `number,null` | 否 | 生效时刻（毫秒）。FIXED 用 |
| `endAt` | `number,null` | 否 | 失效时刻（毫秒）。FIXED 用 |
| `validDays` | `number,null` | 否 | 领取后有效天数。RELATIVE 用 |
| `issueMode` | `string` | 是 | `CENTER` 领券中心 / `TARGETED` 定向发 / `ACTIVITY` 活动发 |
| `redeemMode` | `string` | 是 | `ORDER` 下单抵扣 / `STORE_CODE` 到店出示核销 |
| `timesTotal` | `number` | 是 | 一张能用几次。>1 就是次卡（豆浆 5 杯） |
| `totalCount` | `number,null` | 否 | 发行量。空 = 不限（只有定向发放允许） |
| `receivedCount` | `number` | 是 | 已领取数 |
| `perUserLimit` | `number` | 是 | 每人最多领几张 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 发行量 × 单张最大优惠。 **建券页要显示它** —— 商家填「1000 张 × 20 元」时心里想的是「发 1000 张」， 不是「最多赔两万」。 |
| `status` | `string` | 是 | `ACTIVE` / `PAUSED` 暂停发放（已领的不受影响）/ `ENDED` |
| `usedTimes` | `number` | 是 | 已核销次数（下单抵扣与到店核销都算，已回退的不算）。次卡按次、其余一张一次 |
| `spentMinor` | `number` | 是 | 已支出（最小货币单位）：核销时实际减掉的钱之和 |


#### POST `/biz/coupons/{couponNo}/issue`

按人群定向发券　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `Idempotency-Key` | header | `string` | 否 | — |

请求体：[`CouponIssueReq`](#couponissuereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segmentNo` | `string,null` | 否 | 定向发放的会员人群号。 |
| `audiences` | [`AudienceItem`](#audienceitem)\[\] | 否 | 本次发放选择的受众条件。 |
| `reachableOnly` | `boolean` | 否 | 默认关闭。开启时按发券当时的 COUPON 场景判断站内消息资格。 |

**出参**（`data`）

类型：[`CouponIssueBatch`](#couponissuebatch)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `issueNo` | `string` | 是 | 这一批发放的编号 |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `segmentNo` | `string,null` | 否 | 发给哪个人群。空 = 手动挑的人 |
| `audiences` | `object`（见下）\[\] | 否 | 发给了哪些受众项（标签 / 分层 / 人群，取或）。旧批次为空，只看 segmentNo |
| `planned` | `number` | 是 | 人群此刻命中多少人 |
| `issued` | `number` | 是 | 实发多少张 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skipReasons` | `object`（见下）\[\] | 是 | `UNREACHABLE` 还没注册或已退订 / `ALREADY_HAS` 到每人上限 / `SOLD_OUT` 券发完 |
| `amountMinor` | `number` | 是 | 这一批券的面额合计（分）—— 商家据此估敞口 |
| `operatorNo` | `string,null` | 否 | 谁发的 |
| `issuedAt` | `number` | 是 | 发放时刻（毫秒） |
| `usedCount` | `number` | 否 | 这一批里用过的张数。券不推送、没有「来了」，效果按已用算（原型 m19） |
| `usedAmountMinor` | `number` | 否 | 这一批人发放后用这张券省下的钱（分） |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |

`skipReasons[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |


#### PUT `/biz/coupons/{couponNo}/status`

暂停 / 恢复 / 结束　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantCoupon`](#merchantcoupon)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitMode` | `string` | 是 | `CASH` 现金 / `PERCENT` 折扣 / `GIFT` 兑换 / `FREE_SHIP` 免运费 |
| `benefitValue` | `number` | 是 | CASH = 面额（分）；PERCENT = **万分比**，8500 表示八五折（顾客付 85%） |
| `benefitCapMinor` | `number,null` | 否 | 折扣封顶（分）。PERCENT 必填 —— 不封顶的敞口随订单金额无限放大 |
| `benefitRef` | `string,null` | 否 | GIFT 兑换哪件商品 |
| `minAmountMinor` | `number,null` | 否 | 用券门槛：订单满多少分。空 = 无门槛 |
| `minQty` | `number,null` | 否 | 用券门槛：订单满几件。与 minAmountMinor **同时生效**，不是二选一 |
| `scopeType` | `string` | 是 | `ALL` / `STORE` / `CATEGORY` / `GOODS`。**下单抵扣的券只能是前两种** |
| `scopeRefs` | `string`\[\] | 是 | 限定到哪些类目号或商品号，随 scopeType 变 |
| `scopeDesc` | `string,null` | 否 | 适用范围的**文案**。⚠️ 只是给人看的一句话，**不是校验依据** —— 判的是 scopeType/scopeRefs |
| `validityMode` | `string` | 是 | `ABSOLUTE` 固定起止 / `RELATIVE` 领取后 N 天 |
| `startAt` | `number,null` | 否 | 生效时刻（毫秒）。FIXED 用 |
| `endAt` | `number,null` | 否 | 失效时刻（毫秒）。FIXED 用 |
| `validDays` | `number,null` | 否 | 领取后有效天数。RELATIVE 用 |
| `issueMode` | `string` | 是 | `CENTER` 领券中心 / `TARGETED` 定向发 / `ACTIVITY` 活动发 |
| `redeemMode` | `string` | 是 | `ORDER` 下单抵扣 / `STORE_CODE` 到店出示核销 |
| `timesTotal` | `number` | 是 | 一张能用几次。>1 就是次卡（豆浆 5 杯） |
| `totalCount` | `number,null` | 否 | 发行量。空 = 不限（只有定向发放允许） |
| `receivedCount` | `number` | 是 | 已领取数 |
| `perUserLimit` | `number` | 是 | 每人最多领几张 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 发行量 × 单张最大优惠。 **建券页要显示它** —— 商家填「1000 张 × 20 元」时心里想的是「发 1000 张」， 不是「最多赔两万」。 |
| `status` | `string` | 是 | `ACTIVE` / `PAUSED` 暂停发放（已领的不受影响）/ `ENDED` |
| `usedTimes` | `number` | 是 | 已核销次数（下单抵扣与到店核销都算，已回退的不算）。次卡按次、其余一张一次 |
| `spentMinor` | `number` | 是 | 已支出（最小货币单位）：核销时实际减掉的钱之和 |


### cross-store

#### GET `/biz/cross-store/compare`

跨店对比（销售额/订单/复购/缺货）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `days` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`CrossStoreCompare`](#crossstorecompare)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | **实际生效**的窗口天数（后端已夹在 1–365）。回显它，端上才知道传 99999 被截成了 365 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种 |
| `rating` | `number` | 是 | **主体整体评分**（各店的合成，也是 C 端商家卡上显示的那个）。 每家店自己的分在  {@link  CrossStoreCompareRow#rating  }  上（V155 起）。 【历史】V155 之前 `rvw_review` 只有 `entity_no` 没有 `store_no`， 门店维度的评分没有数据源，所以这个数只能放顶层。 <p>渲染成一条「本店铺整体评分」的说明；对比表格里那一列用每行自己的  {@link  CrossStoreCompareRow#rating  } 。**别拿这个数去填表格列** —— 那样三家店会显示同一个数字，而这正是 V155 之前的样子。 |
| `ratingCount` | `number` | 是 | 计入评分的评价条数。0 = 还没人评过，显示「暂无评价」而不是 0 颗星 |
| `stores` | [`CrossStoreCompareRow`](#crossstorecomparerow)\[\] | 是 | 按店并列，顺序同门店列表 |


#### GET `/biz/cross-store/overview`

跨店总览（按店并列今日/本月/待办）　🔒

**入参**：无

**出参**（`data`）

类型：[`CrossStoreOverview`](#crossstoreoverview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种。与 `/biz/dashboard/stats` 同一个字段 |
| `stores` | [`CrossStoreRow`](#crossstorerow)\[\] | 是 | 按店并列。顺序与门店列表一致（默认店在前），端上不必自己排 |


### customers

#### GET `/biz/customers`

客户与复购（跨店总览在用）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantCustomer`](#merchantcustomer)\[\]


### dashboard

#### GET `/biz/dashboard/stats`

经营数据　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantStats`](#merchantstats)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `todayOrders` | `number` | 是 | 今日订单数（自然日，按市场本地时区切分） |
| `todayGmvMinor` | `number` | 是 | 今日成交额（最小货币单位） |
| `monthOrders` | `number` | 是 | 本月订单数 |
| `monthGmvMinor` | `number` | 是 | 本月成交额（最小货币单位） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种 |
| `rating` | `number` | 是 | 店铺综合评分，0–5 |
| `ratingCount` | `number` | 是 | 参与评分的评价条数 |
| `ownedTrafficRate` | `number` | 是 | 自带客流占比（trafficSource=MERCHANT_OWNED），决定费率档（ADR-004 §6） |
| `visitPv7d` | `number` | 是 | 近 7 天到访**次数**（PV，§6）。扫码进店的次数，**主体级**聚合名下全部门店。 单店商家 = 门店级；多店看到的是合计。 |
| `visitUv7d` | `number` | 是 | 近 7 天到访**人数**（UV）。user 回落 device 去重 |


#### GET `/biz/dashboard/todo`

工作台待办　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantTodo`](#merchanttodo)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `toShip` | `number` | 是 | 待发货单数（EXPRESS 履约） |
| `toDeliver` | `number` | 是 | 待自送单数（商家自送履约） |
| `toStock` | `number` | 是 | 待备货单数（自提单已付款，货还没送到自提点）。**按门店算**，这是供货方的活。 与  {@link  toPick }  是同一批单的两头，**两个数不相等**： 买家常常选别家的自提点。`toPick` 按自提点算（我要在点上分多少）， 这一个按门店算（我要送出去多少）。 |
| `toVerify` | `number` | 是 | 待核销单数（自提到货、买家还没来取） |
| `toPick` | `number` | 是 | 待分拣单数（到货后按商品汇总点数） |
| `afterSale` | `number` | 是 | 待处理售后单数 |
| `toReply` | `number` | 是 | 待回复的评价数 |
| `quotable` | `number` | 是 | 可报价的求团需求数 |


### delivery

#### GET `/biz/delivery/rule`

自送规则　🔒

**入参**：无

**出参**（`data`）

类型：[`DeliveryRule`](#deliveryrule)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `radius` | `number` | 是 | 配送半径，米 |
| `minOrderMinor` | `number` | 是 | 起送价，最小货币单位 |
| `feeMinor` | `number` | 是 | 配送费，最小货币单位 |
| `freeThresholdMinor` | `number` | 是 | 免配送费门槛，最小货币单位；0 表示不免 |


#### POST `/biz/delivery/rule`

保存自送规则　🔒

**入参**

请求体：[`SaveDeliveryRuleReqBody`](#savedeliveryrulereqbody)

_无字段_

**出参**（`data`）

类型：[`DeliveryRule`](#deliveryrule)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `radius` | `number` | 是 | 配送半径，米 |
| `minOrderMinor` | `number` | 是 | 起送价，最小货币单位 |
| `feeMinor` | `number` | 是 | 配送费，最小货币单位 |
| `freeThresholdMinor` | `number` | 是 | 免配送费门槛，最小货币单位；0 表示不免 |


### deposit

#### GET `/biz/deposit`

保证金账户　🔒

**入参**：无

**出参**（`data`）

类型：[`DepositAccount`](#depositaccount)


#### GET `/biz/deposit/txns`

保证金流水　🔒

**入参**：无

**出参**（`data`）

类型：[`DepositTxn`](#deposittxn)\[\]


### entities

#### GET `/biz/entities`

我名下的证照　🔒

**入参**：无

**出参**（`data`）

类型：[`Entity`](#entity)\[\]


### entity

#### GET `/biz/entity`

一张证照的详情与门店　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `entityNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`EntityStores`](#entitystores)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entity` | [`Entity`](#entity) | 是 | 所属主体（一张证照） |
| `stores` | [`Store`](#store)\[\] | 是 | 这张证照下我能进的门店 |


#### GET `/biz/entity/payment-merchants`

支付商户候选　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `entityNo` | query | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `payChannel` | query | `string` | 否 | — |
| `payScene` | query | `string` | 否 | — |
| `storeNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`PaymentMerchant`](#paymentmerchant)\[\]


#### POST `/biz/entity/stored-value/financial-permissions`

准备所有人结算权限　🔒

**入参**

请求体：[`SvFinancePermissionReq`](#svfinancepermissionreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `entityNo` | `string` | 是 | Operating entity whose settlement permissions are prepared. |

**出参**（`data`）

类型：[`SvFinancialPermissionResult`](#svfinancialpermissionresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `prepared` | `boolean` | 是 | Whether the server successfully prepared the requested financial permission setup. |
| `entityNo` | `string` | 是 | Operating entity whose financial permissions were prepared. |
| `permissions` | `string`\[\] | 是 | Financial permission codes returned by the server for the prepared entity. |


### express

#### GET `/biz/express/companies`

本店可选快递公司　🔒

**入参**：无

**出参**（`data`）

类型：[`ExpressCompanyList`](#expresscompanylist)


### feedback

#### POST `/biz/feedback`

提交问题回报（回报号即工单号）　🔒

**入参**

请求体：[`SubmitFeedbackReq`](#submitfeedbackreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `category` | [`FeedbackCategory`](#feedbackcategory) | 是 | 分类：BUG / PAYMENT / IDEA / OTHER |
| `description` | `string` | 是 | 描述，去首尾空白后 1–1000 字 |
| `errorCode` | `string` | 否 | 从哪个错误进来（≤64，超长截断） |
| `page` | `string` | 否 | 从哪一页进来（≤128，超长截断） |
| `storeNo` | `string` | 否 | 当前门店号；不属于本账号会被丢弃（照常落库） |
| `appVersion` | `string` | 是 | App 版本（必填，≤32） |
| `platform` | `string` | 否 | android / ios；其它值归 OTHER |
| `diagnostics` | [`FeedbackDiagnostic`](#feedbackdiagnostic)\[\] | 否 | 诊断，最多留最后 300 条 |

**出参**（`data`）

类型：[`FeedbackReceipt`](#feedbackreceipt)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `feedbackNo` | `string` | 是 | 回报号，即客服工单号（TK…） |


#### GET `/biz/feedback/mine`

我的回报（最近 50 条，带客服回复）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantFeedback`](#merchantfeedback)\[\]


### freight-template

#### GET `/biz/freight-template/list`

平台在用的运费模板　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreFreightTemplate`](#storefreighttemplate)\[\]


### fulfillment

#### GET `/biz/fulfillment/carriers`

承运方可选列表（只列启用的）　🔒

**入参**：无

**出参**（`data`）

类型：[`Carrier`](#carrier)\[\]


### geo

#### GET `/biz/geo/estates`

一片地方的小区（服务端读穿透：缓存优先，不够就问地图）　🔒

**入参**：无

**出参**（`data`）

类型：[`EstateList`](#estatelist)


#### GET `/biz/geo/estates/counts`

下辖各片的小区条数（列表预告）　🔒

**入参**：无

**出参**（`data`）

类型：[`Record<string, number>`](#recordstringnumber)


#### GET `/biz/geo/reverse`

坐标转地址（门店地址定位）　🔒

**入参**：无

**出参**（`data`）

类型：[`GeoReverseResult`](#georeverseresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `adcode` | `string,null` | 否 | 逆地理结果对应的行政区代码 |
| `township` | `string,null` | 否 | 街道/乡镇名称 |
| `latE6` | `number` | 否 | 服务端返回的纬度，百万分之一度 |
| `lngE6` | `number` | 否 | 服务端返回的经度，百万分之一度 |
| `coordSys` | `string` | 否 | 本条坐标系标识；不能按客户端所在地猜测 |
| `recommend` | `string` | 是 | 带楼盘/门牌的人话版地址。**端上填这个** |
| `address` | `string` | 是 | 地址 |


#### GET `/biz/geo/tips`

地点输入提示（提报小区按名搜 POI）　🔒

**入参**：无

**出参**（`data`）

类型：[`GeoTip`](#geotip)\[\]


### goods

#### GET `/biz/goods`

商品列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |
| `status` | query | [`GoodsStatus`](#goodsstatus) \| `string` | 否 | 状态筛选，取值见对应枚举 |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `categoryNo` | query | `string` | 否 | 类目单号 |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Goods`](#goods)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### GET `/biz/goods/{goodsNo}`

商品详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### GET `/biz/goods/{goodsNo}/draft`

读草稿（编辑页回填）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`SaveGoodsReqBody`](#savegoodsreqbody)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 否 | 商品单号。新建时不传，编辑时必传 |
| `title` | `string` | 是 | 基准语言（zh-CN）的标题。后端按 Accept-Language 下发时的兜底 |
| `subtitle` | `string` | 是 | 基准语言（zh-CN）的副标题/卖点 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 是 | 标题的三语原文，键是 Lang。缺译的语言按 R9 回落展示中文 |
| `subtitleI18n` | [`Record_string_string`](#record_string_string) | 是 | 副标题的三语原文，同上 |
| `categoryNo` | `string` | 是 | 类目单号。**必填，且是唯一的分类输入** —— 商品形态（生鲜要截单、服务不发货、iOS 可售规则）由它派生，请求体里不再有 `type`。 |
| `cover` | `string` | 否 | 封面图 URL（来自 mUploadImage）。漏传的话 C 端列表里是一块留白，且不报错 |
| `images` | `string`\[\] | 否 | 详情轮播图 |
| `detailImages` | `string`\[\] | 否 | 详情区长图。**空数组也要发** —— 与 images 同一口径，不发就删不掉 |
| `detail` | `string` | 否 | 图文详情正文（纯文本）。**空串也要发** —— 后端「不传 = 不改」，删光了不发就删不掉 |
| `params` | [`GoodsParam`](#goodsparam)\[\] | 否 | 商品参数（产地/保质期/材质…）。**整份覆盖，空数组也要发**。 <p>此前这个字段**契约里没有、http.ts 也没发** —— 而编辑页一直在收集它 （`goods-edit` 里那一栏和 `paramValues` 都在）。于是商家填完保存， 参数原地消失，且不报错：后端把 `params == null` 当「不改」， 所以旧值还在、新填的进不去、想删的删不掉。 |
| `specGroups` | [`SpecGroupDraft`](#specgroupdraft)\[\] | 是 | 空数组 = 单规格。非空则 skus 必须是各组选项的笛卡尔积 |
| `fulfillments` | `string`\[\] | 否 | 支持的履约方式；不传 = 不改（新建默认四种全支持） |
| `skus` | [`SkuDraft`](#skudraft)\[\] | 是 | SKU 列表。单规格商品也有且仅有一条 |
| `limitPerUser` | `number` | 否 | 每人限购，0 = 不限。不传 = 不改 |
| `fresh` | `object`（见下） | 否 | 生鲜段：截单 / 到货描述 / 是否按实称 / 产地。不传 = 不改 |
| `service` | `object`（见下） | 否 | 服务段：时长 / 可核销门店。不传 = 不改 |
| `groupBuy` | `object`（见下） | 否 | 拼团档：起团人数 + 团价，要么都给要么都不给 |
| `stdNo` | `string` | 否 | 引用的平台标准品。传了它，服务端会用标准品的 categoryNo 与 optionCode **覆盖**请求里的值；不传 = 自建品 / 脱离标准品。 |
| `saleMode` | [`SaleMode`](#salemode) | 否 | 销售方式（V340）。不传 = 不改。草稿回读（mGoodsDraft）靠 `...d` 原样带回 —— 所以这里必须声明，否则编辑一件有草稿的仅活动商品，再存一次就冲回了正常售卖。 |
| `restrictedRegions` | `string`\[\] | 否 | 限购地区：不卖到的省级 regionCode。**整份覆盖，空数组 = 清空恢复全国**；不传 = 不改。 <p>2026-10-07 之前这个字段不在这里，`http.ts` 逐字段重建请求体时也就没有它 —— 页面一直在交，到这一层被丢掉：生产上没有一件商品存下过限购地区，而 mock 收整个对象、照常显示。 |
| `freightTemplateNo` | `string` | 否 | 运费模板（ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店 |
| `entrySource` | [`GoodsEntrySource`](#goodsentrysource) | 否 | 这一版怎么录的，只进提交历史。不传 = 后端按 MANUAL 记（同一次丢失，历史那一列恒为「手填」） |

`fresh` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cutoffAt` | `number` | 否 | 当天几点前下单（毫秒时间戳）。与「到点」是两件事：截单管下单，到点管到货 |
| `arrivalDesc` | `string` | 否 | 预计到货描述，如「次日 17:00 前到点」 |
| `weighed` | `boolean` | 否 | 是否按实称多退少补 |
| `origin` | `string` | 否 | 产地 |

`service` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `durationMin` | `number` | 否 | 服务时长（分钟） |
| `storeName` | `string` | 否 | 可核销门店名 |

`groupBuy` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minCount` | `number` | 否 | 起团人数，最小 2 —— 一个人不叫团 |
| `price` | `number` | 否 | 团购价（最小货币单位） |


#### POST `/biz/goods/{goodsNo}/draft/discard`

放弃草稿（线上不动，幂等）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### PUT `/biz/goods/{goodsNo}/inv-mode`

单件商品记不记库存（跟随品类 / 记 / 不记）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`InvModeChange`](#invmodechange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`InvModeChangeStatus`](#invmodechangestatus) | 是 | 结果 |
| `goods` | [`InvAffectedGoods`](#invaffectedgoods)\[\] | 是 | BLOCKED：被拦的商品 · NEEDS_CONFIRM：还有库存的商品 · DONE：生效值变了的商品 |


#### GET `/biz/goods/{goodsNo}/pay-mode`

这件商品支持哪几种付款　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`GoodsPayMode`](#goodspaymode)


#### PUT `/biz/goods/{goodsNo}/pay-mode`

改商品支持的付款方式（即时生效，不重审）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`GoodsPayMode`](#goodspaymode)


#### POST `/biz/goods/{goodsNo}/presale`

改截单与到货说明　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### POST `/biz/goods/{goodsNo}/publish`

发布草稿（原子换版；冲突后带 confirmVersion）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### GET `/biz/goods/{goodsNo}/publish-preview`

发布预览（字段级差异）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`PublishPreview`](#publishpreview)


#### GET `/biz/goods/{goodsNo}/revisions`

提交历史（每一版：谁存、怎么录、改了哪几项、何时发布）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

**出参**（`data`）

类型：[`GoodsRevision`](#goodsrevision)\[\]


#### GET `/biz/goods/{goodsNo}/revisions/{revisionNo}`

某一版详情（对比基版 + 对比此刻线上，两份差异）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |
| `revisionNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`GoodsRevision`](#goodsrevision)


#### POST `/biz/goods/{goodsNo}/revisions/{revisionNo}/fork`

以这一版建草稿（不直接改线上，仍需发布）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |
| `revisionNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`GoodsRevision`](#goodsrevision)


#### POST `/biz/goods/{goodsNo}/stock`

改库存　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

请求体：[`SaveStockReq`](#savestockreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 要改库存的 SKU |
| `stock` | `number` | 是 | 改后的库存数。**是绝对值不是增量** |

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


#### POST `/biz/goods/{goodsNo}/store-price`

改当前门店售价　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### POST `/biz/goods/{goodsNo}/store-stock`

改当前门店库存　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### POST `/biz/goods/{goodsNo}/submit`

提交审核（草稿→待审）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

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


#### POST `/biz/goods/{goodsNo}/toggle`

上下架　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | path | `string` | 是 | 商品单号 |

请求体：[`ToggleGoodsReq`](#togglegoodsreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `onSale` | `boolean` | 是 | 目标状态：true 上架、false 下架。下架后详情页仍可访问但不可下单 |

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


#### POST `/biz/goods/describe`

自动生成图文详情　🔒

**入参**：无

**出参**（`data`）

类型：[`{ detail: string }`](#detailstring)


#### GET `/biz/goods/inv-mode`

几件商品记不记库存（列表标签、编辑页那一行）　🔒

**入参**：无

**出参**（`data`）

类型：[`GoodsInvMode`](#goodsinvmode)\[\]


#### POST `/biz/goods/parse-text`

文字识别商品信息　🔒

**入参**

请求体：[`ParseTextReq`](#parsetextreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `text` | `string` | 是 | 商家贴进来的原文（商品描述、规格、价格、不发货地区混在一起都行），上限 2000 字 |
| `categoryNo` | `string` | 否 | 当前选中的类目。给了才能把参数对到这个品类的标准参数；不给 = 参数都按自由参数回 |

**出参**（`data`）

类型：[`GoodsTextParse`](#goodstextparse)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string,null` | 否 | 模型识别出的商品名，置信度不足时为空 |
| `specs` | `object`（见下）\[\] | 是 | 规格维度草稿（LLM 归类，P1 空） |
| `params` | `object`（见下）\[\] | 是 | 参数草稿（LLM 从类目模板挑，P1 空）。source=llm/rule |
| `pricesMinor` | `number`\[\] | 是 | 抽到的价（分）。带「元/￥」才算 |
| `weights` | `string`\[\] | 是 | 重量/净重候选原文（4.5斤/140g） |
| `carriers` | `string`\[\] | 是 | 承运商（顺丰/圆通…） |
| `fulfillment` | `string`\[\] | 是 | 履约方式。有快递→["EXPRESS"]（对齐 FULFILLMENT） |
| `excludeRegionText` | `string,null` | 是 | 不发货区域文本，可空。**只回文本，不改运费模板**（经营范围那条跳转用） |
| `restrictedRegions` | `string`\[\] | 是 | 不发货/限购地区 → 省级 regionCode（#3/#4①）。规则省名 ∪ LLM 省名映射去重。 确认层确认后落进商品 restrictedRegions（反选器同一字段）。与 excludeRegionText 并存。 |
| `confidence` | `number` | 是 | 1=识别出了东西，0=没认出来 |

`specs[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | — |
| `options` | `string`\[\] | 是 | — |

`params[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `dimNo` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `source` | `string` | 是 | — |
| `confidence` | `number` | 是 | — |
| `rawName` | `string` | 否 | 原文叫法（净重）。`name` 是对上之后的标准名（净含量）。端上靠它找同义的旧自由参数 |


#### POST `/biz/goods/recognize`

拍照识别商品　🔒

**入参**

请求体：[`RecognizeGoodsReq`](#recognizegoodsreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `imageUrl` | `string` | 是 | 待识别的商品图 URL（先走 upload/image 拿到）。返回识别出的标题与类目建议 |

**出参**（`data`）

类型：[`GoodsGuess`](#goodsguess)


#### POST `/biz/goods/save`

新建/编辑商品　🔒

**入参**

请求体：[`SaveGoodsReqBody`](#savegoodsreqbody)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 否 | 商品单号。新建时不传，编辑时必传 |
| `title` | `string` | 是 | 基准语言（zh-CN）的标题。后端按 Accept-Language 下发时的兜底 |
| `subtitle` | `string` | 是 | 基准语言（zh-CN）的副标题/卖点 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 是 | 标题的三语原文，键是 Lang。缺译的语言按 R9 回落展示中文 |
| `subtitleI18n` | [`Record_string_string`](#record_string_string) | 是 | 副标题的三语原文，同上 |
| `categoryNo` | `string` | 是 | 类目单号。**必填，且是唯一的分类输入** —— 商品形态（生鲜要截单、服务不发货、iOS 可售规则）由它派生，请求体里不再有 `type`。 |
| `cover` | `string` | 否 | 封面图 URL（来自 mUploadImage）。漏传的话 C 端列表里是一块留白，且不报错 |
| `images` | `string`\[\] | 否 | 详情轮播图 |
| `detailImages` | `string`\[\] | 否 | 详情区长图。**空数组也要发** —— 与 images 同一口径，不发就删不掉 |
| `detail` | `string` | 否 | 图文详情正文（纯文本）。**空串也要发** —— 后端「不传 = 不改」，删光了不发就删不掉 |
| `params` | [`GoodsParam`](#goodsparam)\[\] | 否 | 商品参数（产地/保质期/材质…）。**整份覆盖，空数组也要发**。 <p>此前这个字段**契约里没有、http.ts 也没发** —— 而编辑页一直在收集它 （`goods-edit` 里那一栏和 `paramValues` 都在）。于是商家填完保存， 参数原地消失，且不报错：后端把 `params == null` 当「不改」， 所以旧值还在、新填的进不去、想删的删不掉。 |
| `specGroups` | [`SpecGroupDraft`](#specgroupdraft)\[\] | 是 | 空数组 = 单规格。非空则 skus 必须是各组选项的笛卡尔积 |
| `fulfillments` | `string`\[\] | 否 | 支持的履约方式；不传 = 不改（新建默认四种全支持） |
| `skus` | [`SkuDraft`](#skudraft)\[\] | 是 | SKU 列表。单规格商品也有且仅有一条 |
| `limitPerUser` | `number` | 否 | 每人限购，0 = 不限。不传 = 不改 |
| `fresh` | `object`（见下） | 否 | 生鲜段：截单 / 到货描述 / 是否按实称 / 产地。不传 = 不改 |
| `service` | `object`（见下） | 否 | 服务段：时长 / 可核销门店。不传 = 不改 |
| `groupBuy` | `object`（见下） | 否 | 拼团档：起团人数 + 团价，要么都给要么都不给 |
| `stdNo` | `string` | 否 | 引用的平台标准品。传了它，服务端会用标准品的 categoryNo 与 optionCode **覆盖**请求里的值；不传 = 自建品 / 脱离标准品。 |
| `saleMode` | [`SaleMode`](#salemode) | 否 | 销售方式（V340）。不传 = 不改。草稿回读（mGoodsDraft）靠 `...d` 原样带回 —— 所以这里必须声明，否则编辑一件有草稿的仅活动商品，再存一次就冲回了正常售卖。 |
| `restrictedRegions` | `string`\[\] | 否 | 限购地区：不卖到的省级 regionCode。**整份覆盖，空数组 = 清空恢复全国**；不传 = 不改。 <p>2026-10-07 之前这个字段不在这里，`http.ts` 逐字段重建请求体时也就没有它 —— 页面一直在交，到这一层被丢掉：生产上没有一件商品存下过限购地区，而 mock 收整个对象、照常显示。 |
| `freightTemplateNo` | `string` | 否 | 运费模板（ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店 |
| `entrySource` | [`GoodsEntrySource`](#goodsentrysource) | 否 | 这一版怎么录的，只进提交历史。不传 = 后端按 MANUAL 记（同一次丢失，历史那一列恒为「手填」） |

`fresh` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cutoffAt` | `number` | 否 | 当天几点前下单（毫秒时间戳）。与「到点」是两件事：截单管下单，到点管到货 |
| `arrivalDesc` | `string` | 否 | 预计到货描述，如「次日 17:00 前到点」 |
| `weighed` | `boolean` | 否 | 是否按实称多退少补 |
| `origin` | `string` | 否 | 产地 |

`service` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `durationMin` | `number` | 否 | 服务时长（分钟） |
| `storeName` | `string` | 否 | 可核销门店名 |

`groupBuy` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minCount` | `number` | 否 | 起团人数，最小 2 —— 一个人不叫团 |
| `price` | `number` | 否 | 团购价（最小货币单位） |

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


#### POST `/biz/goods/zip-import`

压缩包服务端解压（小程序端没有本地解压能力）　🔒

**入参**：无

**出参**（`data`）

类型：[`ZipImported`](#zipimported)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `files` | [`ZipImportedFile`](#zipimportedfile)\[\] | 是 | 包里的图片：已过校验并落进媒体库，每条带 url，端上不用再传 |
| `texts` | [`Record_string_string`](#record_string_string) | 是 | 包里的 txt：相对路径 → 内容。端上没有本地文件可读，只能随清单带回来 |


#### POST `/biz/goods/zip-plan`

压缩包文件归到主图/详情/文案（模型为主、目录规则兜底）　🔒

**入参**

请求体：[`ZipPlanReq`](#zipplanreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string` | 否 | 商品名，帮模型认出与这件货无关的图；可空 |
| `categoryNo` | `string` | 否 | 当前类目；可空 |
| `files` | [`ZipPlanFile`](#zipplanfile)\[\] | 是 | 文件清单，系统文件已滤掉；超过 200 个服务端拒绝 |
| `txtPreview` | `string` | 否 | 根目录 txt 的前 500 字，帮模型判断它是不是商品文案；可空 |
| `ruleHint` | [`ZipPick`](#zippick)\[\] | 是 | 目录规则的分法，每个文件一条：模型那一条不合格时用它 |

**出参**（`data`）

类型：[`ZipPlan`](#zipplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`ZipPlanSource`](#zipplansource) | 是 | 这份分法来自哪里 |
| `items` | [`ZipPick`](#zippick)\[\] | 是 | 每个文件一条，去向与顺序 |


### group

#### GET `/biz/group/{groupNo}`

团详情　🔒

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


#### POST `/biz/group/{groupNo}/dissolve`

散团（参团已付款的单全额退款）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `groupNo` | path | `string` | 是 | 团单号 |

请求体：[`DissolveGroupReq`](#dissolvegroupreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 否 | 散团原因，写进参团买家的退款记录；可空 |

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


#### GET `/biz/group/pickups`

开团可选的自提点　🔒

**入参**：无

**出参**（`data`）

类型：[`GroupPickupOption`](#grouppickupoption)\[\]


### group-request

#### POST `/biz/group-request/{requestNo}/quote`

报价　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `requestNo` | path | `string` | 是 | 求团需求单号 |

请求体：[`QuoteReq`](#quotereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `unitPriceMinor` | `number` | 是 | 单价（最小货币单位）。名字带 unit 是有意义的：报的是单价不是总价 |
| `minQty` | `number` | 是 | 起订量 |
| `note` | `string` | 是 | 报价说明：规格、材质、是否含安装等，供发起人比价 |
| `validDays` | `number` | 否 | 报价有效期（天）。后端不传时默认 7 天 —— 报价不能无限期挂着 |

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


#### GET `/biz/group-request/pool`

可报价需求单　🔒

**入参**：无

**出参**（`data`）

类型：[`GroupRequest`](#grouprequest)\[\]


### groups

#### GET `/biz/groups`

我的商家团　🔒

**入参**：无

**出参**（`data`）

类型：[`GroupBuy`](#groupbuy)\[\]


#### POST `/biz/groups`

开团　🔒

**入参**

请求体：[`CreateGroupReq`](#creategroupreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 要开团的商品，必须是本店已上架商品 |
| `activityNo` | `string` | 否 | 页面上选的拼团活动；与这件货此刻所在的活动对不上时后端拒 |
| `pickupNo` | `string` | 否 | 成团范围（自提点）；不传 = 不限点 |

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


### inventory

#### POST `/biz/inventory/adjust`

直接改数（走盘点，落单落流水）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/inventory/balances`

库存列表（默认只给要处理的）　🔒

**入参**：无

**出参**（`data`）

类型：[`StockBalance`](#stockbalance)\[\]


#### GET `/biz/inventory/category-setting`

记库存的品类（各门店经营类目合集，每类一行）　🔒

**入参**：无

**出参**（`data`）

类型：[`InvCategorySetting`](#invcategorysetting)\[\]


#### PUT `/biz/inventory/category-setting/{categoryNo}`

拨一个品类记不记库存（有在途拒绝、有库存要确认）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `categoryNo` | path | `string` | 是 | 类目单号 |

**出参**（`data`）

类型：[`InvModeChange`](#invmodechange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`InvModeChangeStatus`](#invmodechangestatus) | 是 | 结果 |
| `goods` | [`InvAffectedGoods`](#invaffectedgoods)\[\] | 是 | BLOCKED：被拦的商品 · NEEDS_CONFIRM：还有库存的商品 · DONE：生效值变了的商品 |


#### POST `/biz/inventory/counts`

开盘点单（锁账面数）　🔒

**入参**：无

**出参**（`data`）

类型：`string`


#### GET `/biz/inventory/counts/{no}`

读回盘点单（含账面快照）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：[`StockCount`](#stockcount)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `countNo` | `string` | 是 | 盘点单号 |
| `status` | `string` | 是 | COUNTING 进行中 / POSTED 已过账 |
| `locationId` | `string` | 否 | 库位号 |
| `startedAt` | `string` | 否 | 开始盘点的时刻 |
| `operator` | `string` | 否 | 经手人 |
| `lines` | [`StockCountLine`](#stockcountline)\[\] | 是 | 明细行 |


#### PUT `/biz/inventory/counts/{no}/lines`

填实盘数　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/counts/{no}/post`

盘点过账　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/counts/{no}/void`

作废还在盘的盘点单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### GET `/biz/inventory/cross-store`

跨店库存总览　🔒

**入参**：无

**出参**（`data`）

类型：[`StockCrossStoreRow`](#stockcrossstorerow)\[\]


#### GET `/biz/inventory/documents`

出入库单据　🔒

**入参**：无

**出参**（`data`）

类型：[`StockDocument`](#stockdocument)\[\]


#### POST `/biz/inventory/inbounds`

记一笔进货　🔒

**入参**：无

**出参**（`data`）

类型：`string`


#### PUT `/biz/inventory/inbounds/{no}`

改进货草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/inbounds/{no}/post`

进货过账　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/inbounds/{no}/void`

作废入库单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### GET `/biz/inventory/item-by-sku`

按平台 SKU 查进销存的账　🔒

**入参**：无

**出参**（`data`）

类型：[`StockItemDetail`](#stockitemdetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string,null` | 否 | Optional platform mapping; never substitute itemId. |
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `barcode` | `string` | 否 | 条码。**一个物料可以有多个**（换包装还是同一件货），这里给主条码 |
| `itemCode` | `string` | 否 | 商家自己的货号，对接 ERP 用 |
| `onHand` | `number` | 是 | 实存 |
| `reserved` | `number` | 是 | 预留：别人下了单还没付钱的量 |
| `available` | `number` | 是 | 可用 = 实存 − 预留 |
| `safetyStock` | `number` | 是 | 安全库存的**默认阈值**（物料上那一级）。低于它算缺货。 **`0` 是「不预警」不是「低于 0 才报」** —— 界面上要写成「不预警」， 显示成 0 的话商家会以为是个没设好的数而去改它。 |
| `byLocation` | `object`（见下）\[\] | 是 | 在各库位的分布。总数与上面的 onHand 一致，对不上就是有库位没登记。 `safetyStock` 是**该库位的覆盖值**，`undefined` = 跟随上面那个默认值。 与「显式设成 0」是两件事：后者是这个库位不预警。 |

`byLocation[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `locationId` | `string` | 是 | — |
| `locationName` | `string` | 是 | — |
| `onHand` | `number` | 是 | — |
| `safetyStock` | `number` | 否 | — |


#### GET `/biz/inventory/items/{itemId}`

单件库存明细　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `itemId` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockItemDetail`](#stockitemdetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string,null` | 否 | Optional platform mapping; never substitute itemId. |
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `barcode` | `string` | 否 | 条码。**一个物料可以有多个**（换包装还是同一件货），这里给主条码 |
| `itemCode` | `string` | 否 | 商家自己的货号，对接 ERP 用 |
| `onHand` | `number` | 是 | 实存 |
| `reserved` | `number` | 是 | 预留：别人下了单还没付钱的量 |
| `available` | `number` | 是 | 可用 = 实存 − 预留 |
| `safetyStock` | `number` | 是 | 安全库存的**默认阈值**（物料上那一级）。低于它算缺货。 **`0` 是「不预警」不是「低于 0 才报」** —— 界面上要写成「不预警」， 显示成 0 的话商家会以为是个没设好的数而去改它。 |
| `byLocation` | `object`（见下）\[\] | 是 | 在各库位的分布。总数与上面的 onHand 一致，对不上就是有库位没登记。 `safetyStock` 是**该库位的覆盖值**，`undefined` = 跟随上面那个默认值。 与「显式设成 0」是两件事：后者是这个库位不预警。 |

`byLocation[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `locationId` | `string` | 是 | — |
| `locationName` | `string` | 是 | — |
| `onHand` | `number` | 是 | — |
| `safetyStock` | `number` | 否 | — |


#### GET `/biz/inventory/items/by-barcode`

按条码找货（没绑过回 null，不是 404）　🔒

**入参**：无

**出参**（`data`）

类型：[`StockBalance`](#stockbalance)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `skuNo` | `string` | 否 | 平台商品的 SKU 号。**绑码要它** —— 条码的真源是 `prd_sku.barcode`， 那是商品域的列，那边不认识 `itemId`。 空 = 这件物料没有平台映射（独立交付形态下的自有主数据），**绑不了码**。 空时不要拿 `itemId` 顶替：两个域的 ID 长得都像编号，冒充了不会有人报错。 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `onHand` | `number` | 是 | 实存 |
| `reserved` | `number` | 是 | 预留：别人下了单还没付钱的量 |
| `available` | `number` | 是 | 可用 = 实存 − 预留。预留是别人下了单还没付钱的量，付了款才真扣 |
| `safetyStock` | `number` | 否 | 安全库存。低于它算缺货 —— 0 表示不设 |
| `lastMovedAt` | `string` | 否 | 最后一次动过的时间；滞销判据 |
| `flags` | `string`\[\] | 是 | SHORTAGE 缺货 · STALE 滞销。**空数组 = 这件没事** |


#### GET `/biz/inventory/ledger`

库存变动明细　🔒

**入参**：无

**出参**（`data`）

类型：[`StockLedgerPage`](#stockledgerpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entries` | [`StockLedgerRow`](#stockledgerrow)\[\] | 是 | 本页的台账行 |
| `nextCursor` | `number,null` | 否 | 下一页游标。**由服务端给**，前端不要自己拿最后一行的 id 推 |


#### GET `/biz/inventory/locations`

库位与仓　🔒

**入参**：无

**出参**（`data`）

类型：[`StockLocation`](#stocklocation)\[\]


#### POST `/biz/inventory/locations`

加一个仓　🔒

**入参**：无

**出参**（`data`）

类型：`string`


#### PUT `/biz/inventory/locations/{id}/source`

设发货源　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `id` | path | `string` | 是 | — |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/outbounds`

报损/领用出库　🔒

**入参**：无

**出参**（`data`）

类型：`string`


#### POST `/biz/inventory/outbounds/{no}/post`

出库过账　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/outbounds/{no}/void`

作废出库单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### GET `/biz/inventory/pickable`

可挑的货（含 0 库存，从物料出发）　🔒

**入参**：无

**出参**（`data`）

类型：[`StockBalance`](#stockbalance)\[\]


#### GET `/biz/inventory/report/monthly`

进销存月报　🔒

**入参**：无

**出参**（`data`）

类型：[`StockMonthly`](#stockmonthly)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `month` | `string` | 是 | 月份（`2026-08`） |
| `opening` | `number` | 是 | 期初结存 |
| `purchased` | `number` | 是 | 本月进货 |
| `sold` | `number` | 是 | 本月销售 |
| `lost` | `number` | 是 | 本月报损 |
| `adjusted` | `number` | 是 | 本月盘盈盘亏。**有符号** |
| `closing` | `number` | 是 | 期末结存。界面上要能看出 期初 + 进 − 销 − 损 ± 调 = 期末 |
| `balanced` | `boolean` | 是 | 算式对不对得上。**对不上要显眼**，那说明台账漏了一笔 |
| `soldCostMinor` | `number` | 是 | 本月销售出库的成本合计（分）。**按每一笔当时的单位成本累加**， 不是「销量 × 当前成本价」—— 后者在进价波动时会把上个月的账算成今天的价。 **这不是毛利。** 毛利 = 收入 − 成本，而收入不在进销存域： 出库单只带成本、不带售价（同一件货不同渠道价不一样，写进来就有了第二个真源）。 要毛利得由知道收入的那一侧拿这个数去减。 |
| `lostCostMinor` | `number` | 是 | 本月报损 + 盘亏的成本合计（分）—— 「这个月亏了多少钱」那个数 |


#### GET `/biz/inventory/report/ranking`

动销/滞销榜　🔒

**入参**：无

**出参**（`data`）

类型：[`StockRank`](#stockrank)\[\]


#### PUT `/biz/inventory/safety-stock`

设安全库存（不传 locationId 设默认值；qty 为 null 撤掉库位覆盖）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/inventory/summary`

库存总览三个数　🔒

**入参**：无

**出参**（`data`）

类型：[`StockSummary`](#stocksummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemCount` | `number` | 是 | 在管货品数 |
| `shortageCount` | `number` | 是 | 缺货件数（低于安全库存） |
| `staleCount` | `number` | 是 | 滞销件数（长期未动销） |
| `inTransitCount` | `number` | 是 | 待收货的调拨单数。**按单不按件** —— 收货是按单做的，给件数点不进任何一张单 |
| `openCountNo` | `string,null` | 否 | 还开着的那张盘点单的单号，没有就没有这个字段。 **给单号不给个数**：工作台的「继续盘点」要带着它跳， 不带的话那一页会开一张**新的**盘点单，而按钮上写着「继续」。 |


#### GET `/biz/inventory/suppliers`

供应商档案（挑供应商传 activeOnly=true）　🔒

**入参**：无

**出参**（`data`）

类型：[`Supplier`](#supplier)\[\]


#### POST `/biz/inventory/suppliers`

建供应商档案　🔒

**入参**：无

**出参**（`data`）

类型：[`{ supplierNo: string }`](#suppliernostring)


#### PUT `/biz/inventory/suppliers/{no}`

改供应商档案（引用平台档案的只能改备注）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/suppliers/{no}/active`

停用 / 启用供应商　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/transfers`

建调拨单　🔒

**入参**：无

**出参**（`data`）

类型：`string`


#### GET `/biz/inventory/transfers/{no}`

读回调拨单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：[`StockTransfer`](#stocktransfer)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `transferNo` | `string` | 是 | 调拨单号 |
| `status` | [`TransferStatus`](#transferstatus) | 是 | 见  {@link  TransferStatus } |
| `fromLocationId` | `string` | 否 | 调出库位 |
| `fromLocationName` | `string` | 否 | 调出库位名 |
| `toLocationId` | `string` | 否 | 调入库位 |
| `toLocationName` | `string` | 否 | 调入库位名 |
| `shippedAt` | `string` | 否 | 发货时刻。空 = 还没发 |
| `receivedAt` | `string` | 否 | 收货时刻。空 = 在途 —— **在途的货两头都不算实存** |
| `carrierName` | `string` | 否 | 承运方名字快照。空 = 自己送或发货时没记 —— 不是「数据缺失」 |
| `trackingNo` | `string` | 否 | 运单号。与 carrierName 一起给收货方核对用 |
| `totalQty` | `number` | 是 | 本单合计数量，按明细行汇总 |
| `lines` | `object`（见下）\[\] | 是 | 明细行 |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `specText` | `string` | 否 | — |
| `qty` | `number` | 是 | — |
| `uom` | `string` | 否 | — |


#### POST `/biz/inventory/transfers/{no}/receive`

调拨收货　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/transfers/{no}/ship`

调拨发出　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


#### POST `/biz/inventory/transfers/{no}/void`

作废调拨草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

**出参**（`data`）

类型：`any`


### invoice-setup

#### GET `/biz/invoice-setup/profile`

发票设置：税制配置　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProfile`](#siprofile)


#### PUT `/biz/invoice-setup/profile`

发票设置：开通 / 修改税制　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProfile`](#siprofile)


#### POST `/biz/invoice-setup/provider-ranges`

发票设置：向加值中心取号段　🔒

**入参**：无

**出参**（`data`）

类型：[`SiRange`](#sirange)


#### GET `/biz/invoice-setup/provider-tracks`

发票设置：服务商配号方式与已下载字轨　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProviderTracks`](#siprovidertracks)


#### POST `/biz/invoice-setup/provider-tracks`

发票设置：上传下期字轨　🔒

**入参**：无

**出参**（`data`）

类型：[`SiTrackUploadResult`](#sitrackuploadresult)


#### POST `/biz/invoice-setup/provider-verification`

发票设置：核验加值中心账号　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProviderVerification`](#siproviderverification)


#### GET `/biz/invoice-setup/providers`

发票设置：本市场可选的开票供应商　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProviderOptions`](#siprovideroptions)


#### GET `/biz/invoice-setup/ranges`

发票设置：字轨号段　🔒

**入参**：无

**出参**（`data`）

类型：[`SiRange`](#sirange)\[\]


#### POST `/biz/invoice-setup/ranges`

发票设置：登记字轨号段　🔒

**入参**：无

**出参**（`data`）

类型：[`SiRange`](#sirange)


### invoices

#### POST `/biz/invoices`

销售发票：按来源单开票　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### GET `/biz/invoices`

销售发票：本店分页　🔒

**入参**：无

**出参**（`data`）

类型：[`SiPage`](#sipage)


#### GET `/biz/invoices/{invoiceNo}`

销售发票：详情　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### POST `/biz/invoices/{invoiceNo}/allowances`

销售发票：开折让　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### POST `/biz/invoices/{invoiceNo}/allowances/{allowanceNo}/void`

销售发票：作废折让　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### GET `/biz/invoices/{invoiceNo}/print-facts`

销售发票：可模拟打印的打印件　🔒

**入参**：无

**出参**（`data`）

类型：[`SiPrintFact`](#siprintfact)\[\]


#### POST `/biz/invoices/{invoiceNo}/provider-checks`

销售发票：向服务商查单并对账　🔒

**入参**：无

**出参**（`data`）

类型：[`SiProviderCheck`](#siprovidercheck)


#### POST `/biz/invoices/{invoiceNo}/reissue`

销售发票：注销后同号重开　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### POST `/biz/invoices/{invoiceNo}/retransmissions`

销售发票：重传待人工处理的上传　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### POST `/biz/invoices/{invoiceNo}/revocation`

销售发票：注销　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### POST `/biz/invoices/{invoiceNo}/void`

销售发票：当期作废　🔒

**入参**：无

**出参**（`data`）

类型：[`SalesInvoice`](#salesinvoice)


#### PUT `/biz/invoices/buyer-preferences`

销售发票：付款前预存买受人　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/invoices/upload-backlog`

销售发票：本门店上传积压　🔒

**入参**：无

**出参**（`data`）

类型：[`SiUploadBacklog`](#siuploadbacklog)


### management

#### POST `/biz/management/brands/{brandNo}/stored-value/issuer/activation`

Activate original brand snapshot　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `brandNo` | path | `string` | 是 | — |

请求体：[`SvBrandActivationRequest`](#svbrandactivationrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which this action is authorized. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvBrandActivation`](#svbrandactivation)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activationNo` | `string` | 是 | Identifier of the original brand financial activation operation. |
| `state` | `string` | 是 | Current server-owned state of the brand financial activation. |


#### GET `/biz/management/brands/{no}/stored-value/issuer`

品牌储值发行设置　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvIssuerLookup`](#svissuerlookup)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`IssuerView`](#issuerview) \| `null` | 是 | Current issuer configuration; null when none has been configured. |


#### POST `/biz/management/brands/{no}/stored-value/issuer`

保存品牌发行草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`IssuerConfigureRequest`](#issuerconfigurerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |

**出参**（`data`）

类型：[`IssuerView`](#issuerview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `issuerVersionNo` | `string` | 是 | Immutable issuer-configuration version used by subsequent operations. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### GET `/biz/management/brands/{no}/stored-value/store-breakdown`

mSvBrandStoreBreakdown　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |
| `activityNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinanceStorePage`](#svfinancestorepage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvStoreAttribution`](#svstoreattribution)\[\] | 是 | Authorized store attribution records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/brands/{no}/stored-value/summary`

mSvBrandSummary　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |
| `activityNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvSummary`](#svsummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `scopeType` | `string` | 是 | Reported stored-value resource scope, such as STORE or BRAND. |
| `name` | `string` | 是 | Display name of the stored-value resource represented by this row. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `period` | `object`（见下） | 是 | Report interval with an inclusive from instant and an exclusive to instant. |
| `asOf` | `string` | 是 | ISO instant at which this report snapshot was computed. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `openingMinor` | `number` | 是 | Stored-value balance at the start of the report period, in minor currency units. |
| `creditedPaidMinor` | `number` | 是 | Recharge principal credited during the period, in minor currency units. |
| `creditedBonusMinor` | `number` | 是 | Recharge bonus credited during the period, in minor currency units. |
| `consumedMinor` | `number` | 是 | Stored-value amount consumed during the period, in minor currency units. |
| `reversedMinor` | `number` | 是 | Previously consumed amount restored by reversals during the period, in minor currency units. |
| `closingMinor` | `number` | 是 | Stored-value balance at period end: opening plus credits and reversals minus consumption, in minor units. |
| `heldMinor` | `number` | 是 | Stored-value amount reserved by unfinished operations, in minor currency units. |
| `rechargeCount` | `number` | 是 | Number of recharge operations included in this report row. |
| `usageCount` | `number` | 是 | Number of stored-value consumption operations included in this report row. |
| `customerCount` | `number` | 是 | Number of customers represented in this report row. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |

`period` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string` | 是 | — |
| `to` | `string` | 是 | — |


#### GET `/biz/management/brands/{store}/stored-value/activities`

门店储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvGovernanceActivitiesPage`](#svgovernanceactivitiespage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvActivity`](#svactivity)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |


#### POST `/biz/management/brands/{store}/stored-value/activities`

保存储值活动草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |

请求体：[`SvGovernanceDraft`](#svgovernancedraft)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### GET `/biz/management/brands/{store}/stored-value/activities/{no}`

储值活动详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceDetail`](#svgovernancedetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activity` | [`SvActivity`](#svactivity) | 是 | Stored-value activity and its current versioned definition. |
| `submission` | [`SvSubmission`](#svsubmission) \| `null` | 是 | Durable activity submission state; null before any submission. |


#### POST `/biz/management/brands/{store}/stored-value/activities/{no}/checks`

检查储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivityCheck`](#svactivitycheck)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policy` | [`SvEffectivePolicy`](#sveffectivepolicy) | 是 | Resolved effective governance policy used by the activity validation. |
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |


#### POST `/biz/management/brands/{store}/stored-value/activities/{no}/copies`

复制储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### PUT `/biz/management/brands/{store}/stored-value/activities/{no}/draft`

修订储值活动草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceDraft`](#svgovernancedraft)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### POST `/biz/management/brands/{store}/stored-value/activities/{no}/stop-issuance`

停止新发行　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvSubmission`](#svsubmission)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `state` | `string` | 是 | Current processing projection for the submitted business operation. |
| `releaseNo` | `string,null` | 是 | Durable publication-release identifier; null before preparation. |
| `releaseHash` | `string,null` | 是 | Hash of the published release; null before release preparation completes. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `approvalNo` | `string,null` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `activityVersionNo` | `string,null` | 是 | Published activity-version identifier; null until publication completes. |


#### POST `/biz/management/brands/{store}/stored-value/activities/{no}/submissions`

提交储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvSubmission`](#svsubmission)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `state` | `string` | 是 | Current processing projection for the submitted business operation. |
| `releaseNo` | `string,null` | 是 | Durable publication-release identifier; null before preparation. |
| `releaseHash` | `string,null` | 是 | Hash of the published release; null before release preparation completes. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `approvalNo` | `string,null` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `activityVersionNo` | `string,null` | 是 | Published activity-version identifier; null until publication completes. |


#### GET `/biz/management/brands/{store}/stored-value/activity-context`

储值活动门店市场上下文　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `intent` | query | `READ` \| `MANAGE` | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceContext`](#svgovernancecontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |
| `timeZone` | `string` | 是 | IANA time zone used for business-date filtering and activity scheduling. |
| `canManage` | `boolean` | 是 | Whether the current operator may change this governance resource. |
| `canPublish` | `boolean` | 是 | Whether the operator may publish activities under this effective policy. |


#### GET `/biz/management/brands/{store}/stored-value/activity-presets`

可用储值活动类型　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvGovernancePresetsPage`](#svgovernancepresetspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvGovernancePreset`](#svgovernancepreset)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |


#### GET `/biz/management/brands/{store}/stored-value/activity-schedules`

按门店时区换算活动日期　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceSchedule`](#svgovernanceschedule)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `startAt` | `string` | 是 | Start of the configured activity window as a server timestamp. |
| `endAt` | `string` | 是 | End of the configured activity window as a server timestamp. |
| `zone` | `string` | 是 | IANA time zone used to interpret the activity schedule. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |


#### GET `/biz/management/context`

管理空间上下文　🔒

**入参**：无

**出参**（`data`）

类型：[`ManagementContext`](#managementcontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorKey` | `string` | 是 | Authenticated operator identity recorded by the server. |
| `spaces` | [`ManagementSpace`](#managementspace)\[\] | 是 | Management spaces accessible to the authenticated operator. |
| `canBootstrap` | `boolean` | 是 | Whether the operator may create a management space from an available authority source. |
| `bootstrapSources` | `object`（见下）\[\] | 是 | Accounts the operator may use to establish a management space. |

`bootstrapSources[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `accountNo` | `string` | 是 | Account identifier used as the management-space authority source. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `entityName` | `string` | 否 | Display name of the operating entity providing the authority source. |
| `stores` | `object`（见下）\[\] | 是 | Stores accessible through this management authority source. |
| `paymentMerchants` | `object`（见下）\[\] | 是 | Payment merchants available under the authority-source account. |

`bootstrapSources[].stores[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |

`bootstrapSources[].paymentMerchants[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payMerchantNo` | `string` | 是 | Payment merchant identifier under the operating entity. |


#### POST `/biz/management/spaces`

创建管理空间　🔒

**入参**

请求体：[`ManagementSpaceCreateReq`](#managementspacecreatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `sourceAccountNo` | `string` | 是 | Authority-source account used to bootstrap the management space. |

**出参**（`data`）

类型：[`ManagementSpace`](#managementspace)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 否 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 否 | Current revision of the resource's management-scope bindings. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `actions` | `string`\[\] | 是 | Actions currently permitted by the server for this resource. |


#### GET `/biz/management/stored-value/activities/{no}/summary`

mSvActivitySummary　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |
| `activityNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `issuerNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvFinanceActivityPage`](#svfinanceactivitypage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvActivityAttribution`](#svactivityattribution)\[\] | 是 | Authorized activity attribution records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/stored-value/activity-approvals`

储值活动审批列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvGovernanceApprovalsPage`](#svgovernanceapprovalspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvApproval`](#svapproval)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |


#### GET `/biz/management/stored-value/activity-approvals/{no}`

储值活动审批详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvApproval`](#svapproval)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `approvalNo` | `string` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `storeNo` | `string,null` | 是 | Store identifier scoping the requested operation or returned business record. |
| `scopeType` | `STORE` \| `BRAND` | 否 | Whether the selected stored-value resource belongs to one store or a brand. |
| `scopeNo` | `string` | 否 | Business identifier of the store or brand selected by scopeType. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `submittedBy` | `string` | 是 | Authenticated operator who submitted the approval request. |
| `decidedBy` | `string,null` | 是 | Server-recorded decision operator; null while awaiting a decision. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `reason` | `string,null` | 是 | Business reason recorded for the operation, rejection or manual recovery. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |


#### POST `/biz/management/stored-value/activity-approvals/{no}/decisions`

审批储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceDecision`](#svgovernancedecision)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `decision` | `object`（见下） | 是 | Approval or return decision submitted for the current revision. |

`decision` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `decision` | `APPROVE` \| `RETURN` | 是 | Approval or return decision submitted for the current revision. |
| `reason` | `string` | 是 | Machine-readable eligibility or rejection reason for the quote. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvApproval`](#svapproval)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `approvalNo` | `string` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `storeNo` | `string,null` | 是 | Store identifier scoping the requested operation or returned business record. |
| `scopeType` | `STORE` \| `BRAND` | 否 | Whether the selected stored-value resource belongs to one store or a brand. |
| `scopeNo` | `string` | 否 | Business identifier of the store or brand selected by scopeType. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `submittedBy` | `string` | 是 | Authenticated operator who submitted the approval request. |
| `decidedBy` | `string,null` | 是 | Server-recorded decision operator; null while awaiting a decision. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `reason` | `string,null` | 是 | Business reason recorded for the operation, rejection or manual recovery. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |


#### GET `/biz/management/stored-value/financial-brand-changes/{no}`

金融品牌变更原单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvFinancialBrandChange`](#svfinancialbrandchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string` | 是 | Financial brand-binding change identifier used to query or resume the change. |
| `state` | `string` | 是 | Server-owned lifecycle state of the financial brand-binding change. |
| `staged` | `boolean` | 是 | Whether the financial brand-binding change is staged pending completion. |


#### POST `/biz/management/stored-value/financial-brand-changes/{no}/resumptions`

恢复金融品牌变更原单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvFinanceManagementQuery`](#svfinancemanagementquery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |

**出参**（`data`）

类型：[`SvFinancialBrandChange`](#svfinancialbrandchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string` | 是 | Financial brand-binding change identifier used to query or resume the change. |
| `state` | `string` | 是 | Server-owned lifecycle state of the financial brand-binding change. |
| `staged` | `boolean` | 是 | Whether the financial brand-binding change is staged pending completion. |


#### GET `/biz/management/stored-value/financial-capability`

mSvFinanceCapability　🔒

**入参**：无

**出参**（`data`）

类型：[`SvFinanceCapability`](#svfinancecapability)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Server capability protocol version for the stored-value finance integration. |
| `reportsReady` | `boolean` | 是 | Whether the server can provide stored-value financial reports. |
| `settlementReady` | `boolean` | 是 | Whether settlement generation and settlement commands are available. |
| `crossEntityReady` | `boolean` | 是 | Whether settlement between different operating entities is available. |
| `receiptAttachmentsSupported` | `boolean` | 是 | Whether this deployment accepts receipt evidence attachments. |
| `blockers` | `string`\[\] | 是 | Server capability blocker codes explaining unavailable financial features. |


#### GET `/biz/management/stored-value/financial-resources`

mSvFinanceResources　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `scopeType` | query | `STORE` \| `BRAND` | 否 | — |

**出参**（`data`）

类型：[`SvFinanceResource`](#svfinanceresource)\[\]


#### GET `/biz/management/stored-value/issuers/{no}/collection-routes`

已配置收款路由　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `payChannel` | query | `string` | 否 | — |
| `payScene` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`IssuerRoute`](#issuerroute)\[\]


#### POST `/biz/management/stored-value/issuers/{no}/configuration-checks`

检查发行配置影响　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`IssuerConfigureRequest`](#issuerconfigurerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |

**出参**（`data`）

类型：[`IssuerImpact`](#issuerimpact)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `affectedAccountCount` | `number` | 是 | Number of existing accounts affected by the proposed issuer change. |
| `hasPending` | `boolean` | 是 | Whether pending operations prevent applying this issuer change. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |


#### GET `/biz/management/stored-value/policies`

发行策略目录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `targetType` | query | [`SvPolicyTarget`](#svpolicytarget) | 否 | — |
| `targetNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`SvPolicy`](#svpolicy)\[\]


#### POST `/biz/management/stored-value/policies`

创建发行策略　🔒

**入参**

请求体：[`SvGovernancePolicyCreate`](#svgovernancepolicycreate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |

**出参**（`data`）

类型：[`SvPolicy`](#svpolicy)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policyNo` | `string` | 是 | Stored-value governance policy identifier. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `parentVersionRefs` | `string`\[\] | 是 | Immutable parent-policy versions inherited by this policy revision. |
| `contentHash` | `string` | 是 | Hash of the immutable policy contents used to detect stale submissions. |


#### PUT `/biz/management/stored-value/policies/{no}`

修订发行策略　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernancePolicyEdit`](#svgovernancepolicyedit)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `edit` | `object`（见下） | 是 | Proposed policy revision and its optimistic concurrency check. |

`edit` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvPolicy`](#svpolicy)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policyNo` | `string` | 是 | Stored-value governance policy identifier. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `parentVersionRefs` | `string`\[\] | 是 | Immutable parent-policy versions inherited by this policy revision. |
| `contentHash` | `string` | 是 | Hash of the immutable policy contents used to detect stale submissions. |


#### POST `/biz/management/stored-value/policy-permissions/prepare`

准备已有管控权限的授权项　🔒

**入参**

请求体：[`SvGovernanceManagement`](#svgovernancemanagement)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |

**出参**（`data`）

类型：[`SvGovernancePrepared`](#svgovernanceprepared)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `prepared` | `boolean` | 是 | Whether the requested permission preparation has completed. |


#### GET `/biz/management/stored-value/policy-targets`

Authorized stored-value policy targets　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvPolicyTargetOption`](#svpolicytargetoption)\[\]


#### GET `/biz/management/stored-value/settlement-bills`

mSvSettlementBills　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `scopeType` | query | `STORE` \| `BRAND` | 否 | — |
| `issuerNo` | query | `string` | 否 | — |
| `currency` | query | `string` | 否 | — |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `periodFrom` | query | `string` | 否 | — |
| `periodTo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinanceBillPage`](#svfinancebillpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementBill`](#svsettlementbill)\[\] | 是 | Authorized settlement bill records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/stored-value/settlement-bills/{no}`

mSvSettlementBill　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvSettlementBill`](#svsettlementbill)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |


#### GET `/biz/management/stored-value/settlement-bills/{no}/actions`

mSvSettlementActions　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvBillActions`](#svbillactions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payerActions` | `string`\[\] | 是 | Settlement permission codes currently available to this actor on the payer side. |
| `payeeActions` | `string`\[\] | 是 | Settlement permission codes currently available to this actor on the payee side. |


#### POST `/biz/management/stored-value/settlement-bills/{no}/adjustments`

mSvSettlementAdjust　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvAdjustmentRequest`](#svadjustmentrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `clearingNo` | `string` | 是 | Source stored-value clearing entry represented by or adjusted through this line. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `payableDeltaMinor` | `number` | 是 | Nonzero signed change to the clearing entry’s payable amount, in minor currency units. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

**出参**（`data`）

类型：[`SvSettlementBill`](#svsettlementbill)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |


#### POST `/biz/management/stored-value/settlement-bills/{no}/dispute-resolutions`

mSvSettlementResolveDispute　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvResolutionRequest`](#svresolutionrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `disputeNo` | `string` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `decision` | `ACCEPT` \| `REJECT` | 是 | Dispute resolution decision: ACCEPT or REJECT. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

**出参**（`data`）

类型：[`SvSettlementBill`](#svsettlementbill)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |


#### POST `/biz/management/stored-value/settlement-bills/{no}/disputes`

mSvSettlementDispute　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvDecisionRequest`](#svdecisionrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `side` | `PAYER` \| `PAYEE` | 是 | Bill party performing reconciliation or raising a dispute: PAYER or PAYEE. |
| `reason` | `string` | 否 | Business reason for the decision; required for a dispute and optional for reconciliation, at most 255 characters. |

**出参**（`data`）

类型：[`SvSettlementBill`](#svsettlementbill)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |


#### GET `/biz/management/stored-value/settlement-bills/{no}/events`

mSvSettlementEvents　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinanceEventPage`](#svfinanceeventpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementEvent`](#svsettlementevent)\[\] | 是 | Authorized settlement audit event records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/stored-value/settlement-bills/{no}/items`

mSvSettlementItems　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinanceItemPage`](#svfinanceitempage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementItem`](#svsettlementitem)\[\] | 是 | Authorized settlement clearing item records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/stored-value/settlement-bills/{no}/payment-resolutions`

mSvSettlementPaymentResolution　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `commandKey` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvPaymentResolution`](#svpaymentresolution)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the server found the original payment command for the supplied idempotency key. |
| `payment` | [`SvSettlementPayment`](#svsettlementpayment) \| `null` | 是 | Original registered payment when found; null when the command has no recorded result. |


#### GET `/biz/management/stored-value/settlement-bills/{no}/payments`

mSvSettlementPayments　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinancePaymentPage`](#svfinancepaymentpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementPayment`](#svsettlementpayment)\[\] | 是 | Authorized registered settlement payment records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### POST `/biz/management/stored-value/settlement-bills/{no}/payments`

mSvSettlementRegister　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvPaymentRequest`](#svpaymentrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `amountMinor` | `number` | 是 | Positive payment amount to register, in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `method` | `TRANSFER` \| `CASH` \| `OTHER` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `receiptReference` | `string` | 是 | Payer’s receipt or transfer reference; required and limited to 160 characters. |
| `evidenceRefs` | —\[\] | 是 | Receipt attachment references; this client currently sends an empty list. |

**出参**（`data`）

类型：[`SvSettlementPayment`](#svsettlementpayment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentNo` | `string` | 是 | Registered settlement payment identifier used for receipt confirmation and voiding. |
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `method` | `string` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `amountMinor` | `number` | 是 | Registered settlement payment amount in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `status` | `string` | 是 | Registered payment lifecycle state, distinguishing registered, received and voided payments. |
| `registeredBy` | `string` | 是 | Actor who registered this settlement payment. |
| `receivedBy` | `string,null` | 是 | Actor who confirmed receipt; null until the payee confirms. |
| `receivedAt` | `string,null` | 是 | ISO instant of receipt confirmation; null until receipt is confirmed. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |


#### POST `/biz/management/stored-value/settlement-bills/{no}/reconciliation-confirmations`

mSvSettlementReconcile　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvDecisionRequest`](#svdecisionrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `side` | `PAYER` \| `PAYEE` | 是 | Bill party performing reconciliation or raising a dispute: PAYER or PAYEE. |
| `reason` | `string` | 否 | Business reason for the decision; required for a dispute and optional for reconciliation, at most 255 characters. |

**出参**（`data`）

类型：[`SvSettlementBill`](#svsettlementbill)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |


#### POST `/biz/management/stored-value/settlement-bills/generations`

mSvSettlementGenerate　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvGenerationRequest`](#svgenerationrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `periodFrom` | `string` | 是 | Inclusive first settlement business date in YYYY-MM-DD format, interpreted in the issuer’s business time zone. |
| `periodTo` | `string` | 是 | Exclusive end settlement business date in YYYY-MM-DD format, interpreted in the issuer’s business time zone. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |

**出参**（`data`）

类型：[`SvGenerated`](#svgenerated)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bills` | [`SvSettlementBill`](#svsettlementbill)\[\] | 是 | Settlement bills created or returned idempotently for the generation request. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |


#### GET `/biz/management/stored-value/settlement-entity-candidates`

有授权的结算主体　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `scopeType` | query | `STORE` \| `BRAND` | 是 | — |
| `scopeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvIssuerEntity`](#svissuerentity)\[\]


#### POST `/biz/management/stored-value/settlement-payments/{no}/receipt-confirmations`

mSvSettlementReceipt　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvReceiptRequest`](#svreceiptrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `receivedAt` | `string` | 是 | ISO instant at which the payee confirms receipt of the payment. |

**出参**（`data`）

类型：[`SvSettlementPayment`](#svsettlementpayment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentNo` | `string` | 是 | Registered settlement payment identifier used for receipt confirmation and voiding. |
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `method` | `string` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `amountMinor` | `number` | 是 | Registered settlement payment amount in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `status` | `string` | 是 | Registered payment lifecycle state, distinguishing registered, received and voided payments. |
| `registeredBy` | `string` | 是 | Actor who registered this settlement payment. |
| `receivedBy` | `string,null` | 是 | Actor who confirmed receipt; null until the payee confirms. |
| `receivedAt` | `string,null` | 是 | ISO instant of receipt confirmation; null until receipt is confirmed. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |


#### POST `/biz/management/stored-value/settlement-payments/{no}/voids`

mSvSettlementVoid　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvVoidRequest`](#svvoidrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

**出参**（`data`）

类型：[`SvSettlementPayment`](#svsettlementpayment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentNo` | `string` | 是 | Registered settlement payment identifier used for receipt confirmation and voiding. |
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `method` | `string` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `amountMinor` | `number` | 是 | Registered settlement payment amount in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `status` | `string` | 是 | Registered payment lifecycle state, distinguishing registered, received and voided payments. |
| `registeredBy` | `string` | 是 | Actor who registered this settlement payment. |
| `receivedBy` | `string,null` | 是 | Actor who confirmed receipt; null until the payee confirms. |
| `receivedAt` | `string,null` | 是 | ISO instant of receipt confirmation; null until receipt is confirmed. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |


#### GET `/biz/management/stored-value/store-issuer-summary`

mSvLocalIssuerSummary　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |
| `activityNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvFinanceSummaryPage`](#svfinancesummarypage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSummary`](#svsummary)\[\] | 是 | Authorized financial summary records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |


#### GET `/biz/management/stores/{no}/stored-value/issuer`

门店发行设置　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvIssuerLookup`](#svissuerlookup)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`IssuerView`](#issuerview) \| `null` | 是 | Current issuer configuration; null when none has been configured. |


#### POST `/biz/management/stores/{no}/stored-value/issuer`

保存门店发行配置　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`IssuerConfigureRequest`](#issuerconfigurerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |

**出参**（`data`）

类型：[`IssuerView`](#issuerview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `issuerVersionNo` | `string` | 是 | Immutable issuer-configuration version used by subsequent operations. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### POST `/biz/management/stores/{no}/stored-value/issuer/access-refresh`

同步原门店准入修订　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvIssuerManagementQuery`](#svissuermanagementquery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |

**出参**（`data`）

类型：[`IssuerAccessAck`](#issueraccessack)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `sourceRevision` | `number` | 是 | Store/issuer source revision acknowledged by the access refresh. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |


#### POST `/biz/management/stores/{no}/stored-value/issuer/prepare`

准备门店发行元数据　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvIssuerManagementQuery`](#svissuermanagementquery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |

**出参**（`data`）

类型：[`IssuerView`](#issuerview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `issuerVersionNo` | `string` | 是 | Immutable issuer-configuration version used by subsequent operations. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### GET `/biz/management/stores/{store}/stored-value/financial-brand-change-original`

核对金融品牌变更原请求　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `commandKey` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvFinancialBrandOriginal`](#svfinancialbrandoriginal)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `original` | [`SvFinancialBrandChange`](#svfinancialbrandchange) \| `null` | 是 | Original financial brand-binding command result; null when the command is not recorded. |


#### POST `/biz/management/stores/{store}/stored-value/financial-brand-changes`

金融品牌门店变更　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`SvFinancialBrandRequest`](#svfinancialbrandrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `toBrandNo` | `string,null` | 是 | Destination brand identifier; null requests removal of the store’s brand binding. |
| `expectedStoreRevision` | `number` | 是 | Previously read store revision used to reject a stale financial brand-binding change. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

**出参**（`data`）

类型：[`SvFinancialBrandChange`](#svfinancialbrandchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string` | 是 | Financial brand-binding change identifier used to query or resume the change. |
| `state` | `string` | 是 | Server-owned lifecycle state of the financial brand-binding change. |
| `staged` | `boolean` | 是 | Whether the financial brand-binding change is staged pending completion. |


### marketing

#### GET `/biz/marketing/summary`

营销入口一屏的数字　🔒

**入参**：无

**出参**（`data`）

类型：[`MarketingSummary`](#marketingsummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `monthDiscountMinor` | `number` | 是 | 本月让利（分），活动 + 券，撤销的不算 |
| `monthOrders` | `number` | 是 | 本月享受过优惠的订单数 |
| `activityRunning` | `number` | 是 | 进行中的活动数 |
| `couponIssuing` | `number` | 是 | 在发的券数 |
| `periodTodayQty` | `number` | 是 | 今天收单中的各期份数之和 |
| `periodTodayCutoffAt` | `number,null` | 否 | 今天最早的截单时刻；没有收单中的期时为空 |
| `periodsShort` | `number` | 是 | 未达起订量、等处理的期数（黄标） |
| `groupsShort` | `number` | 是 | 还差人的团数（黄标） |
| `quotesPending` | `number` | 是 | 等待报价的求团需求数（黄标） |
| `enrollable` | `number` | 是 | 还能报名的平台活动数 |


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

#### POST `/biz/member-code/resolve`

识别统一会员码　🔒

**入参**

请求体：[`ResolveMemberCodeReq`](#resolvemembercodereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberCode` | `string` | 是 | 扫描获得的统一会员码凭证。 |
| `storeNo` | `string` | 是 | 当前选定的门店编号。 |

**出参**（`data`）

类型：[`CustomerReference`](#customerreference)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `customerRef` | `string` | 是 | 绑定原商家、门店和操作人的短期顾客引用。 |
| `maskedName` | `string` | 是 | 脱敏顾客显示名称。 |
| `expiresAt` | `string` | 是 | 凭证失效时间，ISO 8601 UTC。 |


### member-reach

#### POST `/biz/member-reach/plan`

群发试算：能发多少、跳过多少　🔒

**入参**：无

**出参**（`data`）

类型：[`ReachPlan`](#reachplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number` | 是 | 条件命中多少人 |
| `reachable` | `number` | 是 | 其中**能真正收到东西**的有多少（线索会员与已退订的人进不了受众）。只显示 count 的话，商家在人群页看到 120、发放页发出 96，会以为发漏了 |
| `pushable` | `number` | 是 | 能收到的人里，还会收到手机推送的（有推送设备）。其余只进小程序的消息列表 |
| `skips` | `object`（见下）\[\] | 是 | 发不出去的人按原因分类。**必须显示** —— 商家选了 30 个人实发 8 个，只说「发送成功」他会以为 30 个都收到了 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |


#### POST `/biz/member-reach/schedule`

按门店当地时间预约触达　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`ScheduledReachReq`](#scheduledreachreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `audiences` | [`AudienceItem`](#audienceitem)\[\] | 是 | 预约投递的受众条件。 |
| `audienceDesc` | `string` | 否 | 用于展示的受众说明。 |
| `scene` | `string` | 是 | 校验消息资格的通知场景。 |
| `title` | `string` | 是 | 通知标题。 |
| `body` | `string` | 是 | 通知正文。 |
| `localTime` | `string` | 是 | 门店市场时区下的预约日期和时间。 |

**出参**（`data`）

类型：[`ScheduledReachResult`](#scheduledreachresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `taskNo` | `string` | 是 | 用于查询或撤销预约的触达任务号。 |


#### POST `/biz/member-reach/send`

群发（会打扰真实用户）　🔒

**入参**：无

**出参**（`data`）

类型：[`ReachResult`](#reachresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `taskNo` | `string` | 是 | 这次群发的任务号 |
| `sent` | `number` | 是 | 实际发出多少条 |
| `pushed` | `number` | 是 | 其中推送到手机的人数；其余只进了小程序的消息列表 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skips` | `object`（见下）\[\] | 是 | 发不出去的人按原因分类。**必须显示** —— 商家选了 30 个人实发 8 个，只说「发送成功」他会以为 30 个都收到了 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |


#### GET `/biz/member-reach/task`

发出去的消息（批次列表）　🔒

**入参**：无

**出参**（`data`）

类型：[`ReachTask`](#reachtask)\[\]


#### GET `/biz/member-reach/task/{taskNo}`

一次触达的效果　🔒

**入参**：无

**出参**（`data`）

类型：[`ReachTask`](#reachtask)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `deliveryStatus` | [`ReachDeliveryStatus`](#reachdeliverystatus) | 否 | 触达任务当前投递状态。 |
| `scheduledAt` | `number,null` | 否 | 预约投递时刻，Unix 毫秒。 |
| `scheduleZone` | `string,null` | 否 | 解释预约时间所用的门店时区。 |
| `taskNo` | `string` | 是 | 批次号 |
| `scene` | [`ReachScene`](#reachscene) | 是 | `NOTICE` / `WAKEUP` / `COUPON` |
| `title` | `string` | 是 | 消息标题 |
| `body` | `string,null` | 否 | 消息正文 |
| `audienceDesc` | `string` | 是 | 发给了谁（发送时选人面板上的那句话） |
| `sentAt` | `number` | 是 | 发出时刻 |
| `statsUntil` | `number` | 是 | 归因窗口关闭时刻 |
| `settled` | `boolean` | 是 | 窗口已关，数字不会再变 |
| `matched` | `number` | 是 | 条件命中多少人 |
| `sent` | `number` | 是 | 发出多少人 |
| `pushed` | `number` | 是 | 其中推送到手机的人数 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skips` | `object`（见下）\[\] | 是 | 跳过的原因分布 |
| `opened` | `number` | 是 | 点推送进了店的人数 |
| `ordered` | `number` | 是 | 窗口内下单的人数（每人只算触达后的第一单） |
| `orderedAmountMinor` | `number` | 是 | 这些单的实付合计（分） |
| `orderedMembers` | [`ReachOrderedMember`](#reachorderedmember)\[\] | 是 | 下单的人，最多 50 个。列表接口里为空 |
| `notOpened` | `number` | 是 | 没来的人数。「没来的存人群」存进去的就是这些人 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |


#### POST `/biz/member-reach/task/{taskNo}/cancel`

到期前撤销预约　🔒

**入参**：无

**出参**（`data`）

类型：`any`


### member-segments

#### GET `/biz/member-segments`

人群列表　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSegment`](#membersegment)\[\]


#### POST `/biz/member-segments`

存人群（存条件不存名单）　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSegment`](#membersegment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segmentNo` | `string` | 是 | 人群号 |
| `name` | `string` | 是 | 人群名 |
| `scopeStoreNo` | `string,null` | 否 | 限定门店。空 = 全主体 |
| `rule` | [`MemberSegmentRule`](#membersegmentrule) | 是 | 筛选条件。存的是 JSON —— 条件会长，拆成列的话每加一个维度都要改表 |
| `lastCount` | `number` | 是 | 上次算出来命中多少人 |
| `countedAt` | `number,null` | 否 | 上次算的时刻。**人群是快照不是实时** —— 中间新来的人不在里面 |


#### GET `/biz/member-segments/{segmentNo}`

人群详情：此刻人数与用在哪　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSegmentDetail`](#membersegmentdetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segment` | [`MemberSegment`](#membersegment) | 是 | 人群本身 |
| `matched` | `number` | 是 | 此刻命中（当场算，不是 `lastCount`） |
| `reachable` | `number` | 是 | 其中收得到消息的 |
| `activities` | [`AudienceRef`](#audienceref)\[\] | 是 | 引用它的未结束活动 |
| `couponIssues` | [`AudienceRef`](#audienceref)\[\] | 是 | 按它发过的券（最近 20 批） |


#### POST `/biz/member-segments/{segmentNo}/remove`

删人群（端上没有 DELETE，见 http-client）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/member-segments/preview`

试算命中与可触达　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSegmentPreview`](#membersegmentpreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `count` | `number` | 是 | 条件命中多少人 |
| `reachable` | `number` | 是 | 其中**能真正收到东西**的有多少（线索会员与已退订的人进不了受众）。只显示 count 的话，商家在人群页看到 120、发放页发出 96，会以为发漏了 |


### member-settings

#### GET `/biz/member-settings`

会员经营口径　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSetting`](#membersetting)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeGradeVersionNo` | `string,null` | 否 | 当前发布的权益等级规则版本号。 |
| `gradeThresholds` | `object`（见下）\[\] | 否 | 各权益等级的累计成交订单数下限。 |
| `memberScope` | `string` | 是 | `ENTITY` 按主体（默认）/ `STORE` 按门店 |
| `autoJoinOnOrder` | `boolean` | 是 | 支付成功自动入会。关掉之后只剩手工录入与本人主动加入 |
| `sleepDays` | `number` | 是 | 分层口径（平台统一，商家只读）：超过这么多天没下单算沉睡 |
| `loyalD90Orders` | `number` | 是 | 近 90 天至少这么多单算熟客 |
| `regularD90Orders` | `number` | 是 | 近 90 天至少这么多单算常客；再少是新客 |
| `levelComputedAt` | `number,null` | 否 | 上一次按口径重算的时刻；从没跑过为 null |

`gradeThresholds[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | — |
| `minOrders` | `number` | 是 | — |


#### PUT `/biz/member-settings`

改口径（店主）　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberSetting`](#membersetting)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeGradeVersionNo` | `string,null` | 否 | 当前发布的权益等级规则版本号。 |
| `gradeThresholds` | `object`（见下）\[\] | 否 | 各权益等级的累计成交订单数下限。 |
| `memberScope` | `string` | 是 | `ENTITY` 按主体（默认）/ `STORE` 按门店 |
| `autoJoinOnOrder` | `boolean` | 是 | 支付成功自动入会。关掉之后只剩手工录入与本人主动加入 |
| `sleepDays` | `number` | 是 | 分层口径（平台统一，商家只读）：超过这么多天没下单算沉睡 |
| `loyalD90Orders` | `number` | 是 | 近 90 天至少这么多单算熟客 |
| `regularD90Orders` | `number` | 是 | 近 90 天至少这么多单算常客；再少是新客 |
| `levelComputedAt` | `number,null` | 否 | 上一次按口径重算的时刻；从没跑过为 null |

`gradeThresholds[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | — |
| `minOrders` | `number` | 是 | — |


### member-tags

#### GET `/biz/member-tags`

标签字典（含人数）　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberTag`](#membertag)\[\]


#### POST `/biz/member-tags`

新建标签　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberTag`](#membertag)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tagNo` | `string` | 是 | 标签号 |
| `name` | `string` | 是 | 人群名 |
| `tagType` | `string` | 是 | `SYS` 系统算的（只读）/ `MCH` 商家自己的 |
| `status` | `string` | 是 | `ACTIVE` / `DISABLED` 停用（老的还在、新的打不上）/ `MERGED` 已并入别的标签 |
| `count` | `number` | 是 | 打了多少人。服务端 COUNT 出来的，不是冗余列 |


#### PUT `/biz/member-tags/{tagNo}`

改名 / 停用　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberTag`](#membertag)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tagNo` | `string` | 是 | 标签号 |
| `name` | `string` | 是 | 人群名 |
| `tagType` | `string` | 是 | `SYS` 系统算的（只读）/ `MCH` 商家自己的 |
| `status` | `string` | 是 | `ACTIVE` / `DISABLED` 停用（老的还在、新的打不上）/ `MERGED` 已并入别的标签 |
| `count` | `number` | 是 | 打了多少人。服务端 COUNT 出来的，不是冗余列 |


#### POST `/biz/member-tags/{tagNo}/merge`

合并（confirm=false 只试算）　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberMergePreview`](#membermergepreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `affectedMembers` | `number` | 是 | 会被改到的会员数 |
| `bothTagged` | `number` | 是 | 两个标签都有的人。合并后只保留一条 |
| `referencedActivities` | `number` | 是 | 引用了这个标签的活动数。**合并前要看** —— 合并不可逆，而活动的受众条件会跟着变 |
| `applied` | `boolean` | 是 | false = 这只是试算，没有落库 |


#### GET `/biz/member-tags/{tagNo}/usage`

标签用在哪（活动与人群）　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberTagUsage`](#membertagusage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tag` | [`MemberTag`](#membertag) | 是 | 标签本身（含人数） |
| `newThisMonth` | `number` | 是 | 本月新打上的人数 |
| `activities` | [`AudienceRef`](#audienceref)\[\] | 是 | 受众里引用它的未结束活动 |
| `segments` | [`MemberSegment`](#membersegment)\[\] | 是 | 条件里含它的人群 |


### members

#### GET `/biz/members`

会员列表（筛选+分页）　🔒

**入参**：无

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Member`](#member)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### POST `/biz/members`

手工录入（未注册记为线索）　🔒

**入参**：无

**出参**（`data`）

类型：[`Member`](#member)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberNo` | `string` | 是 | 会员号 |
| `personNo` | `string` | 是 | 平台人档号。会员挂人不挂账号 —— 商家看不到，但详情页要用它取来源轨迹 |
| `phoneTail` | `string,null` | 否 | 手机号后四位（按尾号找人用）。**永远不会有完整号** —— 需要它的只有平台申诉处置 |
| `phoneMasked` | `string,null` | 否 | 展示用的脱敏号 138****8000，与 C 端同一口径；解不开时是 ****8000 |
| `status` | `string` | 是 | `LEAD` 线索（商家录的、本人还没注册，不可触达）/ `ACTIVE` / `BLOCKED` |
| `source` | `string` | 是 | 首次来源 `ORDER`/`SHARE`/`SCAN`/`MANUAL`/`FAVORITE`/`SEARCH` |
| `level` | `string,null` | 否 | `NEW`/`REGULAR`/`LOYAL`/`SLEEPING`。按主体还是按门店算，取决于主体的经营口径 |
| `firstStoreNo` | `string,null` | 否 | 他从哪家门店进来的 |
| `orderCount` | `number` | 是 | 累计下单数 |
| `totalSpentMinor` | `number` | 是 | 累计消费（分） |
| `d90OrderCount` | `number` | 是 | 近 90 天下单数。**分层判据用它而不是累计** —— 三年前买过十次的人今天是沉睡客 |
| `lastOrderAt` | `number,null` | 否 | 上次下单时刻。空 = 从没下过单（线索会员） |
| `daysSinceLast` | `number,null` | 否 | 距上次下单多少天。按 lastOrderAt 与今天实时算 |
| `reachOptOut` | `boolean` | 是 | 买家关掉了这家店的消息。商家看得到状态，看不到原因 |
| `remark` | `string,null` | 否 | 商家写的备注。**只有商家自己看得到** |
| `joinedAt` | `number` | 是 | 成为会员的时刻 |
| `tagNames` | `string`\[\] | 否 | 他身上的商家标签名（名单卡片第二行）。只在名单接口里有 |


#### GET `/biz/members/{memberNo}`

会员详情：各店往来与来源轨迹　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberDetail`](#memberdetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `gradeCode` | `string,null` | 否 | 按当前经营主体规则评定的权益等级。 |
| `levelRuleVersionNo` | `string,null` | 否 | 评定该会员等级所用的规则版本号。 |
| `member` | [`Member`](#member) | 是 | 会员本身 |
| `stores` | [`MemberStoreStat`](#memberstorestat)\[\] | 是 | 他在各门店的往来。单店主体没有这一段 |
| `sources` | [`MemberSourceItem`](#membersourceitem)\[\] | 是 | 来源轨迹：他是怎么来的 |
| `tags` | [`MemberTag`](#membertag)\[\] | 是 | 身上的标签 |
| `lastReach` | [`MemberLastReach`](#memberlastreach) \| `null` | 否 | 最近一次触达（原型 m04）。没发过为空 —— 商家打电话前能先看到上周已经发过一次唤回、而且他来了 |


#### PUT `/biz/members/{memberNo}`

改备注 / 拉黑　🔒

**入参**：无

**出参**（`data`）

类型：[`Member`](#member)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberNo` | `string` | 是 | 会员号 |
| `personNo` | `string` | 是 | 平台人档号。会员挂人不挂账号 —— 商家看不到，但详情页要用它取来源轨迹 |
| `phoneTail` | `string,null` | 否 | 手机号后四位（按尾号找人用）。**永远不会有完整号** —— 需要它的只有平台申诉处置 |
| `phoneMasked` | `string,null` | 否 | 展示用的脱敏号 138****8000，与 C 端同一口径；解不开时是 ****8000 |
| `status` | `string` | 是 | `LEAD` 线索（商家录的、本人还没注册，不可触达）/ `ACTIVE` / `BLOCKED` |
| `source` | `string` | 是 | 首次来源 `ORDER`/`SHARE`/`SCAN`/`MANUAL`/`FAVORITE`/`SEARCH` |
| `level` | `string,null` | 否 | `NEW`/`REGULAR`/`LOYAL`/`SLEEPING`。按主体还是按门店算，取决于主体的经营口径 |
| `firstStoreNo` | `string,null` | 否 | 他从哪家门店进来的 |
| `orderCount` | `number` | 是 | 累计下单数 |
| `totalSpentMinor` | `number` | 是 | 累计消费（分） |
| `d90OrderCount` | `number` | 是 | 近 90 天下单数。**分层判据用它而不是累计** —— 三年前买过十次的人今天是沉睡客 |
| `lastOrderAt` | `number,null` | 否 | 上次下单时刻。空 = 从没下过单（线索会员） |
| `daysSinceLast` | `number,null` | 否 | 距上次下单多少天。按 lastOrderAt 与今天实时算 |
| `reachOptOut` | `boolean` | 是 | 买家关掉了这家店的消息。商家看得到状态，看不到原因 |
| `remark` | `string,null` | 否 | 商家写的备注。**只有商家自己看得到** |
| `joinedAt` | `number` | 是 | 成为会员的时刻 |
| `tagNames` | `string`\[\] | 否 | 他身上的商家标签名（名单卡片第二行）。只在名单接口里有 |


#### POST `/biz/members/audience-preview`

选人试算：命中 / 收得到 / 跳过原因　🔒

**入参**：无

**出参**（`data`）

类型：[`AudiencePreview`](#audiencepreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number,null` | 是 | 命中多少人（含收不到的）；数不出来时为 null |
| `reachable` | `number,null` | 是 | 其中收得到消息的；活动场景为 null |
| `skips` | `object`（见下）\[\] | 是 | 收不到的按原因分档：`LEAD` 手录未认领 · `BLOCKED` 已拉黑 · `OPT_OUT` 关了本店消息 · `NO_ACCOUNT` 还没注册 · `TOO_SOON` 最近刚收到过 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |


#### GET `/biz/members/stats`

四层人数与未计入买家　🔒

**入参**：无

**出参**（`data`）

类型：[`MemberStats`](#memberstats)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `newCount` | `number` | 是 | 新客数 |
| `regularCount` | `number` | 是 | 回头客数 |
| `loyalCount` | `number` | 是 | 忠实客数 |
| `sleepingCount` | `number` | 是 | 沉睡客数 |
| `reachable` | `number` | 是 | 可触达人数（排除线索、拉黑、已退订） |
| `newThisMonth` | `number` | 是 | 本月新增会员 |
| `unlinkedBuyers` | `number` | 是 | 未绑手机号、因此没计进会员的买家数 |
| `levelComputedAt` | `number,null` | 否 | 上一次按口径每日重算分层的时刻（毫秒）。从没跑过为 null。 会员页据此写「09-19 03:00 按口径重算」—— 商家看到昨天的常客今天变沉睡，知道不是数据错了 |


#### POST `/biz/members/tags`

批量打标 / 去标　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/members/tags/batch`

批量打/去一个标签（confirm=false 只试算）　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchTagResult`](#batchtagresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number` | 是 | 圈到的人（只算本店的） |
| `alreadyInState` | `number` | 是 | 已经是目标状态的（打：本来就有；去：本来就没有），不重复计 |
| `willChange` | `number` | 是 | 实际会改的人数 |
| `skippedFull` | `number` | 是 | 标签已满（每人上限）而跳过的 |
| `applied` | `boolean` | 是 | false = 这只是试算，没有落库 |


### merchant

#### POST `/biz/merchant/agreement/accept`

本人同意商家服务协议　🔒

**入参**：无

**出参**（`data`）

类型：`number`


#### POST `/biz/merchant/apply`

提交入驻申请　🔒

**入参**

请求体：[`MerchantApplyReqBody`](#merchantapplyreqbody)

_无字段_

**出参**（`data`）

类型：[`MerchantProfile`](#merchantprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string,null` | 否 | 经营行业代码；旧档案未填写时为空 |
| `description` | `string,null` | 否 | 商家介绍；旧档案未填写时为空 |
| `currentStoreNo` | `string,null` | 否 | 当前会话选中的门店，没有可进入门店时为空 |
| `account` | `string,null` | 否 | 登录账号标识，支持手机或邮箱 |
| `subjectKind` | `string,null` | 否 | 会话主体类别（USR个人账号 / MCH商家身份） |
| `currentIdentity` | [`MerchantSessionIdentity`](#merchantsessionidentity) \| `null` | 否 | 当前选中的登录身份；账号尚未进入商家身份时为空 |
| `userNo` | `string,null` | 否 | 账号用户编号，用于跨身份保留个人设置 |
| `merchantNo` | `string` | 是 | 商家单号 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo |
| `status` | [`MerchantStatus`](#merchantstatus) | 是 | 入驻审核状态。非 ACTIVE 时 B 端只能看到入驻流程页 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型 |
| `tier` | [`MerchantTier`](#merchanttier) | 是 | 商家分层。一期恒为 SMALL |
| `phone` | `string` | 是 | 登录手机号，也是商家账号的主标识 |
| `displayName` | `string` | 否 | 当前登录账号的显示名（用户名）。空=没设过，端上显示「未设置」 |
| `isPickupPoint` | `boolean` | 是 | 是否承接自提点 —— 决定 B 端是否出现「履约台」入口（ADR-005） |
| `pickupNo` | `string` | 否 | 承接的自提点单号。`isPickupPoint=true` 时有值 |
| `rejectReason` | `string` | 否 | 驳回原因，status=REJECTED 时有值 |
| `favoriteCount` | `number` | 否 | 被顾客收藏的次数。后端一直在发（`MerchantProfileVO`），契约此前没接 —— 数据到端上就没了，而且不报错。店主看得见这个数才知道「关注我的人」在涨。 |
| `fundsMode` | [`FundsMode`](#fundsmode) | 否 | 资金路径。**B 端价格字段叫什么由它决定** —— 归集（钱进平台账户）下平台是销售主体、最终售价平台定，商家填的是「期望收购价」； 直连下他自己就是销售主体，那就是「售价」。 判据用它而不是门店的 `businessMode`：与积分能力同一根轴 —— **责任跟着钱走**。 还没进件的申请人为空：那时资金路径尚未确定， 猜一个默认值会让他在入驻页看到一个还轮不到他的字段名。 |
| `agreementPending` | `boolean` | 否 | <b>《商家服务协议》还没人勾</b>（三期）。 <p>只在**代填的单子**上为真 —— 运营代商家进件时不能替商户勾协议。 <p>⚠️ **不是「agreed_at 为空」**：存量单子这一列同样全是空的 （协议勾选此前从没落过库），那样判会让全体存量商家明天一早都看到 一条「你还没同意协议」，而他们当初确实勾过、只是没人记下来。 一条对所有人恒亮的提示等于没有提示。 <p>当前**只提示不拦截**：今天没有提现可挂，而拦上架或拦收款会打断 一家已经审核通过的店的生意 —— 协议没勾是平台流程造成的（运营代填）。 |


#### GET `/biz/merchant/apply`

上次入驻申请　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantApplyReq`](#merchantapplyreq)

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


#### GET `/biz/merchant/debt`

我的欠款与流水　🔒

**入参**：无

**出参**（`data`）

类型：[`MyDebt`](#mydebt)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `balanceMinor` | `number` | 是 | 当前欠款（分）。**0 = 没有欠款，整块不显示** —— 绝大多数商家从没欠过 |
| `txns` | [`MyDebtTxn`](#mydebttxn)\[\] | 是 | 流水，时间倒序。**余额从流水推得出来**，对不上时信流水 |


#### POST `/biz/merchant/display-name`

改用户名　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/merchant/pay-channel`

本店能开的收款通道（含没开的）　🔒

**入参**：无

**出参**（`data`）

类型：[`PaymentApplyment`](#paymentapplyment)\[\]


#### GET `/biz/merchant/pay-service`

支付服务资料审核状态（属主）　🔒

**入参**：无

**出参**（`data`）

类型：[`PayServiceStatus`](#payservicestatus)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | NONE / PENDING / NEED_MORE / REJECTED / APPROVED，原样转发 PaySourceLinkApi.Status |
| `merchantRef` | `string,null` | 是 | 支付平台商户引用，尚未建立时为空 |
| `linkStatus` | `string,null` | 是 | 来源关联状态，尚未建立时为空 |
| `profileStatus` | `string,null` | 是 | 商户资料状态，尚无资料时为空 |
| `reviewReason` | `string,null` | 是 | 补充资料或驳回原因，支付平台未提供时为空 |


#### GET `/biz/merchant/payment`

收款进件状态　🔒

**入参**：无

**出参**（`data`）

类型：[`PaymentApplyment`](#paymentapplyment)\[\]


#### POST `/biz/merchant/payment`

补交资料并提交进件　🔒

**入参**

请求体：[`SubmitPaymentReq`](#submitpaymentreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 给哪个通道进件，如 WECHAT |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态。不传时后端按法律形态取默认（小微打个人、其余对公） |
| `settleAccount` | `string` | 是 | 结算账号明文。见上方说明：**不落库、不进日志、不回显** |
| `licenses` | `string`\[\] | 否 | 资质图地址。小微免传，个体户与企业必传 |
| `contactName` | `string` | 否 | 进件联系人。通道核对资料时联系他，不一定等于登录人 |
| `contactPhone` | `string` | 否 | 进件联系电话 |
| `storeNo` | `string` | 否 | 为**哪家门店**进件；不传 = 主体级默认号（单店永远走这条）。 传它就是在走「分开结算」：微信侧一个商户号只能绑一个结算账户， 两家店各收各的钱，就得进件两次拿两个号。 |
| `entityNo` | `string` | 否 | 给哪张证照进件，可空 = 当前证照。多证照的老板在证照详情页进来时会带上它 |

**出参**（`data`）

类型：[`PaymentApplyment`](#paymentapplyment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 通道码，如 WECHAT |
| `channelName` | `string` | 是 | 通道展示名。取服务端的，端上不要再维护一份翻译 |
| `applyStatus` | [`PaymentApplyStatus`](#paymentapplystatus) | 是 | NONE / APPLYING / ACTIVE / REJECTED / FROZEN |
| `canReceiveMoney` | `boolean` | 是 | 这个通道现在能不能收钱。 **照着它显示，不要自己去比 applyStatus** —— 比错的表现是 「显示能收钱但收不了」，而这种错要到第一笔订单才暴露。 |
| `payMerchantNo` | `string` | 否 | 收款商户号业务键，通过后才有。门店挂收款号引用的就是它 |
| `subMchidMasked` | `string` | 否 | 二级商户号掩码。完整号不回显 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态：小微打个人（PERSONAL_BANK_CARD），其余打对公（MERCHANT_ID） |
| `settleAccountMasked` | `string` | 否 | 结算账号掩码。**明文永不回显**，包括给商家自己（ADR-002 §5） |
| `rejectReason` | `string` | 否 | 驳回原因。驳回时必有 —— 没有原因商家只能反复重提 |
| `missing` | `string`\[\] | 是 | 还缺哪些资料（settleAccount / licenses / settleAccountType）。空 = 资料齐了在等通道 |
| `submitted` | `boolean` | 是 | **有没有真的发给通道过。** <p>没有它，`APPLYING` 同时表示两件相反的事：入驻通过时建的占位（商家还没填过 任何东西）与「已发给通道、在等回执」。都显示成「审核中」的话，新商家读到的是 球在平台，而球其实在他自己脚下 —— 这正是「不能收钱」最常卡死的一步。 |
| `appliedAt` | `number` | 否 | 提交进件的时间。没提交过为空 |
| `activatedAt` | `number` | 否 | 通道开户完成的时间 —— 从这一刻起才真的能收钱 |
| `storeNo` | `string` | 否 | 这条进件是**为哪家门店**做的；空 = 主体级默认号。 多门店商家会有多条「微信 · 已开通」，不显示门店就分不清哪条是哪家店 —— 等于让他猜自己的钱打进了哪张卡。 |
| `channelMerchantId` | `string,null` | 否 | 渠道商户号**全号**（TDD-门店代码与商户渠道展示 C1）。只在主体已有支付侧支付商户时给；本地进件行为空。 |
| `sandbox` | `boolean,null` | 否 | 测试（沙箱）渠道。本地进件行为空 |
| `channelStatus` | `string,null` | 否 | 渠道状态，运营维护：ENABLED 已开通 / PENDING 待开通 / DISABLED 已停用。本地进件行为空 |
| `pendingReason` | `string,null` | 否 | 待开通原因：CHANNEL_NOT_LIVE 平台尚未支援此渠道 / ACCOUNT_UNVERIFIED 待补密钥并完成核验；可用时为空 |
| `enabledStores` | `object`（见下）\[\] \| `null` | 否 | 已启用该渠道账户的门店。本地进件行为空 |


#### POST `/biz/merchant/payment/{payChannel}/refresh`

回查进件结果　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `payChannel` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`PaymentApplyment`](#paymentapplyment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 通道码，如 WECHAT |
| `channelName` | `string` | 是 | 通道展示名。取服务端的，端上不要再维护一份翻译 |
| `applyStatus` | [`PaymentApplyStatus`](#paymentapplystatus) | 是 | NONE / APPLYING / ACTIVE / REJECTED / FROZEN |
| `canReceiveMoney` | `boolean` | 是 | 这个通道现在能不能收钱。 **照着它显示，不要自己去比 applyStatus** —— 比错的表现是 「显示能收钱但收不了」，而这种错要到第一笔订单才暴露。 |
| `payMerchantNo` | `string` | 否 | 收款商户号业务键，通过后才有。门店挂收款号引用的就是它 |
| `subMchidMasked` | `string` | 否 | 二级商户号掩码。完整号不回显 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态：小微打个人（PERSONAL_BANK_CARD），其余打对公（MERCHANT_ID） |
| `settleAccountMasked` | `string` | 否 | 结算账号掩码。**明文永不回显**，包括给商家自己（ADR-002 §5） |
| `rejectReason` | `string` | 否 | 驳回原因。驳回时必有 —— 没有原因商家只能反复重提 |
| `missing` | `string`\[\] | 是 | 还缺哪些资料（settleAccount / licenses / settleAccountType）。空 = 资料齐了在等通道 |
| `submitted` | `boolean` | 是 | **有没有真的发给通道过。** <p>没有它，`APPLYING` 同时表示两件相反的事：入驻通过时建的占位（商家还没填过 任何东西）与「已发给通道、在等回执」。都显示成「审核中」的话，新商家读到的是 球在平台，而球其实在他自己脚下 —— 这正是「不能收钱」最常卡死的一步。 |
| `appliedAt` | `number` | 否 | 提交进件的时间。没提交过为空 |
| `activatedAt` | `number` | 否 | 通道开户完成的时间 —— 从这一刻起才真的能收钱 |
| `storeNo` | `string` | 否 | 这条进件是**为哪家门店**做的；空 = 主体级默认号。 多门店商家会有多条「微信 · 已开通」，不显示门店就分不清哪条是哪家店 —— 等于让他猜自己的钱打进了哪张卡。 |
| `channelMerchantId` | `string,null` | 否 | 渠道商户号**全号**（TDD-门店代码与商户渠道展示 C1）。只在主体已有支付侧支付商户时给；本地进件行为空。 |
| `sandbox` | `boolean,null` | 否 | 测试（沙箱）渠道。本地进件行为空 |
| `channelStatus` | `string,null` | 否 | 渠道状态，运营维护：ENABLED 已开通 / PENDING 待开通 / DISABLED 已停用。本地进件行为空 |
| `pendingReason` | `string,null` | 否 | 待开通原因：CHANNEL_NOT_LIVE 平台尚未支援此渠道 / ACCOUNT_UNVERIFIED 待补密钥并完成核验；可用时为空 |
| `enabledStores` | `object`（见下）\[\] \| `null` | 否 | 已启用该渠道账户的门店。本地进件行为空 |


#### POST `/biz/merchant/payment/store/{storeNo}`

为门店单独开通收款　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`PaymentApplyment`](#paymentapplyment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 通道码，如 WECHAT |
| `channelName` | `string` | 是 | 通道展示名。取服务端的，端上不要再维护一份翻译 |
| `applyStatus` | [`PaymentApplyStatus`](#paymentapplystatus) | 是 | NONE / APPLYING / ACTIVE / REJECTED / FROZEN |
| `canReceiveMoney` | `boolean` | 是 | 这个通道现在能不能收钱。 **照着它显示，不要自己去比 applyStatus** —— 比错的表现是 「显示能收钱但收不了」，而这种错要到第一笔订单才暴露。 |
| `payMerchantNo` | `string` | 否 | 收款商户号业务键，通过后才有。门店挂收款号引用的就是它 |
| `subMchidMasked` | `string` | 否 | 二级商户号掩码。完整号不回显 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态：小微打个人（PERSONAL_BANK_CARD），其余打对公（MERCHANT_ID） |
| `settleAccountMasked` | `string` | 否 | 结算账号掩码。**明文永不回显**，包括给商家自己（ADR-002 §5） |
| `rejectReason` | `string` | 否 | 驳回原因。驳回时必有 —— 没有原因商家只能反复重提 |
| `missing` | `string`\[\] | 是 | 还缺哪些资料（settleAccount / licenses / settleAccountType）。空 = 资料齐了在等通道 |
| `submitted` | `boolean` | 是 | **有没有真的发给通道过。** <p>没有它，`APPLYING` 同时表示两件相反的事：入驻通过时建的占位（商家还没填过 任何东西）与「已发给通道、在等回执」。都显示成「审核中」的话，新商家读到的是 球在平台，而球其实在他自己脚下 —— 这正是「不能收钱」最常卡死的一步。 |
| `appliedAt` | `number` | 否 | 提交进件的时间。没提交过为空 |
| `activatedAt` | `number` | 否 | 通道开户完成的时间 —— 从这一刻起才真的能收钱 |
| `storeNo` | `string` | 否 | 这条进件是**为哪家门店**做的；空 = 主体级默认号。 多门店商家会有多条「微信 · 已开通」，不显示门店就分不清哪条是哪家店 —— 等于让他猜自己的钱打进了哪张卡。 |
| `channelMerchantId` | `string,null` | 否 | 渠道商户号**全号**（TDD-门店代码与商户渠道展示 C1）。只在主体已有支付侧支付商户时给；本地进件行为空。 |
| `sandbox` | `boolean,null` | 否 | 测试（沙箱）渠道。本地进件行为空 |
| `channelStatus` | `string,null` | 否 | 渠道状态，运营维护：ENABLED 已开通 / PENDING 待开通 / DISABLED 已停用。本地进件行为空 |
| `pendingReason` | `string,null` | 否 | 待开通原因：CHANNEL_NOT_LIVE 平台尚未支援此渠道 / ACCOUNT_UNVERIFIED 待补密钥并完成核验；可用时为空 |
| `enabledStores` | `object`（见下）\[\] \| `null` | 否 | 已启用该渠道账户的门店。本地进件行为空 |


#### GET `/biz/merchant/profile`

商家资料　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantProfile`](#merchantprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string,null` | 否 | 经营行业代码；旧档案未填写时为空 |
| `description` | `string,null` | 否 | 商家介绍；旧档案未填写时为空 |
| `currentStoreNo` | `string,null` | 否 | 当前会话选中的门店，没有可进入门店时为空 |
| `account` | `string,null` | 否 | 登录账号标识，支持手机或邮箱 |
| `subjectKind` | `string,null` | 否 | 会话主体类别（USR个人账号 / MCH商家身份） |
| `currentIdentity` | [`MerchantSessionIdentity`](#merchantsessionidentity) \| `null` | 否 | 当前选中的登录身份；账号尚未进入商家身份时为空 |
| `userNo` | `string,null` | 否 | 账号用户编号，用于跨身份保留个人设置 |
| `merchantNo` | `string` | 是 | 商家单号 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo |
| `status` | [`MerchantStatus`](#merchantstatus) | 是 | 入驻审核状态。非 ACTIVE 时 B 端只能看到入驻流程页 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型 |
| `tier` | [`MerchantTier`](#merchanttier) | 是 | 商家分层。一期恒为 SMALL |
| `phone` | `string` | 是 | 登录手机号，也是商家账号的主标识 |
| `displayName` | `string` | 否 | 当前登录账号的显示名（用户名）。空=没设过，端上显示「未设置」 |
| `isPickupPoint` | `boolean` | 是 | 是否承接自提点 —— 决定 B 端是否出现「履约台」入口（ADR-005） |
| `pickupNo` | `string` | 否 | 承接的自提点单号。`isPickupPoint=true` 时有值 |
| `rejectReason` | `string` | 否 | 驳回原因，status=REJECTED 时有值 |
| `favoriteCount` | `number` | 否 | 被顾客收藏的次数。后端一直在发（`MerchantProfileVO`），契约此前没接 —— 数据到端上就没了，而且不报错。店主看得见这个数才知道「关注我的人」在涨。 |
| `fundsMode` | [`FundsMode`](#fundsmode) | 否 | 资金路径。**B 端价格字段叫什么由它决定** —— 归集（钱进平台账户）下平台是销售主体、最终售价平台定，商家填的是「期望收购价」； 直连下他自己就是销售主体，那就是「售价」。 判据用它而不是门店的 `businessMode`：与积分能力同一根轴 —— **责任跟着钱走**。 还没进件的申请人为空：那时资金路径尚未确定， 猜一个默认值会让他在入驻页看到一个还轮不到他的字段名。 |
| `agreementPending` | `boolean` | 否 | <b>《商家服务协议》还没人勾</b>（三期）。 <p>只在**代填的单子**上为真 —— 运营代商家进件时不能替商户勾协议。 <p>⚠️ **不是「agreed_at 为空」**：存量单子这一列同样全是空的 （协议勾选此前从没落过库），那样判会让全体存量商家明天一早都看到 一条「你还没同意协议」，而他们当初确实勾过、只是没人记下来。 一条对所有人恒亮的提示等于没有提示。 <p>当前**只提示不拦截**：今天没有提现可挂，而拦上架或拦收款会打断 一家已经审核通过的店的生意 —— 协议没勾是平台流程造成的（运营代填）。 |


#### POST `/biz/merchant/quick-start`

无证照快速开店　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantProfile`](#merchantprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string,null` | 否 | 经营行业代码；旧档案未填写时为空 |
| `description` | `string,null` | 否 | 商家介绍；旧档案未填写时为空 |
| `currentStoreNo` | `string,null` | 否 | 当前会话选中的门店，没有可进入门店时为空 |
| `account` | `string,null` | 否 | 登录账号标识，支持手机或邮箱 |
| `subjectKind` | `string,null` | 否 | 会话主体类别（USR个人账号 / MCH商家身份） |
| `currentIdentity` | [`MerchantSessionIdentity`](#merchantsessionidentity) \| `null` | 否 | 当前选中的登录身份；账号尚未进入商家身份时为空 |
| `userNo` | `string,null` | 否 | 账号用户编号，用于跨身份保留个人设置 |
| `merchantNo` | `string` | 是 | 商家单号 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo |
| `status` | [`MerchantStatus`](#merchantstatus) | 是 | 入驻审核状态。非 ACTIVE 时 B 端只能看到入驻流程页 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型 |
| `tier` | [`MerchantTier`](#merchanttier) | 是 | 商家分层。一期恒为 SMALL |
| `phone` | `string` | 是 | 登录手机号，也是商家账号的主标识 |
| `displayName` | `string` | 否 | 当前登录账号的显示名（用户名）。空=没设过，端上显示「未设置」 |
| `isPickupPoint` | `boolean` | 是 | 是否承接自提点 —— 决定 B 端是否出现「履约台」入口（ADR-005） |
| `pickupNo` | `string` | 否 | 承接的自提点单号。`isPickupPoint=true` 时有值 |
| `rejectReason` | `string` | 否 | 驳回原因，status=REJECTED 时有值 |
| `favoriteCount` | `number` | 否 | 被顾客收藏的次数。后端一直在发（`MerchantProfileVO`），契约此前没接 —— 数据到端上就没了，而且不报错。店主看得见这个数才知道「关注我的人」在涨。 |
| `fundsMode` | [`FundsMode`](#fundsmode) | 否 | 资金路径。**B 端价格字段叫什么由它决定** —— 归集（钱进平台账户）下平台是销售主体、最终售价平台定，商家填的是「期望收购价」； 直连下他自己就是销售主体，那就是「售价」。 判据用它而不是门店的 `businessMode`：与积分能力同一根轴 —— **责任跟着钱走**。 还没进件的申请人为空：那时资金路径尚未确定， 猜一个默认值会让他在入驻页看到一个还轮不到他的字段名。 |
| `agreementPending` | `boolean` | 否 | <b>《商家服务协议》还没人勾</b>（三期）。 <p>只在**代填的单子**上为真 —— 运营代商家进件时不能替商户勾协议。 <p>⚠️ **不是「agreed_at 为空」**：存量单子这一列同样全是空的 （协议勾选此前从没落过库），那样判会让全体存量商家明天一早都看到 一条「你还没同意协议」，而他们当初确实勾过、只是没人记下来。 一条对所有人恒亮的提示等于没有提示。 <p>当前**只提示不拦截**：今天没有提现可挂，而拦上架或拦收款会打断 一家已经审核通过的店的生意 —— 协议没勾是平台流程造成的（运营代填）。 |


### message

#### GET `/biz/message`

商家消息列表　🔒

**入参**：无

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/biz/message/{messageNo}/read`

标记已读　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `messageNo` | path | `string` | 是 | 站内消息单号 |

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/biz/message/read-all`

全部已读　🔒

**入参**：无

**出参**（`data`）

类型：[`Message`](#message)\[\]


#### POST `/biz/message/subscribe`

上报订阅消息授权结果（小程序里的商家页面）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/message/unread-count`

未读数（红点轮询，只给一个数）　🔒

**入参**：无

**出参**（`data`）

类型：`number`


### my-spec-dims

#### GET `/biz/my-spec-dims`

我建的规格维度（含用量与配额）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantSpecDim`](#merchantspecdim)\[\]


#### POST `/biz/my-spec-dims/{dimNo}/archive`

停用/启用自建维度　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/my-spec-dims/{dimNo}/rename`

给自建维度改名　🔒

**入参**：无

**出参**（`data`）

类型：`any`


### notify

#### PUT `/biz/notify/email`

改本店的邮件接收地址　🔒

**入参**：无

**出参**（`data`）

类型：[`NotifySetting`](#notifysetting)


#### GET `/biz/notify/setting`

本店的通知开关与企微群状态　🔒

**入参**：无

**出参**（`data`）

类型：[`NotifySetting`](#notifysetting)


#### PUT `/biz/notify/setting`

改本店某个场景某条通道的开关　🔒

**入参**：无

**出参**（`data`）

类型：[`NotifySetting`](#notifysetting)


#### PUT `/biz/notify/sms-phones`

改本店的额外短信接收号　🔒

**入参**：无

**出参**（`data`）

类型：[`NotifySetting`](#notifysetting)


#### PUT `/biz/notify/wecom`

录入本店的企业微信群机器人地址　🔒

**入参**：无

**出参**（`data`）

类型：[`NotifySetting`](#notifysetting)


#### POST `/biz/notify/wecom/test`

往本店的企微群发一条测试　🔒

**入参**：无

**出参**（`data`）

类型：`boolean`


### order

#### GET `/biz/order`

订单列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |
| `status` | query | [`OrderStatus`](#orderstatus) | 否 | 状态筛选，取值见对应枚举 |
| `allStores` | query | `boolean` | 否 | — |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`Order`](#order)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### GET `/biz/order/{orderNo}`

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


#### POST `/biz/order/{orderNo}/confirm-offline-pay`

确认线下收款　🔒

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


#### POST `/biz/order/{orderNo}/delivered`

自送已送达　🔒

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


#### POST `/biz/order/{orderNo}/express`

叫快递上门取件　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`BookExpressReq`](#bookexpressreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrier` | `string` | 是 | 微信 delivery_id |
| `weightKg` | `number` | 是 | 申报重量（公斤），0.1–30。快递员上门称重后以计费重量为准 |

**出参**（`data`）

类型：[`ExpressPickup`](#expresspickup)


#### GET `/biz/order/{orderNo}/express`

取件单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`ExpressPickup`](#expresspickup)


#### POST `/biz/order/{orderNo}/express/cancel`

取消取件　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`ExpressPickup`](#expresspickup)


#### GET `/biz/order/{orderNo}/express/quotes`

快递报价　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |
| `weightKg` | query | `number` | 是 | — |

**出参**（`data`）

类型：[`ExpressQuote`](#expressquote)\[\]


#### POST `/biz/order/{orderNo}/fulfillment-change`

配送方式切换　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`MerchantFulfillmentChange`](#merchantfulfillmentchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `order` | [`Order`](#order) | 是 | 更新后的订单摘要 |
| `version` | `number` | 是 | 新的并发更新版本 |


#### GET `/biz/order/{orderNo}/fulfillment-options`

配送方式切换资格　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`MerchantFulfillmentOptions`](#merchantfulfillmentoptions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `subOrderNo` | `string` | 是 | 门店子订单号 |
| `currentFulfillment` | `string` | 是 | 当前履约方式 |
| `version` | `number` | 是 | 并发更新版本 |
| `options` | [`MerchantFulfillmentOption`](#merchantfulfillmentoption)\[\] | 是 | 本门店可选的履约方式 |


#### GET `/biz/order/{orderNo}/inventory-trace`

订单库存追溯　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`MerchantInventoryTrace`](#merchantinventorytrace)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Order identifier whose inventory lifecycle is being audited. |
| `syncEvents` | `object`（见下）\[\] | 是 | Inventory synchronization events associated with this order. |
| `reservations` | `object`（见下）\[\] | 是 | Physical stock reservations associated with this order. |

`syncEvents[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `aggregateId` | `string` | 是 | Event aggregate that produced this synchronization. |
| `eventType` | `string` | 是 | Inventory or order event type. |
| `source` | `string` | 是 | System that requested or handled the synchronization. |
| `status` | [`InventorySyncEventState`](#inventorysynceventstate) | 是 | Delivery state of the synchronization event. |
| `outboxMode` | [`InventoryOutboxMode`](#inventoryoutboxmode) | 是 | Outbox implementation that persisted the event. |

`reservations[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reservationId` | `string` | 是 | Inventory reservation identifier. |
| `ownerId` | `string` | 是 | Business owner identifier for the reservation. |
| `status` | `string` | 是 | Current lifecycle state of the reservation. |
| `lifecycleVersion` | `number,null` | 是 | Version used to detect concurrent lifecycle updates. |
| `outboundNo` | `string,null` | 是 | Outbound document that issued the reserved stock, if issued. |
| `createdAt` | `string,null` | 是 | Reservation creation time. |
| `lines` | `object`（见下）\[\] | 是 | Per-item quantities and issue/return history. |

`reservations[].lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `lineNo` | `number` | 是 | Line number within the reservation. |
| `fulfillmentRef` | `string,null` | 是 | Fulfillment reference linked to this reservation line, if present. |
| `itemId` | `string` | 是 | Inventory item identifier. |
| `locationId` | `string` | 是 | Physical location identifier. |
| `reservedQty` | `number` | 是 | Quantity originally reserved. |
| `issuedQty` | `number` | 是 | Quantity issued to fulfillment. |
| `releasedQty` | `number` | 是 | Quantity released without being issued. |
| `outboundNo` | `string,null` | 是 | Outbound document identifier for issued quantity. |
| `issuedAt` | `string,null` | 是 | Time the reservation line was issued, if issued. |
| `updatedBy` | `string,null` | 是 | Staff or process that last updated the issue record. |
| `issueLedger` | `object`（见下）\[\] | 是 | Immutable inventory ledger rows generated by issuing this line. |
| `returns` | `object`（见下）\[\] | 是 | Returns received against this reservation line. |

`reservations[].lines[].issueLedger[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | Inventory ledger row identifier. |
| `docNo` | `string` | 是 | Inventory document that recorded the quantity change. |
| `reasonCode` | `string` | 是 | Business reason code for the quantity change. |
| `qtyDelta` | `number` | 是 | Signed quantity change recorded by the ledger. |
| `balanceBefore` | `number` | 是 | Stock balance before applying this ledger entry. |
| `balanceAfter` | `number` | 是 | Stock balance after applying this ledger entry. |
| `operator` | `string,null` | 是 | Human-readable operator name, if available. |
| `createdBy` | `string,null` | 是 | Creator identifier, if available. |
| `occurredAt` | `string` | 是 | Business occurrence time of the ledger entry. |

`reservations[].lines[].returns[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receiptNo` | `string` | 是 | Inventory receipt identifier. |
| `afterSaleNo` | `string` | 是 | After-sale case associated with the return. |
| `qty` | `number` | 是 | Returned quantity received into inventory. |
| `quality` | `string` | 是 | Quality classification recorded at receipt. |
| `locationId` | `string` | 是 | Physical location that received the return. |
| `inboundNo` | `string` | 是 | Inbound document generated for the return. |
| `createdBy` | `string,null` | 是 | Staff or process that created the receipt. |
| `createdAt` | `string` | 是 | Receipt creation time. |


#### GET `/biz/order/{orderNo}/logistics-updates`

物流更新记录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`LogisticsUpdateRecord`](#logisticsupdaterecord)\[\]


#### GET `/biz/order/{orderNo}/points-earning`

订单赠送积分进度　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`OrderPointsEarning`](#orderpointsearning)\[\]


#### POST `/biz/order/{orderNo}/prepare`

开始备货　🔒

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


#### POST `/biz/order/{orderNo}/ship`

快递发货　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`ShipReq`](#shipreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expressNo` | `string` | 是 | 快递单号。填了即视为已发货，订单流转到 SHIPPED |
| `expressCompany` | `string` | 是 | 快递公司，取 `EXPRESS_COMPANIES` 里的码（微信 delivery_id，如 SF / ZTO）。 **与运单号成对必填**：微信发货信息录入缺一就拒（268485226 / 268485227）， 而不报的后果是那笔订单的货款一直冻在微信那边 —— 买家无感，商家几天后才发现。 |
| `confirmExistingTrace` | `boolean` | 否 | Explicitly confirm shipping after the server detects a pre-existing carrier trace. |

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


#### POST `/biz/order/{orderNo}/ship/precheck`

运单预检　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

**出参**（`data`）

类型：[`ShipPrecheck`](#shipprecheck)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verdict` | [`ShipPrecheckVerdict`](#shipprecheckverdict) | 是 | 提交前的运单有效性判断。 |
| `source` | `string,null` | 否 | 给出判断的物流渠道。 |
| `status` | `string,null` | 否 | 查询到的运单状态。 |
| `checkedAt` | `number` | 是 | 查询时间，UTC 毫秒时间戳。 |
| `reason` | `string,null` | 否 | 需要商家关注的判断说明。 |
| `confirmationRequired` | `boolean` | 是 | 是否需要商家确认后再发货。 |


#### GET `/biz/order/{orderNo}/trace`

物流轨迹　🔒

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


#### POST `/biz/order/{orderNo}/waybill`

更正运单　🔒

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


#### GET `/biz/order/worklist`

按优先级分页的订单待办　🔒

**入参**：无

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`MerchantOrderWorkItem`](#merchantorderworkitem)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


### payment

#### GET `/biz/payment/app-grant`

已授权的第三方　🔒

**入参**：无

**出参**（`data`）

类型：[`PayAppGrant`](#payappgrant)\[\]


#### POST `/biz/payment/app-grant`

授权第三方　🔒

**入参**：无

**出参**（`data`）

类型：[`PayAppGrant`](#payappgrant)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number,null` | 是 | 授权记录 id：near-pay v2 不再给，恒为 null；撤销与去重都按 appNo |
| `appNo` | `string` | 是 | 第三方接入方 AppId |
| `appName` | `string,null` | 是 | 第三方名称 |
| `actions` | [`PayGrantAction`](#paygrantaction)\[\] | 是 | 授权的动作 |
| `status` | [`PayGrantStatus`](#paygrantstatus) | 是 | 已授权 / 已撤销 |
| `grantedAt` | `number,null` | 是 | 授权时间（UTC 毫秒） |


#### DELETE `/biz/payment/app-grant/{appNo}`

撤销第三方授权　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/payment/collection`

代客收款（动态码）　🔒

**入参**：无

**出参**（`data`）

类型：[`PayCollectResult`](#paycollectresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payOrderNo` | `string` | 是 | 这笔代客收款建出的支付单号（PYO…）；到账后在收款流水里按它对得上 |
| `token` | `string` | 是 | 一次性收银令牌：只在这一次响应里出现，不落任何本地存储 |
| `expireAt` | `number` | 是 | 链接到期（UTC 毫秒） |
| `checkoutUrl` | `string` | 是 | 顾客扫的收银台链接 —— 页面据此画二维码 |


#### POST `/biz/payment/offline-records`

记一笔 App 外收款　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `Idempotency-Key` | header | `string` | 是 | — |

请求体：[`OfflineRecordCreateReq`](#offlinerecordcreatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `amountMinor` | `number` | 是 | 金额（最小单位，> 0）；TWD 必须是 100 的倍数（整元） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 必须等于门店市场币种（台湾 TWD） |
| `method` | [`OfflineRecordMethod`](#offlinerecordmethod) | 是 | 现金 / 银行转账 / 外部刷卡机 / 其他 |
| `orderNo` | `string` | 否 | 本店子单号（GET /biz/order 的 orderNo）；不是本店的 → 10404 |
| `note` | `string` | 否 | ≤ 100 字 |
| `receivedAt` | `string` | 否 | 实际收款时刻，ISO 8601 带偏移；不传 = 现在。不得晚于现在 +2 分钟、不得早于门店时区「今天 − 31 天」00:00 |

**出参**（`data`）

类型：[`OfflineRecord`](#offlinerecord)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `recordNo` | `string` | 是 | 记录号（OFR…），与支付单号空间不重叠 |
| `amountMinor` | `number` | 是 | 金额（最小单位；按门店市场 currencyScale 解释，TWD 必为 100 的倍数） |
| `currency` | `string` | 是 | 门店市场币种 |
| `method` | [`OfflineRecordMethod`](#offlinerecordmethod) | 是 | 收款方式 |
| `orderNo` | `string,null` | 是 | 引用的本店子单号；只是引用，不推订单状态 |
| `note` | `string,null` | 是 | 备注 |
| `receivedAt` | `string` | 是 | 实际收款时刻，ISO 8601 带门店市场偏移 |
| `recordedBy` | `string` | 是 | 记账人号 |
| `recordedByName` | `string,null` | 是 | 记账人名字；取不到为 null，端上退回显示 recordedBy |
| `recordedAt` | `string` | 是 | 记账时刻，ISO 8601 带门店市场偏移 |
| `status` | [`OfflineRecordStatus`](#offlinerecordstatus) | 是 | 已记 / 已作废 |
| `corrected` | `boolean` | 是 | 是否被更正过 |
| `version` | `number` | 是 | 每次更正 / 作废 +1；更正、作废时作为 expectedVersion 带回 |
| `history` | [`OfflineRecordHistory`](#offlinerecordhistory)\[\] | 是 | 留痕，按时间正序 |


#### GET `/biz/payment/offline-records`

App 外收款记录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `from` | query | `string` | 否 | — |
| `to` | query | `string` | 否 | — |
| `method` | query | [`OfflineRecordMethod`](#offlinerecordmethod)\[\] | 否 | — |
| `status` | query | [`OfflineRecordStatus`](#offlinerecordstatus)\[\] | 否 | 状态筛选，取值见对应枚举 |
| `q` | query | `string` | 否 | — |
| `orderNo` | query | `string` | 否 | 订单单号（按商家拆单后的子订单） |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`OfflineRecordPage`](#offlinerecordpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`OfflineRecord`](#offlinerecord)\[\] | 是 | 按实收时间倒序 |
| `nextCursor` | `string,null` | 是 | 下一页游标；null = 没有了 |


#### GET `/biz/payment/offline-records/summary`

App 外收款合计　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `from` | query | `string` | 否 | — |
| `to` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`OfflineRecordSummary`](#offlinerecordsummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string` | 是 | 门店市场的 yyyy-MM-dd，含 |
| `to` | `string` | 是 | 门店市场的 yyyy-MM-dd，含 |
| `currency` | `string` | 是 | 门店市场币种 |
| `count` | `number` | 是 | 未作废笔数 |
| `amountMinor` | `number` | 是 | 未作废合计（最小单位） |


#### GET `/biz/payment/qr-code`

本店收款码　🔒

**入参**：无

**出参**（`data`）

类型：[`PayQrCode`](#payqrcode)\[\]


#### POST `/biz/payment/qr-code`

生成收款码　🔒

**入参**：无

**出参**（`data`）

类型：[`PayQrCode`](#payqrcode)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qrCode` | `string` | 是 | 码值（随机、不可枚举），也是停用时的标识 |
| `kind` | [`PayQrKind`](#payqrkind) | 是 | 门店码或桌台码 |
| `tableRef` | `string,null` | 是 | 桌号（桌台码才有） |
| `currency` | `string` | 是 | 币种（按门店市场） |
| `singleLimitMinor` | `number` | 是 | 单笔上限（最小单位） |
| `dailyLimitMinor` | `number` | 是 | 单码每日累计上限（最小单位） |
| `status` | [`PayQrStatus`](#payqrstatus) | 是 | 使用中 / 已停用（停用不可恢复） |
| `url` | `string` | 是 | 顾客扫的链接 |


#### PUT `/biz/payment/qr-code/disabled`

停用收款码　🔒

**入参**

请求体：[`QrCodeRefReq`](#qrcoderefreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qrCode` | `string` | 是 | 收款码 |
| `voidUnpaid` | `boolean` | 否 | 同时作废这张码还没付的单：已打开的付款页立即不能付 |

**出参**（`data`）

类型：`any`


#### GET `/biz/payment/refund`

本店最近退款　🔒

**入参**：无

**出参**（`data`）

类型：[`PayRefundItem`](#payrefunditem)\[\]


#### POST `/biz/payment/refund`

发起原路退款　🔒

**入参**：无

**出参**（`data`）

类型：[`PayRefundItem`](#payrefunditem)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payRefundNo` | `string` | 是 | 退款单号（PYR…） |
| `payOrderId` | `number` | 是 | 原支付单的内部 id（只用于同一页内去重，不展示） |
| `amountMinor` | `number` | 是 | 退款金额（最小单位） |
| `currency` | `string` | 是 | 币种，与原支付单一致 |
| `status` | `string` | 是 | PENDING_REVIEW 待平台复核 / DISPATCHED 退款中 / SUCCEEDED / FAILED / REJECTED … |
| `reason` | `string,null` | 是 | 商家填的退款原因；平台复核时唯一能看到的「为什么」 |
| `requestedBy` | `string,null` | 是 | 发起的商家账号 |
| `createdAt` | `number,null` | 是 | 发起时间（UTC 毫秒） |
| `succeededAt` | `number,null` | 是 | 退成时间（UTC 毫秒）；未退成为空 |
| `pendingReason` | `string,null` | 否 | 退款中的子原因：MANUAL_CONFIRM 渠道结果待人工确认（扫码篇 AS-15）；其余为空 |


#### GET `/biz/payment/statement`

本店收款日流水　🔒

**入参**：无

**出参**（`data`）

类型：[`PayDailyStatement`](#paydailystatement)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bizDate` | `string` | 是 | 业务日（门店市场时区）YYYY-MM-DD |
| `currency` | `string` | 是 | 本店市场的收款币种 |
| `paidCount` | `number` | 是 | 当日成功收款笔数 |
| `paidMinor` | `number` | 是 | 当日成功收款合计（最小单位） |
| `refundCount` | `number` | 是 | 当日退成笔数 |
| `refundMinor` | `number` | 是 | 当日退成合计（最小单位） |
| `items` | [`PayStatementItem`](#paystatementitem)\[\] | 是 | 明细，时间倒序；一天最多 1000 行（合计照算） |


#### GET `/biz/payment/store-method`

本店付款方式　🔒

**入参**：无

**出参**（`data`）

类型：[`PayStoreMethods`](#paystoremethods)


#### PUT `/biz/payment/store-method`

保存本店付款方式　🔒

**入参**

请求体：[`PayStoreMethodReq`](#paystoremethodreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 本次保存的幂等号，重试沿用 |
| `expectedVersion` | `number` | 是 | 读取时拿到的 version |
| `enabledProductCodes` | `string`\[\] | 是 | 要开启的产品码（至少一个，只能在可开范围内） |

**出参**（`data`）

类型：[`PayStoreMethods`](#paystoremethods)


#### GET `/biz/payment/store-method-preference`

本店付款方式设置　🔒

**入参**：无

**出参**（`data`）

类型：[`PayStoreMethodPreferences`](#paystoremethodpreferences)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 当前门店编号 |
| `mode` | [`PayStoreMethodMode`](#paystoremethodmode) | 是 | 继承商户配置或在门店自定义 |
| `version` | `number` | 是 | 门店设置版本 |
| `eligibilityRevision` | `string` | 是 | 商户及门店渠道资格版本 |
| `items` | [`PayStoreMethodPreference`](#paystoremethodpreference)\[\] | 是 | 正式与测试分别列出的支付方式 |


#### PUT `/biz/payment/store-method-preference`

保存本店付款方式设置　🔒

**入参**

请求体：[`PayStoreMethodPreferencesReq`](#paystoremethodpreferencesreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 保存请求的幂等编号 |
| `expectedVersion` | `number` | 是 | 最近读取的门店设置版本 |
| `eligibilityRevision` | `string` | 是 | 最近读取的商户及门店渠道资格版本 |
| `mode` | [`PayStoreMethodMode`](#paystoremethodmode) | 是 | 继承商户配置或在门店自定义 |
| `enabledMethods` | [`PayMethodChoice`](#paymethodchoice)\[\] | 是 | 自定义模式下启用的方式，继承模式传空 |

**出参**（`data`）

类型：[`PayStoreMethodPreferences`](#paystoremethodpreferences)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 当前门店编号 |
| `mode` | [`PayStoreMethodMode`](#paystoremethodmode) | 是 | 继承商户配置或在门店自定义 |
| `version` | `number` | 是 | 门店设置版本 |
| `eligibilityRevision` | `string` | 是 | 商户及门店渠道资格版本 |
| `items` | [`PayStoreMethodPreference`](#paystoremethodpreference)\[\] | 是 | 正式与测试分别列出的支付方式 |


### payout-account

#### GET `/biz/payout-account`

我的收款账户　🔒

**入参**：无

**出参**（`data`）

类型：[`PayoutAccount`](#payoutaccount)\[\]


#### POST `/biz/payout-account`

提交收款账户　🔒

**入参**：无

**出参**（`data`）

类型：[`PayoutAccount`](#payoutaccount)


### period

#### GET `/biz/period`

社区集单：按状态列期　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchPeriod`](#batchperiod)\[\]


#### GET `/biz/period/{periodNo}`

社区集单：一期详情（按商品 / 自提点汇总）　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchPeriodDetail`](#batchperioddetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `period` | [`BatchPeriod`](#batchperiod) | 是 | 这一期本身（份数、人数、金额已现算） |
| `byGoods` | `object`（见下）\[\] | 是 | 按商品汇总的份数，只算已付款且未退的 —— 采购按它 |
| `byPickup` | `object`（见下）\[\] | 是 | 按自提点汇总的份数 —— 配送按它 |

`byGoods[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `qty` | `number` | 是 | — |

`byPickup[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string,null` | 是 | — |
| `pickupName` | `string,null` | 是 | — |
| `qty` | `number` | 是 | — |


#### POST `/biz/period/{periodNo}/cutoff`

社区集单：提前截单　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchPeriod`](#batchperiod)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `periodNo` | `string` | 是 | 期号（`PD…`） |
| `activityNo` | `string` | 是 | 这一期属于哪个集单活动 |
| `activityName` | `string,null` | 否 | 活动名，列表上「09-18 · 每日鲜果」的后半段 |
| `periodDate` | `string` | 是 | 截单日 YYYY-MM-DD |
| `cutoffAt` | `number` | 是 | 截单时刻（毫秒）。商家提前截单后是那一刻 |
| `pickupDate` | `string` | 是 | 提货日 YYYY-MM-DD |
| `pickupFrom` | `string,null` | 否 | 提货日几点起 HH:mm |
| `status` | [`BatchPeriodStatus`](#batchperiodstatus) | 是 | 见  {@link  BatchPeriodStatus } |
| `qty` | `number` | 是 | 已付款且未退的份数 |
| `customers` | `number` | 是 | 下单人数（去重） |
| `amountMinor` | `number` | 是 | 已付款且未退的金额（分） |
| `minQty` | `number,null` | 否 | 起订量，空 = 不设 |
| `periodQuota` | `number,null` | 否 | 每期上限，空 = 不限 |
| `decideDeadline` | `number,null` | 否 | SHORT 时：过了这个点不处理就自动取消并退款 |


#### POST `/biz/period/{periodNo}/decision`

社区集单：未达起订量时取消本期或照常发货　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchPeriod`](#batchperiod)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `periodNo` | `string` | 是 | 期号（`PD…`） |
| `activityNo` | `string` | 是 | 这一期属于哪个集单活动 |
| `activityName` | `string,null` | 否 | 活动名，列表上「09-18 · 每日鲜果」的后半段 |
| `periodDate` | `string` | 是 | 截单日 YYYY-MM-DD |
| `cutoffAt` | `number` | 是 | 截单时刻（毫秒）。商家提前截单后是那一刻 |
| `pickupDate` | `string` | 是 | 提货日 YYYY-MM-DD |
| `pickupFrom` | `string,null` | 否 | 提货日几点起 HH:mm |
| `status` | [`BatchPeriodStatus`](#batchperiodstatus) | 是 | 见  {@link  BatchPeriodStatus } |
| `qty` | `number` | 是 | 已付款且未退的份数 |
| `customers` | `number` | 是 | 下单人数（去重） |
| `amountMinor` | `number` | 是 | 已付款且未退的金额（分） |
| `minQty` | `number,null` | 否 | 起订量，空 = 不设 |
| `periodQuota` | `number,null` | 否 | 每期上限，空 = 不限 |
| `decideDeadline` | `number,null` | 否 | SHORT 时：过了这个点不处理就自动取消并退款 |


#### GET `/biz/period/{periodNo}/purchase-lines`

社区集单：按 SKU 汇总给进货单　🔒

**入参**：无

**出参**（`data`）

类型：[`BatchPurchaseLine`](#batchpurchaseline)\[\]


### pickable-props

#### GET `/biz/pickable-props`

还能加进这一类的商品参数（本类目已配 + 平台通用 + 自建）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)\[\]


### pickup

#### POST `/biz/pickup/{orderNo}/report`

破损短少上报　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`ReportShortageReq`](#reportshortagereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 出问题的 SKU |
| `kind` | [`ArrivalIssueKind`](#arrivalissuekind) | 是 | 问题类型：少件 / 破损。两者的售后责任判定不同 |
| `qty` | `number` | 是 | 缺/坏了几件。此前端上不收集这个数，后端落库恒为 1，分拣汇总的短缺数字从设计上就是错的 |
| `note` | `string` | 是 | 情况说明。承接方填，供货方与平台据此定责 |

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


#### POST `/biz/pickup/arrived`

标记到货　🔒

**入参**

请求体：[`MarkArrivedReq`](#markarrivedreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNos` | `string`\[\] | 是 | 批量：一次到货通常是一整批，逐单调用会让通知发成 N 条 |
| `pickupNo` | `string` | 否 | 给哪个自提点登记；**不传 = 当前门店的那个点**。 一个商家两家店两个点是常态（自提点归属到门店之后）。不传且当前门店没有点时 后端会拒 —— 而不是悄悄登记到另一个点上。 |

**出参**（`data`）

类型：[`Order`](#order)\[\]


#### GET `/biz/pickup/orders`

本自提点订单　🔒

**入参**：无

**出参**（`data`）

类型：[`Order`](#order)\[\]


#### GET `/biz/pickup/overview`

自提点履约总览　🔒

**入参**：无

**出参**（`data`）

类型：[`PickupOverview`](#pickupoverview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 自提点单号 |
| `pickupName` | `string` | 是 | 自提点名称 |
| `pendingVerify` | `number` | 是 | 待核销单数 —— 到货了还没人来取的 |
| `arrivedBatches` | `number` | 是 | 今日到货批次 |
| `serviceFeeMinor` | `number` | 是 | 累计履约服务费（最小货币单位） |


#### GET `/biz/pickup/picking`

分拣单　🔒

**入参**：无

**出参**（`data`）

类型：[`PickingRow`](#pickingrow)\[\]


#### POST `/biz/pickup/verify`

核销自提码　🔒

**入参**

请求体：[`VerifyReq`](#verifyreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verifyCode` | `string` | 是 | 取货码。字段名必须是 `verifyCode` —— 后端 `BizPickupController.VerifyReq` 收的是它。 这里曾经写作 `code`：**路径对得上、body 对不上**，守卫只比路径看不出来， 联调时才会以 400 的形式暴露。 |
| `onBehalf` | `boolean` | 否 | 代客核销（老人没带手机，店主代为确认）。留痕在服务端 |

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


#### POST `/biz/pickup/verify/batch`

批量核销　🔒

**入参**

请求体：[`VerifyBatchReq`](#verifybatchreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verifyCodes` | `string`\[\] | 是 | 一批取货码。**逐条尝试、不整批回滚** —— 失败的逐条回报（见 `VerifyBatchResult`）， 否则一张废码会让另外几单白扫。 |

**出参**（`data`）

类型：[`VerifyBatchResult`](#verifybatchresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `successCount` | `number` | 是 | 成功核销的单数 |
| `failed` | `object`（见下）\[\] | 是 | 失败明细。code 是那张码，reason 是为什么不行 |

`failed[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | — |
| `reason` | `string` | 是 | — |


#### GET `/biz/pickup/verify/search`

按取货码片段搜单　🔒

**入参**：无

**出参**（`data`）

类型：[`Order`](#order)\[\]


### pickup-points

#### POST `/biz/pickup-points`

自建自提点（待运营核实）　🔒

**入参**：无

**出参**（`data`）

类型：[`PickupCandidate`](#pickupcandidate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 取货点号 |
| `name` | `string` | 是 | 名称 |
| `address` | `string,null` | 否 | 地址 |
| `type` | [`PickupPointType`](#pickuppointtype) | 是 | 类型 |
| `status` | `string` | 是 | ACTIVE / PENDING / REJECTED …；本店自建的 PENDING 点可引用，别家的不行 |
| `communityNo` | `string` | 是 | 所在社区号 |
| `communityName` | `string,null` | 否 | 所在社区名 |
| `ownerStoreNo` | `string,null` | 否 | STORE 点的承接门店；= 本店即「我自建的」 |
| `rejectReason` | `string,null` | 否 | 被驳回的原因。**要原样回商家** —— 不写等于让人猜 |


#### GET `/biz/pickup-points/candidates`

门店可引用的取货点候选　🔒

**入参**：无

**出参**（`data`）

类型：[`PickupCandidate`](#pickupcandidate)\[\]


### plan

#### GET `/biz/plan`

我的套餐（档位/用量/三档对比）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantPlan`](#merchantplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planCode` | `string` | 是 | 档位码。**文案用 `planName`，不要按 code 自己映射** —— 运营改了名端上不会跟着变 |
| `planName` | `string` | 是 | 档位显示名（「成长版」） |
| `status` | [`PlanStatus`](#planstatus) | 是 | ACTIVE 生效中 / GRACE 宽限期（**能力全保留**，7 天）/ EXPIRED 已过期并降级。 <p>GRACE 要显示成「即将到期，请尽快续费」而**不是**「已失效」： 他的门店、子账号、跨店数据一样都没少，这时候说失效只会让他打客服电话。 |
| `startAt` | `number,null` | 否 | 订阅起始时间（毫秒）。null = 还没有过任何订阅 |
| `expireAt` | `number,null` | 否 | 到期时间（毫秒）。null = 不到期（免费档） |
| `storeQuota` | `number` | 是 | 生效门店额度 |
| `storeUsed` | `number` | 是 | 已用门店数。**后端算，只数营业中的店** —— 端上自己数会与建店那道闸的口径分岔 |
| `staffQuota` | `number` | 是 | 生效子账号额度 |
| `staffUsed` | `number` | 是 | 已用子账号数（不含老板本人） |
| `crossStoreStats` | `boolean` | 是 | 有没有跨店总览与对比 |
| `trialUsed` | `boolean` | 是 | 试用是否已用过。**一主体一次，永不回退** |
| `trialTier` | `string,null` | 否 | 可试用的目标档位码；null = 现在不能试用（已用过 / 已经是付费档 / 平台没配试用）。 <p>端上按它决定要不要显示「免费试用」按钮 —— 不要自己用 `planCode === 'FREE' && !trialUsed` 推：那会漏掉「平台把试用天数配成 0」这种情况。 |
| `trialDays` | `number,null` | 否 | 试用天数，配合 `trialTier` 显示「免费试用 14 天」 |
| `suspendedStores` | `string`\[\] | 是 | 因降级被压成只读的门店名。 <p>**只含平台压的那几家**，商家自己停用的不在里面 —— 页面要写明是「哪几家」：只说「部分门店已停用」，他得自己一家家点开去找。 |
| `tiers` | [`PlanTier`](#plantier)\[\] | 是 | 三档对比，顺序即展示顺序（后端按 sort 排好） |
| `suspendedStoreDetails` | [`SuspendedStore`](#suspendedstore)\[\] | 否 | 同 `suspendedStores` 那几家，带门店号与未完成订单数。 `suspendedStores` 保持门店名数组不变（老端直接 join 显示它），新端读这个。 |
| `graceUntil` | `number,null` | 否 | 宽限期截止（epoch 毫秒）= 到期 + 7 天；`EXPIRED` 或没有到期日为 null。 **后端算好给**，端上不要再按「到期 + 7 天」自己推。 |


#### POST `/biz/plan/trial`

自助开通试用（一主体一次）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantPlan`](#merchantplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planCode` | `string` | 是 | 档位码。**文案用 `planName`，不要按 code 自己映射** —— 运营改了名端上不会跟着变 |
| `planName` | `string` | 是 | 档位显示名（「成长版」） |
| `status` | [`PlanStatus`](#planstatus) | 是 | ACTIVE 生效中 / GRACE 宽限期（**能力全保留**，7 天）/ EXPIRED 已过期并降级。 <p>GRACE 要显示成「即将到期，请尽快续费」而**不是**「已失效」： 他的门店、子账号、跨店数据一样都没少，这时候说失效只会让他打客服电话。 |
| `startAt` | `number,null` | 否 | 订阅起始时间（毫秒）。null = 还没有过任何订阅 |
| `expireAt` | `number,null` | 否 | 到期时间（毫秒）。null = 不到期（免费档） |
| `storeQuota` | `number` | 是 | 生效门店额度 |
| `storeUsed` | `number` | 是 | 已用门店数。**后端算，只数营业中的店** —— 端上自己数会与建店那道闸的口径分岔 |
| `staffQuota` | `number` | 是 | 生效子账号额度 |
| `staffUsed` | `number` | 是 | 已用子账号数（不含老板本人） |
| `crossStoreStats` | `boolean` | 是 | 有没有跨店总览与对比 |
| `trialUsed` | `boolean` | 是 | 试用是否已用过。**一主体一次，永不回退** |
| `trialTier` | `string,null` | 否 | 可试用的目标档位码；null = 现在不能试用（已用过 / 已经是付费档 / 平台没配试用）。 <p>端上按它决定要不要显示「免费试用」按钮 —— 不要自己用 `planCode === 'FREE' && !trialUsed` 推：那会漏掉「平台把试用天数配成 0」这种情况。 |
| `trialDays` | `number,null` | 否 | 试用天数，配合 `trialTier` 显示「免费试用 14 天」 |
| `suspendedStores` | `string`\[\] | 是 | 因降级被压成只读的门店名。 <p>**只含平台压的那几家**，商家自己停用的不在里面 —— 页面要写明是「哪几家」：只说「部分门店已停用」，他得自己一家家点开去找。 |
| `tiers` | [`PlanTier`](#plantier)\[\] | 是 | 三档对比，顺序即展示顺序（后端按 sort 排好） |
| `suspendedStoreDetails` | [`SuspendedStore`](#suspendedstore)\[\] | 否 | 同 `suspendedStores` 那几家，带门店号与未完成订单数。 `suspendedStores` 保持门店名数组不变（老端直接 join 显示它），新端读这个。 |
| `graceUntil` | `number,null` | 否 | 宽限期截止（epoch 毫秒）= 到期 + 7 天；`EXPIRED` 或没有到期日为 null。 **后端算好给**，端上不要再按「到期 + 7 天」自己推。 |


### platform-activity

#### GET `/biz/platform-activity`

平台活动（可报名 / 已报名 / 已结束）　🔒

**入参**：无

**出参**（`data`）

类型：[`PlatformActivity`](#platformactivity)\[\]


#### GET `/biz/platform-activity/{activityNo}`

平台活动详情（含我的报名）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `activityNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`PlatformActivity`](#platformactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `activityNo` | `string` | 是 | 活动单号 |
| `name` | `string` | 是 | 名称 |
| `triggerType` | `string` | 是 | 触发：NONE 立减 / AMOUNT 满额 / QTY 满件 |
| `triggerAmountMinor` | `number,null` | 否 | 满多少（分） |
| `triggerQty` | `number,null` | 否 | 满几件 |
| `benefitType` | `string` | 是 | 优惠：现只有 CUT（减钱） |
| `benefitAmountMinor` | `number,null` | 否 | 减多少（分） |
| `startAt` | `number,null` | 否 | 活动开始 |
| `endAt` | `number,null` | 否 | 活动结束 |
| `enrollDeadline` | `number,null` | 否 | 报名截止 |
| `platformShareBp` | `number` | 是 | 平台出资万分比：10000 全额 / 5000 一半 / 0 不出 |
| `budgetMinor` | `number,null` | 否 | 平台预算（分） |
| `reservedMinor` | `number` | 是 | 已通过的报名占掉的预算 |
| `perOrderPlatformMinor` | `number` | 是 | 每单平台最多补贴 |
| `perOrderMerchantMinor` | `number` | 是 | 每单商家最多承担 |
| `enrollRule` | [`PlatformEnrollRule`](#platformenrollrule) | 是 | 报名门槛 |
| `status` | `string` | 是 | DRAFT / RUNNING / ENDED |
| `submitted` | `number` | 是 | 待审报名数 |
| `approved` | `number` | 是 | 已通过报名数 |
| `rejected` | `number` | 是 | 已驳回报名数 |
| `mine` | [`PlatformEnrollment`](#platformenrollment) \| `null` | 否 | 商家端：我的报名；没报过为空 |


#### POST `/biz/platform-activity/{activityNo}/enrollment`

报名平台活动（审核前可改）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `activityNo` | path | `string` | 是 | — |

请求体：[`EnrollReq`](#enrollreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNos` | `string`\[\] | 是 | 报名的货：必须是自己的、在售的 |
| `quota` | `number` | 是 | 报多少份 |

**出参**（`data`）

类型：[`PlatformEnrollment`](#platformenrollment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `enrollmentNo` | `string` | 是 | 报名单号 |
| `activityNo` | `string` | 是 | 平台活动 |
| `entityNo` | `string` | 是 | 报名的商家 |
| `merchantName` | `string` | 是 | 商家名 |
| `goodsNos` | `string`\[\] | 是 | 报名的货 |
| `quota` | `number` | 是 | 报的份数 |
| `quotaUsed` | `number` | 是 | 已用份数 |
| `platformMaxMinor` | `number` | 是 | 最多平台补贴（最小货币单位）= 份数 × 每单平台补贴 |
| `merchantMaxMinor` | `number` | 是 | 最多商家承担 = 份数 × 每单商家承担 |
| `rating` | `number` | 是 | 商家评分（审核时看） |
| `status` | [`EnrollmentStatus`](#enrollmentstatus) | 是 | 状态 |
| `rejectReason` | `string,null` | 否 | 驳回理由 |
| `reviewedAt` | `number,null` | 否 | 审核时间 |
| `createdAt` | `number` | 是 | 提交时间 |


#### POST `/biz/platform-activity/{activityNo}/withdraw`

撤回待审的报名　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `activityNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`PlatformEnrollment`](#platformenrollment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `enrollmentNo` | `string` | 是 | 报名单号 |
| `activityNo` | `string` | 是 | 平台活动 |
| `entityNo` | `string` | 是 | 报名的商家 |
| `merchantName` | `string` | 是 | 商家名 |
| `goodsNos` | `string`\[\] | 是 | 报名的货 |
| `quota` | `number` | 是 | 报的份数 |
| `quotaUsed` | `number` | 是 | 已用份数 |
| `platformMaxMinor` | `number` | 是 | 最多平台补贴（最小货币单位）= 份数 × 每单平台补贴 |
| `merchantMaxMinor` | `number` | 是 | 最多商家承担 = 份数 × 每单商家承担 |
| `rating` | `number` | 是 | 商家评分（审核时看） |
| `status` | [`EnrollmentStatus`](#enrollmentstatus) | 是 | 状态 |
| `rejectReason` | `string,null` | 否 | 驳回理由 |
| `reviewedAt` | `number,null` | 否 | 审核时间 |
| `createdAt` | `number` | 是 | 提交时间 |


### points

#### GET `/biz/points/store-account`

当前门店积分账本　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`StorePointAccount`](#storepointaccount)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `snapshot` | `object`（见下） | 是 | 服务端冻结的账务或准备快照 |
| `exists` | `boolean` | 是 | 账户是否已经创建，未创建不代表查询失败 |
| `version` | `number` | 是 | 当前版本号，变更按版本校验 |

`snapshot` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `holderType` | `string` | 是 | 账本持有人类型 |
| `holderNo` | `string` | 是 | 账本持有人编号，与持有人类型联合定位 |
| `buckets` | [`Record_string_number`](#record_string_number) | 是 | 按账本分桶保存的积分余额 |
| `frozen` | `boolean` | 是 | 是否冻结该账户新增使用 |
| `expireAt` | `number,null` | 是 | 服务端计算的过期时间，Unix 毫秒；无则为空 |
| `expiryRevision` | `number` | 是 | 账户失效计划修订号 |
| `lastActiveAt` | `number` | 是 | 最近有效账务活动时间，Unix 毫秒 |


#### GET `/biz/points/store-agreement`

当前门店有效积分签约　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`StorePointAgreement`](#storepointagreement)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `agreementNo` | `string` | 是 | 门店接受协议编号 |
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `merchantNo` | `string` | 是 | 门店归属主体编号，不作为积分隔离维度 |
| `storeNo` | `string` | 是 | 积分业务隔离的门店编号 |
| `signedBy` | `string` | 是 | 签署该门店协议的主体属主 |
| `termsVersion` | `string` | 是 | 接受的条款版本 |
| `termsHash` | `string` | 是 | 接受条款的内容摘要 |
| `termsText` | `string` | 是 | 接受时冻结的条款正文 |
| `settleMode` | [`StorePointAgreementSettleMode`](#storepointagreementsettlemode) | 是 | 门店按单或按期结算方式 |
| `path` | [`FundsMode`](#fundsmode) | 是 | 冻结的直连或归集资金路径 |
| `channel` | `string` | 是 | 冻结的支付通道编码 |
| `accountVersion` | `string` | 是 | 冻结的收款账户版本 |
| `state` | `string` | 是 | 服务端处理状态 |


#### POST `/biz/points/store-agreement/sign`

主体属主签署当前门店积分协议　🔒

**入参**

请求体：[`StorePointSignRequest`](#storepointsignrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `termsVersion` | `string` | 是 | 接受的条款版本 |
| `termsHash` | `string` | 是 | 接受条款的内容摘要 |
| `settleMode` | [`StorePointAgreementSettleMode`](#storepointagreementsettlemode) | 是 | 门店按单或按期结算方式 |
| `channel` | `string` | 是 | 冻结的支付通道编码 |

**出参**（`data`）

类型：[`StorePointAgreement`](#storepointagreement)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `agreementNo` | `string` | 是 | 门店接受协议编号 |
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `merchantNo` | `string` | 是 | 门店归属主体编号，不作为积分隔离维度 |
| `storeNo` | `string` | 是 | 积分业务隔离的门店编号 |
| `signedBy` | `string` | 是 | 签署该门店协议的主体属主 |
| `termsVersion` | `string` | 是 | 接受的条款版本 |
| `termsHash` | `string` | 是 | 接受条款的内容摘要 |
| `termsText` | `string` | 是 | 接受时冻结的条款正文 |
| `settleMode` | [`StorePointAgreementSettleMode`](#storepointagreementsettlemode) | 是 | 门店按单或按期结算方式 |
| `path` | [`FundsMode`](#fundsmode) | 是 | 冻结的直连或归集资金路径 |
| `channel` | `string` | 是 | 冻结的支付通道编码 |
| `accountVersion` | `string` | 是 | 冻结的收款账户版本 |
| `state` | `string` | 是 | 服务端处理状态 |


#### POST `/biz/points/store-agreement/terminate`

主体属主终止当前门店积分协议　🔒

**入参**

请求体：[`StorePointsTypeQuery`](#storepointstypequery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |

**出参**（`data`）

类型：`any`


#### GET `/biz/points/store-entries`

当前门店积分流水　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |
| `after` | query | `number` | 否 | — |
| `limit` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`StorePointEntryPage`](#storepointentrypage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | `object`（见下）\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标 |
| `hasMore` | `boolean` | 是 | 是否还有后续记录 |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | 持久记录主键 |
| `entryNo` | `string` | 是 | 不可变积分分录编号 |
| `voucherNo` | `string` | 是 | 原记账凭证编号 |
| `voucherDocumentNo` | `string,null` | 否 | — |
| `direction` | `string,null` | 否 | — |
| `businessRef` | `string,null` | 否 | — |
| `orderNo` | `string,null` | 否 | — |
| `holderType` | `string` | 是 | 账本持有人类型 |
| `holderNo` | `string` | 是 | 账本持有人编号，与持有人类型联合定位 |
| `bucket` | `string` | 是 | 积分账本或资金池分桶 |
| `deltaPoints` | `number` | 是 | 该分录积分变化，负值表示扣减 |
| `afterPoints` | `number` | 是 | 该分录完成后的积分余额 |
| `at` | `number` | 是 | 服务端事件时间，Unix 毫秒 |


#### GET `/biz/points/store-statement`

当前门店指定积分账单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |
| `statementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`StorePointStatement`](#storepointstatement)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | 账单游标ID |
| `statementNo` | `string` | 是 | 门店积分账单号 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `storeNo` | `string` | 是 | 账单所属门店号 |
| `fromMillis` | `number` | 是 | 账期起始时间，毫秒时间戳 |
| `toMillis` | `number` | 是 | 账期结束时间，毫秒时间戳 |
| `state` | `string` | 是 | 账单当前状态 |
| `revision` | `number` | 是 | 账单修订号，提交确认或异议时必须匹配 |
| `points` | `number` | 是 | 本修订积分合计 |
| `disputeReason` | `string,null` | 是 | 当前异议原因，无异议时为空 |
| `revisions` | `object`（见下）\[\] | 是 | 历史修订摘要，number为修订号，points为积分数，reason为修订原因 |

`revisions[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `number` | `number` | 是 | — |
| `points` | `number` | 是 | — |
| `reason` | `string,null` | 是 | — |


#### POST `/biz/points/store-statement-confirm`

确认当前门店指定修订积分账单　🔒

**入参**

请求体：[`StorePointStatementChange`](#storepointstatementchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `statementNo` | `string` | 是 | 门店积分账单号 |
| `revision` | `number` | 是 | 账单修订号，提交确认或异议时必须匹配 |
| `reason` | `string` | 是 | 确认或异议的操作原因 |

**出参**（`data`）

类型：[`StorePointStatementReceipt`](#storepointstatementreceipt)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `operation` | `string` | 是 | 已受理的操作类型 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `reference` | `string` | 是 | 操作关联的账单号 |
| `at` | `number` | 是 | 操作受理时间，毫秒时间戳 |


#### POST `/biz/points/store-statement-dispute`

对当前门店积分账单提出异议　🔒

**入参**

请求体：[`StorePointStatementChange`](#storepointstatementchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `statementNo` | `string` | 是 | 门店积分账单号 |
| `revision` | `number` | 是 | 账单修订号，提交确认或异议时必须匹配 |
| `reason` | `string` | 是 | 确认或异议的操作原因 |

**出参**（`data`）

类型：[`StorePointStatementReceipt`](#storepointstatementreceipt)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `operation` | `string` | 是 | 已受理的操作类型 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `reference` | `string` | 是 | 操作关联的账单号 |
| `at` | `number` | 是 | 操作受理时间，毫秒时间戳 |


#### GET `/biz/points/store-statement-lines`

当前门店指定修订积分账单明细　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |
| `statementNo` | query | `string` | 是 | — |
| `revision` | query | `number` | 是 | — |
| `after` | query | `number` | 否 | — |
| `limit` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`StorePointStatementLinePage`](#storepointstatementlinepage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | `object`（见下）\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标，无更多记录时保留末尾游标 |
| `hasMore` | `boolean` | 是 | 是否还有下一页 |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | — |
| `subOrderNo` | `string` | 是 | — |
| `points` | `number` | 是 | — |


#### GET `/biz/points/store-statements`

当前门店积分账单　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |
| `after` | query | `number` | 否 | — |
| `limit` | query | `number` | 否 | — |

**出参**（`data`）

类型：[`StorePointStatementPage`](#storepointstatementpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | [`StorePointStatement`](#storepointstatement)\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标，无更多记录时保留末尾游标 |
| `hasMore` | `boolean` | 是 | 是否还有下一页 |


#### GET `/biz/points/store-terms`

当前积分签约条款　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `typeCode` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`StorePointTerms`](#storepointterms)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `version` | `string` | 是 | 当前版本号，变更按版本校验 |
| `hash` | `string` | 是 | 发布条款的内容摘要 |
| `text` | `string` | 是 | 发布条款正文 |


#### GET `/biz/points/store-types`

当前门店可见的积分类型　🔒

**入参**：无

**出参**（`data`）

类型：[`StorePointType`](#storepointtype)\[\]


### push-token

#### POST `/biz/push-token`

绑定 App 推送设备（登录后）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### POST `/biz/push-token/unregister`

解绑推送设备（登出前，共用设备换班必须解）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


### qualifications

#### GET `/biz/qualifications`

我的资质与已获授权的类目　🔒

**入参**：无

**出参**（`data`）

类型：[`MyQualifications`](#myqualifications)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`Qualification`](#qualification)\[\] | 是 | 我已经有的资质 |
| `grantedCodes` | `string`\[\] | 是 | 已获授权的类目码。端上据此把「已解锁 / 待授权」标出来 |
| `catalog` | [`AuthCodeInfo`](#authcodeinfo)\[\] | 是 | 平台的门槛码字典：哪些码要哪一类证 |


#### POST `/biz/qualifications/recognize`

识别证照（预填编号与有效期，认不出就让他手填）　🔒

**入参**：无

**出参**（`data`）

类型：[`CertRecognition`](#certrecognition)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `recognized` | `boolean` | 是 | false = 模型没开或没认出来。**端上据此让他手填，不要弹错误** —— 识别是锦上添花，没识别出来只是少省一次手打。 少了这一位、只看字段是不是 null 的话，端上分不清 「模型说这张证上没有」与「压根没认」。 |
| `docType` | `string,null` | 是 | `BUSINESS_LICENSE` 营业执照 / `ID_CARD` 身份证 / `UNKNOWN` 认不出是什么证 |
| `side` | `string,null` | 是 | 身份证专用：`FRONT` 人像面 / `BACK` 国徽面。其余证件为 null |
| `name` | `string,null` | 是 | 执照上的名称，或身份证上的姓名。**不是「证件名称」那一栏** |
| `code` | `string,null` | 是 | 统一社会信用代码（执照）或身份证号。 **回给上传者本人是必要的**（他正要核对这一栏）， 但不要写进日志、不要转给第三方。 |
| `legalForm` | `string,null` | 是 | 执照类型：个体工商户 / 有限责任公司 …… |
| `person` | `string,null` | 是 | 法定代表人 / 经营者 |
| `address` | `string,null` | 是 | 住所、经营场所或住址 |
| `issuedAt` | `string,null` | 是 | 成立日期。`YYYY-MM-DD` |
| `validTo` | `string,null` | 是 | 有效期止。`YYYY-MM-DD`，或字面量 `长期` |
| `confidence` | `number` | 是 | 模型自评 0–1。**只用来决定「预填还是仅提示」**，不作为放行依据 |


#### POST `/biz/qualifications/save`

传一张资质证件　🔒

**入参**：无

**出参**（`data`）

类型：[`Qualification`](#qualification)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qualNo` | `string` | 是 | 资质记录号 |
| `entityNo` | `string` | 否 | 归属主体。端上其实用不到（只会看自己的），但后端在发 —— 声明出来免得契约守卫把它算成缺口 |
| `qualType` | [`QualificationType`](#qualificationtype) | 是 | 证件类型。**BUSINESS_LICENSE 是入驻校验的判据** |
| `qualName` | `string` | 是 | 证件名，如「食品经营许可证」。上架校验拿它与类目门槛的文案比对 |
| `qualNumber` | `string,null` | 否 | 证件编号，证上印的那一串 |
| `imageUrl` | `string,null` | 否 | 证件照地址 |
| `expireAt` | `number,null` | 否 | 有效期截止（毫秒）。**空 = 长期有效**，与「已过期」是两回事 |
| `status` | `string` | 是 | VALID / EXPIRED / REVOKED |


### regions

#### GET `/biz/regions`

行政区划下一级（框覆盖范围用）　🔒

**入参**：无

**出参**（`data`）

类型：[`Region`](#region)\[\]


#### POST `/biz/regions/parse`

经营范围文字录入：一句话识别成范围项（只读）　🔒

**入参**：无

**出参**（`data`）

类型：[`ScopeParseResult`](#scopeparseresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `unlimited` | `boolean` | 是 | 说了「全国 / 不限」：端上清掉已框的纳入项（保留排除） |
| `items` | [`ScopeParsedArea`](#scopeparsedarea)\[\] | 是 | 认准的范围项，按出现顺序 |
| `ambiguous` | `object`（见下）\[\] | 是 | 同名多处，等店主点选 |
| `unmatched` | `string`\[\] | 是 | 认不出的短语，原样 |
| `source` | `string` | 否 | llm = 大模型拆句；rule = 模型不可用时的规则兜底 |

`ambiguous[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phrase` | `string` | 是 | 原话里的那一段 |
| `mode` | [`AreaMode`](#areamode) | 是 | 这一段的方向 |
| `candidates` | [`ScopeParseCandidate`](#scopeparsecandidate)\[\] | 是 | 候选（按离门店远近排） |


#### GET `/biz/regions/path`

区划从省到自身的路径　🔒

**入参**：无

**出参**（`data`）

类型：[`Region`](#region)\[\]


#### GET `/biz/regions/search`

跨级搜区划与聚落（选择器搜索）　🔒

**入参**：无

**出参**（`data`）

类型：[`RegionSearchResult`](#regionsearchresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regions` | `object`（见下）\[\] | 是 | 命中的行政区划，带从省到父级的路径 |
| `communities` | `object`（见下）\[\] | 是 | 命中的社区 |
| `villages` | `object`（见下）\[\] | 否 | 还没开通的**官方村**（第五级名录）。已开通的那些走 `communities`（能直接勾）， 这里只出没开通的 —— 同一个地方不该在两组里各出现一次。 官方村提报即开通，所以端上点一条就能直接用。 |
| `places` | [`GeoTip`](#geotip)\[\] | 否 | 地图上的地点（v5）。**只在库里没有村/小区命中时才有值** —— 服务端先查库， 库里没有才现问高德；App 不用再自己调原生 SDK 兜底了。 |

`regions[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | — |
| `level` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `path` | `string` | 是 | — |

`communities[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `regionCode` | `string,null` | 否 | — |
| `path` | `string` | 是 | — |
| `kind` | `string,null` | 否 | ESTATE 小区 / VILLAGE 村。判「这一条底下还有没有下一级」用它，名字这时已经是口语名了 |
| `parentNo` | `string,null` | 否 | 所属聚落（楼栋 → 小区/园区）。为空 = 顶层聚落。 少了它，搜出来的楼栋在整个小区已被勾中时仍显示成「没选上」，商家会再勾一遍。 |
| `originCode` | `string,null` | 否 | 下钻要用它，不是 regionCode（那是它挂的街道/镇）。没有它就是地图开通的小区，没有下一级 |
| `originName` | `string,null` | 否 | 原始官方名（如「景滑村委会」），仅供展示/追溯 —— 判城乡用下面的 rural |
| `rural` | `boolean` | 否 | 是不是村委会（服务端存的）。判「这一条给不给 ›」用它，不要解析 originName |
| `latE6` | `number,null` | 否 | — |
| `lngE6` | `number,null` | 否 | — |

`villages[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `streetCode` | `string` | 是 | 它挂的街道码（9 位）。提报要挂到这下面 |
| `path` | `string` | 是 | — |
| `latE6` | `number,null` | 否 | — |
| `lngE6` | `number,null` | 否 | — |
| `rural` | `boolean` | 否 | 是不是村委会（服务端存的）。判「这一条给不给 ›」用它 |


#### GET `/biz/regions/villages`

街道/镇下的官方村名词典（提报村用）　🔒

**入参**：无

**出参**（`data`）

类型：[`Region`](#region)\[\]


### report

#### GET `/biz/report/daily`

近几日报表　🔒

**入参**：无

**出参**（`data`）

类型：[`DailyReport`](#dailyreport)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | 回看天数（含今天）。只会是 7 / 14 / 30 —— 服务端把别的值落到最近一档 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种，金额跟着它走，不假设人民币 |
| `totalOrders` | `number` | 是 | 本期合计单量 |
| `totalGmvMinor` | `number` | 是 | 本期合计成交额（分） |
| `prevOrders` | `number` | 是 | 上一个等长区间的合计单量，用来算环比 |
| `prevGmvMinor` | `number` | 是 | 上一个等长区间的合计成交额（分） |
| `statsThrough` | `string,null` | 是 | 日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 |
| `rows` | [`DailyReportRow`](#dailyreportrow)\[\] | 是 | 逐日，**从今天往前排** |


#### GET `/biz/report/goods`

商品销售榜　🔒

**入参**：无

**出参**（`data`）

类型：[`GoodsRank`](#goodsrank)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | 回看天数（7 / 14 / 30） |
| `orderBy` | `string` | 是 | 排序口径：`qty` 件数 / `amount` 销售额 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种 |
| `statsThrough` | `string,null` | 是 | 商品日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 |
| `rows` | [`GoodsRankRow`](#goodsrankrow)\[\] | 是 | 已按 `orderBy` 倒序 |


#### GET `/biz/report/monthly`

按月营收　🔒

**入参**：无

**出参**（`data`）

类型：[`MonthlyReport`](#monthlyreport)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `months` | `number` | 是 | 回看几个月（含本月） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种 |
| `statsThrough` | `string,null` | 是 | 日结算到哪一天（`yyyy-MM-dd`）。**本月那一行多半不全** —— 日结只算到 T-1 |
| `totalOrders` | `number` | 是 | 区间合计单量 |
| `totalNetMinor` | `number` | 是 | 区间合计应结（分） |
| `rows` | [`MonthlyReportRow`](#monthlyreportrow)\[\] | 是 | 逐月，**新的月在前** |


### review

#### GET `/biz/review`

评价列表　🔒

**入参**：无

**出参**（`data`）

类型：[`Review`](#review)\[\]


#### POST `/biz/review/{reviewNo}/appeal`

申诉差评　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `reviewNo` | path | `string` | 是 | 评价单号 |

请求体：[`AppealReviewReq`](#appealreviewreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | 申诉理由。这是**唯一**能把差评送进平台裁决台的入口 |
| `images` | `string`\[\] | 否 | 举证图：聊天记录、物流截图 |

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


#### POST `/biz/review/{reviewNo}/reply`

回复评价　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `reviewNo` | path | `string` | 是 | 评价单号 |

请求体：[`ReplyReviewReq`](#replyreviewreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reply` | `string` | 是 | 回复内容。公开展示在评价下方，一条评价只能回一次 |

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


### role

#### POST `/biz/role`

改角色　🔒

**入参**

请求体：[`RoleUpdateReq`](#roleupdatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码 |
| `name` | `string` | 是 | 角色名 |
| `perms` | `string`\[\] | 是 | 权限点 |

**出参**（`data`）

类型：[`MerchantRole`](#merchantrole)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码。预置是 `OWNER`/`MANAGER`… ，自定义是生成的业务键 —— **别拿它给店主看** |
| `name` | `string` | 是 | 显示名。预置角色也有 —— 别拿 `MANAGER` 直接给店主看 |
| `builtin` | `boolean` | 是 | 平台预置：**只读**，要改先「复制为自定义角色」 |
| `assignable` | `boolean` | 否 | 当前门店是否允许新分配。关闭后已授权员工仍可使用。 |
| `perms` | `string`\[\] | 是 | 这个角色带的权限码。老板那行是 `["*"]`（全部），别按长度当权限数 |
| `permLabels` | `string`\[\] | 是 | 与 `perms` 一一对应的中文短说明 |
| `usedBy` | `number` | 是 | 几个人在用。删除按钮据此禁用，并且要显示出来 |


#### POST `/biz/role/delete`

删除自定义角色　🔒

**入参**

请求体：[`RoleRefReq`](#rolerefreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码 |

**出参**（`data`）

类型：`any`


### role-perms

#### GET `/biz/role-perms`

可勾的权限点　🔒

**入参**：无

**出参**（`data`）

类型：[`PermOption`](#permoption)\[\]


### roles

#### GET `/biz/roles`

角色列表（预置 + 自定义）　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantRole`](#merchantrole)\[\]


#### POST `/biz/roles`

建自定义角色　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantRole`](#merchantrole)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码。预置是 `OWNER`/`MANAGER`… ，自定义是生成的业务键 —— **别拿它给店主看** |
| `name` | `string` | 是 | 显示名。预置角色也有 —— 别拿 `MANAGER` 直接给店主看 |
| `builtin` | `boolean` | 是 | 平台预置：**只读**，要改先「复制为自定义角色」 |
| `assignable` | `boolean` | 否 | 当前门店是否允许新分配。关闭后已授权员工仍可使用。 |
| `perms` | `string`\[\] | 是 | 这个角色带的权限码。老板那行是 `["*"]`（全部），别按长度当权限数 |
| `permLabels` | `string`\[\] | 是 | 与 `perms` 一一对应的中文短说明 |
| `usedBy` | `number` | 是 | 几个人在用。删除按钮据此禁用，并且要显示出来 |


### settle

#### GET `/biz/settle/batch`

我的账期批次　🔒

**入参**：无

**出参**（`data`）

类型：[`MySettleBatch`](#mysettlebatch)\[\]


#### GET `/biz/settle/bills`

结算单列表　🔒

**入参**：无

**出参**（`data`）

类型：[`SettleBill`](#settlebill)\[\]


#### GET `/biz/settle/daily-flow`

每日流水　🔒

**入参**：无

**出参**（`data`）

类型：[`DailyFlowPage`](#dailyflowpage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | [`DailyFlow`](#dailyflow)\[\] | 是 | 按天倒序（最近的在前）。**没有流水的那天不占一行** —— 补零会让一屏里大半是空行 |
| `undatedMinor` | `number` | 是 | 没有成交日的存量单合计（早期数据 `accrued_at` 为空）。 **它们一天都归不进去，而悄悄丢掉等于让钱凭空消失** —— 页面要把这一行说出来， 否则商家把每日流水加起来会发现对不上总览。 |
| `undatedCount` | `number` | 是 | 这样的单有几张 |


#### GET `/biz/settle/income`

收入按状态汇总　🔒

**入参**：无

**出参**（`data`）

类型：[`IncomeSummary`](#incomesummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receivedMinor` | `number` | 是 | 已到账：通道回执确认过的 |
| `inFlightMinor` | `number` | 是 | 已发起、等通道确认。**此前它混在「已到账」里**，而底下是桩 |
| `pendingMinor` | `number` | 是 | 待结算 |
| `offlineMinor` | `number` | 是 | 当面收款：**他早就拿到了**，无需结算 |
| `inFlightCount` | `number` | 是 | 在途的结算单数。金额之外还要给条数 —— 一笔大的和十笔小的，商家的处理方式不同 |
| `oldestInFlightAt` | `number,null` | 否 | 最早一笔在途的发起时刻。**「卡了多久」是商家真正想问的** |


#### GET `/biz/settle/invoice-pending`

待开票摘要　🔒

**入参**：无

**出参**（`data`）

类型：[`PendingInvoice`](#pendinginvoice)


#### GET `/biz/settle/invoice-title`

平台开票信息　🔒

**入参**：无

**出参**（`data`）

类型：[`PlatformInvoiceTitle`](#platforminvoicetitle)


#### GET `/biz/settle/invoices`

我提交的票　🔒

**入参**：无

**出参**（`data`）

类型：[`PurchaseInvoice`](#purchaseinvoice)\[\]


#### POST `/biz/settle/invoices`

提交进项票　🔒

**入参**：无

**出参**（`data`）

类型：[`PurchaseInvoice`](#purchaseinvoice)


#### GET `/biz/settle/rate-card`

费率卡　🔒

**入参**：无

**出参**（`data`）

类型：[`RateCard`](#ratecard)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantOwnedRate` | `number` | 是 | 自带客流费率（万分比）。商家自己带来的客人，平台抽成低 |
| `platformRate` | `number` | 是 | 平台客流费率（万分比）。平台分发带来的订单 |
| `note` | `string` | 是 | 费率说明文案。**须写明「以下单时快照为准，调整不影响历史订单」** |


#### GET `/biz/settle/statement`

对账单　🔒

**入参**：无

**出参**（`data`）

类型：[`Statement`](#statement)


### sku-identity

#### POST `/biz/sku-identity/barcode`

把条码绑到一件 SKU 上（幂等；本店内唯一）　🔒

**入参**：无

**出参**（`data`）

类型：`any`


#### GET `/biz/sku-identity/export`

导出本店全部规格行的条码/货号/单位　🔒

**入参**：无

**出参**（`data`）

类型：[`{ csv: string }`](#csvstring)


#### POST `/biz/sku-identity/import`

商品编码批量导入　🔒

**入参**：无

**出参**（`data`）

类型：[`SkuIdentityReport`](#skuidentityreport)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `total` | `number` | 是 | 数据行数，不含表头 |
| `willSet` | `number` | 是 | 会真正写下去的行数 |
| `noChange` | `number` | 是 | 匹配上了但三列都没变的行数 |
| `problems` | `object`（见下）\[\] | 是 | 有问题的行：认不出货号、值不合法。**要能逐行看** —— 只给个数商家不知道改哪一行 |
| `samples` | `object`（见下）\[\] | 是 | 前几行的前后对照，让他确认「改的是不是我想的那些」 |

`problems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `line` | `number` | 是 | — |
| `reason` | `string` | 是 | — |

`samples[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `goods` | `string` | 是 | — |
| `spec` | `string` | 是 | — |
| `barcodeFrom` | `string,null` | 否 | — |
| `barcodeTo` | `string,null` | 否 | — |
| `codeFrom` | `string,null` | 否 | — |
| `codeTo` | `string,null` | 否 | — |
| `unitFrom` | `string,null` | 否 | — |
| `unitTo` | `string,null` | 否 | — |


#### POST `/biz/sku-identity/import/plan`

商品编码导入试算（不写库）　🔒

**入参**：无

**出参**（`data`）

类型：[`SkuIdentityReport`](#skuidentityreport)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `total` | `number` | 是 | 数据行数，不含表头 |
| `willSet` | `number` | 是 | 会真正写下去的行数 |
| `noChange` | `number` | 是 | 匹配上了但三列都没变的行数 |
| `problems` | `object`（见下）\[\] | 是 | 有问题的行：认不出货号、值不合法。**要能逐行看** —— 只给个数商家不知道改哪一行 |
| `samples` | `object`（见下）\[\] | 是 | 前几行的前后对照，让他确认「改的是不是我想的那些」 |

`problems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `line` | `number` | 是 | — |
| `reason` | `string` | 是 | — |

`samples[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `goods` | `string` | 是 | — |
| `spec` | `string` | 是 | — |
| `barcodeFrom` | `string,null` | 否 | — |
| `barcodeTo` | `string,null` | 否 | — |
| `codeFrom` | `string,null` | 否 | — |
| `codeTo` | `string,null` | 否 | — |
| `unitFrom` | `string,null` | 否 | — |
| `unitTo` | `string,null` | 否 | — |


### space

#### GET `/biz/space/entities`

管理主体列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`ManagementResourcePage`](#managementresourcepage)

_无字段_


#### DELETE `/biz/space/grant`

撤销资源授权　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `grantNo` | query | `string` | 是 | — |
| `expectedRevision` | query | `number` | 是 | — |
| `reason` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`ManagementGrant`](#managementgrant)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorLabel` | `string` | 否 | Display label of the operator or grant recipient. |
| `resourceName` | `string` | 否 | Display name of the business resource covered by the grant. |
| `grantNo` | `string` | 是 | Resource-capability grant identifier. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `resourceType` | `string` | 是 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 是 | Business identifier of the resource covered by the capability grant. |
| `permissionCode` | `string` | 是 | Capability code granted for the specified business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `delegatable` | `boolean,number` | 是 | Whether the recipient may delegate this granted capability. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### POST `/biz/space/grants`

授予资源能力　🔒

**入参**

请求体：[`ManagementGrantReq`](#managementgrantreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `resourceType` | `string` | 是 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 是 | Business identifier of the resource covered by the capability grant. |
| `permissionCode` | `string` | 是 | Capability code granted for the specified business resource. |
| `delegatable` | `boolean` | 否 | Whether the recipient may delegate this granted capability. |
| `validFrom` | `string` | 否 | Start of the grant's validity window; omitted to use the server default. |
| `validTo` | `string` | 否 | End of the grant's validity window; omitted for an unrestricted end. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |
| `reactivate` | `boolean` | 否 | Whether an existing revoked grant should be reactivated instead of duplicated. |
| `managementNo` | `string` | 否 | Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. |

**出参**（`data`）

类型：[`ManagementGrant`](#managementgrant)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorLabel` | `string` | 否 | Display label of the operator or grant recipient. |
| `resourceName` | `string` | 否 | Display name of the business resource covered by the grant. |
| `grantNo` | `string` | 是 | Resource-capability grant identifier. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `resourceType` | `string` | 是 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 是 | Business identifier of the resource covered by the capability grant. |
| `permissionCode` | `string` | 是 | Capability code granted for the specified business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `delegatable` | `boolean,number` | 是 | Whether the recipient may delegate this granted capability. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### GET `/biz/space/recipients`

管理空间可授权人员　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `resourceType` | query | `string` | 否 | — |
| `view` | query | `EFFECTIVE` \| `GRANTS` | 否 | — |
| `actorNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`ManagementRecipientPage`](#managementrecipientpage)

_无字段_


#### GET `/biz/space/resources`

资源与授权列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `resourceType` | query | `string` | 否 | — |
| `view` | query | `EFFECTIVE` \| `GRANTS` | 否 | — |
| `actorNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`ManagementGrantPage`](#managementgrantpage)

_无字段_


#### GET `/biz/space/stores`

管理门店列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `managementNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |
| `brandNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`ManagementResourcePage`](#managementresourcepage)

_无字段_


### spec-dims

#### GET `/biz/spec-dims`

加规格组时能挑的维度（本类目已配 + 平台通用 + 自建）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)\[\]


#### POST `/biz/spec-dims`

自建规格维度（只本店可用）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `templateNo` | `string` | 是 | 模板单号 |
| `scope` | [`SpecTemplateScope`](#spectemplatescope) | 是 | 模板归属：平台统一维护 or 商家自存。商家只能改自己的 |
| `categoryType` | [`CategoryType`](#categorytype) | 否 | 平台模板按品类推荐；商家模板不限品类 |
| `categoryNo` | `string` | 否 | 类目级模板的归属类目；**空 = 品类兜底**。 <p>端上靠它区分两层：类目级排在前面并标出来。不下发的话两批混在一起， 商家分不出哪个是「专门给这一类的」。 |
| `name` | `string` | 是 | 规格维度名，如「重量」「香型」 |
| `valueType` | [`SpecValueType`](#specvaluetype) | 否 | 取值类型 ENUM / QUANT / TEXT；**缺省视同 ENUM**。 <p>端上靠它分流录入：TEXT（配料、厂名厂址这类每件唯一的字段）渲染文本输入， 填的字直接成为参数 label、不入平台值池；ENUM/QUANT 照旧走选值 chip。 |
| `options` | [`SpecOption`](#specoption)\[\] | 是 | 该维度的可选项 |
| `merchantNo` | `string` | 否 | scope=MERCHANT 时归属的商家 |
| `primary` | `boolean` | 否 | **主维度**：选完类目该自动建出来的就是这一组（每个类目至多一个，守卫测住）。 <p>不下发的话端上只能靠「数组第一个」猜 —— 后端确实那么排，但那是巧合而非契约： 排序一改端上跟着错，症状是「自动建出来的是包装不是重量」，没有一处会报错。 <p>商家自存模板与品类兜底模板恒为 false：主维度是**类目绑定**上的判据， 那两条路不经过绑定表。 |


#### GET `/biz/spec-dims/{dimNo}/values`

某个规格下平台有的全部档位（加档位的候选）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecOption`](#specoption)\[\]


### spec-override

#### POST `/biz/spec-override/{categoryNo}`

本店用哪几个规格、什么顺序、叫什么　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)\[\]


### spec-props

#### GET `/biz/spec-props`

这一类的商品参数（产地/保质期/材质，不分 SKU）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)\[\]


### spec-templates

#### GET `/biz/spec-templates`

规格模板　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `categoryType` | query | `string` | 否 | 品类形态 |
| `categoryNo` | query | `string` | 否 | 类目单号 |

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)\[\]


#### POST `/biz/spec-templates`

存为常用规格　🔒

**入参**

请求体：[`SaveSpecTemplateReq`](#savespectemplatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 规格维度名，如「重量」 |
| `options` | `string`\[\] | 是 | 可选值列表。存成商家自己的模板（scope=MERCHANT），不影响平台模板 |

**出参**（`data`）

类型：[`SpecTemplate`](#spectemplate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `templateNo` | `string` | 是 | 模板单号 |
| `scope` | [`SpecTemplateScope`](#spectemplatescope) | 是 | 模板归属：平台统一维护 or 商家自存。商家只能改自己的 |
| `categoryType` | [`CategoryType`](#categorytype) | 否 | 平台模板按品类推荐；商家模板不限品类 |
| `categoryNo` | `string` | 否 | 类目级模板的归属类目；**空 = 品类兜底**。 <p>端上靠它区分两层：类目级排在前面并标出来。不下发的话两批混在一起， 商家分不出哪个是「专门给这一类的」。 |
| `name` | `string` | 是 | 规格维度名，如「重量」「香型」 |
| `valueType` | [`SpecValueType`](#specvaluetype) | 否 | 取值类型 ENUM / QUANT / TEXT；**缺省视同 ENUM**。 <p>端上靠它分流录入：TEXT（配料、厂名厂址这类每件唯一的字段）渲染文本输入， 填的字直接成为参数 label、不入平台值池；ENUM/QUANT 照旧走选值 chip。 |
| `options` | [`SpecOption`](#specoption)\[\] | 是 | 该维度的可选项 |
| `merchantNo` | `string` | 否 | scope=MERCHANT 时归属的商家 |
| `primary` | `boolean` | 否 | **主维度**：选完类目该自动建出来的就是这一组（每个类目至多一个，守卫测住）。 <p>不下发的话端上只能靠「数组第一个」猜 —— 后端确实那么排，但那是巧合而非契约： 排序一改端上跟着错，症状是「自动建出来的是包装不是重量」，没有一处会报错。 <p>商家自存模板与品类兜底模板恒为 false：主维度是**类目绑定**上的判据， 那两条路不经过绑定表。 |


### spec-values

#### POST `/biz/spec-values`

在平台维度下加一个自有规格值　🔒

**入参**：无

**出参**（`data`）

类型：[`SpecValueAdded`](#specvalueadded)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `valueNo` | `string` | 是 | 平台值池里的编号。**有它才参与筛选与跨店比较** |
| `code` | `string` | 是 | 码值 |
| `label` | `string` | 是 | 显示名 |


### spu-std

#### GET `/biz/spu-std`

标准品搜索（建品用）　🔒

**入参**：无

**出参**（`data`）

类型：[`SpuStd`](#spustd)\[\]


### staff

#### GET `/biz/staff`

员工列表　🔒

**入参**：无

**出参**（`data`）

类型：[`MerchantStaff`](#merchantstaff)\[\]


#### POST `/biz/staff`

加员工　🔒

**入参**

请求体：[`AddStaffReq`](#addstaffreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `loginPhone` | `string` | 否 | 员工登录手机号，可用邮箱代替。 |
| `loginEmail` | `string` | 否 | 员工登录邮箱，由员工验证后绑定认证身份。 |
| `displayName` | `string` | 否 | 员工显示名。 |
| `employeeCode` | `string` | 否 | 公司内唯一的 4–8 位员工编号。 |
| `storeNo` | `string` | 否 | 有初始门店角色时同时提交门店和角色。 |
| `role` | [`StaffRole`](#staffrole) | 否 | 在所选门店授予的角色码。 |

**出参**（`data`）

类型：[`MerchantStaff`](#merchantstaff)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 商家账号号。**不叫 staffNo** —— 那个名字被平台运营占着，两者是不同的人 |
| `displayName` | `string` | 否 | 姓名（老板自己写的，如「小张」）。**认人靠它** —— 一列号码谁也分不清。为空时端上回落 `loginPhone`。 |
| `loginPhone` | `string,null` | 是 | 登录手机号。仅用邮箱的员工可为空。 |
| `loginEmail` | `string,null` | 否 | 管理员登记的登录邮箱。 |
| `employeeCode` | `string,null` | 否 | 主体内唯一的员工编号，保留前导零。 |
| `emailVerified` | `boolean` | 否 | 员工是否已绑定邮箱登录身份。 |
| `isOwner` | `boolean` | 是 | 老板。**不受门店授权限制**，他的店都归他管 |
| `status` | [`StaffStatus`](#staffstatus) | 是 | ACTIVE / DISABLED |
| `roles` | [`StoreRole`](#storerole)\[\] | 是 | 他在各门店的角色。老板为空 —— 不是"没授权"，是"不需要授权" |
| `accountKind` | `CONTACT` \| `STORE_ONLY` | 否 | 帐号类型（19 号方案 §15）：CONTACT 有手机或 Email / STORE_ONLY 门店型，只能门店代码登录（Pocket） |
| `pwdChangeRequired` | `boolean` | 否 | 拿着临时密码、还没改过（「待改密碼」） |
| `tempPassword` | `string` | 否 | 只在新建门店型员工那一次响应里有：临时密码原文（10 位），之后查不到 |
| `tempPasswordExpiresAt` | `string` | 否 | 临时密码过期时间（24 小时） |


#### GET `/biz/staff/logs`

员工与授权变更记录　🔒

**入参**：无

**出参**（`data`）

类型：[`StaffLog`](#stafflog)\[\]


#### POST `/biz/staff/status`

停用/启用员工　🔒

**入参**

请求体：[`SetStaffStatusReq`](#setstaffstatusreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `active` | `boolean` | 是 | true 启用 / false 停用 |
| `mchAccountNo` | `string` | 是 | 员工账号号 |

**出参**（`data`）

类型：[`MerchantStaff`](#merchantstaff)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 商家账号号。**不叫 staffNo** —— 那个名字被平台运营占着，两者是不同的人 |
| `displayName` | `string` | 否 | 姓名（老板自己写的，如「小张」）。**认人靠它** —— 一列号码谁也分不清。为空时端上回落 `loginPhone`。 |
| `loginPhone` | `string,null` | 是 | 登录手机号。仅用邮箱的员工可为空。 |
| `loginEmail` | `string,null` | 否 | 管理员登记的登录邮箱。 |
| `employeeCode` | `string,null` | 否 | 主体内唯一的员工编号，保留前导零。 |
| `emailVerified` | `boolean` | 否 | 员工是否已绑定邮箱登录身份。 |
| `isOwner` | `boolean` | 是 | 老板。**不受门店授权限制**，他的店都归他管 |
| `status` | [`StaffStatus`](#staffstatus) | 是 | ACTIVE / DISABLED |
| `roles` | [`StoreRole`](#storerole)\[\] | 是 | 他在各门店的角色。老板为空 —— 不是"没授权"，是"不需要授权" |
| `accountKind` | `CONTACT` \| `STORE_ONLY` | 否 | 帐号类型（19 号方案 §15）：CONTACT 有手机或 Email / STORE_ONLY 门店型，只能门店代码登录（Pocket） |
| `pwdChangeRequired` | `boolean` | 否 | 拿着临时密码、还没改过（「待改密碼」） |
| `tempPassword` | `string` | 否 | 只在新建门店型员工那一次响应里有：临时密码原文（10 位），之后查不到 |
| `tempPasswordExpiresAt` | `string` | 否 | 临时密码过期时间（24 小时） |


#### POST `/biz/staff/store`

授权到店　🔒

**入参**

请求体：[`GrantStoreReq`](#grantstorereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 员工账号号（09-API设计 §0.6：不进路径） |
| `storeNo` | `string` | 是 | 授权到哪家店。只能是本主体的门店 |
| `role` | [`StaffRole`](#staffrole) \| `string` | 是 | 要授予/撤销的那一个角色：预置角色码（MANAGER / CLERK / PICKER / COURIER / CS） **或本商户的自定义角色码**（`POST /biz/roles` 建的那些；V71 起按 `mch_role` 有无该行判）。 不能是 `OWNER`（老板不在门店角色表里）。 |
| `granted` | `boolean` | 否 | true 授予（默认）、false 撤销。撤到一个不剩 = 从这家店移除他 |

**出参**（`data`）

类型：[`MerchantStaff`](#merchantstaff)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 商家账号号。**不叫 staffNo** —— 那个名字被平台运营占着，两者是不同的人 |
| `displayName` | `string` | 否 | 姓名（老板自己写的，如「小张」）。**认人靠它** —— 一列号码谁也分不清。为空时端上回落 `loginPhone`。 |
| `loginPhone` | `string,null` | 是 | 登录手机号。仅用邮箱的员工可为空。 |
| `loginEmail` | `string,null` | 否 | 管理员登记的登录邮箱。 |
| `employeeCode` | `string,null` | 否 | 主体内唯一的员工编号，保留前导零。 |
| `emailVerified` | `boolean` | 否 | 员工是否已绑定邮箱登录身份。 |
| `isOwner` | `boolean` | 是 | 老板。**不受门店授权限制**，他的店都归他管 |
| `status` | [`StaffStatus`](#staffstatus) | 是 | ACTIVE / DISABLED |
| `roles` | [`StoreRole`](#storerole)\[\] | 是 | 他在各门店的角色。老板为空 —— 不是"没授权"，是"不需要授权" |
| `accountKind` | `CONTACT` \| `STORE_ONLY` | 否 | 帐号类型（19 号方案 §15）：CONTACT 有手机或 Email / STORE_ONLY 门店型，只能门店代码登录（Pocket） |
| `pwdChangeRequired` | `boolean` | 否 | 拿着临时密码、还没改过（「待改密碼」） |
| `tempPassword` | `string` | 否 | 只在新建门店型员工那一次响应里有：临时密码原文（10 位），之后查不到 |
| `tempPasswordExpiresAt` | `string` | 否 | 临时密码过期时间（24 小时） |


### store

#### GET `/biz/store`

店铺门面　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreProfile`](#storeprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `contactName` | `string,null` | 否 | 门店联系人；历史门店未设置时为空 |
| `contactPhone` | `string,null` | 否 | 门店联系电话；与登录账号手机号分开 |
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementUntil` | `number,null` | 否 | 公告失效时刻（epoch 毫秒）。**空 = 长期有效**。 过期由服务端读时判断，端上拿到的 `announcement` 已经是「此刻该显示的」—— 端上不要自己再判一次：两处判断迟早会不一致，而不一致的表现是 「商家看是空的、买家看到的是昨天的货」。 |
| `announcementRecent` | `string`\[\] | 否 | 最近用过的公告，最多 5 条，按最近使用排序。服务端维护，端上只读 |
| `noticePending` | `object`（见下） \| `null` | 否 | 正卡在人审里的那条公告（机审命中转的），没有就是 null。 **必须读它**：命中期间后端保留旧公告并返回旧资料 —— 端上不看这个字段的话， 会照旧提示「已发布」，而输入框还原成上一条，商家只会以为自己手滑， 反复再发一次，队列里堆出一串同样的单子。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址。**来自地图选点**（省市区 + 小区/路名），店主可改但一般不用改。 与  {@link  addressDetail }  分开：重新选点只覆盖这一条。 |
| `addressDetail` | `string` | 否 | 门牌号 / 楼栋（「3 栋 2 单元 501」），店主手填。 为什么单独一格：地图给的地址只到小区门口，而买家照着找门缺的正是这一截； 合成一格的话，商家补完再点一次选点就被整条覆盖 —— 补的那截无声消失， 地址看着还是对的，只是又回到了小区门口。 |
| `featured` | `string`\[\] | 是 | 主推商品，按顺序展示在门店主页首屏 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围（B 端自选）。**决定这家店的货在 C 端能被谁看到** —— 选错不是展示问题：选大了会卖到送不到的地方（下单后提不了货 → 退款）， 选小了则整片小区的人都搜不到这家店。所以 B 端要给出后果说明，不能只给三个单选。 |
| `serviceCommunityNos` | `string`\[\] | 是 | scope=COMMUNITY 时覆盖的社区。空表示还没谈下任何小区，此时 C 端一律不可见 |
| `serviceCityCode` | `string` | 否 | scope=CITY 时覆盖的城市 |
| `fulfillmentReach` | [`FulfillmentReach`](#fulfillmentreach) | 否 | 履约能力（ADR-013 阶段二）。**只说「怎么送到你手上」**，送得到哪儿看  {@link  serviceAreas } 。 与上面两个 `@deprecated` 字段的关系：新旧两套并存期间，端上**只传一套** —— 传了 `serviceAreas` 就走新模型，后端不再看 `serviceScope`。 |
| `serviceAreas` | [`ServiceArea`](#servicearea)\[\] | 否 | 地理覆盖项，可跨粒度组合（三个小区 + 一个区）。 **空的含义由 `fulfillmentReach` 决定**，这是这个字段最容易踩的地方： PICKUP 空 = 谁也看不到（没配自提点就没法履约）； ONSITE / SHIPPING 空 = 不限。同一个空数组两种意思，所以别拿它判「有没有设置过」。 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。地图选点回填；买家侧「门店自取」导航与候选取货点排距离靠它。 不传 = 这次不改；老版本端上不知道这个字段，后端不能把缺省当成清空。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。坐标系跟门店（`coordSys`）：大陆高德 gcj02，台湾 / 阿联酋 Google wgs84（V630 / V636） |
| `bannerUrl` | `string` | 否 | 门店背景图（C 端门户顶部那一条）。**设了是这张照片，没设（空串）是主色浅底**。 保存时：不传 = 这次不改（老版本 B 端），空串 = 清掉 |
| `name` | `string,null` | 否 | 门店名（只读，与 `/biz/stores/mine` 门店行同义）。改名走 `POST /biz/store/rename`（门店号在请求体） |
| `slug` | `string,null` | 否 | 门店代码（立牌链接 /h5/s/{代码}）；没设过为 null。只读，设置走 `POST /biz/store/slug`（门店号在请求体） |
| `status` | [`StoreStatus`](#storestatus) \| `null` | 否 | 门店状态（只读）：`ACTIVE` 营业中 / `READONLY` 已停用（不接新单，已有单照常履约）。 商家自停与方案压店都是 `READONLY`，**靠同一次读出的 `planSuspended` 区分**。 |
| `isDefault` | `boolean,null` | 否 | 是不是主体的默认门店（只读） |
| `planSuspended` | `boolean,null` | 否 | 是不是被方案降级压成只读的（只读）。true 时下一步是续费，不是「恢复营业」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（只读，09 §0.4）。老后端不发 —— 端上按 status/planSuspended 推 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### POST `/biz/store`

保存店铺门面　🔒

**入参**

请求体：[`SaveStoreReqBody`](#savestorereqbody)

_无字段_

**出参**（`data`）

类型：[`StoreProfile`](#storeprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `contactName` | `string,null` | 否 | 门店联系人；历史门店未设置时为空 |
| `contactPhone` | `string,null` | 否 | 门店联系电话；与登录账号手机号分开 |
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementUntil` | `number,null` | 否 | 公告失效时刻（epoch 毫秒）。**空 = 长期有效**。 过期由服务端读时判断，端上拿到的 `announcement` 已经是「此刻该显示的」—— 端上不要自己再判一次：两处判断迟早会不一致，而不一致的表现是 「商家看是空的、买家看到的是昨天的货」。 |
| `announcementRecent` | `string`\[\] | 否 | 最近用过的公告，最多 5 条，按最近使用排序。服务端维护，端上只读 |
| `noticePending` | `object`（见下） \| `null` | 否 | 正卡在人审里的那条公告（机审命中转的），没有就是 null。 **必须读它**：命中期间后端保留旧公告并返回旧资料 —— 端上不看这个字段的话， 会照旧提示「已发布」，而输入框还原成上一条，商家只会以为自己手滑， 反复再发一次，队列里堆出一串同样的单子。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址。**来自地图选点**（省市区 + 小区/路名），店主可改但一般不用改。 与  {@link  addressDetail }  分开：重新选点只覆盖这一条。 |
| `addressDetail` | `string` | 否 | 门牌号 / 楼栋（「3 栋 2 单元 501」），店主手填。 为什么单独一格：地图给的地址只到小区门口，而买家照着找门缺的正是这一截； 合成一格的话，商家补完再点一次选点就被整条覆盖 —— 补的那截无声消失， 地址看着还是对的，只是又回到了小区门口。 |
| `featured` | `string`\[\] | 是 | 主推商品，按顺序展示在门店主页首屏 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围（B 端自选）。**决定这家店的货在 C 端能被谁看到** —— 选错不是展示问题：选大了会卖到送不到的地方（下单后提不了货 → 退款）， 选小了则整片小区的人都搜不到这家店。所以 B 端要给出后果说明，不能只给三个单选。 |
| `serviceCommunityNos` | `string`\[\] | 是 | scope=COMMUNITY 时覆盖的社区。空表示还没谈下任何小区，此时 C 端一律不可见 |
| `serviceCityCode` | `string` | 否 | scope=CITY 时覆盖的城市 |
| `fulfillmentReach` | [`FulfillmentReach`](#fulfillmentreach) | 否 | 履约能力（ADR-013 阶段二）。**只说「怎么送到你手上」**，送得到哪儿看  {@link  serviceAreas } 。 与上面两个 `@deprecated` 字段的关系：新旧两套并存期间，端上**只传一套** —— 传了 `serviceAreas` 就走新模型，后端不再看 `serviceScope`。 |
| `serviceAreas` | [`ServiceArea`](#servicearea)\[\] | 否 | 地理覆盖项，可跨粒度组合（三个小区 + 一个区）。 **空的含义由 `fulfillmentReach` 决定**，这是这个字段最容易踩的地方： PICKUP 空 = 谁也看不到（没配自提点就没法履约）； ONSITE / SHIPPING 空 = 不限。同一个空数组两种意思，所以别拿它判「有没有设置过」。 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。地图选点回填；买家侧「门店自取」导航与候选取货点排距离靠它。 不传 = 这次不改；老版本端上不知道这个字段，后端不能把缺省当成清空。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。坐标系跟门店（`coordSys`）：大陆高德 gcj02，台湾 / 阿联酋 Google wgs84（V630 / V636） |
| `bannerUrl` | `string` | 否 | 门店背景图（C 端门户顶部那一条）。**设了是这张照片，没设（空串）是主色浅底**。 保存时：不传 = 这次不改（老版本 B 端），空串 = 清掉 |
| `name` | `string,null` | 否 | 门店名（只读，与 `/biz/stores/mine` 门店行同义）。改名走 `POST /biz/store/rename`（门店号在请求体） |
| `slug` | `string,null` | 否 | 门店代码（立牌链接 /h5/s/{代码}）；没设过为 null。只读，设置走 `POST /biz/store/slug`（门店号在请求体） |
| `status` | [`StoreStatus`](#storestatus) \| `null` | 否 | 门店状态（只读）：`ACTIVE` 营业中 / `READONLY` 已停用（不接新单，已有单照常履约）。 商家自停与方案压店都是 `READONLY`，**靠同一次读出的 `planSuspended` 区分**。 |
| `isDefault` | `boolean,null` | 否 | 是不是主体的默认门店（只读） |
| `planSuspended` | `boolean,null` | 否 | 是不是被方案降级压成只读的（只读）。true 时下一步是续费，不是「恢复营业」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（只读，09 §0.4）。老后端不发 —— 端上按 status/planSuspended 推 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### GET `/biz/store/{storeNo}/freight-template`

本店运费模板　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StoreFreightTemplate`](#storefreighttemplate)


#### GET `/biz/store/{storeNo}/offline-sale`

本店某天的线下卖出　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`OfflineSaleRow`](#offlinesalerow)\[\]


#### POST `/biz/store/{storeNo}/offline-sale`

记一笔线下卖出并过账　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`{ docNo: string }`](#docnostring)


#### POST `/biz/store/{storeNo}/offline-sale/{docNo}/revoke`

撤销一笔线下卖出（开退回入库单）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `docNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`{ docNo: string }`](#docnostring)


#### GET `/biz/store/{storeNo}/sell-rules`

本店线上可售规则　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`SellRule`](#sellrule)\[\]


#### PUT `/biz/store/{storeNo}/sell-rules`

存一条线上可售规则并重算　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`SellRule`](#sellrule)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeType` | [`SellRuleScope`](#sellrulescope) | 是 | 作用范围 |
| `scopeRef` | `string` | 是 | STORE 时为门店号，其余为类目号 / 商品号 |
| `ruleType` | [`SellRuleType`](#sellruletype) | 是 | 规则 |
| `param` | `number` | 是 | RESERVE / CAP / MANUAL 为件数，RATIO 为百分比 |


#### GET `/biz/store/{storeNo}/ship-setting`

发货设置　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`ShipSetting`](#shipsetting)


#### GET `/biz/store/{storeNo}/stock-alignment`

期初对齐清单：实存与商城库存逐件对照　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockAlignRow`](#stockalignrow)\[\]


#### GET `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}`

查询期初对齐批次结果　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `batchNo` | path | `string` | 是 | 到货批次号 |

**出参**（`data`）

类型：[`StockAlignmentBatch`](#stockalignmentbatch)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `batchNo` | `string` | 是 | Identifier of this inventory alignment batch. |
| `storeNo` | `string` | 是 | Store whose opening inventory is being aligned. |
| `mode` | [`StockAlignMode`](#stockalignmode) | 是 | Whether alignment adopts mall quantities or a physical count. |
| `snapshotVersion` | `string` | 是 | Inventory snapshot version used to guard against stale confirmation. |
| `expiresAt` | `number,null` | 是 | Expiry time in milliseconds; null when the preview has no expiry. |
| `status` | [`StockAlignmentBatchState`](#stockalignmentbatchstate) | 是 | Current preview or execution state of the batch. |
| `completed` | `number` | 是 | Number of rows aligned successfully. |
| `blocked` | `number` | 是 | Number of rows blocked from alignment. |
| `waiting` | `number` | 是 | Number of rows waiting for a later operation. |
| `rows` | `object`（见下）\[\] | 是 | Per-SKU proposed and completed alignment results. |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `spec` | `string,null` | 是 | — |
| `beforeQty` | `number,null` | 是 | — |
| `reserved` | `number,null` | 是 | — |
| `mallStock` | `number` | 是 | — |
| `mallLocked` | `number` | 是 | — |
| `afterQty` | `number,null` | 是 | — |
| `status` | `string` | 是 | — |
| `operationNo` | `string` | 是 | — |
| `errorCode` | `string,null` | 是 | — |


#### POST `/biz/store/{storeNo}/stock-alignment/batch/{batchNo}/confirm`

确认期初对齐批次　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `batchNo` | path | `string` | 是 | 到货批次号 |

**出参**（`data`）

类型：[`StockAlignmentBatch`](#stockalignmentbatch)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `batchNo` | `string` | 是 | Identifier of this inventory alignment batch. |
| `storeNo` | `string` | 是 | Store whose opening inventory is being aligned. |
| `mode` | [`StockAlignMode`](#stockalignmode) | 是 | Whether alignment adopts mall quantities or a physical count. |
| `snapshotVersion` | `string` | 是 | Inventory snapshot version used to guard against stale confirmation. |
| `expiresAt` | `number,null` | 是 | Expiry time in milliseconds; null when the preview has no expiry. |
| `status` | [`StockAlignmentBatchState`](#stockalignmentbatchstate) | 是 | Current preview or execution state of the batch. |
| `completed` | `number` | 是 | Number of rows aligned successfully. |
| `blocked` | `number` | 是 | Number of rows blocked from alignment. |
| `waiting` | `number` | 是 | Number of rows waiting for a later operation. |
| `rows` | `object`（见下）\[\] | 是 | Per-SKU proposed and completed alignment results. |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `spec` | `string,null` | 是 | — |
| `beforeQty` | `number,null` | 是 | — |
| `reserved` | `number,null` | 是 | — |
| `mallStock` | `number` | 是 | — |
| `mallLocked` | `number` | 是 | — |
| `afterQty` | `number,null` | 是 | — |
| `status` | `string` | 是 | — |
| `operationNo` | `string` | 是 | — |
| `errorCode` | `string,null` | 是 | — |


#### POST `/biz/store/{storeNo}/stock-alignment/confirm`

确认期初对齐（以商城为准 / 已实地盘点）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`{ adjusted: number }`](#adjustednumber)


#### POST `/biz/store/{storeNo}/stock-alignment/preview`

预览期初对齐批次　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockAlignmentBatch`](#stockalignmentbatch)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `batchNo` | `string` | 是 | Identifier of this inventory alignment batch. |
| `storeNo` | `string` | 是 | Store whose opening inventory is being aligned. |
| `mode` | [`StockAlignMode`](#stockalignmode) | 是 | Whether alignment adopts mall quantities or a physical count. |
| `snapshotVersion` | `string` | 是 | Inventory snapshot version used to guard against stale confirmation. |
| `expiresAt` | `number,null` | 是 | Expiry time in milliseconds; null when the preview has no expiry. |
| `status` | [`StockAlignmentBatchState`](#stockalignmentbatchstate) | 是 | Current preview or execution state of the batch. |
| `completed` | `number` | 是 | Number of rows aligned successfully. |
| `blocked` | `number` | 是 | Number of rows blocked from alignment. |
| `waiting` | `number` | 是 | Number of rows waiting for a later operation. |
| `rows` | `object`（见下）\[\] | 是 | Per-SKU proposed and completed alignment results. |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `spec` | `string,null` | 是 | — |
| `beforeQty` | `number,null` | 是 | — |
| `reserved` | `number,null` | 是 | — |
| `mallStock` | `number` | 是 | — |
| `mallLocked` | `number` | 是 | — |
| `afterQty` | `number,null` | 是 | — |
| `status` | `string` | 是 | — |
| `operationNo` | `string` | 是 | — |
| `errorCode` | `string,null` | 是 | — |


#### GET `/biz/store/{storeNo}/stock-overview`

库存与线上可售总览　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockOverview`](#stockoverview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Merchant store identifier used to scope inventory values. |
| `skuNo` | `string` | 是 | SKU identifier for the inventory row. |
| `unit` | `string,null` | 是 | Physical stock unit; null when the SKU has no configured unit. |
| `inventoryState` | [`InventoryOnboardingState`](#inventoryonboardingstate) | 是 | Inventory onboarding state: unmanaged, initializing or mapped. |
| `accountingMode` | [`InventoryAccountingMode`](#inventoryaccountingmode) | 是 | Current accounting policy; the server only supports payment-time deduction. |
| `onHand` | `number,null` | 是 | Physical on-hand quantity; null means the value is unknown. |
| `reserved` | `number,null` | 是 | Quantity reserved by open fulfillment work; null means unknown. |
| `available` | `number,null` | 是 | Physical quantity not reserved; null means it cannot be calculated. |
| `safetyStock` | `number,null` | 是 | Minimum desired physical quantity; null when no safety stock is configured. |
| `supplyAvailable` | `number,null` | 是 | Quantity currently available to fulfill supply-side demand. |
| `onlineSellable` | `number` | 是 | Quantity the online store may currently sell. |
| `onlineLocked` | `number` | 是 | Quantity withheld from online sale by active locks. |
| `salesStockMode` | `string` | 是 | Rule controlling online sellable quantity. |
| `ruleSource` | `object`（见下） | 是 | Rule scope and parameters that produced the online sellable quantity. |
| `syncEnabled` | `boolean` | 是 | Whether online stock changes are synchronized to inventory. |
| `syncHealth` | `string` | 是 | Synchronization health marker returned by the service. |
| `asOf` | `number` | 是 | Millisecond timestamp at which this inventory view was calculated. |

`ruleSource` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeType` | `string` | 是 | — |
| `scopeRef` | `string` | 是 | — |
| `ruleType` | `string` | 是 | — |
| `param` | `number` | 是 | — |


#### POST `/biz/store/{storeNo}/stock-overview/batch`

批量库存与线上可售总览　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockOverview`](#stockoverview)\[\]


#### GET `/biz/store/{storeNo}/stock-reconcile/records`

库存同步操作记录　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockSyncOperationRecord`](#stocksyncoperationrecord)\[\]


#### GET `/biz/store/{storeNo}/stock-sync`

本店库存同步状态　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockSyncState`](#stocksyncstate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `state` | [`StockSyncStatus`](#stocksyncstatus) | 是 | 同步状态 |
| `enabled` | `boolean` | 是 | 是否在同步 |
| `alignedAt` | `number,null` | 是 | 期初对齐时间（毫秒）；没对齐为 null |
| `alignMode` | [`StockAlignMode`](#stockalignmode) \| `null` | 是 | 期初对齐方式；没对齐为 null |


#### PUT `/biz/store/{storeNo}/stock-sync`

开 / 关本店库存同步（要先期初对齐）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StockSyncState`](#stocksyncstate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `state` | [`StockSyncStatus`](#stocksyncstatus) | 是 | 同步状态 |
| `enabled` | `boolean` | 是 | 是否在同步 |
| `alignedAt` | `number,null` | 是 | 期初对齐时间（毫秒）；没对齐为 null |
| `alignMode` | [`StockAlignMode`](#stockalignmode) \| `null` | 是 | 期初对齐方式；没对齐为 null |


#### POST `/biz/store/announcement`

只改公告（含有效期，可同时发到别的门店）　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreProfile`](#storeprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `contactName` | `string,null` | 否 | 门店联系人；历史门店未设置时为空 |
| `contactPhone` | `string,null` | 否 | 门店联系电话；与登录账号手机号分开 |
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementUntil` | `number,null` | 否 | 公告失效时刻（epoch 毫秒）。**空 = 长期有效**。 过期由服务端读时判断，端上拿到的 `announcement` 已经是「此刻该显示的」—— 端上不要自己再判一次：两处判断迟早会不一致，而不一致的表现是 「商家看是空的、买家看到的是昨天的货」。 |
| `announcementRecent` | `string`\[\] | 否 | 最近用过的公告，最多 5 条，按最近使用排序。服务端维护，端上只读 |
| `noticePending` | `object`（见下） \| `null` | 否 | 正卡在人审里的那条公告（机审命中转的），没有就是 null。 **必须读它**：命中期间后端保留旧公告并返回旧资料 —— 端上不看这个字段的话， 会照旧提示「已发布」，而输入框还原成上一条，商家只会以为自己手滑， 反复再发一次，队列里堆出一串同样的单子。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址。**来自地图选点**（省市区 + 小区/路名），店主可改但一般不用改。 与  {@link  addressDetail }  分开：重新选点只覆盖这一条。 |
| `addressDetail` | `string` | 否 | 门牌号 / 楼栋（「3 栋 2 单元 501」），店主手填。 为什么单独一格：地图给的地址只到小区门口，而买家照着找门缺的正是这一截； 合成一格的话，商家补完再点一次选点就被整条覆盖 —— 补的那截无声消失， 地址看着还是对的，只是又回到了小区门口。 |
| `featured` | `string`\[\] | 是 | 主推商品，按顺序展示在门店主页首屏 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围（B 端自选）。**决定这家店的货在 C 端能被谁看到** —— 选错不是展示问题：选大了会卖到送不到的地方（下单后提不了货 → 退款）， 选小了则整片小区的人都搜不到这家店。所以 B 端要给出后果说明，不能只给三个单选。 |
| `serviceCommunityNos` | `string`\[\] | 是 | scope=COMMUNITY 时覆盖的社区。空表示还没谈下任何小区，此时 C 端一律不可见 |
| `serviceCityCode` | `string` | 否 | scope=CITY 时覆盖的城市 |
| `fulfillmentReach` | [`FulfillmentReach`](#fulfillmentreach) | 否 | 履约能力（ADR-013 阶段二）。**只说「怎么送到你手上」**，送得到哪儿看  {@link  serviceAreas } 。 与上面两个 `@deprecated` 字段的关系：新旧两套并存期间，端上**只传一套** —— 传了 `serviceAreas` 就走新模型，后端不再看 `serviceScope`。 |
| `serviceAreas` | [`ServiceArea`](#servicearea)\[\] | 否 | 地理覆盖项，可跨粒度组合（三个小区 + 一个区）。 **空的含义由 `fulfillmentReach` 决定**，这是这个字段最容易踩的地方： PICKUP 空 = 谁也看不到（没配自提点就没法履约）； ONSITE / SHIPPING 空 = 不限。同一个空数组两种意思，所以别拿它判「有没有设置过」。 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。地图选点回填；买家侧「门店自取」导航与候选取货点排距离靠它。 不传 = 这次不改；老版本端上不知道这个字段，后端不能把缺省当成清空。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。坐标系跟门店（`coordSys`）：大陆高德 gcj02，台湾 / 阿联酋 Google wgs84（V630 / V636） |
| `bannerUrl` | `string` | 否 | 门店背景图（C 端门户顶部那一条）。**设了是这张照片，没设（空串）是主色浅底**。 保存时：不传 = 这次不改（老版本 B 端），空串 = 清掉 |
| `name` | `string,null` | 否 | 门店名（只读，与 `/biz/stores/mine` 门店行同义）。改名走 `POST /biz/store/rename`（门店号在请求体） |
| `slug` | `string,null` | 否 | 门店代码（立牌链接 /h5/s/{代码}）；没设过为 null。只读，设置走 `POST /biz/store/slug`（门店号在请求体） |
| `status` | [`StoreStatus`](#storestatus) \| `null` | 否 | 门店状态（只读）：`ACTIVE` 营业中 / `READONLY` 已停用（不接新单，已有单照常履约）。 商家自停与方案压店都是 `READONLY`，**靠同一次读出的 `planSuspended` 区分**。 |
| `isDefault` | `boolean,null` | 否 | 是不是主体的默认门店（只读） |
| `planSuspended` | `boolean,null` | 否 | 是不是被方案降级压成只读的（只读）。true 时下一步是续费，不是「恢复营业」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（只读，09 §0.4）。老后端不发 —— 端上按 status/planSuspended 推 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### POST `/biz/store/announcement/recent/remove`

从常用里删一条　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreProfile`](#storeprofile)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `contactName` | `string,null` | 否 | 门店联系人；历史门店未设置时为空 |
| `contactPhone` | `string,null` | 否 | 门店联系电话；与登录账号手机号分开 |
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementUntil` | `number,null` | 否 | 公告失效时刻（epoch 毫秒）。**空 = 长期有效**。 过期由服务端读时判断，端上拿到的 `announcement` 已经是「此刻该显示的」—— 端上不要自己再判一次：两处判断迟早会不一致，而不一致的表现是 「商家看是空的、买家看到的是昨天的货」。 |
| `announcementRecent` | `string`\[\] | 否 | 最近用过的公告，最多 5 条，按最近使用排序。服务端维护，端上只读 |
| `noticePending` | `object`（见下） \| `null` | 否 | 正卡在人审里的那条公告（机审命中转的），没有就是 null。 **必须读它**：命中期间后端保留旧公告并返回旧资料 —— 端上不看这个字段的话， 会照旧提示「已发布」，而输入框还原成上一条，商家只会以为自己手滑， 反复再发一次，队列里堆出一串同样的单子。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址。**来自地图选点**（省市区 + 小区/路名），店主可改但一般不用改。 与  {@link  addressDetail }  分开：重新选点只覆盖这一条。 |
| `addressDetail` | `string` | 否 | 门牌号 / 楼栋（「3 栋 2 单元 501」），店主手填。 为什么单独一格：地图给的地址只到小区门口，而买家照着找门缺的正是这一截； 合成一格的话，商家补完再点一次选点就被整条覆盖 —— 补的那截无声消失， 地址看着还是对的，只是又回到了小区门口。 |
| `featured` | `string`\[\] | 是 | 主推商品，按顺序展示在门店主页首屏 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围（B 端自选）。**决定这家店的货在 C 端能被谁看到** —— 选错不是展示问题：选大了会卖到送不到的地方（下单后提不了货 → 退款）， 选小了则整片小区的人都搜不到这家店。所以 B 端要给出后果说明，不能只给三个单选。 |
| `serviceCommunityNos` | `string`\[\] | 是 | scope=COMMUNITY 时覆盖的社区。空表示还没谈下任何小区，此时 C 端一律不可见 |
| `serviceCityCode` | `string` | 否 | scope=CITY 时覆盖的城市 |
| `fulfillmentReach` | [`FulfillmentReach`](#fulfillmentreach) | 否 | 履约能力（ADR-013 阶段二）。**只说「怎么送到你手上」**，送得到哪儿看  {@link  serviceAreas } 。 与上面两个 `@deprecated` 字段的关系：新旧两套并存期间，端上**只传一套** —— 传了 `serviceAreas` 就走新模型，后端不再看 `serviceScope`。 |
| `serviceAreas` | [`ServiceArea`](#servicearea)\[\] | 否 | 地理覆盖项，可跨粒度组合（三个小区 + 一个区）。 **空的含义由 `fulfillmentReach` 决定**，这是这个字段最容易踩的地方： PICKUP 空 = 谁也看不到（没配自提点就没法履约）； ONSITE / SHIPPING 空 = 不限。同一个空数组两种意思，所以别拿它判「有没有设置过」。 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。地图选点回填；买家侧「门店自取」导航与候选取货点排距离靠它。 不传 = 这次不改；老版本端上不知道这个字段，后端不能把缺省当成清空。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。坐标系跟门店（`coordSys`）：大陆高德 gcj02，台湾 / 阿联酋 Google wgs84（V630 / V636） |
| `bannerUrl` | `string` | 否 | 门店背景图（C 端门户顶部那一条）。**设了是这张照片，没设（空串）是主色浅底**。 保存时：不传 = 这次不改（老版本 B 端），空串 = 清掉 |
| `name` | `string,null` | 否 | 门店名（只读，与 `/biz/stores/mine` 门店行同义）。改名走 `POST /biz/store/rename`（门店号在请求体） |
| `slug` | `string,null` | 否 | 门店代码（立牌链接 /h5/s/{代码}）；没设过为 null。只读，设置走 `POST /biz/store/slug`（门店号在请求体） |
| `status` | [`StoreStatus`](#storestatus) \| `null` | 否 | 门店状态（只读）：`ACTIVE` 营业中 / `READONLY` 已停用（不接新单，已有单照常履约）。 商家自停与方案压店都是 `READONLY`，**靠同一次读出的 `planSuspended` 区分**。 |
| `isDefault` | `boolean,null` | 否 | 是不是主体的默认门店（只读） |
| `planSuspended` | `boolean,null` | 否 | 是不是被方案降级压成只读的（只读）。true 时下一步是续费，不是「恢复营业」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（只读，09 §0.4）。老后端不发 —— 端上按 status/planSuspended 推 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### GET `/biz/store/categories`

本店经营类目　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`StoreCategory`](#storecategory)\[\]


#### POST `/biz/store/categories`

整份替换本店经营类目　🔒

**入参**

请求体：[`StoreCategoriesSaveReq`](#storecategoriessavereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号 |
| `items` | `object`（见下）\[\] | 是 | 全量类目，顺序即展示顺序 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | — |
| `displayName` | `string` | 否 | — |
| `sort` | `number` | 否 | — |

**出参**（`data`）

类型：[`StoreCategory`](#storecategory)\[\]


#### POST `/biz/store/chain-changes`

门店入退换连锁（校验通过当场生效）　🔒

**入参**

请求体：[`ManagementChainChangeSubmitReq`](#managementchainchangesubmitreq)

**出参**（`data`）

类型：[`BrandChange`](#brandchange)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string,null` | 是 | Identifier of the applied brand/store binding change; null when not applied. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `fromBrandNo` | `string` | 否 | Previous brand identifier; absent when the store was unbranded. |
| `toBrandNo` | `string` | 否 | Destination brand identifier; null removes the store's brand binding. |
| `bindingNo` | `string,null` | 否 | New binding created by the change; null when leaving or not applied. |
| `applied` | `boolean` | 是 | Whether the change has been applied to the store's current binding. |
| `admissionBasis` | `string,null` | 否 | Why the store was admitted to the chain (ENTITLEMENT or LEGACY); null when leaving. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |


#### POST `/biz/store/chain-changes/check`

门店入退换连锁影响检查（门店取 X-Store-No）　🔒

**入参**

请求体：[`ManagementChainCheckReq`](#managementchaincheckreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `action` | `JOIN` \| `LEAVE` \| `SWITCH` | 是 | JOIN a chain, SWITCH to another chain, or LEAVE the current one. |
| `chainNo` | `string,null` | 否 | Destination chain identifier; omitted when leaving. |

**出参**（`data`）

类型：[`BrandImpact`](#brandimpact)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |
| `checkToken` | `string` | 是 | Server-issued token binding submission to the validated change preview. |
| `storeVersion` | `number` | 是 | Store revision validated by the impact check. |
| `bindingRevision` | `number` | 是 | Expected revision of the existing brand/store binding. |
| `fromRevision` | `number,null` | 是 | Revision of the source brand validated by the impact check. |
| `toRevision` | `number,null` | 是 | Scope revision of the destination brand validated by the impact check, or null when leaving a brand. |
| `admission` | `object`（见下） | 否 | Chain admission: joining a brand needs the store's END_CHAIN entitlement; basis is null when not admitted. |
| `nextAction` | `BUY` \| `null` | 否 | BUY when the store must purchase the chain entitlement in the mall first. |

`admission` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `required` | `string` | 是 | — |
| `basis` | `ENTITLEMENT` \| `LEGACY` \| `null` | 是 | — |
| `entitledUntil` | `number,null` | 是 | — |


#### POST `/biz/store/create`

新建门店　🔒

**入参**

请求体：[`StoreEditReq`](#storeeditreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 改名时要改的门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店。新建时不用传 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址 |
| `categoryNos` | `string`\[\] | 否 | 这家店摆哪些货架（**只有新建时有意义**，改名时后端忽略）。 <p><b>不传 = 复制默认店的</b>：多门店商家开分店卖的多半是同一批货， 从零勾选是纯负担。一个都没有也合法 —— 建品时会自动加入。 |
| `entityNo` | `string` | 否 | 这家店挂在哪张证照下（多证照）。 <p><b>不传 = 当前证照</b>，与单证照时代一模一样 —— 只有一张证照的账号 端上整个不渲染这一步。传了别人的证照号后端直接 403，不会静默落到当前这张。 <p>注意**额度按证照算**：挂到另一张证照下时撞的是那张的门店额度， 而不是当前这张的。这是应该的，额度是那张证照买的。 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### POST `/biz/store/default`

设为默认店　🔒

**入参**

请求体：[`StoreRefReq`](#storerefreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 要设为默认的门店号 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### GET `/biz/store/fulfillment`

门店送货方式　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`StoreFulfillment`](#storefulfillment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `channels` | [`StoreFulfillmentChannel`](#storefulfillmentchannel)\[\] | 是 | 固定四行，顺序即开关顺序 —— 服务端补缺，端上不用自己造 |


#### PUT `/biz/store/fulfillment`

保存门店送货方式　🔒

**入参**

请求体：[`StoreFulfillmentSaveReq`](#storefulfillmentsavereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `channels` | `object`（见下）\[\] | 是 | 全量：四路各一条。channel 值域 = 商家可配四路，服务端在写入口拦越界 |

`channels[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | `string` | 是 | — |
| `enabled` | `boolean` | 是 | — |
| `templateNo` | `string,null` | 否 | 仅 EXPRESS：运费模板号，空 = 平台默认 |
| `pickupNos` | `string`\[\] | 否 | 仅 NEIGHBOR_PICKUP：取货点引用，全量替换；不传 = 不改 |
| `scopeMode` | `string` | 否 | P2：ALL / SUBSET；不传 = 不改 |
| `areaNos` | `string`\[\] | 否 | P2：SUBSET 时适用的范围项 area_no，全量替换 |

**出参**（`data`）

类型：[`StoreFulfillment`](#storefulfillment)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `channels` | [`StoreFulfillmentChannel`](#storefulfillmentchannel)\[\] | 是 | 固定四行，顺序即开关顺序 —— 服务端补缺，端上不用自己造 |


#### GET `/biz/store/list`

我的门店　🔒

**入参**：无

**出参**（`data`）

类型：[`Store`](#store)\[\]


#### GET `/biz/store/pay-setting`

本店收款方式（线下收款 / 货到付款）　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 否 | — |

**出参**（`data`）

类型：[`StorePaySetting`](#storepaysetting)


#### PUT `/biz/store/pay-setting`

开 / 关线下收款与货到付款（开线下要有有效营业执照）　🔒

**入参**

请求体：[`StorePaySettingReq`](#storepaysettingreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号 |
| `offlinePayEnabled` | `boolean` | 否 | 线下收款 |
| `codEnabled` | `boolean` | 否 | 货到付款 |

**出参**（`data`）

类型：[`StorePaySetting`](#storepaysetting)


#### POST `/biz/store/payment`

换门店收款号　🔒

**入参**

请求体：[`SetStorePaymentReq`](#setstorepaymentreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `payMerchantNo` | `string` | 否 | 目标收款商户号。只能是本主体已开通的号；空 = 回到主体默认号 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### GET `/biz/store/poster`

分享海报　🔒

**入参**：无

**出参**（`data`）

类型：[`Poster`](#poster)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 data: 前缀）。生不出来（商家异常）时为 null |


#### GET `/biz/store/qrcode`

店铺码　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreQrcode`](#storeqrcode)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 否 | 商家单号 |
| `storeCode` | `string` | 否 | 印在贴纸上的短码。**去掉了 0/O/1/I/L**，让人手输时不会认错 |
| `storeNo` | `string,null` | 否 | 这个码属于**哪家门店**（V298 一店一码）。 ⚠️ **必须显示出来**：多门店店主看到的只是一串码，看不出它是哪家店的。 印 500 张贴纸之前，这是唯一能发现「贴错店」的机会 —— 贴错之后没有任何症状：码扫得通、页面打得开，只是客流算到了另一家头上。 空 = 主体连门店行都没有的历史数据，不是「属于所有店」。 |
| `url` | `string,null` | 否 | 落地页链接。**未配对外域名时为 null** —— 端上据此不显示链接那一行。 ⚠️ 此前后端在两处各写死一个 `https://shop.example.com/s/<code>` 占位域名， 商家复制出去的链接与印出去的贴纸**全都指向一个不存在的地方**， 而这两个功能点在清单上标着「已实现」。不发假链接比发一个点不开的强。 |
| `imageBase64` | `string,null` | 否 | 店铺**小程序码**的 PNG base64（不含 `data:` 前缀）。通道未开启时为 null。 用小程序码而不是 H5 链接：ADR-004 的主获客路径是「码印在包装袋上，老客扫码直达」， 而小程序码**不依赖备案域名**（备案要 7–20 个工作日），扫了直接进门店页。 |
| `printableHint` | `string` | 否 | 打印建议，服务端给的一句话 |


#### POST `/biz/store/rename`

改门店名与地址　🔒

**入参**

请求体：[`StoreEditReq`](#storeeditreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 改名时要改的门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店。新建时不用传 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址 |
| `categoryNos` | `string`\[\] | 否 | 这家店摆哪些货架（**只有新建时有意义**，改名时后端忽略）。 <p><b>不传 = 复制默认店的</b>：多门店商家开分店卖的多半是同一批货， 从零勾选是纯负担。一个都没有也合法 —— 建品时会自动加入。 |
| `entityNo` | `string` | 否 | 这家店挂在哪张证照下（多证照）。 <p><b>不传 = 当前证照</b>，与单证照时代一模一样 —— 只有一张证照的账号 端上整个不渲染这一步。传了别人的证照号后端直接 403，不会静默落到当前这张。 <p>注意**额度按证照算**：挂到另一张证照下时撞的是那张的门店额度， 而不是当前这张的。这是应该的，额度是那张证照买的。 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### POST `/biz/store/scope-preview`

范围预览　🔒

**入参**：无

**出参**（`data`）

类型：[`ScopePreview`](#scopepreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currentCommunities` | `number` | 是 | 现在覆盖几个聚落 |
| `currentBuyers` | `number` | 是 | 现在这些聚落里有几个能定位的买家 |
| `nextCommunities` | `number` | 是 | 改成这一组之后覆盖几个聚落 |
| `nextBuyers` | `number` | 是 | 改成这一组之后有几个能定位的买家 |


#### GET `/biz/store/share-kit`

分享素材　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `goodsNo` | query | `string` | 否 | 商品单号 |

**出参**（`data`）

类型：[`ShareKit`](#sharekit)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `text` | `string` | 是 | 分享文案，已按当前语言与市场生成 |
| `posterUrl` | `string` | 是 | 落地页链接，文案里已经拼过一次；未配对外域名时为空串。真正的海报图走  {@link  Poster } |


#### PUT `/biz/store/ship-setting`

改发货设置　🔒

**入参**

请求体：[`SaveShipSettingReq`](#saveshipsettingreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `senderName` | `string` | 是 | 寄件人，≤64 字。空 = 门店名 |
| `senderPhone` | `string` | 是 | 寄件电话：手机或座机，数字与短横 7–20 位。空 = 店主登录手机 |
| `address` | `string` | 是 | 寄件地址，带省市区的整条，≤255 字。空 = 门店地址 |
| `carrier` | `string` | 是 | 默认快递公司，微信 delivery_id。空 = 不预选 |
| `weightG` | `number,null` | 是 | 默认包裹重量（克），100–30000。null = 不预填 |

**出参**（`data`）

类型：[`ShipSetting`](#shipsetting)


#### POST `/biz/store/slug`

设门店代码（对外链接那一段）　🔒

**入参**

请求体：[`SetStoreSlugReq`](#setstoreslugreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `slug` | `string` | 是 | 门店代码。小写字母/数字/连字符，3-32 位，首尾不是连字符；空串 = 清掉 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


#### POST `/biz/store/status`

停用/启用门店　🔒

**入参**

请求体：[`SetStoreLifecycleReq`](#setstorelifecyclereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `lifecycle` | [`StoreLifecycle`](#storelifecycle) | 是 | 只收 ACTIVE 启用 / DISABLED 停用；PENDING_OPEN、CLOSED 后端拒 |

**出参**（`data`）

类型：[`Store`](#store)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |


### store-orders

#### POST `/biz/store-orders/refunds`

门店订单退款　🔒

**入参**：无

**出参**（`data`）

类型：[`OrderRefundResult`](#orderrefundresult)


#### POST `/biz/store-orders/refunds/preview`

门店订单退款预览　🔒

**入参**：无

**出参**（`data`）

类型：[`OrderRefundPreview`](#orderrefundpreview)


### store-spec-dims

#### GET `/biz/store-spec-dims`

本店货架类目各自能用的规格　🔒

**入参**：无

**出参**（`data`）

类型：[`StoreCategorySpecs`](#storecategoryspecs)\[\]


### stored-value

#### GET `/biz/stored-value/account-directory`

门店储值顾客　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvAccountPage`](#svaccountpage)

_无字段_


#### GET `/biz/stored-value/accounts/{accountRef}`

门店储值账户　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvAccount`](#svaccount)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `accountRef` | `string` | 是 | Opaque stored-value account reference used for authorized queries. |
| `maskedName` | `string` | 是 | Customer name masked for the current operator's access level. |
| `maskedPhone` | `string` | 是 | Customer phone number masked for the current operator's access level. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `balanceMinor` | `number` | 是 | Account balance including held funds, in minor currency units. |
| `heldMinor` | `number` | 是 | Stored-value amount reserved by unfinished operations, in minor currency units. |
| `availableMinor` | `number` | 是 | Stored-value amount currently spendable, excluding held funds, in minor units. |
| `lastOccurredAt` | `string,null` | 是 | Time of the most recent account record; null when there are no records. |
| `lastRechargeAt` | `string,null` | 否 | Time of the most recent completed recharge; null when none exists. |


#### GET `/biz/stored-value/brand-capability`

Brand readiness　🔒

**入参**：无

**出参**（`data`）

类型：[`SvBrandCapability`](#svbrandcapability)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Stored-value capability protocol version supported by the deployment. |
| `ready` | `boolean` | 是 | Whether all prerequisites for brand stored-value execution are satisfied. |
| `blockers` | `string`\[\] | 是 | Machine-readable reasons that prevent brand execution readiness. |


#### POST `/biz/stored-value/consumptions`

Consume using existing consumer confirmation　🔒

**入参**

请求体：[`SvConsumptionSubmit`](#svconsumptionsubmit)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Original service order identifier; retries keep this same order. |
| `orderRevision` | `number` | 是 | Previously confirmed service order revision; stale submissions are rejected. |
| `customerRef` | `string` | 是 | Server-issued selected-customer reference authorizing this operation. |
| `authorizationRef` | `null` | 是 | Reserved customer authorization reference; merchant submission currently requires null. |

**出参**（`data`）

类型：[`SvOperation`](#svoperation)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `usageNo` | `string,null` | 是 | Ledger usage identifier; null until consumption has produced a usage. |


#### POST `/biz/stored-value/consumptions/order/{orderNo}/refund`

Return the full service payment to the original stored-value account　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`SvConsumptionStoreQuery`](#svconsumptionstorequery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |

**出参**（`data`）

类型：[`SvServiceOrderRefund`](#svserviceorderrefund)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | Identifier of the full refund against the original service order. |
| `status` | `REFUND_PENDING` \| `REFUNDED` | 是 | Durable processing or completion status. |
| `amountMinor` | `number` | 是 | Full amount restored to the original stored-value account, in minor currency units. |


#### GET `/biz/stored-value/consumptions/orders/{orderNo}`

Merchant original service status　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |
| `storeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvServiceView`](#svserviceview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string` | 是 | Identifier of the original stored-value consumption service order. |
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `storeName` | `string` | 是 | Store display name attached to the service or record. |
| `serviceStaffName` | `string,null` | 是 | Service staff display name; null when no staff member is assigned. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `serviceAt` | `string,null` | 是 | Service completion timestamp; null before completion. |
| `confirmation` | `object`（见下） \| `null` | 是 | Immutable customer confirmation terms; null when confirmation is not available. |
| `payment` | `object`（见下） \| `null` | 是 | Stored-value payment snapshot; null before payment terms are available. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemNo` | `string` | 是 | Identifier of this service order line. |
| `title` | `string` | 是 | Human-readable service item title. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |


#### POST `/biz/stored-value/consumptions/orders/{orderNo}/cancel`

Cancel original service without refund　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `orderNo` | path | `string` | 是 | 订单单号（按商家拆单后的子订单） |

请求体：[`SvConsumptionStoreQuery`](#svconsumptionstorequery)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |

**出参**（`data`）

类型：[`SvOperation`](#svoperation)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `usageNo` | `string,null` | 是 | Ledger usage identifier; null until consumption has produced a usage. |


#### POST `/biz/stored-value/consumptions/preview`

Selected wallet service preview　🔒

**入参**

请求体：[`SvConsumptionCreate`](#svconsumptioncreate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `customerRef` | `string` | 是 | Server-issued selected-customer reference authorizing this operation. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `accountRef` | `string` | 是 | Opaque account selection reference bound to the selected customer and issuer. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | Sellable service SKU identifier selected for consumption. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |

**出参**（`data`）

类型：[`SvConsumptionPreview`](#svconsumptionpreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `service` | [`SvServiceView`](#svserviceview) | 是 | Original stored-value service view; null when the operation has not produced a service. |
| `quote` | `object`（见下） | 是 | Immutable quote for the selected wallet and service items. |

`quote` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `amountMinor` | `number` | 是 | Total service or payment amount in minor currency units. |
| `applicableMinor` | `number` | 是 | Stored-value amount applicable to this quoted service, in minor currency units. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining monetary minor-unit interpretation. |
| `redeemable` | `boolean` | 是 | Whether the selected wallet is eligible to pay for this service. |
| `reason` | `string` | 是 | Machine-readable eligibility or rejection reason for the quote. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the selected stored-value resource belongs to one store or a brand. |
| `issuerName` | `string,null` | 是 | Issuer display name; null when no issuer is selected. |
| `expiresAt` | `string` | 是 | Server expiry timestamp after which the reference or confirmation must be refreshed. |


#### POST `/biz/stored-value/consumptions/resolve`

Resolve exact original preview without expired references　🔒

**入参**

请求体：[`SvConsumptionCreate`](#svconsumptioncreate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `customerRef` | `string` | 是 | Server-issued selected-customer reference authorizing this operation. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `accountRef` | `string` | 是 | Opaque account selection reference bound to the selected customer and issuer. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | Sellable service SKU identifier selected for consumption. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |

**出参**（`data`）

类型：[`SvConsumptionResolution`](#svconsumptionresolution)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the original idempotent consumption preview has been found. |
| `service` | [`SvServiceView`](#svserviceview) \| `null` | 是 | Original stored-value service view; null when the operation has not produced a service. |


#### GET `/biz/stored-value/context`

储值上下文　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvContext`](#svcontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |
| `timeZone` | `string` | 是 | IANA time zone used for business-date filtering and activity scheduling. |


#### GET `/biz/stored-value/customer-candidates`

查找可办理储值的会员　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |
| `phone` | query | `string` | 否 | — |
| `keyword` | query | `string` | 否 | 搜索关键词 |

**出参**（`data`）

类型：`object`（见下）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvCandidate`](#svcandidate)\[\] | 是 | — |
| `total` | `integer` | 是 | — |
| `page` | `integer` | 是 | — |
| `size` | `integer` | 是 | — |


#### POST `/biz/stored-value/customer-selections`

选用储值顾客　🔒

**入参**

请求体：[`SvSelectCustomerReq`](#svselectcustomerreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `source` | [`SvSelectionSource`](#svselectionsource) | 是 | Member or existing-account selection source to resolve into a temporary customer reference. |

**出参**（`data`）

类型：[`SvSelectedCustomer`](#svselectedcustomer)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `customerRef` | `string` | 是 | Server-issued selected-customer reference; expires and must be reselected when stale. |
| `expiresAt` | `string` | 是 | Expiry time of the server-issued selection or preview. |
| `pendingScope` | `string` | 否 | Membership scope that still requires confirmation before recharge. |
| `sourceStoreNo` | `string,null` | 否 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string,null` | 否 | Display name of the store from which the customer relationship originated. |
| `memberNo` | `string,null` | 否 | Member identifier; null when the candidate only has an existing account. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `account` | `object`（见下） \| `null` | 是 | Selected stored-value account summary; null when no account exists. |


#### GET `/biz/stored-value/governance-capability`

储值管控能力　🔒

**入参**：无

**出参**（`data`）

类型：[`SvGovernanceCapability`](#svgovernancecapability)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Capability protocol version supported by the current server. |
| `enabled` | `boolean` | 是 | Whether this feature or preset is enabled in the current deployment. |


#### POST `/biz/stored-value/issuer/configuration-versions`

保存发行配置版本　🔒

**入参**

请求体：[`IssuerVersionReq`](#issuerversionreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |
| `issuerNo` | `string` | 是 | Issuer receiving the new configuration version. |

**出参**（`data`）

类型：[`IssuerView`](#issuerview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `issuerVersionNo` | `string` | 是 | Immutable issuer-configuration version used by subsequent operations. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |


#### POST `/biz/stored-value/plan-recharges`

按方案办理储值　🔒

**入参**

请求体：[`SvRechargeCreate`](#svrechargecreate)

_无字段_

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### GET `/biz/stored-value/plan-recharges/{rechargeNo}`

独立储值进度　🔒

**入参**：无

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stored-value/plan-recharges/{rechargeNo}/cancel`

取消未收款储值　🔒

**入参**

请求体：[`SvCancelReq`](#svcancelreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `reason` | `string` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stored-value/plan-recharges/{rechargeNo}/receive`

确认储值收款　🔒

**入参**

请求体：[`SvReceive`](#svreceive)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `receiptNo` | `string` | 是 | Operator-provided collection evidence reference used to confirm the same receipt. |
| `confirmationNote` | `string` | 是 | Operator's evidence note for the offline collection confirmation. |

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stored-value/plan-recharges/{rechargeNo}/submit`

提交储值实收　🔒

**入参**

请求体：[`SvReceipt`](#svreceipt)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `actualAmountMinor` | `number` | 是 | Amount actually collected, in the currency's smallest unit. |
| `collectionMethod` | `CASH` \| `TRANSFER` | 是 | Offline collection method: cash or bank transfer. |
| `receiptNo` | `string` | 是 | Operator-provided collection evidence reference used to confirm the same receipt. |

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### GET `/biz/stored-value/plans`

门店储值方案　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvPlanPage`](#svplanpage)

_无字段_


#### POST `/biz/stored-value/plans`

创建门店储值方案　🔒

**入参**

请求体：[`SvPlanCreate`](#svplancreate)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |

**出参**（`data`）

类型：[`SvPlan`](#svplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planNo` | `string` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |
| `totalAmountMinor` | `number` | 是 | Total recharge credit, equal to principal plus bonus, in minor currency units. |
| `status` | `ACTIVE` \| `INACTIVE` | 是 | Current server-owned lifecycle state of this resource. |
| `createdAt` | `string` | 是 | Resource creation time returned by the server. |
| `updatedAt` | `string,null` | 是 | Time the resource was last updated; null when it has never changed. |


#### GET `/biz/stored-value/plans/{planNo}`

储值方案详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvPlan`](#svplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planNo` | `string` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |
| `totalAmountMinor` | `number` | 是 | Total recharge credit, equal to principal plus bonus, in minor currency units. |
| `status` | `ACTIVE` \| `INACTIVE` | 是 | Current server-owned lifecycle state of this resource. |
| `createdAt` | `string` | 是 | Resource creation time returned by the server. |
| `updatedAt` | `string,null` | 是 | Time the resource was last updated; null when it has never changed. |


#### PUT `/biz/stored-value/plans/{planNo}/status`

启停门店储值方案　🔒

**入参**

请求体：[`SvPlanStatusReq`](#svplanstatusreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvPlan`](#svplan)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planNo` | `string` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |
| `totalAmountMinor` | `number` | 是 | Total recharge credit, equal to principal plus bonus, in minor currency units. |
| `status` | `ACTIVE` \| `INACTIVE` | 是 | Current server-owned lifecycle state of this resource. |
| `createdAt` | `string` | 是 | Resource creation time returned by the server. |
| `updatedAt` | `string,null` | 是 | Time the resource was last updated; null when it has never changed. |


### stores

#### GET `/biz/stores/{no}/stored-value/store-summary`

mSvStoreSummary　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |
| `activityNo` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvSummary`](#svsummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `scopeType` | `string` | 是 | Reported stored-value resource scope, such as STORE or BRAND. |
| `name` | `string` | 是 | Display name of the stored-value resource represented by this row. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `period` | `object`（见下） | 是 | Report interval with an inclusive from instant and an exclusive to instant. |
| `asOf` | `string` | 是 | ISO instant at which this report snapshot was computed. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `openingMinor` | `number` | 是 | Stored-value balance at the start of the report period, in minor currency units. |
| `creditedPaidMinor` | `number` | 是 | Recharge principal credited during the period, in minor currency units. |
| `creditedBonusMinor` | `number` | 是 | Recharge bonus credited during the period, in minor currency units. |
| `consumedMinor` | `number` | 是 | Stored-value amount consumed during the period, in minor currency units. |
| `reversedMinor` | `number` | 是 | Previously consumed amount restored by reversals during the period, in minor currency units. |
| `closingMinor` | `number` | 是 | Stored-value balance at period end: opening plus credits and reversals minus consumption, in minor units. |
| `heldMinor` | `number` | 是 | Stored-value amount reserved by unfinished operations, in minor currency units. |
| `rechargeCount` | `number` | 是 | Number of recharge operations included in this report row. |
| `usageCount` | `number` | 是 | Number of stored-value consumption operations included in this report row. |
| `customerCount` | `number` | 是 | Number of customers represented in this report row. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |

`period` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string` | 是 | — |
| `to` | `string` | 是 | — |


#### GET `/biz/stores/{s}/operating-context`

门店组织上下文　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `s` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`OperatingContext`](#operatingcontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `brand` | `object`（见下） \| `null` | 是 | Current effective brand binding; null for an unbranded store. |
| `actions` | `string`\[\] | 是 | Actions currently permitted by the server for this resource. |
| `pendingChange` | `object`（见下） \| `null` | 否 | Unfinished store/brand binding change; null when none exists. |


#### POST `/biz/stores/{store}/members`

在当前品牌或门店录入会员　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |

请求体：[`ScopeMemberCreateReq`](#scopemembercreatereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | Customer phone number submitted for server-authorized member lookup. |
| `remark` | `string` | 否 | Operator-supplied audit note explaining the submitted operation. |
| `tagNos` | `string`\[\] | 否 | Member tag identifiers applied when recording the selected customer. |

**出参**（`data`）

类型：[`ScopeMemberSummary`](#scopemembersummary)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeMemberNo` | `string` | 是 | Membership identifier within the authorized operating scope. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `sourceStoreNo` | `string` | 是 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string` | 是 | Display name of the store from which the customer relationship originated. |
| `remark` | `string,null` | 是 | Operator-supplied audit note explaining the submitted operation. |


#### GET `/biz/stores/{store}/stored-value/activities`

门店储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `status` | query | `string` | 否 | 状态筛选，取值见对应枚举 |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvGovernanceActivitiesPage`](#svgovernanceactivitiespage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvActivity`](#svactivity)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |


#### POST `/biz/stores/{store}/stored-value/activities`

保存储值活动草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |

请求体：[`SvGovernanceDraft`](#svgovernancedraft)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### GET `/biz/stores/{store}/stored-value/activities/{no}`

储值活动详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceDetail`](#svgovernancedetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activity` | [`SvActivity`](#svactivity) | 是 | Stored-value activity and its current versioned definition. |
| `submission` | [`SvSubmission`](#svsubmission) \| `null` | 是 | Durable activity submission state; null before any submission. |


#### POST `/biz/stores/{store}/stored-value/activities/{no}/checks`

检查储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivityCheck`](#svactivitycheck)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policy` | [`SvEffectivePolicy`](#sveffectivepolicy) | 是 | Resolved effective governance policy used by the activity validation. |
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |


#### POST `/biz/stores/{store}/stored-value/activities/{no}/copies`

复制储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### PUT `/biz/stores/{store}/stored-value/activities/{no}/draft`

修订储值活动草稿　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceDraft`](#svgovernancedraft)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvActivity`](#svactivity)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |


#### POST `/biz/stores/{store}/stored-value/activities/{no}/stop-issuance`

停止新发行　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvSubmission`](#svsubmission)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `state` | `string` | 是 | Current processing projection for the submitted business operation. |
| `releaseNo` | `string,null` | 是 | Durable publication-release identifier; null before preparation. |
| `releaseHash` | `string,null` | 是 | Hash of the published release; null before release preparation completes. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `approvalNo` | `string,null` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `activityVersionNo` | `string,null` | 是 | Published activity-version identifier; null until publication completes. |


#### POST `/biz/stores/{store}/stored-value/activities/{no}/submissions`

提交储值活动　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `no` | path | `string` | 是 | 该资源的业务单号 |

请求体：[`SvGovernanceCommand`](#svgovernancecommand)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

**出参**（`data`）

类型：[`SvSubmission`](#svsubmission)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `state` | `string` | 是 | Current processing projection for the submitted business operation. |
| `releaseNo` | `string,null` | 是 | Durable publication-release identifier; null before preparation. |
| `releaseHash` | `string,null` | 是 | Hash of the published release; null before release preparation completes. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `approvalNo` | `string,null` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `activityVersionNo` | `string,null` | 是 | Published activity-version identifier; null until publication completes. |


#### GET `/biz/stores/{store}/stored-value/activity-context`

储值活动门店市场上下文　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `intent` | query | `READ` \| `MANAGE` | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceContext`](#svgovernancecontext)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |
| `timeZone` | `string` | 是 | IANA time zone used for business-date filtering and activity scheduling. |
| `canManage` | `boolean` | 是 | Whether the current operator may change this governance resource. |
| `canPublish` | `boolean` | 是 | Whether the operator may publish activities under this effective policy. |


#### GET `/biz/stores/{store}/stored-value/activity-presets`

可用储值活动类型　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `page` | query | `number` | 否 | 页码，从 1 起 |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvGovernancePresetsPage`](#svgovernancepresetspage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvGovernancePreset`](#svgovernancepreset)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |


#### GET `/biz/stores/{store}/stored-value/activity-schedules`

按门店时区换算活动日期　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |
| `startDate` | query | `string` | 是 | — |
| `endDate` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvGovernanceSchedule`](#svgovernanceschedule)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `startAt` | `string` | 是 | Start of the configured activity window as a server timestamp. |
| `endAt` | `string` | 是 | End of the configured activity window as a server timestamp. |
| `zone` | `string` | 是 | IANA time zone used to interpret the activity schedule. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |


#### GET `/biz/stores/{store}/stored-value/customer-candidates`

品牌或单店会员候选　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `keyword` | query | `string` | 否 | 搜索关键词 |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`ScopeCandidatePage`](#scopecandidatepage)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ScopeMemberCandidate`](#scopemembercandidate)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `identityConflictCount` | `number` | 是 | Number of candidate identities that require manual conflict resolution. |


#### POST `/biz/stores/{store}/stored-value/customer-selections`

识别当前运营范围会员　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |

请求体：[`ScopeSelectCustomerReq`](#scopeselectcustomerreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`ScopeSelectionSource`](#scopeselectionsource) | 是 | Member or existing-account selection source to resolve into a temporary customer reference. |

**出参**（`data`）

类型：[`ScopeSelectedCustomer`](#scopeselectedcustomer)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `selection` | [`SvSelectedCustomer`](#svselectedcustomer) | 是 | Server-issued selected-customer data and its expiry. |
| `sourceStoreNo` | `string,null` | 是 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string,null` | 是 | Display name of the store from which the customer relationship originated. |


#### GET `/biz/stores/{store}/stored-value/effective-policy`

门店有效策略　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `store` | path | `string` | 是 | — |
| `managementNo` | query | `string` | 是 | — |
| `currency` | query | [`CurrencyCode`](#currencycode) | 是 | — |

**出参**（`data`）

类型：[`SvEffectivePolicy`](#sveffectivepolicy)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scope` | `object`（见下） | 是 | Tenant, management space, store, brand and currency used to resolve this effective policy. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `sources` | [`SvPolicyVersion`](#svpolicyversion)\[\] | 是 | Policy versions contributing to the resolved effective policy. |
| `hash` | `string` | 是 | Hash of the resolved effective policy and its authority sources. |
| `configured` | `boolean` | 是 | Whether an explicit effective policy has been configured. |

`scope` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tenantNo` | `string` | 是 | Tenant namespace attached by the server to this policy snapshot. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `brandNo` | `string,null` | 是 | Brand identifier; null when the scope has no brand binding. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `storeRevision` | `number` | 是 | Store revision included in the effective-policy snapshot. |


#### GET `/biz/stores/{storeNo}/appointment-slots`

预约时段列表　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`AppointmentSlot`](#appointmentslot)\[\]


#### POST `/biz/stores/{storeNo}/appointment-slots`

开预约时段　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`AppointmentSlot`](#appointmentslot)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `slotNo` | `string` | 是 | 时段号。**下单占的是它** |
| `storeNo` | `string` | 是 | 门店号 |
| `startAt` | `number` | 是 | 开始时刻（毫秒） |
| `endAt` | `number` | 是 | 结束时刻（毫秒） |
| `capacity` | `number` | 是 | 这一档能约几个人 |
| `booked` | `number` | 是 | 已约人数 |
| `remaining` | `number` | 是 | 还能核几次 |
| `status` | [`SlotStatus`](#slotstatus) | 是 | OPEN 可约 / CLOSED 停约。停约**不删行也不赶人** |


#### GET `/biz/stores/{storeNo}/entitlements`

门店权益及来源时间片　🔒

**入参**：无

**出参**（`data`）

类型：[`MallStoreRights`](#mallstorerights)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `items` | `object`（见下）\[\] | 是 | 门店权益及按来源划分的有效区间。 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entitlementCode` | `string` | 是 | — |
| `slices` | `object`（见下）\[\] | 是 | — |

`items[].slices[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `sourceNo` | `string` | 是 | — |
| `startsAt` | `number` | 是 | — |
| `endsAt` | `number,null` | 是 | — |


#### GET `/biz/stores/{storeNo}/features`

门店功能的当前可用状态　🔒

**入参**：无

**出参**（`data`）

类型：[`MallStoreFeatures`](#mallstorefeatures)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `features` | `object`（见下）\[\] | 是 | 门店功能可用性列表。 |

`features[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `featureCode` | `string` | 是 | — |
| `entitlementCode` | `string` | 是 | — |
| `canUse` | `boolean` | 是 | — |


#### GET `/biz/stores/{storeNo}/fulfillment/{channel}/impact`

关掉这一路会影响的在售商品　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `channel` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`FulfillmentImpactItem`](#fulfillmentimpactitem)\[\]


#### POST `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`

平台商城：申报已转账　🔒

**入参**

请求体：[`MallOfflineClaimRequest`](#mallofflineclaimrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `claimNo` | `string` | 是 | 申报号（端上生成，同号重放幂等；被拒后用新号重报） |
| `declaredAmount` | [`MallMoney`](#mallmoney) | 是 | 申报金额，取指引里的应转账金额 |
| `declaredPaidAt` | `string` | 是 | 转账时间（ISO） |
| `bankReference` | `string` | 是 | 转账备注 / 流水号 / 账号末几位 —— 运营对账用 |
| `evidenceKeys` | `string`\[\] | 是 | 1–10 张已上传凭证的 assetKey |

**出参**（`data`）

类型：[`MallOfflineClaim`](#mallofflineclaim)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reviewNote` | `string,null` | 否 | 运营审核付款申报时给出的说明。 |
| `claimNo` | `string` | 是 | 申报号 |
| `status` | [`MallOfflineClaimStatus`](#mallofflineclaimstatus) | 是 | 申报状态 |
| `declaredAmount` | [`MallMoney`](#mallmoney) | 是 | 申报金额 |
| `declaredPaidAt` | `string` | 是 | 申报的转账时间（ISO） |
| `submittedAt` | `string` | 是 | 提交时间（ISO） |
| `bankReference` | `string` | 是 | 申报时填的转账备注 |
| `evidenceKeys` | `string`\[\] | 是 | 申报时附的凭证 assetKey |


#### GET `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/claims`

平台商城：本单的付款申报　🔒

**入参**：无

**出参**（`data`）

类型：[`MallOfflineClaim`](#mallofflineclaim)\[\]


#### POST `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence`

平台商城：预留一个转账凭证位　🔒

**入参**：无

**出参**（`data`）

类型：[`MallEvidenceTicket`](#mallevidenceticket)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `assetKey` | `string` | 是 | 资产键；随后按它上传字节、在申报里引用 |
| `purpose` | `string` | 是 | 用途（商家侧固定 BUYER_RECEIPT） |


#### POST `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/evidence/content`

平台商城：上传转账凭证图片　🔒

**入参**：无

**出参**（`data`）

类型：[`MallEvidenceUploaded`](#mallevidenceuploaded)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `assetKey` | `string` | 是 | 资产键 |


#### POST `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`

平台商城：发出付款指引（幂等）　🔒

**入参**：无

**出参**（`data`）

类型：[`MallOfflineInstructions`](#mallofflineinstructions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | `string` | 否 | 该付款指引使用的线下收款方式 |
| `orderNo` | `string` | 是 | 订单号 |
| `payable` | [`MallMoney`](#mallmoney) | 是 | 应转账金额 |
| `paymentDueAt` | `string` | 是 | 付款截止（ISO 时间） |
| `profileNo` | `string` | 是 | 收款档案号 |
| `profileVersion` | `number` | 是 | 收款档案版本 |
| `instructions` | [`Record_string_string`](#record_string_string) | 是 | 收款信息：bankCode / bankAccount / accountName |


#### GET `/biz/stores/{storeNo}/mall/offline/orders/{orderNo}/instructions`

平台商城：查看付款指引　🔒

**入参**：无

**出参**（`data`）

类型：[`MallOfflineInstructions`](#mallofflineinstructions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | `string` | 否 | 该付款指引使用的线下收款方式 |
| `orderNo` | `string` | 是 | 订单号 |
| `payable` | [`MallMoney`](#mallmoney) | 是 | 应转账金额 |
| `paymentDueAt` | `string` | 是 | 付款截止（ISO 时间） |
| `profileNo` | `string` | 是 | 收款档案号 |
| `profileVersion` | `number` | 是 | 收款档案版本 |
| `instructions` | [`Record_string_string`](#record_string_string) | 是 | 收款信息：bankCode / bankAccount / accountName |


#### POST `/biz/stores/{storeNo}/mall/offline/quotes`

平台商城：线下转账报价　🔒

**入参**

请求体：[`MallQuoteRequest`](#mallquoterequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | [`MallCollectionMethod`](#mallcollectionmethod) | 否 | 此 SKU 提供的线下收款方式；旧调用默认银行转账。 |
| `lines` | [`MallQuoteLine`](#mallquoteline)\[\] | 是 | 报价行；首期一单一个 SKU |
| `currency` | `string` | 是 | 币种，取本店结算币种 |

**出参**（`data`）

类型：[`MallQuote`](#mallquote)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 否 | 报价号；下单时带上 |
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `total` | [`MallMoney`](#mallmoney) | 否 | 商品总额 |
| `credit` | [`MallMoney`](#mallmoney) | 否 | 抵扣 |
| `payable` | [`MallMoney`](#mallmoney) | 否 | 应付现金 |
| `components` | [`MallQuoteComponent`](#mallquotecomponent)\[\] | 否 | 组件 |
| `expiresAt` | `string` | 否 | 过期时间（ISO） |


#### POST `/biz/stores/{storeNo}/mall/offline/upgrade-quotes`

平台商城：线下套餐升级报价　🔒

**入参**

请求体：[`MallUpgradeQuoteRequest`](#mallupgradequoterequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | [`MallCollectionMethod`](#mallcollectionmethod) | 否 | 冻结升级报价使用的线下收款方式。 |
| `targetPlanVersionNo` | `string` | 是 | 已选 SKU 的套餐方案版本 |
| `targetSkuVersionNo` | `string` | 是 | 门店选中的已发布 SKU 版本 |
| `operationNo` | `string` | 是 | 本次升级报价请求号 |
| `expectedEntitlementVersion` | `number` | 是 | 门店当前权益版本，用于防止按过期权益折算 |
| `currency` | `string` | 是 | 报价币种 |

**出参**（`data`）

类型：[`MallQuote`](#mallquote)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 否 | 报价号；下单时带上 |
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `total` | [`MallMoney`](#mallmoney) | 否 | 商品总额 |
| `credit` | [`MallMoney`](#mallmoney) | 否 | 抵扣 |
| `payable` | [`MallMoney`](#mallmoney) | 否 | 应付现金 |
| `components` | [`MallQuoteComponent`](#mallquotecomponent)\[\] | 否 | 组件 |
| `expiresAt` | `string` | 否 | 过期时间（ISO） |


#### POST `/biz/stores/{storeNo}/mall/orders`

平台商城：按报价下单　🔒

**入参**

请求体：[`MallPlaceRequest`](#mallplacerequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 是 | 报价号 |
| `idempotencyKey` | `string` | 是 | 幂等键；同一次确认重复提交只下一单 |
| `shippingAddress` | [`MallShippingAddress`](#mallshippingaddress) \| `null` | 是 | 收货地址；纯数字订单为 null |

**出参**（`data`）

类型：[`MallOrder`](#mallorder)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 否 | 订单号 |
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `status` | [`MallOrderStatus`](#mallorderstatus) | 否 | 总状态 |
| `payable` | [`MallMoney`](#mallmoney) | 否 | 应付 |
| `components` | [`MallQuoteComponent`](#mallquotecomponent)\[\] | 否 | 组件 |
| `createdAt` | `string` | 否 | 下单时间（ISO） |


#### GET `/biz/stores/{storeNo}/mall/orders`

平台商城：本店的商城订单　🔒

**入参**：无

**出参**（`data`）

类型：[`MallOrderSummary`](#mallordersummary)\[\]


#### GET `/biz/stores/{storeNo}/mall/orders/{orderNo}`

平台商城：订单详情　🔒

**入参**：无

**出参**（`data`）

类型：[`MallOrderDetail`](#mallorderdetail)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `hardwareItems` | `object`（见下）\[\] | 否 | 原订单的硬件组件、SKU 和数量 |
| `deliveredSources` | `object`（见下）\[\] | 否 | 订单已交付的权益周期、权益代码和状态 |
| `refunds` | [`MallRefundResult`](#mallrefundresult)\[\] | 否 | 关联原订单的退款记录 |
| `lines` | `object`（见下）\[\] | 否 | 按购买时版本冻结的商品明细 |
| `summary` | [`MallOrderSummary`](#mallordersummary) | 否 | 概览与三维状态 |
| `quote` | [`MallQuote`](#mallquote) | 否 | 冻结报价 |
| `shippingAddress` | [`MallShippingAddress`](#mallshippingaddress) \| `null` | 否 | 收货地址 |
| `shipments` | [`MallShipment`](#mallshipment)\[\] | 否 | 硬件发货 |

`hardwareItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `hardwareSkuNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

`deliveredSources[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `periodNo` | `string` | 是 | — |
| `planVersionNo` | `string` | 否 | — |
| `entitlementCodes` | `string`\[\] | 是 | — |
| `lifecycle` | `string` | 是 | — |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `productNo` | `string` | 是 | — |
| `skuNo` | `string` | 是 | — |
| `skuVersionNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |


#### POST `/biz/stores/{storeNo}/mall/orders/{orderNo}/refund-previews`

平台商城：组件退款预览　🔒

**入参**

请求体：[`MallRefundSelection`](#mallrefundselection)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 是 | 本次退款涉及的已交付权益周期编号 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

**出参**（`data`）

类型：[`MallRefundPreview`](#mallrefundpreview)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cashLimit` | [`MallMoney`](#mallmoney) | 是 | 所选组件可退的最高现金金额 |


#### POST `/biz/stores/{storeNo}/mall/orders/{orderNo}/refunds`

平台商城：申请组件退款　🔒

**入参**

请求体：[`MallRefundRequest`](#mallrefundrequest)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 是 | 本次退款涉及的已交付权益周期编号 |
| `reason` | `string` | 是 | 申请退款的原因 |
| `cashAmount` | [`MallMoney`](#mallmoney) | 是 | 本次申请退还的现金金额 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

**出参**（`data`）

类型：[`MallRefundResult`](#mallrefundresult)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `reviewStatus` | `string` | 是 | 运营对本次申请的审核状态 |
| `status` | `string` | 是 | 本次退款的资金处理状态 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 否 | 本次退款涉及的已交付权益周期编号 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |


#### GET `/biz/stores/{storeNo}/mall/products`

平台商城：本店可买的商品　🔒

**入参**：无

**出参**（`data`）

类型：[`MallStorefront`](#mallstorefront)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `businessTypeCode` | `string` | 否 | 门店经营类型 |
| `currency` | `string` | 否 | 本店结算币种；报价按它 |
| `catalogVersion` | `number` | 否 | 目录版本 |
| `canProcure` | `boolean` | 否 | 当前账号能不能为本店采购 |
| `products` | [`MallStorefrontProduct`](#mallstorefrontproduct)\[\] | 否 | 商品 |


#### GET `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/accounts`

Separate local and brand wallets　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `customerRef` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`SvWallet`](#svwallet)\[\]


#### GET `/biz/stores/{storeNo}/stored-value/customer-selections/{customerRef}/records`

Current store records of selected wallet　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `customerRef` | path | `string` | 是 | — |
| `issuerRef` | query | `string` | 是 | — |
| `accountRef` | query | `string` | 是 | — |
| `type` | query | `ALL` \| `RECHARGE` \| `REDEMPTION` \| `REFUND` | 是 | 类型筛选，取值见对应枚举 |
| `startDate` | query | `string` | 否 | — |
| `endDate` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvRecordPage`](#svrecordpage)

_无字段_


#### GET `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}`

查询本店原储值进度　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `rechargeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stores/{storeNo}/stored-value/issuer-recharges/{rechargeNo}/cancel`

取消本店未收款储值　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `rechargeNo` | path | `string` | 是 | — |

请求体：[`SvCancelReq`](#svcancelreq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `reason` | `string` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stores/{storeNo}/stored-value/issuer-recharges/cancel-create`

取消未明确创建的原充值命令　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

请求体：[`SvRechargeCreate`](#svrechargecreate)

_无字段_

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stores/{storeNo}/stored-value/issuer-recharges/confirm-offline`

确认商家线下储值　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

请求体：[`SvRechargeCreate`](#svrechargecreate)

_无字段_

**出参**（`data`）

类型：[`SvProgress`](#svprogress)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |


#### POST `/biz/stores/{storeNo}/stored-value/issuer-recharges/resolve`

查询原充值创建结果　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

请求体：[`SvRechargeCreate`](#svrechargecreate)

_无字段_

**出参**（`data`）

类型：[`SvRechargeResolve`](#svrechargeresolve)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the original idempotent recharge creation command has been resolved. |
| `recharge` | [`SvProgress`](#svprogress) \| `null` | 是 | Original recharge result; null while no durable creation result exists. |


#### GET `/biz/stores/{storeNo}/stored-value/issuer-records`

门店储值收支　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `storeNo` | query | `string` | 是 | — |
| `type` | query | `ALL` \| `RECHARGE` \| `REDEMPTION` \| `REFUND` | 是 | 类型筛选，取值见对应枚举 |
| `startDate` | query | `string` | 否 | — |
| `endDate` | query | `string` | 否 | — |
| `accountRef` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvRecordPage`](#svrecordpage)

_无字段_


#### GET `/biz/stores/{storeNo}/stored-value/issuer-records/{recordNo}`

储值收支详情　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `storeNo` | query | `string` | 是 | — |

**出参**（`data`）

类型：[`SvRecord`](#svrecord)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string,null` | 否 | Original fully stored-value-funded service order on an eligible redemption detail. |
| `refundStatus` | `REFUND_PENDING` \| `REFUNDED` \| `null` | 否 | Durable return progress on the original redemption. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `voucherDocumentNo` | `string,null` | 否 | Human-facing accounting voucher number; absent for historical unmapped vouchers. |
| `recordNo` | `string` | 是 | Internal stored-value record reference; use documentNo for human display. |
| `maskedName` | `string` | 是 | Customer name masked for the current operator's access level. |
| `maskedPhone` | `string` | 是 | Customer phone number masked for the current operator's access level. |
| `type` | `RECHARGE` \| `REDEMPTION` \| `REFUND` | 是 | Record, target or calculation classification used to interpret this object. |
| `title` | `string` | 是 | Human-readable title of the stored-value business record. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `storeName` | `string` | 是 | Store display name captured for the record or selection. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `signedAmountMinor` | `number` | 是 | Signed change in stored-value balance, in minor currency units. |
| `balanceAfterMinor` | `number` | 是 | Account balance after this record, in minor currency units. |
| `occurredAt` | `string` | 是 | Time the server recorded the business operation. |
| `businessNo` | `string` | 是 | Business operation identifier associated with this stored-value record. |
| `planNo` | `string,null` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string,null` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number,null` | 是 | Gifted stored-value amount, in minor currency units. |


#### GET `/biz/stores/{storeNo}/stored-value/issuers`

门店可用发行方　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |

**出参**（`data`）

类型：[`StoreIssuerOptions`](#storeissueroptions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `legacyMode` | `boolean` | 是 | Whether this store still uses the compatibility issuer arrangement. |
| `issuers` | [`StoreIssuerOption`](#storeissueroption)\[\] | 是 | Issuer options applicable to the current store. |


#### GET `/biz/stores/{storeNo}/stored-value/recharge-options`

会员可用储值方案　🔒

**入参**

| 参数 | 位置 | 类型 | 必填 | 说明 |
|---|---|---|:---:|---|
| `storeNo` | path | `string` | 是 | — |
| `customerRef` | query | `string` | 是 | — |
| `scopeType` | query | `string` | 否 | — |
| `cursor` | query | `string` | 否 | — |
| `size` | query | `number` | 否 | 每页条数 |

**出参**（`data`）

类型：[`SvIssuerRechargeOptions`](#svissuerrechargeoptions)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerOptions` | [`StoreIssuerOptions`](#storeissueroptions) | 是 | Issuer choices and their current recharge/redemption availability. |
| `plans` | [`SvPlanPage`](#svplanpage) | 是 | Recharge plans available for the selected store and customer. |


#### GET `/biz/stores/{storeNo}/subscription`

平台商城：查询本店订阅版本　🔒

**入参**：无

**出参**（`data`）

类型：[`MallSubscriptionVersion`](#mallsubscriptionversion)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `free` | [`MallPlanSource`](#mallplansource) \| `null` | 否 | 门店已有的免费方案来源。 |
| `currentPlan` | [`MallPlanSource`](#mallplansource) \| `null` | 否 | 门店当前生效的付费方案来源。 |
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `entitlementVersion` | `number,null` | 是 | 升级报价使用的当前权益版本 |


#### GET `/biz/stores/mine`

我能进的所有门店（按证照分组）　🔒

**入参**：无

**出参**（`data`）

类型：[`EntityStores`](#entitystores)\[\]


### upload

#### POST `/biz/upload/image`

上传商品图　🔒

**入参**

请求体：[`UploadImageReq`](#uploadimagereq)

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tempPath` | `string` | 是 | 端上的临时文件路径。真实实现走 multipart，这里是 mock 与 H5 的折中 |

**出参**（`data`）

类型：`object`


---

## 数据模型

### ActivityChoice

顾客对某家店活动的选择：活动号，或 `ACTIVITY_NONE`（不参加）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 商家号 |
| `storeNo` | `string,null` | 否 | 这一组的门店（ADR-031）；后端先按它认，没有再按商家号 |
| `activityNo` | `string` | 是 | 活动号，或 `ACTIVITY_NONE`（这家店不参加活动） |

### ActivityConflict

冲突提示：这件商品已经在另一个还在跑的活动里

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号 |
| `activityNo` | `string` | 是 | 活动号 |
| `activityName` | `string` | 是 | 活动名 |
| `benefitType` | `string` | 是 | 优惠方式 |

### ActivityRuleItem

自己组合的一行（原型 s11）：一个条件或一个优惠。条件全部满足才生效，优惠按顺序叠加。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | [`ActivityRuleKind`](#activityrulekind) | 是 | CONDITION / BENEFIT |
| `type` | `string` | 是 | 条件：AMOUNT 满金额 / QTY 满件数 / GOODS 指定商品；优惠：CUT 减 / PERCENT 打折 / POINTS 送积分 |
| `amountMinor` | `number,null` | 否 | AMOUNT 的门槛、CUT 的减额（最小货币单位） |
| `n` | `number,null` | 否 | QTY 的件数、POINTS 的分数 |
| `bp` | `number,null` | 否 | PERCENT 的折扣（万分比，8000 = 8 折） |
| `capMinor` | `number,null` | 否 | PERCENT 的封顶（最小货币单位），必填 |
| `goodsNos` | `string`\[\] \| `null` | 否 | GOODS 的商品 |

### ActivityRuleKind

自己组合一行的种类：条件（全部满足才生效）/ 优惠（按顺序叠加）

枚举取值：

- `CONDITION`
- `BENEFIT`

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

### AddStaffReq

加员工。提交手机号或邮箱。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `loginPhone` | `string` | 否 | 员工登录手机号，可用邮箱代替。 |
| `loginEmail` | `string` | 否 | 员工登录邮箱，由员工验证后绑定认证身份。 |
| `displayName` | `string` | 否 | 员工显示名。 |
| `employeeCode` | `string` | 否 | 公司内唯一的 4–8 位员工编号。 |
| `storeNo` | `string` | 否 | 有初始门店角色时同时提交门店和角色。 |
| `role` | [`StaffRole`](#staffrole) | 否 | 在所选门店授予的角色码。 |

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

### AppPlatform

App 平台（版本策略按它分行）。与后端 sys_app_version.platform 一致

枚举取值：

- `ANDROID`
- `IOS`

### AppVersionInfo

版本检查（`GET /common/app/version`，匿名）。该平台没配置时 `latest`/`minSupported` 为空串、 `notes` 为空数组、`storeUrl` 为 null —— 端上据此不提示。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `platform` | [`AppPlatform`](#appplatform) | 是 | 归一后的平台 |
| `latest` | `string` | 是 | 最新版；空串 = 不提示更新 |
| `minSupported` | `string` | 是 | 最低支持版；低于它的包写请求会收到 10426 CLIENT_UPGRADE_REQUIRED |
| `notes` | `string`\[\] | 是 | 按 Accept-Language 取的更新说明，没填回落繁中 |
| `storeUrl` | `string,null` | 是 | 商店地址（只会是 App Store 或 Google Play 的 https 地址） |
| `upgradeRequired` | `boolean,null` | 是 | 只在请求带了 build 时有值；端上应以它为准 |

### AppealReviewReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | 申诉理由。这是**唯一**能把差评送进平台裁决台的入口 |
| `images` | `string`\[\] | 否 | 举证图：聊天记录、物流截图 |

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

### AppointmentSlot

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `slotNo` | `string` | 是 | 时段号。**下单占的是它** |
| `storeNo` | `string` | 是 | 门店号 |
| `startAt` | `number` | 是 | 开始时刻（毫秒） |
| `endAt` | `number` | 是 | 结束时刻（毫秒） |
| `capacity` | `number` | 是 | 这一档能约几个人 |
| `booked` | `number` | 是 | 已约人数 |
| `remaining` | `number` | 是 | 还能核几次 |
| `status` | [`SlotStatus`](#slotstatus) | 是 | OPEN 可约 / CLOSED 停约。停约**不删行也不赶人** |

### AreaLevel

枚举取值：

- `COMMUNITY`
- `STREET`
- `DISTRICT`
- `CITY`
- `PROVINCE`
- `POLYGON`
- `UNLIMITED`

### AreaMode

枚举取值：

- `INCLUDE`
- `EXCLUDE`

### AreaStatus

枚举取值：

- `ACTIVE`
- `PENDING`

### ArrivalIssueKind

到货异常类型：缺件 / 破损。B 端到货登记时上报（ADR-005 履约链路）

枚举取值：

- `SHORTAGE`
- `DAMAGE`

### AudienceItem

一个受众项：活动、发券、发消息「发给谁」的最小单位。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | `ALL` 全部会员 · `LEVEL` 分层 · `TAG` 标签 · `SEGMENT` 人群 · `SOURCE` 首次来源 · `NON_MEMBER` 非本店会员（只在活动里） |
| `value` | `string` | 是 | 分层码 / 标签号 / 人群号 / 来源码；`ALL`、`NON_MEMBER` 为 `*`。**存号不存文本** —— 标签改名不该动到这里 |

### AudiencePreview

选人面板的试算：命中多少、收得到多少、收不到的为什么。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number,null` | 是 | 命中多少人（含收不到的）；数不出来时为 null |
| `reachable` | `number,null` | 是 | 其中收得到消息的；活动场景为 null |
| `skips` | `object`（见下）\[\] | 是 | 收不到的按原因分档：`LEAD` 手录未认领 · `BLOCKED` 已拉黑 · `OPT_OUT` 关了本店消息 · `NO_ACCOUNT` 还没注册 · `TOO_SOON` 最近刚收到过 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |

### AudienceRef

标签 / 人群被谁引用着：一个活动，或一批发券

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | `string` | 是 | `ACTIVITY` 活动 / `COUPON_ISSUE` 发券批次 |
| `refNo` | `string` | 是 | 活动号 / 发放批次号 |
| `name` | `string,null` | 否 | 活动名 / 券名 |
| `status` | `string,null` | 否 | 活动状态（`RUNNING` / `PAUSED` …）；发券批次为空 |
| `at` | `number,null` | 否 | 发放时刻；活动为空 |

### AuthCodeInfo

门槛码字典的一条：这个码要哪一类证、对应哪些类目。 `categoryNames` 由**应用层**拼（商家域不读商品域的类目，见 `CategoryUsagePort` 的说明）—— 商家看的是「食品经营许可证能解锁：肉禽蛋、乳制品、熟食卤味」， 而不是三个码。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | 码值 |
| `name` | `string` | 是 | 名称 |
| `requiredQualification` | `string,null` | 否 | 给人读的一句话，如「食品经营许可证」。空 = 这一类不需要证 |
| `qualType` | [`QualificationType`](#qualificationtype) \| `null` | 否 | 机器判的类型，与  {@link  QualificationType }  同值域。空 = 无需证件 |
| `categoryNames` | `string`\[\] | 是 | 这个码能解锁的类目名。**由应用层拼** —— 商家看的是「食品经营许可证能解锁：肉禽蛋、乳制品」，不是三个码 |

### BatchPeriod

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `periodNo` | `string` | 是 | 期号（`PD…`） |
| `activityNo` | `string` | 是 | 这一期属于哪个集单活动 |
| `activityName` | `string,null` | 否 | 活动名，列表上「09-18 · 每日鲜果」的后半段 |
| `periodDate` | `string` | 是 | 截单日 YYYY-MM-DD |
| `cutoffAt` | `number` | 是 | 截单时刻（毫秒）。商家提前截单后是那一刻 |
| `pickupDate` | `string` | 是 | 提货日 YYYY-MM-DD |
| `pickupFrom` | `string,null` | 否 | 提货日几点起 HH:mm |
| `status` | [`BatchPeriodStatus`](#batchperiodstatus) | 是 | 见  {@link  BatchPeriodStatus } |
| `qty` | `number` | 是 | 已付款且未退的份数 |
| `customers` | `number` | 是 | 下单人数（去重） |
| `amountMinor` | `number` | 是 | 已付款且未退的金额（分） |
| `minQty` | `number,null` | 否 | 起订量，空 = 不设 |
| `periodQuota` | `number,null` | 否 | 每期上限，空 = 不限 |
| `decideDeadline` | `number,null` | 否 | SHORT 时：过了这个点不处理就自动取消并退款 |

### BatchPeriodDetail

一期的详情：按商品、按自提点的份数（s20）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `period` | [`BatchPeriod`](#batchperiod) | 是 | 这一期本身（份数、人数、金额已现算） |
| `byGoods` | `object`（见下）\[\] | 是 | 按商品汇总的份数，只算已付款且未退的 —— 采购按它 |
| `byPickup` | `object`（见下）\[\] | 是 | 按自提点汇总的份数 —— 配送按它 |

`byGoods[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `qty` | `number` | 是 | — |

`byPickup[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string,null` | 是 | — |
| `pickupName` | `string,null` | 是 | — |
| `qty` | `number` | 是 | — |

### BatchPeriodStatus

集单一期的状态（与后端 `PmtPeriod` 常量同源）。 `OPEN` 收单中 / `SHORT` 未达起订量待处理 / `CONFIRMED` 已成 / `CANCELLED` 已取消

枚举取值：

- `OPEN`
- `SHORT`
- `CONFIRMED`
- `CANCELLED`

### BatchPurchaseLine

「去采购」：按 SKU 汇总，给进货单预填

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | SKU 号。进货单按它匹配库存物料 |
| `goodsNo` | `string` | 是 | 商品号 |
| `title` | `string` | 是 | 商品名 |
| `spec` | `string,null` | 否 | 规格，如「5 斤装」 |
| `qty` | `number` | 是 | 这一期要进的份数 |

### BatchTagResult

批量打标的试算 / 结果。**确认框上写的就是 `willChange`** ——「其中 5 人已有，实际新增 32 人」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number` | 是 | 圈到的人（只算本店的） |
| `alreadyInState` | `number` | 是 | 已经是目标状态的（打：本来就有；去：本来就没有），不重复计 |
| `willChange` | `number` | 是 | 实际会改的人数 |
| `skippedFull` | `number` | 是 | 标签已满（每人上限）而跳过的 |
| `applied` | `boolean` | 是 | false = 这只是试算，没有落库 |

### BizScope

我在**当前门店**能做什么（`GET /biz/context`）。B 端每次会话恢复与切门店后都要重取。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 是 | 当前用户所属的商家主体 |
| `currentStoreNo` | `string` | 是 | 当前选中的门店。 **切门店后要重新拉这个接口** —— 角色跟着门店走：同一个人可能在 A 店是店长、 B 店是店员，权限跟着变。不重拉的话，界面按上一家店的权限渲染。 |
| `owner` | `boolean` | 是 | 是不是老板（主体所有者）。老板不受门店角色限制 |
| `storeNos` | `string`\[\] | 是 | 我能管哪些门店。空 = 只能看当前这家 |
| `pickupNos` | `string`\[\] | 是 | 我能核销哪些自提点 |
| `groupNos` | `string`\[\] | 是 | 我发起了哪些团。**第三个作用域**，与门店 / 自提点正交 |
| `staffRoles` | [`StaffRole`](#staffrole) \| `string`\[\] | 是 | 我在**当前门店**持有的角色（可多个）。老板恒为 `["OWNER"]` |
| `staffRoleNames` | [`Record_string_string`](#record_string_string) | 否 | 当前门店角色码对应的商家自定义名称，仅供展示，鉴权使用 perms。 |
| `categoryCodes` | `string`\[\] | 否 | 主体已获批的经营类目码（如 `["FRESH_VEG"]`）。 **与门店货架是两件事**：这是平台批的证（能不能卖这一类）， 货架是商家自己摆的（店里怎么摆）。 |
| `userNo` | `string` | 否 | 登录用户号（手持 POS 统一登录，TDD-POS统一登录与角色权限 S-3） |
| `staffNo` | `string` | 否 | 员工号 = `mch_account_no`；属主也有。刷卡收款、退款、店长授权里的操作人都是它 |
| `displayName` | `string` | 否 | 显示名：员工姓名，取不到时用手机或邮箱 |
| `employeeCode` | `string,null` | 否 | 工号（商家自定）；没设时为 null |
| `pinEnabled` | `boolean` | 否 | 本主体是否开了收银 PIN（S-3b）；关着时 PIN 可以设但不用于锁屏 |
| `loginCode` | `string,null` | 否 | 当前门店的门店代码（8 位，员工门店代码登录用；19 号方案 A5） |
| `switches` | [`Record_string_boolean`](#record_string_boolean) | 否 | 平台开关里与商家侧有关的那几个（后端 `/biz/context` 下发）。 <p>`categoryGate`：类目资质校验**是否真的拦人**。 <p>此前这是 `b-app/src/shared/flags.ts` 里的编译期常量，运营改一次开关要重新 打包发版；更糟的是它与后端那份不同步时，症状是「点不动一个其实能按的按钮」 或者「点下去吃一句说不清缘由的报错」—— 两种都难查，因为界面与后端各自看起来都对。 <p>取不到时按 **false（不拦）** 处理：与后端默认值一致，且宁可放行也不要 凭一个拿不到的开关把商家挡在门外。 |
| `perms` | `string`\[\] | 是 | 这些角色合起来的权限码，**已取并集**（老板是 `["*"]`）。 端上照它裁剪入口，**不要自己按角色再推一遍** —— 两处各推一次迟早分岔， 而分岔的表现是「看得见但点了报错」。 |
| `actorNo` | `string` | 否 | 当前登录的操作人号，与外部记账 `recordedBy`、`history[].by` 等「谁做的」字段**同一个值** （店主是 C 端用户号，手机号登录的店员是店员账号号）。端上拿它比对显示「我」。 老后端不下发 → 当成不认识，显示「店內人員」。 |

### BookExpressReq

叫快递（`mBookExpress`）。重量公斤，0.1–30

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrier` | `string` | 是 | 微信 delivery_id |
| `weightKg` | `number` | 是 | 申报重量（公斤），0.1–30。快递员上门称重后以计费重量为准 |

### Brand

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the resource's management-scope bindings. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this brand. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `logo` | `string` | 否 | Brand logo URL; null clears the configured logo. |
| `storeCount` | `number` | 否 | Number of stores currently bound to this brand. |
| `createdAt` | `string` | 否 | Resource creation time returned by the server. |
| `updatedAt` | `string` | 否 | Time the resource was last updated; null when it has never changed. |
| `createdByLabel` | `string` | 否 | Display label of the operator who created the resource. |
| `updatedByLabel` | `string` | 否 | Display label of the operator who last updated the resource. |
| `actions` | `string`\[\] | 否 | Actions currently permitted by the server for this resource. |

### BrandChange

Result of a brand change: applied at once when checks pass (no approval step).

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string,null` | 是 | Identifier of the applied brand/store binding change; null when not applied. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `fromBrandNo` | `string` | 否 | Previous brand identifier; absent when the store was unbranded. |
| `toBrandNo` | `string` | 否 | Destination brand identifier; null removes the store's brand binding. |
| `bindingNo` | `string,null` | 否 | New binding created by the change; null when leaving or not applied. |
| `applied` | `boolean` | 是 | Whether the change has been applied to the store's current binding. |
| `admissionBasis` | `string,null` | 否 | Why the store was admitted to the chain (ENTITLEMENT or LEGACY); null when leaving. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |

### BrandImpact

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |
| `checkToken` | `string` | 是 | Server-issued token binding submission to the validated change preview. |
| `storeVersion` | `number` | 是 | Store revision validated by the impact check. |
| `bindingRevision` | `number` | 是 | Expected revision of the existing brand/store binding. |
| `fromRevision` | `number,null` | 是 | Revision of the source brand validated by the impact check. |
| `toRevision` | `number,null` | 是 | Scope revision of the destination brand validated by the impact check, or null when leaving a brand. |
| `admission` | `object`（见下） | 否 | Chain admission: joining a brand needs the store's END_CHAIN entitlement; basis is null when not admitted. |
| `nextAction` | `BUY` \| `null` | 否 | BUY when the store must purchase the chain entitlement in the mall first. |

`admission` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `required` | `string` | 是 | — |
| `basis` | `ENTITLEMENT` \| `LEGACY` \| `null` | 是 | — |
| `entitledUntil` | `number,null` | 是 | — |

### BusinessMode

门店经营模式。与后端 MchStore.SELF_OPERATED / THIRD_PARTY、ops-web 的 BusinessMode 同一套取值

枚举取值：

- `SELF_OPERATED`
- `THIRD_PARTY`

### CampaignDraft

新建/编辑活动的入参

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `campaignNo` | `string` | 否 | 活动单号。新建时不传，编辑时必传 |
| `type` | [`CampaignType`](#campaigntype) | 是 | 活动类型。**创建后不可改** —— 改类型等于换一套优惠语义，应当新建 |
| `name` | `string` | 是 | 活动名 |
| `startAt` | `number` | 是 | 生效开始时间 |
| `endAt` | `number` | 是 | 生效结束时间。须晚于 startAt |
| `thresholdMinor` | `number` | 否 | 门槛：满多少（最小货币单位）。COUPON / FULL_CUT 用 |
| `discountMinor` | `number` | 否 | 优惠额（最小货币单位）。COUPON / FULL_CUT 用 |
| `flashPriceMinor` | `number` | 否 | 活动价（最小货币单位）。FLASH 用 |
| `buyN` | `number` | 否 | 购买件数门槛 N。BUY_GIFT 用 |
| `giftM` | `number` | 否 | 赠送件数 M。BUY_GIFT 用 |
| `goodsNos` | `string`\[\] | 是 | 参与商品；空数组 = 全店 |
| `totalCount` | `number` | 否 | 发放总量。COUPON 用，不传表示不限量 |
| `storeNo` | `string` | 否 | 只对这家门店生效；不传 = 全主体。 **只有 FULL_CUT 接受它**（后端会拒 70005）。判据是活动在哪一刻生效： 满减在算价时生效，那时顾客已选好自提点；限时特价与买赠改的是商品页的展示， 而浏览商品时自提点还没选 —— 允许限定门店会让页面价与下单价打架。 |

### CampaignStatus

枚举取值：

- `DRAFT`
- `RUNNING`
- `PAUSED`
- `ENDED`

### CampaignType

商家营销活动。 为什么统一成一个 `MarketingCampaign` 而不是四张表：券、满减、限时特价、买赠 在数据上只差「触发条件 + 优惠方式」，各建一套的结果是四份几乎一样的增删改查， 以及四份互不知情的叠加规则 —— 而叠加恰恰是最容易算错的地方。

枚举取值：

- `COUPON`
- `FULL_CUT`
- `FLASH`
- `BUY_GIFT`

### CardSpec

卡券属性（CARD）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `faceValueMinor` | `number` | 否 | 储值卡面值（最小货币单位）；次卡为空 |
| `timesTotal` | `number` | 否 | 次卡总次数；储值卡为空 |
| `validDays` | `number` | 是 | 有效期天数 |

### Carrier

一家承运方（`CarrierVO`）。**归履约域维护，进销存只读**。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `carrier` | `string` | 是 | 编号，如 `SF`。**调拨单存的就是它** —— 跨库不能外键，所以存对方的业务键 |
| `name` | `string` | 是 | 名字。选中后要**一起回传**给发货接口：进销存读不了主库，快照只能由端上带过去 |

### Category

类目树节点（对齐后端 `CategoryVO`）。 <p>⚠️ **不要把它和 `CategoryType` 搞混** —— 那是五品类枚举 （NORMAL/FRESH/SERVICE/VIRTUAL/CARD），挂在商品上、由平台硬编码，决定履约与合规 （冷链、不发货、iOS 可售规则）。这里的类目树是运营可维护的数据，决定归类与经营准入。 两个维度正交，见 `docs/technical/类目树补齐方案.md`。 <p>这个类型此前声明了一个后端根本不返回的 `type` 字段，并写着「仅两级」—— 而后端一直是三级。没人用它，所以错了很久也没暴露。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | 类目单号 |
| `parentNo` | `string,null` | 否 | 上级类目单号。一级类目为空 |
| `level` | `number` | 是 | 1–3。**三级封顶** |
| `name` | `string` | 是 | 类目名（后端按 Accept-Language 下发已本地化文案） |
| `icon` | `string` | 否 | 类目图标 URL。运营没配就是空串，端上按占位渲染 |
| `template` | `string` | 否 | 该类目的**品类模板**：`STANDARD` / `FRESH` / `SERVICE` / `VOUCHER`。 <p><b>它就是「品类」，只是另一套码</b>（STANDARD↔NORMAL、VOUCHER↔CARD， 见 `TEMPLATE_TO_TYPE`）。选定类目即可推出品类 —— 让商家把同一件事填两遍， 唯一的产出是两者可能互相矛盾，而矛盾没有任何一处会拦。 |
| `requiredCode` | `string` | 否 | 经营这个类目要的授权码；**空 = 无门槛**。 <p>与 `BizScope.categoryCodes` 比对，端上就能在选之前说清楚「你还不能卖这一类」—— 不下发的话商家只能靠「选了、保存、被拒」这条路才知道， 而那句报错既说不出缺哪张证，也说不出去哪申请。 |
| `qualifications` | `string`\[\] | 否 | 人读的资质名，如「食品经营许可证」。展示用，判据是 `requiredCode` |
| `sort` | `number` | 是 | 同级内的展示顺序，小的在前。运营在后台拖动排序改的就是它 |
| `children` | [`Category`](#category)\[\] | 是 | 子类目。叶子是空数组而不是 undefined —— 端上少一次判空 |

### CategoryType

枚举取值：

- `NORMAL`
- `FRESH`
- `SERVICE`
- `VIRTUAL`
- `CARD`

### CertRecognition

证照识别结果，用来**预填**表单。与后端 `BizCertController.CertVO` 同形。 ⚠️ **认不出的字段一律 null，不猜。** 猜出来的值会被商家当成「系统读到的」 直接提交，比空着危险得多 —— 后端 `CertVisionPort.Cert` 的注释写的就是这条。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `recognized` | `boolean` | 是 | false = 模型没开或没认出来。**端上据此让他手填，不要弹错误** —— 识别是锦上添花，没识别出来只是少省一次手打。 少了这一位、只看字段是不是 null 的话，端上分不清 「模型说这张证上没有」与「压根没认」。 |
| `docType` | `string,null` | 是 | `BUSINESS_LICENSE` 营业执照 / `ID_CARD` 身份证 / `UNKNOWN` 认不出是什么证 |
| `side` | `string,null` | 是 | 身份证专用：`FRONT` 人像面 / `BACK` 国徽面。其余证件为 null |
| `name` | `string,null` | 是 | 执照上的名称，或身份证上的姓名。**不是「证件名称」那一栏** |
| `code` | `string,null` | 是 | 统一社会信用代码（执照）或身份证号。 **回给上传者本人是必要的**（他正要核对这一栏）， 但不要写进日志、不要转给第三方。 |
| `legalForm` | `string,null` | 是 | 执照类型：个体工商户 / 有限责任公司 …… |
| `person` | `string,null` | 是 | 法定代表人 / 经营者 |
| `address` | `string,null` | 是 | 住所、经营场所或住址 |
| `issuedAt` | `string,null` | 是 | 成立日期。`YYYY-MM-DD` |
| `validTo` | `string,null` | 是 | 有效期止。`YYYY-MM-DD`，或字面量 `长期` |
| `confidence` | `number` | 是 | 模型自评 0–1。**只用来决定「预填还是仅提示」**，不作为放行依据 |

### Chain

A chain: brand plus the operating entity that collects for it; stores join chains, not brands.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 是 | Brand the chain trades under. |
| `entityNo` | `string` | 是 | Operating entity that collects payments for the chain. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 是 | Current revision of the chain's store membership. |
| `chainNo` | `string` | 是 | Chain identifier. |
| `storedValueStatus` | `string` | 否 | Server-owned stored-value activation state of this chain. |

### CheckoutOffers

下单页的优惠选项（后端 `OrderVO.Offers`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchants` | [`MerchantOffers`](#merchantoffers)\[\] | 是 | 有活动可选的那几家店 |
| `suggestedChoices` | [`ActivityChoice`](#activitychoice)\[\] | 是 | 最省组合里每家店参加哪个活动（或 `ACTIVITY_NONE`） |
| `suggestedCouponNo` | `string,null` | 否 | 最省组合用哪张券（用户持有的那张的号）；null = 不用券更省 |
| `suggestedDiscountMinor` | `number` | 是 | 最省组合一共减多少（活动 + 券，不含积分） |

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

### CommunityApply

商家提报的新社区（ADR-013 阶段三）。 提报**不等于**社区已存在：审过之后平台才建出来，`communityNo` 这时才有值。 端上别拿它去当社区用 —— 待审的小区不在任何选点列表里。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | `string,null` | 否 | 提报地点的种类，与地点目录一致 |
| `originCode` | `string,null` | 否 | 对应官方聚落/地点的来源编号 |
| `located` | `boolean` | 否 | 服务端是否已确认坐标定位 |
| `latE6` | `number,null` | 否 | 已确认纬度，百万分之一度 |
| `lngE6` | `number,null` | 否 | 已确认经度，百万分之一度 |
| `fallbackLatE6` | `number,null` | 否 | 定位失败时用户提交的参考纬度，不代表已确认定位 |
| `fallbackLngE6` | `number,null` | 否 | 定位失败时用户提交的参考经度 |
| `applyNo` | `string` | 是 | 提报单业务键 |
| `merchantNo` | `string` | 是 | 提报的商家 |
| `merchantName` | `string` | 是 | 商家名。运营看着一串 M20260811… 判断不了任何事 |
| `name` | `string` | 是 | 小区名，商家填 |
| `address` | `string` | 否 | 地址。运营靠它判断这是不是已有社区的另一个叫法 —— 批重了商家会分不清该勾哪个 |
| `regionCode` | `string` | 否 | 商家选的区划，**只是建议** —— 最终以运营裁决时填的为准 |
| `regionPath` | `string` | 否 | 区划整条路径名。「北山街道」全国有好几个，光末级判断不了是不是同一个地方 |
| `note` | `string` | 否 | 补充说明：为什么要开这个点 |
| `status` | [`CommunityApplyStatus`](#communityapplystatus) | 是 | 待审 / 已建社区 / 已驳回。裁完即终态 |
| `communityNo` | `string` | 否 | 通过后建出来的社区号；待审与驳回时为空 |
| `reason` | `string` | 否 | 驳回原因，**原样展示给商家** —— 不给理由他只会原样再提一次 |
| `submittedAt` | `number` | 是 | 提报时间（毫秒时间戳） |

### CommunityApplyStatus

枚举取值：

- `PENDING`
- `APPROVED`
- `REJECTED`

### CouponFunder

券的出资方。决定这张券的钱最后从谁账上扣 —— 平台券走平台预算，商家券从结算里扣

枚举取值：

- `PLATFORM`
- `MERCHANT`

### CouponIssueBatch

一次定向发放的结果。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `issueNo` | `string` | 是 | 这一批发放的编号 |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `segmentNo` | `string,null` | 否 | 发给哪个人群。空 = 手动挑的人 |
| `audiences` | `object`（见下）\[\] | 否 | 发给了哪些受众项（标签 / 分层 / 人群，取或）。旧批次为空，只看 segmentNo |
| `planned` | `number` | 是 | 人群此刻命中多少人 |
| `issued` | `number` | 是 | 实发多少张 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skipReasons` | `object`（见下）\[\] | 是 | `UNREACHABLE` 还没注册或已退订 / `ALREADY_HAS` 到每人上限 / `SOLD_OUT` 券发完 |
| `amountMinor` | `number` | 是 | 这一批券的面额合计（分）—— 商家据此估敞口 |
| `operatorNo` | `string,null` | 否 | 谁发的 |
| `issuedAt` | `number` | 是 | 发放时刻（毫秒） |
| `usedCount` | `number` | 否 | 这一批里用过的张数。券不推送、没有「来了」，效果按已用算（原型 m19） |
| `usedAmountMinor` | `number` | 否 | 这一批人发放后用这张券省下的钱（分） |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |

`skipReasons[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |

### CouponIssueReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segmentNo` | `string,null` | 否 | 定向发放的会员人群号。 |
| `audiences` | [`AudienceItem`](#audienceitem)\[\] | 否 | 本次发放选择的受众条件。 |
| `reachableOnly` | `boolean` | 否 | 默认关闭。开启时按发券当时的 COUPON 场景判断站内消息资格。 |

### CouponRedeemResult

核销结果。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `timesUsed` | `number` | 是 | 已核销次数 |
| `remaining` | `number` | 是 | 还能核几次 |
| `usedUp` | `boolean` | 是 | 次数用尽 |
| `duplicated` | `boolean` | 是 | 为真 = 店员**连点了两下**（3 秒窗口内），不是第二次核销 —— 报错会让他以为没成功，于是再按一次 |

### CouponRedeemView

到店核销：先看后核里「看」的那一步（P6）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userCouponNo` | `string` | 是 | 这个人手里那一张的编号 |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitText` | `string` | 是 | 「减 3 元」「8.5 折」「兑换」这种人话，后端拼好 |
| `phoneTail` | `string,null` | 否 | 持券人手机号后四位。**完整号不下发** |
| `phoneMasked` | `string,null` | 否 | 持券人的脱敏号 138****8000，店员当面核对是不是本人 |
| `expireAt` | `number` | 是 | 过期时刻（毫秒） |
| `timesTotal` | `number` | 是 | 一张券可核几次。次卡看这个数，普通券恒为 1 |
| `timesUsed` | `number` | 是 | 已核销次数 |
| `remaining` | `number` | 是 | 还能核几次。次卡看这个数 |
| `redeemable` | `boolean` | 是 | 此刻能不能核。不能时看 reason |
| `reason` | `string,null` | 否 | 不能核销时的原因码：`EXPIRED` / `USED_UP` / `REVOKED` / `NOT_STORE_CODE` / `COUPON_INACTIVE` |

### CreateGroupReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 要开团的商品，必须是本店已上架商品 |
| `activityNo` | `string` | 否 | 页面上选的拼团活动；与这件货此刻所在的活动对不上时后端拒 |
| `pickupNo` | `string` | 否 | 成团范围（自提点）；不传 = 不限点 |

### CrossStoreCompare

跨店对比（B-11.12.6）· `GET /biz/cross-store/compare?days=30`。 <p>门禁与  {@link  CrossStoreOverview }  相同（`cross_store_stats` 能力位）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | **实际生效**的窗口天数（后端已夹在 1–365）。回显它，端上才知道传 99999 被截成了 365 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种 |
| `rating` | `number` | 是 | **主体整体评分**（各店的合成，也是 C 端商家卡上显示的那个）。 每家店自己的分在  {@link  CrossStoreCompareRow#rating  }  上（V155 起）。 【历史】V155 之前 `rvw_review` 只有 `entity_no` 没有 `store_no`， 门店维度的评分没有数据源，所以这个数只能放顶层。 <p>渲染成一条「本店铺整体评分」的说明；对比表格里那一列用每行自己的  {@link  CrossStoreCompareRow#rating  } 。**别拿这个数去填表格列** —— 那样三家店会显示同一个数字，而这正是 V155 之前的样子。 |
| `ratingCount` | `number` | 是 | 计入评分的评价条数。0 = 还没人评过，显示「暂无评价」而不是 0 颗星 |
| `stores` | [`CrossStoreCompareRow`](#crossstorecomparerow)\[\] | 是 | 按店并列，顺序同门店列表 |

### CrossStoreCompareRow

跨店对比的一行 —— 窗口内这家店的销售额 / 订单 / 复购 / 缺货（B-11.12.6）。 <p>⚠️ **这里没有评分**，它在  {@link  CrossStoreCompare#rating  }  上，是主体级的。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `storeName` | `string` | 是 | 门店名 |
| `isDefault` | `boolean` | 是 | 是否默认店 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用 |
| `orders` | `number` | 是 | 窗口内订单数（不含已取消） |
| `gmvMinor` | `number` | 是 | 窗口内成交额（最小货币单位） |
| `buyers` | `number` | 是 | 窗口内下过单的买家数（去重）。复购率的分母 |
| `repeatBuyers` | `number` | 是 | 其中下过 ≥2 单的买家数 |
| `repeatRate` | `number` | 是 | `repeatBuyers / buyers`，0–1。**分母为 0 时是 0**，一家还没开张的店显示 0% |
| `rating` | `number` | 是 | **这家店自己的**评分（V155，ADR-011：评价归门店）。 ⚠️ 与顶层的  {@link  CrossStoreCompare#rating  }  是两个数：那个是主体整体分 （C 端商家卡上显示的那个），这个是「楼下那家」的分。两个都要显示 —— 商家问「为什么我的店 4.9 而搜索里是 4.6」时，只有并排看得到才解释得通。 |
| `ratingCount` | `number` | 是 | 计入这家店评分的条数。**0 = 暂无评价**，按条数判空而不是按分值 —— 老评价没有门店归属，所以老店在第一条新评价到来之前也是 0。 |
| `outOfStockSkus` | `number` | 是 | 该店可用量（stock − locked）≤ 0 的 SKU 数。 **只数已启用分店库存的 SKU** —— 一条店级行都没有的 SKU 走主体总量，不算这家店缺货。 |

### CrossStoreOverview

跨店总览（B-11.12.5）· `GET /biz/cross-store/overview`。 <p>**只有门店维度的三项待办**：工作台上的 `toVerify`（待核销）与 `toPick`（待分拣） 后端刻意不给 —— 那两个数是**自提点**维度且不限商家（一个自提点承接多家商家的货， ADR-005）。摆进「门店」这一列，商家会读成「这家店的活」，点进去却是别人的货。 <p>需要 `cross_store_stats` 能力位（PRO / CHAIN）。FREE 档访问会被后端以 `PLAN_CAPABILITY_REQUIRED`(70023) 拒绝 —— 端上要渲染**示例态 + 升档说明**， 不是空白页也不是红色报错。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种。与 `/biz/dashboard/stats` 同一个字段 |
| `stores` | [`CrossStoreRow`](#crossstorerow)\[\] | 是 | 按店并列。顺序与门店列表一致（默认店在前），端上不必自己排 |

### CrossStoreRow

跨店总览的一行 —— 一家门店的今日 / 本月 / 三项待办（B-11.12.5）。 <p>**没有单的门店也占一行（全零），不会从列表里消失**： 一家今天还没开张的店从总览里不见了，店主的第一反应是「我的店呢」。 零是一个答案，缺席不是。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号。点进去切门店时用它 |
| `storeName` | `string` | 是 | 门店名。列表里认店靠它，不要拿门店号显示 |
| `isDefault` | `boolean` | 是 | 是否默认店。**一个主体恰好一家**，界面上要标出来 |
| `status` | [`StoreStatus`](#storestatus) | 是 | 生命周期（旧口径 ACTIVE / READONLY）。停用的店仍在列表里 —— 看不见会被当成「店被删了」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）；老后端不发 |
| `todayOrders` | `number` | 是 | 今日订单数（自然日，按市场本地时区切分） |
| `todayGmvMinor` | `number` | 是 | 今日成交额（最小货币单位） |
| `monthOrders` | `number` | 是 | 本月订单数 |
| `monthGmvMinor` | `number` | 是 | 本月成交额（最小货币单位） |
| `toShip` | `number` | 是 | 待发货单数（快递） |
| `toDeliver` | `number` | 是 | 待自送单数（商家自送） |
| `toStock` | `number` | 是 | 待备货单数（自提单已付款、货还没送到自提点）。按**门店**算 |

### CurrencyCode

枚举取值：

- `CNY`
- `USD`
- `AED`

### CustomerReference

商家扫码得到的短期顾客引用，只在原主体、门店和操作人范围内可用。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `customerRef` | `string` | 是 | 绑定原商家、门店和操作人的短期顾客引用。 |
| `maskedName` | `string` | 是 | 脱敏顾客显示名称。 |
| `expiresAt` | `string` | 是 | 凭证失效时间，ISO 8601 UTC。 |

### DailyFlow

每日流水的一天（TDD-供应商结算与双轨资金 §3.3）。 ⚠️ **与  {@link  IncomeSummary }  是两个维度**：那四个数按状态分（钱在哪一档）， 这里按天分（哪天挣的）。同一批结算单，两种切法 —— 所以两处的合计必须相等，不等就是有一侧的口径动过。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `day` | `string` | 是 | yyyy-MM-dd |
| `grossMinor` | `number` | 是 | 成交额（分）。与结算单同口径 —— **不含运费**，运费单列（见 SettleBill.grossMinor） |
| `refundMinor` | `number` | 是 | 退掉的（正数）。**来源与其余几列不同**：结算单上没有退款列， 退款走的是回退单，所以它不冲减当天的成交额与净额 —— 被退的那笔在它自己成交的那天已经记过。 |
| `commissionMinor` | `number` | 是 | 平台佣金。**页面必须说出来** —— 它通常是扣款里最大的一项， 而「商家问『这个月我的钱少在哪』只剩这张表能答」。 契约从一开始就有这一列，端上此前零引用（TDD-B 端每日流水补齐与按天明细 §1）。 |
| `serviceFeeMinor` | `number` | 是 | 履约服务费。同上 —— 与佣金一起，是那句「少在哪」的另一半答案 |
| `freightCostMinor` | `number` | 是 | 这一天被扣掉的实付快递费（分）。**只有平台代寄的才有** —— 商家自寄是他自付，平台没垫钱也没扣。 提现入口撤掉之后（ADR-011 §6），商家问「这个月我的钱少在哪」只剩这张表能答。 而快递费恰好是**他自己能改小的那一笔**（把商品重量填准），不说等于不让他改。 |
| `netMinor` | `number` | 是 | 商家净额。**不含 refund**，已扣掉 freightCostMinor |
| `billCount` | `number` | 是 | 当天笔数。只给金额看不出「一笔大的还是很多笔」 |

### DailyFlowPage

每日流水一页。`days` 按天倒序，**没有流水的那天不占一行**

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | [`DailyFlow`](#dailyflow)\[\] | 是 | 按天倒序（最近的在前）。**没有流水的那天不占一行** —— 补零会让一屏里大半是空行 |
| `undatedMinor` | `number` | 是 | 没有成交日的存量单合计（早期数据 `accrued_at` 为空）。 **它们一天都归不进去，而悄悄丢掉等于让钱凭空消失** —— 页面要把这一行说出来， 否则商家把每日流水加起来会发现对不上总览。 |
| `undatedCount` | `number` | 是 | 这样的单有几张 |

### DailyReport

近 N 天的逐日与合计（`GET /biz/report/daily`）。 <p>今天那一行是**现算**的，T-1 及以前读日汇总 —— 今天的数还在变， 而日结要到明天凌晨才跑到它。 <p>`prev*` 是**上一个等长区间**的合计，用来算环比。 按 B-13.1 的约定不画折线，趋势就靠这一对数字表达。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | 回看天数（含今天）。只会是 7 / 14 / 30 —— 服务端把别的值落到最近一档 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种，金额跟着它走，不假设人民币 |
| `totalOrders` | `number` | 是 | 本期合计单量 |
| `totalGmvMinor` | `number` | 是 | 本期合计成交额（分） |
| `prevOrders` | `number` | 是 | 上一个等长区间的合计单量，用来算环比 |
| `prevGmvMinor` | `number` | 是 | 上一个等长区间的合计成交额（分） |
| `statsThrough` | `string,null` | 是 | 日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 |
| `rows` | [`DailyReportRow`](#dailyreportrow)\[\] | 是 | 逐日，**从今天往前排** |

### DailyReportRow

「近几日」报表的一行（B 端报表 R1）。 ⚠️ **`complete: false` 不是「那天没单」**，是日结还没算到它 —— 两者在界面上 长得一模一样，所以必须区分显示（否则商家会把「还没统计」读成「那天没生意」）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `date` | `string` | 是 | `yyyy-MM-dd` |
| `orders` | `number` | 是 | 当天成交单量（口径与工作台一致：已成交的子单） |
| `gmvMinor` | `number` | 是 | 当天成交额（分） |
| `refundOrders` | `number` | 是 | 当天**发生**的退款笔数。按退款日归属，不回冲原单那天 |
| `refundMinor` | `number` | 是 | 当天发生的退款额（分）。与 `gmvMinor` 是两列，不是把成交额减掉 |
| `complete` | `boolean` | 是 | 这一天的数齐不齐 |

### DebtTxnType

欠款流水类型。**方向不由它推** —— amountMinor 自带符号。 与 ops-web 的 DebtTxnType 同名同值：两处声明，取值必须一起改。

枚举取值：

- `INCUR`
- `OFFSET`
- `DEPOSIT`
- `WRITE_OFF`

### DeliveryRule

商家自送规则（ADR-005 §5：不做骑手系统，只有范围与门槛）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `radius` | `number` | 是 | 配送半径，米 |
| `minOrderMinor` | `number` | 是 | 起送价，最小货币单位 |
| `feeMinor` | `number` | 是 | 配送费，最小货币单位 |
| `freeThresholdMinor` | `number` | 是 | 免配送费门槛，最小货币单位；0 表示不免 |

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

### DissolveGroupReq

散团

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 否 | 散团原因，写进参团买家的退款记录；可空 |

### EnrollReq

报名平台活动（s28 下半「报名信息」）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNos` | `string`\[\] | 是 | 报名的货：必须是自己的、在售的 |
| `quota` | `number` | 是 | 报多少份 |

### EnrollmentStatus

报名状态

枚举取值：

- `SUBMITTED`
- `APPROVED`
- `REJECTED`
- `WITHDRAWN`

### Entity

一张**证照**（营业执照）。库里叫 `mch_entity`，**对外一律叫「证照」**—— 老板不认识「主体」「实体」这两个词。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `review` | `string,null` | 否 | 当前渠道/平台审核状态，按服务端状态码返回 |
| `applyNo` | `string,null` | 否 | 当前进件申请编号；未申请时为空 |
| `rejectReason` | `string,null` | 否 | 审核驳回原因 |
| `taxNo` | `string,null` | 否 | 税号或统一编号 |
| `owner` | `string,null` | 否 | 证照持有人展示名 |
| `platformReview` | `string,null` | 否 | 平台资料审核状态，与支付进件状态分开 |
| `draftVersion` | `number,null` | 否 | 当前草稿资料版本，尚无草稿时为空 |
| `approvedProfileVersion` | `number,null` | 否 | 已审核通过的资料版本 |
| `payMerchantNo` | `string,null` | 否 | 已绑定的支付商户编号，尚未进件时为空 |
| `managementNo` | `string,null` | 否 | 证照所在集团（mch_entity.management_no），还没归集团时为空 |
| `paymentReady` | `boolean` | 否 | 进件就绪：主体下有现在能收钱的收款号。只有 GET /biz/entities 算它（选连锁主体用），其余为 false |
| `entityNo` | `string` | 是 | 商家主体号 |
| `name` | `string` | 是 | 执照上的名称。**待补证照时它是老板随手填的店名**—— 补齐执照、审核通过后被执照上的正式名称覆盖 |
| `status` | [`MerchantStatus`](#merchantstatus) | 是 | ACTIVE 营业中 / PENDING_LICENSE 待补证照 / SUSPENDED、BANNED 已停业。 **端上照它给下一步**：待补证照给「去补执照」，已停业给客服入口 |
| `verified` | `boolean` | 是 | 平台已认证。待补证照恒为 false —— 这个标是审核给的，不能自己开店就带上 |
| `legalForm` | `string` | 否 | 个体户 / 有限公司…… 待补证照时为空，那时还不知道是哪种 |
| `storeCount` | `number` | 是 | 这张证照下**我能进**的门店数。老板 = 全部；店员 = 只数被授权到的那几家 |
| `isPrimary` | `boolean` | 是 | 默认证照。不带 `X-Store-No` 时后端解析到的就是它 |
| `canManage` | `boolean` | 是 | 我是不是这张证照的持有人。**只有持有人能改资料、交执照、挂收款号** |

### EntityStores

一张证照 + 它下面我能进的门店。门店选择器按这个分组渲染。 **为什么分组而不是拍平**：两家店同名是常事（「文三路店」在两张执照下各有一家）， 拍平之后点哪个都不知道进了哪张证照，而进错的表现是「商品怎么全没了」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entity` | [`Entity`](#entity) | 是 | 所属主体（一张证照） |
| `stores` | [`Store`](#store)\[\] | 是 | 这张证照下我能进的门店 |

### FeedbackCategory

回报分类。**冻结这四个**（已拍板 P4）：以后加分类要服务端与 App 同发； 端上读到不认识的码一律按「其他」显示，这样加码不用强更。

枚举取值：

- `BUG`
- `PAYMENT`
- `IDEA`
- `OTHER`

### FeedbackDiagnostic

回报附带的一条诊断。服务端只留这四个字段，路径去查询串、8 位以上数字只留后 4 位。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `at` | `string,null` | 是 | 请求时刻。带时区的值存成 UTC（…Z）；不带时区的原样（设备本地时间）；解析不了为 null |
| `method` | `string` | 是 | HTTP 方法 |
| `path` | `string` | 是 | 请求路径（已脱敏） |
| `outcome` | `string` | 是 | 结果摘要，如 `ok`、`error 70006` |

### FeedbackReceipt

提交回报的回执

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `feedbackNo` | `string` | 是 | 回报号，即客服工单号（TK…） |

### FeedbackStatus

回报状态。`CLOSED` 是客服直接结案（没回复也可能关），端上显示「已结案」

枚举取值：

- `OPEN`
- `REPLIED`
- `CLOSED`

### FulfillStage

履约进度五档（与后端 FulfillStage 同名同义）

枚举取值：

- `NOT_PREPARED`
- `PREPARING`
- `LABELED`
- `SHIPPED`
- `RECEIVED`

### FulfillmentImpactItem

关掉某条履约路会影响到的商品（P2 处置前的预览）。 **给它起个名字，不写成内联的 `Array<{ ... }>`**：契约里的匿名结构在规格生成器 那边引用不到，只能落成一个空 object —— 后端照着实现就得自己猜返回什么。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号 |
| `title` | `string` | 是 | 标题 |

### FulfillmentReach

枚举取值：

- `PICKUP`
- `ONSITE`
- `SHIPPING`

### FulfillmentType

枚举取值：

- `STORE_PICKUP`
- `NEIGHBOR_PICKUP`
- `MERCHANT_DELIVERY`
- `EXPRESS`
- `STORE_VERIFY`
- `APPOINTMENT`
- `INSTANT`

### FundsMode

资金路径：**钱先进谁的账户**。与 `mch_entity.funds_mode` 同值。 ⚠️ **与「经营模式」（谁是销售主体）正交，不要合并** —— 合成一个枚举后，「直连 + 自营」（钱进商家户却说平台是卖方） 这种非法组合在类型上就是可表达的（同 ADR-013 教训）。 结算侧「要不要给积分补差」判的是**这一个**： 钱在商家二级户才需要补进去，钱在平台户是平台自己少收。

枚举取值：

- `AGGREGATED`
- `DIRECT`

### GeoReverseResult

逆地理编码结果（P2）：recommend 是带楼盘/门牌的人话版

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `adcode` | `string,null` | 否 | 逆地理结果对应的行政区代码 |
| `township` | `string,null` | 否 | 街道/乡镇名称 |
| `latE6` | `number` | 否 | 服务端返回的纬度，百万分之一度 |
| `lngE6` | `number` | 否 | 服务端返回的经度，百万分之一度 |
| `coordSys` | `string` | 否 | 本条坐标系标识；不能按客户端所在地猜测 |
| `recommend` | `string` | 是 | 带楼盘/门牌的人话版地址。**端上填这个** |
| `address` | `string` | 是 | 地址 |

### GeoTip

地点输入提示（高德 inputtips 经后端代理）。提报小区时按名搜 POI，选中就带上坐标 —— 否则坐标只能是「提交那一刻商家站的地方」，多半不在那个小区里。 后端没配 Web 服务 key 时返回空数组，端上就当没有这个功能。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `coordSys` | `string,null` | 否 | 本条坐标系标识，与latE6/lngE6一起使用 |
| `name` | `string` | 是 | 名称 |
| `address` | `string,null` | 否 | 地址 |
| `adcode` | `string,null` | 否 | 国标 6 位区县码，与 sys_region 同口径 |
| `latE6` | `number,null` | 否 | 有些提示（纯地名、公交线）没坐标，这种不值得选 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |
| `typecode` | `string,null` | 否 | 高德 POI 类目码 |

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

### GoodsEntrySource

这一版怎么录的。与后端 `prd_goods_revision.entry_source` 同一套取值

枚举取值：

- `MANUAL`
- `QUICK_TEXT`
- `ZIP`
- `IMAGE`

### GoodsInvMode

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号 |
| `mode` | [`InvMode`](#invmode) | 是 | 单件设置：INHERIT 跟随品类 / ON 记库存 / OFF 不记库存 |
| `managed` | `boolean` | 是 | 生效值 |
| `categoryManaged` | `boolean` | 是 | 品类那一级的生效值 —— 「跟随品类（记库存）」括号里写的就是它 |

### GoodsParam

一条商品参数。 <p>`valueNo` 是平台值池里的编号，**有它才参与筛选与跨店比较**； 量纲型（功率、净重）平台不枚举值，那时只有 `label`。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `dimNo` | `string` | 是 | 所属规格维度（`usage_type=PROP`） |
| `name` | `string` | 否 | 维度名（「产地」「保质期」）。**买家页要显示它** —— 只有 dimNo 的话详情页上是一行 `SD_ORIGIN: 本地`。 <p>存在商品身上而不是每次去规格库查：它是**下单那一刻的快照**， 与规格组同一口径 —— 商家事后把本店叫法改了，已卖出的商品不该跟着变。 |
| `valueNo` | `string` | 否 | 平台值编号。量纲型没有 |
| `code` | `string` | 否 | 平台值编码，跨店可比 |
| `label` | `string` | 是 | 展示文案 |

### GoodsRank

商品销售榜（`GET /biz/report/goods`）。 <p>**不含今天**：榜单看的是一段时间的趋势，少今天一天不改变结论， 而「今天哪个商品卖得最好」要扫当天全部订单行，代价与收益不匹配。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `days` | `number` | 是 | 回看天数（7 / 14 / 30） |
| `orderBy` | `string` | 是 | 排序口径：`qty` 件数 / `amount` 销售额 |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种 |
| `statsThrough` | `string,null` | 是 | 商品日结算到哪一天（`yyyy-MM-dd`）；`null` 表示从没跑过 |
| `rows` | [`GoodsRankRow`](#goodsrankrow)\[\] | 是 | 已按 `orderBy` 倒序 |

### GoodsRankRow

商品销售榜的一行（B 端报表 R3）。 ⚠️ **`qty` 不含赠品**，赠出量在 `giftQty`。合在一起的话「送出去 100 件」 会被读成「卖了 100 件」—— 数字看着很好、决策全错，而且不报错。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号。按**商品**汇总，不按 SKU —— SKU 维度是二期 |
| `title` | `string,null` | 是 | 商品名。**是落表那一刻的快照**，不是当前值 —— 那张报表描述的是那几天 |
| `spec` | `string,null` | 是 | 规格快照 |
| `qty` | `number` | 是 | 卖出件数，**不含赠品** |
| `amountMinor` | `number` | 是 | 销售额（分） |
| `giftQty` | `number` | 是 | 赠出件数（买赠活动送的，价格为 0） |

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

### GoodsTextParse

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string,null` | 否 | 模型识别出的商品名，置信度不足时为空 |
| `specs` | `object`（见下）\[\] | 是 | 规格维度草稿（LLM 归类，P1 空） |
| `params` | `object`（见下）\[\] | 是 | 参数草稿（LLM 从类目模板挑，P1 空）。source=llm/rule |
| `pricesMinor` | `number`\[\] | 是 | 抽到的价（分）。带「元/￥」才算 |
| `weights` | `string`\[\] | 是 | 重量/净重候选原文（4.5斤/140g） |
| `carriers` | `string`\[\] | 是 | 承运商（顺丰/圆通…） |
| `fulfillment` | `string`\[\] | 是 | 履约方式。有快递→["EXPRESS"]（对齐 FULFILLMENT） |
| `excludeRegionText` | `string,null` | 是 | 不发货区域文本，可空。**只回文本，不改运费模板**（经营范围那条跳转用） |
| `restrictedRegions` | `string`\[\] | 是 | 不发货/限购地区 → 省级 regionCode（#3/#4①）。规则省名 ∪ LLM 省名映射去重。 确认层确认后落进商品 restrictedRegions（反选器同一字段）。与 excludeRegionText 并存。 |
| `confidence` | `number` | 是 | 1=识别出了东西，0=没认出来 |

`specs[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | — |
| `options` | `string`\[\] | 是 | — |

`params[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `dimNo` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `label` | `string` | 是 | — |
| `source` | `string` | 是 | — |
| `confidence` | `number` | 是 | — |
| `rawName` | `string` | 否 | 原文叫法（净重）。`name` 是对上之后的标准名（净含量）。端上靠它找同义的旧自由参数 |

### GrantStoreReq

授予或撤销**一个**门店角色。 **增量式，不是覆盖式**：这一次只动 `role` 这一个角色，不碰他在这家店的其他角色。 覆盖式在多角色下是错的 —— 老板想「再加一个配送员」，结果把「店员」冲掉了。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 员工账号号（09-API设计 §0.6：不进路径） |
| `storeNo` | `string` | 是 | 授权到哪家店。只能是本主体的门店 |
| `role` | [`StaffRole`](#staffrole) \| `string` | 是 | 要授予/撤销的那一个角色：预置角色码（MANAGER / CLERK / PICKER / COURIER / CS） **或本商户的自定义角色码**（`POST /biz/roles` 建的那些；V71 起按 `mch_role` 有无该行判）。 不能是 `OWNER`（老板不在门店角色表里）。 |
| `granted` | `boolean` | 否 | true 授予（默认）、false 撤销。撤到一个不剩 = 从这家店移除他 |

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

### GroupPickupOption

开团可选的自提点（原型 s34，`GET /biz/group/pickups`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 自提点单号 |
| `name` | `string` | 是 | 名称 |
| `address` | `string` | 是 | 地址 |
| `type` | `string` | 是 | 点的类型 |
| `status` | `string` | 是 | 核实状态；这里只会是 ACTIVE |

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

### HandleAfterSaleReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `remark` | `string` | 是 | 驳回理由，**必填**（后端 `@NotBlank`）：用户拿不到理由只能升级平台， 平台再回头问商家，多绕一圈。 字段名是 `remark` 不是 `reply` —— 后端 `BizAfterSaleController.RejectReq` 收的是它。 |

### IncomeSummary

商家收入按状态汇总。 ⚠️ **四个数是四种状态，不是四个口袋** —— 它们加起来等于全部结算单。 结算页此前只显示一个「商家实得」，读起来像已到手：商家拿它去对银行流水， 对不上就来找客服，而客服看到的状态也只有一个词。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receivedMinor` | `number` | 是 | 已到账：通道回执确认过的 |
| `inFlightMinor` | `number` | 是 | 已发起、等通道确认。**此前它混在「已到账」里**，而底下是桩 |
| `pendingMinor` | `number` | 是 | 待结算 |
| `offlineMinor` | `number` | 是 | 当面收款：**他早就拿到了**，无需结算 |
| `inFlightCount` | `number` | 是 | 在途的结算单数。金额之外还要给条数 —— 一笔大的和十笔小的，商家的处理方式不同 |
| `oldestInFlightAt` | `number,null` | 否 | 最早一笔在途的发起时刻。**「卡了多久」是商家真正想问的** |

### InvAffectedGoods

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号 |
| `title` | `string` | 是 | 商品标题 |
| `onHand` | `number` | 是 | 各库位实存合计。只在 NEEDS_CONFIRM 时有意义，其余为 0 |
| `blockers` | [`InvModeBlocker`](#invmodeblocker)\[\] | 是 | 挡住它的在途单据。只在 BLOCKED 时非空 |

### InvCategorySetting

库存设置页的一行：本店各门店经营类目的合集，每类一个开关

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | 平台类目号 |
| `name` | `string` | 是 | 类目名（平台类目树上的名字） |
| `managed` | `boolean` | 是 | 生效值：记不记库存 |
| `isDefault` | `boolean` | 是 | 没设过、用的是平台默认 —— 界面写「默认不记」 |
| `goodsCount` | `number` | 是 | 这一类下本店有几件商品 —— 拨开关之前让他知道会动到多少东西 |

### InvMode

单件商品的设置。与后端 `PrdGoods.INV_*` 逐字一致

枚举取值：

- `INHERIT`
- `ON`
- `OFF`

### InvModeBlocker

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | [`InvModeBlockerKind`](#invmodeblockerkind) | 是 | 单据种类 |
| `docNo` | `string` | 是 | 单号。RESERVATION 是订单侧的锁号，界面不展示 |

### InvModeBlockerKind

挡住「改为不记库存」的在途单据种类。 INBOUND 未收货的进货单 · OUTBOUND 未过账的出库单 · TRANSFER 已发出未收货的调拨 · RESERVATION 线上订单待出库 · COUNT 正在盘的盘点单

枚举取值：

- `INBOUND`
- `OUTBOUND`
- `TRANSFER`
- `RESERVATION`
- `COUNT`

### InvModeChange

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | [`InvModeChangeStatus`](#invmodechangestatus) | 是 | 结果 |
| `goods` | [`InvAffectedGoods`](#invaffectedgoods)\[\] | 是 | BLOCKED：被拦的商品 · NEEDS_CONFIRM：还有库存的商品 · DONE：生效值变了的商品 |

### InvModeChangeStatus

切换的结果。BLOCKED：有在途单据、什么都没改 · NEEDS_CONFIRM：还有库存，带 confirm 再来一次 · DONE：已改

枚举取值：

- `DONE`
- `BLOCKED`
- `NEEDS_CONFIRM`

### InventoryAccountingMode

Current backend accounting policy: inventory is deducted when payment completes.

类型：`string`

### InventoryOnboardingState

Inventory onboarding progression; MAPPED means a physical inventory mapping exists.

枚举取值：

- `UNMANAGED`
- `INITIALIZING`
- `MAPPED`

### InventoryOutboxMode

Outbox mechanism which persisted the synchronization event.

枚举取值：

- `UNIFIED`
- `LEGACY`

### InventorySyncEventState

Delivery state of an inventory/order synchronization event.

枚举取值：

- `COMPLETED`
- `PENDING`
- `FAILED`
- `WARNING`
- `SKIPPED`
- `ARCHIVED`

### IssuerAccessAck

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `sourceRevision` | `number` | 是 | Store/issuer source revision acknowledged by the access refresh. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |

### IssuerConfiguration

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### IssuerConfigureRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |

### IssuerImpact

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `affectedAccountCount` | `number` | 是 | Number of existing accounts affected by the proposed issuer change. |
| `hasPending` | `boolean` | 是 | Whether pending operations prevent applying this issuer change. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |

### IssuerRoute

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentMerchantNo` | `string,null` | 是 | Payment merchant assigned to this collection route; null until configured. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string,null` | 是 | Store identifier scoping the requested operation or returned business record. |
| `channel` | `string` | 是 | Delivery or collection channel used by this capability or route. |
| `scene` | `string` | 是 | Business scene in which the route or activity is applicable. |

### IssuerVersionReq

Save a new configuration version of an existing issuer; the issuer number travels in the body (09-API设计 §0.6).

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `configuration` | [`IssuerConfiguration`](#issuerconfiguration) | 是 | Versioned issuer configuration to validate or apply. |
| `issuerNo` | `string` | 是 | Issuer receiving the new configuration version. |

### IssuerView

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `settlementEntityNo` | `string` | 是 | Operating entity responsible for settling the issuer's liabilities. |
| `collectionMode` | `string` | 是 | Whether issuer collection is centralized or performed by individual stores. |
| `clearingMode` | `string` | 是 | Clearing policy used for liabilities under this issuer configuration. |
| `debitAllocationMode` | `string` | 是 | Policy for allocating redemption debits across funded balance components. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `marketZone` | `string` | 是 | IANA time zone used for this issuer's market and business dates. |
| `routes` | [`IssuerRoute`](#issuerroute)\[\] | 是 | Collection routes assigned to this issuer configuration. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `issuerVersionNo` | `string` | 是 | Immutable issuer-configuration version used by subsequent operations. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |

### LimitReason

与后端 `OrderVO.ItemVO.LIMIT_STOCK / LIMIT_PER_USER` 逐字一致

枚举取值：

- `STOCK`
- `PER_USER`

### LogisticsUpdateRecord

物流刷新或订阅回调的渠道更新记录。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | `string` | 是 | 更新渠道：wx、kuaidi100 等。 |
| `mode` | `string` | 是 | QUERY 为主动查询，PUSH 为订阅推送。 |
| `beforeStatus` | `string,null` | 是 | 更新前的运单状态。 |
| `afterStatus` | `string,null` | 是 | 更新后的运单状态。 |
| `nodesAdded` | `number` | 是 | 本次新增的轨迹节点数。 |
| `outcome` | `string` | 是 | 更新结果：ADVANCED、NODES_ADDED、UNCHANGED、NO_RESULT、ERROR、THROTTLED 等。 |
| `detail` | `string,null` | 是 | 查询结果或最近节点摘要；不含收件人手机号。 |
| `occurredAt` | `number` | 是 | 更新时间，UTC 毫秒时间戳。 |

### MallCollectionMethod

线下收款方式。

枚举取值：

- `BANK_TRANSFER`
- `SALES_COLLECTION`

### MallComponentKind

组件种类：套餐 / 业务端包 / 硬件

枚举取值：

- `PLAN`
- `END_PACKAGE`
- `HARDWARE`

### MallEvidenceTicket

凭证预留回执

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `assetKey` | `string` | 是 | 资产键；随后按它上传字节、在申报里引用 |
| `purpose` | `string` | 是 | 用途（商家侧固定 BUYER_RECEIPT） |

### MallEvidenceUploaded

凭证上传回执

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `assetKey` | `string` | 是 | 资产键 |

### MallMoney

金额：币种 + 最小单位整数字符串

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | `string` | 是 | ISO 4217 三位大写币种（TWD / CNY …） |
| `minor` | `string` | 是 | 最小货币单位的十进制整数文本（TWD 699000 = NT$6,990.00）；不是 number，避免超过 2^53 失真 |

### MallOfflineClaim

商家的付款申报

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reviewNote` | `string,null` | 否 | 运营审核付款申报时给出的说明。 |
| `claimNo` | `string` | 是 | 申报号 |
| `status` | [`MallOfflineClaimStatus`](#mallofflineclaimstatus) | 是 | 申报状态 |
| `declaredAmount` | [`MallMoney`](#mallmoney) | 是 | 申报金额 |
| `declaredPaidAt` | `string` | 是 | 申报的转账时间（ISO） |
| `submittedAt` | `string` | 是 | 提交时间（ISO） |
| `bankReference` | `string` | 是 | 申报时填的转账备注 |
| `evidenceKeys` | `string`\[\] | 是 | 申报时附的凭证 assetKey |

### MallOfflineClaimRequest

付款申报请求

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `claimNo` | `string` | 是 | 申报号（端上生成，同号重放幂等；被拒后用新号重报） |
| `declaredAmount` | [`MallMoney`](#mallmoney) | 是 | 申报金额，取指引里的应转账金额 |
| `declaredPaidAt` | `string` | 是 | 转账时间（ISO） |
| `bankReference` | `string` | 是 | 转账备注 / 流水号 / 账号末几位 —— 运营对账用 |
| `evidenceKeys` | `string`\[\] | 是 | 1–10 张已上传凭证的 assetKey |

### MallOfflineClaimStatus

申报状态。**申报不是到账**：CONFIRMED 才表示运营已核到款

枚举取值：

- `SUBMITTED`
- `REVIEWING`
- `CONFIRMED`
- `MISMATCHED`
- `DECLINED`

### MallOfflineInstructions

已发出的付款指引（收款账户按发出时的档案版本冻结）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | `string` | 否 | 该付款指引使用的线下收款方式 |
| `orderNo` | `string` | 是 | 订单号 |
| `payable` | [`MallMoney`](#mallmoney) | 是 | 应转账金额 |
| `paymentDueAt` | `string` | 是 | 付款截止（ISO 时间） |
| `profileNo` | `string` | 是 | 收款档案号 |
| `profileVersion` | `number` | 是 | 收款档案版本 |
| `instructions` | [`Record_string_string`](#record_string_string) | 是 | 收款信息：bankCode / bankAccount / accountName |

### MallOrder

订单

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 否 | 订单号 |
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `status` | [`MallOrderStatus`](#mallorderstatus) | 否 | 总状态 |
| `payable` | [`MallMoney`](#mallmoney) | 否 | 应付 |
| `components` | [`MallQuoteComponent`](#mallquotecomponent)\[\] | 否 | 组件 |
| `createdAt` | `string` | 否 | 下单时间（ISO） |

### MallOrderDetail

订单详情

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `hardwareItems` | `object`（见下）\[\] | 否 | 原订单的硬件组件、SKU 和数量 |
| `deliveredSources` | `object`（见下）\[\] | 否 | 订单已交付的权益周期、权益代码和状态 |
| `refunds` | [`MallRefundResult`](#mallrefundresult)\[\] | 否 | 关联原订单的退款记录 |
| `lines` | `object`（见下）\[\] | 否 | 按购买时版本冻结的商品明细 |
| `summary` | [`MallOrderSummary`](#mallordersummary) | 否 | 概览与三维状态 |
| `quote` | [`MallQuote`](#mallquote) | 否 | 冻结报价 |
| `shippingAddress` | [`MallShippingAddress`](#mallshippingaddress) \| `null` | 否 | 收货地址 |
| `shipments` | [`MallShipment`](#mallshipment)\[\] | 否 | 硬件发货 |

`hardwareItems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `hardwareSkuNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

`deliveredSources[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `periodNo` | `string` | 是 | — |
| `planVersionNo` | `string` | 否 | — |
| `entitlementCodes` | `string`\[\] | 是 | — |
| `lifecycle` | `string` | 是 | — |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `productNo` | `string` | 是 | — |
| `skuNo` | `string` | 是 | — |
| `skuVersionNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

### MallOrderStatus

订单总状态（概览用；付款以资金轴 paymentStatus 为准）

枚举取值：

- `PENDING_INVENTORY`
- `AWAITING_PAYMENT`
- `PAYMENT_UNKNOWN`
- `PAID`
- `FULFILLING`
- `COMPLETED`
- `CANCEL_PENDING`
- `CLOSED`
- `REFUNDING`
- `PARTIALLY_REFUNDED`
- `REFUNDED`

### MallOrderSummary

订单概览：总状态 + 资金 / 交付 / 退款三个独立维度

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string,null` | 否 | 下单时的首行商品标题 |
| `order` | [`MallOrder`](#mallorder) | 否 | 订单 |
| `paymentStatus` | `string` | 否 | 资金维度：UNPAID / PAYING / PAYMENT_UNKNOWN / CANCEL_PENDING / PAID / CLOSED |
| `fulfillmentStatus` | `string` | 否 | 权益 / 交付维度 |
| `refundStatus` | `string` | 否 | 退款维度 |

### MallPlaceRequest

下单请求

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 是 | 报价号 |
| `idempotencyKey` | `string` | 是 | 幂等键；同一次确认重复提交只下一单 |
| `shippingAddress` | [`MallShippingAddress`](#mallshippingaddress) \| `null` | 是 | 收货地址；纯数字订单为 null |

### MallPlanCard

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planVersionNo` | `string` | 是 | 已发布的方案版本号。 |
| `displayName` | `string` | 是 | 向商户展示的方案名称。 |
| `summary` | `string` | 否 | 方案说明。 |
| `entitlementCodes` | `string`\[\] | 是 | 方案交付的门店权益码。 |
| `priceOptions` | [`MallPlanOffer`](#mallplanoffer)\[\] | 是 | 按 SKU 版本及期限区分的可选价格。 |
| `purchaseAvailable` | `boolean` | 是 | 当前门店及账号是否可购买。 |

### MallPlanCatalog

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `businessTypeCode` | `string` | 是 | 本店所属行业编码。 |
| `plans` | [`MallPlanCard`](#mallplancard)\[\] | 是 | 适用于该行业的已发布方案。 |

### MallPlanOffer

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `purchaseAvailable` | `boolean` | 否 | 当前门店及账号是否可购买。 |
| `skuNo` | `string` | 是 | 商品规格号。 |
| `skuVersionNo` | `string` | 是 | 报价引用的已发布 SKU 版本号。 |
| `title` | `string` | 是 | 此购买选项的展示名称。 |
| `price` | `object`（见下） | 是 | 售价，minor 为该币种最小单位的金额。 |
| `periodDays` | `number` | 是 | 购买后生效的天数。 |

`price` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | `string` | 是 | — |
| `minor` | `number,string` | 是 | — |

### MallPlanSource

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `displayName` | `string` | 是 | 向商户展示的方案名称。 |
| `planEndsAt` | `number,null` | 是 | 方案结束时间（毫秒时间戳），空值表示未指定截止时间。 |

### MallProductInfo

商品基本信息

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `productNo` | `string` | 否 | 商品号 |
| `kind` | [`MallProductKind`](#mallproductkind) | 否 | 商品种类 |
| `name` | `string` | 否 | 名称 |
| `description` | `string,null` | 否 | 描述 |
| `categoryCode` | `string` | 否 | 类目编码 |

### MallProductKind

商品种类：套餐 / 业务端 / 硬件 / 组合套装

枚举取值：

- `PLAN`
- `END_ACCESS`
- `HARDWARE`
- `BUNDLE`

### MallQuote

报价（服务器冻结，默认 15 分钟有效）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `quoteNo` | `string` | 否 | 报价号；下单时带上 |
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `total` | [`MallMoney`](#mallmoney) | 否 | 商品总额 |
| `credit` | [`MallMoney`](#mallmoney) | 否 | 抵扣 |
| `payable` | [`MallMoney`](#mallmoney) | 否 | 应付现金 |
| `components` | [`MallQuoteComponent`](#mallquotecomponent)\[\] | 否 | 组件 |
| `expiresAt` | `string` | 否 | 过期时间（ISO） |

### MallQuoteComponent

报价 / 订单里冻结的组件与金额

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `componentNo` | `string` | 否 | 组件号 |
| `kind` | [`MallComponentKind`](#mallcomponentkind) | 否 | 种类 |
| `listAmount` | [`MallMoney`](#mallmoney) | 否 | 原价 |
| `dealAmount` | [`MallMoney`](#mallmoney) | 否 | 成交价 |
| `creditAmount` | [`MallMoney`](#mallmoney) | 否 | 抵扣部分 |
| `cashAmount` | [`MallMoney`](#mallmoney) | 否 | 现金部分 |
| `cycleDays` | `number` | 否 | 周期天数 |
| `quantity` | `number` | 否 | 数量 |

### MallQuoteLine

报价行

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuVersionNo` | `string` | 是 | SKU 版本号 |
| `quantity` | `number` | 是 | 数量 |

### MallQuoteRequest

报价请求。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | [`MallCollectionMethod`](#mallcollectionmethod) | 否 | 此 SKU 提供的线下收款方式；旧调用默认银行转账。 |
| `lines` | [`MallQuoteLine`](#mallquoteline)\[\] | 是 | 报价行；首期一单一个 SKU |
| `currency` | `string` | 是 | 币种，取本店结算币种 |

### MallReadiness

在线支付口径的可购买判断（线下转账另有判断，以报价结果为准）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `available` | `boolean` | 否 | 在线支付是否可买 |
| `reasons` | `string`\[\] | 否 | 不可买的原因码 |
| `paymentOptions` | `object`（见下）\[\] | 否 | 报价允许的支付渠道、方式及币种 |

`paymentOptions[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | `string` | 是 | — |
| `payMethod` | `string` | 是 | — |
| `currency` | `string` | 是 | — |

### MallRefundPreview

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cashLimit` | [`MallMoney`](#mallmoney) | 是 | 所选组件可退的最高现金金额 |

### MallRefundRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 是 | 本次退款涉及的已交付权益周期编号 |
| `reason` | `string` | 是 | 申请退款的原因 |
| `cashAmount` | [`MallMoney`](#mallmoney) | 是 | 本次申请退还的现金金额 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

### MallRefundResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `reviewStatus` | `string` | 是 | 运营对本次申请的审核状态 |
| `status` | `string` | 是 | 本次退款的资金处理状态 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 否 | 本次退款涉及的已交付权益周期编号 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

### MallRefundSelection

本次退款选择的订单组件

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | 本次退款申请的编号 |
| `hardware` | `object`（见下） | 否 | 本次退款涉及的硬件订单组件及数量 |
| `sourcePeriodNos` | `string`\[\] | 是 | 本次退款涉及的已交付权益周期编号 |

`hardware` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderComponentNo` | `string` | 是 | — |
| `quantity` | `number` | 是 | — |

### MallShipment

硬件发货

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `operationNo` | `string` | 否 | 操作号 |
| `orderComponentNo` | `string` | 否 | 订单组件号 |
| `carrierCode` | `string` | 否 | 承运商 |
| `trackingNo` | `string` | 否 | 运单号 |
| `quantity` | `number` | 否 | 数量 |
| `status` | `string` | 否 | 状态 |

### MallShippingAddress

收货地址（含硬件时必填）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `recipient` | `string` | 否 | 收件人 |
| `phone` | `string` | 否 | 电话 |
| `countryCode` | `string` | 否 | 国家 / 地区码（TW / CN / AE） |
| `region` | `string,null` | 否 | 省 / 州 |
| `city` | `string,null` | 否 | 城市 |
| `addressLine` | `string` | 否 | 详细地址 |
| `postalCode` | `string,null` | 否 | 邮编 |

### MallSku

可售 SKU 的已发布版本

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `productNo` | `string` | 否 | 所属商品号 |
| `skuNo` | `string` | 否 | SKU 号 |
| `skuVersionNo` | `string` | 否 | SKU 版本号；报价按这个版本冻结 |
| `title` | `string` | 否 | 标题 |
| `listPrice` | [`MallMoney`](#mallmoney) | 否 | 划线原价 |
| `price` | [`MallMoney`](#mallmoney) | 否 | 售价 |
| `refundPolicySnapshot` | `string` | 否 | 退款政策快照（发布时冻结） |
| `components` | [`MallSkuComponent`](#mallskucomponent)\[\] | 否 | 交付组件 |
| `maxPerOrder` | `number` | 否 | 每单最多买几件 |

### MallSkuComponent

SKU 组件：一件 SKU 交付哪些东西

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `componentNo` | `string,null` | 否 | 组件号 |
| `kind` | [`MallComponentKind`](#mallcomponentkind) | 否 | 种类；有 HARDWARE 的单要收货地址 |
| `planVersionNo` | `string,null` | 否 | PLAN 组件引用的 Plan 版本 |
| `entitlementCode` | `string,null` | 否 | END_PACKAGE 组件的业务端权益编码 |
| `hardwareSkuNo` | `string,null` | 否 | HARDWARE 组件的硬件 SKU 号 |
| `periodDays` | `number,null` | 否 | 数字组件的周期天数；硬件为空 |
| `unitCount` | `number` | 否 | 数量 |
| `gift` | `boolean` | 否 | 赠送组件（不参与金额分摊） |

### MallStoreFeatures

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `features` | `object`（见下）\[\] | 是 | 门店功能可用性列表。 |

`features[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `featureCode` | `string` | 是 | — |
| `entitlementCode` | `string` | 是 | — |
| `canUse` | `boolean` | 是 | — |

### MallStoreRef

门店引用；租户与门店都由后端按登录态与路径决定，页面只读

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tenantNo` | `string` | 否 | 租户号（固定 MAIN） |
| `storeNo` | `string` | 否 | 门店号 |

### MallStoreRights

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `items` | `object`（见下）\[\] | 是 | 门店权益及按来源划分的有效区间。 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entitlementCode` | `string` | 是 | — |
| `slices` | `object`（见下）\[\] | 是 | — |

`items[].slices[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `sourceNo` | `string` | 是 | — |
| `startsAt` | `number` | 是 | — |
| `endsAt` | `number,null` | 是 | — |

### MallStorefront

本店能买的商品（按门店经营类型过滤）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `store` | [`MallStoreRef`](#mallstoreref) | 否 | 门店 |
| `businessTypeCode` | `string` | 否 | 门店经营类型 |
| `currency` | `string` | 否 | 本店结算币种；报价按它 |
| `catalogVersion` | `number` | 否 | 目录版本 |
| `canProcure` | `boolean` | 否 | 当前账号能不能为本店采购 |
| `products` | [`MallStorefrontProduct`](#mallstorefrontproduct)\[\] | 否 | 商品 |

### MallStorefrontProduct

列表里的一件商品及其可售 SKU

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `product` | [`MallProductInfo`](#mallproductinfo) | 否 | 商品信息 |
| `skus` | [`MallStorefrontSku`](#mallstorefrontsku)\[\] | 否 | 可售 SKU |

### MallStorefrontSku

列表里的一个可售 SKU

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `sku` | [`MallSku`](#mallsku) | 否 | SKU 版本内容 |
| `readiness` | [`MallReadiness`](#mallreadiness) | 否 | 在线支付口径的可购买判断 |
| `offlineReadiness` | [`MallReadiness`](#mallreadiness) \| `null` | 否 | 门店可用的线下收款方式。 |

### MallSubscriptionVersion

门店当前订阅的并发校验信息。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `free` | [`MallPlanSource`](#mallplansource) \| `null` | 否 | 门店已有的免费方案来源。 |
| `currentPlan` | [`MallPlanSource`](#mallplansource) \| `null` | 否 | 门店当前生效的付费方案来源。 |
| `storeNo` | `string` | 是 | 权益所属门店编号。 |
| `entitlementVersion` | `number,null` | 是 | 升级报价使用的当前权益版本 |

### MallUpgradeQuoteRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `collectionMethod` | [`MallCollectionMethod`](#mallcollectionmethod) | 否 | 冻结升级报价使用的线下收款方式。 |
| `targetPlanVersionNo` | `string` | 是 | 已选 SKU 的套餐方案版本 |
| `targetSkuVersionNo` | `string` | 是 | 门店选中的已发布 SKU 版本 |
| `operationNo` | `string` | 是 | 本次升级报价请求号 |
| `expectedEntitlementVersion` | `number` | 是 | 门店当前权益版本，用于防止按过期权益折算 |
| `currency` | `string` | 是 | 报价币种 |

### ManagementAudit

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `action` | `string` | 是 | Operation recorded for this command or audit entry. |
| `actorKey` | `string` | 是 | Authenticated operator identity recorded by the server. |
| `occurredAt` | `string` | 是 | Time the server recorded the business operation. |

### ManagementAuditPage

类型：`ManagementPage_ManagementAudit`

### ManagementBrandPage

类型：`ManagementPage_Brand`

### ManagementBrandStatusReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `brandNo` | `string` | 是 | Brand identifier; scope identifiers go in the query string or body, never the path. |
| `targetStatus` | `ACTIVE` \| `INACTIVE` | 是 | Requested lifecycle state; server checks permitted transitions. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `reason` | `string` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

### ManagementChainCheckReq

Store chain-change check; the store is the X-Store-No header, not a path or body field.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `action` | `JOIN` \| `LEAVE` \| `SWITCH` | 是 | JOIN a chain, SWITCH to another chain, or LEAVE the current one. |
| `chainNo` | `string,null` | 否 | Destination chain identifier; omitted when leaving. |

### ManagementChainPage

类型：`ManagementPage_Chain`

### ManagementContext

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorKey` | `string` | 是 | Authenticated operator identity recorded by the server. |
| `spaces` | [`ManagementSpace`](#managementspace)\[\] | 是 | Management spaces accessible to the authenticated operator. |
| `canBootstrap` | `boolean` | 是 | Whether the operator may create a management space from an available authority source. |
| `bootstrapSources` | `object`（见下）\[\] | 是 | Accounts the operator may use to establish a management space. |

`bootstrapSources[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `accountNo` | `string` | 是 | Account identifier used as the management-space authority source. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `entityName` | `string` | 否 | Display name of the operating entity providing the authority source. |
| `stores` | `object`（见下）\[\] | 是 | Stores accessible through this management authority source. |
| `paymentMerchants` | `object`（见下）\[\] | 是 | Payment merchants available under the authority-source account. |

`bootstrapSources[].stores[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |

`bootstrapSources[].paymentMerchants[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payMerchantNo` | `string` | 是 | Payment merchant identifier under the operating entity. |

### ManagementGrant

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorLabel` | `string` | 否 | Display label of the operator or grant recipient. |
| `resourceName` | `string` | 否 | Display name of the business resource covered by the grant. |
| `grantNo` | `string` | 是 | Resource-capability grant identifier. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `resourceType` | `string` | 是 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 是 | Business identifier of the resource covered by the capability grant. |
| `permissionCode` | `string` | 是 | Capability code granted for the specified business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `delegatable` | `boolean,number` | 是 | Whether the recipient may delegate this granted capability. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |

### ManagementGrantPage

类型：`ManagementPage_ManagementGrant`

### ManagementGrantReq

Grant one resource capability; the management space travels in the body (09-API设计 §0.6).

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `resourceType` | `string` | 是 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 是 | Business identifier of the resource covered by the capability grant. |
| `permissionCode` | `string` | 是 | Capability code granted for the specified business resource. |
| `delegatable` | `boolean` | 否 | Whether the recipient may delegate this granted capability. |
| `validFrom` | `string` | 否 | Start of the grant's validity window; omitted to use the server default. |
| `validTo` | `string` | 否 | End of the grant's validity window; omitted for an unrestricted end. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |
| `reactivate` | `boolean` | 否 | Whether an existing revoked grant should be reactivated instead of duplicated. |
| `managementNo` | `string` | 否 | Management space (09-API设计 §0.6: never in the path); omitted = the account's own space. |

### ManagementPage_Brand

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`Brand`](#brand)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementPage_Chain

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`Chain`](#chain)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementPage_ManagementAudit

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ManagementAudit`](#managementaudit)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementPage_ManagementGrant

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ManagementGrant`](#managementgrant)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementPage_ManagementRecipient

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ManagementRecipient`](#managementrecipient)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementPage_ManagementResource

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ManagementResource`](#managementresource)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |

### ManagementRecipient

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actorNo` | `string` | 是 | Identity receiving the resource grant. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |

### ManagementRecipientPage

类型：`ManagementPage_ManagementRecipient`

### ManagementResource

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 否 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 否 | Current revision of the resource's management-scope bindings. |

### ManagementResourcePage

类型：`ManagementPage_ManagementResource`

### ManagementSpace

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `canPrepareFinance` | `boolean` | 否 | Whether the authenticated operator may prepare financial permissions for this resource. |
| `canManageLegacy` | `boolean` | 否 | Whether the operator retains management access to legacy resources. |
| `canConfigureBrand` | `boolean` | 否 | Whether the operator may configure the resource's brand binding. |
| `resourceType` | `string` | 否 | Business resource category used to resolve resourceNo and enforce authorization. |
| `resourceNo` | `string` | 否 | Business identifier of the resource covered by the capability grant. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `brandNo` | `string` | 否 | Brand identifier; null when the scope has no brand binding. |
| `entityNo` | `string` | 否 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 否 | Store identifier scoping the requested operation or returned business record. |
| `scopeRevision` | `number` | 否 | Current revision of the resource's management-scope bindings. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `actions` | `string`\[\] | 是 | Actions currently permitted by the server for this resource. |

### ManagementSpaceCreateReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `sourceAccountNo` | `string` | 是 | Authority-source account used to bootstrap the management space. |

### MarkArrivedReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNos` | `string`\[\] | 是 | 批量：一次到货通常是一整批，逐单调用会让通知发成 N 条 |
| `pickupNo` | `string` | 否 | 给哪个自提点登记；**不传 = 当前门店的那个点**。 一个商家两家店两个点是常态（自提点归属到门店之后）。不传且当前门店没有点时 后端会拒 —— 而不是悄悄登记到另一个点上。 |

### MarketingCampaign

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `campaignNo` | `string` | 是 | 活动单号 |
| `merchantNo` | `string` | 是 | 所属商家。活动是店铺级的，不跨店 |
| `type` | [`CampaignType`](#campaigntype) | 是 | 活动类型，决定下面哪几个可选字段有意义 |
| `name` | `string` | 是 | 活动名，展示给用户 |
| `status` | [`CampaignStatus`](#campaignstatus) | 是 | 活动状态 |
| `startAt` | `number` | 是 | 生效开始时间 |
| `endAt` | `number` | 是 | 生效结束时间 |
| `thresholdMinor` | `number` | 否 | 门槛：满多少（最小货币单位）。FLASH / BUY_GIFT 不用 |
| `discountMinor` | `number` | 否 | 优惠额：COUPON / FULL_CUT 用（最小货币单位） |
| `flashPriceMinor` | `number` | 否 | FLASH：活动价（最小货币单位） |
| `buyN` | `number` | 否 | BUY_GIFT：购买件数门槛 N |
| `giftM` | `number` | 否 | BUY_GIFT：赠送件数 M |
| `goodsNos` | `string`\[\] | 是 | 参与商品；空 = 全店 |
| `totalCount` | `number` | 否 | COUPON：发放总量。**预算上限，防止发穿** |
| `takenCount` | `number` | 否 | COUPON：已被领取的数量 |
| `usedCount` | `number` | 是 | 已核销/已使用次数，衡量效果 |
| `storeNo` | `string` | 否 | 只对这家门店生效；**空 = 全主体**（存量活动都是它）。 多门店商家必须看得见 —— 否则两条同名的「开业满减」分不清是哪家店的。 |

### MarketingSummary

营销入口一屏的数字（s01）。全部现算

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `monthDiscountMinor` | `number` | 是 | 本月让利（分），活动 + 券，撤销的不算 |
| `monthOrders` | `number` | 是 | 本月享受过优惠的订单数 |
| `activityRunning` | `number` | 是 | 进行中的活动数 |
| `couponIssuing` | `number` | 是 | 在发的券数 |
| `periodTodayQty` | `number` | 是 | 今天收单中的各期份数之和 |
| `periodTodayCutoffAt` | `number,null` | 否 | 今天最早的截单时刻；没有收单中的期时为空 |
| `periodsShort` | `number` | 是 | 未达起订量、等处理的期数（黄标） |
| `groupsShort` | `number` | 是 | 还差人的团数（黄标） |
| `quotesPending` | `number` | 是 | 等待报价的求团需求数（黄标） |
| `enrollable` | `number` | 是 | 还能报名的平台活动数 |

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

### Member

会员：一个人与这家商家的关系（P1）。 <p>与  {@link  MerchantCustomer }  的分工：那个是按订单实时聚合出来的「谁来过」， 这个是**沉淀下来的关系** —— 有来源、有分层、能挂标签、能被筛出来做活动。 客户页升级为会员页之后，前者只剩跨店总览还在用。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberNo` | `string` | 是 | 会员号 |
| `personNo` | `string` | 是 | 平台人档号。会员挂人不挂账号 —— 商家看不到，但详情页要用它取来源轨迹 |
| `phoneTail` | `string,null` | 否 | 手机号后四位（按尾号找人用）。**永远不会有完整号** —— 需要它的只有平台申诉处置 |
| `phoneMasked` | `string,null` | 否 | 展示用的脱敏号 138****8000，与 C 端同一口径；解不开时是 ****8000 |
| `status` | `string` | 是 | `LEAD` 线索（商家录的、本人还没注册，不可触达）/ `ACTIVE` / `BLOCKED` |
| `source` | `string` | 是 | 首次来源 `ORDER`/`SHARE`/`SCAN`/`MANUAL`/`FAVORITE`/`SEARCH` |
| `level` | `string,null` | 否 | `NEW`/`REGULAR`/`LOYAL`/`SLEEPING`。按主体还是按门店算，取决于主体的经营口径 |
| `firstStoreNo` | `string,null` | 否 | 他从哪家门店进来的 |
| `orderCount` | `number` | 是 | 累计下单数 |
| `totalSpentMinor` | `number` | 是 | 累计消费（分） |
| `d90OrderCount` | `number` | 是 | 近 90 天下单数。**分层判据用它而不是累计** —— 三年前买过十次的人今天是沉睡客 |
| `lastOrderAt` | `number,null` | 否 | 上次下单时刻。空 = 从没下过单（线索会员） |
| `daysSinceLast` | `number,null` | 否 | 距上次下单多少天。按 lastOrderAt 与今天实时算 |
| `reachOptOut` | `boolean` | 是 | 买家关掉了这家店的消息。商家看得到状态，看不到原因 |
| `remark` | `string,null` | 否 | 商家写的备注。**只有商家自己看得到** |
| `joinedAt` | `number` | 是 | 成为会员的时刻 |
| `tagNames` | `string`\[\] | 否 | 他身上的商家标签名（名单卡片第二行）。只在名单接口里有 |

### MemberDetail

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `gradeCode` | `string,null` | 否 | 按当前经营主体规则评定的权益等级。 |
| `levelRuleVersionNo` | `string,null` | 否 | 评定该会员等级所用的规则版本号。 |
| `member` | [`Member`](#member) | 是 | 会员本身 |
| `stores` | [`MemberStoreStat`](#memberstorestat)\[\] | 是 | 他在各门店的往来。单店主体没有这一段 |
| `sources` | [`MemberSourceItem`](#membersourceitem)\[\] | 是 | 来源轨迹：他是怎么来的 |
| `tags` | [`MemberTag`](#membertag)\[\] | 是 | 身上的标签 |
| `lastReach` | [`MemberLastReach`](#memberlastreach) \| `null` | 否 | 最近一次触达（原型 m04）。没发过为空 —— 商家打电话前能先看到上周已经发过一次唤回、而且他来了 |

### MemberLastReach

一个人身上最近的一次触达

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `taskNo` | `string` | 是 | 那一次的批次号，点进去是效果页 |
| `scene` | [`ReachScene`](#reachscene) | 是 | `NOTICE` 公告 / `WAKEUP` 唤回 / `COUPON` 发券通知 |
| `sentAt` | `number` | 是 | 发出时刻 |
| `openedAt` | `number,null` | 否 | 点推送进店的时刻。没来为空 |
| `orderedAt` | `number,null` | 否 | 归到这次的下单时刻。没下为空 |

### MemberMergePreview

合并标签的影响面。**先给商家看这几个数，再让他按** —— 合并不可逆。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `affectedMembers` | `number` | 是 | 会被改到的会员数 |
| `bothTagged` | `number` | 是 | 两个标签都有的人。合并后只保留一条 |
| `referencedActivities` | `number` | 是 | 引用了这个标签的活动数。**合并前要看** —— 合并不可逆，而活动的受众条件会跟着变 |
| `applied` | `boolean` | 是 | false = 这只是试算，没有落库 |

### MemberSegment

人群：一组筛选条件，可命名保存、反复用。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segmentNo` | `string` | 是 | 人群号 |
| `name` | `string` | 是 | 人群名 |
| `scopeStoreNo` | `string,null` | 否 | 限定门店。空 = 全主体 |
| `rule` | [`MemberSegmentRule`](#membersegmentrule) | 是 | 筛选条件。存的是 JSON —— 条件会长，拆成列的话每加一个维度都要改表 |
| `lastCount` | `number` | 是 | 上次算出来命中多少人 |
| `countedAt` | `number,null` | 否 | 上次算的时刻。**人群是快照不是实时** —— 中间新来的人不在里面 |

### MemberSegmentDetail

人群详情：条件 + 此刻人数（当场算）+ 用在哪。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `segment` | [`MemberSegment`](#membersegment) | 是 | 人群本身 |
| `matched` | `number` | 是 | 此刻命中（当场算，不是 `lastCount`） |
| `reachable` | `number` | 是 | 其中收得到消息的 |
| `activities` | [`AudienceRef`](#audienceref)\[\] | 是 | 引用它的未结束活动 |
| `couponIssues` | [`AudienceRef`](#audienceref)\[\] | 是 | 按它发过的券（最近 20 批） |

### MemberSegmentPreview

人群试算。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `count` | `number` | 是 | 条件命中多少人 |
| `reachable` | `number` | 是 | 其中**能真正收到东西**的有多少（线索会员与已退订的人进不了受众）。只显示 count 的话，商家在人群页看到 120、发放页发出 96，会以为发漏了 |

### MemberSegmentRule

人群条件。**只存号**（标签号/门店号）—— 标签改名之后条件还得成立

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `level` | `string,null` | 否 | 会员等级 |
| `source` | `string,null` | 否 | 来源类型 |
| `status` | `string,null` | 否 | 状态 |
| `tagNos` | `string`\[\] | 否 | **取交集**：选两个标签是「都要满足」。界面上写「同时含以下标签」 |
| `lastOrderBefore` | `number,null` | 否 | 上次下单**早于**这个时刻。用来筛沉睡客 |
| `lastOrderAfter` | `number,null` | 否 | 上次下单**晚于**这个时刻。用来筛活跃客 |
| `spentMin` | `number,null` | 否 | 累计消费下限（分）。空 = 不限 |
| `spentMax` | `number,null` | 否 | 累计消费上限（分）。空 = 不限 |
| `reachTaskNo` | `string,null` | 否 | 限定某一次触达里的人（效果页「没来的存人群 / 下单的打标签」） |
| `reachOutcome` | `string,null` | 否 | 与 `reachTaskNo` 配用：`ORDERED` 下了单的 / `OPENED` 来了的 / `NOT_OPENED` 没来的；空 = 那次发到的所有人 |

### MemberSetting

会员经营口径（P3）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activeGradeVersionNo` | `string,null` | 否 | 当前发布的权益等级规则版本号。 |
| `gradeThresholds` | `object`（见下）\[\] | 否 | 各权益等级的累计成交订单数下限。 |
| `memberScope` | `string` | 是 | `ENTITY` 按主体（默认）/ `STORE` 按门店 |
| `autoJoinOnOrder` | `boolean` | 是 | 支付成功自动入会。关掉之后只剩手工录入与本人主动加入 |
| `sleepDays` | `number` | 是 | 分层口径（平台统一，商家只读）：超过这么多天没下单算沉睡 |
| `loyalD90Orders` | `number` | 是 | 近 90 天至少这么多单算熟客 |
| `regularD90Orders` | `number` | 是 | 近 90 天至少这么多单算常客；再少是新客 |
| `levelComputedAt` | `number,null` | 否 | 上一次按口径重算的时刻；从没跑过为 null |

`gradeThresholds[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | — |
| `minOrders` | `number` | 是 | — |

### MemberSourceItem

一次来源。**谁发的链接**要写出来，否则分享激励没法结算，商家也不知道该谢谁

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `sourceType` | `string` | 是 | 这一次是怎么来的（扫码 / 分享 / 商家录入 / 活动） |
| `storeNo` | `string,null` | 否 | 发生在哪家店 |
| `linkNo` | `string,null` | 否 | 分享链接号 |
| `inviterUserNo` | `string,null` | 否 | **谁发的链接**。不写出来的话分享激励没法结算，商家也不知道该谢谁 |
| `inviterRole` | `string,null` | 否 | 分享人的身份（顾客 / 店员）—— 结算口径不同 |
| `operatorNo` | `string,null` | 否 | 商家录入时的经手人 |
| `activityNo` | `string,null` | 否 | 来自哪个活动 |
| `isFirst` | `boolean` | 是 | 是不是首次进店。首次那一条决定了这个会员算谁带来的 |
| `occurredAt` | `number` | 是 | 发生时刻 |

### MemberStats

会员四层人数 + 两个提醒数。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `newCount` | `number` | 是 | 新客数 |
| `regularCount` | `number` | 是 | 回头客数 |
| `loyalCount` | `number` | 是 | 忠实客数 |
| `sleepingCount` | `number` | 是 | 沉睡客数 |
| `reachable` | `number` | 是 | 可触达人数（排除线索、拉黑、已退订） |
| `newThisMonth` | `number` | 是 | 本月新增会员 |
| `unlinkedBuyers` | `number` | 是 | 未绑手机号、因此没计进会员的买家数 |
| `levelComputedAt` | `number,null` | 否 | 上一次按口径每日重算分层的时刻（毫秒）。从没跑过为 null。 会员页据此写「09-19 03:00 按口径重算」—— 商家看到昨天的常客今天变沉睡，知道不是数据错了 |

### MemberStoreStat

他在某一家门店的往来。单店主体没有这一段

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 发生在哪家店 |
| `orderCount` | `number` | 是 | 累计下单数 |
| `totalSpentMinor` | `number` | 是 | 累计消费（分） |
| `lastOrderAt` | `number,null` | 否 | 上次下单时刻。空 = 从没下过单（线索会员） |
| `isFirstStore` | `boolean` | 是 | 他是从这家店进来的 |

### MemberTag

会员标签。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tagNo` | `string` | 是 | 标签号 |
| `name` | `string` | 是 | 人群名 |
| `tagType` | `string` | 是 | `SYS` 系统算的（只读）/ `MCH` 商家自己的 |
| `status` | `string` | 是 | `ACTIVE` / `DISABLED` 停用（老的还在、新的打不上）/ `MERGED` 已并入别的标签 |
| `count` | `number` | 是 | 打了多少人。服务端 COUNT 出来的，不是冗余列 |

### MemberTagUsage

一个标签用在哪。**停用或合并前先给商家看** —— 引用它的活动会跟着受影响。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tag` | [`MemberTag`](#membertag) | 是 | 标签本身（含人数） |
| `newThisMonth` | `number` | 是 | 本月新打上的人数 |
| `activities` | [`AudienceRef`](#audienceref)\[\] | 是 | 受众里引用它的未结束活动 |
| `segments` | [`MemberSegment`](#membersegment)\[\] | 是 | 条件里含它的人群 |

### MerchantAfterSaleWorkItem

售后工作台行；订单摘要用于展示关联商品与金额。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `afterSale` | [`AfterSale`](#aftersale) | 是 | 售后单 |
| `order` | [`Order`](#order) | 是 | 所属订单 |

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

### MerchantApplyReqBody

入驻申请。字段与共享层的 `MerchantApplyReq` 一致，这里只是给契约一个稳定的 DTO 名

类型：`MerchantApplyReq`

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

### MerchantCoupon

商家自己的券（P4，新模型 `pmt_coupon`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `couponNo` | `string` | 是 | 券模板号 —— 一张券和它的模板是两个对象 |
| `title` | `string` | 是 | 券名，买家在券包里看到的就是它 |
| `benefitMode` | `string` | 是 | `CASH` 现金 / `PERCENT` 折扣 / `GIFT` 兑换 / `FREE_SHIP` 免运费 |
| `benefitValue` | `number` | 是 | CASH = 面额（分）；PERCENT = **万分比**，8500 表示八五折（顾客付 85%） |
| `benefitCapMinor` | `number,null` | 否 | 折扣封顶（分）。PERCENT 必填 —— 不封顶的敞口随订单金额无限放大 |
| `benefitRef` | `string,null` | 否 | GIFT 兑换哪件商品 |
| `minAmountMinor` | `number,null` | 否 | 用券门槛：订单满多少分。空 = 无门槛 |
| `minQty` | `number,null` | 否 | 用券门槛：订单满几件。与 minAmountMinor **同时生效**，不是二选一 |
| `scopeType` | `string` | 是 | `ALL` / `STORE` / `CATEGORY` / `GOODS`。**下单抵扣的券只能是前两种** |
| `scopeRefs` | `string`\[\] | 是 | 限定到哪些类目号或商品号，随 scopeType 变 |
| `scopeDesc` | `string,null` | 否 | 适用范围的**文案**。⚠️ 只是给人看的一句话，**不是校验依据** —— 判的是 scopeType/scopeRefs |
| `validityMode` | `string` | 是 | `ABSOLUTE` 固定起止 / `RELATIVE` 领取后 N 天 |
| `startAt` | `number,null` | 否 | 生效时刻（毫秒）。FIXED 用 |
| `endAt` | `number,null` | 否 | 失效时刻（毫秒）。FIXED 用 |
| `validDays` | `number,null` | 否 | 领取后有效天数。RELATIVE 用 |
| `issueMode` | `string` | 是 | `CENTER` 领券中心 / `TARGETED` 定向发 / `ACTIVITY` 活动发 |
| `redeemMode` | `string` | 是 | `ORDER` 下单抵扣 / `STORE_CODE` 到店出示核销 |
| `timesTotal` | `number` | 是 | 一张能用几次。>1 就是次卡（豆浆 5 杯） |
| `totalCount` | `number,null` | 否 | 发行量。空 = 不限（只有定向发放允许） |
| `receivedCount` | `number` | 是 | 已领取数 |
| `perUserLimit` | `number` | 是 | 每人最多领几张 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 发行量 × 单张最大优惠。 **建券页要显示它** —— 商家填「1000 张 × 20 元」时心里想的是「发 1000 张」， 不是「最多赔两万」。 |
| `status` | `string` | 是 | `ACTIVE` / `PAUSED` 暂停发放（已领的不受影响）/ `ENDED` |
| `usedTimes` | `number` | 是 | 已核销次数（下单抵扣与到店核销都算，已回退的不算）。次卡按次、其余一张一次 |
| `spentMinor` | `number` | 是 | 已支出（最小货币单位）：核销时实际减掉的钱之和 |

### MerchantCustomer

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `userNo` | `string,null` | 否 | 客户注册账号业务号；匿名客户为空 |
| `nickname` | `string` | 是 | 客户昵称 |
| `avatar` | `string` | 是 | 客户头像 |
| `orderCount` | `number` | 是 | 在本店的累计下单次数 |
| `totalSpentMinor` | `number` | 是 | 在本店的累计消费额（最小货币单位） |
| `lastOrderAt` | `number` | 是 | 最近一次下单时间 |
| `daysSinceLast` | `number` | 是 | 距上次下单天数 |
| `silent` | `boolean` | 是 | 沉默客户：曾经常来、最近没来。**这是店主唯一能立刻行动的信号** |
| `source` | [`TrafficSource`](#trafficsource) | 是 | 客流来源：他是你自己带来的，还是平台分配的 |

### MerchantFeedback

「我的回报」一条（`GET /biz/feedback/mine`）。时间是 ISO-8601 字符串，不是毫秒数

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `feedbackNo` | `string` | 是 | 回报号，即客服工单号（TK…） |
| `category` | [`FeedbackCategory`](#feedbackcategory) | 是 | 分类 |
| `description` | `string` | 是 | 描述原文 |
| `status` | [`FeedbackStatus`](#feedbackstatus) | 是 | 处理状态 |
| `reply` | `string,null` | 是 | 客服回复；没回复为 null |
| `storeNo` | `string,null` | 是 | 提交时所在门店（核对属于本账号才存） |
| `createdAt` | `string` | 是 | 提交时间（ISO-8601 UTC） |
| `repliedAt` | `string,null` | 是 | 回复时间（ISO-8601 UTC）；没回复为 null |

### MerchantFulfillmentChange

履约方式变更结果。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `order` | [`Order`](#order) | 是 | 更新后的订单摘要 |
| `version` | `number` | 是 | 新的并发更新版本 |

### MerchantFulfillmentOption

门店订单可切换的履约选项。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `fulfillment` | `string` | 是 | 履约方式 |
| `allowed` | `boolean` | 是 | 当前门店是否允许选择 |
| `reason` | `string,null` | 是 | 不允许时的原因 |

### MerchantFulfillmentOptions

当前履约方式及可选项。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `subOrderNo` | `string` | 是 | 门店子订单号 |
| `currentFulfillment` | `string` | 是 | 当前履约方式 |
| `version` | `number` | 是 | 并发更新版本 |
| `options` | [`MerchantFulfillmentOption`](#merchantfulfillmentoption)\[\] | 是 | 本门店可选的履约方式 |

### MerchantInventoryTrace

订单库存追溯：当前状态、事件投递和实物出入账事实。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Order identifier whose inventory lifecycle is being audited. |
| `syncEvents` | `object`（见下）\[\] | 是 | Inventory synchronization events associated with this order. |
| `reservations` | `object`（见下）\[\] | 是 | Physical stock reservations associated with this order. |

`syncEvents[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `aggregateId` | `string` | 是 | Event aggregate that produced this synchronization. |
| `eventType` | `string` | 是 | Inventory or order event type. |
| `source` | `string` | 是 | System that requested or handled the synchronization. |
| `status` | [`InventorySyncEventState`](#inventorysynceventstate) | 是 | Delivery state of the synchronization event. |
| `outboxMode` | [`InventoryOutboxMode`](#inventoryoutboxmode) | 是 | Outbox implementation that persisted the event. |

`reservations[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reservationId` | `string` | 是 | Inventory reservation identifier. |
| `ownerId` | `string` | 是 | Business owner identifier for the reservation. |
| `status` | `string` | 是 | Current lifecycle state of the reservation. |
| `lifecycleVersion` | `number,null` | 是 | Version used to detect concurrent lifecycle updates. |
| `outboundNo` | `string,null` | 是 | Outbound document that issued the reserved stock, if issued. |
| `createdAt` | `string,null` | 是 | Reservation creation time. |
| `lines` | `object`（见下）\[\] | 是 | Per-item quantities and issue/return history. |

`reservations[].lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `lineNo` | `number` | 是 | Line number within the reservation. |
| `fulfillmentRef` | `string,null` | 是 | Fulfillment reference linked to this reservation line, if present. |
| `itemId` | `string` | 是 | Inventory item identifier. |
| `locationId` | `string` | 是 | Physical location identifier. |
| `reservedQty` | `number` | 是 | Quantity originally reserved. |
| `issuedQty` | `number` | 是 | Quantity issued to fulfillment. |
| `releasedQty` | `number` | 是 | Quantity released without being issued. |
| `outboundNo` | `string,null` | 是 | Outbound document identifier for issued quantity. |
| `issuedAt` | `string,null` | 是 | Time the reservation line was issued, if issued. |
| `updatedBy` | `string,null` | 是 | Staff or process that last updated the issue record. |
| `issueLedger` | `object`（见下）\[\] | 是 | Immutable inventory ledger rows generated by issuing this line. |
| `returns` | `object`（见下）\[\] | 是 | Returns received against this reservation line. |

`reservations[].lines[].issueLedger[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | Inventory ledger row identifier. |
| `docNo` | `string` | 是 | Inventory document that recorded the quantity change. |
| `reasonCode` | `string` | 是 | Business reason code for the quantity change. |
| `qtyDelta` | `number` | 是 | Signed quantity change recorded by the ledger. |
| `balanceBefore` | `number` | 是 | Stock balance before applying this ledger entry. |
| `balanceAfter` | `number` | 是 | Stock balance after applying this ledger entry. |
| `operator` | `string,null` | 是 | Human-readable operator name, if available. |
| `createdBy` | `string,null` | 是 | Creator identifier, if available. |
| `occurredAt` | `string` | 是 | Business occurrence time of the ledger entry. |

`reservations[].lines[].returns[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receiptNo` | `string` | 是 | Inventory receipt identifier. |
| `afterSaleNo` | `string` | 是 | After-sale case associated with the return. |
| `qty` | `number` | 是 | Returned quantity received into inventory. |
| `quality` | `string` | 是 | Quality classification recorded at receipt. |
| `locationId` | `string` | 是 | Physical location that received the return. |
| `inboundNo` | `string` | 是 | Inbound document generated for the return. |
| `createdBy` | `string,null` | 是 | Staff or process that created the receipt. |
| `createdAt` | `string` | 是 | Receipt creation time. |

### MerchantLoginReqBody

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `grantType` | [`GrantType`](#granttype) | 是 | 登录方式。**商家池与 C 端用户池是两套账号**，同一手机号登两端是两个身份 |
| `principal` | `string` | 是 | `WX_MINI`: wx.login code；`PHONE_OTP`: 手机号 |
| `credential` | `string` | 否 | `PHONE_OTP`: 验证码 |
| `agreed` | `boolean` | 否 | 是否勾选了用户协议与隐私政策 —— 注册的合规前置，服务端要留痕。 登录页一直在发（`{ ...req }` 把 `LoginReq.agreed` 带了出去）， **漏的是这里没声明**，于是生成的 OpenAPI 里没有它，而后端 `LoginReq` 有。 这类漏声明比漏发更难发现：联调时一切正常，直到有人照着 spec 写另一个客户端。 |

### MerchantLoginResp

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `token` | `string` | 是 | 访问令牌。**商家池与 C 端用户池是两套账号**，token 不通用 |
| `merchant` | [`MerchantProfile`](#merchantprofile) | 是 | 商家档案 |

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

### MerchantOrderActionKind

枚举取值：

- `AFTER_SALE`
- `RECEIVE_PAYMENT`
- `FULFILL`
- `VERIFY`

### MerchantOrderWorkItem

商家订单待办行；订单事实与需要执行的动作同时返回。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `order` | [`Order`](#order) | 是 | 订单摘要 |
| `actionKind` | [`MerchantOrderActionKind`](#merchantorderactionkind) | 是 | 当前订单待办动作 |
| `priority` | `number` | 是 | 待办优先级 |
| `afterSaleNo` | `string,null` | 是 | 关联售后单号 |
| `afterSaleStatus` | `string,null` | 是 | 关联售后单状态 |

### MerchantPlan

我的增值包（B-11.13，`GET /biz/plan`）。 <p>与运营端那份（`MerchantPlanRow`）刻意是两个类型：运营看的是「这家商家买了什么」， 商家看的是「我有什么、还差什么、能不能试」。挤成一个的结果是商家侧要接一堆 用不上的字段（授予方、降级时间、额度来源），而它们每一个都会被端上误读成给他看的。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planCode` | `string` | 是 | 档位码。**文案用 `planName`，不要按 code 自己映射** —— 运营改了名端上不会跟着变 |
| `planName` | `string` | 是 | 档位显示名（「成长版」） |
| `status` | [`PlanStatus`](#planstatus) | 是 | ACTIVE 生效中 / GRACE 宽限期（**能力全保留**，7 天）/ EXPIRED 已过期并降级。 <p>GRACE 要显示成「即将到期，请尽快续费」而**不是**「已失效」： 他的门店、子账号、跨店数据一样都没少，这时候说失效只会让他打客服电话。 |
| `startAt` | `number,null` | 否 | 订阅起始时间（毫秒）。null = 还没有过任何订阅 |
| `expireAt` | `number,null` | 否 | 到期时间（毫秒）。null = 不到期（免费档） |
| `storeQuota` | `number` | 是 | 生效门店额度 |
| `storeUsed` | `number` | 是 | 已用门店数。**后端算，只数营业中的店** —— 端上自己数会与建店那道闸的口径分岔 |
| `staffQuota` | `number` | 是 | 生效子账号额度 |
| `staffUsed` | `number` | 是 | 已用子账号数（不含老板本人） |
| `crossStoreStats` | `boolean` | 是 | 有没有跨店总览与对比 |
| `trialUsed` | `boolean` | 是 | 试用是否已用过。**一主体一次，永不回退** |
| `trialTier` | `string,null` | 否 | 可试用的目标档位码；null = 现在不能试用（已用过 / 已经是付费档 / 平台没配试用）。 <p>端上按它决定要不要显示「免费试用」按钮 —— 不要自己用 `planCode === 'FREE' && !trialUsed` 推：那会漏掉「平台把试用天数配成 0」这种情况。 |
| `trialDays` | `number,null` | 否 | 试用天数，配合 `trialTier` 显示「免费试用 14 天」 |
| `suspendedStores` | `string`\[\] | 是 | 因降级被压成只读的门店名。 <p>**只含平台压的那几家**，商家自己停用的不在里面 —— 页面要写明是「哪几家」：只说「部分门店已停用」，他得自己一家家点开去找。 |
| `tiers` | [`PlanTier`](#plantier)\[\] | 是 | 三档对比，顺序即展示顺序（后端按 sort 排好） |
| `suspendedStoreDetails` | [`SuspendedStore`](#suspendedstore)\[\] | 否 | 同 `suspendedStores` 那几家，带门店号与未完成订单数。 `suspendedStores` 保持门店名数组不变（老端直接 join 显示它），新端读这个。 |
| `graceUntil` | `number,null` | 否 | 宽限期截止（epoch 毫秒）= 到期 + 7 天；`EXPIRED` 或没有到期日为 null。 **后端算好给**，端上不要再按「到期 + 7 天」自己推。 |

### MerchantProfile

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `industry` | `string,null` | 否 | 经营行业代码；旧档案未填写时为空 |
| `description` | `string,null` | 否 | 商家介绍；旧档案未填写时为空 |
| `currentStoreNo` | `string,null` | 否 | 当前会话选中的门店，没有可进入门店时为空 |
| `account` | `string,null` | 否 | 登录账号标识，支持手机或邮箱 |
| `subjectKind` | `string,null` | 否 | 会话主体类别（USR个人账号 / MCH商家身份） |
| `currentIdentity` | [`MerchantSessionIdentity`](#merchantsessionidentity) \| `null` | 否 | 当前选中的登录身份；账号尚未进入商家身份时为空 |
| `userNo` | `string,null` | 否 | 账号用户编号，用于跨身份保留个人设置 |
| `merchantNo` | `string` | 是 | 商家单号 |
| `name` | `string` | 是 | 店铺名 |
| `logo` | `string` | 是 | 店铺 logo |
| `status` | [`MerchantStatus`](#merchantstatus) | 是 | 入驻审核状态。非 ACTIVE 时 B 端只能看到入驻流程页 |
| `subject` | [`MerchantSubject`](#merchantsubject) | 是 | 主体类型 |
| `tier` | [`MerchantTier`](#merchanttier) | 是 | 商家分层。一期恒为 SMALL |
| `phone` | `string` | 是 | 登录手机号，也是商家账号的主标识 |
| `displayName` | `string` | 否 | 当前登录账号的显示名（用户名）。空=没设过，端上显示「未设置」 |
| `isPickupPoint` | `boolean` | 是 | 是否承接自提点 —— 决定 B 端是否出现「履约台」入口（ADR-005） |
| `pickupNo` | `string` | 否 | 承接的自提点单号。`isPickupPoint=true` 时有值 |
| `rejectReason` | `string` | 否 | 驳回原因，status=REJECTED 时有值 |
| `favoriteCount` | `number` | 否 | 被顾客收藏的次数。后端一直在发（`MerchantProfileVO`），契约此前没接 —— 数据到端上就没了，而且不报错。店主看得见这个数才知道「关注我的人」在涨。 |
| `fundsMode` | [`FundsMode`](#fundsmode) | 否 | 资金路径。**B 端价格字段叫什么由它决定** —— 归集（钱进平台账户）下平台是销售主体、最终售价平台定，商家填的是「期望收购价」； 直连下他自己就是销售主体，那就是「售价」。 判据用它而不是门店的 `businessMode`：与积分能力同一根轴 —— **责任跟着钱走**。 还没进件的申请人为空：那时资金路径尚未确定， 猜一个默认值会让他在入驻页看到一个还轮不到他的字段名。 |
| `agreementPending` | `boolean` | 否 | <b>《商家服务协议》还没人勾</b>（三期）。 <p>只在**代填的单子**上为真 —— 运营代商家进件时不能替商户勾协议。 <p>⚠️ **不是「agreed_at 为空」**：存量单子这一列同样全是空的 （协议勾选此前从没落过库），那样判会让全体存量商家明天一早都看到 一条「你还没同意协议」，而他们当初确实勾过、只是没人记下来。 一条对所有人恒亮的提示等于没有提示。 <p>当前**只提示不拦截**：今天没有提现可挂，而拦上架或拦收款会打断 一家已经审核通过的店的生意 —— 协议没勾是平台流程造成的（运营代填）。 |

### MerchantRole

一个角色：6 个平台预置（只读）+ 商家自定义（V71）。 **权限码的中文说明由后端给**（`permLabels`），前端不抄一份 —— 抄的那份迟早与权限码本身漂开，而漂开的表现是 「界面写着能改库存，实际打不通」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码。预置是 `OWNER`/`MANAGER`… ，自定义是生成的业务键 —— **别拿它给店主看** |
| `name` | `string` | 是 | 显示名。预置角色也有 —— 别拿 `MANAGER` 直接给店主看 |
| `builtin` | `boolean` | 是 | 平台预置：**只读**，要改先「复制为自定义角色」 |
| `assignable` | `boolean` | 否 | 当前门店是否允许新分配。关闭后已授权员工仍可使用。 |
| `perms` | `string`\[\] | 是 | 这个角色带的权限码。老板那行是 `["*"]`（全部），别按长度当权限数 |
| `permLabels` | `string`\[\] | 是 | 与 `perms` 一一对应的中文短说明 |
| `usedBy` | `number` | 是 | 几个人在用。删除按钮据此禁用，并且要显示出来 |

### MerchantSessionIdentity

正式认证接口选择的身份，与门店授权角色分别保存。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `identityNo` | `string` | 是 | 身份业务编号 |
| `type` | `string` | 是 | 身份类别，取服务端当前协议值 |
| `merchantNo` | `string` | 是 | 所属商家编号 |
| `merchantName` | `string` | 是 | 所属商家展示名 |
| `entityCount` | `number` | 是 | 该身份能访问的经营实体数 |
| `role` | `string` | 是 | 身份角色展示码 |
| `roleCodes` | `string`\[\] | 是 | 授予该身份的角色码集合 |
| `storeCount` | `number` | 是 | 该身份能访问的门店数 |

### MerchantSpecDim

「我的规格」里的一条自建维度。 <p>与  {@link  SpecTemplate }  的差别是**视角**：那个回答「建品时能挑什么」， 这个回答「我拥有什么、能改什么、动它会影响多少」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `dimNo` | `string` | 是 | 规格维度号 |
| `name` | `string` | 是 | 名称 |
| `valueCount` | `number` | 是 | 这个维度下的取值数（含平台档位 + 自己加的） |
| `usedCount` | `number` | 是 | 用在几件商品上。**按规格组名统计** —— 存量商品的规格快照里只有名字， 没有维度编号（那个字段是后加的），按编号统计的话老商品一件都算不进来， 而「停用它会影响什么」问的恰恰是历史。 |
| `status` | [`SpecTemplateStatus`](#spectemplatestatus) | 是 | ACTIVE 在用 / ARCHIVED 已归档（不再出现在选择器里，历史商品的快照照旧） |
| `dimUsed` | `number` | 是 | 已建 / 上限。摆出来，而不是等他建到第 11 个才被拒 |
| `dimQuota` | `number` | 是 | 维度配额上限，按档位取 |
| `valueQuota` | `number` | 是 | 取值配额上限 |
| `values` | [`SpecOption`](#specoption)\[\] | 是 | 这个维度下的取值 |

### MerchantStaff

商家员工（B 端账号 + 他在各门店的角色）。 <p>**逐店授权**：A 店店长可以同时是 B 店店员 —— 老店的店长去新店帮忙， 但新店不归他管，这是小连锁的常态。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mchAccountNo` | `string` | 是 | 商家账号号。**不叫 staffNo** —— 那个名字被平台运营占着，两者是不同的人 |
| `displayName` | `string` | 否 | 姓名（老板自己写的，如「小张」）。**认人靠它** —— 一列号码谁也分不清。为空时端上回落 `loginPhone`。 |
| `loginPhone` | `string,null` | 是 | 登录手机号。仅用邮箱的员工可为空。 |
| `loginEmail` | `string,null` | 否 | 管理员登记的登录邮箱。 |
| `employeeCode` | `string,null` | 否 | 主体内唯一的员工编号，保留前导零。 |
| `emailVerified` | `boolean` | 否 | 员工是否已绑定邮箱登录身份。 |
| `isOwner` | `boolean` | 是 | 老板。**不受门店授权限制**，他的店都归他管 |
| `status` | [`StaffStatus`](#staffstatus) | 是 | ACTIVE / DISABLED |
| `roles` | [`StoreRole`](#storerole)\[\] | 是 | 他在各门店的角色。老板为空 —— 不是"没授权"，是"不需要授权" |
| `accountKind` | `CONTACT` \| `STORE_ONLY` | 否 | 帐号类型（19 号方案 §15）：CONTACT 有手机或 Email / STORE_ONLY 门店型，只能门店代码登录（Pocket） |
| `pwdChangeRequired` | `boolean` | 否 | 拿着临时密码、还没改过（「待改密碼」） |
| `tempPassword` | `string` | 否 | 只在新建门店型员工那一次响应里有：临时密码原文（10 位），之后查不到 |
| `tempPasswordExpiresAt` | `string` | 否 | 临时密码过期时间（24 小时） |

### MerchantStats

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `todayOrders` | `number` | 是 | 今日订单数（自然日，按市场本地时区切分） |
| `todayGmvMinor` | `number` | 是 | 今日成交额（最小货币单位） |
| `monthOrders` | `number` | 是 | 本月订单数 |
| `monthGmvMinor` | `number` | 是 | 本月成交额（最小货币单位） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 统计口径的币种 |
| `rating` | `number` | 是 | 店铺综合评分，0–5 |
| `ratingCount` | `number` | 是 | 参与评分的评价条数 |
| `ownedTrafficRate` | `number` | 是 | 自带客流占比（trafficSource=MERCHANT_OWNED），决定费率档（ADR-004 §6） |
| `visitPv7d` | `number` | 是 | 近 7 天到访**次数**（PV，§6）。扫码进店的次数，**主体级**聚合名下全部门店。 单店商家 = 门店级；多店看到的是合计。 |
| `visitUv7d` | `number` | 是 | 近 7 天到访**人数**（UV）。user 回落 device 去重 |

### MerchantStatus

商家在 B 端的**综合状态**：既要表达「还没入驻成功」，也要表达「已经在经营」。 ⚠️ 它是一个**展示用的合并视图**，底下是两条互不相干的生命周期：   · 审核（`MerchantApplyStatus`）—— 商家还不存在时的事，归 `usr_merchant_apply`   · 经营（ACTIVE / SUSPENDED）—— 商家已存在之后的事，归 `usr_merchant.status` B 端首页要在一个地方回答「我现在能不能做生意」，所以合并； 但**库里绝不能合并** —— 一旦合并，「驳回一份申请」和「封禁一家店」就共用取值， 而这两件事的操作人、审计口径、可逆性全都不同。

枚举取值：

- `NONE`
- `APPLYING`
- `REVIEWING`
- `REJECTED`
- `PENDING_LICENSE`
- `ACTIVE`
- `SUSPENDED`

### MerchantSubject

枚举取值：

- `NATURAL_PERSON`
- `INDIVIDUAL`
- `ENTERPRISE`

### MerchantTier

商家分层。为「流量起来后引入大商家」预留，一期只用 SMALL（ADR-004 §7）

枚举取值：

- `SMALL`
- `MEDIUM`
- `LARGE`

### MerchantTodo

工作台待办。**数字即入口** —— 商家打开 App 只想知道「有几件事要我做」

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `toShip` | `number` | 是 | 待发货单数（EXPRESS 履约） |
| `toDeliver` | `number` | 是 | 待自送单数（商家自送履约） |
| `toStock` | `number` | 是 | 待备货单数（自提单已付款，货还没送到自提点）。**按门店算**，这是供货方的活。 与  {@link  toPick }  是同一批单的两头，**两个数不相等**： 买家常常选别家的自提点。`toPick` 按自提点算（我要在点上分多少）， 这一个按门店算（我要送出去多少）。 |
| `toVerify` | `number` | 是 | 待核销单数（自提到货、买家还没来取） |
| `toPick` | `number` | 是 | 待分拣单数（到货后按商品汇总点数） |
| `afterSale` | `number` | 是 | 待处理售后单数 |
| `toReply` | `number` | 是 | 待回复的评价数 |
| `quotable` | `number` | 是 | 可报价的求团需求数 |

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

### MonthlyReport

按月营收（`GET /biz/report/monthly`）。 <p>与对账单的分工：那一个是**单期对账**，逐笔能还原到订单号，是争议时说得清的那份； 这一个是**跨月趋势**，并补上对账单答不了的订单数。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `months` | `number` | 是 | 回看几个月（含本月） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 币种 |
| `statsThrough` | `string,null` | 是 | 日结算到哪一天（`yyyy-MM-dd`）。**本月那一行多半不全** —— 日结只算到 T-1 |
| `totalOrders` | `number` | 是 | 区间合计单量 |
| `totalNetMinor` | `number` | 是 | 区间合计应结（分） |
| `rows` | [`MonthlyReportRow`](#monthlyreportrow)\[\] | 是 | 逐月，**新的月在前** |

### MonthlyReportRow

按月营收的一行（B 端报表 R2）。 ⚠️ **`orders` 正是对账单答不了的那一个** —— `Statement` 只有 `billCount` （结算笔数），与「这个月多少单」不是一回事。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `month` | `string` | 是 | `yyyy-MM` |
| `orders` | `number` | 是 | 成交单量 |
| `gmvMinor` | `number` | 是 | 成交额（分） |
| `refundOrders` | `number` | 是 | 当月**发生**的退款笔数（按退款日归属，不回冲原单那月） |
| `refundMinor` | `number` | 是 | 当月发生的退款额（分） |
| `commissionMinor` | `number` | 是 | 佣金（分） |
| `serviceFeeMinor` | `number` | 是 | 履约服务费（分） |
| `freightIncomeMinor` | `number` | 是 | 运费收入（分） |
| `netMinor` | `number` | 是 | 应结（分） |

### MyDebt

我的欠款。 ⚠️ **与保证金方向相反**：保证金是商家自己的钱，欠款是欠平台的。 端上不要把两者放在一起算成一个「账户余额」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `balanceMinor` | `number` | 是 | 当前欠款（分）。**0 = 没有欠款，整块不显示** —— 绝大多数商家从没欠过 |
| `txns` | [`MyDebtTxn`](#mydebttxn)\[\] | 是 | 流水，时间倒序。**余额从流水推得出来**，对不上时信流水 |

### MyDebtTxn

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `txnNo` | `string` | 是 | 流水号 |
| `txnType` | [`DebtTxnType`](#debttxntype) | 是 | INCUR 产生 / OFFSET 货款抵扣 / DEPOSIT 保证金抵扣 / WRITE_OFF 核销 |
| `amountMinor` | `number` | 是 | **有符号**：产生为正、偿还为负 |
| `balanceAfterMinor` | `number` | 是 | 这一笔之后的欠款余额 |
| `sourceType` | `string` | 否 | 源单类型，如 REFUND |
| `sourceNo` | `string` | 否 | 源单号 —— 商家问「为什么欠」，答案在这里 |
| `batchNo` | `string` | 否 | 从哪一批扣的 —— 商家问「扣哪了」，答案在这里 |
| `reason` | `string` | 否 | 记这一笔的理由，**给商家看的原话** |
| `at` | `number` | 是 | 发生时刻（毫秒） |

### MyQualifications

「我的资质」这一页要的三份数据。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`Qualification`](#qualification)\[\] | 是 | 我已经有的资质 |
| `grantedCodes` | `string`\[\] | 是 | 已获授权的类目码。端上据此把「已解锁 / 待授权」标出来 |
| `catalog` | [`AuthCodeInfo`](#authcodeinfo)\[\] | 是 | 平台的门槛码字典：哪些码要哪一类证 |

### MySettleBatch

我的账期批次。**商家问的是「这一批什么时候放、卡在哪」**。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entityNo` | `string` | 否 | 结算批次所属经营主体 |
| `periodFrom` | `number` | 否 | 结算周期起点，Unix毫秒 |
| `freezeExpireAt` | `number,null` | 否 | 冻结截止时刻，Unix毫秒；无冻结时为空 |
| `grossMinor` | `number` | 否 | 本批结算基数，最小货币单位 |
| `reconScope` | `string,null` | 否 | 对账范围标识，服务端冻结值 |
| `blockedAt` | `number,null` | 否 | 挂起时刻，Unix毫秒；未挂起时为空 |
| `decidedBy` | `string,null` | 否 | 最近一次人工处置人员编号 |
| `decideRemark` | `string,null` | 否 | 最近一次人工处置备注 |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `batchNo` | `string` | 是 | 批次号。**与结算单上的批次号是同一个** —— 商家照着单子来问的就是它 |
| `payChannel` | `string` | 是 | 支付通道码。**不同通道账期不同，所以不合批** |
| `settleCycle` | `string` | 是 | 本批采用的账期规则，如 T+1 / WEEKLY |
| `dueAt` | `number` | 是 | T3 应结日 |
| `releasedAt` | `number` | 否 | 实际放行时刻。空 = 还没放 |
| `status` | [`SettleBatchStatus`](#settlebatchstatus) | 是 | 本批走到哪一步 |
| `billCount` | `number` | 是 | 本批装了几笔 |
| `netMinor` | `number` | 是 | 本批应放款合计（分） |
| `blockedReason` | `string` | 否 | 挂起原因，**原话展示**（含具体数字与阈值），不要在端上再拼一遍 |
| `blockExpireAt` | `number` | 否 | 超时未处置将自动放行的时刻 |
| `payoutStatus` | `PENDING` \| `EXPORTED` \| `PAID` \| `MATCHED` \| `FAILED` \| `null` | 否 | 本批最近一笔放款到哪一步了（V391）。空 = 还没放款。 批次状态 RELEASED 只说「放了」，没说钱到哪一步 —— 商家问客服的正是后者： PENDING / EXPORTED 财务还没打；PAID 已登记凭证；MATCHED 银行流水勾上；FAILED 退回了。 |
| `paymentRef` | `string,null` | 否 | 凭证号（网银流水号）。商家拿它对自己的银行到账记录 |
| `paidAt` | `number,null` | 否 | 财务登记凭证的时刻（毫秒）。空 = 还没登记 |

### OfflineRecord

外部收款记录（四个接口共用）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `recordNo` | `string` | 是 | 记录号（OFR…），与支付单号空间不重叠 |
| `amountMinor` | `number` | 是 | 金额（最小单位；按门店市场 currencyScale 解释，TWD 必为 100 的倍数） |
| `currency` | `string` | 是 | 门店市场币种 |
| `method` | [`OfflineRecordMethod`](#offlinerecordmethod) | 是 | 收款方式 |
| `orderNo` | `string,null` | 是 | 引用的本店子单号；只是引用，不推订单状态 |
| `note` | `string,null` | 是 | 备注 |
| `receivedAt` | `string` | 是 | 实际收款时刻，ISO 8601 带门店市场偏移 |
| `recordedBy` | `string` | 是 | 记账人号 |
| `recordedByName` | `string,null` | 是 | 记账人名字；取不到为 null，端上退回显示 recordedBy |
| `recordedAt` | `string` | 是 | 记账时刻，ISO 8601 带门店市场偏移 |
| `status` | [`OfflineRecordStatus`](#offlinerecordstatus) | 是 | 已记 / 已作废 |
| `corrected` | `boolean` | 是 | 是否被更正过 |
| `version` | `number` | 是 | 每次更正 / 作废 +1；更正、作废时作为 expectedVersion 带回 |
| `history` | [`OfflineRecordHistory`](#offlinerecordhistory)\[\] | 是 | 留痕，按时间正序 |

### OfflineRecordAction

留痕动作

枚举取值：

- `CREATE`
- `CORRECT`
- `VOID`
- `REFUND`

### OfflineRecordCreateReq

记一笔。幂等键走 Idempotency-Key 请求头，不在请求体里

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `amountMinor` | `number` | 是 | 金额（最小单位，> 0）；TWD 必须是 100 的倍数（整元） |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | 必须等于门店市场币种（台湾 TWD） |
| `method` | [`OfflineRecordMethod`](#offlinerecordmethod) | 是 | 现金 / 银行转账 / 外部刷卡机 / 其他 |
| `orderNo` | `string` | 否 | 本店子单号（GET /biz/order 的 orderNo）；不是本店的 → 10404 |
| `note` | `string` | 否 | ≤ 100 字 |
| `receivedAt` | `string` | 否 | 实际收款时刻，ISO 8601 带偏移；不传 = 现在。不得晚于现在 +2 分钟、不得早于门店时区「今天 − 31 天」00:00 |

### OfflineRecordHistory

一步留痕；端上按 action 与前后值自己拼文字

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `at` | `string` | 是 | 发生时刻，ISO 8601 带门店市场偏移 |
| `by` | `string` | 是 | 操作人号 |
| `byName` | `string,null` | 是 | 操作人名字；取不到为 null，端上退回显示 by |
| `action` | [`OfflineRecordAction`](#offlinerecordaction) | 是 | 这一步做了什么 |
| `reason` | `string,null` | 是 | 更正 / 作废的原因；CREATE 为 null |
| `fromAmountMinor` | `number,null` | 是 | 改前金额（最小单位）；CREATE / VOID 为 null |
| `toAmountMinor` | `number,null` | 是 | 改后金额（最小单位）；VOID 为 null |
| `fromMethod` | [`OfflineRecordMethod`](#offlinerecordmethod) \| `null` | 是 | 改前方式；CREATE / VOID 为 null |
| `toMethod` | [`OfflineRecordMethod`](#offlinerecordmethod) \| `null` | 是 | 改后方式；VOID 为 null |
| `fromReceivedAt` | `string,null` | 是 | 改前实收时间；更正改了实收时间时才有 |
| `toReceivedAt` | `string,null` | 是 | 改后实收时间；更正改了实收时间时才有 |

### OfflineRecordMethod

收款方式。不用 POS：那个词在收款订单的 source 里已表示平台自己的 POS 收款

枚举取值：

- `CASH`
- `BANK_TRANSFER`
- `EXTERNAL_POS`
- `OTHER`

### OfflineRecordPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`OfflineRecord`](#offlinerecord)\[\] | 是 | 按实收时间倒序 |
| `nextCursor` | `string,null` | 是 | 下一页游标；null = 没有了 |

### OfflineRecordStatus

已记 / 已作废（作废是终态，行不删）

枚举取值：

- `RECORDED`
- `VOIDED`
- `REFUNDED`

### OfflineRecordSummary

区间内未作废记录的合计：报表单列「外部記帳（商家自報）」，不并入渠道营业额

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string` | 是 | 门店市场的 yyyy-MM-dd，含 |
| `to` | `string` | 是 | 门店市场的 yyyy-MM-dd，含 |
| `currency` | `string` | 是 | 门店市场币种 |
| `count` | `number` | 是 | 未作废笔数 |
| `amountMinor` | `number` | 是 | 未作废合计（最小单位） |

### OfflineSaleItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 商城的 SKU 号 —— 记账时端上传的就是它，进销存那侧再换成物料号 |
| `title` | `string` | 是 | 商品名（服务端查了写快照口径的当下值，人读的） |
| `spec` | `string` | 是 | 规格描述（「10 斤装」）；没有规格时是空串 |
| `qty` | `number` | 是 | 这件货卖了几件 |

### OfflineSaleRow

一笔线下卖出（TDD-商品纳入进销存开关 §5.2）。柜台卖掉的货，账上要减。 **没有金额**：出库单不带售价，线下卖出只回答「货少了几件」—— 线下收银是另一件事，混进来就有了第二个销售真源。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `docNo` | `string` | 是 | 出库单号。撤销时带它回去 |
| `occurredAt` | `string` | 是 | 记这一笔的时间（本地时间，`YYYY-MM-DDTHH:mm:ss`）。列表按天分组、只显示到分 |
| `totalQty` | `number` | 是 | 这一笔合计几件 —— 卖出的口径只有件数 |
| `revoked` | `boolean` | 是 | 已撤销：原单留着（删单等于账上从没发生过），列表上标出来 |
| `items` | [`OfflineSaleItem`](#offlinesaleitem)\[\] | 是 | 这一笔卖了哪几件货 |

### OperatingContext

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `brand` | `object`（见下） \| `null` | 是 | Current effective brand binding; null for an unbranded store. |
| `actions` | `string`\[\] | 是 | Actions currently permitted by the server for this resource. |
| `pendingChange` | `object`（见下） \| `null` | 否 | Unfinished store/brand binding change; null when none exists. |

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

### ParseTextReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `text` | `string` | 是 | 商家贴进来的原文（商品描述、规格、价格、不发货地区混在一起都行），上限 2000 字 |
| `categoryNo` | `string` | 否 | 当前选中的类目。给了才能把参数对到这个品类的标准参数；不给 = 参数都按自由参数回 |

### Partial_Record_MarketId_number

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `CN` | `number` | 否 | — |
| `AE` | `number` | 否 | — |
| `US` | `number` | 否 | — |

### PayAppGrant

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number,null` | 是 | 授权记录 id：near-pay v2 不再给，恒为 null；撤销与去重都按 appNo |
| `appNo` | `string` | 是 | 第三方接入方 AppId |
| `appName` | `string,null` | 是 | 第三方名称 |
| `actions` | [`PayGrantAction`](#paygrantaction)\[\] | 是 | 授权的动作 |
| `status` | [`PayGrantStatus`](#paygrantstatus) | 是 | 已授权 / 已撤销 |
| `grantedAt` | `number,null` | 是 | 授权时间（UTC 毫秒） |

### PayCollectResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payOrderNo` | `string` | 是 | 这笔代客收款建出的支付单号（PYO…）；到账后在收款流水里按它对得上 |
| `token` | `string` | 是 | 一次性收银令牌：只在这一次响应里出现，不落任何本地存储 |
| `expireAt` | `number` | 是 | 链接到期（UTC 毫秒） |
| `checkoutUrl` | `string` | 是 | 顾客扫的收银台链接 —— 页面据此画二维码 |

### PayDailyStatement

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bizDate` | `string` | 是 | 业务日（门店市场时区）YYYY-MM-DD |
| `currency` | `string` | 是 | 本店市场的收款币种 |
| `paidCount` | `number` | 是 | 当日成功收款笔数 |
| `paidMinor` | `number` | 是 | 当日成功收款合计（最小单位） |
| `refundCount` | `number` | 是 | 当日退成笔数 |
| `refundMinor` | `number` | 是 | 当日退成合计（最小单位） |
| `items` | [`PayStatementItem`](#paystatementitem)\[\] | 是 | 明细，时间倒序；一天最多 1000 行（合计照算） |

### PayGrantAction

授权第三方的动作：代收款 / 代退款 / 查单

枚举取值：

- `COLLECT`
- `REFUND`
- `READ`

### PayGrantStatus

枚举取值：

- `ACTIVE`
- `REVOKED`

### PayMethodChoice

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentMethodCode` | `string` | 是 | 统一支付方式码 |
| `test` | `boolean` | 是 | 此选择是否作用于测试渠道 |

### PayQrCode

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qrCode` | `string` | 是 | 码值（随机、不可枚举），也是停用时的标识 |
| `kind` | [`PayQrKind`](#payqrkind) | 是 | 门店码或桌台码 |
| `tableRef` | `string,null` | 是 | 桌号（桌台码才有） |
| `currency` | `string` | 是 | 币种（按门店市场） |
| `singleLimitMinor` | `number` | 是 | 单笔上限（最小单位） |
| `dailyLimitMinor` | `number` | 是 | 单码每日累计上限（最小单位） |
| `status` | [`PayQrStatus`](#payqrstatus) | 是 | 使用中 / 已停用（停用不可恢复） |
| `url` | `string` | 是 | 顾客扫的链接 |

### PayQrKind

收款码：门店码 / 桌台码

枚举取值：

- `STORE`
- `TABLE`

### PayQrStatus

枚举取值：

- `ACTIVE`
- `DISABLED`

### PayRefundItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payRefundNo` | `string` | 是 | 退款单号（PYR…） |
| `payOrderId` | `number` | 是 | 原支付单的内部 id（只用于同一页内去重，不展示） |
| `amountMinor` | `number` | 是 | 退款金额（最小单位） |
| `currency` | `string` | 是 | 币种，与原支付单一致 |
| `status` | `string` | 是 | PENDING_REVIEW 待平台复核 / DISPATCHED 退款中 / SUCCEEDED / FAILED / REJECTED … |
| `reason` | `string,null` | 是 | 商家填的退款原因；平台复核时唯一能看到的「为什么」 |
| `requestedBy` | `string,null` | 是 | 发起的商家账号 |
| `createdAt` | `number,null` | 是 | 发起时间（UTC 毫秒） |
| `succeededAt` | `number,null` | 是 | 退成时间（UTC 毫秒）；未退成为空 |
| `pendingReason` | `string,null` | 否 | 退款中的子原因：MANUAL_CONFIRM 渠道结果待人工确认（扫码篇 AS-15）；其余为空 |

### PayServiceStatus

near-pay 来源主体的资料审核结果；不代表门店可收款。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | NONE / PENDING / NEED_MORE / REJECTED / APPROVED，原样转发 PaySourceLinkApi.Status |
| `merchantRef` | `string,null` | 是 | 支付平台商户引用，尚未建立时为空 |
| `linkStatus` | `string,null` | 是 | 来源关联状态，尚未建立时为空 |
| `profileStatus` | `string,null` | 是 | 商户资料状态，尚无资料时为空 |
| `reviewReason` | `string,null` | 是 | 补充资料或驳回原因，支付平台未提供时为空 |

### PayStatementItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | [`PayStatementKind`](#paystatementkind) | 是 | 收款或退款 |
| `no` | `string` | 是 | 单号：收款行是支付单号，退款行是退款单号 |
| `payOrderNo` | `string,null` | 是 | 关联的支付单号（退款行据此找回原收款） |
| `amountMinor` | `number` | 是 | 金额（最小单位，恒为正；退款行由页面加负号） |
| `payChannel` | `string,null` | 是 | 渠道码（WECHAT / ALIPAY / TEST …） |
| `payMethod` | `string,null` | 是 | 支付方式码（WECHAT_PAY / ALIPAY / TEST_PAY …），页面译成名字 |
| `status` | `string` | 是 | 支付单或退款单状态 |
| `at` | `number,null` | 是 | 成功时间（UTC 毫秒） |

### PayStatementKind

流水行：收款 / 退款

枚举取值：

- `PAYMENT`
- `REFUND`

### PayStoreMethodMode

门店付款方式模式：INHERIT 跟随商户；OVERRIDE 门店自定

枚举取值：

- `INHERIT`
- `OVERRIDE`

### PayStoreMethodPreference

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `choice` | [`PayMethodChoice`](#paymethodchoice) | 是 | 方式与测试环境组合 |
| `configuredEnabled` | `boolean` | 是 | 已保存的门店意愿 |
| `effectiveEnabled` | `boolean` | 是 | 当前商户与门店渠道配置下是否可用 |
| `editable` | `boolean` | 是 | 当前是否允许由门店开启 |
| `blockedReason` | `string,null` | 是 | 暂不可启用的原因，可启用时为空 |
| `productCodes` | `string`\[\] | 是 | 受门店产品授权范围约束的产品码 |
| `channelCodes` | `string`\[\] | 是 | 方式对应的候选渠道码 |

### PayStoreMethodPreferences

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 当前门店编号 |
| `mode` | [`PayStoreMethodMode`](#paystoremethodmode) | 是 | 继承商户配置或在门店自定义 |
| `version` | `number` | 是 | 门店设置版本 |
| `eligibilityRevision` | `string` | 是 | 商户及门店渠道资格版本 |
| `items` | [`PayStoreMethodPreference`](#paystoremethodpreference)\[\] | 是 | 正式与测试分别列出的支付方式 |

### PayStoreMethodPreferencesReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 保存请求的幂等编号 |
| `expectedVersion` | `number` | 是 | 最近读取的门店设置版本 |
| `eligibilityRevision` | `string` | 是 | 最近读取的商户及门店渠道资格版本 |
| `mode` | [`PayStoreMethodMode`](#paystoremethodmode) | 是 | 继承商户配置或在门店自定义 |
| `enabledMethods` | [`PayMethodChoice`](#paymethodchoice)\[\] | 是 | 自定义模式下启用的方式，继承模式传空 |

### PayStoreMethodReq

保存门店付款方式（TDD-门店付款方式-App设置）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestNo` | `string` | 是 | 本次保存的幂等号，重试沿用 |
| `expectedVersion` | `number` | 是 | 读取时拿到的 version |
| `enabledProductCodes` | `string`\[\] | 是 | 要开启的产品码（至少一个，只能在可开范围内） |

### PaymentApplyStatus

支付**进件**状态（`MerchantPayment.applyStatus`）。 ⚠️ 此前叫 `ApplyStatus`，与入驻审核的 `ApplyStatus` 同名不同义 —— `ACTIVE`/`FROZEN` 两个值就是证据：审核不会有这两个态。 `PENDING_ACTIVATION`：支付侧渠道账户待开通（渠道未对接或账户未核验，TDD-门店代码与商户渠道展示 C2）。

枚举取值：

- `NONE`
- `APPLYING`
- `ACTIVE`
- `REJECTED`
- `FROZEN`
- `PENDING_ACTIVATION`

### PaymentApplyment

收款进件状态（每通道一条）。 <p><b>它与入驻审核是两件事</b>：入驻过了店就能开、货能上架， 但通道没批就收不了钱。合成一个「入驻进度」，商家问「我能收钱了吗」就没法回答。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 通道码，如 WECHAT |
| `channelName` | `string` | 是 | 通道展示名。取服务端的，端上不要再维护一份翻译 |
| `applyStatus` | [`PaymentApplyStatus`](#paymentapplystatus) | 是 | NONE / APPLYING / ACTIVE / REJECTED / FROZEN |
| `canReceiveMoney` | `boolean` | 是 | 这个通道现在能不能收钱。 **照着它显示，不要自己去比 applyStatus** —— 比错的表现是 「显示能收钱但收不了」，而这种错要到第一笔订单才暴露。 |
| `payMerchantNo` | `string` | 否 | 收款商户号业务键，通过后才有。门店挂收款号引用的就是它 |
| `subMchidMasked` | `string` | 否 | 二级商户号掩码。完整号不回显 |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态：小微打个人（PERSONAL_BANK_CARD），其余打对公（MERCHANT_ID） |
| `settleAccountMasked` | `string` | 否 | 结算账号掩码。**明文永不回显**，包括给商家自己（ADR-002 §5） |
| `rejectReason` | `string` | 否 | 驳回原因。驳回时必有 —— 没有原因商家只能反复重提 |
| `missing` | `string`\[\] | 是 | 还缺哪些资料（settleAccount / licenses / settleAccountType）。空 = 资料齐了在等通道 |
| `submitted` | `boolean` | 是 | **有没有真的发给通道过。** <p>没有它，`APPLYING` 同时表示两件相反的事：入驻通过时建的占位（商家还没填过 任何东西）与「已发给通道、在等回执」。都显示成「审核中」的话，新商家读到的是 球在平台，而球其实在他自己脚下 —— 这正是「不能收钱」最常卡死的一步。 |
| `appliedAt` | `number` | 否 | 提交进件的时间。没提交过为空 |
| `activatedAt` | `number` | 否 | 通道开户完成的时间 —— 从这一刻起才真的能收钱 |
| `storeNo` | `string` | 否 | 这条进件是**为哪家门店**做的；空 = 主体级默认号。 多门店商家会有多条「微信 · 已开通」，不显示门店就分不清哪条是哪家店 —— 等于让他猜自己的钱打进了哪张卡。 |
| `channelMerchantId` | `string,null` | 否 | 渠道商户号**全号**（TDD-门店代码与商户渠道展示 C1）。只在主体已有支付侧支付商户时给；本地进件行为空。 |
| `sandbox` | `boolean,null` | 否 | 测试（沙箱）渠道。本地进件行为空 |
| `channelStatus` | `string,null` | 否 | 渠道状态，运营维护：ENABLED 已开通 / PENDING 待开通 / DISABLED 已停用。本地进件行为空 |
| `pendingReason` | `string,null` | 否 | 待开通原因：CHANNEL_NOT_LIVE 平台尚未支援此渠道 / ACCOUNT_UNVERIFIED 待补密钥并完成核验；可用时为空 |
| `enabledStores` | `object`（见下）\[\] \| `null` | 否 | 已启用该渠道账户的门店。本地进件行为空 |

### PaymentMerchant

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payMerchantNo` | `string` | 是 | Payment merchant identifier under the operating entity. |
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `payChannel` | `string` | 是 | Payment channel used by this payment-merchant capability. |
| `applyStatus` | `string` | 是 | Payment merchant's onboarding application status. |
| `payMethods` | `string`\[\] | 是 | Payment methods supported by the selected payment merchant. |

### PaymentResolution

支付异常投影，不包含其他门店的现金明细。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `status` | `string` | 是 | 处理状态，例如 MANUAL_REQUIRED。 |
| `reason` | `string` | 是 | 服务端记录的原因码，页面映射为可理解的提示。 |
| `reference` | `string` | 是 | 原资金凭据引用。 |

### PermOption

自定义角色**可以勾的一个权限点**。 为什么不让端上「把预置角色的权限并起来」当选项：那个并集**少一条** —— `biz:finance` 只有老板有，而老板那行是 `*`。于是后端明明收这个码， 界面上却勾不到，看起来像功能没做。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | 权限码，如 `biz:stock`。**只用于提交，不展示** |
| `label` | `string` | 是 | 中文短说明，兜底用。端上自己有中/英/阿三份文案 |

### PickingRow

分拣单的一行：按商品汇总，团长照着这个点数

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `buyerCount` | `number` | 否 | 合并拣货行覆盖的买家数；不同于商品总数量 |
| `goodsNo` | `string` | 是 | 商品单号 |
| `skuNo` | `string` | 是 | SKU 单号。分拣按 SKU 汇总，不是按商品 |
| `title` | `string` | 是 | 商品标题 |
| `cover` | `string` | 是 | 封面图，照着点数时用来认货 |
| `spec` | `string` | 是 | 规格文案 |
| `totalQty` | `number` | 是 | 该 SKU 在本自提点的总件数（含赠品） |
| `buyers` | `object`（见下）\[\] | 是 | 谁要几件 |

`buyers[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `nickname` | `string` | 是 | — |
| `qty` | `number` | 是 | — |
| `orderNo` | `string` | 是 | — |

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

### PickupCandidate

门店可引用的取货点候选（P1）：范围内的常驻点 + 本店自建的点

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 取货点号 |
| `name` | `string` | 是 | 名称 |
| `address` | `string,null` | 否 | 地址 |
| `type` | [`PickupPointType`](#pickuppointtype) | 是 | 类型 |
| `status` | `string` | 是 | ACTIVE / PENDING / REJECTED …；本店自建的 PENDING 点可引用，别家的不行 |
| `communityNo` | `string` | 是 | 所在社区号 |
| `communityName` | `string,null` | 否 | 所在社区名 |
| `ownerStoreNo` | `string,null` | 否 | STORE 点的承接门店；= 本店即「我自建的」 |
| `rejectReason` | `string,null` | 否 | 被驳回的原因。**要原样回商家** —— 不写等于让人猜 |

### PickupFeeMode

自提点计费方式。**与 ops-web 的 `PickupFeeMode` 同值** —— 费率线下逐点协商，故两种都留

枚举取值：

- `NONE`
- `PER_ITEM`
- `RATE`

### PickupOverview

自提点履约总览（后端 `GET /biz/pickup/overview`）。 承接方最关心的三个数：还有几单没人来取、今天到了几批、这些活挣了多少服务费。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 自提点单号 |
| `pickupName` | `string` | 是 | 自提点名称 |
| `pendingVerify` | `number` | 是 | 待核销单数 —— 到货了还没人来取的 |
| `arrivedBatches` | `number` | 是 | 今日到货批次 |
| `serviceFeeMinor` | `number` | 是 | 累计履约服务费（最小货币单位） |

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

### PickupRef

门店引用的取货点。status 来自 cmt_pickup_point：只有 ACTIVE 参与买家侧

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pickupNo` | `string` | 是 | 取货点号 |
| `name` | `string` | 是 | 名称 |
| `address` | `string,null` | 否 | 地址 |
| `type` | [`PickupPointType`](#pickuppointtype) | 是 | 类型 |
| `status` | `string` | 是 | 状态 |

### PickupScope

自提点作用域：常驻 / 团粒度（一团一销）

枚举取值：

- `PERMANENT`
- `GROUP_INSTANCE`

### PlanStatus

增值包订阅状态。 `GRACE`（宽限期，7 天）**能力全保留** —— 到期当天就压店的话， 一次忘记续费等于让他的店在客户面前消失，而他往往正在门店里忙。

枚举取值：

- `ACTIVE`
- `GRACE`
- `EXPIRED`

### PlanTier

档位对比的一行。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planCode` | `string` | 是 | 档位码。**文案用 planName，不要按 code 自己映射** —— 运营改了名端上不会跟着变 |
| `name` | `string` | 是 | 名称 |
| `storeQuota` | `number` | 是 | 门店数配额 |
| `staffQuota` | `number` | 是 | 员工数配额 |
| `crossStoreStats` | `boolean` | 是 | 这一档给不给跨店统计 |
| `trialDays` | `number` | 是 | 0 = 这一档不提供试用 |
| `current` | `boolean` | 是 | 是不是他现在用的那一档 |

### PlatformActivity

平台活动（原型 s27 · s28 · s29 · s30）。规则与商家活动同一个模型；多出来的只有出资、预算、报名。 出资写成**每单金额**（s28 的约定）：商家看的是「一单我出多少」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; absent for historical rows without a mapping. |
| `activityNo` | `string` | 是 | 活动单号 |
| `name` | `string` | 是 | 名称 |
| `triggerType` | `string` | 是 | 触发：NONE 立减 / AMOUNT 满额 / QTY 满件 |
| `triggerAmountMinor` | `number,null` | 否 | 满多少（分） |
| `triggerQty` | `number,null` | 否 | 满几件 |
| `benefitType` | `string` | 是 | 优惠：现只有 CUT（减钱） |
| `benefitAmountMinor` | `number,null` | 否 | 减多少（分） |
| `startAt` | `number,null` | 否 | 活动开始 |
| `endAt` | `number,null` | 否 | 活动结束 |
| `enrollDeadline` | `number,null` | 否 | 报名截止 |
| `platformShareBp` | `number` | 是 | 平台出资万分比：10000 全额 / 5000 一半 / 0 不出 |
| `budgetMinor` | `number,null` | 否 | 平台预算（分） |
| `reservedMinor` | `number` | 是 | 已通过的报名占掉的预算 |
| `perOrderPlatformMinor` | `number` | 是 | 每单平台最多补贴 |
| `perOrderMerchantMinor` | `number` | 是 | 每单商家最多承担 |
| `enrollRule` | [`PlatformEnrollRule`](#platformenrollrule) | 是 | 报名门槛 |
| `status` | `string` | 是 | DRAFT / RUNNING / ENDED |
| `submitted` | `number` | 是 | 待审报名数 |
| `approved` | `number` | 是 | 已通过报名数 |
| `rejected` | `number` | 是 | 已驳回报名数 |
| `mine` | [`PlatformEnrollment`](#platformenrollment) \| `null` | 否 | 商家端：我的报名；没报过为空 |

### PlatformEnrollRule

平台活动的报名门槛（原型 s29「报名门槛」「类目」「城市」）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minRating` | `number,null` | 否 | 评分下限；空 = 不限 |
| `noViolation` | `boolean` | 是 | 是否要求无违规 |
| `categoryNos` | `string`\[\] | 是 | 只收这些类目的货；空 = 不限 |
| `cityCodes` | `string`\[\] | 是 | 只收这些城市的店；空 = 不限（暂只展示、不校验） |

### PlatformEnrollment

一份报名（原型 s28 提交后 · s30 审核表的一行）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `enrollmentNo` | `string` | 是 | 报名单号 |
| `activityNo` | `string` | 是 | 平台活动 |
| `entityNo` | `string` | 是 | 报名的商家 |
| `merchantName` | `string` | 是 | 商家名 |
| `goodsNos` | `string`\[\] | 是 | 报名的货 |
| `quota` | `number` | 是 | 报的份数 |
| `quotaUsed` | `number` | 是 | 已用份数 |
| `platformMaxMinor` | `number` | 是 | 最多平台补贴（最小货币单位）= 份数 × 每单平台补贴 |
| `merchantMaxMinor` | `number` | 是 | 最多商家承担 = 份数 × 每单商家承担 |
| `rating` | `number` | 是 | 商家评分（审核时看） |
| `status` | [`EnrollmentStatus`](#enrollmentstatus) | 是 | 状态 |
| `rejectReason` | `string,null` | 否 | 驳回理由 |
| `reviewedAt` | `number,null` | 否 | 审核时间 |
| `createdAt` | `number` | 是 | 提交时间 |

### Poster

真海报（B-11.11 补，2026-08-24）：封面图/店名/价格/小程序码合成的一张 PNG， 能直接发朋友圈——`ShareKit.posterUrl` 一期只是落地页链接，不是图。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `imageBase64` | `string,null` | 是 | PNG 的 base64（不含 data: 前缀）。生不出来（商家异常）时为 null |

### Promotion

促销：买 N 送 M。 语义：购买数量达到 N 件，赠送 M 件 —— 用户**付 N 件的钱，收到 N+M 件**。 赠品不进计价（价格为 0），只作为订单里的独立行存在，履约时随单发出。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | 促销类型。目前只有买 N 送 M 一种 |
| `buyN` | `number` | 是 | 购买件数门槛 N |
| `giftM` | `number` | 是 | 赠送件数 M |
| `giftGoodsNo` | `string` | 否 | 赠品商品号；不填则赠同款 |
| `giftTitle` | `string` | 否 | 赠品展示名（后端下发已本地化） |

### QrCodeRefReq

停用收款码（`mPayDisableQrCode`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qrCode` | `string` | 是 | 收款码 |
| `voidUnpaid` | `boolean` | 否 | 同时作废这张码还没付的单：已打开的付款页立即不能付 |

### Qualification

已登记的一张资质（`mch_qualification`）。 与  {@link  QualificationItem }  的差别：那个是**入驻申请时提交的**（还没入库）， 这个是**已经登记在案的**（有编号、有状态、能被上架校验读到）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `qualNo` | `string` | 是 | 资质记录号 |
| `entityNo` | `string` | 否 | 归属主体。端上其实用不到（只会看自己的），但后端在发 —— 声明出来免得契约守卫把它算成缺口 |
| `qualType` | [`QualificationType`](#qualificationtype) | 是 | 证件类型。**BUSINESS_LICENSE 是入驻校验的判据** |
| `qualName` | `string` | 是 | 证件名，如「食品经营许可证」。上架校验拿它与类目门槛的文案比对 |
| `qualNumber` | `string,null` | 否 | 证件编号，证上印的那一串 |
| `imageUrl` | `string,null` | 否 | 证件照地址 |
| `expireAt` | `number,null` | 否 | 有效期截止（毫秒）。**空 = 长期有效**，与「已过期」是两回事 |
| `status` | `string` | 是 | VALID / EXPIRED / REVOKED |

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

### QuoteReq

报价。四个字段名全部按后端 `BizQuoteController.QuoteReq` 对齐 —— 此前前端发的是 `{priceMinor, minCount, desc}`，后端收的是 `{unitPriceMinor, minQty, note, validDays}`，**没有一个对得上**，联调必 400。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `unitPriceMinor` | `number` | 是 | 单价（最小货币单位）。名字带 unit 是有意义的：报的是单价不是总价 |
| `minQty` | `number` | 是 | 起订量 |
| `note` | `string` | 是 | 报价说明：规格、材质、是否含安装等，供发起人比价 |
| `validDays` | `number` | 否 | 报价有效期（天）。后端不传时默认 7 天 —— 报价不能无限期挂着 |

### QuoteRevision

一次改价的留痕

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `priceMinor` | `number` | 是 | 改价后的单价（最小货币单位） |
| `at` | `number` | 是 | 改价时间 |

### RateCard

费率卡（后端 `GET /biz/settle/rate-card`）。 ⚠️ 费率是**万分比整数**（后端 `platformRate / 100.0` 才是百分数）—— 直接当百分数显示会把 2% 显示成 200%。 语义同样要照搬：**费率以下单时快照为准，调整不影响历史订单** —— 不写清楚的话，商家会以为平台调价能追溯到已成交的单。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantOwnedRate` | `number` | 是 | 自带客流费率（万分比）。商家自己带来的客人，平台抽成低 |
| `platformRate` | `number` | 是 | 平台客流费率（万分比）。平台分发带来的订单 |
| `note` | `string` | 是 | 费率说明文案。**须写明「以下单时快照为准，调整不影响历史订单」** |

### ReachDeliveryStatus

会员触达任务的投递状态。

枚举取值：

- `SCHEDULED`
- `SENDING`
- `SENT`
- `CANCELLED`

### ReachOrderedMember

效果页上下单的一个人

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberNo` | `string` | 是 | 会员号 |
| `name` | `string,null` | 否 | 商家给他记的备注名；没记为空，界面用脱敏号 |
| `phoneTail` | `string,null` | 否 | 手机尾号 |
| `phoneMasked` | `string,null` | 否 | 展示用的脱敏号 138****8000 |
| `amountMinor` | `number` | 是 | 这一单的实付（分） |
| `orderedAt` | `number` | 是 | 下单时刻 |

### ReachPlan

群发试算结果（P7）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `matched` | `number` | 是 | 条件命中多少人 |
| `reachable` | `number` | 是 | 其中**能真正收到东西**的有多少（线索会员与已退订的人进不了受众）。只显示 count 的话，商家在人群页看到 120、发放页发出 96，会以为发漏了 |
| `pushable` | `number` | 是 | 能收到的人里，还会收到手机推送的（有推送设备）。其余只进小程序的消息列表 |
| `skips` | `object`（见下）\[\] | 是 | 发不出去的人按原因分类。**必须显示** —— 商家选了 30 个人实发 8 个，只说「发送成功」他会以为 30 个都收到了 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |

### ReachResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `taskNo` | `string` | 是 | 这次群发的任务号 |
| `sent` | `number` | 是 | 实际发出多少条 |
| `pushed` | `number` | 是 | 其中推送到手机的人数；其余只进了小程序的消息列表 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skips` | `object`（见下）\[\] | 是 | 发不出去的人按原因分类。**必须显示** —— 商家选了 30 个人实发 8 个，只说「发送成功」他会以为 30 个都收到了 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |

### ReachScene

触达场景：`NOTICE` 店铺公告 / `WAKEUP` 唤回 / `COUPON` 发券通知。频次闸按它分档

枚举取值：

- `NOTICE`
- `WAKEUP`
- `COUPON`

### ReachTask

一次触达（原型 m19 / m20）：发出 · 来了 · 成单。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `deliveryStatus` | [`ReachDeliveryStatus`](#reachdeliverystatus) | 否 | 触达任务当前投递状态。 |
| `scheduledAt` | `number,null` | 否 | 预约投递时刻，Unix 毫秒。 |
| `scheduleZone` | `string,null` | 否 | 解释预约时间所用的门店时区。 |
| `taskNo` | `string` | 是 | 批次号 |
| `scene` | [`ReachScene`](#reachscene) | 是 | `NOTICE` / `WAKEUP` / `COUPON` |
| `title` | `string` | 是 | 消息标题 |
| `body` | `string,null` | 否 | 消息正文 |
| `audienceDesc` | `string` | 是 | 发给了谁（发送时选人面板上的那句话） |
| `sentAt` | `number` | 是 | 发出时刻 |
| `statsUntil` | `number` | 是 | 归因窗口关闭时刻 |
| `settled` | `boolean` | 是 | 窗口已关，数字不会再变 |
| `matched` | `number` | 是 | 条件命中多少人 |
| `sent` | `number` | 是 | 发出多少人 |
| `pushed` | `number` | 是 | 其中推送到手机的人数 |
| `skipped` | `number` | 是 | 跳过多少人 |
| `skips` | `object`（见下）\[\] | 是 | 跳过的原因分布 |
| `opened` | `number` | 是 | 点推送进了店的人数 |
| `ordered` | `number` | 是 | 窗口内下单的人数（每人只算触达后的第一单） |
| `orderedAmountMinor` | `number` | 是 | 这些单的实付合计（分） |
| `orderedMembers` | [`ReachOrderedMember`](#reachorderedmember)\[\] | 是 | 下单的人，最多 50 个。列表接口里为空 |
| `notOpened` | `number` | 是 | 没来的人数。「没来的存人群」存进去的就是这些人 |

`skips[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reason` | `string` | 是 | — |
| `count` | `number` | 是 | — |

### ReceiveReturnReq

收妥退货不代表可以再次销售，缺省禁止自动回库。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `receiptNo` | `string` | 是 | 本次退货验收号，重试必须复用。 |
| `lines` | `object`（见下）\[\] | 是 | 实际收到件数和质检结论，未收到的件数不要提交。 |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `number` | 是 | — |
| `receivedQty` | `number` | 是 | — |
| `quality` | `SALEABLE` \| `UNSALEABLE` | 是 | — |

### RecipientSalutation

收件人称呼，与地址簿字段及订单收件人快照共用。

枚举取值：

- `MR`
- `MS`
- `UNSPECIFIED`

### RecognizeGoodsReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `imageUrl` | `string` | 是 | 待识别的商品图 URL（先走 upload/image 拿到）。返回识别出的标题与类目建议 |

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

### Region

行政区划的一级（`/biz/regions`）。省 2 / 市 4 / 区 6 / 街道 9 / 村 12 位

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | 统计用区划代码：省 2 / 市 4 / 区县 6 / 街道 9 / 村 12 位。**前缀即层级**，下级码以上级码开头。 商家补录的村是 `街道码 + M + 2 位`，字母保证与官方纯数字码永不冲突 |
| `parentCode` | `string` | 否 | 上级区划码。省级为空 —— 逐级选择器据此判断自己在不在顶层 |
| `level` | `string` | 是 | PROVINCE / CITY / DISTRICT / STREET / VILLAGE（村委会·居委会，第五级） |
| `latE6` | `number,null` | 否 | 中心点（gcj02，E6）。**可能为空** —— 全国 62 万条村级里只有批量补录命中的那部分有坐标， 端上据此决定是直接用，还是临时去地图上搜一次。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。**全站坐标一律 gcj02** |
| `name` | `string` | 是 | 本级名称，**不含上级**（「西湖区」不是「杭州市 / 西湖区」）。要整条路径的地方自己拼 |
| `enabled` | `boolean` | 是 | 是否启用。B 端只会拿到启用的 —— 停用的区划是运营的维护对象，不该出现在商家的选择器里 |
| `hasChild` | `boolean` | 是 | 下面还有没有下级。端上据此决定「还要不要再往下选一层」，而不是点进去才发现是空的 |
| `source` | `string` | 否 | `OFFICIAL`（官方数据）/ `MERCHANT`（本店补录）。端上据此标出「我加的」 |
| `pending` | `boolean` | 否 | 本店补录且运营还没确认 —— **只有自己看得见**。 <p>要标出来：不标的话商家不知道这条还没共享， 会以为别的店也能看到他加的这个村。 |
| `auditStatus` | `string` | 否 | `PENDING` / `APPROVED` / `REJECTED`。官方数据恒为 APPROVED |
| `rejectReason` | `string` | 否 | 驳回理由。**要显示给商家** —— 看不到的话那个村在他那里凭空消失， 他不知道为什么，多半原样再录一遍。 |
| `rural` | `boolean` | 否 | 只对 level=VILLAGE 有意义：是不是村委会（`sys_region.rural`，服务端存的， 不是端上按名字猜的）。`true` = 到此为止，选择器不再往下钻（自然村数据地图上 本来就搜不全）；`false` = 居委会/社区，或非第五级，底下还能再挑具体小区。 |

### RegionSearchResult

跨级搜索（P1）：区划命中带从省到父级的路径，聚落命中带所在街道路径

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regions` | `object`（见下）\[\] | 是 | 命中的行政区划，带从省到父级的路径 |
| `communities` | `object`（见下）\[\] | 是 | 命中的社区 |
| `villages` | `object`（见下）\[\] | 否 | 还没开通的**官方村**（第五级名录）。已开通的那些走 `communities`（能直接勾）， 这里只出没开通的 —— 同一个地方不该在两组里各出现一次。 官方村提报即开通，所以端上点一条就能直接用。 |
| `places` | [`GeoTip`](#geotip)\[\] | 否 | 地图上的地点（v5）。**只在库里没有村/小区命中时才有值** —— 服务端先查库， 库里没有才现问高德；App 不用再自己调原生 SDK 兜底了。 |

`regions[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | — |
| `level` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `path` | `string` | 是 | — |

`communities[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `communityNo` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `regionCode` | `string,null` | 否 | — |
| `path` | `string` | 是 | — |
| `kind` | `string,null` | 否 | ESTATE 小区 / VILLAGE 村。判「这一条底下还有没有下一级」用它，名字这时已经是口语名了 |
| `parentNo` | `string,null` | 否 | 所属聚落（楼栋 → 小区/园区）。为空 = 顶层聚落。 少了它，搜出来的楼栋在整个小区已被勾中时仍显示成「没选上」，商家会再勾一遍。 |
| `originCode` | `string,null` | 否 | 下钻要用它，不是 regionCode（那是它挂的街道/镇）。没有它就是地图开通的小区，没有下一级 |
| `originName` | `string,null` | 否 | 原始官方名（如「景滑村委会」），仅供展示/追溯 —— 判城乡用下面的 rural |
| `rural` | `boolean` | 否 | 是不是村委会（服务端存的）。判「这一条给不给 ›」用它，不要解析 originName |
| `latE6` | `number,null` | 否 | — |
| `lngE6` | `number,null` | 否 | — |

`villages[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `regionCode` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `streetCode` | `string` | 是 | 它挂的街道码（9 位）。提报要挂到这下面 |
| `path` | `string` | 是 | — |
| `latE6` | `number,null` | 否 | — |
| `lngE6` | `number,null` | 否 | — |
| `rural` | `boolean` | 否 | 是不是村委会（服务端存的）。判「这一条给不给 ›」用它 |

### ReplyReviewReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `reply` | `string` | 是 | 回复内容。公开展示在评价下方，一条评价只能回一次 |

### ReportShortageReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 出问题的 SKU |
| `kind` | [`ArrivalIssueKind`](#arrivalissuekind) | 是 | 问题类型：少件 / 破损。两者的售后责任判定不同 |
| `qty` | `number` | 是 | 缺/坏了几件。此前端上不收集这个数，后端落库恒为 1，分拣汇总的短缺数字从设计上就是错的 |
| `note` | `string` | 是 | 情况说明。承接方填，供货方与平台据此定责 |

### ResolveMemberCodeReq

仅提交扫描凭证与选定门店；租户、主体及操作人身份由后端会话确定。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberCode` | `string` | 是 | 扫描获得的统一会员码凭证。 |
| `storeNo` | `string` | 是 | 当前选定的门店编号。 |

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

### RoleRefReq

删除自定义角色（`mDeleteRole`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码 |

### RoleUpdateReq

改角色（`mUpdateRole`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `roleCode` | `string` | 是 | 角色码 |
| `name` | `string` | 是 | 角色名 |
| `perms` | `string`\[\] | 是 | 权限点 |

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

### SaveCampaignReqBody

类型：`CampaignDraft`

### SaveDeliveryRuleReqBody

类型：`DeliveryRule`

### SaveGoodsReqBody

保存商品的**线上格式**，与页面用的  {@link  GoodsDraft }  不同形状。 <p>后端要的是「基准语言的那一份 + 三语 map」两个字段，而不是一个三语对象。 此前这里直接 `= GoodsDraft`，于是端上把 `title` 当对象发过去， 后端反序列化直接抛 —— **b-app 保存商品在真实后端上一次都没成功过**， 而 mock 上完全正常，所以没人发现。拍平在 `http.ts` 里做，页面不受影响。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 否 | 商品单号。新建时不传，编辑时必传 |
| `title` | `string` | 是 | 基准语言（zh-CN）的标题。后端按 Accept-Language 下发时的兜底 |
| `subtitle` | `string` | 是 | 基准语言（zh-CN）的副标题/卖点 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 是 | 标题的三语原文，键是 Lang。缺译的语言按 R9 回落展示中文 |
| `subtitleI18n` | [`Record_string_string`](#record_string_string) | 是 | 副标题的三语原文，同上 |
| `categoryNo` | `string` | 是 | 类目单号。**必填，且是唯一的分类输入** —— 商品形态（生鲜要截单、服务不发货、iOS 可售规则）由它派生，请求体里不再有 `type`。 |
| `cover` | `string` | 否 | 封面图 URL（来自 mUploadImage）。漏传的话 C 端列表里是一块留白，且不报错 |
| `images` | `string`\[\] | 否 | 详情轮播图 |
| `detailImages` | `string`\[\] | 否 | 详情区长图。**空数组也要发** —— 与 images 同一口径，不发就删不掉 |
| `detail` | `string` | 否 | 图文详情正文（纯文本）。**空串也要发** —— 后端「不传 = 不改」，删光了不发就删不掉 |
| `params` | [`GoodsParam`](#goodsparam)\[\] | 否 | 商品参数（产地/保质期/材质…）。**整份覆盖，空数组也要发**。 <p>此前这个字段**契约里没有、http.ts 也没发** —— 而编辑页一直在收集它 （`goods-edit` 里那一栏和 `paramValues` 都在）。于是商家填完保存， 参数原地消失，且不报错：后端把 `params == null` 当「不改」， 所以旧值还在、新填的进不去、想删的删不掉。 |
| `specGroups` | [`SpecGroupDraft`](#specgroupdraft)\[\] | 是 | 空数组 = 单规格。非空则 skus 必须是各组选项的笛卡尔积 |
| `fulfillments` | `string`\[\] | 否 | 支持的履约方式；不传 = 不改（新建默认四种全支持） |
| `skus` | [`SkuDraft`](#skudraft)\[\] | 是 | SKU 列表。单规格商品也有且仅有一条 |
| `limitPerUser` | `number` | 否 | 每人限购，0 = 不限。不传 = 不改 |
| `fresh` | `object`（见下） | 否 | 生鲜段：截单 / 到货描述 / 是否按实称 / 产地。不传 = 不改 |
| `service` | `object`（见下） | 否 | 服务段：时长 / 可核销门店。不传 = 不改 |
| `groupBuy` | `object`（见下） | 否 | 拼团档：起团人数 + 团价，要么都给要么都不给 |
| `stdNo` | `string` | 否 | 引用的平台标准品。传了它，服务端会用标准品的 categoryNo 与 optionCode **覆盖**请求里的值；不传 = 自建品 / 脱离标准品。 |
| `saleMode` | [`SaleMode`](#salemode) | 否 | 销售方式（V340）。不传 = 不改。草稿回读（mGoodsDraft）靠 `...d` 原样带回 —— 所以这里必须声明，否则编辑一件有草稿的仅活动商品，再存一次就冲回了正常售卖。 |
| `restrictedRegions` | `string`\[\] | 否 | 限购地区：不卖到的省级 regionCode。**整份覆盖，空数组 = 清空恢复全国**；不传 = 不改。 <p>2026-10-07 之前这个字段不在这里，`http.ts` 逐字段重建请求体时也就没有它 —— 页面一直在交，到这一层被丢掉：生产上没有一件商品存下过限购地区，而 mock 收整个对象、照常显示。 |
| `freightTemplateNo` | `string` | 否 | 运费模板（ADR-031）：平台模板号。不传 = 不改；空串 = 跟随门店 |
| `entrySource` | [`GoodsEntrySource`](#goodsentrysource) | 否 | 这一版怎么录的，只进提交历史。不传 = 后端按 MANUAL 记（同一次丢失，历史那一列恒为「手填」） |

`fresh` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `cutoffAt` | `number` | 否 | 当天几点前下单（毫秒时间戳）。与「到点」是两件事：截单管下单，到点管到货 |
| `arrivalDesc` | `string` | 否 | 预计到货描述，如「次日 17:00 前到点」 |
| `weighed` | `boolean` | 否 | 是否按实称多退少补 |
| `origin` | `string` | 否 | 产地 |

`service` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `durationMin` | `number` | 否 | 服务时长（分钟） |
| `storeName` | `string` | 否 | 可核销门店名 |

`groupBuy` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `minCount` | `number` | 否 | 起团人数，最小 2 —— 一个人不叫团 |
| `price` | `number` | 否 | 团购价（最小货币单位） |

### SaveShipSettingReq

改门店发货设置（`mSaveShipSetting`）。**空串 = 改回默认**（门店名 / 店主手机 / 门店地址）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `senderName` | `string` | 是 | 寄件人，≤64 字。空 = 门店名 |
| `senderPhone` | `string` | 是 | 寄件电话：手机或座机，数字与短横 7–20 位。空 = 店主登录手机 |
| `address` | `string` | 是 | 寄件地址，带省市区的整条，≤255 字。空 = 门店地址 |
| `carrier` | `string` | 是 | 默认快递公司，微信 delivery_id。空 = 不预选 |
| `weightG` | `number,null` | 是 | 默认包裹重量（克），100–30000。null = 不预填 |

### SaveSpecTemplateReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 规格维度名，如「重量」 |
| `options` | `string`\[\] | 是 | 可选值列表。存成商家自己的模板（scope=MERCHANT），不影响平台模板 |

### SaveStockReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | 要改库存的 SKU |
| `stock` | `number` | 是 | 改后的库存数。**是绝对值不是增量** |

### SaveStoreReqBody

类型：`StoreProfile`

### ScheduledReachReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `audiences` | [`AudienceItem`](#audienceitem)\[\] | 是 | 预约投递的受众条件。 |
| `audienceDesc` | `string` | 否 | 用于展示的受众说明。 |
| `scene` | `string` | 是 | 校验消息资格的通知场景。 |
| `title` | `string` | 是 | 通知标题。 |
| `body` | `string` | 是 | 通知正文。 |
| `localTime` | `string` | 是 | 门店市场时区下的预约日期和时间。 |

### ScheduledReachResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `taskNo` | `string` | 是 | 用于查询或撤销预约的触达任务号。 |

### ScopeCandidatePage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `items` | [`ScopeMemberCandidate`](#scopemembercandidate)\[\] | 是 | Records returned for the current continuation-cursor page. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `identityConflictCount` | `number` | 是 | Number of candidate identities that require manual conflict resolution. |

### ScopeMemberCandidate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `memberStatus` | `string` | 是 | Current member lifecycle state used when checking recharge eligibility. |
| `canRecharge` | `boolean` | 是 | Whether the account and selected issuer currently permit recharging. |
| `unavailableReason` | `string,null` | 是 | Server-provided explanation of why this account or issuer cannot be used. |
| `account` | `object`（见下） \| `null` | 是 | Selected stored-value account summary; null when no account exists. |
| `memberNo` | `string,null` | 是 | Member identifier; null when the candidate only has an existing account. |
| `sourceStoreNo` | `string,null` | 是 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string,null` | 是 | Display name of the store from which the customer relationship originated. |
| `lastRechargeAt` | `string,null` | 否 | Time of the most recent completed recharge; null when none exists. |

### ScopeMemberCreateReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | Customer phone number submitted for server-authorized member lookup. |
| `remark` | `string` | 否 | Operator-supplied audit note explaining the submitted operation. |
| `tagNos` | `string`\[\] | 否 | Member tag identifiers applied when recording the selected customer. |

### ScopeMemberSummary

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeMemberNo` | `string` | 是 | Membership identifier within the authorized operating scope. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `sourceStoreNo` | `string` | 是 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string` | 是 | Display name of the store from which the customer relationship originated. |
| `remark` | `string,null` | 是 | Operator-supplied audit note explaining the submitted operation. |

### ScopeParseCandidate

同名多处时的一个候选

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `level` | `string` | 是 | 层级，同 ScopeParsedArea.level |
| `refCode` | `string` | 是 | 区划码或聚落号 |
| `name` | `string` | 是 | 整条路径：同名的几处靠它分得开 |

### ScopeParseResult

经营范围文字录入的识别结果。只是建议，写进清单后与手勾的一样走预览与保存

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `unlimited` | `boolean` | 是 | 说了「全国 / 不限」：端上清掉已框的纳入项（保留排除） |
| `items` | [`ScopeParsedArea`](#scopeparsedarea)\[\] | 是 | 认准的范围项，按出现顺序 |
| `ambiguous` | `object`（见下）\[\] | 是 | 同名多处，等店主点选 |
| `unmatched` | `string`\[\] | 是 | 认不出的短语，原样 |
| `source` | `string` | 否 | llm = 大模型拆句；rule = 模型不可用时的规则兜底 |

`ambiguous[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phrase` | `string` | 是 | 原话里的那一段 |
| `mode` | [`AreaMode`](#areamode) | 是 | 这一段的方向 |
| `candidates` | [`ScopeParseCandidate`](#scopeparsecandidate)\[\] | 是 | 候选（按离门店远近排） |

### ScopeParsedArea

文字识别出的一条经营范围项（TDD-经营范围文字录入）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mode` | [`AreaMode`](#areamode) | 是 | INCLUDE 纳入 / EXCLUDE 排除 |
| `level` | `string` | 是 | PROVINCE / CITY / DISTRICT / STREET / COMMUNITY |
| `refCode` | `string` | 是 | 区划码或聚落号 |
| `name` | `string` | 是 | 从省到自己的整条路径，与选择器勾选时存的 name 同形 |
| `phrase` | `string` | 是 | 店主原话里的那一段，确认表上给他对照 |
| `guess` | `boolean` | 否 | 原话没点名、模型按常识展开的（「江浙沪」「偏远地区」）—— 端上默认不勾 |

### ScopePreview

范围预览：保存之前先看这一组范围会覆盖到哪儿。 **两个基数都给**，不只给改完的那个：光说「会覆盖 12 个聚落」， 商家答不出「那是多了还是少了」—— 而他真正要决定的是增减。 `*Buyers` 是**能定位的**收货地址数。没坐标的一条也不算（推不出任何聚落）， 缺口有多大在运营端「位置分布」那一页单列，商家侧不重复这件事。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currentCommunities` | `number` | 是 | 现在覆盖几个聚落 |
| `currentBuyers` | `number` | 是 | 现在这些聚落里有几个能定位的买家 |
| `nextCommunities` | `number` | 是 | 改成这一组之后覆盖几个聚落 |
| `nextBuyers` | `number` | 是 | 改成这一组之后有几个能定位的买家 |

### ScopeSelectCustomerReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`ScopeSelectionSource`](#scopeselectionsource) | 是 | Member or existing-account selection source to resolve into a temporary customer reference. |

### ScopeSelectedCustomer

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `selection` | [`SvSelectedCustomer`](#svselectedcustomer) | 是 | Server-issued selected-customer data and its expiry. |
| `sourceStoreNo` | `string,null` | 是 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string,null` | 是 | Display name of the store from which the customer relationship originated. |

### ScopeSelectionSource

类型：`object`（见下） \| `object`（见下） \| `object`（见下）

### SellRule

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeType` | [`SellRuleScope`](#sellrulescope) | 是 | 作用范围 |
| `scopeRef` | `string` | 是 | STORE 时为门店号，其余为类目号 / 商品号 |
| `ruleType` | [`SellRuleType`](#sellruletype) | 是 | 规则 |
| `param` | `number` | 是 | RESERVE / CAP / MANUAL 为件数，RATIO 为百分比 |

### SellRuleScope

线上可售规则的作用范围。STORE 本店默认 · CATEGORY 某个类目 · GOODS 某件商品

枚举取值：

- `STORE`
- `CATEGORY`
- `GOODS`

### SellRuleType

线上可售规则。ALL 全部可售 · RESERVE 给门店留 N 件 · RATIO 放出 P% · CAP 最多放 M 件 · MANUAL 手动 · INHERIT 跟随上一级（类目 / 商品撤掉覆盖时存这一档）

枚举取值：

- `ALL`
- `RESERVE`
- `RATIO`
- `CAP`
- `MANUAL`
- `INHERIT`

### ServiceArea

一条地理覆盖项。名字由后端拼好下发 —— 端上只拿到 330106 的话，要么显示一串数字，要么自己再查一次

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `level` | [`AreaLevel`](#arealevel) | 是 | 粒度：社区 / 村 / 街道 / 区县 / 城市。**可跨粒度组合** —— 三个小区 + 一个区是四条 |
| `refCode` | `string` | 是 | level=COMMUNITY 时是社区号，否则是区划码 |
| `name` | `string` | 是 | 展示名。区级以上是「浙江省 / 杭州市 / 西湖区」整条路径 —— 光一个「西湖区」全国有好几个，商家分不出删哪条 |
| `areaNo` | `string` | 否 | 业务键（服务端回填）。范围子集（P2）按它引用；端上新加的项没有，保存后才有 |
| `mode` | [`AreaMode`](#areamode) | 否 | 覆盖方向：`INCLUDE` 纳入（默认，不传即此）/ `EXCLUDE` 排除。 它回答的是「商家框了小区，算不算覆盖里面每栋楼」—— **默认算**， 但给一个显式的出口：勾了整个小区、单独排除 3 幢。 展开时先并后减，EXCLUDE 优先；而矛盾应当在**输入端**消除 （勾了排除就把对应的 include 去掉），不要求用户记住这条优先级。 |
| `status` | [`AreaStatus`](#areastatus) | 否 | `ACTIVE` 已生效 / `PENDING` 待运营审核。 勾已有社区自助生效；勾区、街道要审 —— 一家菜摊声称覆盖整个西湖区， 影响面差一个量级（ADR-013 §4.2）。**端上必须把待审标出来**： 待审的不参与展开，商家看着它在清单里却一个订单也不来， 而这是他自己永远查不出来的那类故障。 |
| `geometry` | `string` | 否 | 仅 `level=POLYGON`：商家画的闭合顶点 JSON `[[lngE6,latE6],...]`（ADR-034）。 保存时端上传这个，服务端规范化、校验、按它算几何指纹覆写 `refCode`，并派生 S2 网格； 回显时带回来，端上据此在地图上画出那片范围。其余粒度为空。 **请求、回读、范围预览三处同一格式**：JSON 字符串，经度在前、整数 E6；坐标系跟门店（`coordSys`）。 图形不合法（顶点不足 3 个、超过 200 个、越界、退化为零面积）回 10473。 |

### ServiceScope

枚举取值：

- `COMMUNITY`
- `CITY`
- `PLATFORM`

### SetStaffStatusReq

停用/启用员工：员工账号号走请求体（09-API设计 §0.6）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `active` | `boolean` | 是 | true 启用 / false 停用 |
| `mchAccountNo` | `string` | 是 | 员工账号号 |

### SetStoreLifecycleReq

门店启用 / 停用：只动生命周期（TDD-门店状态三维拆分）。关店只能运营端做

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `lifecycle` | [`StoreLifecycle`](#storelifecycle) | 是 | 只收 ACTIVE 启用 / DISABLED 停用；PENDING_OPEN、CLOSED 后端拒 |

### SetStorePaymentReq

换门店收款号。**不传或传空 = 回到主体默认号**，这是合法操作不是清空错误

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `payMerchantNo` | `string` | 否 | 目标收款商户号。只能是本主体已开通的号；空 = 回到主体默认号 |

### SetStoreSlugReq

设门店代码（V357）—— 对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空串 = 清掉它**（链接回落系统发的店铺码），不是「不改」。 所以这个字段是必填的 string 而不是可选 —— 可选会让「清掉」与「没传」长得一样， 而后端对这两种情况的处理不同。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `slug` | `string` | 是 | 门店代码。小写字母/数字/连字符，3-32 位，首尾不是连字符；空串 = 清掉 |

### SettleAccountType

结算账户形态。个人 openid 收款 / 对公商户号收款（ADR-002 §5）

枚举取值：

- `PERSONAL_BANK_CARD`
- `MERCHANT_ID`

### SettleBatchStatus

账期批次状态。DRAFT 收单中 · COLLECTED 已截批 · RECONCILING 对账中 · BLOCKED 已挂起 · RECONCILED 待放款 · RELEASED 已放款

枚举取值：

- `DRAFT`
- `COLLECTED`
- `RECONCILING`
- `BLOCKED`
- `RECONCILED`
- `RELEASED`

### SettleBill

结算流水。**一个子订单一行**（ADR-002 §5），不是周期账单。 > 2026-08-11 更正：这个类型此前描述的是一套「周期账单」（`billNo` / `periodStart` > / `orderCount` / `settledMinor`），而后端 `/biz/settle/bills` 从来返回的都是 > 按子单一行的分账流水。**字段一个都对不上**，页面靠 mock 才看起来是好的 —— > 连真后端会整片 undefined。与本轮反复撞到的「单看任一端都完整，断在两端之间」同形状。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 自营/第三方经营模式，决定是否展示进项票流程 |
| `invoiceStatus` | `string` | 否 | 进项票审核状态；第三方为NO_INVOICE |
| `paymentRef` | `string,null` | 否 | 网银等实际付款凭证编号；未付款时为空 |
| `pointsFeeMinor` | `number` | 否 | 本单积分活动费用，最小货币单位；不并入履约费 |
| `batchDocumentNo` | `string,null` | 否 | Human-facing settlement batch number; absent for historical unmapped batches. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `settleNo` | `string` | 是 | 结算单号 |
| `subOrderNo` | `string` | 是 | 对应的子订单号 —— 分账以它为单位 |
| `orderNo` | `string` | 是 | 所属主单号 |
| `merchantNo` | `string` | 是 | 主体号 |
| `grossMinor` | `number` | 是 | 结算基数（分）= 用户实付 + 平台补贴。**平台出资的优惠要补回给商家**。 **不含运费**（V367 / TDD-快递100商家寄件 §9 AC21，2026-09-29 改的口径）： 运费是代收代付的钱，算进基数等于让商家为平台代收的运费付佣金。 它单列在结算单的 `freight_income_minor`。 改口径之前这个数是「货款 + 运费」，按它做过的核对要重来一遍。 |
| `commissionMinor` | `number` | 是 | 平台佣金（分） |
| `serviceFeeMinor` | `number` | 是 | 自提点履约服务费（分）。供货方付、承接方收，两个角色都是自己时账面抵消 |
| `freightIncomeMinor` | `number` | 是 | 买家付的运费（代收，分）。**不在 `grossMinor` 里**，所以不进佣金基数。 非快递单为 0：只有 EXPRESS 走运费模板。 |
| `freightCostMinor` | `number` | 是 | 平台实付给快递公司的钱（分）。**只有平台代寄才有。** 商家自己填单号发货是他自付，平台一分没出，这里是 0 —— 扣了就是收两遍。 判据是 `freightShipMode`，**不是「这个数是不是 0」**： 平台代寄但还没称重回传时它也是 0，那种情况要等回传，不是不扣。 |
| `freightShipMode` | `string` | 否 | `PLATFORM_CALL` 平台代寄 / `MERCHANT_SELF` 商家自寄；非快递单为空。 **端上据它决定那一行说什么**：同样是 0 元快递费， 「商家自寄，平台不扣」与「平台代寄，费用还没回传」是两件事， 只显示金额的话商家看到的是同一行。 |
| `freightDiffReason` | `string` | 否 | 实付高于代收时的原因：`OVERWEIGHT` 超重 / `REGION_SURCHARGE` 地区加收 / `OVER_CAP` 触发封顶（只扣到上限，差额待人工）。没有差额时为空。 商家被多扣一定会问为什么，而「超重」与「封顶只扣了一部分」要给两句不同的话。 |
| `netMinor` | `number` | 是 | 商家实得（分）= 基数 − 佣金 − 服务费 + 运费收入 − 实付快递费。 平台代寄且不超重时后两项对消，回到「货款 − 佣金」； 商家自寄时实付为 0，运费全额留给商家。 |
| `trafficSource` | `string` | 否 | 客流来源：MERCHANT_OWNED 自带客流（零佣金）/ PLATFORM |
| `commissionRate` | `number` | 是 | 佣金费率快照（万分比）。费率会变，历史账不跟着变 |
| `status` | [`SettleBillStatus`](#settlebillstatus) | 是 | PENDING / SPLIT / RETRYING / MANUAL / REVERSED |
| `createdAt` | `number` | 是 | 生成时间 |
| `splitAt` | `number` | 否 | 分账完成时间；没分完为空 |
| `storeNo` | `string` | 否 | 这笔钱是**哪家店**挣的（统计维度）。空 = 存量主体级流水。 它**不决定钱打给谁** —— 打给谁看 `payMerchantNo`。 两家店可以共用一个收款号（合并结算），也可以各配各的（分开结算）。 |
| `payMerchantNo` | `string` | 否 | 这笔钱打给**哪个收款号**（结算维度，生成时快照）。空 = 当时进件还没走完 |
| `settleableAt` | `number` | 否 | T2 可结算时刻。**空 = 还不可结算**（未履约，或售后未闭环），不是「立刻可结」。 与下面三个一起回答商家问的第一个问题：**「这笔什么时候到」**。 此前这一页只给金额，商家拿它去对银行流水，对不上就来找客服 —— 而客服看到的也只有一个金额。 |
| `dueAt` | `number` | 否 | T3 应结日（本批的）。空 = 还没入批 |
| `batchNo` | `string` | 否 | 归属批次。空 = 还没入批 |
| `batchStatus` | [`SettleBatchStatus`](#settlebatchstatus) | 否 | 本批当前状态。空 = 还没入批。 **单据状态说「钱在哪」，批次状态说「流程走到哪」** —— 两个都要看： 单子还是 PENDING 但批次已 RECONCILED，说明就快放了。 |
| `batchBlockedReason` | `string` | 否 | 批次被挂起的原因，**直接展示给商家的原话**。空 = 没挂起 |
| `accruedAt` | `number,null` | 否 | 成交日（毫秒）。**空 = 存量行没有成交日**。 ⚠️ **清单上要显示的是它，不是 `createdAt`**。每日流水按成交日聚合 （与运营端三维统计同口径），而 `createdAt` 是入库时刻 —— 两者可以差一天。 点开「10-08 这一天」之后行上显示 10-07，看起来像筛坏了， 而商家的下一步是打电话说「你们筛错了」。 |

### SettleBillStatus

结算流水状态。**与后端 `StlBill` 逐字一致**。 > 2026-08-11 收敛：这里此前是 `PENDING/PARTIAL/DONE/EXPIRED` —— 一套后端从来没有过的词， > 描述的是「周期账单」而不是「按子单的分账流水」。内联时对所有工具不可见， > 具名化之后才暴露出来（见 enum-registry 里这条的 note）。 - `PENDING` 待分账 · `SPLITTING` 分账中 - `SPLIT` **指令已发出，等通道确认** · `SPLIT_CONFIRMED` **已到账**（终态） - `RETRYING` 失败重试中 · `MANUAL` 转人工（重试用尽，**不会自动再动钱**） - `REVERSED` 已回退（退款前必须先回退分账） - `OFFLINE_SETTLED` 当面收款，不走分账（钱从没进过平台） - 自营轨道：`PENDING_RECON` 待对账 · `CONFIRMED` 已确认应付 · `PAID` 已付款（自营终态） ⚠️ **两条轨道互不相通**：第三方的单不会走到 `PAID`，自营的单不会走到 `SPLIT` —— 它们的钱根本不是同一条路径下去的。此前 shared 这份漏了自营那三个值， 于是 b-app 判 `status === "PAID"` 时类型说「不可能」，而后端一直在下发。 ⚠️ **`SPLIT` 曾经同时表示「指令已发出」与「钱已到」**，而底下调的是桩实现 —— 账面显示已分账而一分钱没动。2026-08-26 拆开：`SPLIT` 退回「已发出」， 到账另立 `SPLIT_CONFIRMED`，且**只能由通道回执产生**。 端上措辞跟着改：`SPLIT` 不能再叫「已结算」—— 商家拿它去对银行流水，对不上就来找客服，而客服看到的状态也是同一个词。

枚举取值：

- `PENDING`
- `SPLITTING`
- `SPLIT`
- `SPLIT_CONFIRMED`
- `OFFLINE_SETTLED`
- `PENDING_RECON`
- `CONFIRMED`
- `PAID`
- `RETRYING`
- `MANUAL`
- `REVERSED`

### ShareKit

分享素材（B-11.2.7）。文案由服务端按当前语言与市场生成

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `text` | `string` | 是 | 分享文案，已按当前语言与市场生成 |
| `posterUrl` | `string` | 是 | 落地页链接，文案里已经拼过一次；未配对外域名时为空串。真正的海报图走  {@link  Poster } |

### ShipPrecheck

商家提交运单前的渠道预检结果。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verdict` | [`ShipPrecheckVerdict`](#shipprecheckverdict) | 是 | 提交前的运单有效性判断。 |
| `source` | `string,null` | 否 | 给出判断的物流渠道。 |
| `status` | `string,null` | 否 | 查询到的运单状态。 |
| `checkedAt` | `number` | 是 | 查询时间，UTC 毫秒时间戳。 |
| `reason` | `string,null` | 否 | 需要商家关注的判断说明。 |
| `confirmationRequired` | `boolean` | 是 | 是否需要商家确认后再发货。 |

### ShipPrecheckVerdict

商家提交运单前的渠道预检结论。

枚举取值：

- `VALID`
- `INVALID`
- `UNKNOWN`
- `WARNING`

### ShipReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expressNo` | `string` | 是 | 快递单号。填了即视为已发货，订单流转到 SHIPPED |
| `expressCompany` | `string` | 是 | 快递公司，取 `EXPRESS_COMPANIES` 里的码（微信 delivery_id，如 SF / ZTO）。 **与运单号成对必填**：微信发货信息录入缺一就拒（268485226 / 268485227）， 而不报的后果是那笔订单的货款一直冻在微信那边 —— 买家无感，商家几天后才发现。 |
| `confirmExistingTrace` | `boolean` | 否 | Explicitly confirm shipping after the server detects a pre-existing carrier trace. |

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

### SkuDraft

SKU 草稿。`optionValues` 的顺序与 `specGroups` 一一对应 —— 这是矩阵的坐标，错位就会出现「5 斤卖成 10 斤的价」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 否 | 已有 SKU 带上原编号，改价改库存不会丢历史订单的引用 |
| `optionValues` | `string`\[\] | 是 | 各规格维度上的取值，顺序与 specGroups 一一对应 |
| `price` | `number` | 是 | 当前市场的价（最小货币单位）。兼容单市场调用 |
| `priceByMarket` | [`Partial_Record_MarketId_number`](#partial_record_marketid_number) | 否 | **按市场分别定价**（B6）。未填的市场不在该市场售卖 —— 汇率换算出的价没有价格心理学（¥29.9 → $4.19 不是任何人会标的价）， 且汇率一动全店价格跟着抖，而商家并没有调价。 <p>⚠️ 键是**市场码**（CN/AE/US），不是币种码。这两套码一一对应，所以写错了 不报任何错 —— 但落到 `prd_sku.market` 上就成了一行 `market='CNY'` 的死数据： C 端按市场取价永远取不到它。此前端上按 `currency` 发，于是每个新 SKU 多一行脏数据， 且商家在 AED/USD 页签填的价**在那两个市场一分钱也卖不出去**。 |
| `stock` | `number` | 是 | 可售库存 |
| `originPrice` | `number` | 否 | 划线价（最小货币单位）。**留空 = 不改**，传 0 = 清掉。 <p>它是派生展示值（标折扣用），不是定价 —— 必须**高于售价**， 否则渲染出来是个「涨价了」的折扣标，后端会拒。 <p>此前有列、有契约、**没有写入路径**：折扣标因此永远不出现。 |
| `nominalGram` | `number` | 否 | 标称重量（克），生鲜按重计价用。**留空 = 不改**，传 0 = 清掉。 「按标称预扣、称重后多退少补」这条链靠它，没有它整条链跑不起来。 |
| `costPrice` | `number` | 否 | 成本价（最小货币单位）。**留空 = 不改**，传 0 = 清掉。 <p>只用来在编辑页实时算毛利，不参与任何对外计价，也**不下发买家端**。 不校验与售价的大小关系 —— 引流款本来就可能亏本卖。 |
| `barcode` | `string` | 否 | 商品条码 EAN-13 / UPC（V252）。**只在商家侧下发** —— 它是商家与供应商/ERP 之间的键，对买家没有用处，而条码还能反查到进货渠道。 |
| `merchantSkuCode` | `string` | 否 | 商家自有货号。他 ERP 里的主键，同样只在商家侧下发 |
| `saleUnit` | `string` | 否 | 计量单位（件 / 斤 / kg / 份）。**买家侧也要** —— 「5」到底是 5 件还是 5 斤，买家同样需要知道才判断得了贵不贵。 |

### SkuIdentityReport

商品编码批量导入的试算 / 结果（P4）。 <p>四个数各回答一件事：**这份表有多少行、会改几行、几行没变化、几行有问题**。 少了「没变化」那一格，商家会把「改了 3 行」读成「另外 197 行失败了」。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `total` | `number` | 是 | 数据行数，不含表头 |
| `willSet` | `number` | 是 | 会真正写下去的行数 |
| `noChange` | `number` | 是 | 匹配上了但三列都没变的行数 |
| `problems` | `object`（见下）\[\] | 是 | 有问题的行：认不出货号、值不合法。**要能逐行看** —— 只给个数商家不知道改哪一行 |
| `samples` | `object`（见下）\[\] | 是 | 前几行的前后对照，让他确认「改的是不是我想的那些」 |

`problems[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `line` | `number` | 是 | — |
| `reason` | `string` | 是 | — |

`samples[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `goods` | `string` | 是 | — |
| `spec` | `string` | 是 | — |
| `barcodeFrom` | `string,null` | 否 | — |
| `barcodeTo` | `string,null` | 否 | — |
| `codeFrom` | `string,null` | 否 | — |
| `codeTo` | `string,null` | 否 | — |
| `unitFrom` | `string,null` | 否 | — |
| `unitTo` | `string,null` | 否 | — |

### SlotStatus

预约时段状态。CLOSED 停约**不删行也不赶人** —— 已约的照常履约

枚举取值：

- `OPEN`
- `CLOSED`

### SpecGroup

规格维度，例：{ name: "重量", options: ["约5斤", "约10斤"] }

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 规格维度名，如「重量」「包装」 |
| `options` | `string`\[\] | 是 | 该维度的可选值，如 `["约5斤", "约10斤"]` |
| `optionCodes` | `string` \| `any`\[\] | 否 | 与 options 一一对应的模板编码。来自模板的选项有值，自由输入的为空。 一期只写入不消费 —— 但不留位的话，二期做规格聚合要刷全部历史商品。 |
| `templateNo` | `string` | 否 | 该规格组来自哪个模板（便于「用的人多不多」这类平台侧统计） |

### SpecGroupDraft

规格组草稿：一个维度（如「重量」）与它的取值（「5 斤」「10 斤」）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | 规格维度名，如「重量」「香型」 |
| `options` | `string`\[\] | 是 | 该维度的可选值 |
| `optionCodes` | `string` \| `any`\[\] | 否 | 与 options 一一对应的模板编码。来自平台模板的有值，手输/改过的为空。 **一期只存不用** —— 但不存的话，二期做规格聚合要刷全部历史商品。 |
| `templateNo` | `string` | 否 | 该规格组来自哪个平台模板。手输的为空 |

### SpecOption

规格选项。 `code` 是**能不能做规格聚合的分水岭**： 三家店卖同一种米，自由输入会写成「5斤」「五斤」「2.5kg」—— 这三个字符串在库里毫无关系，将来想做「按重量筛选 / 同规格比价」全部落空， 而且不可回溯（历史商品已经写死）。所以模板带来的值必须带 code。 自由输入的值只有 label、没有 code：照常展示，但不参与聚合。 **一期只写入不消费**，聚合搜索是二期 —— 但字段现在就得留位。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 否 | 来自模板时有值；商家自己输入的没有 |
| `label` | `string` | 是 | 选项展示文案，如「约5斤」 |

### SpecTemplate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `templateNo` | `string` | 是 | 模板单号 |
| `scope` | [`SpecTemplateScope`](#spectemplatescope) | 是 | 模板归属：平台统一维护 or 商家自存。商家只能改自己的 |
| `categoryType` | [`CategoryType`](#categorytype) | 否 | 平台模板按品类推荐；商家模板不限品类 |
| `categoryNo` | `string` | 否 | 类目级模板的归属类目；**空 = 品类兜底**。 <p>端上靠它区分两层：类目级排在前面并标出来。不下发的话两批混在一起， 商家分不出哪个是「专门给这一类的」。 |
| `name` | `string` | 是 | 规格维度名，如「重量」「香型」 |
| `valueType` | [`SpecValueType`](#specvaluetype) | 否 | 取值类型 ENUM / QUANT / TEXT；**缺省视同 ENUM**。 <p>端上靠它分流录入：TEXT（配料、厂名厂址这类每件唯一的字段）渲染文本输入， 填的字直接成为参数 label、不入平台值池；ENUM/QUANT 照旧走选值 chip。 |
| `options` | [`SpecOption`](#specoption)\[\] | 是 | 该维度的可选项 |
| `merchantNo` | `string` | 否 | scope=MERCHANT 时归属的商家 |
| `primary` | `boolean` | 否 | **主维度**：选完类目该自动建出来的就是这一组（每个类目至多一个，守卫测住）。 <p>不下发的话端上只能靠「数组第一个」猜 —— 后端确实那么排，但那是巧合而非契约： 排序一改端上跟着错，症状是「自动建出来的是包装不是重量」，没有一处会报错。 <p>商家自存模板与品类兜底模板恒为 false：主维度是**类目绑定**上的判据， 那两条路不经过绑定表。 |

### SpecTemplateScope

规格模板归属：平台统一维护 / 商家自存

枚举取值：

- `PLATFORM`
- `MERCHANT`

### SpecTemplateStatus

规格模板状态。ARCHIVED 归档后不再出现在选择器里，但历史商品的快照照旧

枚举取值：

- `ACTIVE`
- `ARCHIVED`

### SpecValueAdded

新加的规格取值（商家自建维度）。同上：命名是为了它能进契约

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `valueNo` | `string` | 是 | 平台值池里的编号。**有它才参与筛选与跨店比较** |
| `code` | `string` | 是 | 码值 |
| `label` | `string` | 是 | 显示名 |

### SpecValueType

参数维度的取值类型：ENUM 选值 / QUANT 数量 / TEXT 自由文本（配料、厂址这类每件唯一的字段）。缺省视同 ENUM

枚举取值：

- `ENUM`
- `QUANT`
- `TEXT`

### SpuStd

平台标准品（TDD-标准品库）：商家引用建品的**模子**。 <p>**无价、无库存、无履约** —— 那些永远是商家的。它存在的理由是 `specGroups` 里的 `optionCode`：没有标准品，三家店各自录「本地菠菜」得到三个毫无关系的商品， 聚合、比价、统计全都无从谈起。 <p>取用时端上只是把字段**填进表单**，商家可以改标题与图；但**类目与 optionCode 由服务端强制以标准品为准** —— 能改掉的话，标准品就退化成一个填表助手。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `stdNo` | `string` | 是 | 标准品号 |
| `categoryNo` | `string` | 是 | 所属类目。取用后**改不掉**：类目决定形态（生鲜要截单、服务不发货） |
| `categoryName` | `string` | 否 | 类目名，展示用 |
| `title` | `string` | 是 | 标题 |
| `titleI18n` | [`Record_string_string`](#record_string_string) | 否 | 标题的多语言版本 |
| `subtitle` | `string` | 否 | 副标题 |
| `cover` | `string` | 否 | 封面图 |
| `images` | `string`\[\] | 否 | 图集 |
| `specGroups` | [`SpecGroup`](#specgroup)\[\] | 是 | 每个选项都带 `optionCode` —— 跨店可比靠的就是它 |
| `keywords` | `string` | 否 | 别名/品牌/俗称，搜索用。端上可以不展示 |
| `status` | `string` | 否 | 状态 |
| `refCount` | `number` | 否 | 被引用次数，只给运营排序用 |
| `barcode` | `string` | 否 | 商品条码。**空是常态** —— 生鲜、现做熟食、服务本来就没有条码 |
| `source` | `string` | 否 | 出处：`OPS` 运营手录 / `OFF` 从 Open Food Facts 导入。 众包来的那批全是待审状态，运营靠它把「还没人看过的」与「自己录的」分开审。 |

### StaffLog

一条员工与授权的变更记录（B-11.10.3）。 **授权变更是权限扩散的唯一入口** —— 加人、停用、给角色、撤角色。 别的动作都有业务单据兜底，唯独这几个此前做完就没了： 三个月后问「谁把张三提成了店长」，库里只有一行当前状态。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `actor` | `string` | 否 | 操作人手机号（脱敏）。取不到当时身份时为空 —— 空就是空，不写「系统」 |
| `targetName` | `string` | 否 | 被操作员工的手机号（脱敏） |
| `action` | `string` | 是 | STAFF_ADD / STAFF_ENABLE / STAFF_DISABLE / ROLE_GRANT / ROLE_REVOKE |
| `storeName` | `string` | 否 | 涉及门店的名字。加人与启停为空 |
| `role` | [`StaffRole`](#staffrole) | 否 | 涉及的角色码。加人与启停为空 |
| `detail` | `string` | 否 | 人能读的一句话，直接展示 |
| `at` | `number` | 是 | 发生时间，毫秒时间戳 |

### StaffLoginReq

员工登录。与商家登录同形状，但打的是另一个端点、解析出的是另一套身份

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `phone` | `string` | 是 | 员工的登录手机号（老板在员工管理里加的那个） |
| `code` | `string` | 是 | 短信验证码 |

### StaffRole

门店角色（B 端）。**一人一店可持有多个**，权限取并集。 分界线画在「出错的后果」上，而不是功能重要性 —— 履约被拆成三种活，因为它们面对的对象不同：分拣对货、核销对顾客、发货对收件人。 拆开之后理货员与配送员才装得下。判断依据见 `docs/requirements/三端角色权限功能对齐清单.md` §4。 ⚠️ `CS` 与运营端的 `Role.CS` **同名不同义**：这个是商家自己雇的客服（只管自己店）， 那个是平台客服（跨商家、能仲裁）。 老板不在这里 —— 他是 `isOwner`，不需要逐店授权。

枚举取值：

- `MANAGER`
- `CLERK`
- `PICKER`
- `COURIER`
- `CS`

### StaffStatus

员工账号状态

枚举取值：

- `ACTIVE`
- `DISABLED`

### StockAlignMode

期初对齐方式。MALL 以商城库存为准（调实存）· COUNT 已实地盘点（不调）

枚举取值：

- `MALL`
- `COUNT`

### StockAlignNote

对齐清单一行的提示。ENTITY_MULTI_STORE 这件货在商城是全店共用一个数、要先按店设一次库存 · NO_ITEM 进销存里还没有这件货

枚举取值：

- `ENTITY_MULTI_STORE`
- `NO_ITEM`

### StockAlignRow

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `goodsNo` | `string` | 是 | 商品号 |
| `title` | `string` | 是 | 商品标题 |
| `skuNo` | `string` | 是 | SKU 号 |
| `spec` | `string,null` | 是 | 规格文字 |
| `onHand` | `number,null` | 是 | 进销存实存；进销存里没有这件货时为 null |
| `reserved` | `number,null` | 是 | 进销存占用（线上订单锁着的） |
| `mallStock` | `number` | 是 | 商城库存总量（含已锁定），与实存同口径 |
| `mallLocked` | `number` | 是 | 商城已锁定 |
| `diff` | `number,null` | 是 | 实存 − 商城库存；为 null 表示比不了 |
| `note` | [`StockAlignNote`](#stockalignnote) \| `null` | 是 | 为什么这一行不参与对齐；正常为 null |

### StockAlignmentBatch

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `batchNo` | `string` | 是 | Identifier of this inventory alignment batch. |
| `storeNo` | `string` | 是 | Store whose opening inventory is being aligned. |
| `mode` | [`StockAlignMode`](#stockalignmode) | 是 | Whether alignment adopts mall quantities or a physical count. |
| `snapshotVersion` | `string` | 是 | Inventory snapshot version used to guard against stale confirmation. |
| `expiresAt` | `number,null` | 是 | Expiry time in milliseconds; null when the preview has no expiry. |
| `status` | [`StockAlignmentBatchState`](#stockalignmentbatchstate) | 是 | Current preview or execution state of the batch. |
| `completed` | `number` | 是 | Number of rows aligned successfully. |
| `blocked` | `number` | 是 | Number of rows blocked from alignment. |
| `waiting` | `number` | 是 | Number of rows waiting for a later operation. |
| `rows` | `object`（见下）\[\] | 是 | Per-SKU proposed and completed alignment results. |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | — |
| `title` | `string` | 是 | — |
| `spec` | `string,null` | 是 | — |
| `beforeQty` | `number,null` | 是 | — |
| `reserved` | `number,null` | 是 | — |
| `mallStock` | `number` | 是 | — |
| `mallLocked` | `number` | 是 | — |
| `afterQty` | `number,null` | 是 | — |
| `status` | `string` | 是 | — |
| `operationNo` | `string` | 是 | — |
| `errorCode` | `string,null` | 是 | — |

### StockAlignmentBatchState

Preview and execution state of a stock alignment batch.

枚举取值：

- `PREVIEW`
- `PROCESSING`
- `PARTIAL`
- `BLOCKED`
- `COMPLETED`
- `STALE`
- `EXPIRED`

### StockBalance

一行库存（`BalanceVO`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `skuNo` | `string` | 否 | 平台商品的 SKU 号。**绑码要它** —— 条码的真源是 `prd_sku.barcode`， 那是商品域的列，那边不认识 `itemId`。 空 = 这件物料没有平台映射（独立交付形态下的自有主数据），**绑不了码**。 空时不要拿 `itemId` 顶替：两个域的 ID 长得都像编号，冒充了不会有人报错。 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `onHand` | `number` | 是 | 实存 |
| `reserved` | `number` | 是 | 预留：别人下了单还没付钱的量 |
| `available` | `number` | 是 | 可用 = 实存 − 预留。预留是别人下了单还没付钱的量，付了款才真扣 |
| `safetyStock` | `number` | 否 | 安全库存。低于它算缺货 —— 0 表示不设 |
| `lastMovedAt` | `string` | 否 | 最后一次动过的时间；滞销判据 |
| `flags` | `string`\[\] | 是 | SHORTAGE 缺货 · STALE 滞销。**空数组 = 这件没事** |

### StockCount

一张盘点单（`CountVO`）。**`bookQty` 是开单那一刻的快照** —— 端上不要拿当前余额去顶替它：盘的过程中照常卖，用当前数算差异， 中间卖掉的量会被算成盘亏，而那是一笔凭空出现的损失。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `countNo` | `string` | 是 | 盘点单号 |
| `status` | `string` | 是 | COUNTING 进行中 / POSTED 已过账 |
| `locationId` | `string` | 否 | 库位号 |
| `startedAt` | `string` | 否 | 开始盘点的时刻 |
| `operator` | `string` | 否 | 经手人 |
| `lines` | [`StockCountLine`](#stockcountline)\[\] | 是 | 明细行 |

### StockCountLine

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `bookQty` | `number` | 是 | 账面数：系统认为有多少 |
| `countedQty` | `number,null` | 否 | 还没填时是 null，**不是 0** —— 0 的意思是「盘了，一件不差」 |
| `diffQty` | `number,null` | 否 | 差异 = 实盘 − 账面。**正负都要能填**：多了和少了是两种问题 |
| `reasonCode` | `string` | 否 | 变动原因码。**盘点差异不为 0 时必填** —— 说不出原因的调整事后查不了账 |

### StockCrossStoreRow

跨店总览的一行（`CrossStoreVO`）：**一件货 × 全部库位**。 与 `StockBalance` 的区别是维度 —— 那一条是「一件货在一个库位」， 多门店商家看到的是同一件货重复 N 行；这一条把 N 行收成一行。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | 货号，点开一行取分布用的键 |
| `name` | `string` | 是 | 商品名 |
| `specText` | `string` | 否 | 规格文案（「500g/袋」这类），同名不同规格靠它分辨 |
| `baseUom` | `string` | 否 | 基本单位，数量后面跟着显示 |
| `onHand` | `number` | 是 | 全部库位合计 |
| `reserved` | `number` | 是 | 已被订单占用的量（合计）—— 在库但不能再卖 |
| `available` | `number` | 是 | 可卖量合计 = onHand - reserved。**店主真正该看的是这个数** |
| `shortageLocations` | `number` | 是 | **缺货的库位数**，不是缺货的件数。列表按它降序 —— 五家店断了三家的那件货，比某一家店少两袋更值得先看见。 |
| `byLocation` | `object`（见下）\[\] | 是 | 各库位分布，**随列表一起下发**：点开一行不再发第二次请求 |

`byLocation[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `locationId` | `string` | 是 | — |
| `locationName` | `string` | 是 | — |
| `onHand` | `number` | 是 | — |
| `safetyStock` | `number` | 否 | — |

### StockDocKind

库存台账的方向。IN 入库 / OUT 出库 —— 台账不可变，只有查看没有编辑

枚举取值：

- `IN`
- `OUT`

### StockDocument

单据中心的一行（`DocumentVO`）。四类单据长得不一样，下发的是它们的交集

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `kind` | `string` | 是 | IN 入库 · OUT 出库 · COUNT 盘点 · TRANSFER 调拨 |
| `docNo` | `string` | 是 | 单号 |
| `status` | `string` | 是 | DRAFT / POSTED / VOIDED，调拨还有 SHIPPED / RECEIVED |
| `label` | `string` | 否 | 取值域码，用来查文案：`PURCHASE` / `SCRAP` / `RETURN_SUPPLIER` / `COUNT` / `TRANSFER`…… **文案在端上，不在后端。** 此前这些码被后端拼进 `subtitle` 直接下发， 商家看到的是 `SCRAP`；而盘点与调拨那两行是后端硬编码的中文， 阿语商家看到的是中文。两种坏法藏在同一个字段里。 |
| `subtitle` | `string` | 否 | **只有自由文本**：供应商名、去向名、订单号、库位名。 再往里塞枚举的话，上面那条修的东西下一轮就长回来了。 |
| `totalQty` | `number` | 是 | 本单合计数量，按明细行汇总 |
| `occurredAt` | `string` | 是 | 业务发生时刻。**不是落库时刻** —— 补录昨天的进货，这里是昨天 |
| `operator` | `string` | 否 | 经手人 |

### StockItemDetail

某个物料在各库位的分布（`ItemDetailVO`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string,null` | 否 | Optional platform mapping; never substitute itemId. |
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `baseUom` | `string` | 否 | 基本计量单位（个/斤/箱）。**所有数量都以它为准**，收货填别的单位要先换算 |
| `barcode` | `string` | 否 | 条码。**一个物料可以有多个**（换包装还是同一件货），这里给主条码 |
| `itemCode` | `string` | 否 | 商家自己的货号，对接 ERP 用 |
| `onHand` | `number` | 是 | 实存 |
| `reserved` | `number` | 是 | 预留：别人下了单还没付钱的量 |
| `available` | `number` | 是 | 可用 = 实存 − 预留 |
| `safetyStock` | `number` | 是 | 安全库存的**默认阈值**（物料上那一级）。低于它算缺货。 **`0` 是「不预警」不是「低于 0 才报」** —— 界面上要写成「不预警」， 显示成 0 的话商家会以为是个没设好的数而去改它。 |
| `byLocation` | `object`（见下）\[\] | 是 | 在各库位的分布。总数与上面的 onHand 一致，对不上就是有库位没登记。 `safetyStock` 是**该库位的覆盖值**，`undefined` = 跟随上面那个默认值。 与「显式设成 0」是两件事：后者是这个库位不预警。 |

`byLocation[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `locationId` | `string` | 是 | — |
| `locationName` | `string` | 是 | — |
| `onHand` | `number` | 是 | — |
| `safetyStock` | `number` | 否 | — |

### StockLedgerPage

台账一页（`LedgerPageVO`）。游标由服务端给，前端不要自己拿最后一行的 id 推

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entries` | [`StockLedgerRow`](#stockledgerrow)\[\] | 是 | 本页的台账行 |
| `nextCursor` | `number,null` | 否 | 下一页游标。**由服务端给**，前端不要自己拿最后一行的 id 推 |

### StockLedgerRow

台账一行（`LedgerVO`）。**不可变** —— 只有查看，没有编辑

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | 行号。台账不可变，它只用来分页定位 |
| `itemId` | `string` | 是 | 这一行动的是哪件货。**按单查靠它** —— 只给单号的话那一屏是一列没名字的数 |
| `itemName` | `string` | 是 | 货品名。台账只存 item_id，名字是 join 出来的 —— 只给单号的话那一屏是一列没名字的数 |
| `docKind` | [`StockDocKind`](#stockdockind) | 是 | IN 入库 / OUT 出库 |
| `docNo` | `string` | 是 | 单号 |
| `reasonCode` | `string` | 是 | 变动原因码。**盘点差异不为 0 时必填** —— 说不出原因的调整事后查不了账 |
| `qtyDelta` | `number` | 是 | 本行的变动量。**有符号**：入库为正、出库为负 |
| `balanceAfter` | `number` | 是 | 这一行之后的结存。台账靠它自证连续，断一行就能看出来 |
| `occurredAt` | `string` | 是 | 业务发生时刻。**不是落库时刻** —— 补录昨天的进货，这里是昨天 |
| `operator` | `string` | 否 | 经手人 |

### StockLocation

库位（`InvLocation`）。**仓是一种库位，不是一种门店**

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `locationId` | `string` | 是 | 库位号 |
| `name` | `string` | 是 | 货品名 |
| `kind` | `string` | 是 | STORE 门店 · WAREHOUSE 仓 · TRANSIT 在途（系统的，不可删） |
| `externalRef` | `string` | 否 | 门店库位对应的 storeNo |
| `sourceLocationId` | `string` | 否 | 发货源：设了之后这家店下单扣的是源仓的库存。**不允许接力** |
| `isDefault` | `number` | 否 | 默认库位。一个主体**恰好一个** —— 它是「没指定库位时进哪儿」的答案 |
| `status` | `string` | 否 | 状态 |
| `ownerId` | `string` | 否 | 所属主体（商家号） |
| `regionRef` | `string` | 否 | 所属区域引用 |
| `disabledAt` | `string,null` | 否 | 停用时间；空 = 在用 |
| `holderRef` | `string,null` | 否 | 持有方引用（如在途库位挂的单据） |
| `createdAt` | `string` | 否 | 创建时间 |
| `updatedAt` | `string` | 否 | 最后更新时间 |

### StockMonthly

进销存月报（`MonthlyVO`）。界面上要能看出 期初 + 进 − 销 − 损 ± 调 = 期末

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `month` | `string` | 是 | 月份（`2026-08`） |
| `opening` | `number` | 是 | 期初结存 |
| `purchased` | `number` | 是 | 本月进货 |
| `sold` | `number` | 是 | 本月销售 |
| `lost` | `number` | 是 | 本月报损 |
| `adjusted` | `number` | 是 | 本月盘盈盘亏。**有符号** |
| `closing` | `number` | 是 | 期末结存。界面上要能看出 期初 + 进 − 销 − 损 ± 调 = 期末 |
| `balanced` | `boolean` | 是 | 算式对不对得上。**对不上要显眼**，那说明台账漏了一笔 |
| `soldCostMinor` | `number` | 是 | 本月销售出库的成本合计（分）。**按每一笔当时的单位成本累加**， 不是「销量 × 当前成本价」—— 后者在进价波动时会把上个月的账算成今天的价。 **这不是毛利。** 毛利 = 收入 − 成本，而收入不在进销存域： 出库单只带成本、不带售价（同一件货不同渠道价不一样，写进来就有了第二个真源）。 要毛利得由知道收入的那一侧拿这个数去减。 |
| `lostCostMinor` | `number` | 是 | 本月报损 + 盘亏的成本合计（分）—— 「这个月亏了多少钱」那个数 |

### StockOverview

Merchant stock overview; matches InventoryOverviewQuery. Null physical values mean unknown, not zero.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Merchant store identifier used to scope inventory values. |
| `skuNo` | `string` | 是 | SKU identifier for the inventory row. |
| `unit` | `string,null` | 是 | Physical stock unit; null when the SKU has no configured unit. |
| `inventoryState` | [`InventoryOnboardingState`](#inventoryonboardingstate) | 是 | Inventory onboarding state: unmanaged, initializing or mapped. |
| `accountingMode` | [`InventoryAccountingMode`](#inventoryaccountingmode) | 是 | Current accounting policy; the server only supports payment-time deduction. |
| `onHand` | `number,null` | 是 | Physical on-hand quantity; null means the value is unknown. |
| `reserved` | `number,null` | 是 | Quantity reserved by open fulfillment work; null means unknown. |
| `available` | `number,null` | 是 | Physical quantity not reserved; null means it cannot be calculated. |
| `safetyStock` | `number,null` | 是 | Minimum desired physical quantity; null when no safety stock is configured. |
| `supplyAvailable` | `number,null` | 是 | Quantity currently available to fulfill supply-side demand. |
| `onlineSellable` | `number` | 是 | Quantity the online store may currently sell. |
| `onlineLocked` | `number` | 是 | Quantity withheld from online sale by active locks. |
| `salesStockMode` | `string` | 是 | Rule controlling online sellable quantity. |
| `ruleSource` | `object`（见下） | 是 | Rule scope and parameters that produced the online sellable quantity. |
| `syncEnabled` | `boolean` | 是 | Whether online stock changes are synchronized to inventory. |
| `syncHealth` | `string` | 是 | Synchronization health marker returned by the service. |
| `asOf` | `number` | 是 | Millisecond timestamp at which this inventory view was calculated. |

`ruleSource` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeType` | `string` | 是 | — |
| `scopeRef` | `string` | 是 | — |
| `ruleType` | `string` | 是 | — |
| `param` | `number` | 是 | — |

### StockRank

榜单一行（`RankVO`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | 物料号。**进销存自己的编号**，与商城的 skuNo 靠 inv_item_ref 对上 —— 跨库不能外键 |
| `name` | `string` | 是 | 货品名 |
| `specText` | `string` | 否 | 规格描述（「10斤装」）。人读的，不参与匹配 |
| `qty` | `number` | 是 | 数量。⚠️ **两种榜含义不同**：动销榜是销量，滞销榜是库存量 |
| `costAmountMinor` | `number,null` | 否 | 金额（分）。**滞销榜不算这个数，会是 `null`** —— 后端没配 `NON_NULL`，null 是照常下发的，所以类型要允许它。 兜底成 0 会让人以为这批货不值钱，而它恰恰是压着钱的那批。 |

### StockSummary

库存总览的三个数（`SummaryVO`）。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemCount` | `number` | 是 | 在管货品数 |
| `shortageCount` | `number` | 是 | 缺货件数（低于安全库存） |
| `staleCount` | `number` | 是 | 滞销件数（长期未动销） |
| `inTransitCount` | `number` | 是 | 待收货的调拨单数。**按单不按件** —— 收货是按单做的，给件数点不进任何一张单 |
| `openCountNo` | `string,null` | 否 | 还开着的那张盘点单的单号，没有就没有这个字段。 **给单号不给个数**：工作台的「继续盘点」要带着它跳， 不带的话那一页会开一张**新的**盘点单，而按钮上写着「继续」。 |

### StockSyncOperationRecord

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `operationNo` | `string` | 是 | Identifier of this stock synchronization operation. |
| `skuNo` | `string` | 是 | SKU whose stock was synchronized. |
| `reason` | `string` | 是 | Business reason recorded for the synchronization. |
| `status` | [`StockSyncOperationState`](#stocksyncoperationstate) | 是 | Current processing state of the operation. |
| `result` | `object`（见下） \| `null` | 是 | Applied quantity change or skip details; null before processing finishes. |
| `updatedAt` | `string` | 是 | Time when this operation was last updated. |

### StockSyncOperationState

Processing state of a persisted stock synchronization command.

枚举取值：

- `PROCESSING`
- `WAITING`
- `FAILED`
- `BLOCKED`
- `COMPLETED`

### StockSyncState

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `state` | [`StockSyncStatus`](#stocksyncstatus) | 是 | 同步状态 |
| `enabled` | `boolean` | 是 | 是否在同步 |
| `alignedAt` | `number,null` | 是 | 期初对齐时间（毫秒）；没对齐为 null |
| `alignMode` | [`StockAlignMode`](#stockalignmode) \| `null` | 是 | 期初对齐方式；没对齐为 null |

### StockSyncStatus

同步状态。NOT_ALIGNED 还没做期初对齐 · ALIGNED 已对齐、未开启 · SYNCING 同步中

枚举取值：

- `NOT_ALIGNED`
- `ALIGNED`
- `SYNCING`

### StockTransfer

一张调拨单（`TransferVO`）。**草稿态没有行**（行在发出的那张出库单上），不是空单

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `transferNo` | `string` | 是 | 调拨单号 |
| `status` | [`TransferStatus`](#transferstatus) | 是 | 见  {@link  TransferStatus } |
| `fromLocationId` | `string` | 否 | 调出库位 |
| `fromLocationName` | `string` | 否 | 调出库位名 |
| `toLocationId` | `string` | 否 | 调入库位 |
| `toLocationName` | `string` | 否 | 调入库位名 |
| `shippedAt` | `string` | 否 | 发货时刻。空 = 还没发 |
| `receivedAt` | `string` | 否 | 收货时刻。空 = 在途 —— **在途的货两头都不算实存** |
| `carrierName` | `string` | 否 | 承运方名字快照。空 = 自己送或发货时没记 —— 不是「数据缺失」 |
| `trackingNo` | `string` | 否 | 运单号。与 carrierName 一起给收货方核对用 |
| `totalQty` | `number` | 是 | 本单合计数量，按明细行汇总 |
| `lines` | `object`（见下）\[\] | 是 | 明细行 |

`lines[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemId` | `string` | 是 | — |
| `name` | `string` | 是 | — |
| `specText` | `string` | 否 | — |
| `qty` | `number` | 是 | — |
| `uom` | `string` | 否 | — |

### Store

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `market` | `string,null` | 否 | 门店所属主体的经营市场；未补经营上下文的列表可为空 |
| `currency` | `string,null` | 否 | 经营市场币种，取 sys_market；市场元数据不可用时为空 |
| `currencyScale` | `number,null` | 否 | 币种的小数位数，取 sys_market；市场元数据不可用时为空 |
| `timeZone` | `string,null` | 否 | 经营市场时区，取 sys_market；市场元数据不可用时为空 |
| `industryCode` | `string,null` | 否 | 建店保存的行业码；自填行业为 OTHER，存量门店可为空 |
| `subIndustryCode` | `string,null` | 否 | 建店保存的子业态码；自填子业态为 OTHER，存量门店可为空 |
| `businessTypeCode` | `string,null` | 否 | 门店经营类型码，存量门店可为空 |
| `industryText` | `string,null` | 否 | 选择 OTHER 时填写的行业名称，未自填时为空 |
| `subIndustryText` | `string,null` | 否 | 选择 OTHER 时填写的子业态名称，未自填时为空 |
| `storeNo` | `string` | 是 | 门店号。一旦生成不再变 —— 换主体只换归属，不换它 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址。顾客据此找到取货点，也是履约范围的锚点 |
| `isDefault` | `boolean` | 是 | 是否默认店。一个主体**恰好一家** —— 它是「找不到具体门店时去哪」的答案 |
| `status` | [`StoreStatus`](#storestatus) | 是 | ACTIVE 正常营业 / READONLY 已停用（不再接新单，已有单照常履约） |
| `payMerchantNo` | `string` | 否 | 这家店用哪个收款号。**空 = 用主体的默认收款号**，不是"没配" |
| `payReady` | `boolean` | 是 | 这家店现在能不能收钱。照它显示，别自己去比状态串 |
| `staffCount` | `number` | 是 | 授权到这家店的员工数（不含老板）。0 表示只有老板能管这家店 |
| `rating` | `number` | 否 | 门店评分 ×10（V155）。与主体评分是两个数：主体分是各店的合成，反过来推不回去 |
| `ratingCount` | `number` | 否 | 计入门店评分的条数。**0 = 暂无评价**，不是 0 分 |
| `planSuspended` | `boolean` | 否 | 这家店的只读**是套餐降级压下来的**，不是店主自己停的。 <p>两者的 `status` 一模一样（都是 `READONLY`），而端上要给的下一步完全不同： 降级压的要**补缴/升档**，自己停的**点一下启用就开**。 不分开的表现是店主反复点那个对降级店无效的启用按钮。 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（09 §0.4）：生命周期、营业、下线、套餐只读与「能否接单」。 老后端不发 —— 端上用 `storeStateOf` 从 status/planSuspended 推一份。 |
| `businessMode` | [`BusinessMode`](#businessmode) | 否 | 经营模式（门店级）。自营门店加经营类目不判资质，「调整经营类目」面板因此不标「需资质」 （TDD-门店经营类目）。老后端不发 —— 端上按「不是自营」处理，宁可多提示不少提示。 |
| `selfOperated` | `boolean` | 否 | 所属主体是不是平台自营（mch_entity.self_operated）。后端免资质按它判， 「调整经营类目」面板标不标「需资质」也按它 —— **不要改回读 businessMode**： 那一列每家新店默认都是 SELF_OPERATED，包括第三方商家的店（TDD-门店经营类目 §10） |
| `slug` | `string` | 否 | 门店代码（V357）：店主自己定的那一串，对外链接 `hxmall.top/s/<代码>` 里露出来的那一段。 **空 = 还没设过**，链接回落系统发的店铺码（6 位随机大写，读不出是谁家的店）。 格式与保留词的判据在后端 `StoreSlugs`，端上那份提示要与它同口径 —— 提交回来才报错的话，店主得试几次才知道规则。 |
| `shareUrl` | `string` | 否 | 这家店的对外链接（完整地址，V357）。**后端拼好发下来，端上不自己拼** —— 域名写在端上就会有两处真源，而它已经错过一次：此前后端写死 `shop.example.com`， 商家把那个链接印了贴纸才发现指向一个不存在的地方。 **空 = 后端没配域名**，端上据此不显示链接，而不是显示一个点不开的地址。 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |

### StoreActivity

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | 活动号 |
| `name` | `string` | 是 | 活动名。商家自己起，出现在活动列表与冲突提示里 |
| `goal` | `string,null` | 否 | `ACQUIRE` 拉新 / `WAKEUP` 唤回 / `CLEAR` 清库存 / `BASKET` 提客单。只影响建的时候的默认值 |
| `storeNo` | `string,null` | 否 | 限定到某一家门店。空 = 主体下所有门店 |
| `triggerType` | `string` | 是 | `NONE` / `AMOUNT` 满额 / `QTY` 件数 / `GOODS` 命中商品 / `GROUP` 拼够人数成团 |
| `triggerAmountMinor` | `number,null` | 否 | 满额门槛（分）。triggerType=AMOUNT 时用 |
| `triggerQty` | `number,null` | 否 | 满件门槛。triggerType=QTY 时用 |
| `benefitType` | `string` | 是 | `CUT` 减钱 / `PRICE` 改单价 / `GIFT` 送商品 / `COUPON` 发券 |
| `benefitAmountMinor` | `number,null` | 否 | 优惠金额（分）。CUT 是减多少，PRICE 是改成多少 |
| `benefitQty` | `number,null` | 否 | 赠品件数。benefitType=GIFT 时用 |
| `benefitRef` | `string,null` | 否 | 赠品商品号或券号，随 benefitType 变 |
| `scheduleType` | `string` | 是 | `ONE_OFF` 短期 / `ALWAYS_ON` 长期 / `RECURRING` 周期 |
| `startAt` | `number,null` | 否 | 开始时刻（毫秒） |
| `endAt` | `number,null` | 否 | 结束时刻（毫秒） |
| `scheduleRule` | `string,null` | 否 | RECURRING 的 JSON：`{"weekdays":[3],"from":"08:00","to":"20:00"}` |
| `quota` | `number,null` | 否 | 限量：这个活动最多优惠多少单。空 = 不限量 |
| `quotaUsed` | `number` | 是 | 已用掉的限量 |
| `quotaLeft` | `number,null` | 否 | 还剩多少 = quota - quotaUsed。不限量时为空 |
| `budgetMinor` | `number,null` | 否 | 预算上限（分）。空 = 不限 —— 用尽后自动停，已享受的不回收 |
| `budgetUsedMinor` | `number` | 是 | 已花掉的预算（分） |
| `maxExposureMinor` | `number,null` | 否 | 最大敞口 = 限量 × 单次优惠。建活动页要显示它 |
| `audiences` | `object`（见下）\[\] | 是 | 空数组 = **对所有人生效**。老活动迁过来就是这个状态 |
| `goodsNos` | `string`\[\] | 是 | 参与的商品。空 = 全店商品都参与 |
| `status` | `string` | 是 | `DRAFT` / `RUNNING` / `PAUSED` / `ENDED` |
| `endedReason` | `string,null` | 否 | `EXPIRED` / `QUOTA` / `BUDGET` / `MANUAL`。商家问「怎么停了」要有答案 |
| `liveNow` | `boolean` | 是 | 此刻是不是真的在生效。**与 status 分开**：周期活动在非时段里 status 仍是 RUNNING， 而商家问的是「现在减不减」。 |
| `cutoffTime` | `string,null` | 否 | 社区集单（`CUTOFF`）：每期截单时刻 HH:mm，市场时区 |
| `pickupOffset` | `number,null` | 否 | 社区集单：提货日 = 截单日 + N 天，缺省 1 |
| `pickupFrom` | `string,null` | 否 | 社区集单：提货日几点起可取 HH:mm |
| `minQty` | `number,null` | 否 | 社区集单：起订量（份）。空 = 不设，截单即成 |
| `periodQuota` | `number,null` | 否 | 社区集单：每期份数上限。空 = 不限 |
| `decideHours` | `number,null` | 否 | 社区集单：未达起订量时的处理时限（小时）。空 = 平台缺省 14，每个活动可单独配 |
| `groupHours` | `number,null` | 否 | 拼团（`GROUP`）：开团后多少小时内成团。空 = 24 |
| `rules` | [`ActivityRuleItem`](#activityruleitem)\[\] \| `null` | 否 | 自己组合（COMBO）的条件与优惠；其余玩法为空 |

`audiences[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | — |
| `value` | `string` | 是 | — |

### StoreBusinessState

营业：营业 / 停业

枚举取值：

- `OPEN`
- `PAUSED`

### StoreCategoriesSaveReq

整份替换本店经营类目（`mSaveStoreCategories`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号 |
| `items` | `object`（见下）\[\] | 是 | 全量类目，顺序即展示顺序 |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | — |
| `displayName` | `string` | 否 | — |
| `sort` | `number` | 否 | — |

### StoreCategory

门店经营类目 —— 商家给自己的店摆的<b>货架</b>。 <p>与「主体已获授权的类目」是两件事：那是<b>平台批的证</b>（能不能卖这一类）， 这是<b>商家的货架</b>（店里怎么摆）。责任人不同，所以不合成一个字段。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | 平台类目号。**改显示名不动它** —— 跨店聚合与比价都认这个 |
| `name` | `string` | 是 | 展示名：`displayName` 有就用它，否则是平台类目名。直接照它渲染 |
| `platformName` | `string` | 是 | 平台类目名。改名时要让商家看得见自己改的是谁 |
| `displayName` | `string` | 否 | 商家改的名。空 = 用平台名，不是「叫空字符串」 |
| `sort` | `number` | 是 | 店内展示顺序，小的在前。商家拖出来的顺序 |
| `goodsCount` | `number` | 是 | 这个货架上有几件商品 —— **撤架之前商家要看得见代价**（有货就撤不掉） |
| `onSaleCount` | `number` | 是 | 正在卖的件数。**与 goodsCount 分开**：商家问「这一类卖得怎么样」时要的是它， 问「能不能撤架」时要的是上面那个（含下架与待审的全部）。 |
| `pendingCount` | `number` | 是 | 待审的件数。它常常是「这一类为什么看起来没货」的答案 |

### StoreCategorySpecs

「我的规格」里的一组：**这家店的一个货架类目**，以及它能用到的规格。 <p>按货架类目给而不是给平台的全部通用维度：一家只卖蔬菜和肉的店， 看到「尺码」「口径」「时长」是纯噪音，而噪音会让他觉得这一页与自己无关。 <p>`dims` 可能是空的 —— 那是运营还没给这个类目配规格，**商家看得见才问得出来**。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `categoryNo` | `string` | 是 | 类目号 |
| `categoryName` | `string` | 是 | 店主改过名的用店主的叫法（「好菜」而不是「蔬菜」）—— 这一页是给他看的 |
| `dims` | [`SpecTemplate`](#spectemplate)\[\] | 是 | 销售规格：买家要挑一档，每档单独定价、单独算库存 |
| `props` | [`SpecTemplate`](#spectemplate)\[\] | 否 | 商品参数：只描述，不分 SKU、不影响价格与库存。 <p>与 `dims` 并排而不是合成一列加个字段：它们在界面上是两块， 合成一列端上每处都要先过滤，而漏过滤一次就是「产地」被当成规格。 |

### StoreEditReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 改名时要改的门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店。新建时不用传 |
| `name` | `string` | 是 | 门店名 |
| `address` | `string` | 否 | 门店地址 |
| `categoryNos` | `string`\[\] | 否 | 这家店摆哪些货架（**只有新建时有意义**，改名时后端忽略）。 <p><b>不传 = 复制默认店的</b>：多门店商家开分店卖的多半是同一批货， 从零勾选是纯负担。一个都没有也合法 —— 建品时会自动加入。 |
| `entityNo` | `string` | 否 | 这家店挂在哪张证照下（多证照）。 <p><b>不传 = 当前证照</b>，与单证照时代一模一样 —— 只有一张证照的账号 端上整个不渲染这一步。传了别人的证照号后端直接 403，不会静默落到当前这张。 <p>注意**额度按证照算**：挂到另一张证照下时撞的是那张的门店额度， 而不是当前这张的。这是应该的，额度是那张证照买的。 |

### StoreFulfillment

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `channels` | [`StoreFulfillmentChannel`](#storefulfillmentchannel)\[\] | 是 | 固定四行，顺序即开关顺序 —— 服务端补缺，端上不用自己造 |

### StoreFulfillmentChannel

门店送货方式的一行（方案 v4：channel 挂门店，每店每路一行）。 <p>取代商家级 fulfillmentReach 单选。四路可配：STORE_PICKUP / NEIGHBOR_PICKUP / MERCHANT_DELIVERY / EXPRESS —— 服务类两值是商品属性，不出现在这里。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | [`FulfillmentType`](#fulfillmenttype) | 是 | 履约渠道（快递 / 到店自提 / 邻里自提 / 商家自送 / 上门预约） |
| `enabled` | `boolean` | 是 | 开着没有。**关掉意味着这条路从此不接新单**，已有的单照常履约 |
| `denied` | `boolean` | 是 | 准入矩阵不允许（按主体类型）。端上置灰＋原因，不隐藏 |
| `templateNo` | `string,null` | 否 | 仅 EXPRESS：运费模板号；空 = 平台默认模板 |
| `pickups` | [`PickupRef`](#pickupref)\[\] | 否 | 仅 NEIGHBOR_PICKUP（P1）：已引用的取货点，含 PENDING 的自建点（商家要看到「审核中」） |
| `locked` | `boolean` | 否 | 运营锁路（P2）：置灰不可改，文案「平台已暂停，联系运营」 |
| `scopeMode` | `string` | 否 | ALL / SUBSET（P2）：这一路只送经营范围的一个子集 |
| `areaNos` | `string`\[\] | 否 | SUBSET 时适用的范围项 area_no |
| `inherited` | `boolean` | 否 | 这一路是「沿用商户设置」开着的：门店还没有任何生效的门店级配置，买家侧按主体 `fulfillmentReach` 兜底，兜底那一路在这里 `enabled=true, inherited=true`。 端上可标「沿用商户设置」；商家存一次之后门店有了自己的配置，就不再出现。 |

### StoreFulfillmentSaveReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号（09-API设计 §0.6：不进路径）；不传 = 所选门店（X-Store-No） |
| `channels` | `object`（见下）\[\] | 是 | 全量：四路各一条。channel 值域 = 商家可配四路，服务端在写入口拦越界 |

`channels[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `channel` | `string` | 是 | — |
| `enabled` | `boolean` | 是 | — |
| `templateNo` | `string,null` | 否 | 仅 EXPRESS：运费模板号，空 = 平台默认 |
| `pickupNos` | `string`\[\] | 否 | 仅 NEIGHBOR_PICKUP：取货点引用，全量替换；不传 = 不改 |
| `scopeMode` | `string` | 否 | P2：ALL / SUBSET；不传 = 不改 |
| `areaNos` | `string`\[\] | 否 | P2：SUBSET 时适用的范围项 area_no，全量替换 |

### StoreIssuerOption

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the issuer scope is a store or a brand. |
| `scopeNo` | `string` | 是 | Brand or store identifier selected by scopeType. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | `string` | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `writeMode` | `string` | 是 | Issuer writing mode describing which stored-value commands are currently supported. |
| `canRecharge` | `boolean` | 是 | Whether the account and selected issuer currently permit recharging. |
| `canRedeem` | `boolean` | 是 | Whether the selected issuer currently permits stored-value redemption. |
| `unavailableReason` | `string,null` | 是 | Server-provided explanation of why this account or issuer cannot be used. |

### StoreIssuerOptions

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `legacyMode` | `boolean` | 是 | Whether this store still uses the compatibility issuer arrangement. |
| `issuers` | [`StoreIssuerOption`](#storeissueroption)\[\] | 是 | Issuer options applicable to the current store. |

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

### StorePaySettingReq

开 / 关线下收款与货到付款（`mSaveStorePaySetting`）；不传的开关 = 不改

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 否 | 门店号 |
| `offlinePayEnabled` | `boolean` | 否 | 线下收款 |
| `codEnabled` | `boolean` | 否 | 货到付款 |

### StorePointAccount

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `snapshot` | `object`（见下） | 是 | 服务端冻结的账务或准备快照 |
| `exists` | `boolean` | 是 | 账户是否已经创建，未创建不代表查询失败 |
| `version` | `number` | 是 | 当前版本号，变更按版本校验 |

`snapshot` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `holderType` | `string` | 是 | 账本持有人类型 |
| `holderNo` | `string` | 是 | 账本持有人编号，与持有人类型联合定位 |
| `buckets` | [`Record_string_number`](#record_string_number) | 是 | 按账本分桶保存的积分余额 |
| `frozen` | `boolean` | 是 | 是否冻结该账户新增使用 |
| `expireAt` | `number,null` | 是 | 服务端计算的过期时间，Unix 毫秒；无则为空 |
| `expiryRevision` | `number` | 是 | 账户失效计划修订号 |
| `lastActiveAt` | `number` | 是 | 最近有效账务活动时间，Unix 毫秒 |

### StorePointAgreement

Frozen, store-scoped acceptance. Route fields are read-only server snapshots.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `agreementNo` | `string` | 是 | 门店接受协议编号 |
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `merchantNo` | `string` | 是 | 门店归属主体编号，不作为积分隔离维度 |
| `storeNo` | `string` | 是 | 积分业务隔离的门店编号 |
| `signedBy` | `string` | 是 | 签署该门店协议的主体属主 |
| `termsVersion` | `string` | 是 | 接受的条款版本 |
| `termsHash` | `string` | 是 | 接受条款的内容摘要 |
| `termsText` | `string` | 是 | 接受时冻结的条款正文 |
| `settleMode` | [`StorePointAgreementSettleMode`](#storepointagreementsettlemode) | 是 | 门店按单或按期结算方式 |
| `path` | [`FundsMode`](#fundsmode) | 是 | 冻结的直连或归集资金路径 |
| `channel` | `string` | 是 | 冻结的支付通道编码 |
| `accountVersion` | `string` | 是 | 冻结的收款账户版本 |
| `state` | `string` | 是 | 服务端处理状态 |

### StorePointAgreementSettleMode

StorePointAgreement 的 settleMode 取值域，按服务端契约校验。

枚举取值：

- `PER_ORDER`
- `PERIODIC`

### StorePointEntryPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | `object`（见下）\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标 |
| `hasMore` | `boolean` | 是 | 是否还有后续记录 |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | 持久记录主键 |
| `entryNo` | `string` | 是 | 不可变积分分录编号 |
| `voucherNo` | `string` | 是 | 原记账凭证编号 |
| `voucherDocumentNo` | `string,null` | 否 | — |
| `direction` | `string,null` | 否 | — |
| `businessRef` | `string,null` | 否 | — |
| `orderNo` | `string,null` | 否 | — |
| `holderType` | `string` | 是 | 账本持有人类型 |
| `holderNo` | `string` | 是 | 账本持有人编号，与持有人类型联合定位 |
| `bucket` | `string` | 是 | 积分账本或资金池分桶 |
| `deltaPoints` | `number` | 是 | 该分录积分变化，负值表示扣减 |
| `afterPoints` | `number` | 是 | 该分录完成后的积分余额 |
| `at` | `number` | 是 | 服务端事件时间，Unix 毫秒 |

### StorePointSignRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `termsVersion` | `string` | 是 | 接受的条款版本 |
| `termsHash` | `string` | 是 | 接受条款的内容摘要 |
| `settleMode` | [`StorePointAgreementSettleMode`](#storepointagreementsettlemode) | 是 | 门店按单或按期结算方式 |
| `channel` | `string` | 是 | 冻结的支付通道编码 |

### StorePointStatement

Current-store statement projection; source positions and bank routes remain server-side.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `id` | `number` | 是 | 账单游标ID |
| `statementNo` | `string` | 是 | 门店积分账单号 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `storeNo` | `string` | 是 | 账单所属门店号 |
| `fromMillis` | `number` | 是 | 账期起始时间，毫秒时间戳 |
| `toMillis` | `number` | 是 | 账期结束时间，毫秒时间戳 |
| `state` | `string` | 是 | 账单当前状态 |
| `revision` | `number` | 是 | 账单修订号，提交确认或异议时必须匹配 |
| `points` | `number` | 是 | 本修订积分合计 |
| `disputeReason` | `string,null` | 是 | 当前异议原因，无异议时为空 |
| `revisions` | `object`（见下）\[\] | 是 | 历史修订摘要，number为修订号，points为积分数，reason为修订原因 |

`revisions[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `number` | `number` | 是 | — |
| `points` | `number` | 是 | — |
| `reason` | `string,null` | 是 | — |

### StorePointStatementChange

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `statementNo` | `string` | 是 | 门店积分账单号 |
| `revision` | `number` | 是 | 账单修订号，提交确认或异议时必须匹配 |
| `reason` | `string` | 是 | 确认或异议的操作原因 |

### StorePointStatementLinePage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | `object`（见下）\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标，无更多记录时保留末尾游标 |
| `hasMore` | `boolean` | 是 | 是否还有下一页 |

`rows[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | — |
| `subOrderNo` | `string` | 是 | — |
| `points` | `number` | 是 | — |

### StorePointStatementPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rows` | [`StorePointStatement`](#storepointstatement)\[\] | 是 | 本页记录 |
| `next` | `number` | 是 | 下一页游标，无更多记录时保留末尾游标 |
| `hasMore` | `boolean` | 是 | 是否还有下一页 |

### StorePointStatementReceipt

Receipt of an audited statement decision; this does not assert bank payout success.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `requestId` | `string` | 是 | 请求幂等号，同一次操作重试保持不变 |
| `operation` | `string` | 是 | 已受理的操作类型 |
| `typeCode` | `string` | 是 | 积分类型编码 |
| `reference` | `string` | 是 | 操作关联的账单号 |
| `at` | `number` | 是 | 操作受理时间，毫秒时间戳 |

### StorePointTerms

Current store's published acceptance terms.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `version` | `string` | 是 | 当前版本号，变更按版本校验 |
| `hash` | `string` | 是 | 发布条款的内容摘要 |
| `text` | `string` | 是 | 发布条款正文 |

### StorePointType

Pay ledger views are scoped to the authenticated current store and one points type.

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `earningPaused` | `boolean` | 否 | Whether new earning is paused; existing accounting obligations still complete. |
| `orderDefault` | `boolean` | 否 | Whether this type is the server-selected default for order rewards. |
| `name` | `string` | 是 | 积分名称 |
| `deductRatioBp` | `number` | 是 | 最大抵扣比例，万分比 |
| `idleDays` | `number` | 是 | 无活动失效天数 |
| `typeCode` | `string` | 是 | 积分类型唯一编码 |
| `market` | `string` | 是 | 市场代码 |
| `currency` | `string` | 是 | ISO 货币代码 |
| `scale` | `number` | 是 | 货币最小单位精度 |
| `rate` | `object`（见下） | 是 | 积分与最小货币单位的换算比例 |
| `status` | [`StorePointTypeStatus`](#storepointtypestatus) | 是 | 服务端业务状态 |

`rate` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `pointsUnit` | `number` | 是 | 换算比例中的积分数量 |
| `minorUnit` | `number` | 是 | 换算比例中的最小货币单位数量 |

### StorePointTypeStatus

StorePointType 的 status 取值域，按服务端契约校验。

枚举取值：

- `DRAFT`
- `ACTIVE`
- `DRAINING`
- `RETIRED`

### StorePointsTypeQuery

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `typeCode` | `string` | 是 | 积分类型唯一编码 |

### StoreProfile

店铺门面（B-11.2 店铺装修 → C 端门店主页的数据源）。 与 Merchant 分开：Merchant 是平台建档的商家主数据（名称/资质/评分，商家改不了）， 这里是**店主自己能改的门面内容**。混在一起的话，改公告要走审核就荒谬了。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `contactName` | `string,null` | 否 | 门店联系人；历史门店未设置时为空 |
| `contactPhone` | `string,null` | 否 | 门店联系电话；与登录账号手机号分开 |
| `announcement` | `string` | 是 | 店铺公告：「今日到货」「今天有土鸡蛋」，店主自发（C-ST-04） |
| `announcementUntil` | `number,null` | 否 | 公告失效时刻（epoch 毫秒）。**空 = 长期有效**。 过期由服务端读时判断，端上拿到的 `announcement` 已经是「此刻该显示的」—— 端上不要自己再判一次：两处判断迟早会不一致，而不一致的表现是 「商家看是空的、买家看到的是昨天的货」。 |
| `announcementRecent` | `string`\[\] | 否 | 最近用过的公告，最多 5 条，按最近使用排序。服务端维护，端上只读 |
| `noticePending` | `object`（见下） \| `null` | 否 | 正卡在人审里的那条公告（机审命中转的），没有就是 null。 **必须读它**：命中期间后端保留旧公告并返回旧资料 —— 端上不看这个字段的话， 会照旧提示「已发布」，而输入框还原成上一条，商家只会以为自己手滑， 反复再发一次，队列里堆出一串同样的单子。 |
| `openHours` | `string` | 是 | 营业时间文案，店主自填 |
| `address` | `string` | 是 | 店铺地址。**来自地图选点**（省市区 + 小区/路名），店主可改但一般不用改。 与  {@link  addressDetail }  分开：重新选点只覆盖这一条。 |
| `addressDetail` | `string` | 否 | 门牌号 / 楼栋（「3 栋 2 单元 501」），店主手填。 为什么单独一格：地图给的地址只到小区门口，而买家照着找门缺的正是这一截； 合成一格的话，商家补完再点一次选点就被整条覆盖 —— 补的那截无声消失， 地址看着还是对的，只是又回到了小区门口。 |
| `featured` | `string`\[\] | 是 | 主推商品，按顺序展示在门店主页首屏 |
| `serviceScope` | [`ServiceScope`](#servicescope) | 是 | 经营范围（B 端自选）。**决定这家店的货在 C 端能被谁看到** —— 选错不是展示问题：选大了会卖到送不到的地方（下单后提不了货 → 退款）， 选小了则整片小区的人都搜不到这家店。所以 B 端要给出后果说明，不能只给三个单选。 |
| `serviceCommunityNos` | `string`\[\] | 是 | scope=COMMUNITY 时覆盖的社区。空表示还没谈下任何小区，此时 C 端一律不可见 |
| `serviceCityCode` | `string` | 否 | scope=CITY 时覆盖的城市 |
| `fulfillmentReach` | [`FulfillmentReach`](#fulfillmentreach) | 否 | 履约能力（ADR-013 阶段二）。**只说「怎么送到你手上」**，送得到哪儿看  {@link  serviceAreas } 。 与上面两个 `@deprecated` 字段的关系：新旧两套并存期间，端上**只传一套** —— 传了 `serviceAreas` 就走新模型，后端不再看 `serviceScope`。 |
| `serviceAreas` | [`ServiceArea`](#servicearea)\[\] | 否 | 地理覆盖项，可跨粒度组合（三个小区 + 一个区）。 **空的含义由 `fulfillmentReach` 决定**，这是这个字段最容易踩的地方： PICKUP 空 = 谁也看不到（没配自提点就没法履约）； ONSITE / SHIPPING 空 = 不限。同一个空数组两种意思，所以别拿它判「有没有设置过」。 |
| `latE6` | `number,null` | 否 | 门店坐标（gcj02，E6）。地图选点回填；买家侧「门店自取」导航与候选取货点排距离靠它。 不传 = 这次不改；老版本端上不知道这个字段，后端不能把缺省当成清空。 |
| `lngE6` | `number,null` | 否 | 经度 ×1e6。坐标系跟门店（`coordSys`）：大陆高德 gcj02，台湾 / 阿联酋 Google wgs84（V630 / V636） |
| `bannerUrl` | `string` | 否 | 门店背景图（C 端门户顶部那一条）。**设了是这张照片，没设（空串）是主色浅底**。 保存时：不传 = 这次不改（老版本 B 端），空串 = 清掉 |
| `name` | `string,null` | 否 | 门店名（只读，与 `/biz/stores/mine` 门店行同义）。改名走 `POST /biz/store/rename`（门店号在请求体） |
| `slug` | `string,null` | 否 | 门店代码（立牌链接 /h5/s/{代码}）；没设过为 null。只读，设置走 `POST /biz/store/slug`（门店号在请求体） |
| `status` | [`StoreStatus`](#storestatus) \| `null` | 否 | 门店状态（只读）：`ACTIVE` 营业中 / `READONLY` 已停用（不接新单，已有单照常履约）。 商家自停与方案压店都是 `READONLY`，**靠同一次读出的 `planSuspended` 区分**。 |
| `isDefault` | `boolean,null` | 否 | 是不是主体的默认门店（只读） |
| `planSuspended` | `boolean,null` | 否 | 是不是被方案降级压成只读的（只读）。true 时下一步是续费，不是「恢复营业」 |
| `state` | [`StoreState`](#storestate) \| `null` | 否 | 门店状态三维（只读，09 §0.4）。老后端不发 —— 端上按 status/planSuspended 推 |
| `loginCode` | `string,null` | 否 | 门店代码（8 位，员工门店代码登录用；19 号方案 A11） |

### StoreQrcode

店铺码（C-ST-08 扫码进店的商家侧）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `merchantNo` | `string` | 否 | 商家单号 |
| `storeCode` | `string` | 否 | 印在贴纸上的短码。**去掉了 0/O/1/I/L**，让人手输时不会认错 |
| `storeNo` | `string,null` | 否 | 这个码属于**哪家门店**（V298 一店一码）。 ⚠️ **必须显示出来**：多门店店主看到的只是一串码，看不出它是哪家店的。 印 500 张贴纸之前，这是唯一能发现「贴错店」的机会 —— 贴错之后没有任何症状：码扫得通、页面打得开，只是客流算到了另一家头上。 空 = 主体连门店行都没有的历史数据，不是「属于所有店」。 |
| `url` | `string,null` | 否 | 落地页链接。**未配对外域名时为 null** —— 端上据此不显示链接那一行。 ⚠️ 此前后端在两处各写死一个 `https://shop.example.com/s/<code>` 占位域名， 商家复制出去的链接与印出去的贴纸**全都指向一个不存在的地方**， 而这两个功能点在清单上标着「已实现」。不发假链接比发一个点不开的强。 |
| `imageBase64` | `string,null` | 否 | 店铺**小程序码**的 PNG base64（不含 `data:` 前缀）。通道未开启时为 null。 用小程序码而不是 H5 链接：ADR-004 的主获客路径是「码印在包装袋上，老客扫码直达」， 而小程序码**不依赖备案域名**（备案要 7–20 个工作日），扫了直接进门店页。 |
| `printableHint` | `string` | 否 | 打印建议，服务端给的一句话 |

### StoreRefReq

设为默认店（`mSetDefaultStore`）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 要设为默认的门店号 |

### StoreRole

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 哪家店 |
| `storeName` | `string` | 是 | 门店名快照，列表直接显示，省一次查询 |
| `role` | [`StaffRole`](#staffrole) | 是 | 角色码：预置（MANAGER 店长 / CLERK 店员 / PICKER / COURIER / CS）或本商户的自定义角色码 |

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

### SubmitFeedbackReq

提交问题回报。**正文严、附带资料宽**：分类、描述（去首尾空白 1–1000 字）、版本号不合规 → 10400； 其余字段超长截断、不认得的平台归 OTHER，一律不拒单。端上输入框「至少 4 字、最多 500 字」是更严的端上约束。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `category` | [`FeedbackCategory`](#feedbackcategory) | 是 | 分类：BUG / PAYMENT / IDEA / OTHER |
| `description` | `string` | 是 | 描述，去首尾空白后 1–1000 字 |
| `errorCode` | `string` | 否 | 从哪个错误进来（≤64，超长截断） |
| `page` | `string` | 否 | 从哪一页进来（≤128，超长截断） |
| `storeNo` | `string` | 否 | 当前门店号；不属于本账号会被丢弃（照常落库） |
| `appVersion` | `string` | 是 | App 版本（必填，≤32） |
| `platform` | `string` | 否 | android / ios；其它值归 OTHER |
| `diagnostics` | [`FeedbackDiagnostic`](#feedbackdiagnostic)\[\] | 否 | 诊断，最多留最后 300 条 |

### SubmitPaymentReq

提交收款进件。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payChannel` | `string` | 是 | 给哪个通道进件，如 WECHAT |
| `settleAccountType` | [`SettleAccountType`](#settleaccounttype) | 否 | 结算账户形态。不传时后端按法律形态取默认（小微打个人、其余对公） |
| `settleAccount` | `string` | 是 | 结算账号明文。见上方说明：**不落库、不进日志、不回显** |
| `licenses` | `string`\[\] | 否 | 资质图地址。小微免传，个体户与企业必传 |
| `contactName` | `string` | 否 | 进件联系人。通道核对资料时联系他，不一定等于登录人 |
| `contactPhone` | `string` | 否 | 进件联系电话 |
| `storeNo` | `string` | 否 | 为**哪家门店**进件；不传 = 主体级默认号（单店永远走这条）。 传它就是在走「分开结算」：微信侧一个商户号只能绑一个结算账户， 两家店各收各的钱，就得进件两次拿两个号。 |
| `entityNo` | `string` | 否 | 给哪张证照进件，可空 = 当前证照。多证照的老板在证照详情页进来时会带上它 |

### Supplier

一家供应商（`SupplierVO`）。进货单指向的那个**稳定对象** —— 在它之前只有一个会漂的名字字符串。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `supplierNo` | `string` | 是 | 档案编号 `SUP…`。**进货单存的是它，不是名字** —— 名字会改，指向不会 |
| `name` | `string` | 是 | 全名。同一商家内唯一（后端 `uk_sup_name`），重名建档会被 10409 拒 |
| `shortName` | `string,null` | 否 | 短名，单据列表上显示它 —— 长名换行会把一行撑成两行 |
| `contactName` | `string,null` | 否 | 联系人。**只作记录**，不发通知：这一版没有给供应商推消息的通道 |
| `contactPhone` | `string,null` | 否 | 联系电话。同上，给人打的，不参与任何自动流程 |
| `remark` | `string,null` | 否 | 备注。**引用平台档案时这一列仍归商家写** —— 那是他自己的话 |
| `status` | `string` | 是 | ACTIVE 在用 · ARCHIVED 已停用。**停用不删除** —— 历史单据要指得回去 |
| `fromPlatform` | `boolean` | 是 | 引用平台档案。**据此把名称与联系方式置灰** —— 不看这一位的话，商家会改了才发现改不动。 |

### SuspendedStore

被方案降级压成只读的一家店。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | 门店号 |
| `name` | `string` | 是 | 门店名 |
| `openOrders` | `number` | 是 | 还没走完的子订单数（不在已完成 / 已取消 / 已退款）。压店只停新单，这些照常履约 |

### SvAccount

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `accountRef` | `string` | 是 | Opaque stored-value account reference used for authorized queries. |
| `maskedName` | `string` | 是 | Customer name masked for the current operator's access level. |
| `maskedPhone` | `string` | 是 | Customer phone number masked for the current operator's access level. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `balanceMinor` | `number` | 是 | Account balance including held funds, in minor currency units. |
| `heldMinor` | `number` | 是 | Stored-value amount reserved by unfinished operations, in minor currency units. |
| `availableMinor` | `number` | 是 | Stored-value amount currently spendable, excluding held funds, in minor units. |
| `lastOccurredAt` | `string,null` | 是 | Time of the most recent account record; null when there are no records. |
| `lastRechargeAt` | `string,null` | 否 | Time of the most recent completed recharge; null when none exists. |

### SvAccountPage

类型：`SvPage_SvAccount`

### SvActivity

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `currentVersionNo` | `string,null` | 是 | Current published activity version; null before first publication. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |

### SvActivityAttribution

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activityNo` | `string` | 是 | Optional stored-value activity identifier restricting the report to that activity. |
| `releaseNo` | `string` | 是 | Immutable published activity release to which these ledger amounts are attributed. |
| `sourceKind` | `string` | 是 | Stored-value activity source classification used to interpret activityNo and releaseNo. |
| `name` | `string` | 是 | Display name of the stored-value resource represented by this row. |
| `creditedPaidMinor` | `number` | 是 | Recharge principal credited during the period, in minor currency units. |
| `creditedBonusMinor` | `number` | 是 | Recharge bonus credited during the period, in minor currency units. |
| `consumedPrincipalMinor` | `number` | 是 | Recharge principal consumed from this activity’s credits, in minor currency units. |
| `consumedBonusMinor` | `number` | 是 | Recharge bonus consumed from this activity’s credits, in minor currency units. |
| `remainingMinor` | `number` | 是 | Unused stored-value balance attributed to this activity, in minor currency units. |
| `rechargeCount` | `number` | 是 | Number of recharge operations included in this report row. |
| `usageCount` | `number` | 是 | Number of stored-value consumption operations included in this report row. |
| `customerCount` | `number` | 是 | Number of customers represented in this report row. |
| `asOf` | `string` | 是 | ISO instant at which this report snapshot was computed. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |

### SvActivityCheck

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policy` | [`SvEffectivePolicy`](#sveffectivepolicy) | 是 | Resolved effective governance policy used by the activity validation. |
| `allowed` | `boolean` | 是 | Whether the server permits this operation after checking all constraints. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `blockers` | `string`\[\] | 是 | Server-provided reasons preventing the requested operation. |

### SvActivityDefinition

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `scene` | `string` | 是 | Business scene in which the route or activity is applicable. |
| `templateCode` | `string` | 是 | Activity preset code identifying the supported definition template. |
| `templateVersion` | `number` | 是 | Version of the selected activity preset. |
| `storeParticipationScope` | `object`（见下） | 是 | Stores allowed to offer this recharge activity. |
| `audienceRef` | `string,null` | 是 | Audience selection reference; null when no restricted audience is configured. |
| `schedule` | `object`（见下） | 是 | Activity calendar including zone, date window and recurring local-time intervals. |
| `rule` | `object`（见下） | 是 | Immutable calculation rule or versioned activity rule definition. |
| `quotaLimit` | `number,null` | 是 | Maximum successful activity participations; null for no configured cap. |
| `budgetLimitMinor` | `number,null` | 是 | Total activity budget limit in minor currency units; null for no configured cap. |
| `perUserLimit` | `number` | 是 | Maximum number of successful participations per customer. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |

`storeParticipationScope` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mode` | `ALL` \| `STORES` | 是 | Calculation or scope mode determining how the associated value and references are interpreted. |
| `refs` | `string`\[\] | 是 | Business identifiers selected by the associated scope mode. |

`schedule` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | Record, target or calculation classification used to interpret this object. |
| `startAt` | `string` | 是 | Start of the configured activity window as a server timestamp. |
| `endAt` | `string` | 是 | End of the configured activity window as a server timestamp. |
| `zone` | `string` | 是 | IANA time zone used to interpret the activity schedule. |
| `weekdays` | `number`\[\] | 是 | Allowed weekdays for recurring participation in the activity's business zone. |
| `from` | `string,null` | 是 | Start of the recurring local-time interval; null when the interval is not restricted. |
| `to` | `string,null` | 是 | End of the recurring local-time interval; null when the interval is not restricted. |

`rule` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `schemaVersion` | `number` | 是 | Version of the immutable rule or order snapshot format. |
| `trigger` | `object`（见下） | 是 | Eligibility condition applied before the activity's recharge benefit tiers. |
| `benefits` | `any`\[\] | 是 | Additional benefit definitions; currently empty for tiered recharge activities. |
| `tiers` | `object`（见下）\[\] | 是 | Recharge principal/bonus tiers offered by this activity. |

`rule.trigger` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | `string` | 是 | Record, target or calculation classification used to interpret this object. |
| `amountMinor` | `null` | 是 | Trigger amount in the currency's smallest unit; null when not applicable. |
| `quantity` | `null` | 是 | Product quantity used by the snapshot or trigger; null when not applicable. |

`rule.tiers[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tierNo` | `string` | 是 | Stable identifier of this recharge tier within the activity definition. |
| `payAmountMinor` | `number` | 是 | Required paid principal for this recharge tier, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |
| `redemptionScope` | `object`（见下） | 是 | Stores in which the gifted recharge component may later be redeemed. |

`rule.tiers[].redemptionScope` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `mode` | `ALL` \| `STORES` | 是 | Calculation or scope mode determining how the associated value and references are interpreted. |
| `refs` | `string`\[\] | 是 | Business identifiers selected by the associated scope mode. |

### SvAdjustmentRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `clearingNo` | `string` | 是 | Source stored-value clearing entry represented by or adjusted through this line. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `payableDeltaMinor` | `number` | 是 | Nonzero signed change to the clearing entry’s payable amount, in minor currency units. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

### SvApproval

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `approvalNo` | `string` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `storeNo` | `string,null` | 是 | Store identifier scoping the requested operation or returned business record. |
| `scopeType` | `STORE` \| `BRAND` | 否 | Whether the selected stored-value resource belongs to one store or a brand. |
| `scopeNo` | `string` | 否 | Business identifier of the store or brand selected by scopeType. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `submittedBy` | `string` | 是 | Authenticated operator who submitted the approval request. |
| `decidedBy` | `string,null` | 是 | Server-recorded decision operator; null while awaiting a decision. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `reason` | `string,null` | 是 | Business reason recorded for the operation, rejection or manual recovery. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |

### SvBillActions

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `payerActions` | `string`\[\] | 是 | Settlement permission codes currently available to this actor on the payer side. |
| `payeeActions` | `string`\[\] | 是 | Settlement permission codes currently available to this actor on the payee side. |

### SvBrandActivation

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activationNo` | `string` | 是 | Identifier of the original brand financial activation operation. |
| `state` | `string` | 是 | Current server-owned state of the brand financial activation. |

### SvBrandActivationRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which this action is authorized. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### SvBrandCapability

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Stored-value capability protocol version supported by the deployment. |
| `ready` | `boolean` | 是 | Whether all prerequisites for brand stored-value execution are satisfied. |
| `blockers` | `string`\[\] | 是 | Machine-readable reasons that prevent brand execution readiness. |

### SvCancelReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `reason` | `string` | 是 | Business reason recorded for the operation, rejection or manual recovery. |

### SvCandidate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `memberNo` | `string` | 是 | Member identifier; null when the candidate only has an existing account. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `memberStatus` | `string` | 是 | Current member lifecycle state used when checking recharge eligibility. |
| `canRecharge` | `boolean` | 是 | Whether the account and selected issuer currently permit recharging. |
| `unavailableReason` | `string,null` | 是 | Server-provided explanation of why this account or issuer cannot be used. |
| `account` | `object`（见下） \| `null` | 是 | Selected stored-value account summary; null when no account exists. |

### SvConsumptionCreate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `customerRef` | `string` | 是 | Server-issued selected-customer reference authorizing this operation. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `accountRef` | `string` | 是 | Opaque account selection reference bound to the selected customer and issuer. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `skuNo` | `string` | 是 | Sellable service SKU identifier selected for consumption. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |

### SvConsumptionPreview

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `service` | [`SvServiceView`](#svserviceview) | 是 | Original stored-value service view; null when the operation has not produced a service. |
| `quote` | `object`（见下） | 是 | Immutable quote for the selected wallet and service items. |

`quote` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `amountMinor` | `number` | 是 | Total service or payment amount in minor currency units. |
| `applicableMinor` | `number` | 是 | Stored-value amount applicable to this quoted service, in minor currency units. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining monetary minor-unit interpretation. |
| `redeemable` | `boolean` | 是 | Whether the selected wallet is eligible to pay for this service. |
| `reason` | `string` | 是 | Machine-readable eligibility or rejection reason for the quote. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the selected stored-value resource belongs to one store or a brand. |
| `issuerName` | `string,null` | 是 | Issuer display name; null when no issuer is selected. |
| `expiresAt` | `string` | 是 | Server expiry timestamp after which the reference or confirmation must be refreshed. |

### SvConsumptionResolution

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the original idempotent consumption preview has been found. |
| `service` | [`SvServiceView`](#svserviceview) \| `null` | 是 | Original stored-value service view; null when the operation has not produced a service. |

### SvConsumptionStoreQuery

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |

### SvConsumptionSubmit

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `orderNo` | `string` | 是 | Original service order identifier; retries keep this same order. |
| `orderRevision` | `number` | 是 | Previously confirmed service order revision; stale submissions are rejected. |
| `customerRef` | `string` | 是 | Server-issued selected-customer reference authorizing this operation. |
| `authorizationRef` | `null` | 是 | Reserved customer authorization reference; merchant submission currently requires null. |

### SvContext

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |
| `timeZone` | `string` | 是 | IANA time zone used for business-date filtering and activity scheduling. |

### SvDecisionRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `side` | `PAYER` \| `PAYEE` | 是 | Bill party performing reconciliation or raising a dispute: PAYER or PAYEE. |
| `reason` | `string` | 否 | Business reason for the decision; required for a dispute and optional for reconciliation, at most 255 characters. |

### SvEffectivePolicy

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scope` | `object`（见下） | 是 | Tenant, management space, store, brand and currency used to resolve this effective policy. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `sources` | [`SvPolicyVersion`](#svpolicyversion)\[\] | 是 | Policy versions contributing to the resolved effective policy. |
| `hash` | `string` | 是 | Hash of the resolved effective policy and its authority sources. |
| `configured` | `boolean` | 是 | Whether an explicit effective policy has been configured. |

`scope` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tenantNo` | `string` | 是 | Tenant namespace attached by the server to this policy snapshot. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `brandNo` | `string,null` | 是 | Brand identifier; null when the scope has no brand binding. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `storeRevision` | `number` | 是 | Store revision included in the effective-policy snapshot. |

### SvFinanceActivityPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvActivityAttribution`](#svactivityattribution)\[\] | 是 | Authorized activity attribution records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinanceBillPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementBill`](#svsettlementbill)\[\] | 是 | Authorized settlement bill records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinanceCapability

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Server capability protocol version for the stored-value finance integration. |
| `reportsReady` | `boolean` | 是 | Whether the server can provide stored-value financial reports. |
| `settlementReady` | `boolean` | 是 | Whether settlement generation and settlement commands are available. |
| `crossEntityReady` | `boolean` | 是 | Whether settlement between different operating entities is available. |
| `receiptAttachmentsSupported` | `boolean` | 是 | Whether this deployment accepts receipt evidence attachments. |
| `blockers` | `string`\[\] | 是 | Server capability blocker codes explaining unavailable financial features. |

### SvFinanceEventPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementEvent`](#svsettlementevent)\[\] | 是 | Authorized settlement audit event records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinanceItemPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementItem`](#svsettlementitem)\[\] | 是 | Authorized settlement clearing item records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinanceManagementQuery

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |

### SvFinancePaymentPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSettlementPayment`](#svsettlementpayment)\[\] | 是 | Authorized registered settlement payment records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinancePermissionReq

Prepare the owner's settlement permissions for one entity (09-API设计 §0.6: entity in the body).

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `entityNo` | `string` | 是 | Operating entity whose settlement permissions are prepared. |

### SvFinanceResource

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the stored-value issuer belongs to a store or a brand. |
| `scopeNo` | `string` | 是 | Store or brand identifier selected by scopeType. |
| `name` | `string` | 是 | Display name of the stored-value resource represented by this row. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `businessTimeZone` | `string` | 是 | IANA business time zone used to interpret report date boundaries. |
| `canGenerate` | `boolean` | 是 | Current server-verified generate permission for this issuer; absent values fail closed. |

### SvFinanceStorePage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvStoreAttribution`](#svstoreattribution)\[\] | 是 | Authorized store attribution records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinanceSummaryPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvSummary`](#svsummary)\[\] | 是 | Authorized financial summary records returned on this page. |
| `nextCursor` | `string,null` | 是 | Opaque continuation cursor; null when this query has no further records. |
| `hasMore` | `boolean` | 是 | Whether the server has another page available through nextCursor. |

### SvFinancialBrandChange

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `changeNo` | `string` | 是 | Financial brand-binding change identifier used to query or resume the change. |
| `state` | `string` | 是 | Server-owned lifecycle state of the financial brand-binding change. |
| `staged` | `boolean` | 是 | Whether the financial brand-binding change is staged pending completion. |

### SvFinancialBrandOriginal

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `original` | [`SvFinancialBrandChange`](#svfinancialbrandchange) \| `null` | 是 | Original financial brand-binding command result; null when the command is not recorded. |

### SvFinancialBrandRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `toBrandNo` | `string,null` | 是 | Destination brand identifier; null requests removal of the store’s brand binding. |
| `expectedStoreRevision` | `number` | 是 | Previously read store revision used to reject a stale financial brand-binding change. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

### SvFinancialPermissionResult

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `prepared` | `boolean` | 是 | Whether the server successfully prepared the requested financial permission setup. |
| `entityNo` | `string` | 是 | Operating entity whose financial permissions were prepared. |
| `permissions` | `string`\[\] | 是 | Financial permission codes returned by the server for the prepared entity. |

### SvGenerated

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `bills` | [`SvSettlementBill`](#svsettlementbill)\[\] | 是 | Settlement bills created or returned idempotently for the generation request. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |

### SvGenerationRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `periodFrom` | `string` | 是 | Inclusive first settlement business date in YYYY-MM-DD format, interpreted in the issuer’s business time zone. |
| `periodTo` | `string` | 是 | Exclusive end settlement business date in YYYY-MM-DD format, interpreted in the issuer’s business time zone. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |

### SvGovernanceActivitiesPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvActivity`](#svactivity)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |

### SvGovernanceApprovalsPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvApproval`](#svapproval)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

### SvGovernanceCapability

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `protocol` | `number` | 是 | Capability protocol version supported by the current server. |
| `enabled` | `boolean` | 是 | Whether this feature or preset is enabled in the current deployment. |

### SvGovernanceCommand

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### SvGovernanceContext

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |
| `timeZone` | `string` | 是 | IANA time zone used for business-date filtering and activity scheduling. |
| `canManage` | `boolean` | 是 | Whether the current operator may change this governance resource. |
| `canPublish` | `boolean` | 是 | Whether the operator may publish activities under this effective policy. |

### SvGovernanceDecision

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `decision` | `object`（见下） | 是 | Approval or return decision submitted for the current revision. |

`decision` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `decision` | `APPROVE` \| `RETURN` | 是 | Approval or return decision submitted for the current revision. |
| `reason` | `string` | 是 | Machine-readable eligibility or rejection reason for the quote. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### SvGovernanceDetail

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `activity` | [`SvActivity`](#svactivity) | 是 | Stored-value activity and its current versioned definition. |
| `submission` | [`SvSubmission`](#svsubmission) \| `null` | 是 | Durable activity submission state; null before any submission. |

### SvGovernanceDraft

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `definition` | [`SvActivityDefinition`](#svactivitydefinition) | 是 | Versioned activity definition, including schedule, scope and recharge tiers. |
| `expectedRevision` | `number` | 否 | Previously observed resource revision; stale writes are rejected. |

### SvGovernanceManagement

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |

### SvGovernancePolicyCreate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |

### SvGovernancePolicyEdit

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `edit` | `object`（见下） | 是 | Proposed policy revision and its optimistic concurrency check. |

`edit` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### SvGovernancePrepared

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `prepared` | `boolean` | 是 | Whether the requested permission preparation has completed. |

### SvGovernancePreset

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `templateCode` | `string` | 是 | Activity preset code identifying the supported definition template. |
| `templateVersion` | `number` | 是 | Version of the selected activity preset. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `enabled` | `boolean` | 是 | Whether this feature or preset is enabled in the current deployment. |
| `available` | `boolean` | 是 | Whether this capability or preset is available in the current deployment. |
| `missingCapabilities` | `string`\[\] | 是 | Deployment capabilities missing for this preset to be usable. |

### SvGovernancePresetsPage

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvGovernancePreset`](#svgovernancepreset)\[\] | 是 | Business records returned by the current query. |
| `total` | `number` | 是 | Total number of records matching the current query. |
| `page` | `number` | 是 | One-based page index for the returned or requested result. |
| `size` | `number` | 是 | Maximum records per page requested or returned by the server. |

### SvGovernanceSchedule

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `startAt` | `string` | 是 | Start of the configured activity window as a server timestamp. |
| `endAt` | `string` | 是 | End of the configured activity window as a server timestamp. |
| `zone` | `string` | 是 | IANA time zone used to interpret the activity schedule. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `currencyScale` | `number` | 是 | Number of decimal places in the currency's major unit. |

### SvIssuerEntity

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `entityNo` | `string` | 是 | Operating entity identifier; authorization remains server-derived. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `accepted` | `boolean` | 是 | Whether the operating entity has accepted this issuer arrangement. |
| `canAccept` | `boolean` | 是 | Whether the current operator may accept this issuer arrangement. |

### SvIssuerLookup

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuer` | [`IssuerView`](#issuerview) \| `null` | 是 | Current issuer configuration; null when none has been configured. |

### SvIssuerManagementQuery

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |

### SvIssuerRechargeOptions

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerOptions` | [`StoreIssuerOptions`](#storeissueroptions) | 是 | Issuer choices and their current recharge/redemption availability. |
| `plans` | [`SvPlanPage`](#svplanpage) | 是 | Recharge plans available for the selected store and customer. |

### SvOperation

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `usageNo` | `string,null` | 是 | Ledger usage identifier; null until consumption has produced a usage. |

### SvPage_SvAccount

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvAccount`](#svaccount)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

### SvPage_SvPlan

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvPlan`](#svplan)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

### SvPage_SvRecord

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `records` | [`SvRecord`](#svrecord)\[\] | 是 | Business records returned by the current query. |
| `nextCursor` | `string,null` | 是 | Opaque cursor for the next page; null when the result is exhausted. |
| `hasMore` | `boolean` | 是 | Whether a further page is available using nextCursor. |

### SvPaymentRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `amountMinor` | `number` | 是 | Positive payment amount to register, in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `method` | `TRANSFER` \| `CASH` \| `OTHER` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `receiptReference` | `string` | 是 | Payer’s receipt or transfer reference; required and limited to 160 characters. |
| `evidenceRefs` | —\[\] | 是 | Receipt attachment references; this client currently sends an empty list. |

### SvPaymentResolution

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the server found the original payment command for the supplied idempotency key. |
| `payment` | [`SvSettlementPayment`](#svsettlementpayment) \| `null` | 是 | Original registered payment when found; null when the command has no recorded result. |

### SvPlan

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `planNo` | `string` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |
| `totalAmountMinor` | `number` | 是 | Total recharge credit, equal to principal plus bonus, in minor currency units. |
| `status` | `ACTIVE` \| `INACTIVE` | 是 | Current server-owned lifecycle state of this resource. |
| `createdAt` | `string` | 是 | Resource creation time returned by the server. |
| `updatedAt` | `string,null` | 是 | Time the resource was last updated; null when it has never changed. |

### SvPlanCreate

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number` | 是 | Gifted stored-value amount, in minor currency units. |

### SvPlanPage

类型：`SvPage_SvPlan`

### SvPlanStatusReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |

### SvPolicy

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `policyNo` | `string` | 是 | Stored-value governance policy identifier. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |
| `parentVersionRefs` | `string`\[\] | 是 | Immutable parent-policy versions inherited by this policy revision. |
| `contentHash` | `string` | 是 | Hash of the immutable policy contents used to detect stale submissions. |

### SvPolicyRules

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `allowIssue` | `boolean` | 是 | Whether the policy permits new stored-value issuance. |
| `requireApproval` | `boolean` | 是 | Whether new activities under this policy require approval before publication. |
| `maxBonusBps` | `number` | 是 | Maximum bonus-to-paid ratio in basis points; 10000 means 100 percent. |
| `maxPaidMinor` | `number` | 是 | Maximum permitted recharge principal, in minor currency units. |
| `maxBonusMinor` | `number` | 是 | Maximum gifted amount per activity tier, in minor currency units. |
| `maxActiveDays` | `number` | 是 | Maximum permitted activity duration in days. |
| `maxOutstandingMinor` | `number` | 是 | Maximum permitted outstanding stored-value liability, in minor currency units. |

### SvPolicyTarget

枚举取值：

- `SPACE`
- `BRAND_STORES`
- `STORE`

### SvPolicyTargetOption

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `type` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Record, target or calculation classification used to interpret this object. |
| `no` | `string` | 是 | Business identifier of the selected policy target. |
| `name` | `string` | 是 | Human-readable name displayed for this business resource. |
| `canManage` | `boolean` | 是 | Whether the current operator may change this governance resource. |

### SvPolicyVersion

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tenantNo` | `string` | 是 | Tenant namespace attached by the server to this policy snapshot. |
| `managementNo` | `string` | 是 | Management-space identifier under which the operation is authorized. |
| `policyNo` | `string` | 是 | Stored-value governance policy identifier. |
| `versionNo` | `string` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `targetType` | [`SvPolicyTarget`](#svpolicytarget) | 是 | Whether the governance policy applies to a space, brand stores or a single store. |
| `targetNo` | `string` | 是 | Business identifier selected by the policy's targetType. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `rules` | [`SvPolicyRules`](#svpolicyrules) | 是 | Effective stored-value issuance limits and approval requirements. |

### SvProgress

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `rechargeNo` | `string` | 是 | Recharge operation identifier used for status queries and recovery. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `revision` | `number` | 是 | Current revision used for optimistic concurrency or snapshot traceability. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this resource. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `creditedTotalMinor` | `number,null` | 是 | Total principal and bonus actually credited, in minor currency units. |
| `creditedAt` | `string,null` | 是 | Time the recharge was credited; null before posting. |
| `receivedAt` | `string,null` | 是 | Time offline collection was confirmed; null before confirmation. |

### SvReceipt

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `actualAmountMinor` | `number` | 是 | Amount actually collected, in the currency's smallest unit. |
| `collectionMethod` | `CASH` \| `TRANSFER` | 是 | Offline collection method: cash or bank transfer. |
| `receiptNo` | `string` | 是 | Operator-provided collection evidence reference used to confirm the same receipt. |

### SvReceiptRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `receivedAt` | `string` | 是 | ISO instant at which the payee confirms receipt of the payment. |

### SvReceive

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `expectedRevision` | `number` | 是 | Previously observed resource revision; stale writes are rejected. |
| `receiptNo` | `string` | 是 | Operator-provided collection evidence reference used to confirm the same receipt. |
| `confirmationNote` | `string` | 是 | Operator's evidence note for the offline collection confirmation. |

### SvRechargeCreate

类型：`object`（见下） \| `object`（见下）

### SvRechargeResolve

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `found` | `boolean` | 是 | Whether the original idempotent recharge creation command has been resolved. |
| `recharge` | [`SvProgress`](#svprogress) \| `null` | 是 | Original recharge result; null while no durable creation result exists. |

### SvRecord

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string,null` | 否 | Original fully stored-value-funded service order on an eligible redemption detail. |
| `refundStatus` | `REFUND_PENDING` \| `REFUNDED` \| `null` | 否 | Durable return progress on the original redemption. |
| `documentNo` | `string,null` | 否 | Human-facing document number; null or absent for historical unmapped records. |
| `voucherDocumentNo` | `string,null` | 否 | Human-facing accounting voucher number; absent for historical unmapped vouchers. |
| `recordNo` | `string` | 是 | Internal stored-value record reference; use documentNo for human display. |
| `maskedName` | `string` | 是 | Customer name masked for the current operator's access level. |
| `maskedPhone` | `string` | 是 | Customer phone number masked for the current operator's access level. |
| `type` | `RECHARGE` \| `REDEMPTION` \| `REFUND` | 是 | Record, target or calculation classification used to interpret this object. |
| `title` | `string` | 是 | Human-readable title of the stored-value business record. |
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `storeName` | `string` | 是 | Store display name captured for the record or selection. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining the interpretation of monetary amounts. |
| `signedAmountMinor` | `number` | 是 | Signed change in stored-value balance, in minor currency units. |
| `balanceAfterMinor` | `number` | 是 | Account balance after this record, in minor currency units. |
| `occurredAt` | `string` | 是 | Time the server recorded the business operation. |
| `businessNo` | `string` | 是 | Business operation identifier associated with this stored-value record. |
| `planNo` | `string,null` | 是 | Recharge plan identifier; null for operations without a recharge plan. |
| `versionNo` | `string,null` | 是 | Immutable version identifier frozen for the referenced plan or policy. |
| `paidAmountMinor` | `number,null` | 是 | Recharge principal paid by the customer, in minor currency units. |
| `bonusAmountMinor` | `number,null` | 是 | Gifted stored-value amount, in minor currency units. |

### SvRecordPage

类型：`SvPage_SvRecord`

### SvResolutionRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `disputeNo` | `string` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `decision` | `ACCEPT` \| `REJECT` | 是 | Dispute resolution decision: ACCEPT or REJECT. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

### SvSelectCustomerReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier scoping the requested operation or returned business record. |
| `source` | [`SvSelectionSource`](#svselectionsource) | 是 | Member or existing-account selection source to resolve into a temporary customer reference. |

### SvSelectedCustomer

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `customerRef` | `string` | 是 | Server-issued selected-customer reference; expires and must be reselected when stale. |
| `expiresAt` | `string` | 是 | Expiry time of the server-issued selection or preview. |
| `pendingScope` | `string` | 否 | Membership scope that still requires confirmation before recharge. |
| `sourceStoreNo` | `string,null` | 否 | Store identifier from which the customer relationship originated. |
| `sourceStoreName` | `string,null` | 否 | Display name of the store from which the customer relationship originated. |
| `memberNo` | `string,null` | 否 | Member identifier; null when the candidate only has an existing account. |
| `displayName` | `string` | 是 | Display name of the selected customer or grant recipient. |
| `phoneMasked` | `string` | 是 | Masked customer phone number for display and identity confirmation. |
| `account` | `object`（见下） \| `null` | 是 | Selected stored-value account summary; null when no account exists. |

### SvSelectionSource

类型：`object`（见下） \| `object`（见下）

### SvServiceOrderRefund

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `refundNo` | `string` | 是 | Identifier of the full refund against the original service order. |
| `status` | `REFUND_PENDING` \| `REFUNDED` | 是 | Durable processing or completion status. |
| `amountMinor` | `number` | 是 | Full amount restored to the original stored-value account, in minor currency units. |

### SvServiceView

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `serviceOrderNo` | `string` | 是 | Identifier of the original stored-value consumption service order. |
| `operationNo` | `string` | 是 | Stable operation identifier used to recover the original execution. |
| `status` | `string` | 是 | Current server-owned lifecycle state of this operation or service. |
| `storeNo` | `string` | 是 | Store identifier for the service or ledger record; null when no single store applies. |
| `storeName` | `string` | 是 | Store display name attached to the service or record. |
| `serviceStaffName` | `string,null` | 是 | Service staff display name; null when no staff member is assigned. |
| `items` | `object`（见下）\[\] | 是 | Service order lines and their positive purchased quantities. |
| `serviceAt` | `string,null` | 是 | Service completion timestamp; null before completion. |
| `confirmation` | `object`（见下） \| `null` | 是 | Immutable customer confirmation terms; null when confirmation is not available. |
| `payment` | `object`（见下） \| `null` | 是 | Stored-value payment snapshot; null before payment terms are available. |

`items[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemNo` | `string` | 是 | Identifier of this service order line. |
| `title` | `string` | 是 | Human-readable service item title. |
| `quantity` | `number` | 是 | Positive quantity of the selected service item. |

### SvSettlementBill

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `payerEntityNo` | `string` | 是 | Operating entity responsible for paying this settlement bill. |
| `payeeEntityNo` | `string` | 是 | Operating entity entitled to receive this settlement bill’s payment. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `periodFrom` | `string` | 是 | Inclusive start of the settlement period as an ISO instant. |
| `periodTo` | `string` | 是 | Exclusive end of the settlement period as an ISO instant. |
| `billKind` | `string` | 是 | Settlement classification, including CROSS_ENTITY payments and INTERNAL_RECON reconciliation. |
| `status` | `string` | 是 | Settlement bill lifecycle state, such as DRAFT, DISPUTED, RECONCILED or a payment/receipt state. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `registeredPaymentMinor` | `number` | 是 | Total amount of registered bill payments, in minor currency units. |
| `confirmedReceiptMinor` | `number` | 是 | Total amount whose receipt the payee has confirmed, in minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `sourceCount` | `number` | 是 | Number of source clearing entries included in this bill. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `payerReconciledBy` | `string,null` | 是 | Actor who reconciled the payer side; null before payer reconciliation. |
| `payeeReconciledBy` | `string,null` | 是 | Actor who reconciled the payee side; null before payee reconciliation. |
| `disputeNo` | `string,null` | 是 | Settlement dispute identifier; null when the bill has no dispute. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |
| `createdAt` | `string` | 是 | ISO instant when the settlement bill was created. |
| `updatedAt` | `string` | 是 | ISO instant when the settlement bill was last updated. |

### SvSettlementEvent

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `eventNo` | `string` | 是 | Immutable settlement audit event identifier. |
| `type` | `string` | 是 | Settlement audit event type used to interpret the recorded action. |
| `billRevision` | `number` | 是 | Settlement bill revision to which this audit event applies. |
| `actorNo` | `string` | 是 | Actor identifier recorded for the settlement event. |
| `reason` | `string,null` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |
| `occurredAt` | `string` | 是 | ISO instant when this settlement audit event occurred. |

### SvSettlementItem

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `itemNo` | `string` | 是 | Settlement line identifier within the bill detail. |
| `clearingNo` | `string` | 是 | Source stored-value clearing entry represented by or adjusted through this line. |
| `amountMinor` | `number` | 是 | Monetary amount in the settlement bill’s minor currency units. |
| `principalMinor` | `number` | 是 | Principal component attributed to this settlement bill or clearing item, in minor currency units. |
| `bonusMinor` | `number` | 是 | Bonus component attributed to this settlement bill or clearing item, in minor currency units. |
| `rechargeStoreNo` | `string` | 是 | Store where the stored-value credit was recharged. |
| `redemptionStoreNo` | `string` | 是 | Store where the credited stored value was redeemed. |
| `occurredAt` | `string` | 是 | ISO instant when the source business operation occurred. |
| `postedAt` | `string` | 是 | ISO instant when the source clearing entry was posted to the ledger. |
| `carriedForward` | `boolean` | 是 | Whether the source entry was carried into this bill from an earlier settlement period. |
| `entryType` | `string` | 是 | Source clearing classification, such as USE or a reversal. |
| `originalClearingNo` | `string,null` | 是 | Original clearing entry referenced by a reversal; null for an original entry. |

### SvSettlementPayment

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `paymentNo` | `string` | 是 | Registered settlement payment identifier used for receipt confirmation and voiding. |
| `billNo` | `string` | 是 | Settlement bill identifier used for authorized detail queries and commands. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `method` | `string` | 是 | Declared settlement payment method: bank transfer, cash or other. |
| `amountMinor` | `number` | 是 | Registered settlement payment amount in the bill currency’s minor units. |
| `paidAt` | `string` | 是 | ISO instant when the payer made the registered payment. |
| `status` | `string` | 是 | Registered payment lifecycle state, distinguishing registered, received and voided payments. |
| `registeredBy` | `string` | 是 | Actor who registered this settlement payment. |
| `receivedBy` | `string,null` | 是 | Actor who confirmed receipt; null until the payee confirms. |
| `receivedAt` | `string,null` | 是 | ISO instant of receipt confirmation; null until receipt is confirmed. |
| `revision` | `number` | 是 | Current server revision used for optimistic concurrency on the returned resource. |

### SvStoreAttribution

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `storeNo` | `string` | 是 | Store identifier used to attribute this report row. |
| `storeName` | `string` | 是 | Display name of the store represented by this attribution row. |
| `creditedPaidMinor` | `number` | 是 | Recharge principal credited during the period, in minor currency units. |
| `creditedBonusMinor` | `number` | 是 | Recharge bonus credited during the period, in minor currency units. |
| `consumedMinor` | `number` | 是 | Stored-value amount consumed during the period, in minor currency units. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |
| `rechargeCount` | `number` | 是 | Number of recharge operations included in this report row. |
| `usageCount` | `number` | 是 | Number of stored-value consumption operations included in this report row. |
| `customerCount` | `number` | 是 | Number of customers represented in this report row. |
| `asOf` | `string` | 是 | ISO instant at which this report snapshot was computed. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |

### SvSubmission

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `linkNo` | `string` | 是 | Durable link between a draft, its approval and eventual publication. |
| `activityNo` | `string` | 是 | Stored-value activity identifier. |
| `draftRevisionNo` | `string` | 是 | Immutable draft revision identifier linked to the submission. |
| `draftHash` | `string` | 是 | Hash of the exact activity draft submitted for validation or approval. |
| `state` | `string` | 是 | Current processing projection for the submitted business operation. |
| `releaseNo` | `string,null` | 是 | Durable publication-release identifier; null before preparation. |
| `releaseHash` | `string,null` | 是 | Hash of the published release; null before release preparation completes. |
| `policyHash` | `string` | 是 | Hash of the effective policy frozen when the draft was submitted. |
| `approvalRequired` | `boolean` | 是 | Whether publication must obtain a separate approval first. |
| `approvalNo` | `string,null` | 是 | Approval request identifier; null when approval is not required or not yet created. |
| `activityVersionNo` | `string,null` | 是 | Published activity-version identifier; null until publication completes. |

### SvSummary

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `issuerNo` | `string` | 是 | Stored-value issuer identifier whose ledger or settlement data is requested. |
| `scopeType` | `string` | 是 | Reported stored-value resource scope, such as STORE or BRAND. |
| `name` | `string` | 是 | Display name of the stored-value resource represented by this row. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code; monetary fields use this currency’s minor units. |
| `period` | `object`（见下） | 是 | Report interval with an inclusive from instant and an exclusive to instant. |
| `asOf` | `string` | 是 | ISO instant at which this report snapshot was computed. |
| `sourceWatermark` | `number` | 是 | Source-ledger high-water mark included in the report or generated bills. |
| `openingMinor` | `number` | 是 | Stored-value balance at the start of the report period, in minor currency units. |
| `creditedPaidMinor` | `number` | 是 | Recharge principal credited during the period, in minor currency units. |
| `creditedBonusMinor` | `number` | 是 | Recharge bonus credited during the period, in minor currency units. |
| `consumedMinor` | `number` | 是 | Stored-value amount consumed during the period, in minor currency units. |
| `reversedMinor` | `number` | 是 | Previously consumed amount restored by reversals during the period, in minor currency units. |
| `closingMinor` | `number` | 是 | Stored-value balance at period end: opening plus credits and reversals minus consumption, in minor units. |
| `heldMinor` | `number` | 是 | Stored-value amount reserved by unfinished operations, in minor currency units. |
| `rechargeCount` | `number` | 是 | Number of recharge operations included in this report row. |
| `usageCount` | `number` | 是 | Number of stored-value consumption operations included in this report row. |
| `customerCount` | `number` | 是 | Number of customers represented in this report row. |
| `payableMinor` | `number` | 是 | Net settlement amount payable for the reported scope or bill, in minor currency units. |

`period` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `from` | `string` | 是 | — |
| `to` | `string` | 是 | — |

### SvVoidRequest

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `managementNo` | `string` | 是 | Management space authorizing this financial query or command; the server verifies access. |
| `expectedRevision` | `number` | 是 | Previously read revision of the target bill or payment; stale commands are rejected. |
| `reason` | `string` | 是 | Business reason recorded for this settlement operation; limited to 255 characters when supplied. |

### SvWallet

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `scopeType` | `STORE` \| `BRAND` | 是 | Whether the selected stored-value resource belongs to one store or a brand. |
| `issuerRef` | `string` | 是 | Opaque server-issued issuer selection reference; never a caller-supplied issuer identifier. |
| `name` | `string` | 是 | Display name of the selected stored-value issuer or wallet. |
| `currency` | [`CurrencyCode`](#currencycode) | 是 | ISO currency code determining monetary minor-unit interpretation. |
| `accountRef` | `string,null` | 是 | Opaque account selection reference bound to the selected customer and issuer. |
| `account` | `object`（见下） \| `null` | 是 | Balance snapshot for this wallet; null when the customer has no account. |
| `canRecharge` | `boolean` | 是 | Whether this selected wallet currently permits new recharge operations. |
| `canRedeem` | `boolean` | 是 | Whether this selected wallet currently permits redemption. |
| `unavailableReason` | `string,null` | 是 | Machine-readable reason this wallet is unavailable; null when available. |

### ToggleCampaignReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `running` | `boolean` | 是 | 目标状态：true 启动、false 暂停。暂停不影响已领取的券 |

### ToggleGoodsReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `onSale` | `boolean` | 是 | 目标状态：true 上架、false 下架。下架后详情页仍可访问但不可下单 |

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

### TrafficSource

流量来源。与 `ord_sub_order.traffic_source` 的库列注释逐字一致（下单时固化）。 ops-web 的同名类型 2026-09-10 起也是这两个值 —— 它此前多的 INVITE/CHANNEL 后端从不下发，已删（见 ops-web/lib/types/order.ts 的注释）。

枚举取值：

- `MERCHANT_OWNED`
- `PLATFORM`

### TransferStatus

调拨单状态。**与后端 `InvEnums.TransferStatus` 逐字一致。** DRAFT 草稿（还没有行）· SHIPPED 已发出（在途）· RECEIVED 已收到 · VOIDED 已作废。 此前这里是 `status: string`，取值只写在一句注释里 —— 于是 `inv_transfer_order.status` 一直挂在 `known-unregistered-value-domains.txt` 上， 而端上有 7 处 `status === "…"` 的裸字面量比较，拼错一个字母不报错、 那个分支从此不进（在途角标、数量、操作条都挂在 SHIPPED 上）。 VOIDED 是这次补上的：注释里原本只写了三个，而页面已经在比较它了。

枚举取值：

- `DRAFT`
- `SHIPPED`
- `RECEIVED`
- `VOIDED`

### UploadImageReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `tempPath` | `string` | 是 | 端上的临时文件路径。真实实现走 multipart，这里是 mock 与 H5 的折中 |

### VerifyBatchReq

批量核销（后端已实现 `/biz/pickup/verify/batch`）。高峰期一个个扫码是真实痛点

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verifyCodes` | `string`\[\] | 是 | 一批取货码。**逐条尝试、不整批回滚** —— 失败的逐条回报（见 `VerifyBatchResult`）， 否则一张废码会让另外几单白扫。 |

### VerifyBatchResult

批量核销结果。 **不是整批回滚**：逐条尝试，失败的逐条回报 —— 店主需要知道**哪一单**没成， 而不是「3 成功 2 失败」然后自己一个个找。整批回滚更糟：一张废码会让另外四单白扫。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `successCount` | `number` | 是 | 成功核销的单数 |
| `failed` | `object`（见下）\[\] | 是 | 失败明细。code 是那张码，reason 是为什么不行 |

`failed[]` 的字段：

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `code` | `string` | 是 | — |
| `reason` | `string` | 是 | — |

### VerifyReq

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `verifyCode` | `string` | 是 | 取货码。字段名必须是 `verifyCode` —— 后端 `BizPickupController.VerifyReq` 收的是它。 这里曾经写作 `code`：**路径对得上、body 对不上**，守卫只比路径看不出来， 联调时才会以 400 的形式暴露。 |
| `onBehalf` | `boolean` | 否 | 代客核销（老人没带手机，店主代为确认）。留痕在服务端 |

### VirtualSpec

虚拟商品属性（VIRTUAL）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `deliverDesc` | `string` | 是 | 发放说明，如「支付后 1 分钟内短信发码」 |

### ZipImported

服务端解压结果（小程序端专用——那一端没有 plus.zip）。 <p>`texts` 是包里的 txt：端上没有本地文件可读，内容只能随清单一起带回来。

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `files` | [`ZipImportedFile`](#zipimportedfile)\[\] | 是 | 包里的图片：已过校验并落进媒体库，每条带 url，端上不用再传 |
| `texts` | [`Record_string_string`](#record_string_string) | 是 | 包里的 txt：相对路径 → 内容。端上没有本地文件可读，只能随清单带回来 |

### ZipImportedFile

服务端解压回来的一张图：已经过校验、落进媒体库，端上不用再逐张传

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `path` | `string` | 是 | 包里的相对路径（目录名、文件名就是模型分类的主要线索） |
| `width` | `number` | 否 | 图片宽，px；txt 或读不到时不传 |
| `height` | `number` | 否 | 图片高，px；长图（高明显大于宽）倾向详情 |
| `url` | `string` | 是 | 媒体库里的稳定相对路径。有它就直接用，不要再 mUploadImage |

### ZipPick

一个文件的去向。`order` 在同一去向内从 1 起；TEXT / IGNORE 为 0

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `path` | `string` | 是 | 包里的相对路径（原样） |
| `target` | [`ZipTarget`](#ziptarget) | 是 | 去向：MAIN 主图 / DETAIL 详情 / TEXT 文案 / IGNORE 不导入 |
| `order` | `number` | 是 | 同一去向内的顺序，从 1 起；TEXT / IGNORE 为 0 |

### ZipPlan

压缩包分类结果

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `source` | [`ZipPlanSource`](#zipplansource) | 是 | 这份分法来自哪里 |
| `items` | [`ZipPick`](#zippick)\[\] | 是 | 每个文件一条，去向与顺序 |

### ZipPlanFile

压缩包里的一个文件

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `path` | `string` | 是 | 包里的相对路径（目录名、文件名就是模型分类的主要线索） |
| `width` | `number` | 否 | 图片宽，px；txt 或读不到时不传 |
| `height` | `number` | 否 | 图片高，px；长图（高明显大于宽）倾向详情 |

### ZipPlanReq

压缩包分类请求（TDD-商品压缩包导入 AC11/AC12）

| 字段 | 类型 | 必填 | 说明 |
|---|---|:---:|---|
| `title` | `string` | 否 | 商品名，帮模型认出与这件货无关的图；可空 |
| `categoryNo` | `string` | 否 | 当前类目；可空 |
| `files` | [`ZipPlanFile`](#zipplanfile)\[\] | 是 | 文件清单，系统文件已滤掉；超过 200 个服务端拒绝 |
| `txtPreview` | `string` | 否 | 根目录 txt 的前 500 字，帮模型判断它是不是商品文案；可空 |
| `ruleHint` | [`ZipPick`](#zippick)\[\] | 是 | 目录规则的分法，每个文件一条：模型那一条不合格时用它 |

### ZipPlanSource

压缩包分类的来源：全部来自模型 / 全部按目录规则 / 两者都有

枚举取值：

- `LLM`
- `RULE`
- `MIXED`

### ZipTarget

压缩包文件的标准去向：主图 / 详情 / 商品文案 / 不导入

枚举取值：

- `MAIN`
- `DETAIL`
- `TEXT`
- `IGNORE`
