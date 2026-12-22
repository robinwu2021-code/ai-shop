# TDD pocket 接口路径对齐（路径不放编号 · 第一期：pocket 在调的 99 个）

状态：**已实现**（2026-12-02）
依据：[API 清单 README](API清单/README.md) 规则 1–6 · [09-API设计 §0.6](design/数据库设计/n_base/09-API设计.md) · [10-pocket接口对照表](design/数据库设计/n_base/10-pocket接口对照表.md)
逐条：[API清单/pocket页面.md](API清单/pocket页面.md)（「要改」列 `是·后端已上线` 即本期已接的新路径）
关联：[TDD-手持收银机离线同步-第一批](TDD-手持收银机离线同步-第一批.md)（本期顺带修它的门店准入登记）

---

## 0. 需求 → 设计

pocket 在调的 223 个接口里，99 个的路径带编号（`/biz/members/{memberNo}`）。2026-12-02 用户定：路径里不放编号，
GET/DELETE 的编号走查询串，写操作走 JSON body；作用域编号（门店、主体）不传取请求头；pocket 已接的旧路径留作弃用别名，
直到 pocket 新版上线。

| AC | 内容 | 落点 |
|---|---|---|
| AC1 | pocket 在调、带编号的 99 个接口都有新路径，新路径与 [API 清单](API清单/README.md) 一致 | 别名表 `biz-noid-aliases.tsv`（104 行，含同一接口的两种 pocket 写法） |
| AC2 | GET 编号取查询串；写操作取 JSON body 顶层字段（也认查询串——12-22 已收紧成一个编号只认一处，见 [TDD-网关改写取参顺序](TDD-网关改写取参顺序.md)）；`storeNo`、`entityNo` 不传取 `X-Store-No`、`X-Entity-No` | `NoIdPathAliasFilter` |
| AC3 | 新旧路径行为一致：认证、门店准入（路由登记、路径门店核对）、权限码、业务结果都相同；别家门店照旧拒绝 | 改写发生在安全链之前，后面看到的就是现有端点 |
| AC4 | 缺编号或编号不合形状回 400，不往下传；`../`、`%` 进不了路径 | 编号只认 `[A-Za-z0-9_.:-]{1,64}` |
| AC5 | 旧路径照常可用（pocket 旧版、b-app 不受影响） | 控制器一行没改 |
| AC6 | API 清单能看出哪些新路径已上线 | `gen-api-catalog.py` 读别名表，来源列「已上线（网关别名）」 |
| AC7 | 第一批的方案状态、员工名册、四类快照在新模型门店上能进 | `ShopStoreMemberRoutes` 登记 |

不在本期：b-app、ops-web、C 端的路径迁移（规则 6：与后端同版本改，不留别名，按模块排期）；pocket 两个缺口
（`POST /biz/store-orders/offline-import` 见[第二批 TDD](TDD-手持收银机离线同步-第二批.md)，待开工；
`POST /biz/member/points/credit` 用户定本期不做积分）。

## 1. 方案

### 1.1 为什么在网关改写，而不是每个控制器加一条映射

| 方案 | 做法 | 结论 |
|---|---|---|
| A. 控制器加新映射 | 41 个控制器各加新方法 / 多路径；写操作的请求记录各加编号字段 | ❌ 门店准入按**路径**判（`ShopStoreMemberRoutes` 白名单、`CommerceRoutePolicy` 的路径门店、`ShopCommerceEndContextAdapter` 的前缀判断），新路径要在三处各登记一遍，任何一处漏掉，新模型门店就是 70006；且 41 个文件都有别的会话在改 |
| B. 网关改写（采用） | 一张表 + 一个过滤器，排在安全链前把新路径改成现有端点 | ✅ 后面整条链看到的就是现有端点，行为天然一致；旧路径不动 |

代价：控制器注解里看不到新路径。补偿：别名表是唯一真源，`gen-api-catalog.py` 读它出清单；
`NoIdPathAliasFilterTest#every_alias_lands_on_a_real_endpoint` 逐行核对每条模板都落在真实端点上。
b-app 等迁完、pocket 发版之后（规则 6 的第二期），控制器把新路径写成正式映射，删掉别名表。

### 1.2 改写规则

```
请求：POST /biz/member-tag/merge   {"tagNo":"T9","targetTagNo":"T1"}
表行：POST  /biz/member-tag/merge  /biz/member-tags/{tagNo}/merge
往下：POST /biz/member-tags/T9/merge  {"targetTagNo":"T1"}
```

1. 只认表里逐字的「方法 + 新路径」；其余请求原样放过。
2. 模板里每个 `{名}` 依次取：查询串 → JSON body 顶层值字段（取到就从 body 删掉：现有端点的 body 从不含它，
   商城几个端点按严格模式解析，多一个字段就报错）→ `storeNo` 取 `X-Store-No`、`entityNo` 取 `X-Entity-No`。
3. 取不到、不是值、不合 `[A-Za-z0-9_.:-]{1,64}` → 400（信封与 `BizContextFilter` 一致）。
4. multipart（`POST /biz/entity/files`）编号作表单字段，走第 2 步的查询串 / 表单参数。
5. 改写前的路径记在请求属性 `NoIdPathAliasFilter.ORIGINAL_PATH`；前面过滤器缓存过的解析路径清掉重解析。

### 1.3 参数名

参数名就是表里模板的 `{名}`。现有端点用了含糊名的，表里改成清楚的名字（只是端上传参的名字，控制器不动）：

| 现有端点 | 端上参数 |
|---|---|
| `/biz/entities/{entity}/…`、`…/commands/{request}` | `entityNo`、`requestNo` |
| `/biz/inventory/counts/{no}` 等四类单据 | `countNo`、`inboundNo`、`outboundNo`、`transferNo` |

## 2. 模块设计与计划

| 文件 | 改动 |
|---|---|
| `backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv` | 新增：104 行别名表，由 `API清单/pocket页面.tsv` 的「要改=是」行生成，参数名按 §1.3 |
| `backend/shop-gateway/.../gateway/biz/NoIdPathAliasFilter.java` | 新增：读表、改写、body 去编号、400 |
| `backend/shop-gateway/.../gateway/biz/NoIdPathAliasConfiguration.java` | 新增：注册过滤器，order −110（安全链 −100 之前），只挂 `/biz/*` |
| `backend/shop-gateway/.../commercebridge/ShopStoreMemberRoutes.java` | 登记第一批的 `plan-status`、`staff-roster`、`snapshots/*`（AC7） |
| `backend/commerce/.../security/CommerceRoutePolicy.java` | `HostRoute.storeless`：路径里没有门店号的登记（AC7） |
| review 修复（§3）| `StockCountServiceImpl`、`BizStockDocController`、`BizOfflineSaleController`、`BizMerchantController`、`BizStaffController`、`BizGoodsShelfController`、`BizMySpecDimController` |
| `docs/technical/pocket接口链路与review.md` | 新增：逐条链路与 review 处置 |
| `backend/scripts/gen-api-catalog.py` | 读别名表：新路径与参数以表为准，「要改」标 `是·后端已上线` |
| `docs/technical/API清单/*` | 重新生成 |
| `backend/shop-app/src/test/.../gateway/biz/NoIdPathAliasFilterTest.java` | 新增：改写规则单测 |
| `backend/shop-app/src/test/.../gateway/biz/NoIdPathAliasFlowTest.java` | 新增：全表落点 + 新模型门店真实链路 |

计划：① 生成别名表 → ② 过滤器单测先写、再实现 → ③ 全表落点与真实链路测试 → ④ 生成器读表、重生成清单 →
⑤ 逐条梳理 controller → service → mapper → 表的链路并按规范 review（§3）→ ⑥ 跑测试、交付 pocket。

## 3. 链路与 review

逐条链路（Controller#方法 → Service → Mapper/端口 → 表、权限表达式、body 类型）与 review 见
[pocket接口链路与review](pocket接口链路与review.md)：8 个缺陷本期修掉（含两处跨门店越权），其余规范项列为留待。
对路径对齐的影响已落进 §1.2：严格解析的 body 取走编号后删字段；裸数组 body（盘点录入）编号走查询串；
`challengeId` 端上放 body。

## 5. 实现 → 需求

| AC | 测试 |
|---|---|
| AC1 | `NoIdPathAliasFilterTest#shipped_table_loads_and_rejects_duplicates`、`#every_alias_lands_on_a_real_endpoint`（对照全量端点清单，含行业插件与发票、商城） |
| AC2 | `NoIdPathAliasFilterTest#get_takes_number_from_query`、`#write_takes_number_from_body_and_removes_it`、`#scope_numbers_fall_back_to_headers`、`#passed_number_wins_over_header` |
| AC3 | `NoIdPathAliasFlowTest#new_paths_behave_like_old_ones_on_a_new_model_store` |
| AC4 | `NoIdPathAliasFilterTest#missing_or_malformed_number_is_400` |
| AC5 | `NoIdPathAliasFilterTest#other_paths_and_methods_pass_through`；同一用例里旧路径与新路径取同一会员 |
| AC6 | `python3 backend/scripts/gen-api-catalog.py --check` |
| AC7 | `NoIdPathAliasFlowTest#handheld_sync_endpoints_are_admitted_on_a_new_model_store`、`StorelessHostRoutePolicyTest` |
| §3 缺陷 | `InventoryFlowTest#voidedCountCannotBePosted`、`NoIdPathAliasFlowTest#review_fixes_reject_empty_bodies_and_foreign_store_paths` |

结果：见 §6。

## 6. 实现记录

提交 `0f302f5b1`（28 个文件）：与 §2 一致，外加 `StorelessHostRoutePolicyTest`（路由策略单测）。

测试（本机 MySQL，2026-12-02）：

| 用例 | 结果 |
|---|---|
| `NoIdPathAliasFilterTest` | 8/8 |
| `NoIdPathAliasFlowTest` | 3/3 |
| `InventoryFlowTest`（含 `voidedCountCannotBePosted`） | 36/36 |
| `StorelessHostRoutePolicyTest`、`StoreFeatureRoutePolicyTest`、`StoreScopedDailyRoutesFlowTest`、`StoreSyncFlowTest`、`BizEndpointPermTest`、`EndpointSnapshotTest`、`ArchitectureTest` | 全过（同批 125 条，唯一一处错误是盘点用例夹具缺原因码，已修后重跑通过） |
| `gen-api-catalog.py --check` | ✓ 最新 |

偏差：

| 设计 | 实际 | 为什么 |
|---|---|---|
| 别名落点用本进程 HandlerMapping 核对 | 改为对照全量端点清单 | 美业插件、发票、商城控制器不在 shop-app 测试容器里，HandlerMapping 看不全 |
| 主体建店结果 `GET /biz/entities/create-result` | 改为单数 `GET /biz/entity/create-result`（2026-12-02） | 与其他 `/biz/entity/*` 新路径和 [10-pocket接口对照表](design/数据库设计/n_base/10-pocket接口对照表.md) 一致，pocket 已按单数接；复数从未有调用方 |
| 只改路径 | 顺带修 review 的 8 个缺陷与快照准入 | 用户要求整条链路 review 并符合规范；缺陷都在这批 pocket 接口上 |

第二期进展：美业与美业人员（`/biz/x/beauty/*`、`/biz/personnel/*`）已由控制器写成正式映射、别名表删掉对应 11 行（2026-12-03，[TDD-美业接口路径不放编号](TDD-美业接口路径不放编号.md)）。

交付：166 部署冒烟后，把 [pocket页面.md](API清单/pocket页面.md) 中「是·后端已上线」的行交给 pocket（盘点录入的 `countNo` 走查询串，`challengeId` 放 body）。
