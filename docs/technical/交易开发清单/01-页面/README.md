# 01 页面层 · Pocket

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Screen 255 个；`ApiRequest` 调用点 582 处，去重接口 478 个；服务端对不上的调用点 46 处（46 个接口）。
- 每个页面首屏发哪些请求、串并行与 N+1，静态解析判不准，见专题 [商品服务菜品](../10-关联/商品服务菜品.md) 与 [审查](../20-审查/页面与API.md)。

| 模块 | Screen | 调用点 | 去重接口 | 对不上 |
|---|---:|---:|---:|---:|
| app/src | 8 | 4 | 4 | 0 |
| core/backend | 0 | 26 | 24 | 1 |
| core/catalog | 0 | 10 | 7 | 1 |
| core/entity | 0 | 22 | 21 | 0 |
| core/member | 0 | 4 | 3 | 0 |
| core/network | 0 | 2 | 2 | 0 |
| feature/activation | 2 | 1 | 1 | 0 |
| feature/auth | 13 | 33 | 33 | 0 |
| feature/beauty | 26 | 67 | 62 | 7 |
| feature/chain | 13 | 0 | 0 | 0 |
| feature/device | 5 | 0 | 0 | 0 |
| feature/dine | 27 | 124 | 108 | 37 |
| feature/goods | 5 | 17 | 16 | 0 |
| feature/home | 1 | 0 | 0 | 0 |
| feature/inventory | 14 | 22 | 22 | 0 |
| feature/invoice | 11 | 78 | 50 | 0 |
| feature/mall | 9 | 19 | 15 | 0 |
| feature/members | 14 | 26 | 23 | 0 |
| feature/onboarding | 9 | 4 | 4 | 0 |
| feature/orders | 13 | 30 | 24 | 0 |
| feature/printer | 7 | 0 | 0 | 0 |
| feature/promos | 14 | 27 | 24 | 0 |
| feature/reports | 5 | 0 | 0 | 0 |
| feature/sale | 21 | 26 | 26 | 0 |
| feature/shift | 7 | 0 | 0 | 0 |
| feature/staff | 11 | 18 | 18 | 0 |
| feature/store | 7 | 18 | 18 | 0 |
| feature/system | 13 | 4 | 4 | 0 |

**服务端对不上的接口**（前端调了、服务端按路径模板找不到；可能是路径参数写法或已下线）

- `GET /biz/store/snapshots/{}` ← backend.page
- `GET /biz/x/beauty/resource/list` ← beauty.rooms
- `GET /biz/x/beauty/schedule/get` ← beauty.schedule
- `GET /biz/x/beauty/skill/list` ← beauty.skills
- `GET /biz/x/commerce/order/accept` ← dine.acceptDelivery
- `GET /biz/x/commerce/order/reject` ← dine.rejectDelivery
- `GET /biz/x/food/batch/business-returns` ← dine.createReturn
- `GET /biz/x/food/batch/cancel` ← dine.cancelBatch
- `GET /biz/x/food/batch/get` ← dine.cancelBatch
- `GET /biz/x/food/batch/handover` ← dine.deliveryPicked
- `GET /biz/x/food/batch/place` ← dine.place
- `GET /biz/x/food/business-return/approve` ← dine.approve
- `GET /biz/x/food/business-return/cancel` ← dine.returnLines
- `GET /biz/x/food/cart/archive` ← dine.archiveCart
- `GET /biz/x/food/cart/create` ← dine.createCart
- `GET /biz/x/food/cart/replace-line` ← dine.prepareCart
- `GET /biz/x/food/check/clear` ← dine.cancelTable
- `GET /biz/x/food/check/combine-tables` ← dine.joinTable
- `GET /biz/x/food/check/get` ← dine.checkDetail
- `GET /biz/x/food/check/open` ← dine.openTable
- `GET /biz/x/food/check/seat/update` ← dine.setPeople
- `GET /biz/x/food/check/transfer` ← dine.move
- `GET /biz/x/food/checks/checkout` ← dine.checkoutBill
- `GET /biz/x/food/quote/confirm` ← dine.prepareCart
- `GET /biz/x/food/reservation/arrive` ← dine.arrive
- `GET /biz/x/food/reservation/no-show` ← dine.noShow
- `GET /biz/x/food/return/list` ← dine.returnHistory
- `GET /biz/x/food/return/refund/retry` ← dine.retryRefund
- `GET /biz/x/food/return/reject` ← dine.rejectReturn
- `GET /biz/x/food/session/authorize` ← dine.acceptJoin
- `GET /biz/x/food/session/reject` ← dine.rejectJoin
- `GET /biz/x/food/store/quotes` ← dine.prepareCart
- `GET /biz/x/food/table/create` ← dine.addTable
- `GET /biz/x/food/task/fire` ← dine.act
- `GET /biz/x/food/task/hold` ← dine.act
- `GET /biz/x/food/task/ready` ← dine.act
- `GET /biz/x/food/task/serve` ← dine.act
- `GET /biz/x/food/task/start` ← dine.act
- `GET /biz/x/food/task/urge` ← dine.act
- `GET /biz/x/food/task/void` ← dine.act
- `GET OFF_SALE` ← catalog.load
- `POST /biz/x/beauty/resource/create` ← beauty.addRoom
- `POST /biz/x/beauty/resource/update` ← beauty.saveRoom
- `POST /biz/x/beauty/schedule/update` ← beauty.saveSchedule
- `POST /biz/x/beauty/skill/update` ← beauty.saveSkills
- `POST /biz/x/food/…` ← dine.

明细：[screens.tsv](screens.tsv)（页面）、[app-api.tsv](app-api.tsv)（调用点 → 服务端）。
