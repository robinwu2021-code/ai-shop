# TDD-餐饮结转查询与再查（2.43）

> 状态：已实现（§6 另有首店包一份） · 2026-12-25 · 只进 v2 · 不动表 · 接着 [TDD-餐饮日结收尾](TDD-餐饮日结收尾.md)

## §0 要做到什么

| # | 要求 | 落点 |
|---|---|---|
| 1 | 日结里 `CARRIED` 那条看得到原单号、原日期、负责人、原因 | §1.1 |
| 2 | 「今天」页查还没办完的：负责人看自己的，能关帐的看全部 | §1.2、§3 |
| 3 | 每条有「再查一次」：查清就消掉，没查清说明现在是什么状态 | §1.3 |
| 4 | 结转很多天也不越查越慢 | §4 |

## §1 接口

都是 POST、固定路径，门店从请求头取。

### 1.1 日结 `issues`（`close/preview`、`close/get`、`report/get`，形状只加不改）

`reason=CARRIED` 那条多带，查不到的不返回：

| 字段 | 内容 | 从哪来 |
|---|---|---|
| `originalRef` | 最早那件的编号：批次号、营运事项号、预订单号、交接号 | §4 |
| `originalDate` | 那件的营业日，`yyyy-MM-dd` | §4 |
| `originalReason` | `ORDER_PENDING`、`OPERATION_CASE`、`SERVICE_FORM`、`HANDOVER` | §4 |
| `ownerNo`、`proposedBy`、`carryReason` | 最近一次结转定的负责人、谁提出的、原因 | `fnb_close_exception` |
| `ownerName`、`proposedByName` | 姓名 | 读的时候查，查不到不返回，页面显示编号 |

`sourceRef` 仍是结转编号，`handleAt` 不变。
**姓名不写进日结快照**：写进去的话，有人改名就会变成「日结内容变了」，要重新预览。

### 1.2 `POST /biz/x/food/business-day/carry/list`

请求 `{}`。返回 `{ "all": true, "items": [...] }`，`all` 说明拿到的是全店还是只有自己的。每条：
`exceptionNo`、`currency`、`originalRef`、`originalDate`、`originalReason`、`ownerNo`、`ownerName`、`proposedBy`、`proposedByName`（「陳店長 交給你」用这个）、`carryReason`、`carriedTo`（留到哪个营业日）、`mine`（是不是交给现在看的这个人）、`outcome`、`state`（见 1.3）。

### 1.3 `POST /biz/x/food/business-day/carry/check`（再查一次）

请求 `{ "exceptionNo": "…" }`。路径末段用已登记的 `check`。重复点没有副作用，不要 `Idempotency-Key`。
返回 `{ "resolved": false, "checked": true, "outcome": "UNKNOWN", "state": "UNKNOWN", "item": {...} }`。

- `outcome`：结果是哪一种，**Pocket 只看它决定写什么**，不用自己认 `state`。
- `state`：批次或那件事的原状态，全部可能的值见下表。
- `resolved`：算不算办完，办完就从清单消掉。
- `checked`：这次有没有真的查到。零售不通、超过 8 秒、后台正在查同一张，都是 false，`outcome` 照现在的状态给。

**送单没落定的（`ORDER_PENDING`）**

| `outcome` | `state` | `resolved` | 意思 | 店员要做什么 |
|---|---|---|---|---|
| `SENT` | `ACCEPTED` | true | 已送到厨房 | 不用做 |
| `NOT_SENT` | `FAILED` | true | 确定没送到，没有这张单 | 见下 |
| `CANCELLED` | `CANCELLED` | true | 单已撤掉 | 不用做 |
| `WAIT_PAY` | `BOUND` | false | 先付单建成了，等客人付款，还没送厨房 | 收款，或等超时自动关单 |
| `PAID` | `BOUND` | true | 客人已付清，正在送厨房 | 不用做；几分钟内没送到，会另外列成点单异常 |
| `UNKNOWN` | `PREPARED`、`PLACING`、`UNKNOWN`、`CANCEL_PENDING`（撤单中）；零售不通时也可能是 `BOUND` | false | 还是查不到 | 过一会儿再按 |

比你要的三种多三种：`WAIT_PAY` 单成了但厨房没收到，算进哪一边都会让店员误会；`CANCELLED` 是有人撤的，不是没送成；`PAID` 是付清到送厨房之间的那一下，钱已经收了，不能再叫客人付。

**确定没送到之后**（建议）：算办完，消掉。系统已经放回限量、解开那辆购物车，菜还留在车里，**不会自动重送**。
这时通常已经隔天，客人走了，什么都不用做；客人还在、还要吃的，店员重新送一次。菜当时已经用别的方式做给客人了的，要补点一张单再收款，不然这笔没有记录。
页面建议写：「厨房沒有收到這張單，也沒有收錢。客人還要的話，請重新點一次」。

**其他三种，没有「送厨房」，「再查一次」只重读状态**

| 哪种 | `outcome`=`DONE`，`resolved`=true | `outcome`=`PENDING`，`resolved`=false | 还没办完时显示 |
|---|---|---|---|
| 营运事项 `OPERATION_CASE` | `RESOLVED` | `OPEN`、`RECOVERING` | 這件事還沒處理完 |
| 宴席、放题 `SERVICE_FORM` | `LEFT`、`CANCELLED`、`NO_SHOW` | `BOOKED`、`ACTIVE`、`CANCELLING` | 預訂還沒結束 |
| 交接 `HANDOVER` | `ACCEPTED`、`CANCELLED` | `PROPOSED` | 等對方接手 |

办完的一律显示「已處理完」。首店没开营运事项和宴席，只会遇到送单和交接。

**已经办完的再按**：回 `resolved=true` 和最终状态，不回 10404，不管是别人办的还是后台查清的。谁办完的没有记录，页面不要写人名。
那条之后又结转过一次的，拿旧编号来按也一样，按原单现在的状态回。

- **送单没落定的**：用原请求向零售补查一次，走恢复任务同一段代码（`FoodStuckOrderServiceImpl#recoverOrder`），不会另下一张单。
  先抢恢复任务的租约（2 分钟），两台手机或后台同时查，只有一个真的去查。
  只有 10 秒内刚开始的才算「正在查」：后台没查清也会把租约留满 2 分钟，照等的话店员几乎每次按都是没查到。
- **最多等 8 秒**：到时间还没结果就回 `checked=false` 和现在的状态，Pocket 可以再按；Pocket 自己的读取超时是 20 秒，要赶在它前面回。
  那次查询不中断，后台查到了照样落定；10 秒内再按不会重复去查。连接池等 30 秒的情形也被这 8 秒挡住。
- **营运事项、预订、交接**：只重新读那一件的状态，没有别的可查。
- **怎么消掉**：不改结转那行。日结和清单本来就按原来那件现在的状态判断，查清了自然不再列。
  已签的日结不变；还没签的那天要重新预览。

## §2 改哪里

| 文件 | 改动 |
|---|---|
| `BusinessCloseContracts`（food-api） | `Issue` 加 8 个可空字段；新增清单、再查的请求与返回 |
| 新 `service/support/CarriedItems`（food-core） | 找原单、判断办完没有、列未办完的；日结与清单共用 |
| 新 `service/support/CarryRecheck`（food-core） | 再查一次：抢租约、补查、最多等 8 秒 |
| 两个 `…OperationsMapper` | 营运事项、预订、交接按编号查状态 |
| `BusinessDayFacts#incoming`、`#carriedOrders` | 改用 `CarriedItems` |
| `BusinessCloseService` 与实现、内部接口、远程实现 | 加 `openCarries`、`checkCarry` |
| `BizBusinessCloseController` | 两个接口，补姓名 |

## §3 权限（服务端判断）

- 进门：`biz:order:view`，能当负责人的人都有。
- 有 `biz:finance` 或 `biz:store`：全店的。与预览、签核同一条线。
- 其余：只有 `ownerNo` 等于自己员工编号的。请求里没有「看全部」这种参数。
- 没有「看全部」权限的人，再查**负责人不是自己**的那条：回 10404，与编号不存在一样。自己的、或能关帐的，办完了照样回已完成。
- 负责人离职的，能关帐的人仍看得到。
- 能选谁当负责人（`carry-owner/list`，不改）：本店在职、有 `biz:order:view` 的人都列，老板在内。餐饮店长、收银、服务员三个角色都有，自建角色勾了也算；不看他打不打得开日结页。
  所以「我的」里的入口服务员、收银员也能用：1.2、1.3 只要 `biz:order:view`，不要求日结权限。

## §4 资料从哪来，为什么不会越查越慢

**哪些还没办完**：每天不是办完就是再结转一次，所以只看「要去的那天、那个币种还没签」的结转。
先查没关的营业日，再用现成索引 `ix_close_exception_next_day` 取这几天的 `CARRIED`。已关的日子不碰，历史再长也一样。

**很久没关帐的店**：没关的营业日会越来越多。营业日开过或预览过才有一行，一天最多多一行，不签就一直留着，不设上限，免得漏掉旧的。
但拖慢不了多少：每 500 天一批按索引取，三年没关也只多两次查询；读快照、查原单只对真的查到的结转做。
而且结转必须先签了原来那天才会有，一直不关帐的店不会一直多出新的结转。

**原单是哪件**：现在一天一层往回找，留了 30 天就要找 30 层，每层两次查询。
改成从上一份已签日结的快照里取：那份快照记着这件的原单与原日期，一次就到。旧快照没有这几个字段，才照旧往回找；再结转一次就补上了。

**办完没有**：批次、营运事项、预订、交接各按编号一次查完，不再逐件重读原来那一整天。

**升级**：新字段为空时不写进快照，已签的日结摘要不变。升级时已预览、还没签、又有结转来的那几份要重新预览，提案与同意照旧带过去。

## §5 验收

| # | 场景 | 测试 |
|---|---|---|
| 1 | 连着结转 3 天，仍指回最早那件；前面的结转行都没了也找得到（只看上一份快照） | `BusinessCloseEvidenceTest#aCarriedItemStillNamesTheFirstOne` |
| 2 | 旧快照没有新字段，仍找得到原单；旧日结摘要不变 | `#anOldSnapshotStillLeadsBackToTheFirstOne`、`#theDigestOfAnOrdinaryDayDoesNotChange` |
| 3 | 负责人只看自己的，店长、财务看全部；再查别人的回 10404 | `#onlyTheOwnerOrAManagerSeesIt`、`FoodRolePermissionTest#whoSeesWhatIsStillOpen` |
| 4 | 每种 `outcome`、办完了再按、拿旧编号按 | `#everyOutcomeOfAnOrderIsToldApart`、`#moneyCollectedByAPlatformIsReadFromTheOriginalOrder`、`#otherCarriedItemsOnlyReadTheirOwnState` |
| 5 | 零售不通、超过 8 秒、两台同时查、后台刚查过 | `#theListIsStillReadableWhenRetailIsDown`、`CarryRecheckTest` |
| 6 | 查清后清单与没签的日结都不再列，已签的不变 | `FoodCarriedMoneyNativeIT`（整链） |
| 7 | 姓名；独立部署经内部请求结果相同 | `CloseCarryApiTest`、`BusinessCloseCarryTransportTest`、`InternalCloseCarryApiTest` |

## §6 查清后收的钱漏算（已修，X75）

**原来的问题**：送单没落定、两人同意留到隔天，隔天查清成单、客人付清。先付单与后付外带的这笔钱，哪一天的日结都没有；整桌后付没事，因为那张帐单本身就列为未收。
原因是日结收钱只有两条路：这天自己的单，和上次日结列为「未收」、现在收到的。结转来的单签的时候是「没落定」，两条路都没有它。

**现在怎么算**：原来那天不改，沿用「补收」，不加新的口径。

| 查清后 | 怎么列 |
|---|---|
| 成单、已付清 | 算在**收到钱那天**的「补收」，写明原来是哪天的单。收到钱那天已签，就算在之后第一个没签的日子；说不出时间的，算在结转到的那天 |
| 后付外带，还没付 | 列入「未收」，之后照现有的规则每天再列，直到收了或作废 |
| 先付单，还没付 | 继续留在「结转未办完」（`WAIT_PAY`）；付了照第一行，超时自动关单就消掉 |
| 没成单、已撤 | 消掉，不算钱 |

改在 `BusinessDayFacts#carriedOrders`：把结转来、已经成单的批次并进「上次未收」那份清单。别的日子签的时候已经算过的不再算。不动表，不改已签的日结。

测试：`BusinessCloseEvidenceTest` 里 `carriedMoney*`、`moneyOfAnOrderSettledAfterItWasCarriedIsCountedOnce`、`refundOfCarriedMoneyBalances`；整链 `FoodCarriedMoneyNativeIT`（零售建成单但回话丢了 → 留到隔天 → 查清 → 收款 → 只补收一次 → 退菜后对得上）。
后付外带只有单元测试，没有自己的整链。
