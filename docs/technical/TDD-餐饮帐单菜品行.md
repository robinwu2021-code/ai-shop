# TDD · 餐饮帐单菜品行（G-1）

> 状态：已实现（2026-12-03；G-1b 每行带制作任务同日实现；2.41 每行带单价与已退份数，2026-12-25）
> 档位：1（新增端点、对外 JSON 结构）
> 依据：[API 到表对齐矩阵 §5.2 G-1](餐饮-API到表对齐矩阵与修复方案.md)；[剩余任务清单 §2 第 1 项](餐饮-剩余任务清单-2026-12-03.md)

## §0 需求与落点

App 帐单页现在只能显示「几道菜」：店员端没有一个端点能把帐单下的菜品行（`foodLineNo`）与菜名、数量、出品状态对应起来。

| AC | Given / When / Then | 落点 |
|---|---|---|
| AC-1 | 帐单下了两批菜 · 店员 `GET /biz/x/food/checks/{checkNo}/lines` · 按下单先后返回每一行：行号、批次与批次状态、商品与 SKU、菜名、数量、单位、座位、上菜轮次、出品状态 | `BizCheckController.listLines` → `CheckService.listLines` → `CheckMapper.currentLines`（交易库）+ `FoodIndustryOperationsMapper.kitchenStatuses`（行业库）+ `GoodsCatalogQueryPort.getGoodsBatch`（商品域） |
| AC-2 | 菜品行已转到别的帐单（行归属 `fnb_check_line_membership`）或整批转入本帐单（`fnb_check_batch_membership`）· 查询 · 按**当前归属**算，不按原批次的帐单号 | `CheckMapper.currentLines` 用与 `DiningBatchQueryMapper` 相同的 `COALESCE(lm.check_no,bm.check_no,b.check_no)` |
| AC-3 | 批次已取消或下单失败（`CANCELLED`、`FAILED`）· 查询 · 不出现 | 同上，SQL 过滤 |
| AC-4 | 出品状态按该行全部制作任务汇总：没有任务 `NOT_SENT`；没有任务、但整行已退且厨房定为不做（`CANCEL`）的 `VOIDED`；全部作废 `VOIDED`；未作废的全部已上 `SERVED`；全部已出或已上 `READY`；有在做或已出 `MAKING`；有排队 `QUEUED`；其余 `HELD` | `CheckServiceImpl.kitchenStatus`、`UncookedReturns` |
| AC-5 | 帐单不在本门店或不存在 · 查询 · `NOT_FOUND` | 复用 `find` |
| AC-6（G-1b） | 菜品行已送厨、拆成多个制作任务 · 查询 · 每行带 `tasks[]`：该行**全部**制作任务（含已作废）的 `taskNo`、`stationNo`、`taskRole`、`status`、`version`，按 `taskNo` 排序；未送厨为空数组；`kitchenStatus` 汇总规则不变 | `FoodIndustryOperationsMapper.kitchenTasks`（原 `kitchenStatuses`，多取四列）→ `CheckServiceImpl.listLines` 组装 |
| AC-7（2.41） | 点菜后菜下架或改价、有菜已退 · 查询 · `unitPriceMinor` 仍是点菜时的单价，`returnedQty` 是已核准退掉的份数 | `fnb_order_line.unit_amount`、`ReturnItemMapper.returnedMainQtys` |

## §1 范围与取舍

- **菜名取商品标题**（`GoodsCatalogQueryPort.getGoodsBatch`，一次批量）。`fnb_order_line.display_snapshot` 存的是下单输入（菜单、商品、SKU 编号），**没有菜名**——对齐矩阵里「菜名在 `display_snapshot`」的说法不对，已更正。菜品展示名覆盖商品标题属优化清单 D5，未定，这里不读 `fnb_dish.presentation`。商品域查不到的行（下架、无权限）`name` 为空，不报错；商品端口未装配时同样为空。
- **规格不返回**：要逐个商品查 SKU，App 已有菜单数据，按 `skuNo` 自行对应。
- 不分页：一张帐单最多返回 500 行。
- 权限沿用 `ORDER_VIEW`（与 `GET /checks/{checkNo}` 相同），不新增权限码、不新增 i18n。
- F-3 搬表后改为 `ord_visit_line ⨝ ord_item`，**响应不变**。

- **单价**（2.41）：`unitPriceMinor` 含口味、加料、套餐加价，不含赠送与优惠，最小货币单位。下单时从冻结的取价事实算好，存 `fnb_order_line.unit_amount`，列表直接带出；摊不成整数（称重的菜另加整份的料）或渠道单没有时不带。这一列原来只记主菜的价、没有人读，一并改成这个口径。
- **已退份数**（2.41）：`returnedQty` 只算已核准的整份退菜（与整桌帐单同口径），退加料不算；没退过为 0，分到几桌时只算这桌的。不论几行都只多查一次。

## §2 设计

### 2.1 接口

```
GET /biz/x/food/checks/{checkNo}/lines        权限 ORDER_VIEW，门店取当前门店
→ CheckLinesVO {
    checkNo, checkVersion,
    lines: [ CheckLineVO {
      foodLineNo, batchNo, batchStatus, goodsNo, skuNo, name,
      qty, unit, seatNo, courseNo, kitchenStatus, orderedAt, unitPriceMinor?, returnedQty,
      tasks: [ KitchenTaskVO { taskNo, stationNo, taskRole, status, version } ]   // G-1b
    } ]
  }
```

G-1b（2026-12-03）：手持对菜做动作（`POST /biz/x/food/tasks/{taskNo}:urge/:serve/:start/:ready/:void`）要 `taskNo` 与乐观锁 `version`，
所以每行带出全部制作任务，含已作废的（App 自己按 `status` 过滤可操作的）。`taskRole` 为 `MAKE`/`ASSEMBLE`/`PACK`。
只加字段，原字段与 `kitchenStatus` 不变，老客户端忽略即可。

```json
{
  "checkNo": "CK2612030001", "checkVersion": 0,
  "lines": [{
    "foodLineNo": "L1", "batchNo": "B1", "batchStatus": "ACCEPTED", "goodsNo": "G1", "skuNo": "G1-S",
    "name": "宫保鸡丁", "qty": 2, "unit": "份", "seatNo": null, "courseNo": null,
    "kitchenStatus": "SERVED", "orderedAt": "2026-12-03T04:00:00Z",
    "tasks": [
      { "taskNo": "KT1", "stationNo": "HOT", "taskRole": "MAKE", "status": "SERVED", "version": 3 },
      { "taskNo": "KT2", "stationNo": "PASS", "taskRole": "PACK", "status": "VOIDED", "version": 1 }
    ]
  }]
}
```

独立部署走内部接口 `POST /internal/food/checks/lines`（`CheckInternalApi.Identity`）。

### 2.2 模块

| 层 | 文件 | 改动 |
|---|---|---|
| 契约 | `food-api/.../dto/CheckLinesVO.java` | 新增（含 `CheckLineVO`；G-1b 加 `KitchenTaskVO` 与 `tasks`） |
| 契约 | `food-api/.../service/CheckService.java` | 加 `listLines` |
| 契约 | `food-api/.../spi/CheckInternalApi.java` | 加 `LINES_PATH` 与 `lines` |
| 实现 | `food-core/.../mapper/FoodMappers.java` | `CheckMapper.currentLines`（交易库） |
| 实现 | `food-core/.../mapper/FoodIndustryOperationsMapper.java` | `kitchenTasks`（行业库 `fnb_kitchen_task`；G-1b 由 `kitchenStatuses` 改名并多取 `task_no,station_no,task_role,version`） |
| 实现 | `food-core/.../service/impl/CheckServiceImpl.java` | `listLines`、`kitchenStatus`；商品端口按 setter 可选注入 |
| 接入 | `food-web/.../api/biz/BizCheckController.java` | 新端点 |
| 接入 | `food-web/.../foodclient/RemoteCheckService.java`、`food-server/.../InternalCheckController.java` | 远程转发 |

两库各读一次，在服务内存拼接；只读，不加锁。

## §5 测试

| AC | 测试 |
|---|---|
| AC-1、AC-3、AC-4 | `CheckServiceTest#listsCurrentLinesWithNamesAndKitchenStatus` |
| AC-2 | `CheckServiceTest#linesFollowCurrentMembership` |
| AC-5 | `CheckServiceTest#linesOfForeignCheckAreNotFound` |
| AC-6（G-1b） | `CheckServiceTest#linesCarryTheirKitchenTasks`（夹具 `fnb_kitchen_task` 补 `station_no`、`task_role`、`version` 列） |
| AC-7（2.41） | `OrderLineUnitPriceTest`、`CheckServiceTest#linesCarryTheOrderedPriceAndReturnedQuantity`；整链 `FoodPostpayFlowNativeIT#dishReturnedBeforeTheKitchenIsShownAsVoided`、`FoodSalesQuotaPostpayNativeIT#setMenuWithALimitedDishSellsOut` |

运行（2026-12-03，本机 H2 夹具）：`CheckServiceTest` 36 条通过（含上面 3 条）；food-core 799、food-web 260 条，0 失败；food-server 在 `food-verify` 档下编译通过。

G-1b 运行（2026-12-03，本机 H2 夹具）：`CheckServiceTest` 37 条通过；food-core 800（63 跳过）、food-web 260 条，0 失败。

## §6 实现记录

文件与 §2.2 一致：`CheckLinesVO`（新）、`CheckService`、`CheckInternalApi`、`FoodMappers.CheckMapper`、`FoodIndustryOperationsMapper`、`CheckServiceImpl`、`BizCheckController`、`RemoteCheckService`、`InternalCheckController`，测试 `CheckServiceTest`。

偏差说明：
- §5 原列「food-web 对应 Controller 测试」：没有新增。端点只做门店取值与转调，与同类 `getCheck` 一样不单测；行为由服务层 3 条覆盖。
- pocket 看板已接（pocket `09549fc8`）：每张开着的桌单读一次，按 goodsNo 对菜单取菜名与价格，出品状态映射为待製作／製作中／已上／已退。

G-1b（2026-12-03）：
- 文件：`CheckLinesVO`（`CheckLineVO` 末尾加 `tasks`，新增 `KitchenTaskVO`）、`FoodIndustryOperationsMapper.kitchenStatuses` 改名 `kitchenTasks` 并多取 `task_no,station_no,task_role,version`、按 `food_line_no,task_no` 排序、`CheckServiceImpl.listLines` 组装；测试 `CheckServiceTest#linesCarryTheirKitchenTasks`，夹具 `lineTables` 的 `fnb_kitchen_task` 补三列，`task` 加带任务号的重载。
- `kitchenStatus` 汇总改为从 `tasks` 的 `status` 取，规则不变。`RemoteCheckService`、`InternalCheckController` 直接透传 `CheckLinesVO`，不用改。
- 偏差：清单原列字段无 `taskRole`，按任务要求加上（一行可能有 MAKE 与 PACK 两个任务，App 要能分辨）。
