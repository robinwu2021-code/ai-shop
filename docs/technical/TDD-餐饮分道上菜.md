# TDD · 餐饮分道上菜

状态：已实现（未部署）。清单 B4.1。

## 1. 要做到什么

| AC | 要求 | 由谁满足 |
|---|---|---|
| AC1 | 店员把菜排进一个道次，下单后这道菜在厨房等叫，叫起才能做 | 购物车行的 `courseNo` → 出品任务建成 `HELD` |
| AC2 | 没排道次的菜照常做 | 出品任务建成 `QUEUED` |
| AC3 | 道次已经叫起后再加的同道菜直接做 | 按道次当前状态建任务 |
| AC4 | 道次只能是这张预点单上还没关的；顾客不能排 | 购物车改行时核对 |

## 2. 设计

- 道次、等叫、叫起、关道次原来就有（`KitchenTaskServiceImpl`、`fnb_course`），缺的是购物车一律拒绝 `courseNo`。
  现在店员的车放开，没有预点单的车（先付堂食、外带）仍然拒绝。
- 建出品任务时给道次加锁再读，刚叫起的不会又建成等叫。加锁顺序与叫起一致：先批次，后道次。
- 下单之后、进厨房之前道次被关掉的，这道菜照常做。原来会报冲突，整批卡在厨房外。
- 不改表。离线草稿仍不支持道次。

## 3. 接口

都是 POST，门店取登录的当前门店，权限 `biz:receive` 或 `biz:verify`。写接口要 `Idempotency-Key`。

| 路径 | 请求 | 返回 |
|---|---|---|
| `/biz/x/food/course/create` | `checkNo, name, sequenceNo`（1–1000） | `{courseNo, checkNo, name, sequenceNo, status, version}`，新建的是 `HELD` |
| `/biz/x/food/course/list` | `checkNo` | 上面那种的列表，按 `sequenceNo` |
| `/biz/x/food/course/status/update` | `courseNo, version, action, reason?, seatNos?` | 同一条 |

- `action`：`HOLD` 等叫（要填原因）、`FIRE` 叫起、`CLOSE` 关掉（菜都上完才行）。
- `seatNos` 只叫起几个座位，这时道次状态不变。
- 整道叫起只动还在等叫的菜；已经单独叫起、在做、做完或退掉的跳过，道次照样变成 `FIRED`。
- `HOLD` 遇到正在做的菜会拒绝，做完和退掉的跳过。
- 排菜用原来的 `cart/replace-line`，在 `line.courseNo` 里带道次编号。
- 带编号的四个旧路径保留，权限不变。

## 4. 验证

- `CartServiceTest#aLineMayOnlyJoinAnOpenCourseOfItsOwnCheckAndOnlyByStaff`（AC4）
- `FoodPostpayFlowNativeIT#aDishInALaterCourseWaitsUntilItIsFired`（AC1–AC3，真 MySQL 整链）
