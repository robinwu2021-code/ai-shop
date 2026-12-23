# TDD · 餐饮打印、推送与出品字段补齐

> 档位：1 档。范围：任务清单 A4.1、A4.2、A4.3、C1 的后端。创建：2026-12-23。
> 不动库表，不改零售代码。不含换台本身、结账、退菜审批、桌台占用、恢复任务。

## 0 验收与断点核实

断点都对着代码看过（基线 `a606c7316f`）。

| AC | 要求 | 核实 | 测试 |
|---|---|---|---|
| A1 | 先付桌的退菜单、催菜单印桌号 | 属实：只按预点单找桌，先付印成「堂食」。制作单早已会印，不用改 | `FoodPrintServiceTest` |
| A2 | 先付桌第二次下单打加菜单 | 属实：没有预点单就一律当新单 | 同上 |
| A3 | 等叫、叫起出纸，带桌号 | 属实：消费者只处理退菜、催菜 | 同上、`FoodPrintStandaloneTest`、打印中心渲染测试 |
| B1 | 一台设备沽清，其他设备收到推送 | 属实：只写操作日志 | `SalesRestrictionServiceTest`、`FoodRealtimeTest`、`FoodTableSyncTest` |
| B2 | 没配规则也有默认提醒 | 部分属实：顾客呼叫已有默认，其他事件没有 | `FoodNoticeServiceTest` |
| B3 | 没人领的提醒会清理 | 属实：只有设备来领时才顺带标过期 | 同上、任务测试 |
| B4 | 独立部署时顾客呼叫不丢 | 属实：服务只在嵌入部署装配，事件也没登记投递 | `FoodNoticeStandaloneTest`、`FoodServerProducerOutboxTest` |
| C1 | 出品任务带菜名、规格、桌号 | 属实 | `KitchenQueueApiTest`、厨房服务测试 |
| D1 | 先付改购物车，同桌收到推送 | 属实：事件只带预点单号 | `CartServiceTest`、`FoodTableSyncTest` |
| D2 | 桌面视图列出先付已下的单与金额 | 属实：没有预点单就返回空；共用车也只有本人看得到 | `CartServiceTest` |
| D3 | 先付换桌能打印、能推送 | 没有这条路 | `FoodPrintServiceTest`、`FoodTableSyncTest` |

## 1 契约

**事件**

| 事件 | 字段 | 谁发 | 谁收 |
|---|---|---|---|
| `FOOD_SALES_RESTRICTION_CHANGED`（新） | 主体、门店、限售号、商品规格号、方式、`CREATE`/`CLEAR`、版本 | 沽清、限量、解除，与写入同一事务 | 桌面同步 |
| `FOOD_PREPAY_TABLE_MOVED`（新） | 主体、门店、换桌号、批次号、原桌、新桌 | **暂时没人发**，等先付换桌（C5.1） | 打印、桌面同步、厨显 |
| `FOOD_CART_CHANGED` | 末尾加 `tableNo`，只有先付共用车有值 | 原处 | 桌面同步 |

旧事件没有 `tableNo`，读进来是空，行为同以前。

**实时通知**：新业务码 `FOOD_MENU`（刷新类，整店），发给收银机、服务员机、商家端、顾客端。收到后重新拉菜单，不带内容。原有的桌面流同时转发。

**打印场景**

| 场景 | 来源、触发 | 单号字段 | 必印提示 |
|---|---|---|---|
| `KITCHEN_HOLD` | `KITCHEN_HOLD`、`KITCHEN_HELD` | `holdNo` | 等叫单 · 先不要制作 |
| `KITCHEN_FIRE` | `KITCHEN_FIRE`、`KITCHEN_FIRED` | `fireNo` | 叫起单 · 请开始制作 |

其余字段与催菜单相同，也带原制作票的出纸状态。场景名三语。

**返回字段**：`TaskVO` 末尾加 `title`、`specText`、`optionText`、`tableLabel`。`BatchRef` 末尾加 `amountMinor`、`currency`，只有先付批次有值。查不到就是空，不报错。

**内部接口**（POST、固定路径、只给独立部署用）

- `/internal/food/table/table-of-batch`、`/internal/food/table/prepay-dining-tables`
- `/internal/food/print/transfer-batches`
- `/internal/food/notice/` 下：`rules`、`rule-save`、`claim`、`acknowledge`、`ingest`、`expire`、`call`

**定时任务**：`food-notice-expiry`，每分钟一次，把过期的提醒标成 `EXPIRED`。

## 2 设计

### 2.1 打印

- 桌号只由一个函数算：有预点单按占用；没有就用批次的桌号，旧批次退到冻结内容里的桌号，再没有才印用餐方式。
- 先付加菜：同桌还在用餐的批次里，最早受理的是原单，其余打加菜单。离开的客人不算，用 `PrepayDiningBatches`，与桌台图同一口径。
- 下单时就在等叫的菜，在制作单的备注里标「等叫」。
- 先付换桌按批次号冻结换台单，与后付共用同一段代码。

### 2.2 提醒

默认提醒只加两种，都播给任一台点单屏：

| 事件 | 文案 |
|---|---|
| 顾客或店员申请退菜 | {桌号} 桌申请退菜，请处理 |
| 菜做好了 | {桌号} 桌有菜做好，请上菜 |

门店为同一事件、同一动作设过规则就照门店的，停用也算。入桌不加默认：待放行与直接入桌是同一个动作，加了每次扫码都会响。

独立部署：服务在餐饮服务里，消费者与页面接口在网关，经内部接口调用。清理任务也在网关，经 `expire` 调用。

### 2.3 出品任务

队列先取齐任务，再各查一次点菜行、商品、桌台，不逐条查。菜名用商品目录；目录不通时为空，队列照出。

### 2.4 同桌同步

先付桌的购物车变化、退菜变化、出品进度都按桌号推。桌面视图列出同桌共用的车和还在用餐的批次，金额取下单时冻结的报价。

## 5 验收

跑与上表对应的测试类，加 `RealtimeRegistryTest`、打印模块的场景测试、餐饮架构测试。不跑全量。

## 6 限制与偏差

- 整道叫起时，每条任务出一张单，不合并。
- 限量被订单卖完时不发沽清推送：那一步在下单里，不在沽清操作里。
- 先付换桌只有接口，没有发布方，端到端没验证。
- `prepay-dining-tables` 独立部署补上后，桌台图会开始标出先付桌，以前那里总是空的。
- 打印策略仍要逐店打开；两个新场景也要。
