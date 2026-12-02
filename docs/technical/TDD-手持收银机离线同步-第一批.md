# TDD-手持收银机离线同步-第一批

状态：已实现（2026-12-02）
关联需求：pocket 页面对后端的 9 个缺口（[API清单/pocket页面](API清单/pocket页面.md) 中「后端缺」行）；
pocket 契约真源 `pocket/android/core/backend/.../BackendApis.kt`（E6 员工名册、E8 门店快照、售罄）、
`feature/mall/.../RemoteStorePlanApi.kt`（plan-status）。
与 [TDD-手持收银机后端](TDD-手持收银机后端.md) 的关系：那份是设备激活 / POS 会话 / 班次的大设计（未开工的 PR-2 起）；
本篇只补 pocket 已经在调、后端还没有的**读接口**，不建设备表、不发 POS 会话。名册结论沿用它的 §3 S5（不下发 PIN 资料）。
创建：2026-12-02 · 最后更新：2026-12-02

档位：1 · 产出：本篇 · 依据：用户 2026-12-02「补后端 10 个缺口」及其后四问的回答

## 用户已拍板

| # | 问题 | 结论 |
|---|---|---|
| D1 | 9 个缺口怎么分批 | 两批。**第一批（本篇）**：plan-status、员工名册、四类快照、售罄；第二批：离线订单导入、积分入账（另写 TDD 先给用户审） |
| D2 | 离线 PIN | **不下发**任何 PIN 资料（与 TDD-手持收银机后端 S5 一致）。名册只给「是否已设 PIN」；设备在员工在线用 PIN 登录成功后本机自建离线校验资料。pocket 不再读 `pinVerifier` |
| D3 | 会员快照的手机号 | 明文 |
| D4 | 售罄 | 复用餐饮插件现有 `sales-restrictions`，不新增端点 |

## §0 对账一 · 需求 → 设计

| AC | 需求（Given / When / Then） | 落点 |
|---|---|---|
| AC1 | Given 已登录并选中门店 When `GET /biz/store/plan-status` Then 回 `tier`(BASE/PRO/GROWTH/CHAIN)、`planName`、`expiresAt`、`usage.staff`、`serverNow`；无额度配置时不回 `quota`（pocket 按档位默认值） | `BizStoreSyncController#planStatus` ← `FoundationQueryFacade#subscription` + `MerchantStaffService#list` |
| AC2 | Given 非本店成员（X-Store-No 指向别家）When 调本篇任一端点 Then 403，不回资料 | `@perm.memberOfSelectedStore` / `canBiz` + 门店头校验 |
| AC3 | Given 本店有店员 A（已设 PIN）、B（未设）、别店店员 C When `GET /biz/store/staff-roster` Then 只回老板与 A、B；A `pinSet=true`、B `pinSet=false`；**任何一项都不含 PIN 哈希 / 盐** | `StoreStaffRosterServiceImpl#roster` |
| AC4 | Given 店员 A 只被授了自定义角色 When 取名册 Then A 的 `permissions` 与他本人登录时 `/biz/context` 下发的一致（同一来源） | `BizIdentityResolver#resolve(mchAccountNo, storeNo).effectivePerms()` |
| AC5 | Given 门店有 N 条资料 When 按 `limit` 逐页拉 `GET /biz/store/snapshots/<类别>` 到 `nextCursor` 为空 Then 恰好 N 条不重不漏，最后一页带 `syncToken` | `BizStoreSyncController#snapshot` + 各 `StoreSnapshotSource` 键集分页 |
| AC6 | Given 上次拿到 syncToken 之后改了一条、删了一条 When 带 `since=<syncToken>` 再拉 Then 回这两条，删的那条 `deleted=true`；没变的不回 | 同上，`since` 走 `updated_at`、含 `deleted=1` 行 |
| AC7 | Given `cursor` / `since` 被篡改或格式不对 When 拉快照 Then 400 `BAD_REQUEST`（pocket 据此从头重拉） | `SnapshotCursor#decode` |
| AC8 | Given 会员快照 Then `phone` 为明文完整号，`name` 非空字符串 | `MemberStoreSnapshotSource` ← `PersonPort#revealPhone` |
| AC9 | Given 餐饮门店有一道菜被设了 SOLD_OUT When 拉 `dine-menu` Then 那道菜 `soldOut=true` 且带 `skuNo`、`soldOutRestrictionNo`、`soldOutVersion`（pocket 撤销售罄用 CLEAR 要这两个） | food 插件 `DineMenuSnapshotSource` |
| AC10 | 售罄 / 撤销 When pocket 调 `POST /biz/x/food/stores/{storeNo}/sales-restrictions`（mode=SOLD_OUT / CLEAR）Then 行为与现状一致 | 现有 `BizSalesRestrictionController`，**不改** |

**孤立项**：
- 没落点的 AC：无。
- 挂不上 AC 的设计：无。
- 本篇**不做**：额度（员工 / 设备上限）——后端没有这个概念，`quota` 不回，pocket 用档位默认值；`usage.devices`（设备表属 TDD-手持收银机后端 PR-2）；会员 `points`（积分要按类型与持有人取余额，口径并入第二批积分入账一起定，本批不回，pocket 默认 0）；`graceEndsAt` 与 `multiStoreDiscount`（后端无配置，不回，pocket 有默认）。

## §1 现状与影响面

- 订阅：`shop-gateway/.../portal/biz/BizFoundationController#subscription`（`/biz/stores/{storeNo}/subscription`）→ `FoundationQueryFacade.Subscription.currentPlan`（`tier`、`displayName`、`planEndsAt`）。
- 员工：`MerchantStaffService#list(merchantNo)` 给全部员工与逐店角色；运行时权限 = `BizIdentityResolverImpl#permsByStore`（预置 + 自定义角色 + 单独授权），已有 `BizContext#effectivePerms`。
- PIN：`PosStaffPinServiceImpl`，表 `mch_pos_staff_pin`（主键维 `tenant_no, entity_no, store_no, subject_kind, actor_no`），哈希带服务端 pepper —— 即使下发也无法在设备上校验，进一步支持 D2。
- 会员：`mbr_member`（`entity_no`、`person_no`、`level`、`remark`、`updated_at`、`deleted`），手机号在 `PersonPort`（`revealPhone`）。
- 商品：`prd_goods` / `prd_sku` / `prd_store_sku`（门店价与 `sellable_qty`）/ `prd_service_definition`（服务时长）/ `prd_catalog_item`（门店目录分类）；`BaseEntity` 的 `deleted` 是 `@TableLogic`，取删除标记必须手写 SQL。
- 餐饮：`fnb_dish`（`goods_no` 即 dishNo）、`fnb_sales_restriction`（`mode=SOLD_OUT`、`status=ACTIVE`、`version`）。
- 路径规则：09-API设计 §0.6（编号不进路径，门店默认取 `X-Store-No`）。
- **不受影响**：现有 `/subscription`、`/biz/staff`、`/biz/auth/pos-pin*`、`sales-restrictions` 全部不动。

## §2 方案

### 契约变更

- 端点（新增 3 个，均按无编号路径）：
  - `GET /biz/store/plan-status`
  - `GET /biz/store/staff-roster`
  - `GET /biz/store/snapshots/members`、`…/beauty-services`、`…/beauty-products`、`…/dine-menu`（四条字面路径：类别不是编号，不做路径变量）；查询串 `cursor`、`since`、`limit`（1–500，默认 200）
  - 门店一律取 `X-Store-No`；带了 `storeNo` 查询串时必须与请求头相同，否则 403。
- 售罄：**不新增**，pocket 改调 `POST /biz/x/food/stores/{storeNo}/sales-restrictions`。
- 库表 / 迁移：无。i18n：无（只用既有 `BAD_REQUEST`、`FORBIDDEN`）。配置项：无。
- 权限码：无新增。plan-status、staff-roster 要求本店成员（`@perm.memberOfSelectedStore`）；快照要求 `biz:order:create`（收银建单者，店长 / 店员 / 老板都有）。

### 回应结构（字段名对齐 pocket；值为 null 的字段**不输出**，pocket 的非空字段靠默认值）

```
PlanStatus   { storeNo, tier, planName, expiresAt?, usage{staff}, serverNow }
StaffRoster  { rosterVersion, issuedAt, staff[{ staffId(=mchAccountNo), staffNo?(=工号), name, roleId?, roles[],
               permissions[], status(ACTIVE|DISABLED), owner, pinSet, mustSetPin }] }
SnapshotPage { items[], nextCursor?, syncToken? }
  members          { memberNo, name, phone, updatedAt, levelName?, deleted }
  beauty-services  { itemNo(=skuNo), goodsNo, name, priceMinor, updatedAt, durationMinutes?, categoryNo?, categoryName?, deleted }
  beauty-products  { skuNo, goodsNo, name, priceMinor, updatedAt, barcode?, stock?, categoryNo?, categoryName?, deleted }
  dine-menu        { dishNo(=goodsNo), skuNo, name, priceMinor, updatedAt, categoryNo?, categoryName?, soldOut,
                     soldOutRestrictionNo?, soldOutVersion?, deleted }
```

- `tier`：`FREE` 记为 `BASE`（pocket 四档没有 FREE）；无当前方案时 `BASE`。`planName` 取方案 `displayName`。
- `mustSetPin` = 主体启用了锁屏 PIN 且本人未设；`rosterVersion` = 名册内容摘要（SHA-256 前 16 位），内容不变则不变。
- `updatedAt` 为 ISO-8601 UTC 字符串（pocket 是 `String`）。
- 下架 / SKU 停用 / 门店未上架视为 `deleted=true`（收银端不该再卖）。

### 分页与增量

- 游标 = Base64URL(`v1|scanStart|lastChangedAt|lastKey`)，`since` = Base64URL(`v1|watermark`)。
- 全量（无 `since`）：只回未删除；增量：`changed_at >= watermark - 5s`，含删除行（重叠 5 秒吸收时钟差，重复由端上 upsert 吸收）。
- `scanStart` 在第一页定下、随游标传递；最后一页 `syncToken = scanStart`，于是**翻页期间被改的行**在下次增量里一定出现。
- 排序键 `(changed_at, key)`，键集翻页，不用 offset。商品类 `changed_at = GREATEST(goods, sku, store_sku 的 updated_at)`。

### 模块设计

| 动作 | 路径 | 说明 |
|---|---|---|
| 新增 | `backend/shop-base/src/main/java/ai/neargo/shop/spi/store/StoreSnapshotSource.java` | SPI：`kind()` + `page(StoreScope, Window, limit)`；core 与插件各自实现 |
| 新增 | `backend/shop-base/src/main/java/ai/neargo/shop/spi/store/SnapshotCursor.java` | 游标 / syncToken 编解码与校验（AC7） |
| 新增 | `backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStoreSyncController.java` | 3 个端点；门店头校验；按 kind 分派 SPI |
| 新增 | `backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/StoreStaffRoster.java` | 名册组装（员工列表 + 逐人权限 + PIN 是否已设） |
| 修改 | `backend/shop-merchant/.../service/PosStaffPinService.java` + `impl/PosStaffPinServiceImpl.java` | 加 `configuredActors(tenant, entity, store)` 批量查已设 PIN 的人（只回账号号，不回哈希） |
| 新增 | `backend/shop-core/src/main/java/ai/neargo/shop/member/service/impl/MemberStoreSnapshotSource.java` | members |
| 新增 | `backend/shop-core/src/main/java/ai/neargo/shop/product/service/impl/GoodsStoreSnapshotSource.java` | beauty-services、beauty-products（两个 bean 共用一段 SQL，按「有无服务定义」分流） |
| 新增 | `backend/shop-core/src/main/java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java` | 手写 SQL（含删除行） |
| 新增 | `backend-plugins/shop-industry-food/food-core/.../DineMenuSnapshotSource.java` | dine-menu：`fnb_dish` × 商品 × 有效 SOLD_OUT 限制 |
| 新增 | `backend/shop-app/src/test/java/ai/neargo/shop/store/StoreSyncFlowTest.java` | AC1–AC8 |
| 新增 | `backend-plugins/shop-industry-food/...test.../DineMenuSnapshotSourceTest.java` | AC9 |
| 修改 | `docs/technical/API清单/*`（重跑 `gen-api-catalog.py`） | 缺口行变「是」 |

## §5 对账三 · 实现 → 需求（测试）

| AC | 测试方法 | 跑过 |
|---|---|---|
| AC1 | `StoreSyncFlowTest#plan_status_projects_subscription_and_staff_usage` | ✅ 2026-12-02 MySQL |
| AC2 | `StoreSyncFlowTest#other_store_is_forbidden` | ✅ 2026-12-02 MySQL |
| AC3 | `StoreSyncFlowTest#roster_lists_store_staff_with_pin_flag_and_no_pin_material` | ✅ 2026-12-02 MySQL |
| AC4 | `StoreSyncFlowTest#roster_permissions_match_custom_role_runtime` | ✅ 2026-12-02 MySQL |
| AC5 | `StoreSyncFlowTest#snapshot_pages_cover_all_rows_once` | ✅ 2026-12-02 MySQL |
| AC6 | `StoreSyncFlowTest#since_returns_changes_and_tombstones_only` | ✅ 2026-12-02 MySQL |
| AC7 | `StoreSyncFlowTest#tampered_cursor_is_bad_request` | ✅ 2026-12-02 MySQL |
| AC8 | `StoreSyncFlowTest#member_snapshot_has_plain_phone` | ✅ 2026-12-02 MySQL |
| AC9 | `DineMenuSnapshotSourceTest#sold_out_dish_carries_restriction_ref`（另 `#incremental_includes_deleted_dishes_as_tombstones`） | ✅ 2026-12-02 单测 |
| AC10 | 不改代码，沿用现有 `sales-restrictions` 测试 | — |

另有 `StoreSyncFlowTest#goods_snapshots_split_services_and_products`（服务 / 商品分流）。实测输出：
`StoreSyncFlowTest Tests run: 9, Failures: 0`；`DineMenuSnapshotSourceTest Tests run: 2, Failures: 0`；
`BizEndpointPermTest Tests run: 12, Failures: 0`。arch 全包另有 3 个红（MerchantSubdomainBoundary、PlatformTableAccess、TableHasProducer），
均指向预约 / 其他表，与本篇无关，已在既有基线里。

## §6 对账二 · 设计 → 实现

实现提交 `1d7e6b9ad`（随后一笔改快照为四条字面路径并刷新 API 清单）：

```
1d7e6b9ad Add handheld POS offline sync endpoints: plan-status, staff roster, store snapshots

 .../shop/food/config/FoodAutoConfiguration.java    |   9 +
 .../ai/neargo/shop/food/mapper/FoodMappers.java    |   9 +-
 .../shop/food/port/DineMenuSnapshotSource.java     |  90 ++++++
 .../shop/food/port/DineMenuSnapshotSourceTest.java |  93 ++++++
 .../ai/neargo/shop/arch/BizEndpointPermTest.java   |   6 +-
 .../ai/neargo/shop/store/StoreSyncFlowTest.java    | 312 +++++++++++++++++++++
 .../ai/neargo/shop/spi/store/SnapshotCursor.java   |  73 +++++
 .../shop/spi/store/StoreGoodsSnapshotPort.java     |  25 ++
 .../neargo/shop/spi/store/StoreSnapshotSource.java |  35 +++
 .../neargo/shop/member/mapper/MemberMappers.java   |  25 ++
 .../shop/member/port/MemberSnapshotSource.java     |  52 ++++
 .../member/service/impl/MemberServiceImpl.java     |   4 +-
 .../product/mapper/StoreSnapshotSqlMapper.java     |  58 ++++
 .../shop/product/port/GoodsSnapshotSources.java    |  94 +++++++
 .../shop/portal/biz/BizFoundationController.java   |  33 +++
 .../shop/portal/biz/BizStoreSyncController.java    |  96 +++++++
 .../neargo/shop/portal/biz/StoreStaffRoster.java   |  86 ++++++
 .../shop/merchant/service/PosStaffPinService.java  |   8 +
 .../service/impl/PosStaffPinServiceImpl.java       |  14 +
 docs/technical/TDD-手持收银机离线同步-第一批.md    | 149 ++++++++++
 20 files changed, 1268 insertions(+), 3 deletions(-)
```

与 §2 逐行比：§2 列的文件都动了；多出的见下表。

### 偏差说明

| 设计 | 实际 | 原因 |
|---|---|---|
| plan-status 放新 `BizStoreSyncController` | 放在 `BizFoundationController#planStatus` | 与 `/subscription` 同一个门面、同一组条件（`commerce.enabled`），放一起不必再复制条件装配 |
| `MemberStoreSnapshotSource` 在 `member/service/impl` | `member/port/MemberSnapshotSource` | 实现的是 shop-base SPI，按惯例放 port 包 |
| `GoodsStoreSnapshotSource` | `product/port/GoodsSnapshotSources`（一个配置类出三个 bean） | beauty-services、beauty-products 与给餐饮用的 `StoreGoodsSnapshotPort` 共用一段 SQL |
| 餐饮直接联查商品表 | 新增 SPI `StoreGoodsSnapshotPort`，food 插件经它取商品行再叠售罄 | fnb 表与商品表不保证同库；插件不碰商品表 |
| dine-menu 增量按时间过滤 | 增量回这批菜的**全部行（含下架 / 删除）** | 售罄状态与商品变更时间对不齐；回超集最稳，端上 upsert 结果一样 |
| 会员 `levelName` | 回 `level`（NEW / REGULAR / LOYAL / SLEEPING 代码） | 后端没有分层显示名，b-app 也是端上翻译；pocket 需按代码映射 |
| 会员范围 | 只回**正式会员**（`status=ACTIVE`），商家录入的线索（LEAD）不回 | 与收银挂会员的 `PosSaleMemberPort` 同口径：线索挂不上单 |
| — | 修 `MemberServiceImpl#patch`：显式写 `updated_at` | 条件更新不走审计填充，改备注 / 拉黑从不更新时间，增量快照会漏（测试 `since_returns_changes_and_tombstones_only` 抓到） |
| 快照路径 `/snapshots/{kind}` | 四条字面路径 | 路径变量在 §0.6 一律视为编号，API 清单会把它改写进查询串；类别本就是固定四个 |
| — | SKU 按本市场（`shop.merchant.default-market`）取、上架需 `audit_status=APPROVED` | 同一 SKU 号各市场各一行，不过滤翻页键不唯一；与 `DishOfferQueryPortImpl` 同口径 |

### 已知边界
- 会员手机号逐条 `PersonPort#revealPhone`（每页最多 500 次），量大时再加批量接口。
- 其他绕过审计填充的会员 / 商品条件更新同样不会推进 `updated_at`，届时增量会漏，需逐处补。
- 会员从本店档案移除（`mbr_store_profile.deleted=1`）不产生删除标记；端上全量重拉可纠正。

## §7 确认与完成

| 日期 | 事件 |
|---|---|
| 2026-12-02 | D1–D4 用户拍板；本篇写成，开始实现 |
| 2026-12-02 | 已实现；StoreSyncFlowTest 9/9、DineMenuSnapshotSourceTest 2/2、BizEndpointPermTest 12/12（MySQL）；API 清单 pocket 缺口 9 → 3（余离线导入、积分入账属第二批，售罄待 pocket 改调 sales-restrictions） |
