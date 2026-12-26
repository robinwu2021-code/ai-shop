# TDD · 餐饮异常处理与补做收尾

> 任务：餐饮任务清单 A5.1（T37 餐饮侧）、A5.2（T22）。档位 1：新增接口、事件和一张行业库表（V42），不动交易库、不加权限码。
> 日期 2026-12-23，代码基线 `88584e7503`。

## 0 断点核实

| 断点 | 结论 | 代码 |
|---|---|---|
| 受理超过 1 小时没有出品单的批次没人知道 | 成立 | `dispatchMissingTickets` 只看受理后 5 分钟到 1 小时 |
| 一批补建失败，同一轮后面的都不做 | 成立（新发现） | 同上，整段共用一个 `try` |
| 缺货停做后退不出对应的钱，只写日志 | 成立 | `BusinessReturnServiceImpl.shortage` |
| 零售明确拒绝的单反复重试 | 成立，限零售连意向都没建的情况：查询回 `NOT_FOUND`，每 2 分钟失败一次，没有尽头。建过意向的约 2 分钟后由零售释放，本来就会作废 | `DiningOrderServiceImpl` 两处下单、`recoverOriginal` |
| 设备登记重试拿到空凭证 | 成立 | `DiningIdentityServiceImpl.registerDevice` |
| 平台不能重试、结束异常单 | 成立，只有查询接口 | `OpsFoodSupportController` |
| 零售恢复任务不处理店员单 | 成立，见 §4，本次不改 | `IndustryTransactionRecoveryServiceImpl.identity` |

## 1 需求

- 店员能查到三种异常：没进厨房、缺货没退钱、在订单中心直接退了款。处理后从待处理里消失；不会重复送厨，也不会重复退款。
- 零售明确拒绝的单直接标失败，只失败一次；限量和购物车放回。
- 设备登记用同一个请求键重试，能拿到可用凭证。
- 平台能查卡住的单，能人工重试，能结束可以安全结束的单。

验收：

- AC1 受理超过 1 小时没有出品单的批次记一条异常、发一次事件；一批失败不挡后面的。
- AC2 补送厨房只建一张出品单，之后异常消失；重复点不再送。
- AC3 转退菜：剩余数量建一张待批准的退菜；之后迟到的受理事件不再送厨。已有出品单时拒绝。
- AC4 没进厨房的不能直接结束：要么补送、要么退菜、要么店员确认已用别的方式送厨。确认之后，迟到的受理事件不再送厨。
- AC5 缺货退不出钱时记一条异常；重试成功或已有退菜补上后消失；结束后同一事件重投不再生成退菜。
- AC6 被拒的单标 `FAILED`，限量放回、车解锁；同键重试回同一张失败单，不再送零售。
- AC7 结果不明（超时、依赖不可用）的不标失败；恢复任务查到零售确实没有才标。还在途的不动。
- AC8 设备登记重试拿到新凭证；已经用凭证建过会话的不重发；已注销或换代的回 `CONFLICT`。
- AC11 转成的退菜批准前可以撤回、驳回，异常重新打开并再提醒；系统不自己送厨；可以改补送，也可以再转，只退一次、不会又退又做；批准过的不能反悔。
- AC10 订单中心直接退款记一条异常；餐饮退菜自己发起的退款不记；同一笔只记一次。
- AC12 订单中心把整单退完：没开始做的停做并放回库存，做过的不动，不再退钱。菜都了了，这张单的异常自动了结；还有在做的，异常留着给店员定，等它上完或停掉再自动了结。消息重复、乱序、中途断掉都只停一次、放一次。
- AC13 只退了一部分钱：说不清是哪几份，不自动停，留给店员。
- AC9 平台只能操作数据范围内的门店；结帐、退款结果不明的单不能人工结束。

## 2 设计

### 2.1 异常记在哪

行业库新表 `fnb_order_exception`，私有迁移 V42，建表语句就是那个文件。同一主体、门店、种类、来源只有一行，处理后留作历史。
不放 `fnb_operation_receipt`：那是防重表，按保留期清理会把没处理的一起删掉，也没有状态列可查。

| 种类 | 来源编号 | 处理 |
|---|---|---|
| `KITCHEN_OVERDUE` 没进厨房 | 批次号 | `SEND_KITCHEN`、`COOKED`、`RETURN` |
| `SHORTAGE_UNREFUNDED` 缺货没退钱 | 厨房停做事件号 | `RETRY`、`CLOSE` |
| `REFUNDED_ELSEWHERE` 在别处退了款 | 退款单号 | `CLOSE` |

状态有三个：`CHECKING` 还分不清是不是直接退款，由系统再认，店员看不到（见 §2.3b）；`OPEN` 待处理；`HANDLED` 已处理。
系统发现已经解决时记 `AUTO`。有批次的，记录和处理都先锁批次，和厨房受理排同一条队。
后付整单被退款的没有批次号，也就没有批次锁：记录靠唯一键、处理靠版本号，各只成功一次。
`detail_json` 不放顾客姓名、电话。

### 2.2 没进厨房

恢复任务每轮查一次：受理在 7 天前到 1 小时前之间、不是定时出品、没有出品单、没记过异常的批次，记异常并发事件。
7 天前的不追，避免上线时把历史单全翻出来。定时出品的单由取餐时段那边负责，不在这里。

- `SEND_KITCHEN`：调厨房的受理，按批次防重。
- `COOKED`：店员确认已用别的方式送厨，例如口头通知。
- `RETURN`：在批次锁里确认没有出品单，把每行剩余数量建成一张退菜，厨房状态直接是「已处理」，等人批准才退钱。
  只有先付、后付的单有这一项，外卖平台的没有。批准前可以反悔，见 §2.2b。
  同一批还有没处理的退菜，或退过加料、套餐里的一项时，回 `CONFLICT`，先把那张处理完。

开始转退菜时，先在异常上记下「不再自动送厨」（`detail_json.held`），再建退菜。中途断了，迟到的受理事件也不会把菜做出来。
`SEND_KITCHEN`、`COOKED` 都在批次锁里确认没有还算数的转来的退菜，有就回 `CONFLICT`，不会又退又做。

`RETURN`、`COOKED` 之后，以及记着「不再自动送厨」时，厨房的受理不再建出品单。读列表时，已有出品单或批次不再是已受理的，自动记为 `AUTO`。

### 2.2b 转退菜之后反悔

2026-12-23 用户确认：批准前可以撤回或驳回。沿用退菜单现有的撤回、驳回接口与权限，没有新接口、新字段，不改表。

- **哪些可以**：`RETURN` 转来的退菜，还没批准过的。请求键以 `BRU_` 开头，列表里 `origin=UNCOOKED`。其他退菜的规则不变。
- **不可以**：批准过的一律回 `CONFLICT`。退款没受理而回到待批准的也不行：那时库存可能已经放回。
- **退菜单**：作废，厨房状态改回 `PENDING`、各行改回 `KEEP`，之后算停做数量、放回库存都不再带上它。
- **异常单**：回到 `OPEN`，处理方式、退菜单号、处理人、时间、原因清空，再提醒一次。
- **留痕**：撤回、驳回照旧记在退菜操作记录里；异常的 `detail_json.undone` 另记谁转的、谁反悔的、时间与原因，每次一条。
- **不自动送厨**：反悔后仍记着「不再自动送厨」，只有店员选 `SEND_KITCHEN` 才解除。
- **再转**：请求键接着上一张算，是新的一张；上一张还算数时回同一张。
- **同时批准与撤回**：都先锁批次、再核对状态与版本，只成一个。

**中断后补做。** 退菜单在交易库、异常在行业库，分两步做：先作废退菜，再重新打开异常。
作废之前先碰一下异常的 `updated_at`；恢复任务每轮看最近 7 天动过、转成退菜的异常，退菜已经作废的就补着打开。

**再提醒。** 待播提醒按异常编号去重，所以事件加 `round`（重新打开过几次，首次为 0），大于 0 时编号后面加轮次。

### 2.3 缺货没退钱

原来只写日志的地方改成记异常。

- `RETRY`：按原事件再算一次。仍退不出就回原来的错误码，异常留着。
- `CLOSE`：必填原因。用于已在别处退款。结束后同一事件重投什么都不做。

店员自己建的退菜已经补上停做数量时，读列表自动记为 `AUTO`。

### 2.3b 在别处退了款

收零售的 `STORE_ORDER_REFUNDED`，只认 `caller=FOOD`，必达、失败重投。批次已作废的跳过：没成的单把钱退回去是正常收场。

**怎么认。** 事件带着 `refundOrderNo`（零售哪一次退款）时按单号认：是退菜发起过的就是自己的，不是就是直接退的；
退菜有一笔发出去了还没拿到单号时说不准，存成 `CHECKING`。

没带的（直接在刷卡机上退的、升级前排队的）按金额认：`refundNo` 是渠道的单号，和餐饮记的对不上。每个事件正好是一笔退款。
先向零售问这张单上餐饮退菜发起的每一笔现在怎样，再按下表：

| 这笔金额 | 结论 |
|---|---|
| 和退菜的哪一笔都不同 | 是直接退的，马上记，写退款单号 |
| 和通道还在处理的一笔相同 | 分不清，存成 `CHECKING` |
| 和已退成的一笔相同，累计已退减去退菜退成的、记过的，没有剩余 | 是退菜自己的，不记 |
| 同上，剩余正好是这个金额（或几笔同金额的） | 有一笔是直接退的，说不清哪一笔：记金额，不写退款单号 |
| 同上，剩余是别的数 | 另有事件没到，存成 `CHECKING`；满 2 小时按剩余金额记，不写单号 |
| 退菜的退款发出去了还没拿到结果，或零售问不到 | 存成 `CHECKING` |

没退成的不算退菜的；要去终端刷卡退、还没去的也不算，不会是它。

**`CHECKING` 怎么收口。** 店员看不到，也不提醒。恢复任务每轮（2 分钟）再认，不限时间，一次最多 50 条，最久没看的在前。
每次都直接问零售，不必等餐饮自己刷新。问零售会问到支付渠道，所以越久隔得越开，按 `created_at`、`updated_at` 判断：

| 存了多久 | 多久认一次 |
|---|---|
| 不到 2 小时 | 每轮 |
| 2 到 24 小时 | 至少隔 30 分钟 |
| 满 24 小时 | 至少隔 4 小时 |

退菜退款有了最终结果，最多再等一个间隔就有结论。满 24 小时还没结论的列进平台端 `/ops/x/food/support/list`，仍不给店员看、不提醒。
有结论后变成 `OPEN` 并提醒；不是直接退款的逻辑删除。不能只靠发件箱重投：它约 72 分钟后停。

**只记一条。** 同一退款单号一行，靠唯一键。不写单号的那条记下「累计退到多少为止都有着落」，之后补投的旧事件不再记。
认的时候没有锁，落库前再看一次这张单记过的，变了就重来。

**其他。**

- 先付的带批次；后付的是整张结账单，只带预点单号。
- 问零售会调支付渠道，所以先挂起发件箱的事务。
- 只退了一部分钱的不自动停厨房：订单页只能填金额，说不清是哪几份。`CLOSE` 必填原因，要停做先到厨房停。

### 2.3c 整单退完自动停菜

2026-12-23 用户确认：订单页退餐饮单不拦，退完由餐饮停掉没做的菜、放回库存。

**什么时候停。** 确定有直接退款、并且零售现在说这张单是 `REFUNDED`。以零售现在的状态为准，不看事件里的 `full`、`lines`：
事件与退款入账不是同一个事务，可能先到、也可能多一条；一次退款拆成几笔时，也不必等带 `lines` 的那条。

| 情形 | 做法 |
|---|---|
| 整单在订单页退完 | 停 |
| 先在订单页退了一部分，剩下的由退菜退完 | 停：剩下的菜都没人付钱了 |
| 全部由退菜退完，只剩零元的菜 | 不停：没有直接退款，店员自己定 |
| 只退了一部分钱 | 不停，留给店员 |

**停哪些。** 这张单收的那几批里（后付的只看这张结账单收的菜，拆到别桌的不算），每道菜没开始做的整份：
各出品任务里没开始的取最少，再减掉已经退过的。做过、做了一半的不动。称重的只要动过就不停。赠菜不在单上，不动。

**怎么停。** 每批建一张退菜单，请求键以 `BRF_` 开头，列表里 `origin=REFUNDED`，操作人 `SYSTEM`，退款零元；随即批准，
走付款后退菜的同一套停做、放库存（见《TDD-餐饮付款后退菜退款》），不再向零售退钱，所以日结仍只按异常记的金额算一次。
不发「申请退菜」的提醒。没进过厨房的批次也一样：退菜单记着停做的数量，迟到的受理事件会扣掉。

**重做。** 请求键按订单、批次一张接一张算。上一张没停完的先接着停；停完的再算还剩多少，没有就结束。厨房动作按退菜单防重，放库存按累计数。

**异常。** 2026-12-24 用户确认：还有菜在做时，异常先不了结，停不停由店员定。

| 没开始做的停完之后 | 异常 |
|---|---|
| 没有别的菜，或其余都已上完、已停掉 | 直接记成已处理，不提醒 |
| 还有在做的、做好没上的 | `OPEN`，提醒一次；同一张单先前开着的收成最新这一条 |

「还在做」看这张单收的那几道菜的出品任务，重做的也算：不是 `SERVED`、`VOIDED` 就算。做好了没上也算，菜还在店里，得有人决定给不给。
店员有三种收法：

- 照样上菜，或外带照样交给客人；
- 报损（厨房任务的 `:loss`，要 `biz:stock`，餐饮角色里只有店长有）；
- 不等，直接 `CLOSE` 并写原因。没有 `biz:stock` 的服务员、收银员只能用这个，厨房照做。

前两种做完，恢复任务下一轮（2 分钟内）自动记 `AUTO`。只看最近 7 天的，更早的要人 `CLOSE`。
待处理的异常会挡日结，所以当天关账前要收掉。

缺货退不成钱的 `SHORTAGE_UNREFUNDED`，整单退完时一并了结：钱已经退了。

没有菜在做时，这一笔直接记成 `HANDLED`、`AUTO`，不提醒；同一张单先前开着的一并了结。
有停不了的（零售问不到、厨房正忙、店员的退菜没定案、单独退过加料凑不成整份、店员撤回了自动停做的那张）照旧 `OPEN` 并提醒，
恢复任务每轮对最近 7 天、最多 200 条再试，停完自动了结。

**不做的。**

- 限量不还。已付款的限量记成已消耗，退款不还是现有规则（《TDD-限量与临时停售》K5，暂定），餐饮退菜也不还；
  零售的端口也只能放回没消耗的占用。
- 算好数量到停下之间刚好开工的那一份，会按付款后退菜的规则记报损。
- 事件丢了（入账后、写发件箱前进程崩溃）没有补做。顾客走售后退的（`AFTER_SALE_REFUNDED`）没有接。

### 2.4 被拒的单

送零售之前把批次从 `PREPARED` 改成 `PLACING`，并把 `next_recovery_at` 设为 5 分钟后，表示请求在途；
同键的第二次请求把它改成 `UNKNOWN`。这样能分清是不是唯一的一次请求。

- 零售回业务错误，且用原键查询也是 `NOT_FOUND`，且仍是唯一的一次请求：标 `FAILED`，放限量，解锁车，原错误照样抛出。
- 依赖不可用、超时、其他异常：仍记 `UNKNOWN`。
- 恢复任务遇到 `NOT_FOUND`：再查一次零售；没有在途请求、批次已建满 3 分钟、租约没变，才标 `FAILED`。

代价：请求超时的单，自动补查从约 2 分钟推迟到 5–7 分钟。顾客查单或同键重试仍会立刻补上。

### 2.5 设备凭证

重放时库里只有摘要，还不出原文。改为：设备仍有效、代数与第一次登记相同、这一代还没建过会话，就换一个新凭证返回，
代数和版本不变。建过会话说明凭证已送达，仍回空凭证；要换就用新请求键重新登记。

### 2.6 接口

全部 `POST` 加固定路径，编号放请求体，门店取自登录上下文（平台接口除外）。

**商家端（给 Pocket）**

`/biz/x/food/order-exception/list`，权限 `biz:order:view`

| 请求字段 | 说明 |
|---|---|
| `status` | `OPEN`（默认）或 `HANDLED` |
| `batchNo` | 可空 |
| `page`、`size` | 默认 1、20，最多 100 |

返回分页，每条：

| 字段 | 说明 |
|---|---|
| `exceptionNo`、`version` | 处理时原样带回 |
| `kind` | `KITCHEN_OVERDUE`、`SHORTAGE_UNREFUNDED`、`REFUNDED_ELSEWHERE` |
| `status` | `OPEN`、`HANDLED` |
| `batchNo`、`checkNo`、`tableNo` | 没有的为空；后付整单被退款时 `batchNo` 为空。后付的 `tableNo` 取预点单还坐着的最早那张桌，都离桌了取最后离开的那张 |
| `occurredAt` | 没进厨房的是受理时间，其余是记录时间 |
| `items[]` | `foodLineNo`、`skuNo`、`title`、`qty` |
| `refusal` | 缺货退不了钱的错误码名，其余为空 |
| `refundNo`、`refundMinor`、`currency` | 在别处退的那笔款，其余为空；单号是渠道退款单号，不是零售的退款单号；说不清是哪一笔时单号为空，只有金额 |
| `fullyRefunded` | 只有待处理的 `REFUNDED_ELSEWHERE` 有：钱是不是整单退完了。零售一时查不到、其他种类都为空 |
| `unfinished[]` | 整单退完、还没上完也没停掉的：`batchNo`、`taskNo`、`version`、`foodLineNo`、`title`、`qty`（还剩几份）、`startedQty`（其中已开始做的）。没有就是空数组 |
| `actions[]` | 现在能做的处理；处理过的为空 |
| `resolution`、`handledBy`、`handledAt`、`reason`、`returnNo` | 处理结果 |

`/biz/x/food/order-exception/resolve`，权限 `biz:aftersale`（2026-12-26 起；原来 `biz:verify` 也行，见[开业后五项规则](TDD-餐饮开业后五项规则.md) §3）

请求：`exceptionNo`、`version`、`action`、`reason`（`CLOSE` 必填，其余可空，最多 255 字）。返回同一条。
同一处理重复提交回原结果；别人已用别的方式处理，回 `CONFLICT`。不需要 `Idempotency-Key`。

**平台端**

| 路径 | 权限 | 请求 |
|---|---|---|
| `/ops/x/food/support/list` | `merchant:merchant:read` | `entityNo`、`storeNo` |
| `/ops/x/food/support/retry` | `order:order:modify` | 加 `kind`、`sourceNo` |
| `/ops/x/food/support/close` | `order:order:modify` | 再加 `reason`（必填） |

`kind`：`ORDER_BATCH`、`CHECKOUT`、`RETURN`、`ORDER_EXCEPTION`。返回 `kind`、`sourceNo`、`status`、`createdAt`、`actions[]`。
核对满 24 小时的直接退款也在里面：`kind=ORDER_EXCEPTION`、`status=CHECKING`、`actions` 为空，另带 `storeOrderNo`、`refundMinor`、`currency`（其他行这三项为空）。只能看：钱是谁退的还没分清，不能由人结束。
`pending` 列建了超过 10 分钟还没定的，每种最多 100 条；`CHECKOUT` 里会有正常等顾客付款的，看 `status` 分辨。

- 重试：调各模块原来的恢复，用原请求键，不会另建单、另收款。`ORDER_EXCEPTION` 重试等于补送厨房或再退一次，在别处退款的没有重试。
- 结束：`ORDER_BATCH` 只在零售确认没有这张单时标失败；`CHECKOUT`、`RETURN` 涉及钱，回 `CONFLICT`；`ORDER_EXCEPTION` 等于 `CLOSE`，没进厨房的除外：菜做没做只有店员知道。
- 重试和结束都写平台审计。

两组接口只在嵌入部署有实现；独立部署回依赖不可用。

### 2.7 事件

`FOOD_ORDER_EXCEPTION`：`entityNo`、`storeNo`、`exceptionNo`、`kind`、`batchNo`、`checkNo`、`tableNo`、`action`（`OPENED`、`HANDLED`）、`round`（重新打开过几次，首次为 0）。
与异常同一事务发。提醒与投递登记在「打印与推送」的分支（`82af792673`），两种部署都投给 `food-notice-v1`；没合它之前没有消费者，两边要一起上。

### 2.8 改动文件

| 位置 | 内容 |
|---|---|
| food-api | `OrderExceptionContracts`、`OrderExceptionService`、`FoodStuckOrderService`、`FoodStuckContracts`、`FoodOrderExceptionChanged`；`DiningOrderService`、`BusinessReturnService` 加默认方法；落库脚本 `deploy/ume/food-tables/07` |
| food-core | 新 `OrderExceptionRecords`、`OrderExceptionServiceImpl`、`FoodStuckOrderServiceImpl`；`FnbOrderException`、`DirectRefundEventConsumer`、V42；启动校验版本改 42；改恢复、下单、退菜、设备登记；`KitchenTaskServiceImpl` 加一处判断；`OrderBatchMapper` 加一条查询；装配 |
| food-web | `BizOrderExceptionController`、`OpsFoodStuckOrderController`；装配 |

## 3 要上线才会生效的开关

发现异常靠恢复任务，要开 `shop.job.enabled`。

## 4 要零售做的（只写形状，不改代码）

**订单中心直接退餐饮单**：已由零售在退款事件里加 `refundOrderNo`、`lines` 解决（《零售-退款完成事件-字段说明》），原来提的「退之前先问」端口不做了。

**零售恢复任务处理店员单**：`IndustryTransactionRecoveryServiceImpl`

1. `identity()` 现在要求 `buyerNo == actorNo`，店员单和散客单必然失败。改为按绑定行原样组装，带上 `partyNo`，不再要求两者相同。
2. 操作人不是顾客本人的，用 `queryForStore` 代替 `query`。
3. `checkout.queryPayment` 目前按顾客身份核对，要有按门店身份查的入口。

餐饮自己的恢复任务已用 `queryForStore` 补查店员单的下单结果，所以缺口主要在付款那一段。

## 5 测试

| AC | 测试 |
|---|---|
| AC1 | `PaidReturnRefundTest.overdueBatchIsRecordedOnceAndSentToTheKitchenOnce`、`DiningTransactionRecoveryServiceTest.oneFailedDispatchDoesNotBlockTheOthers` |
| AC2 | 同上第一个；`PaidReturnRefundTest.overdueBatchThatReachesTheKitchenByItselfNeedsNobody` |
| AC3 | `PaidReturnRefundTest.batchThatNeverReachedTheKitchenIsReturnedWhole`、`interruptedReturnIsPickedUpNotRepeated`、`undecidedReturnBlocksTurningTheRestIntoAReturn` |
| AC4 | `PaidReturnRefundTest.batchCookedAnotherWayIsNeverSentAgainByALateEvent` |
| AC5 | `PaidReturnRefundTest.shortageThatCannotBeRefundedWaitsForAPerson`、`closedShortageIsNotRefundedByAReplay`、`shortageAlreadyCoveredByAReturnNeedsNobody` |
| AC6 | `DiningOrderServiceTest.retailRefusalFailsTheOrderOnce` |
| AC7 | `DiningOrderServiceTest.unavailableOrHalfDoneRetailNeverFailsTheOrder`、`lostReplyIsFailedOnlyAfterRetailProvesItAbsent`、`DiningTransactionRecoveryServiceTest.orderRetailNeverHadIsFinishedNotRetried` |
| AC8 | `DiningIdentityServiceTest.retriedRegistrationReturnsAUsableCredential` |
| AC9 | `OpsFoodSupportScopeTest.stuckOrdersStayInsideTheOperatorScopeAndLeaveAnAuditTrail`、`DiningTransactionRecoveryServiceTest.platformRetriesStuckOrdersButNeverEndsUndecidedMoney` |
| AC11 | `PaidReturnRefundTest.withdrawnReturnReopensTheExceptionAndOnlyAPersonSendsItToTheKitchen`、`rejectedReturnCanBeTurnedAgainAndIsRefundedOnce`、`halfTurnedReturnBlocksTheKitchenUntilItIsRejected`、`interruptedReopeningIsFinishedByTheRecovery`、`approvedOnceCannotBeUndoneEvenWhenTheRefundIsRefused`、`approvalAndWithdrawalTogetherOnlyOneWins`、`FoodNoticeServiceTest.orderExceptionsRemindByDefaultAndAreClearedOnceHandled` |
| AC10 | `PaidReturnRefundTest.partOfTheMoneyRefundedInTheOrderCentreWaitsForAPerson`、`refundStartedByAReturnIsNotAnException`、`directRefundIsNotHiddenByAReturnStillBeingRefunded`、`sameAmountWaitsForTheTerminalAndIsRecordedWhenItFails`、`sameAmountIsRecordedWithoutANumberWhenTheTerminalSucceeds`、`directRefundKeepsItsOwnNumberWhateverArrivesFirst`、`moneyWithoutItsEventIsStillRecordedOnce`、`longCheckingAsksLessOftenAndShowsUpForThePlatform`、`onlyTheRefundedPartOfAFailedReturnIsItsOwn`、`DirectRefundEventConsumerTest` |
| AC12 | `PaidReturnRefundTest.wholeOrderRefundedInTheOrderCentreStopsOnlyWhatWasNotStarted`、`refundedOrderIsStoppedLaterWhenRetailCouldNotConfirmIt`、`interruptedStopIsFinishedWithoutStoppingTwice`、`dishWithAnUndecidedReturnWaitsForIt`、`ownReturnIsRecognisedByItsNumberAndFinishesAnEarlierDirectRefund`、`refundedBatchThatNeverReachedTheKitchenIsNotCookedLater`、`refundedCheckoutStopsTheDishesItCollected`、`disposingWhatIsStillCookingEndsTheException`（先付堂食、已付清的桌、外带）、`servedDishesNeedNobodyAndTheStaffMayEndItAnyTime`、`openShortageEndsWithTheWholeRefundAndTheListSurvivesRetailBeingDown`；整链 `FoodPrepayFlowNativeIT.wholeOrderRefundedInTheOrderCenterStopsTheKitchen`、`…EndsOnceTheDishIsServed`、`wholeTakeawayRefundedInTheOrderCenterEndsOnceTheDishIsDisposedOf`，`FoodPostpayFlowNativeIT.paidTableRefundedInTheOrderCenterWaitsForTheDishStillCooking` |
| AC13 | `PaidReturnRefundTest.partOfTheMoneyRefundedInTheOrderCentreWaitsForAPerson` |

## 6 实现记录

2026-12-23 完成，未部署。下单被拒与设备凭证在 `f1bbf8cf30`，其余在紧接着的提交。

与最初设计不同：

- 异常从防重表改到单独一张表；没进厨房的去掉 `CLOSE`，换成 `COOKED`。来自「餐飲全功能」会话的意见。
- 加了 §2.3b，同一会话要求。
- 直接退款原来把还在处理的退菜退款也当成已退，它后来失败时会漏记。改成只扣退成的，分不清的存成 `CHECKING` 再认，V42 因此多了一个状态和一个索引。
- 转退菜原来没有反悔的路，用户确认要有，见 §2.2b。

测试：

| 范围 | 结果 |
|---|---|
| H2：餐饮核心、网页、独立服务的相关类 | 全部通过；`FoodWebIsolationTest` 3 个、`FoodDeploymentContractTest` 7 个除外，见下 |
| MySQL 9.7 本机：`PaidReturnRefundTest` | 28 个通过 |
| MySQL 9.7 本机：`FoodPrimaryDatabaseTest`（V42 迁移与启动校验） | 24 个里 23 个通过 |

直接退款改判断规则后又跑了一轮：

| 范围 | 结果 |
|---|---|
| H2：`PaidReturnRefundTest`、`DirectRefundEventConsumerTest` 2、恢复任务、退菜、装配、写边界、平台范围、独立服务发件箱 | 全部通过，恢复任务跳过 1 个 |
| MySQL 9.7 本机：`PaidReturnRefundTest` 里和直接退款有关的 | 9 个通过 |
| MySQL 9.7 本机：V42 迁移与启动校验（`explicitPublishMigratesOnlyFood`） | 通过 |
| 整个应用：`FoodPrepayFlowNativeIT.refundMadeInTheOrderCenterIsShownToTheStaff` | 通过 |
| `07` 脚本在临时库建表、约束、回滚 | 通过 |

反悔（§2.2b）做完后：

| 范围 | 结果 |
|---|---|
| H2：退菜退款、通知、退菜申请、恢复任务、装配、写边界、平台范围、Pocket 契约、独立服务发件箱 | 130 个，没有失败，跳过 1 个 |
| MySQL 9.7 本机：`PaidReturnRefundTest` 里没进厨房与反悔的，含批准与撤回并发 | 12 个通过 |
| 整个应用：`FoodPrepayFlowNativeIT.refundMadeInTheOrderCenterIsShownToTheStaff` | 通过；反悔本身没有整链用例 |

第一轮没通过的都不是这次改动引起的：

- `FoodWebIsolationTest`：多出 `/mp/x/food/service/call` 这条路由。
- `FoodDeploymentContractTest`：启动要求显式绑定 `member-marketing` 数据源。
- `FoodPrimaryDatabaseTest.nativeKitchenUsesOriginalFrozenRoutes…`：换库后批次在行业库，夹具没有建 `fnb_order_batch`。

整单退完自动停菜（§2.3c，2026-12-23）做完后，没有新表、端点、错误码：

| 范围 | 结果 |
|---|---|
| H2：`PaidReturnRefundTest` 65、`BusinessCloseEvidenceTest` 36、`BusinessReturnServiceTest` 25、`DiningTransactionRecoveryServiceTest` 17、`ReservationPreorderDispatchTest` 10、`OpsFoodSupportScopeTest` 5、`CheckAmendmentGuardTest` 4、`DirectRefundEventConsumerTest` 2 | 全部通过，恢复任务跳过 1 个 |
| 餐饮源码守卫 4 个类、`FoodWebIsolationTest` 9 | 全部通过 |
| 整个应用（本机 MySQL、真库存服务）：`FoodPrepayFlowNativeIT` 15（含新加的整单退完停菜、同一条消息送两次）、`FoodPrepayCompletionNativeIT` 9、`FoodPostpayFlowNativeIT` 17、`FoodTakeawayPostpayNativeIT` 5 | 全部通过；先付与后付要用各自的库，共用时先付的建车会被拒 |

还有菜在做时留给店员定（§2.3c「异常」，2026-12-24）做完后，没有新表、端点、错误码，异常列表多两个返回字段：

| 范围 | 结果 |
|---|---|
| H2：`PaidReturnRefundTest` 69、`DirectRefundEventConsumerTest` 2 | 全部通过 |
| 整个应用（本机 MySQL 单库）：`FoodPrepayFlowNativeIT` 17、`FoodPostpayFlowNativeIT` 只跑新加的 1 个 | 全部通过 |

整链里「自动了结」是直接调恢复任务做的那一步，没有等定时任务。三个库分开、真实终端退款没跑。

表结构第一版已由「餐饮流程节点清单」会话审查通过，补了一处约束；之后加的 `CHECKING` 与索引也已审过。

没有验证：真实终端刷卡退款；三个库分开时的流程；`CHECKING` 在整个应用里由定时任务收口（只在场景测试里直接调用过）。
