# TDD · 餐饮出品看板标出催菜

> 状态：已实现（未部署） · 2026-12-24 · 主清单 2.28（X60）的后端部分

档位：2（两个查询的返回各加两个字段；不动库表、权限、配置，不加接口）

## §0 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| AC1 | 出品任务列表带上这个任务催过几次、最近什么时候催的；没催过是 0 与空 | §2.1 |
| AC2 | 桌台明细里每道菜的制作任务也带同样两项 | §2.2 |
| AC3 | 同一个防重键重送只算一次 | §2.3 |
| AC4 | 看不到别的门店、别的商家的 | §2.3 |
| AC5 | 菜上完、退完后照旧不在出品任务列表里；次数不影响排序、筛选与分页 | §2.1 |
| AC6 | 不论几道菜，每次查询只多查一次库 | §2.3 |

## §1 现状

催菜（`URGE`）在厨房事件表 `fnb_kitchen_event` 里有记录，但只用来打催菜单。`KitchenQuantityPolicy` 对它只校验，不改任务；两个查询都不回，所以看板上的「催菜」标记不会亮。

Pocket（只读看过 `claude/dine-1223` 的 `38e35f3f`、`claude/dine-after-open` 的 `fe594f07`）标记用的是菜上的 `rush` 次数，现在没有任何地方给它赋值。两种流程的菜从不同的接口来：

| 看板上的单 | 菜从哪来 |
|---|---|
| 先付内用、外带 | 按批次读菜，任务读 `POST /biz/x/food/task/list` |
| 先吃后付的桌 | `POST /biz/x/food/check/line/list`（桌台明细），不看任务列表 |

所以**只加在任务列表上，先吃后付的单仍然不亮**。桌台点餐页的「已催 N 次」用的也是桌台明细。两个都要加。

## §2 方案

### 2.1 出品任务列表

`KitchenContracts.TaskVO` 末尾加两个字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| `urgeCount` | 整数 | 这个任务催过几次，没催过是 0 |
| `lastUrgedAt` | 时刻（带 `Z`） | 最近一次，没催过是空 |

只有给人看的队列会查。退菜、核销在事务里按批次读的那条路不查，值固定是 0 与空，别拿来判断。

### 2.2 桌台明细

`CheckLinesVO.KitchenTaskVO` 末尾加同名的两个字段，按任务给，不在菜上另给合计。上完、退完的任务仍在明细里，次数照实给，要不要显示由端决定。

### 2.3 怎么算

按任务号一次汇总：数 `URGE` 事件的条数，取最晚的发生时间。

- 重送不会多算：防重键在事件表上唯一，重送不会再写一条。
- 任务号来自已经按商家、门店筛过的结果，汇总时再带上商家。
- 走现有索引 `ix_kitchen_event_task`（商家、任务号），不用加索引。
- 发生时间在表里按 UTC 存，按 UTC 读出来。
- 任务列表现在是把整个工位没做完的查出来再分页，催菜也跟着这份一起汇总一次，不逐条查。
- 报损后重做是新任务，次数从 0 算起。

### 2.4 改哪些文件

| 文件 | 改什么 |
|---|---|
| `food-api` `KitchenContracts`、`CheckLinesVO` | 各加两个字段 |
| `food-core` `FoodMappers.KitchenEventMapper` | 加一条汇总查询 |
| `food-core` `KitchenTaskServiceImpl`、`CheckServiceImpl` | 查完后补上 |
| `food-web` 契约快照 `pocket-contract-shape.txt` | 重出 |

### 2.5 Pocket 要做的

1. 读菜时给 `rush` 赋值。一道菜可能有几个任务（多个工位、套餐的几样），催一次会把没做完的任务各催一次，所以**取各任务的最大值，不能相加**；打包任务（`PACK`）不算。
2. 先吃后付读桌台明细，先付内用与外带读任务列表。
3. 旧版 Pocket 不认得新字段，照旧不亮，不受影响。

## §3 不在本件

- 顾客在桌边按「催菜」是呼叫服务员，不写厨房事件，不计入次数。
- 催菜后重新排序、超过几次加强提醒。

## §4 需求 → 测试

| AC | 测试 |
|---|---|
| AC1、AC3、AC5 | `KitchenLifecycleAcceptanceTest`：催两次、重送、没催过、上完后不在列表 |
| AC6 | `KitchenQueueMapperTest`：三个任务只汇总一次，按批次读的不查 |
| AC2、AC4 | `CheckServiceTest`：桌台明细带次数与时间，别的商家同号任务的不算 |
| AC4 | `KitchenLifecycleAcceptanceTest`：别的门店查不到，别的商家的事件不算 |
| 契约 | `KitchenQueueApiTest` 断言返回里有这两项；`PocketContractShapeTest` 快照 |
| 守门 | `Food*Guard*Test`、`Food*Boundary*Test` |

## §5 实际改动与验证（2026-12-24）

与方案一致。

| 测试 | 结果 |
|---|---|
| `KitchenLifecycleAcceptanceTest`、`CheckServiceTest` | 15、49 条，全过（后者原有 4 条在这个环境跳过）；先只加字段不汇总跑过一次，两条新测试按预期失败 |
| `KitchenQueueMapperTest`、`KitchenQueueApiTest`、`CheckApiTest` | 1、4、9 条通过 |
| 用到任务列表的：`BusinessReturnServiceTest`、`PaidReturnRefundTest`、`DiningPickupVerificationServiceTest`、`KitchenCustodyServiceTest`、`KitchenDispatchServiceTest`、`DiningKitchenAcceptedConsumerTest` | 25、76、13、13、4、3 条通过 |
| 守门 `Food*Guard*Test`、`Food*Boundary*Test` | 5 个类 7 条通过 |
| 本机真库：`FoodPostpayBaseCapabilityNativeIT`、`FoodPrepayBaseCapabilityNativeIT` 的出单整链 | 各 1 条通过：催一次后任务列表是 1 次、时间在两分钟内，其余任务是 0；后付另查了桌台明细 |
| `PocketContractShapeTest` | **仍红，与本件无关**：快照缺报价接口的 `manual`、`discounts`、`activities` 几项。本件的三处已更新，剩下的由套餐会话更新 |

- 真库那两个类要分开跑。一起跑时先付会用到后付类的宿主，开单就回 10400；这是测试环境原有的问题，本件没改。
- 真库上没测「退完后不在列表」：这条规则没有改，单元测试只测了上完。
- Pocket 还没接，没有连页面看过。
