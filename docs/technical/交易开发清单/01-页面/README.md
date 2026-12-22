# 01 页面层 · Pocket

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Screen 229 个；`ApiRequest` 调用点 403 处，去重接口 324 个；服务端对不上的调用点 25 处（23 个接口）。
- 每个页面首屏发哪些请求、串并行与 N+1，静态解析判不准，见专题 [商品服务菜品](../10-关联/商品服务菜品.md) 与 [审查](../20-审查/页面与API.md)。

| 模块 | Screen | 调用点 | 去重接口 | 对不上 |
|---|---:|---:|---:|---:|
| app/src | 8 | 4 | 4 | 0 |
| core/backend | 0 | 9 | 7 | 1 |
| core/catalog | 0 | 9 | 6 | 1 |
| core/entity | 0 | 18 | 17 | 0 |
| core/network | 0 | 2 | 2 | 0 |
| feature/activation | 2 | 1 | 1 | 0 |
| feature/auth | 13 | 33 | 33 | 0 |
| feature/beauty | 18 | 29 | 27 | 2 |
| feature/chain | 13 | 0 | 0 | 0 |
| feature/device | 5 | 0 | 0 | 0 |
| feature/dine | 15 | 32 | 30 | 17 |
| feature/goods | 5 | 17 | 16 | 0 |
| feature/home | 1 | 0 | 0 | 0 |
| feature/inventory | 14 | 22 | 22 | 0 |
| feature/invoice | 11 | 78 | 50 | 0 |
| feature/mall | 9 | 20 | 17 | 1 |
| feature/members | 12 | 18 | 15 | 0 |
| feature/onboarding | 9 | 4 | 4 | 0 |
| feature/orders | 12 | 25 | 19 | 1 |
| feature/printer | 7 | 0 | 0 | 0 |
| feature/promos | 11 | 15 | 14 | 0 |
| feature/reports | 5 | 0 | 0 | 0 |
| feature/sale | 21 | 23 | 23 | 0 |
| feature/shift | 7 | 0 | 0 | 0 |
| feature/staff | 11 | 22 | 22 | 0 |
| feature/store | 7 | 18 | 18 | 0 |
| feature/system | 13 | 4 | 4 | 0 |

**服务端对不上的接口**（前端调了、服务端按路径模板找不到；可能是路径参数写法或已下线）

- `GET /biz/store-order/cancel` ← dine.releaseCheckout
- `GET /biz/store/snapshots/{}` ← backend.page
- `GET /biz/stores/{}/mall/{}` ← mall.call
- `GET /biz/x/commerce/orders/{}{}` ← dine.acceptDelivery, dine.rejectDelivery
- `GET /biz/x/food/batches/{}/business-returns` ← dine.returnStarted
- `GET /biz/x/food/batches/{}{}` ← dine.deliveryPicked
- `GET /biz/x/food/business-returns/{}{}` ← dine.returnStarted
- `GET /biz/x/food/carts/{}/lines/{}` ← dine.placeCart
- `GET /biz/x/food/carts/{}{}` ← dine.send
- `GET /biz/x/food/checks/checkout` ← dine.checkout
- `GET /biz/x/food/checks/{}/seats` ← dine.setPeople
- `GET /biz/x/food/checks/{}{}` ← dine.cancelTable, dine.move
- `GET /biz/x/food/quotes/{}{}` ← dine.placeCart
- `GET /biz/x/food/reservations/{}{}` ← dine.arrive
- `GET /biz/x/food/reservations/{}{}-show` ← dine.noShow
- `GET /biz/x/food/stores/{}/carts` ← dine.send
- `GET /biz/x/food/stores/{}/quotes` ← dine.placeCart
- `GET /biz/x/food/tasks/{}:{}` ← dine.act
- `GET OFF_SALE` ← catalog.load
- `GET {}/catalog` ← dine.load
- `POST /biz/order/{}/{}` ← orders.write
- `POST /biz/service-orders/counter-quote/acceptances` ← beauty.counterCheckout
- `POST /biz/service-orders/counter-quote/orders` ← beauty.counterCheckout

明细：[screens.tsv](screens.tsv)（页面）、[app-api.tsv](app-api.tsv)（调用点 → 服务端）。
