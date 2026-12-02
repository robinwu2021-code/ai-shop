# 全量 API 清单（按业务模块 · 路径不放编号 · 对齐 pocket）

> 由 `python3 backend/scripts/gen-api-catalog.py` 生成，不要手改；`--check` 校验是否最新。
> 输入：[60-API到数据库/endpoints.tsv](../交易开发清单/60-API到数据库/endpoints.tsv)（`backend` 与 `backend-plugins` 全部端点）、[n_base 07 清单](../design/数据库设计/n_base/07-API清单.tsv)（四个基础域已定的新路径，以它为准）、pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（页面 ↔ 接口，pocket 生成）。

状态：设计稿（2026-12-02）。只定路径与归属，**代码还没改**；按模块排期改造时，契约变化先写进对应 TDD。

## 规则

1. **路径里不出现 `{编号}`**：GET / DELETE 的编号走查询串，POST / PUT / PATCH 走 JSON body（[09-API设计 §0.6](../design/数据库设计/n_base/09-API设计.md)，2026-12-02 用户定）。
2. **编号前的集合名改单数**：`POST /ops/merchants/{merchantNo}/status` → `POST /ops/merchant/status {merchantNo}`；列表、新建仍用复数。不可数名词（goods、staff、inventory…）不变，撞名时详情加 `/detail`。
3. 去掉 `/biz/management` 前缀（`/biz/management/spaces/{managementNo}/grants` → `/biz/space/grants`）。
4. **作用域编号可省**：B 端 `storeNo` 不传取 `X-Store-No`，`entityNo` 取 `X-Entity-No`，`chainNo` 取 `X-Chain-No` 或当前门店所在连锁。
5. **外部契约不改**：回调、开放接口（`/open`、`/pay-ops`、`/checkout/v1`）、收银终端、设备打印、库存系统 API（`/api/inventory`）、内部接口（`/internal`）、短链（`/s/`、`/l/`）。
6. **过渡**：pocket 已接的旧路径保留为弃用别名，pocket 新版上线后删；b-app、ops-web、C 端与后端同版本改完，不留别名。

## 总数

| 项 | 数 |
|---|---:|
| 端点 | 3268 |
| 路径要改 | 1101 |
| 其中沿用 n_base 07 已定 | 17 |
| 其中按规则推导 | 995 |
| 推导后撞名、已加后缀 | 32 |
| 仍撞名（要人工定） | 17 |
| 外部契约不改 | 1076 |
| pocket 在调的接口 | 222（221 个后端有，1 个后端没有） |
| pocket 已关联接口的页面 | 137 |
| pocket 要换路径的接口 | 100 |
| 其中后端新路径已上线（旧路径留作别名） | 84 |

## 按模块

| 模块 | 端点 | 要改路径 | B端 | 运营端 | C端 | 其他 | pocket 在用 |
|---|---:|---:|---:|---:|---:|---:|---:|
| [餐饮](模块/餐饮.md) | 633 | 219 | 262 | 3 | 29 | 339 | 1 |
| [美业](模块/美业.md) | 94 | 24 | 32 | 0 | 12 | 50 | 20 |
| [渠道对接](模块/渠道对接.md) | 110 | 69 | 72 | 3 | 0 | 35 | 0 |
| [登录与身分](模块/登录与身分.md) | 46 | 6 | 28 | 15 | 0 | 3 | 14 |
| [储值](模块/储值.md) | 230 | 100 | 119 | 0 | 7 | 104 | 0 |
| [权益与卡](模块/权益与卡.md) | 152 | 27 | 17 | 13 | 14 | 108 | 1 |
| [积分](模块/积分.md) | 80 | 3 | 12 | 66 | 2 | 0 | 0 |
| [发票](模块/发票.md) | 94 | 45 | 55 | 24 | 9 | 6 | 41 |
| [结算与财务](模块/结算与财务.md) | 44 | 17 | 12 | 32 | 0 | 0 | 0 |
| [售后退款](模块/售后退款.md) | 67 | 34 | 19 | 20 | 7 | 21 | 2 |
| [收款支付](模块/收款支付.md) | 203 | 57 | 79 | 26 | 7 | 91 | 12 |
| [履约与物流](模块/履约与物流.md) | 64 | 24 | 27 | 28 | 1 | 8 | 2 |
| [订单](模块/订单.md) | 132 | 90 | 52 | 46 | 20 | 14 | 8 |
| [预约与排班](模块/预约与排班.md) | 58 | 16 | 13 | 11 | 1 | 33 | 7 |
| [库存](模块/库存.md) | 237 | 37 | 59 | 13 | 0 | 165 | 27 |
| [规格与类目](模块/规格与类目.md) | 79 | 30 | 26 | 44 | 1 | 8 | 12 |
| [商品](模块/商品.md) | 130 | 63 | 51 | 40 | 11 | 28 | 9 |
| [营销活动](模块/营销活动.md) | 106 | 49 | 38 | 33 | 28 | 7 | 8 |
| [会员](模块/会员.md) | 66 | 17 | 29 | 10 | 26 | 1 | 16 |
| [打印与设备](模块/打印与设备.md) | 100 | 45 | 68 | 5 | 0 | 27 | 8 |
| [消息通知](模块/消息通知.md) | 50 | 7 | 13 | 30 | 7 | 0 | 4 |
| [评价与客服](模块/评价与客服.md) | 35 | 16 | 9 | 18 | 8 | 0 | 1 |
| [内容与媒体](模块/内容与媒体.md) | 35 | 7 | 1 | 31 | 1 | 2 | 0 |
| [连锁与品牌](模块/连锁与品牌.md) | 43 | 0 | 38 | 5 | 0 | 0 | 0 |
| [套餐与计划](模块/套餐与计划.md) | 17 | 8 | 6 | 11 | 0 | 0 | 1 |
| [员工与角色](模块/员工与角色.md) | 50 | 12 | 27 | 23 | 0 | 0 | 10 |
| [主体](模块/主体.md) | 60 | 20 | 44 | 12 | 0 | 4 | 8 |
| [风控](模块/风控.md) | 11 | 4 | 0 | 10 | 1 | 0 | 0 |
| [门店](模块/门店.md) | 184 | 45 | 75 | 77 | 24 | 8 | 13 |
| [报表](模块/报表.md) | 15 | 0 | 6 | 3 | 0 | 6 | 0 |
| [AI](模块/AI.md) | 3 | 0 | 0 | 0 | 0 | 3 | 0 |
| [系统](模块/系统.md) | 35 | 10 | 0 | 22 | 5 | 8 | 1 |
| [其他](模块/其他.md) | 5 | 0 | 1 | 4 | 0 | 0 | 0 |

## pocket 对齐

逐页逐接口见 [pocket页面.md](pocket页面.md)（数据版 [pocket页面.tsv](pocket页面.tsv)：页面编号、页面名、pocket 现调用 → 后端现路径 → 新路径）。pocket 侧怎么改交给 pocket 会话；节奏同 [10-pocket接口对照表](../design/数据库设计/n_base/10-pocket接口对照表.md)：后端新路径上线并在 166 冒烟后再交付，旧路径保留别名到 pocket 发版。

### pocket 在调、后端没有的接口（1）

后端补这些时直接按建议路径做（同一规则），pocket 也直接接新路径，不再经过旧路径。

| 方法 | pocket 现调用 | 建议路径 | 编号参数 | 页面 |
|---|---|---|---|---|
| POST | `/biz/store-orders/offline-import` | `/biz/store-orders/offline-import` |  | SYS-SYNC 背景補傳（離線單據、補開發票、沽清） |

## 仍撞名（要人工定）

| 方法 | 新路径 | 现路径 |
|---|---|---|
| GET | `/biz/app/operating-entities/create-result` | `/biz/app/operating-entities/create-result`<br>`/biz/app/operating-entities/create-results/{key}` |
| GET | `/biz/app/operating-entity` | `/biz/app/operating-entities/{id}`<br>`/biz/app/operating-entity` |
| GET | `/biz/space/grant-command` | `/biz/management/spaces/{managementNo}/grant-commands/{action}`<br>`/biz/space/grant-command` |
| GET | `/biz/space/grant-options` | `/biz/management/spaces/{managementNo}/grant-options`<br>`/biz/space/grant-options` |
| GET | `/biz/store/categories` | `/biz/store/categories`<br>`/biz/store/{storeNo}/categories` |
| GET | `/biz/store/context` | `/biz/store/context`<br>`/biz/stores/{storeNo}/context` |
| GET | `/biz/store/entity/relink-check` | `/biz/store/entity/relink-check`<br>`/biz/store/{storeNo}/entity/relink-check` |
| GET | `/ops/customers/operating-entity` | `/ops/customers/operating-entities/{id}`<br>`/ops/customers/operating-entity` |
| POST | `/biz/entity/profile-draft` | `/biz/entities/{entity}/profile-draft`<br>`/biz/entity/profile-draft` |
| POST | `/biz/entity/review-submissions` | `/biz/entities/{entity}/review-submissions`<br>`/biz/entity/review-submissions` |
| POST | `/biz/entity/revisions` | `/biz/entities/{entity}/revisions`<br>`/biz/entity/revisions` |
| POST | `/biz/role` | `/biz/role`<br>`/biz/role/{roleCode}` |
| POST | `/biz/role/delete` | `/biz/role/delete`<br>`/biz/role/{roleCode}/delete` |
| POST | `/biz/staff/status` | `/biz/staff/status`<br>`/biz/staff/{mchAccountNo}/status` |
| POST | `/biz/staff/store` | `/biz/staff/store`<br>`/biz/staff/{mchAccountNo}/store` |
| POST | `/biz/store/categories` | `/biz/store/categories`<br>`/biz/store/{storeNo}/categories` |
| POST | `/biz/store/entity` | `/biz/store/entity`<br>`/biz/store/{storeNo}/entity` |
