# 01 页面层 · Pocket

> 生成：`python3 backend/scripts/trade-dev-inventory.py`；口径见 [整理策略](../00-整理策略.md)；方案编号见 [README](../README.md)。

- Screen 212 个；`ApiRequest` 调用点 355 处，去重接口 286 个；服务端对不上的调用点 13 处（12 个接口）。
- 每个页面首屏发哪些请求、串并行与 N+1，静态解析判不准，见专题 [商品服务菜品](../10-关联/商品服务菜品.md) 与 [审查](../20-审查/页面与API.md)。

| 模块 | Screen | 调用点 | 去重接口 | 对不上 |
|---|---:|---:|---:|---:|
| app/src | 5 | 2 | 2 | 0 |
| core/backend | 0 | 11 | 10 | 1 |
| core/catalog | 0 | 10 | 5 | 0 |
| core/network | 0 | 8 | 8 | 0 |
| feature/activation | 2 | 1 | 1 | 0 |
| feature/auth | 13 | 24 | 23 | 0 |
| feature/beauty | 19 | 31 | 31 | 1 |
| feature/chain | 13 | 0 | 0 | 0 |
| feature/device | 5 | 0 | 0 | 0 |
| feature/dine | 15 | 0 | 0 | 0 |
| feature/goods | 5 | 27 | 26 | 0 |
| feature/home | 1 | 0 | 0 | 0 |
| feature/inventory | 14 | 26 | 26 | 4 |
| feature/invoice | 8 | 86 | 69 | 4 |
| feature/mall | 9 | 21 | 21 | 0 |
| feature/members | 12 | 24 | 21 | 0 |
| feature/onboarding | 3 | 5 | 5 | 0 |
| feature/orders | 11 | 15 | 12 | 0 |
| feature/printer | 7 | 0 | 0 | 0 |
| feature/promos | 11 | 19 | 17 | 0 |
| feature/reports | 5 | 0 | 0 | 0 |
| feature/sale | 19 | 17 | 17 | 0 |
| feature/shift | 7 | 0 | 0 | 0 |
| feature/staff | 10 | 7 | 7 | 0 |
| feature/store | 4 | 16 | 16 | 2 |
| feature/system | 14 | 5 | 5 | 0 |

**服务端对不上的接口**（前端调了、服务端按路径模板找不到；可能是路径参数写法或已下线）

- `GET /biz/store/snapshots/{}` ← backend.page
- `GET {}/{}` ← invoice.channelApplication
- `GET {}/{}/events` ← invoice.application
- `GET {}/{}/revisions` ← invoice.application
- `POST /biz/entities/{}/review-submissions` ← store.submit
- `POST /biz/entity/review-submissions` ← store.submit
- `POST /biz/inventory/counts/{}/{}` ← inventory.transition
- `POST /biz/inventory/inbounds/{}/{}` ← inventory.transition
- `POST /biz/inventory/outbounds/{}/{}` ← inventory.transition
- `POST /biz/inventory/transfers/{}/{}` ← inventory.transition
- `POST /biz/x/beauty/appointments/{}/{}` ← beauty.simple
- `POST {}/{}/revisions` ← invoice.reviseApplication, invoice.reviseChannel

明细：[screens.tsv](screens.tsv)（页面）、[app-api.tsv](app-api.tsv)（调用点 → 服务端）。
