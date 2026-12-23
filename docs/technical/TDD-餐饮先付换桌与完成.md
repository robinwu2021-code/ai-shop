# TDD-餐饮先付换桌与完成（C2 / T38、C5.1 / T11）

状态：两件都已实现，测试见 §5
档位：1（加一个接口、加五个错误码；库表、权限码、配置不变）
关联需求：餐饮任务清单 C2、C5.1；先付占桌见 [TDD-餐饮先付堂食](TDD-餐饮先付堂食.md)
创建：2026-12-23

## §0 需求 → 设计

| AC | 需求 |
|---|---|
| AC1 | 菜上完，订单走到完成；走不到的情况说清停在哪、谁来补 |
| AC2 | 已付、还没吃完的桌换到空桌：批次、制作任务、占用历史、购物车、顾客会话都跟着换 |
| AC3 | 原桌转待清，占用历史留两段（原桌一段「换走」，新桌一段） |
| AC4 | 后厨收到换台单，两桌的顾客端、店员端刷新 |
| AC5 | 换完之后退菜、催菜、补打、异常提醒都认新桌 |
| AC6 | 目标桌不空、正在付款、同时换两次：拒绝，各有自己的错误码 |
| AC7 | 换到一半中断，后台能接着做完；做完之前两张桌都动不了 |

不做：外带叫号；换到有人的桌（并桌）；没付款的单跟着换。

## §1 上完菜到完成：核对结论

现有路径：上菜 `POST /biz/x/food/batch/handover` → 餐饮记交接 → 当场报给零售 `IndustryFulfillmentPort.fulfill`（累计份数）→
零售比对「已交份数 = 该交份数」，全等就转 `COMPLETED`。堂食不需要买家确认。

| 情况 | 走到哪 | 说明 |
|---|---|---|
| 先付堂食，一次或分几次上完 | `COMPLETED` | 最后一次上菜时转 |
| 有等叫的菜没叫起 | 停在 `WAIT_FULFILL` | 应该停：菜还没给客人。叫起、做完、上完后转 `COMPLETED` |
| 先付，先退一部分再把剩下的上完 | **停在 `WAIT_FULFILL`** | 零售算「该交份数」不扣已退份数。要零售补 |
| 先付，先上一部分再把剩下的退掉 | **停在 `WAIT_FULFILL`** | 同上，而且退款后没有人再触发收尾。要零售补 |
| 缺货停做（自动生成退菜，批准后退款） | **同「先退一部分」** | |
| 换菜（退旧的、另下新单） | 新单 `COMPLETED`，旧单同「先退一部分」 | |
| 先付，全部退掉，金额退足 | `REFUNDED` | |
| 先付，每道都退了，但台币只退整元、还剩几角 | **停在 `WAIT_FULFILL`** | 零售按金额判断全退，差几角就不算。要零售补 |
| 先付外带 | 核销取餐码后 `COMPLETED` | 只在餐饮点交接不算取走。当面收的没有取餐码，是另一条已交接的零售缺口 |
| 先吃后付的点菜单 | 上完即 `COMPLETED` | 没付款前退的菜走减量记录，零售会扣，不会停住。退菜时选「继续做、照样上」的那份仍要上桌才算完 |
| 先吃后付的结帐单 | 付清即 `COMPLETED` | |

结论：餐饮侧不缺调用；缺的是零售几处，见交接说明「零售-先付部分退菜后订单走不到完成」。餐饮这边绕不过去：把多报的份数当成已交，会让零售多记一份履约。

## §2 换桌方案

### 接口

`POST /biz/x/food/table/transfer`，权限同后付换台（`VERIFY`），请求头 `Idempotency-Key`。

| 请求字段 | 说明 |
|---|---|
| `fromTableNo` / `fromVersion` | 原桌与它的版本 |
| `toTableNo` / `toVersion` | 目标桌与它的版本 |
| `reason` | 必填，最长 255 |

返回 `operation`：`operationNo`；`status` = `SUCCEEDED` 换好了、`RECOVERING` 桌已换、其余几步后台在补（不用重按，刷新桌台即可）；
`version` 固定 0；`resultRef` = 新桌号。同一个 `Idempotency-Key` 重发返回同一次操作，并当场再补一次没做完的几步。

错误码（三语词条；餐饮独立部署时内部接口另加状态码对照）：

| 码 | 什么时候 | 店员该做什么 |
|---|---|---|
| 80115 `FOOD_TABLE_NOT_PREPAID` | 原桌没有先付的客人（空桌、已到时、占着的是预点单） | 预点单走后付换台 |
| 80116 `FOOD_TABLE_TARGET_BUSY` | 目标桌有人、待清、停用 | 换一张桌 |
| 80139 `FOOD_TABLE_RESERVED` | 目标桌离下一笔预约不到 2 小时（见 [预约单自动送厨](TDD-餐饮预约单自动送厨.md)） | 换一张桌 |
| 80117 `FOOD_TABLE_PAYING` | 原桌还有没付款或正在下的单 | 先收款或取消那张单 |
| 80118 `FOOD_TABLE_TARGET_ORDERING` | 目标桌有人扫了码、车里已经有菜 | 换一张桌 |
| 80119 `FOOD_TABLE_MOVING` | 两张桌里有一张上一次换桌还没做完 | 稍等再试 |
| 10409 `CONFLICT` | 版本旧了 | 刷新桌台 |

### 做法

用桌台操作记录 `fnb_table_operation`（`kind=PREPAY_TRANSFER`）记状态，一步一个事务、一步只写一个模块的表：

1. 桌台：锁两张桌（按桌号顺序），校验，结束原桌占用（`MOVED`）、原桌转待清，新桌开一段先付占用，写操作记录 `RECOVERING`。
   新的一段沿用原来的开始时间、座位数、开台人，计时不重算。
2. 会话：先撤掉新桌上原来扫了码的，再把原桌没挂预点单的会话改到新桌，发会话变更。按操作号只做一次。
3. 购物车：原桌有没下单的车时，关掉新桌的空车，把它改到新桌。
4. 下单：这批单的桌号改到新桌，没处理的点单异常一起改，同一事务发 `FOOD_PREPAY_TABLE_MOVED`（换台单、刷新的消费方已有）。
5. 锁住两张桌，再查一次原桌还有没有单；有就回第 4 步，没有才把操作记录改成 `APPLIED`。

第 1 步之后就算换成；后几步失败由 `TABLE_RECOVERY` 每轮接着做，每步可以重跑。制作任务不存桌号，都经批次取，不用改。

要避开的几处：

- 没做完之前，两张桌不能清台、不能再换（80119），占用扫描也跳过这两张桌；否则新桌会因为「还没有批次」被当成空桌收掉。
- 新桌上一桌客人离开的记录，不能算到换过来的批次头上：判断「客人走了没有」时，以批次换到这张桌的时刻为准。
- 认桌一律先看批次自己的桌号，不看冻结的下单内容（那里是下单时的桌）。
- 后付换台的补做扫描按预点单号找单，要跳过 `PREPAY_TRANSFER`。

换桌当口刚好提交的新单（下单时查过原桌还没待清，落库却晚了）：

- 换桌做完之前提交的：第 5 步在锁里查得到，同一次换桌里一起搬，另发一条 `FOOD_PREPAY_TABLE_MOVED`。换台单按编号去重，补搬的那条另取编号，后厨才收得到。
- 换桌做完之后才提交的：这一单受理时、以及 `TABLE_RECOVERY` 每轮，都会看原桌是不是「换走了、还没清台」，是就把单跟到新桌，不把原桌重新占上。
- 剩下的极端情况：原桌已经清完台，那一单才落库，仍记在原桌。要下单事务停住好几分钟才会遇到。

### 换桌记录从哪里看

`POST /biz/x/food/table/occupancy/list` 每段占用多两个可空字段，原桌、新桌两边是同一个操作号：

| 字段 | 在哪一段 | 内容 |
|---|---|---|
| `movedTo` | 原桌那段 | `operationNo`、`tableNo`（新桌）、`movedAt`、`operatorNo` |
| `movedFrom` | 新桌那段 | `operationNo`、`tableNo`（原桌）、`movedAt`、`operatorNo` |

没有加列：操作记录的 `check_no`、`target_check_no` 记两段占用的编号，`target_scope` 记桌号、时间、操作人、批次。

先吃后付的换桌、拼桌也用这两个字段，2026-12-23 起另带：

- `kind`：`TRANSFER` 换桌、`COMBINE_TABLES` 拼桌（原桌还坐着，再加几张桌）。两种的 `endReason` 都是 `MOVED`，靠它分。
- `tableNos`：对方全部的桌，拼桌时含原来那张。不止一张时 `tableNo` 为空。
- `operatorName`：姓名，读的时候查；老板没填姓名时是「店主」，员工查不到就不返回。以前的先吃后付记录可能没有 `operatorNo`。
- 每段另有 `seats` 占座数；`partySize` 改成客人数，取预点单上现在的，先付没问人数，为空。
- `COMPENSATED` 看 `sourceKind`：`CHECK` 是没开成，`PREPAY` 是没付款。

占用没有加列：每次换桌、拼桌都把占用整批换新，操作记录里有换完之后的桌数，从最后一次往回数就对得上。

### Pocket 要用的

- 换桌按钮只对「先付、使用中」的桌显示；目标桌只列空闲桌。
- 提交上表五个字段；`SUCCEEDED`、`RECOVERING` 都当成功，刷新桌台图；五个错误码直接显示文案。
- 换完以后，桌台图、`batch/get`、`batch/list`、顾客订单列表、异常列表的 `tableNo` 都是现在的桌。
- 「12 → 1、时间、谁换的」取新桌占用历史里的 `movedFrom`；桌号要用 `tableNo` 到桌台列表取桌名。

## §5 测试

第一件（2026-12-23，MySQL 9.7，三库合一的整链环境）：

- `FoodPrepayCompletionNativeIT` 8 条、`FoodPostpayCompletionNativeIT` 3 条（各含 1 条启动检查），全部通过。
- `FoodPrepayCentsNativeIT#everyDishReturnedButTheCentsLeftKeepsTheOrderOpen` 1 条通过。
- 停在 `WAIT_FULFILL` 的几条断言的是现状，零售改好后要翻过来。
- 外带核销那条是原有测试，这次没有重跑。

第二件（2026-12-23，MySQL 9.7，三库合一的整链环境；中断用数据库触发器让指定的一步报错）：

- `FoodPrepayTableTransferNativeIT`：`found=8 ok=8 failed=0`（7 条换桌，1 条启动检查）。
- 回归 `FoodPrepayFlowNativeIT`：`found=14 ok=14 failed=0`。
- 单元与接口形状：`FoodModuleWriteBoundaryTest`、`CheckServiceTest`、`DiningOrderServiceTest`、`DiningSessionTest`、`TableConfigurationTest`、
  `FoodMaintenanceServiceImplTest`、`FoodPrintServiceTest`、`FoodNoticeServiceTest`、`DiningBatchQueryServiceTest`、`RemoteTableServiceTest`、
  `TableConfigurationApiTest`、`FoodTableSyncTest`、`FoodPrintStandaloneTest`、`DiningBatchQueryApiTest`、`InternalTableConfigurationApiTest`、
  `FoodServerProducerOutboxTest`、`BackendI18nParityTest` 通过。
- 并入 `claude/food-flow-tasks-2a1c55`（ee5a13f334）后以上全部重跑，结果相同：整链 8/8、回归 14/14，单元 237 条 0 失败（14 条原本就标记跳过）。
- 再并入 fcae420891（测试菜价默认改为整元）后重跑：换桌 8/8、先付回归 13/13、先付完成 8/8、后付完成 3/3、零头 2/2，单元 237 条 0 失败。
  零头那条改成单独一个类；整店菜价 49.80 时仍收 9960、退 9900、停在 `WAIT_FULFILL`，零售的缺口还在。
- 没有验证：三库分开时的整链；餐饮独立部署只验了接口形状与错误码往返，没有起两个进程跑整链；真机上的推送与出纸。

| AC | 测试 |
|---|---|
| AC1 | `FoodPrepayCompletionNativeIT`、`FoodPostpayCompletionNativeIT`；外带 `FoodPostpayFlowNativeIT#walkInTakeaway…` |
| AC2~AC5 | `FoodPrepayTableTransferNativeIT` 整链：下单、付款、换桌、上菜、清台 |
| AC6 | 同上：五个错误码都有断言；同一桌同时换去两张、两桌同时换到一张，都只成一次 |
| AC7 | 同上：会话、购物车、记批次、改批次、收尾各中断一次，后台补做；做完前与做完后才提交的新单都跟到新桌 |

## §6 偏差

- 返回状态是 `SUCCEEDED`，不是方案里写的 `APPLIED`：与后付换台、`table-operation/get` 一致。
- 两人同时换：输的一方收到 10409（桌台版本已变，提示刷新），不是单独的错误码；80119 只在上一次换桌没做完时出现。
- `DiningOrderServiceImpl` 经同意由本任务改了取桌号的那一处。
- 顾客订单列表 `mine/list` 也改成现在的桌，方案里没写。
- `glossary.json` 与接口清单由脚本统一生成，合回 v2 时重出，本分支没有动。
- 地址由方案的 `table/transfer-prepay` 改成 `table/transfer`：地址检查要求最后一段是动作词。`transfer` 没有同义词，按规则登记进动作词表，
  后付的 `check/transfer` 随之从欠账名单里去掉。
